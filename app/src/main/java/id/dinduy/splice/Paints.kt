package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.*

/* =====================================================================================
 * Paints.kt — teks lebih kaya + fill / stroke shape (data + evaluasi per frame). PURE (tanpa Android).
 *
 * Semua NON-DESTRUKTIF dan opsional: data baru hidup di `TextSpec.ext` / `ShapeSpec.ext` (null = proyek lama, tampil identik).
 *   Teks  : align, letter spacing, line spacing, gradient fill, outline, shadow, animasi, teks di jalur lengkung.
 *   Shape : beberapa fill + beberapa stroke (gradient linear / radial, cap, join, dash), titik vektor (lihat VecPath.kt).
 *
 * Keyframe memakai jalur yang sama dengan properti lain (auto-keyframe, kurva Motion curve, undo). Nama properti (kunci) dibawa id:
 *   f:<fill>:o | a | cx | cy | rad          opacity, sudut (linear), pusat + radius (radial)
 *   f:<fill>:r | g | b                      warna fill solid (0..1)
 *   f:<fill>:<stop>:p | r | g | b | a       posisi + warna titik gradient (0..1)
 *   k:<stroke>:w | o | dl | dg | do         lebar, opacity, panjang dash, celah dash, geser dash
 *   d:<shadow>:x | y | b | o                geser X / Y, blur, opacity
 *   t:ls | t:lh                             letter spacing (em), line spacing (kali ukuran)
 *   n:<node>:x | y | ix | iy | ox | oy      titik vektor (lihat VecPath.kt)
 * Karena memakai id (bukan indeks), tambah / hapus / ubah urutan fill, stroke, dan titik gradient tidak menggeser key yang lain.
 * ===================================================================================== */

/* ================= spec (serializable; semua field baru punya default) ================= */

/** Titik warna gradient. pos 0..1. */
@Serializable data class GStop(val id: String, val pos: Double, val color: Int)

/**
 * Satu fill. kind: solid | linear | radial.
 * linear: ang = arah (derajat, 0 = kiri->kanan, 90 = atas->bawah). radial: (cx, cy) = pusat (pecahan kotak), rad = radius (pecahan sisi terpanjang).
 */
@Serializable data class Fill(
    val id: String, val kind: String = "solid", val color: Int = -1, val stops: List<GStop> = emptyList(),
    val ang: Double = 90.0, val cx: Double = .5, val cy: Double = .5, val rad: Double = .7,
    val op: Double = 1.0, val on: Boolean = true,
)

/** Satu stroke. Lebar dalam satuan lokal shape (shape: ruang 100x100, ikut skala) atau px teks (lebar terlihat di luar huruf). */
@Serializable data class StrokeSpec(
    val id: String, val fill: Fill, val w: Double = 4.0,
    /** butt | round | square */ val cap: String = "round",
    /** miter | round | bevel */ val join: String = "round",
    val miter: Double = 4.0, val dash: Double = 0.0, val gap: Double = 0.0, val doff: Double = 0.0,
    val op: Double = 1.0, val on: Boolean = true,
)

@Serializable data class ShadowSpec(
    val id: String, val color: Int = 0xFF000000.toInt(), val dx: Double = 6.0, val dy: Double = 6.0, val blur: Double = 8.0,
    val op: Double = .6, val on: Boolean = true,
)

/**
 * Animasi teks. unit: char | word | line. style: fade | slide | pop | type (typewriter). dir (slide): up | down | left | right = arah gerak masuk.
 * order: fwd | rev | mid (dari tengah) | rand. Tiap unit mulai `stagger` detik setelah unit sebelumnya dan berjalan `dur` detik dengan kurva [ease].
 * out = true: unit keluar di akhir klip (urutan sama, selesai tepat di ujung klip). dist = jarak slide (kali ukuran huruf).
 */
@Serializable data class TextAnim(
    val unit: String = "char", val style: String = "fade", val dir: String = "up", val order: String = "fwd",
    val dur: Double = .6, val stagger: Double = .05, val ease: Ease = Ease("bezier", listOf(.2, 0.0, 0.0, 1.0)),
    val out: Boolean = false, val dist: Double = .8,
    /** gerak ulang per unit (lihat [TEXT_ANIM_LOOPS]) */ val loop: String = "none", val amp: Double = 1.0, val speed: Double = 1.0,
)

/** Tambahan teks. Ada = klip digambar lewat jalur kaya; null = jalur lama persis. fill == null -> pakai TextSpec.color. */
@Serializable data class TextExt(
    /** left | center | right | justify */ val align: String = "center",
    val ls: Double = 0.0, val lh: Double = 1.1,
    val fill: Fill? = null, val stroke: StrokeSpec? = null, val shadow: ShadowSpec? = null, val anim: TextAnim? = null,
    /** outline digambar di atas fill */ val over: Boolean = false,
    /** jalur lengkung (terbuka); titik = pecahan [TEXT_PATH_REF] px dari pusat. Dipakai bila onPath. */
    val path: List<VNode> = emptyList(), val onPath: Boolean = false,
)

/** Tambahan shape. Ada = fill / stroke diambil dari sini (daftar kosong = tidak digambar), BUKAN dari ShapeSpec.fill / stroke lama. */
@Serializable data class ShapeExt(
    val fills: List<Fill> = emptyList(), val strokes: List<StrokeSpec> = emptyList(),
    /** shape == "path": titik vektor (pecahan kotak dari pusat) dan apakah jalur tertutup */
    val vp: List<VNode> = emptyList(), val closed: Boolean = true,
    /** urutan gambar id fill + stroke, bawah -> atas. Kosong = semua fill lalu semua stroke (proyek lama). */
    val order: List<String> = emptyList(),
)

/* ================= evaluasi (satu waktu) ================= */

class FillNow(val kind: Int, val colors: IntArray, val pos: FloatArray, val ang: Float, val cx: Float, val cy: Float, val rad: Float, val op: Float)
class StrokeNow(val fill: FillNow, val w: Float, val cap: Int, val join: Int, val miter: Float, val dash: Float, val gap: Float, val doff: Float, val op: Float)
class ShadowNow(val color: Int, val dx: Float, val dy: Float, val blur: Float, val op: Float)

class TextStyleNow(
    /** 0 kiri, 1 tengah, 2 kanan, 3 justify */ val align: Int, val ls: Float, val lh: Float,
    val fill: FillNow?, val stroke: StrokeNow?, val shadow: ShadowNow?, val path: List<PenNode>?, val anim: TextAnim?,
    /** waktu lokal klip + durasinya (untuk animasi) */ val tl: Double, val dur: Double,
    val over: Boolean = false,
)
class ShapeStyleNow(val fills: List<FillNow>, val strokes: List<StrokeNow>, val nodes: List<PenNode>?, val closed: Boolean, val seq: List<Any> = fills + strokes) {
    /** jumlah fill yang berada DI ATAS stroke ke-[k] (0 = stroke di atas semua fill) */
    fun fillsAbove(k: Int) = seq.dropWhile { it !== strokes[k] }.count { it is FillNow }
}

fun paintOrder(x: ShapeExt): List<String> {
    val all = x.fills.map { it.id } + x.strokes.map { it.id }
    return x.order.filter { it in all } + all.filter { it !in x.order }
}

/** Gaya hasil evaluasi satu layer teks / shape. [sig] berubah bila SALAH SATU nilai yang memengaruhi gambar berubah (kunci cache raster GL). */
class StyleFrame(val text: TextStyleNow?, val shape: ShapeStyleNow?, val sig: Long)

internal class Sig {
    var h = 1469598103934665603L
    fun l(v: Long): Sig { h = (h xor v) * 1099511628211L; return this }
    fun d(v: Double): Sig = l(java.lang.Double.doubleToLongBits(v))
    fun f(v: Float): Sig = l(java.lang.Float.floatToIntBits(v).toLong())
    fun i(v: Int): Sig = l(v.toLong())
    fun s(v: String): Sig = l(v.hashCode().toLong())
    /** 52 bit rendah: aman disimpan di Double tanpa kehilangan presisi */
    fun out(): Long = h and 0xFFFFFFFFFFFFFL
}

private fun ev(c: Clip, key: String, base: Double, tl: Double): Double = if (c.kf[key].isNullOrEmpty()) base else evalProp(c, key, tl)

private fun chanV(c: Clip, key: String, base: Int, shift: Int, tl: Double): Int =
    if (c.kf[key].isNullOrEmpty()) (base ushr shift) and 255 else (evalProp(c, key, tl) * 255.0).roundToInt().coerceIn(0, 255)

private fun colorAt(c: Clip, prefix: String, base: Int, alphaKey: Boolean, tl: Double): Int {
    val r = chanV(c, "$prefix:r", base, 16, tl); val g = chanV(c, "$prefix:g", base, 8, tl); val b = chanV(c, "$prefix:b", base, 0, tl)
    val a = if (alphaKey) chanV(c, "$prefix:a", base, 24, tl) else (base ushr 24) and 255
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}

private class StopV(val p: Double, val col: Int)

fun fillNow(c: Clip, f: Fill, tl: Double): FillNow? {
    if (!f.on) return null
    val op = ev(c, "f:${f.id}:o", f.op, tl).coerceIn(0.0, 1.0).toFloat()
    if (op <= .001f) return null
    if (f.kind == "solid" || f.stops.size < 2) {
        val col = if (f.kind == "solid") colorAt(c, "f:${f.id}", f.color, false, tl) else (f.stops.firstOrNull()?.color ?: f.color)
        return FillNow(0, intArrayOf(col), floatArrayOf(0f), 0f, .5f, .5f, .7f, op)
    }
    val sv = f.stops.map { s -> StopV(ev(c, "f:${f.id}:${s.id}:p", s.pos, tl).coerceIn(0.0, 1.0), colorAt(c, "f:${f.id}:${s.id}", s.color, true, tl)) }.sortedBy { it.p }
    val cols = IntArray(sv.size) { sv[it].col }; val pos = FloatArray(sv.size) { sv[it].p.toFloat() }
    return if (f.kind == "radial")
        FillNow(2, cols, pos, 0f, ev(c, "f:${f.id}:cx", f.cx, tl).toFloat(), ev(c, "f:${f.id}:cy", f.cy, tl).toFloat(), ev(c, "f:${f.id}:rad", f.rad, tl).coerceIn(.02, 4.0).toFloat(), op)
    else FillNow(1, cols, pos, ev(c, "f:${f.id}:a", f.ang, tl).toFloat(), .5f, .5f, .7f, op)
}

fun strokeNow(c: Clip, s: StrokeSpec, tl: Double): StrokeNow? {
    if (!s.on) return null
    val w = ev(c, "k:${s.id}:w", s.w, tl).coerceAtLeast(0.0)
    if (w < .01) return null
    val fl = fillNow(c, s.fill, tl) ?: return null
    val op = ev(c, "k:${s.id}:o", s.op, tl).coerceIn(0.0, 1.0).toFloat()
    if (op <= .001f) return null
    val cap = when (s.cap) { "butt" -> 0; "square" -> 2; else -> 1 }
    val join = when (s.join) { "miter" -> 0; "bevel" -> 2; else -> 1 }
    val dash = if (s.dash > 0.0) ev(c, "k:${s.id}:dl", s.dash, tl).coerceAtLeast(.1) else 0.0
    val gap = if (s.dash > 0.0) ev(c, "k:${s.id}:dg", s.gap, tl).coerceAtLeast(.0) else 0.0
    val doff = if (s.dash > 0.0) ev(c, "k:${s.id}:do", s.doff, tl) else 0.0
    return StrokeNow(fl, w.toFloat(), cap, join, s.miter.coerceIn(1.0, 20.0).toFloat(), dash.toFloat(), gap.toFloat(), doff.toFloat(), op)
}

fun shadowNow(c: Clip, d: ShadowSpec, tl: Double): ShadowNow? {
    if (!d.on) return null
    val op = ev(c, "d:${d.id}:o", d.op, tl).coerceIn(0.0, 1.0).toFloat()
    if (op <= .001f) return null
    return ShadowNow(d.color, ev(c, "d:${d.id}:x", d.dx, tl).toFloat(), ev(c, "d:${d.id}:y", d.dy, tl).toFloat(), ev(c, "d:${d.id}:b", d.blur, tl).coerceAtLeast(0.0).toFloat(), op)
}

private fun Sig.fill(f: FillNow?): Sig {
    if (f == null) return i(-1)
    i(f.kind).f(f.op).f(f.ang).f(f.cx).f(f.cy).f(f.rad)
    for (v in f.colors) i(v); for (v in f.pos) f(v)
    return this
}
private fun Sig.stroke(s: StrokeNow?): Sig {
    if (s == null) return i(-2)
    fill(s.fill).f(s.w).i(s.cap).i(s.join).f(s.miter).f(s.dash).f(s.gap).f(s.doff).f(s.op)
    return this
}
private fun Sig.nodes(n: List<PenNode>?): Sig {
    if (n == null) return i(-3)
    for (p in n) d(p.x).d(p.y).d(p.ix).d(p.iy).d(p.ox).d(p.oy)
    return i(n.size)
}

/** Gaya layer teks / shape pada waktu lokal tl, atau null untuk klip lama (tanpa data baru) = jalur gambar lama persis. */
fun styleAt(c: Clip, tl: Double, anim: Double = tl): StyleFrame? {
    val tx = c.tx?.ext
    if (c.type == "text" && tx != null) {
        val fill = tx.fill?.let { fillNow(c, it, tl) }
        val stroke = tx.stroke?.let { strokeNow(c, it, tl) }
        val shadow = tx.shadow?.let { shadowNow(c, it, tl) }
        val path = if (tx.onPath && tx.path.size >= 2) nodesAtList(c, tx.path, tl) else null
        val align = when (tx.align) { "left" -> 0; "right" -> 2; "justify" -> 3; else -> 1 }
        val st = TextStyleNow(align, ev(c, "t:ls", tx.ls, tl).toFloat(), ev(c, "t:lh", tx.lh, tl).coerceIn(.3, 4.0).toFloat(), fill, stroke, shadow, path, tx.anim, anim, c.dur, tx.over)
        val g = Sig().i(align).f(st.ls).f(st.lh).fill(fill).stroke(stroke).nodes(path).i(if (tx.over) 1 else 0)
        if (shadow != null) g.i(shadow.color).f(shadow.dx).f(shadow.dy).f(shadow.blur).f(shadow.op) else g.i(-4)
        val an = tx.anim
        if (an != null) g.s(an.unit).s(an.style).s(an.dir).s(an.order).s(an.loop).d(an.amp).d(an.speed).d(an.dur).d(an.stagger).d(an.dist).i(if (an.out) 1 else 0).d(anim).d(c.dur).s(an.ease.t).d(an.ease.z).also { s -> an.ease.p.forEach { s.d(it) } }
        return StyleFrame(st, null, g.out())
    }
    val sh = c.sh; val sx = sh?.ext
    if (c.type == "shape" && sh != null && sx != null) {
        val fm = sx.fills.associate { it.id to fillNow(c, it, tl) }
        val sm = sx.strokes.associate { it.id to strokeNow(c, it, tl) }
        val fills = sx.fills.mapNotNull { fm[it.id] }
        val strokes = sx.strokes.mapNotNull { sm[it.id] }
        val seq = paintOrder(sx).mapNotNull { fm[it] ?: sm[it] }
        val nodes = if (sh.shape == "path") nodesAtList(c, sx.vp, tl) else null
        val g = Sig().nodes(nodes).i(if (sx.closed) 1 else 0).i(fills.size).i(strokes.size)
        for (f in fills) g.fill(f); for (s in strokes) g.stroke(s)
        for (p in seq) g.i(if (p is StrokeNow) 1 else 0)
        return StyleFrame(null, ShapeStyleNow(fills, strokes, nodes, sx.closed, seq), g.out())
    }
    return null
}

/* ================= pencarian & ubah (per id) ================= */

fun findFill(c: Clip, fid: String): Fill? {
    val e = c.tx?.ext
    if (e != null) { if (e.fill?.id == fid) return e.fill; val sf = e.stroke?.fill; if (sf != null && sf.id == fid) return sf }
    val x = c.sh?.ext
    if (x != null) { x.fills.firstOrNull { it.id == fid }?.let { return it }; x.strokes.firstOrNull { it.fill.id == fid }?.let { return it.fill } }
    return null
}
fun findStroke(c: Clip, kid: String): StrokeSpec? {
    c.tx?.ext?.stroke?.let { if (it.id == kid) return it }
    return c.sh?.ext?.strokes?.firstOrNull { it.id == kid }
}
fun findShadow(c: Clip, did: String): ShadowSpec? = c.tx?.ext?.shadow?.takeIf { it.id == did }

fun mapFill(c: Clip, fid: String, f: (Fill) -> Fill): Clip {
    var out = c
    val tx = out.tx; val e = tx?.ext
    if (tx != null && e != null) {
        val ne = e.copy(
            fill = e.fill?.let { if (it.id == fid) f(it) else it },
            stroke = e.stroke?.let { s -> if (s.fill.id == fid) s.copy(fill = f(s.fill)) else s },
        )
        out = out.copy(tx = tx.copy(ext = ne))
    }
    val sh = out.sh; val x = sh?.ext
    if (sh != null && x != null) {
        val nx = x.copy(
            fills = x.fills.map { if (it.id == fid) f(it) else it },
            strokes = x.strokes.map { s -> if (s.fill.id == fid) s.copy(fill = f(s.fill)) else s },
        )
        out = out.copy(sh = sh.copy(ext = nx))
    }
    return out
}

fun mapStroke(c: Clip, kid: String, f: (StrokeSpec) -> StrokeSpec): Clip {
    var out = c
    val tx = out.tx; val e = tx?.ext
    if (tx != null && e != null && e.stroke != null && e.stroke.id == kid) out = out.copy(tx = tx.copy(ext = e.copy(stroke = f(e.stroke))))
    val sh = out.sh; val x = sh?.ext
    if (sh != null && x != null) out = out.copy(sh = sh.copy(ext = x.copy(strokes = x.strokes.map { if (it.id == kid) f(it) else it })))
    return out
}

fun mapShadow(c: Clip, did: String, f: (ShadowSpec) -> ShadowSpec): Clip {
    val tx = c.tx; val e = tx?.ext ?: return c
    val s = e.shadow ?: return c
    if (tx == null || s.id != did) return c
    return c.copy(tx = tx.copy(ext = e.copy(shadow = f(s))))
}

private fun ch(col: Int, shift: Int): Double = ((col ushr shift) and 255) / 255.0
private fun withCh(col: Int, shift: Int, v: Double): Int {
    val n = (v * 255.0).roundToInt().coerceIn(0, 255)
    return (col and (255 shl shift).inv()) or (n shl shift)
}

fun isStyleKey(k: String): Boolean = k.length > 2 && k[1] == ':' && (k[0] == 'f' || k[0] == 'k' || k[0] == 'd' || k[0] == 'n' || k[0] == 't')

/** Nilai dasar properti gaya (dipanggil baseOf). Id tak dikenal -> 0. */
fun styleBase(c: Clip, k: String): Double {
    val p = k.split(':')
    when (p[0]) {
        "f" -> {
            val f = findFill(c, p.getOrNull(1) ?: return 0.0) ?: return 0.0
            if (p.size == 3) return when (p[2]) {
                "o" -> f.op; "a" -> f.ang; "cx" -> f.cx; "cy" -> f.cy; "rad" -> f.rad
                "r" -> ch(f.color, 16); "g" -> ch(f.color, 8); "b" -> ch(f.color, 0); else -> 0.0
            }
            if (p.size == 4) {
                val s = f.stops.firstOrNull { it.id == p[2] } ?: return 0.0
                return when (p[3]) { "p" -> s.pos; "r" -> ch(s.color, 16); "g" -> ch(s.color, 8); "b" -> ch(s.color, 0); "a" -> ch(s.color, 24); else -> 0.0 }
            }
        }
        "k" -> {
            val s = findStroke(c, p.getOrNull(1) ?: return 0.0) ?: return 0.0
            return when (p.getOrNull(2)) { "w" -> s.w; "o" -> s.op; "dl" -> s.dash; "dg" -> s.gap; "do" -> s.doff; else -> 0.0 }
        }
        "d" -> {
            val s = findShadow(c, p.getOrNull(1) ?: return 0.0) ?: return 0.0
            return when (p.getOrNull(2)) { "x" -> s.dx; "y" -> s.dy; "b" -> s.blur; "o" -> s.op; else -> 0.0 }
        }
        "n" -> {
            val n = findNode(c, p.getOrNull(1) ?: return 0.0) ?: return 0.0
            return when (p.getOrNull(2)) { "x" -> n.x; "y" -> n.y; "ix" -> n.ix; "iy" -> n.iy; "ox" -> n.ox; "oy" -> n.oy; else -> 0.0 }
        }
        "t" -> {
            val e = c.tx?.ext ?: return 0.0
            return when (p.getOrNull(1)) { "ls" -> e.ls; "lh" -> e.lh; else -> 0.0 }
        }
    }
    return 0.0
}

fun styleSetBase(c: Clip, k: String, v: Double): Clip {
    val p = k.split(':')
    when (p[0]) {
        "f" -> {
            val id = p.getOrNull(1) ?: return c
            if (p.size == 3) return mapFill(c, id) { f ->
                when (p[2]) {
                    "o" -> f.copy(op = v); "a" -> f.copy(ang = v); "cx" -> f.copy(cx = v); "cy" -> f.copy(cy = v); "rad" -> f.copy(rad = v)
                    "r" -> f.copy(color = withCh(f.color, 16, v)); "g" -> f.copy(color = withCh(f.color, 8, v)); "b" -> f.copy(color = withCh(f.color, 0, v))
                    else -> f
                }
            }
            if (p.size == 4) return mapFill(c, id) { f ->
                f.copy(stops = f.stops.map { s ->
                    if (s.id != p[2]) s else when (p[3]) {
                        "p" -> s.copy(pos = v.coerceIn(0.0, 1.0)); "r" -> s.copy(color = withCh(s.color, 16, v)); "g" -> s.copy(color = withCh(s.color, 8, v))
                        "b" -> s.copy(color = withCh(s.color, 0, v)); "a" -> s.copy(color = withCh(s.color, 24, v)); else -> s
                    }
                })
            }
        }
        "k" -> return mapStroke(c, p.getOrNull(1) ?: return c) { s ->
            when (p.getOrNull(2)) { "w" -> s.copy(w = v); "o" -> s.copy(op = v); "dl" -> s.copy(dash = v); "dg" -> s.copy(gap = v); "do" -> s.copy(doff = v); else -> s }
        }
        "d" -> return mapShadow(c, p.getOrNull(1) ?: return c) { s ->
            when (p.getOrNull(2)) { "x" -> s.copy(dx = v); "y" -> s.copy(dy = v); "b" -> s.copy(blur = v); "o" -> s.copy(op = v); else -> s }
        }
        "n" -> return mapNode(c, p.getOrNull(1) ?: return c) { n ->
            when (p.getOrNull(2)) { "x" -> n.copy(x = v); "y" -> n.copy(y = v); "ix" -> n.copy(ix = v); "iy" -> n.copy(iy = v); "ox" -> n.copy(ox = v); "oy" -> n.copy(oy = v); else -> n }
        }
        "t" -> {
            val tx = c.tx; val e = tx?.ext
            if (tx != null && e != null) return when (p.getOrNull(1)) {
                "ls" -> c.copy(tx = tx.copy(ext = e.copy(ls = v))); "lh" -> c.copy(tx = tx.copy(ext = e.copy(lh = v))); else -> c
            }
        }
    }
    return c
}

/* ================= daftar kunci aktif ================= */

fun fillKeys(f: Fill): List<String> {
    val o = "f:${f.id}:o"
    return when (f.kind) {
        "linear" -> listOf(o, "f:${f.id}:a") + f.stops.flatMap { s -> listOf("p", "r", "g", "b", "a").map { "f:${f.id}:${s.id}:$it" } }
        "radial" -> listOf(o, "f:${f.id}:cx", "f:${f.id}:cy", "f:${f.id}:rad") + f.stops.flatMap { s -> listOf("p", "r", "g", "b", "a").map { "f:${f.id}:${s.id}:$it" } }
        else -> listOf(o, "f:${f.id}:r", "f:${f.id}:g", "f:${f.id}:b")
    }
}

fun strokeKeys(s: StrokeSpec): List<String> =
    listOf("k:${s.id}:w", "k:${s.id}:o") + (if (s.dash > 0.0) listOf("k:${s.id}:dl", "k:${s.id}:dg", "k:${s.id}:do") else emptyList()) + fillKeys(s.fill)

fun shadowKeys(d: ShadowSpec): List<String> = listOf("x", "y", "b", "o").map { "d:${d.id}:$it" }

/** Properti keyable gaya yang SEDANG relevan untuk klip ini (ikut keyedProps). */
fun styleKeys(c: Clip): List<String> {
    val out = ArrayList<String>()
    val e = c.tx?.ext
    if (e != null) {
        out += "t:ls"; out += "t:lh"
        e.fill?.let { out += fillKeys(it) }; e.stroke?.let { out += strokeKeys(it) }; e.shadow?.let { out += shadowKeys(it) }
    }
    val sh = c.sh; val x = sh?.ext
    if (sh != null && x != null) {
        x.fills.forEach { out += fillKeys(it) }; x.strokes.forEach { out += strokeKeys(it) }
        if (sh.shape == "path") x.vp.forEach { out += nodeKeys(it) }
    }
    return out
}

/** Buang key gaya yang tidak punya pemilik lagi (fill / stroke / titik / mode yang sudah diganti atau dihapus). */
fun pruneStyle(c: Clip): Clip {
    if (c.kf.isEmpty()) return c
    val valid = styleKeys(c).toHashSet()
    val bad = c.kf.keys.filter { isStyleKey(it) && it !in valid }
    return if (bad.isEmpty()) c else c.copy(kf = c.kf.filterKeys { it !in bad })
}

/* ================= membuat data kaya (materialize) ================= */

fun solidFill(color: Int, id: String = uid("f")) = Fill(id, "solid", color)

/** Buat `ext` teks bila belum ada (tampilan tidak berubah: semua field baru netral). */
fun richText(c: Clip): Clip {
    val tx = c.tx ?: return c
    return if (tx.ext != null) c else c.copy(tx = tx.copy(ext = TextExt()))
}

/**
 * Buat `ext` shape bila belum ada, dengan memindahkan fill / stroke lama ke daftar baru. Key lebar stroke lama ("sw") ikut pindah ke key stroke baru,
 * jadi animasi lama tetap hidup. Tampilan tidak berubah.
 */
fun richShape(c: Clip): Clip {
    val sh = c.sh ?: return c
    if (sh.ext != null) return c
    val def = SHAPES[sh.shape]
    // id tetap (bukan acak): tampilan virtual di UI dan data nyata setelah diedit memakai id yang sama
    val fills = listOf(solidFill(sh.fill, "f0"))
    val sw = if (def?.starStroke == true) 6.0 else sh.sw
    val stroke = sh.stroke?.let { StrokeSpec("k0", solidFill(it, "k0f"), w = if (sw > 0.0) sw else 4.0) }
    var kf = c.kf
    val swKeys = kf["sw"]
    if (swKeys != null) {
        kf = kf - "sw"
        if (stroke != null) kf = kf + ("k:${stroke.id}:w" to swKeys)
    }
    return c.copy(kf = kf, sh = sh.copy(ext = ShapeExt(fills = fills, strokes = if (stroke != null) listOf(stroke) else emptyList())))
}

/* ================= operasi fill ================= */

private fun rgbToHsv(argb: Int): DoubleArray {
    val r = ((argb shr 16) and 255) / 255.0; val g = ((argb shr 8) and 255) / 255.0; val b = (argb and 255) / 255.0
    val mx = max(r, max(g, b)); val mn = min(r, min(g, b)); val d = mx - mn
    val h = when {
        d < 1e-9 -> 0.0
        mx == r -> 60.0 * (((g - b) / d) % 6.0)
        mx == g -> 60.0 * ((b - r) / d + 2.0)
        else -> 60.0 * ((r - g) / d + 4.0)
    }
    return doubleArrayOf((h + 360.0) % 360.0, if (mx < 1e-9) 0.0 else d / mx, mx)
}
private fun hsvToRgb(h: Double, s: Double, v: Double, a: Int): Int {
    val c = v * s; val x = c * (1 - abs((h / 60.0) % 2.0 - 1)); val m = v - c
    val (r, g, b) = when {
        h < 60 -> Triple(c, x, 0.0); h < 120 -> Triple(x, c, 0.0); h < 180 -> Triple(0.0, c, x)
        h < 240 -> Triple(0.0, x, c); h < 300 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
    }
    fun q(f: Double) = ((f + m) * 255.0).roundToInt().coerceIn(0, 255)
    return (a shl 24) or (q(r) shl 16) or (q(g) shl 8) or q(b)
}

/** Warna pasangan yang enak dipandang untuk titik gradient kedua: putar hue, jaga kecerahan terbaca. */
fun partnerColor(argb: Int): Int {
    val hsv = rgbToHsv(argb)
    return if (hsv[1] < .12) hsvToRgb(215.0, .75, .95, 255)
    else hsvToRgb((hsv[0] + 55.0) % 360.0, (hsv[1] * .9).coerceIn(.35, 1.0), if (hsv[2] < .5) .85 else (hsv[2] * .95).coerceAtLeast(.6), 255)
}

/** Warna gradient (nilai dasar, tanpa keyframe) pada posisi pos. */
fun gradientColorAt(stops: List<GStop>, pos: Double): Int {
    if (stops.isEmpty()) return -1
    val s = stops.sortedBy { it.pos }
    if (pos <= s.first().pos) return s.first().color
    if (pos >= s.last().pos) return s.last().color
    var i = 0; while (i < s.size - 2 && pos >= s[i + 1].pos) i++
    val a = s[i]; val b = s[i + 1]; val u = ((pos - a.pos) / max(1e-9, b.pos - a.pos)).coerceIn(0.0, 1.0)
    fun mix(sh: Int): Int = ((((a.color ushr sh) and 255) * (1 - u)) + (((b.color ushr sh) and 255) * u)).roundToInt().coerceIn(0, 255)
    return (mix(24) shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}

/** Ganti jenis fill (solid / linear / radial). Ke gradient: titik warna dibuat dari warna sekarang; key jenis lama dibuang. */
fun setFillKind(c: Clip, fid: String, kind: String): Clip {
    val cur = findFill(c, fid) ?: return c
    if (cur.kind == kind) return c
    val base: Int = if (cur.kind == "solid") cur.color else (cur.stops.firstOrNull()?.color ?: cur.color)
    val out = mapFill(c, fid) { f ->
        when (kind) {
            "solid" -> f.copy(kind = "solid", color = if (f.stops.isNotEmpty()) f.stops.first().color else f.color)
            else -> {
                val stops = if (f.stops.size >= 2) f.stops else listOf(GStop(uid("g"), 0.0, base), GStop(uid("g"), 1.0, partnerColor(base)))
                f.copy(kind = kind, stops = stops, color = base)
            }
        }
    }
    return pruneStyle(out)
}

fun addStop(c: Clip, fid: String, pos: Double): Pair<Clip, String?> {
    val f = findFill(c, fid) ?: return c to null
    if (f.stops.size >= 8) return c to null
    val id = uid("g")
    val col = gradientColorAt(f.stops, pos)
    return mapFill(c, fid) { it.copy(stops = (it.stops + GStop(id, pos.coerceIn(0.0, 1.0), col)).sortedBy { s -> s.pos }) } to id
}

fun removeStop(c: Clip, fid: String, sid: String): Clip {
    val f = findFill(c, fid) ?: return c
    if (f.stops.size <= 2) return c
    return pruneStyle(mapFill(c, fid) { it.copy(stops = it.stops.filter { s -> s.id != sid }) })
}

/** Fill baru untuk shape: warna diambil dari palet; urutan = lapisan paling atas. */
fun addShapeFill(c0: Clip, color: Int): Pair<Clip, String> {
    val c = richShape(c0); val sh = c.sh ?: return c to ""
    val x = sh.ext ?: return c to ""
    val f = solidFill(color)
    return c.copy(sh = sh.copy(ext = x.copy(fills = x.fills + f))) to f.id
}

fun removeShapeFill(c: Clip, fid: String): Clip {
    val sh = c.sh ?: return c; val x = sh.ext ?: return c
    return pruneStyle(c.copy(sh = sh.copy(ext = x.copy(fills = x.fills.filter { it.id != fid }))))
}

fun addShapeStroke(c0: Clip, color: Int): Pair<Clip, String> {
    val c = richShape(c0); val sh = c.sh ?: return c to ""
    val x = sh.ext ?: return c to ""
    val s = StrokeSpec(uid("k"), solidFill(color), w = 4.0)
    return c.copy(sh = sh.copy(ext = x.copy(strokes = x.strokes + s))) to s.id
}

fun removeShapeStroke(c: Clip, kid: String): Clip {
    val sh = c.sh ?: return c; val x = sh.ext ?: return c
    return pruneStyle(c.copy(sh = sh.copy(ext = x.copy(strokes = x.strokes.filter { it.id != kid }))))
}

/** Pindah fill / stroke satu lapis (dir -1 = ke bawah, +1 = ke atas), bebas lintas jenis. */
fun moveShapePaint(c: Clip, id: String, dir: Int): Clip {
    val sh = c.sh ?: return c; val x = sh.ext ?: return c
    val o = paintOrder(x).toMutableList()
    val i = o.indexOf(id); if (i < 0) return c
    val j = (i + dir).coerceIn(0, o.size - 1); if (j == i) return c
    o.add(j, o.removeAt(i))
    return c.copy(sh = sh.copy(ext = x.copy(fills = x.fills.sortedBy { o.indexOf(it.id) }, strokes = x.strokes.sortedBy { o.indexOf(it.id) }, order = o)))
}

/* ---- teks: fill / outline / shadow ---- */

fun setTextFill(c0: Clip, f: Fill?): Clip {
    val c = richText(c0); val tx = c.tx ?: return c; val e = tx.ext ?: return c
    val col = f?.let { if (it.kind == "solid") it.color else it.stops.firstOrNull()?.color ?: it.color }
    return pruneStyle(c.copy(tx = tx.copy(color = col ?: tx.color, ext = e.copy(fill = f))))
}

fun setTextStroke(c0: Clip, s: StrokeSpec?): Clip {
    val c = richText(c0); val tx = c.tx ?: return c; val e = tx.ext ?: return c
    return pruneStyle(c.copy(tx = tx.copy(ext = e.copy(stroke = s))))
}

fun setTextShadow(c0: Clip, s: ShadowSpec?): Clip {
    val c = richText(c0); val tx = c.tx ?: return c; val e = tx.ext ?: return c
    return pruneStyle(c.copy(tx = tx.copy(ext = e.copy(shadow = s))))
}

fun setTextExt(c0: Clip, f: (TextExt) -> TextExt): Clip {
    val c = richText(c0); val tx = c.tx ?: return c; val e = tx.ext ?: return c
    return pruneStyle(c.copy(tx = tx.copy(ext = f(e))))
}

/** Fill teks yang berlaku sekarang (ext.fill, atau warna solid lama). */
fun textFillOf(c: Clip): Fill {
    val tx = c.tx ?: return solidFill(-1, "f0")
    return tx.ext?.fill ?: solidFill(tx.color, "f0")
}
