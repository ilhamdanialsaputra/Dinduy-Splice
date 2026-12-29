package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.*

/* =====================================================================================
 * Fx.kt — masking, keying, dan mesh warp untuk klip media (gambar PNG/alpha, JPEG, WebP, video).
 *
 * Semua NON-DESTRUKTIF: sumber media tidak pernah diubah. Efek hanya data kecil di `Clip.fx` (null = tidak ada efek,
 * proyek lama tetap terbaca). Urutan pipeline per piksel (satu shader, dipakai preview DAN export):
 *     sampel sumber -> key warna (color / range / chroma / luma) + spill + edit area -> crop -> shape/pen mask (+ feather) -> opacity
 * dan di tahap geometri: mesh warp menekuk kotak gambar (mask & crop ikut tertekuk, karena dihitung di ruang sumber).
 *
 * Properti keyable (ikut keyframe, auto-keyframe, kurva Motion curve, undo/redo lewat jalur yang sama dengan x/y/s/r/o):
 *   mask : mx my mw mh mr mq mf           (posisi, ukuran, putar, sudut, feather)
 *   key  : kt ks kp | kh kw kn | ll lh lf | ea es eb   (toleransi, halus, spill | hue, rentang, min warna | gelap, terang, halus | edit hue, sat, terang)
 *   warp : w{i}x w{i}y                     (offset tiap titik kontrol; i = baris * kolom + kolom)
 * Daftar yang aktif hanya yang relevan (lihat fxKeys), jadi klip biasa tidak kebanjiran key.
 * ===================================================================================== */

/** Satu titik jalur pen. Koordinat = pecahan kotak media dari pusat (x: -0.5..0.5 selebar kotak, y: tinggi). ix/iy, ox/oy = gagang masuk/keluar RELATIF ke titik. */
@Serializable data class PenNode(val x: Double, val y: Double, val ix: Double = 0.0, val iy: Double = 0.0, val ox: Double = 0.0, val oy: Double = 0.0)

/** Mask geometri. kind: none | rect | ellipse | poly | star | pen. x,y = pusat (pecahan kotak), w,h = ukuran (pecahan kotak; pen: w = skala), r = putar (derajat), q = sudut, f = feather. */
@Serializable data class MaskSpec(
    val kind: String = "none",
    val n: Int = 6, val inner: Double = .5, val inv: Boolean = false,
    val pen: List<PenNode> = emptyList(),
    /** mode gabung: add | sub | int; a = opacity; kf = keyframe saat mask tidak aktif */
    val op: String = "add", val a: Double = 1.0, val kf: Map<String, List<Kf>> = emptyMap(),
    val x: Double = 0.0, val y: Double = 0.0, val w: Double = .7, val h: Double = .7,
    val r: Double = 0.0, val q: Double = 0.0, val f: Double = 0.0,
)

/**
 * Key berbasis warna / kecerahan. mode: off | color | range | chroma | luma. act: remove (jadi transparan) | keep (hanya area terpilih) | edit (hanya area terpilih diedit).
 * t,s = toleransi, kehalusan; sp = spill suppression; h,w,n = hue tengah (derajat), setengah rentang (derajat), saturasi minimum; lo,hi,lf = rentang luma + kehalusan;
 * ea,es,eb = edit area: geser hue (derajat), saturasi (x), terang (+/-).
 */
@Serializable data class KeySpec(
    val mode: String = "off", val act: String = "remove", val color: Int = 0xFF1FB454.toInt(),
    val t: Double = .3, val s: Double = .2, val sp: Double = 0.0,
    val h: Double = 120.0, val w: Double = 30.0, val n: Double = .2,
    val lo: Double = 0.0, val hi: Double = .5, val lf: Double = .15,
    val ea: Double = 0.0, val es: Double = 1.0, val eb: Double = 0.0,
)

/** Mesh warp: kisi c x c titik kontrol (c = 3..5). p = offset (dx, dy) tiap titik sebagai pecahan kotak gambar, urut baris; kosong = tidak ada warp. */
@Serializable data class WarpSpec(val c: Int = 4, val p: List<Double> = emptyList())

@Serializable data class FxSpec(val mk: MaskSpec = MaskSpec(), val ky: KeySpec = KeySpec(), val wp: WarpSpec = WarpSpec(), val more: List<MaskSpec> = emptyList(), val at: Int = 0)

private val FX0 = FxSpec()
private val D_MK = MaskSpec()
private val D_KY = KeySpec()

/** Ubah efek klip; hasil sama dengan default -> fx = null (tidak ada data tersisa di proyek). */
fun Clip.fxMap(f: (FxSpec) -> FxSpec): Clip { val n = f(fx ?: FX0); return copy(fx = if (n == FX0) null else n) }

/** Mask aktif? (pen butuh >= 3 titik) */
fun maskActive(c: Clip): Boolean { val m = c.fx?.mk ?: return false; if (c.fx.more.isNotEmpty()) return true; return m.kind != "none" && (m.kind != "pen" || m.pen.size >= 3) }

/** Key warna menyala? (mode != off) */
fun keyActive(c: Clip): Boolean { val k = c.fx?.ky ?: return false; return k.mode != "off" }

/** Warp menyala? Ada offset bukan nol, atau titik warp di-keyframe (bisa bukan nol di waktu lain). */
fun warpActive(c: Clip): Boolean {
    val w = c.fx?.wp ?: return false
    if (w.p.isEmpty()) return false
    return w.p.any { abs(it) > 1e-5 } || c.kf.keys.any { isWarpKey(it) }
}

/** Klip ini memakai efek yang HANYA digambar jalur GL (mask, key warna, warp). Jalur Canvas (fallback) mengabaikannya. */
fun needsGlFx(c: Clip): Boolean = hasActiveEfx(c) || c.trans?.type?.startsWith(GL_TR) == true || (c.type == "media" && c.fx != null && (maskActive(c) || keyActive(c) || warpActive(c)))

/** Ada klip daun (visible) yang memakai efek khusus GL? Dipakai untuk memperingatkan user saat preview/export jatuh ke jalur Canvas. */
fun Project.usesGlOnlyFx(): Boolean = leafClips().any { !it.hidden && needsGlFx(it) } || tracks.any { t -> t.clips.any { groupHasEfx(it) } }

private fun groupHasEfx(c: Clip): Boolean = c.isGroup && !c.hidden && (hasActiveEfx(c) || c.children.any { t -> t.clips.any { groupHasEfx(it) } })

const val WARP_MIN = 3
const val WARP_MAX = 5

/** Nama properti warp: "w{i}x" / "w{i}y"; index array = i * 2 + (0 | 1). */
val WKEYS: Array<String> = Array(WARP_MAX * WARP_MAX * 2) { "w${it / 2}" + (if (it % 2 == 0) "x" else "y") }

/** index array offset warp untuk nama properti, atau -1 bila bukan properti warp */
fun warpIdx(k: String): Int {
    if (k.length < 3 || k[0] != 'w') return -1
    val last = k[k.length - 1]; if (last != 'x' && last != 'y') return -1
    var n = 0
    for (i in 1 until k.length - 1) { val ch = k[i]; if (ch < '0' || ch > '9') return -1; n = n * 10 + (ch - '0') }
    return n * 2 + (if (last == 'y') 1 else 0)
}
fun isWarpKey(k: String) = warpIdx(k) >= 0

private val MK_SHAPE = listOf("mx", "my", "mw", "mh", "mr", "mq", "mf", "mo")
private val MK_PEN = listOf("mx", "my", "mw", "mr", "mf", "mo")
val MASK_KEYS: Set<String> = (MK_SHAPE + MK_PEN).toSet()
val KEY_KEYS: Set<String> = setOf("kt", "ks", "kp", "kh", "kw", "kn", "ll", "lh", "lf", "ea", "es", "eb")

/** Properti keyable yang SEDANG relevan untuk klip ini (bergantung pada efek yang menyala). */
fun fxKeys(c: Clip): List<String> {
    val f = c.fx ?: return emptyList()
    val out = ArrayList<String>(12)
    val mk = f.mk
    if (mk.kind == "pen") { out += MK_PEN; out += penKeys(c) } else if (mk.kind != "none") out += MK_SHAPE
    val ky = f.ky
    when (ky.mode) {
        "color", "chroma" -> { out += "kt"; out += "ks"; out += "kp" }
        "range" -> { out += "kh"; out += "kw"; out += "kn"; out += "ks"; out += "kp" }
        "luma" -> { out += "ll"; out += "lh"; out += "lf" }
    }
    if ((ky.mode == "color" || ky.mode == "range" || ky.mode == "luma") && ky.act == "edit") { out += "ea"; out += "es"; out += "eb" }
    if (f.wp.p.isNotEmpty()) { val n2 = min(f.wp.c * f.wp.c * 2, WKEYS.size); for (i in 0 until n2) out += WKEYS[i] }
    return out
}

fun fxBase(c: Clip, k: String): Double {
    val f = c.fx; val m = f?.mk ?: D_MK; val y = f?.ky ?: D_KY
    return when (k) {
        "mx" -> m.x; "my" -> m.y; "mw" -> m.w; "mh" -> m.h; "mr" -> m.r; "mq" -> m.q; "mf" -> m.f; "mo" -> m.a
        "kt" -> y.t; "ks" -> y.s; "kp" -> y.sp; "kh" -> y.h; "kw" -> y.w; "kn" -> y.n
        "ll" -> y.lo; "lh" -> y.hi; "lf" -> y.lf; "ea" -> y.ea; "es" -> y.es; "eb" -> y.eb
        else -> { val j = warpIdx(k); if (j >= 0) (f?.wp?.p?.getOrNull(j) ?: 0.0) else 0.0 }
    }
}

fun fxSetBase(c: Clip, k: String, v: Double): Clip = when (k) {
    "mx" -> c.fxMap { it.copy(mk = it.mk.copy(x = v)) }; "my" -> c.fxMap { it.copy(mk = it.mk.copy(y = v)) }
    "mw" -> c.fxMap { it.copy(mk = it.mk.copy(w = v)) }; "mh" -> c.fxMap { it.copy(mk = it.mk.copy(h = v)) }
    "mr" -> c.fxMap { it.copy(mk = it.mk.copy(r = v)) }; "mq" -> c.fxMap { it.copy(mk = it.mk.copy(q = v)) }
    "mo" -> c.fxMap { it.copy(mk = it.mk.copy(a = v)) }
    "mf" -> c.fxMap { it.copy(mk = it.mk.copy(f = v)) }
    "kt" -> c.fxMap { it.copy(ky = it.ky.copy(t = v)) }; "ks" -> c.fxMap { it.copy(ky = it.ky.copy(s = v)) }
    "kp" -> c.fxMap { it.copy(ky = it.ky.copy(sp = v)) }; "kh" -> c.fxMap { it.copy(ky = it.ky.copy(h = v)) }
    "kw" -> c.fxMap { it.copy(ky = it.ky.copy(w = v)) }; "kn" -> c.fxMap { it.copy(ky = it.ky.copy(n = v)) }
    "ll" -> c.fxMap { it.copy(ky = it.ky.copy(lo = v)) }; "lh" -> c.fxMap { it.copy(ky = it.ky.copy(hi = v)) }
    "lf" -> c.fxMap { it.copy(ky = it.ky.copy(lf = v)) }; "ea" -> c.fxMap { it.copy(ky = it.ky.copy(ea = v)) }
    "es" -> c.fxMap { it.copy(ky = it.ky.copy(es = v)) }; "eb" -> c.fxMap { it.copy(ky = it.ky.copy(eb = v)) }
    else -> {
        val j = warpIdx(k)
        if (j < 0) c else c.fxMap { s ->
            val n2 = s.wp.c * s.wp.c * 2
            if (j >= n2) s else {
                val a = if (s.wp.p.size == n2) s.wp.p.toMutableList() else MutableList(n2) { 0.0 }
                a[j] = v; s.copy(wp = s.wp.copy(p = a))
            }
        }
    }
}

/* ---------------- evaluasi per frame ---------------- */

/**
 * Efek yang sudah dievaluasi di satu waktu (dibawa Layer ke GL). Mutable HANYA untuk mode edit preview (mask: warp dimatikan,
 * ghost: mask dimatikan sebentar); dibuat baru tiap frame, jadi aman.
 */
class FxFrame(
    var mt: Int, val mx: Float, val my: Float, val mw: Float, val mh: Float, val mr: Float, val mq: Float, val mf: Float,
    val inv: Boolean, val mn: Int, val minner: Float, val pen: List<PenNode>?,
    val kt: Int, val act: Int, val kcol: Int, val ka: Float, val kb: Float, val kc: Float, val ksoft: Float, val kspill: Float,
    val ea: Float, val es: Float, val eb: Float,
    var warp: FloatArray?, val wc: Int,
) { var stack: List<Triple<MaskNow, String, Float>>? = null }

/** Efek klip pada waktu lokal tl, atau null bila tidak ada efek yang aktif (jalur cepat: tidak ada uniform / mesh tambahan). */
fun fxAt(c: Clip, tl: Double): FxFrame? {
    val st = maskStack(c, tl)?.takeIf { it.isNotEmpty() } ?: return fxBase(c, tl)
    // mode gabungan: inversi & bentuk sudah dipanggang ke tekstur cakupan
    return fxBase(c.fxMap { it.copy(mk = it.mk.copy(kind = "rect", inv = false)) }, tl)?.also { it.mt = 6; it.stack = st }
}

private fun fxBase(c: Clip, tl: Double): FxFrame? {
    val f = c.fx ?: return null
    val mk = f.mk; val ky = f.ky
    val mt = when (mk.kind) { "rect" -> 1; "ellipse" -> 2; "poly" -> 3; "star" -> 4; "pen" -> if (mk.pen.size >= 3) 5 else 0; else -> 0 }
    val kt = when (ky.mode) { "color" -> 1; "range" -> 2; "chroma" -> 3; "luma" -> 4; else -> 0 }
    val wc = f.wp.c.coerceIn(WARP_MIN, WARP_MAX)
    var warp: FloatArray? = null
    if (f.wp.p.size == wc * wc * 2) {
        val n2 = f.wp.p.size; val a = FloatArray(n2); var any = false
        for (i in 0 until n2) { val v = evalProp(c, WKEYS[i], tl).toFloat(); a[i] = v; if (abs(v) > 1e-5f) any = true }
        if (any) warp = a
    }
    if (mt == 0 && kt == 0 && warp == null) return null
    var ka = 0f; var kb = 0f; var kc = 0f; var ks = 0f; var sp = 0f; var col = ky.color
    var act = when (ky.act) { "keep" -> 1; "edit" -> 2; else -> 0 }
    var ea = 0f; var es = 1f; var eb = 0f
    when (kt) {
        1 -> { ka = (evalProp(c, "kt", tl) * .6).toFloat(); ks = (evalProp(c, "ks", tl) * .4).toFloat(); sp = evalProp(c, "kp", tl).toFloat() }
        3 -> { ka = (evalProp(c, "kt", tl) * .5).toFloat(); ks = (evalProp(c, "ks", tl) * .4).toFloat(); sp = evalProp(c, "kp", tl).toFloat(); act = 0 }
        2 -> {
            ka = evalProp(c, "kh", tl).toFloat(); kb = evalProp(c, "kw", tl).toFloat(); kc = evalProp(c, "kn", tl).toFloat()
            ks = (evalProp(c, "ks", tl) * 60.0).toFloat(); sp = evalProp(c, "kp", tl).toFloat()
            col = android.graphics.Color.HSVToColor(floatArrayOf(((ka % 360f) + 360f) % 360f, 1f, 1f))
        }
        4 -> { ka = evalProp(c, "ll", tl).toFloat(); kb = evalProp(c, "lh", tl).toFloat(); ks = (evalProp(c, "lf", tl) * .3).toFloat() }
    }
    if (kt != 0 && kt != 3 && act == 2) { ea = evalProp(c, "ea", tl).toFloat(); es = evalProp(c, "es", tl).toFloat(); eb = evalProp(c, "eb", tl).toFloat() }
    return FxFrame(
        mt, evalProp(c, "mx", tl).toFloat(), evalProp(c, "my", tl).toFloat(), evalProp(c, "mw", tl).toFloat(),
        (if (mk.kind == "pen") evalProp(c, "mw", tl) else evalProp(c, "mh", tl)).toFloat(),
        evalProp(c, "mr", tl).toFloat(), evalProp(c, "mq", tl).toFloat(), evalProp(c, "mf", tl).toFloat(),
        mk.inv, mk.n.coerceIn(3, 12), mk.inner.toFloat(), if (mt == 5) penNow(c, tl) else null,
        kt, act, col, ka, kb, kc, ks, sp, ea, es, eb, warp, wc,
    )
}

/* ---------------- mask: nilai saat ini (overlay + gestur) ---------------- */

/** Nilai mask di waktu lokal tl, apa adanya (termasuk saat pen belum >= 3 titik). null bila klip tidak punya mask. */
data class MaskNow(val kind: String, val x: Float, val y: Float, val w: Float, val h: Float, val r: Float, val q: Float, val f: Float,
              val inv: Boolean, val n: Int, val inner: Float, val pen: List<PenNode>)

fun maskNow(c: Clip, tl: Double): MaskNow? {
    val m = c.fx?.mk ?: return null; if (m.kind == "none") return null
    return MaskNow(m.kind, evalProp(c, "mx", tl).toFloat(), evalProp(c, "my", tl).toFloat(), evalProp(c, "mw", tl).toFloat(),
        (if (m.kind == "pen") evalProp(c, "mw", tl) else evalProp(c, "mh", tl)).toFloat(), evalProp(c, "mr", tl).toFloat(),
        evalProp(c, "mq", tl).toFloat(), evalProp(c, "mf", tl).toFloat(), m.inv, m.n, m.inner.toFloat(), penNow(c, tl))
}

/* ---------------- jalur pen: polyline + signed distance field ---------------- */

/**
 * Polyline tertutup dari titik pen (pecahan kotak), `sub` segmen per kurva. Titik terakhir TIDAK diulang.
 * `trimStraight`: sisi tanpa gagang (lurus) cukup satu titik awal. Jarak ke garis lurus identik, tapi jumlah segmen turun sampai 14x
 * (dipakai pembangun SDF / cakupan di CPU; jalur lain tetap memakai polyline penuh).
 */
fun penPolyline(nodes: List<PenNode>, sub: Int = 14, trimStraight: Boolean = false): FloatArray {
    val n = nodes.size; if (n < 2) return FloatArray(0)
    val out = FloatArray(n * sub * 2); var k = 0
    for (i in 0 until n) {
        val a = nodes[i]; val b = nodes[(i + 1) % n]
        val x0 = a.x; val y0 = a.y; val x1 = a.x + a.ox; val y1 = a.y + a.oy
        val x2 = b.x + b.ix; val y2 = b.y + b.iy; val x3 = b.x; val y3 = b.y
        val steps = if (trimStraight && a.ox == 0.0 && a.oy == 0.0 && b.ix == 0.0 && b.iy == 0.0) 1 else sub
        for (s in 0 until steps) {
            val t = s.toDouble() / steps; val u = 1 - t
            val c0 = u * u * u; val c1 = 3 * u * u * t; val c2 = 3 * u * t * t; val c3 = t * t * t
            out[k++] = (c0 * x0 + c1 * x1 + c2 * x2 + c3 * x3).toFloat()
            out[k++] = (c0 * y0 + c1 * y1 + c2 * y2 + c3 * y3).toFloat()
        }
    }
    return if (k == out.size) out else out.copyOf(k)
}

const val SDF_LONG = 160
/** Ukuran tekstur SDF (texel isotropik): sisi panjang SDF_LONG, sisi pendek mengikuti rasio kotak. Tekstur menutup [-0.75, 0.75] pecahan kotak di kedua sumbu. */
fun penSdfDims(aspect: Float): IntArray {
    val a = aspect.coerceIn(.1f, 10f)
    return if (a >= 1f) intArrayOf(SDF_LONG, max(8, (SDF_LONG / a).roundToInt())) else intArrayOf(max(8, (SDF_LONG * a).roundToInt()), SDF_LONG)
}

/**
 * Titik poligon pen dalam koordinat texel kisi tw x th (x, y berselang-seling); sisi lurus satu titik. Kosong bila kurang dari 3 titik.
 * Satu sumber untuk pembangun CPU (buildPenSdf) dan pembangun GPU (GlMask): keduanya menelusuri poligon yang sama persis.
 */
fun penSdfPoints(nodes: List<PenNode>, tw: Int, th: Int): FloatArray {
    val poly = penPolyline(nodes, 14, true); val m = poly.size / 2
    if (m < 3) return FloatArray(0)
    val out = FloatArray(m * 2)
    for (i in 0 until m) { out[2 * i] = (poly[2 * i] + .75f) / 1.5f * tw; out[2 * i + 1] = (poly[2 * i + 1] + .75f) / 1.5f * th }
    return out
}

/** lebar maksimum tekstur titik (minimum yang dijamin GLES 3) */
const val PEN_EXACT_MAX = 2048

/**
 * Poligon halus untuk hitungan tepi per piksel di shader, satuan texel kisi tw x th (sama dengan [penSdfPoints]).
 * Kurva dipecah lebih rapat (dibagi rata antar sisi lengkung); sisi lurus tetap satu titik, jadi sudutnya persis.
 */
fun penExactPoints(nodes: List<PenNode>, tw: Int, th: Int): FloatArray {
    val n = nodes.size
    if (n < 3) return FloatArray(0)
    var curved = 0
    for (i in 0 until n) {
        val a = nodes[i]; val b = nodes[(i + 1) % n]
        if (a.ox != 0.0 || a.oy != 0.0 || b.ix != 0.0 || b.iy != 0.0) curved++
    }
    val poly = penPolyline(nodes, (480 / max(curved, 1)).coerceIn(10, 40), true)
    val m = poly.size / 2
    if (m < 3 || m > PEN_EXACT_MAX) return FloatArray(0)
    return FloatArray(m * 2) { i -> (poly[i] + .75f) / 1.5f * (if (i % 2 == 0) tw else th) }
}

/**
 * Signed distance (texel; negatif = di dalam) tiap texel ke jalur pen. Jarak ke segmen persis + winding number; dijepit +-60 texel.
 * Hasilnya BIT-SAMA dengan versi brute force lama (diuji terhadap implementasi lama pada ratusan poligon acak), tapi jauh lebih cepat:
 *  - jarak dijepit lim, jadi tiap segmen hanya perlu menyentuh texel di dalam kotak segmen + lim (selebihnya tetap lim);
 *  - winding dihitung per baris (garis pindai) dari persilangan, bukan per texel x per segmen;
 *  - sisi lurus hanya satu titik (lihat penPolyline.trimStraight).
 */
fun buildPenSdf(nodes: List<PenNode>, tw: Int, th: Int): FloatArray {
    val pts = penSdfPoints(nodes, tw, th); val m = pts.size / 2
    val out = FloatArray(tw * th); val lim = 60f
    if (m < 3) { java.util.Arrays.fill(out, lim); return out }
    val px = FloatArray(m) { pts[2 * it] }; val py = FloatArray(m) { pts[2 * it + 1] }
    val best = FloatArray(tw * th); java.util.Arrays.fill(best, lim * lim)
    for (s in 0 until m) {
        val x0 = px[s]; val y0 = py[s]; val s1 = if (s + 1 == m) 0 else s + 1; val x1 = px[s1]; val y1 = py[s1]
        val ex = x1 - x0; val ey = y1 - y0; val l2 = ex * ex + ey * ey
        val i0 = max(0, ceil(min(x0, x1) - lim - .5f).toInt()); val i1 = min(tw - 1, floor(max(x0, x1) + lim - .5f).toInt())
        val j0 = max(0, ceil(min(y0, y1) - lim - .5f).toInt()); val j1 = min(th - 1, floor(max(y0, y1) + lim - .5f).toInt())
        for (j in j0..j1) {
            val wy = j + .5f - y0
            for (i in i0..i1) {
                val wx = i + .5f - x0
                var t = if (l2 > 1e-9f) (wx * ex + wy * ey) / l2 else 0f
                t = if (t < 0f) 0f else if (t > 1f) 1f else t
                val dx = wx - ex * t; val dy = wy - ey * t
                val d2 = dx * dx + dy * dy
                val k = j * tw + i
                if (d2 < best[k]) best[k] = d2
            }
        }
    }
    val cx = FloatArray(m); val cd = IntArray(m)
    for (j in 0 until th) {
        val y = j + .5f; var c = 0
        for (s in 0 until m) {
            val y0 = py[s]; val s1 = if (s + 1 == m) 0 else s + 1; val y1 = py[s1]
            if ((y0 <= y) != (y1 <= y)) { val x0 = px[s]; cx[c] = x0 + (y - y0) / (y1 - y0) * (px[s1] - x0); cd[c] = if (y1 > y0) 1 else -1; c++ }
        }
        for (i in 0 until tw) {
            val x = i + .5f; var wn = 0
            for (q in 0 until c) if (cx[q] > x) wn += cd[q]
            val d = sqrt(best[j * tw + i])
            out[j * tw + i] = if (wn != 0) -d else d
        }
    }
    return out
}

/* ---------------- editor jalur pen (murni) ---------------- */

private fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t

/** Sisipkan titik di segmen a->b pada parameter t TANPA mengubah bentuk jalur (de Casteljau). Mengembalikan daftar baru; indeks titik baru = seg + 1. */
fun penSplit(nodes: List<PenNode>, seg: Int, t: Double): List<PenNode> {
    val n = nodes.size; if (n < 2) return nodes
    val ia = seg.coerceIn(0, n - 1); val ib = (ia + 1) % n
    val a = nodes[ia]; val b = nodes[ib]
    val p0x = a.x; val p0y = a.y; val p1x = a.x + a.ox; val p1y = a.y + a.oy
    val p2x = b.x + b.ix; val p2y = b.y + b.iy; val p3x = b.x; val p3y = b.y
    val q0x = lerp(p0x, p1x, t); val q0y = lerp(p0y, p1y, t)
    val q1x = lerp(p1x, p2x, t); val q1y = lerp(p1y, p2y, t)
    val q2x = lerp(p2x, p3x, t); val q2y = lerp(p2y, p3y, t)
    val r0x = lerp(q0x, q1x, t); val r0y = lerp(q0y, q1y, t)
    val r1x = lerp(q1x, q2x, t); val r1y = lerp(q1y, q2y, t)
    val sx = lerp(r0x, r1x, t); val sy = lerp(r0y, r1y, t)
    val na = a.copy(ox = q0x - p0x, oy = q0y - p0y)
    val nb = b.copy(ix = q2x - p3x, iy = q2y - p3y)
    val mid = PenNode(sx, sy, r0x - sx, r0y - sy, r1x - sx, r1y - sy)
    val out = ArrayList<PenNode>(n + 1)
    for (i in 0 until n) { out += if (i == ia) na else if (i == ib) nb else nodes[i]; if (i == ia) out += mid }
    // ib == 0 (segmen penutup): titik tengah sudah di akhir daftar, urutan jalur tetap benar
    return out
}

/** Gagang otomatis halus untuk titik i (arah = tetangga sebelum -> sesudah, panjang 1/6 jarak). */
fun penSmoothAt(nodes: List<PenNode>, i: Int): PenNode {
    val n = nodes.size; val a = nodes[i]; if (n < 3) return a.copy(ix = 0.0, iy = 0.0, ox = 0.0, oy = 0.0)
    val p = nodes[(i + n - 1) % n]; val q = nodes[(i + 1) % n]
    val dx = (q.x - p.x) / 6.0; val dy = (q.y - p.y) / 6.0
    return a.copy(ix = -dx, iy = -dy, ox = dx, oy = dy)
}
fun penSharpAt(nodes: List<PenNode>, i: Int): PenNode = nodes[i].copy(ix = 0.0, iy = 0.0, ox = 0.0, oy = 0.0)
fun penIsSmooth(a: PenNode) = abs(a.ox) + abs(a.oy) > 1e-6 || abs(a.ix) + abs(a.iy) > 1e-6

/* ---------------- mesh warp ---------------- */

private fun cr(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
    val t2 = t * t; val t3 = t2 * t
    return .5f * (2f * p1 + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 + (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
}

/** Offset warp (Catmull-Rom bikubik, MELEWATI titik kontrol) di koordinat kisi (gu, gv) in [0, c-1]. out = [dx, dy] (pecahan kotak). */
fun warpAt(off: FloatArray, c: Int, gu: Float, gv: Float, out: FloatArray) {
    val i0 = floor(gu).toInt().coerceIn(0, c - 2); val j0 = floor(gv).toInt().coerceIn(0, c - 2)
    val tu = gu - i0; val tv = gv - j0
    for (comp in 0..1) {
        var r0 = 0f; var r1 = 0f; var r2 = 0f; var r3 = 0f
        for (jj in 0..3) {
            val jy = (j0 + jj - 1).coerceIn(0, c - 1)
            val ia = (i0 - 1).coerceIn(0, c - 1); val ib = i0; val ic = i0 + 1; val id = (i0 + 2).coerceIn(0, c - 1)
            val v = cr(off[(jy * c + ia) * 2 + comp], off[(jy * c + ib) * 2 + comp], off[(jy * c + ic) * 2 + comp], off[(jy * c + id) * 2 + comp], tu)
            when (jj) { 0 -> r0 = v; 1 -> r1 = v; 2 -> r2 = v; else -> r3 = v }
        }
        out[comp] = cr(r0, r1, r2, r3, tv)
    }
}

const val WARP_SUB = 12
fun warpGridN(c: Int, sub: Int = WARP_SUB) = (c - 1) * sub + 1

/** Isi buffer vertex mesh: per vertex [u, v, u + dx, v + dy]. `out` minimal warpGridN^2 * 4. */
fun buildWarpMesh(off: FloatArray, c: Int, sub: Int, out: FloatArray) {
    val g = warpGridN(c, sub); val tmp = FloatArray(2); var k = 0
    for (j in 0 until g) {
        val v = j.toFloat() / (g - 1)
        for (i in 0 until g) {
            val u = i.toFloat() / (g - 1)
            warpAt(off, c, u * (c - 1), v * (c - 1), tmp)
            out[k++] = u; out[k++] = v; out[k++] = u + tmp[0]; out[k++] = v + tmp[1]
        }
    }
}

/** Preset warp: offset (2 * c * c) dalam pecahan kotak. */
fun warpPreset(kind: String, c: Int): DoubleArray {
    val out = DoubleArray(c * c * 2)
    for (j in 0 until c) for (i in 0 until c) {
        val x = i.toDouble() / (c - 1); val y = j.toDouble() / (c - 1)
        val dx = x - .5; val dy = y - .5; val r2 = (dx * dx + dy * dy) * 4.0
        val k = (j * c + i) * 2
        when (kind) {
            "bulge" -> { val s = .5 * max(0.0, 1.0 - r2); out[k] = dx * s; out[k + 1] = dy * s }
            "pinch" -> { val s = -.4 * max(0.0, 1.0 - r2); out[k] = dx * s; out[k + 1] = dy * s }
            "wave" -> { out[k] = 0.0; out[k + 1] = .06 * sin(x * 2 * PI * 1.25) }
            "lean" -> { out[k] = (.5 - y) * .28; out[k + 1] = 0.0 }
            "twist" -> {
                val a = 1.1 * max(0.0, 1.0 - sqrt(r2)); val cs = cos(a); val sn = sin(a)
                out[k] = dx * cs - dy * sn - dx; out[k + 1] = dx * sn + dy * cs - dy
            }
        }
        // titik tepi tidak keluar dari -1..1
        out[k] = out[k].coerceIn(-.9, .9); out[k + 1] = out[k + 1].coerceIn(-.9, .9)
    }
    return out
}

/** Resample offset ke kisi baru (bilinear) saat kepadatan diganti. */
fun warpResample(old: List<Double>, oc: Int, nc: Int): List<Double> {
    if (old.size != oc * oc * 2) return List(nc * nc * 2) { 0.0 }
    val out = MutableList(nc * nc * 2) { 0.0 }
    for (j in 0 until nc) for (i in 0 until nc) {
        val gu = i.toDouble() / (nc - 1) * (oc - 1); val gv = j.toDouble() / (nc - 1) * (oc - 1)
        val i0 = floor(gu).toInt().coerceIn(0, oc - 2); val j0 = floor(gv).toInt().coerceIn(0, oc - 2)
        val tu = gu - i0; val tv = gv - j0
        for (comp in 0..1) {
            fun g(ii: Int, jj: Int) = old[(jj * oc + ii) * 2 + comp]
            val a = lerp(g(i0, j0), g(i0 + 1, j0), tu); val b = lerp(g(i0, j0 + 1), g(i0 + 1, j0 + 1), tu)
            out[(j * nc + i) * 2 + comp] = lerp(a, b, tv)
        }
    }
    return out
}
