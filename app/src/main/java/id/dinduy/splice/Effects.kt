package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.abs

/* =====================================================================================
 * Effects.kt — tumpukan efek (stack) per klip / group / shape / teks. PURE (tanpa Android).
 *
 * Urutan list = urutan render (indeks 0 diterapkan lebih dulu). Parameter keyable memakai
 * jalur yang sama dengan properti lain, dengan nama "e:<idEfek>:<param>".
 * Efek yang dimatikan atau bernilai netral tidak ikut dirender.
 * ===================================================================================== */

/** [ref] = LUT yang dipakai (efek Filter / LUT), lihat LutStore. Proyek lama: kosong. */
@Serializable data class Effect(val id: String, val type: String, val on: Boolean = true, val p: Map<String, Double> = emptyMap(), val ref: String = "")

/** [def] = nilai netral (titik reset slider), [init] = nilai saat efek baru ditambahkan. */
class EfxParam(val k: String, val label: String, val min: Double, val max: Double, val step: Double, val def: Double, val init: Double = def,
               /** format efek katalog: p | d | x | i | f | c=A,B,C (lihat FxCatalog.kt); "" = efek bawaan */ val fmt: String = "",
               /** grup wizard di sheet efek; "" = satu rel */ val group: String = "")
class EfxDef(val type: String, val name: String, val params: List<EfxParam>)

const val EFX_BLUR = "blur"
const val EFX_BC = "bc"
const val EFX_COLOR = "col"
const val EFX_FILTER = "flt"
const val EFX_CURVE = "crv"
const val EFX_LUT = "lut"
const val EFX_MAX = 12

val EFX_DEFS: List<EfxDef> = listOf(
    EfxDef(EFX_BLUR, "Blur", listOf(EfxParam("rad", "Blur radius", 0.0, 100.0, 1.0, 0.0, 16.0))),
    // urutan parameter Light dan Color = urutan array yang dibaca shader dan ColorGrade.kt
    EfxDef(EFX_BC, "Light", listOf(
        EfxParam("ex", "Exposure", -2.0, 2.0, .01, 0.0),
        EfxParam("br", "Brightness", -1.0, 1.0, .01, 0.0),
        EfxParam("ct", "Contrast", 0.0, 2.0, .01, 1.0),
        EfxParam("hi", "Highlights", -1.0, 1.0, .01, 0.0),
        EfxParam("sd", "Shadows", -1.0, 1.0, .01, 0.0),
    )),
    EfxDef(EFX_COLOR, "Color", listOf(
        EfxParam("sat", "Saturation", 0.0, 2.0, .01, 1.0),
        EfxParam("vib", "Vibrance", -1.0, 1.0, .01, 0.0),
        EfxParam("hue", "Hue", -180.0, 180.0, 1.0, 0.0),
        EfxParam("tmp", "Temperature", -1.0, 1.0, .01, 0.0),
        EfxParam("tnt", "Tint", -1.0, 1.0, .01, 0.0),
    )),
    EfxDef(EFX_FILTER, "Filter", listOf(EfxParam("amt", "Strength", 0.0, 1.0, .01, 0.0, 1.0))),
    // per kanal: nilai y tiap titik, lalu posisi x-nya (urutan ini dibaca curveTable)
    EfxDef(EFX_CURVE, "Curves", CURVE_CHANNELS.flatMap { ch ->
        val name = if (ch == "m") "All" else ch.uppercase()
        listOf("" to "level", "x" to "position").flatMap { (axis, what) ->
            List(CURVE_PTS) { i -> EfxParam("$ch$axis$i", "$name curve ${i + 1} $what", 0.0, 1.0, .01, i / (CURVE_PTS - 1.0)) }
        }
    }),
    EfxDef(EFX_LUT, "LUT", listOf(EfxParam("amt", "Strength", 0.0, 1.0, .01, 0.0, 1.0))),
) + FX_CATALOG.map { EfxDef(it.type, it.name, it.params) }
private val EFX_BY_TYPE: Map<String, EfxDef> by lazy { EFX_DEFS.associateBy { it.type } }
fun efxDef(type: String): EfxDef? = EFX_BY_TYPE[type]

fun efxKey(id: String, param: String) = "e:$id:$param"
fun isEfxKey(k: String) = k.startsWith("e:")
private fun efxIdOf(k: String) = k.substring(2, k.lastIndexOf(':'))
private fun efxParamName(k: String) = k.substring(k.lastIndexOf(':') + 1)

fun efxOf(c: Clip, k: String): Effect? { if (!isEfxKey(k)) return null; val id = efxIdOf(k); return c.efx.firstOrNull { it.id == id } }
fun efxParam(c: Clip, k: String): EfxParam? {
    val e = efxOf(c, k) ?: return null; val n = efxParamName(k)
    return efxDef(e.type)?.params?.firstOrNull { it.k == n }
}

fun efxKeys(c: Clip): List<String> =
    if (c.efx.isEmpty()) emptyList() else c.efx.flatMap { e -> efxDef(e.type)?.params.orEmpty().map { efxKey(e.id, it.k) } }

fun efxBase(c: Clip, k: String): Double = efxOf(c, k)?.p?.get(efxParamName(k)) ?: efxParam(c, k)?.def ?: 0.0

fun efxSetBase(c: Clip, k: String, v: Double): Clip {
    val id = efxIdOf(k); val n = efxParamName(k)
    return c.copy(efx = c.efx.map { if (it.id == id) it.copy(p = it.p + (n to v)) else it })
}

/* ---------------- operasi stack ---------------- */

fun addEfx(c: Clip, type: String, id: String = uid("e")): Clip {
    val d = efxDef(type) ?: return c
    if (c.efx.size >= EFX_MAX) return c
    val ref = if (type == EFX_FILTER) presetRef(COLOR_PRESETS.first().id) else ""
    return c.copy(efx = c.efx + Effect(id, type, true, d.params.associate { it.k to it.init }, ref))
}

/** Klip sudah punya keyframe: efek baru hanya berlaku di key pada playhead, key lain bernilai netral (memudar antar key). */
fun keyNewEfx(c: Clip, id: String, tNow: Double): Clip {
    val times = kfTimes(c); val tl = tNow - c.start
    if (!isArmed(c) || times.isEmpty() || tl < 0 || tl > c.dur) return c
    val e = c.efx.firstOrNull { it.id == id } ?: return c
    var out = c
    for (p in efxDef(e.type)?.params.orEmpty()) {
        if (p.init == p.def) continue
        val k = efxKey(id, p.k)
        for (t in times) out = upsertKf(out, k, t, p.def)
        out = upsertKf(out, k, tl, p.init)
    }
    return out
}

/** Hapus efek beserta semua keyframe-nya. */
fun removeEfx(c: Clip, id: String): Clip =
    c.copy(efx = c.efx.filter { it.id != id }, kf = c.kf.filterKeys { !it.startsWith("e:$id:") })

fun moveEfx(c: Clip, id: String, to: Int): Clip {
    val from = c.efx.indexOfFirst { it.id == id }; if (from < 0) return c
    val t = to.coerceIn(0, c.efx.size - 1); if (t == from) return c
    val a = c.efx.toMutableList(); a.add(t, a.removeAt(from))
    return c.copy(efx = a)
}

fun toggleEfx(c: Clip, id: String): Clip = c.copy(efx = c.efx.map { if (it.id == id) it.copy(on = !it.on) else it })

fun setEfxRef(c: Clip, id: String, ref: String): Clip = c.copy(efx = c.efx.map { if (it.id == id) it.copy(ref = ref) else it })

/* ---------------- titik kurva ---------------- */

const val CURVE_GAP = .02

/** Semua key satu kanal: 5 level lalu 5 posisi. */
fun curveKeys(effectId: String, ch: String): List<String> =
    List(CURVE_PTS) { efxKey(effectId, "$ch$it") } + List(CURVE_PTS) { efxKey(effectId, "${ch}x$it") }

/** Kanal yang sama dengan key kurva [k]; null bila [k] bukan titik kurva. */
fun curveSiblings(c: Clip, k: String): List<String>? {
    val e = efxOf(c, k) ?: return null
    return if (e.type != EFX_CURVE) null else curveKeys(e.id, efxParamName(k).take(1))
}

/**
 * Tulis satu kanal kurva lewat setPropAt (auto-keyframe berlaku). Pada klip armed, kesepuluh key kanal
 * disamakan waktunya supaya easing satu segmen berlaku untuk seluruh bentuk kurva.
 */
fun setCurveChannel(c: Clip, effectId: String, ch: String, ys: List<Double>, xs: List<Double>, tNow: Double): Clip {
    val keys = curveKeys(effectId, ch)
    if (keys.any { autoKeyBlocked(c, it, tNow) }) return c
    val values = ys + xs
    val tl = (tNow - c.start).coerceIn(0.0, c.dur)
    var out = c
    keys.forEachIndexed { j, k -> if (abs(evalProp(out, k, tl) - values[j]) > 1e-9) out = setPropAt(out, k, values[j], tNow) }
    if (keys.any { !out.kf[it].isNullOrEmpty() }) {
        val times = keys.flatMap { out.kf[it].orEmpty().map { q -> q.t } }.distinct()
        for (t in times) for (k in keys) if (kfNear(out, k, t) < 0) out = upsertKf(out, k, t, evalProp(out, k, t))
    }
    return out
}

/** Geser titik [i] ke (x, y); x dijepit di antara tetangganya. */
fun moveCurvePoint(c: Clip, effectId: String, ch: String, i: Int, x: Double, y: Double, tNow: Double): Clip {
    val tl = (tNow - c.start).coerceIn(0.0, c.dur)
    val now = curveKeys(effectId, ch).map { evalProp(c, it, tl) }
    val ys = now.take(CURVE_PTS).toMutableList(); val xs = now.drop(CURVE_PTS).toMutableList()
    val lo = if (i == 0) 0.0 else xs[i - 1] + CURVE_GAP
    val hi = if (i == CURVE_PTS - 1) 1.0 else xs[i + 1] - CURVE_GAP
    xs[i] = x.coerceIn(lo, maxOf(lo, hi)); ys[i] = y.coerceIn(0.0, 1.0)
    return setCurveChannel(c, effectId, ch, ys, xs, tNow)
}

/* ---------------- evaluasi per frame ---------------- */

/** Satu langkah render yang sudah dievaluasi. */
/** [a] = radius blur / kekuatan filter, [v] = nilai efek warna, [ref] = LUT. */
data class FxPass(val type: String, val a: Float = 0f, val v: List<Float> = emptyList(), val ref: String = "", /** waktu lokal klip (dtk) untuk efek shader beranimasi */ val t: Float = 0f)

/** Langkah render pada waktu lokal tl ([anim] = waktu untuk shader beranimasi); null bila tidak ada yang perlu digambar. */
fun effectsAt(c: Clip, tl: Double, anim: Double = tl): List<FxPass>? {
    if (c.efx.isEmpty()) return null
    var out: ArrayList<FxPass>? = null
    for (e in c.efx) {
        if (!e.on) continue
        fun v(n: String) = evalProp(c, efxKey(e.id, n), tl)
        val pass = when (e.type) {
            EFX_BLUR -> { val r = v("rad"); if (r < .5) null else FxPass(e.type, r.toFloat()) }
            EFX_BC, EFX_COLOR, EFX_CURVE -> {
                val ps = efxDef(e.type)!!.params
                val vals = ps.map { v(it.k) }
                if (ps.indices.all { abs(vals[it] - ps[it].def) < .005 }) null else FxPass(e.type, v = vals.map { it.toFloat() })
            }
            EFX_FILTER, EFX_LUT -> { val amt = v("amt"); if (amt < .005 || e.ref.isEmpty()) null else FxPass(e.type, amt.toFloat(), ref = e.ref) }
            else -> {
                // efek shader katalog; param pertama "amt" = kekuatan (0 = tidak digambar). Motion blur tidak punya shader: dibaca renderFrame.
                val info = fxInfo(e.type)
                if (info == null || info.shader.isEmpty()) null else {
                    val vals = info.params.map { v(it.k).toFloat() }
                    if (vals.isEmpty() || vals[0] < .005f) null else FxPass(e.type, vals[0], vals, t = anim.toFloat())
                }
            }
        } ?: continue
        (out ?: ArrayList<FxPass>().also { out = it }).add(pass)
    }
    return out
}

/** Ada efek menyala (nilainya mungkin netral di sebagian waktu)? */
fun hasActiveEfx(c: Clip): Boolean = c.efx.any { it.on }

/**
 * Salin efek group [g] ke anak [n] saat group dibubarkan (id baru, waktu key digeser).
 * shift = (start anak - start group).
 */
fun inheritEfx(n: Clip, g: Clip, shift: Double): Clip {
    if (g.efx.isEmpty()) return n
    var kf = n.kf
    val add = g.efx.map { e ->
        val nid = uid("e")
        for ((k, v) in g.kf) if (k.startsWith("e:${e.id}:")) kf = kf + (efxKey(nid, efxParamName(k)) to v.map { it.copy(t = r3(it.t - shift)) })
        e.copy(id = nid)
    }
    return n.copy(efx = n.efx + add, kf = kf)
}

/* ---------------- blur software (thumbnail bitmap) ---------------- */

/** Tiga kali box blur (mendekati gaussian) pada piksel premultiplied 4 kanal. Tepi diteruskan. */
fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
    if (r <= 0 || w <= 0 || h <= 0) return
    val tmp = IntArray(maxOf(w, h))
    repeat(3) {
        for (y in 0 until h) boxLine(px, y * w, 1, w, r, tmp)
        for (x in 0 until w) boxLine(px, x, w, h, r, tmp)
    }
}

private fun boxLine(px: IntArray, start: Int, stride: Int, n: Int, r: Int, tmp: IntArray) {
    for (i in 0 until n) tmp[i] = px[start + i * stride]
    val div = 2 * r + 1
    var a = 0; var b = 0; var c = 0; var d = 0
    for (i in -r..r) { val p = tmp[i.coerceIn(0, n - 1)]; a += p ushr 24; b += p shr 16 and 255; c += p shr 8 and 255; d += p and 255 }
    for (i in 0 until n) {
        px[start + i * stride] = (a / div shl 24) or (b / div shl 16) or (c / div shl 8) or (d / div)
        val add = tmp[(i + r + 1).coerceAtMost(n - 1)]; val sub = tmp[(i - r).coerceAtLeast(0)]
        a += (add ushr 24) - (sub ushr 24); b += (add shr 16 and 255) - (sub shr 16 and 255)
        c += (add shr 8 and 255) - (sub shr 8 and 255); d += (add and 255) - (sub and 255)
    }
}
