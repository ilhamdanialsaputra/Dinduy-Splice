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

@Serializable data class Effect(val id: String, val type: String, val on: Boolean = true, val p: Map<String, Double> = emptyMap())

/** [def] = nilai netral (titik reset slider), [init] = nilai saat efek baru ditambahkan. */
class EfxParam(val k: String, val label: String, val min: Double, val max: Double, val step: Double, val def: Double, val init: Double = def)
class EfxDef(val type: String, val name: String, val params: List<EfxParam>)

const val EFX_BLUR = "blur"
const val EFX_BC = "bc"
const val EFX_MAX = 8

val EFX_DEFS: List<EfxDef> = listOf(
    EfxDef(EFX_BLUR, "Blur", listOf(EfxParam("rad", "Blur radius", 0.0, 100.0, 1.0, 0.0, 16.0))),
    EfxDef(EFX_BC, "Light", listOf(
        EfxParam("br", "Brightness", -1.0, 1.0, .01, 0.0),
        EfxParam("ct", "Contrast", 0.0, 2.0, .01, 1.0),
    )),
)
fun efxDef(type: String): EfxDef? = EFX_DEFS.firstOrNull { it.type == type }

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
    return c.copy(efx = c.efx + Effect(id, type, true, d.params.associate { it.k to it.init }))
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

/* ---------------- evaluasi per frame ---------------- */

/** Satu langkah render yang sudah dievaluasi. */
data class FxPass(val type: String, val a: Float, val b: Float = 0f)

/** Langkah render pada waktu lokal tl; null bila tidak ada yang perlu digambar. */
fun effectsAt(c: Clip, tl: Double): List<FxPass>? {
    if (c.efx.isEmpty()) return null
    var out: ArrayList<FxPass>? = null
    for (e in c.efx) {
        if (!e.on) continue
        fun v(n: String) = evalProp(c, efxKey(e.id, n), tl)
        val pass = when (e.type) {
            EFX_BLUR -> { val r = v("rad"); if (r < .5) null else FxPass(e.type, r.toFloat()) }
            EFX_BC -> { val br = v("br"); val ct = v("ct"); if (abs(br) < .005 && abs(ct - 1.0) < .005) null else FxPass(e.type, br.toFloat(), ct.toFloat()) }
            else -> null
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
