package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/* =====================================================================================
 * Blend.kt — blend mode per klip dan per group. PURE (tanpa Android).
 *
 * Rumus mengikuti W3C Compositing and Blending Level 1 (sama dengan Photoshop / After Effects
 * untuk mode terpisah per kanal). Kembaran shader ada di GlBlend.kt: ubah satu, ubah keduanya.
 *
 * Model: setiap layer / group dirender dulu ke buffer sendiri (group dihitung utuh), baru
 * di-blend dengan isi framebuffer di bawahnya. Mode disimpan sebagai id teks di `Clip.bm`
 * (proyek lama: tidak ada -> "normal"), dan sebagai kode Int di `Layer.bm` / `GroupFx.bm`.
 * Mode bukan properti yang di-keyframe (nilainya diskret).
 * ===================================================================================== */

const val BM_NORMAL = 0
const val BM_MATTE = 12
const val BM_CUT = 13
const val BM_MULTIPLY = 1
const val BM_SCREEN = 2
const val BM_OVERLAY = 3
const val BM_SOFT_LIGHT = 4
const val BM_HARD_LIGHT = 5
const val BM_ADD = 6
const val BM_DARKEN = 7
const val BM_LIGHTEN = 8
const val BM_DIFFERENCE = 9
const val BM_COLOR_DODGE = 10
const val BM_COLOR_BURN = 11

/** [id] disimpan di proyek (jangan diubah), [code] dibaca shader, [name] tampil di UI. */
class BlendDef(val id: String, val code: Int, val name: String)

/** Urutan = urutan tampil di sheet Blend (mengikuti roadmap). */
val BLEND_MODES: List<BlendDef> = listOf(
    BlendDef("normal", BM_NORMAL, "Normal"),
    BlendDef("multiply", BM_MULTIPLY, "Multiply"),
    BlendDef("screen", BM_SCREEN, "Screen"),
    BlendDef("overlay", BM_OVERLAY, "Overlay"),
    BlendDef("softlight", BM_SOFT_LIGHT, "Soft light"),
    BlendDef("hardlight", BM_HARD_LIGHT, "Hard light"),
    BlendDef("add", BM_ADD, "Add"),
    BlendDef("darken", BM_DARKEN, "Darken"),
    BlendDef("lighten", BM_LIGHTEN, "Lighten"),
    BlendDef("difference", BM_DIFFERENCE, "Difference"),
    BlendDef("dodge", BM_COLOR_DODGE, "Color dodge"),
    BlendDef("burn", BM_COLOR_BURN, "Color burn"),
    BlendDef("matte", BM_MATTE, "Keep inside"),
    BlendDef("cut", BM_CUT, "Cut hole"),
)

/** Kode mode dari id; id tidak dikenal (mis. proyek dari versi lebih baru) = Normal. */
fun blendCode(id: String): Int = BLEND_MODES.firstOrNull { it.id == id }?.code ?: BM_NORMAL

fun blendDef(id: String): BlendDef = BLEND_MODES.firstOrNull { it.id == id } ?: BLEND_MODES[0]

/** Kode yang efektif untuk klip ini. Klip audio tidak punya gambar, jadi selalu Normal. */
val Clip.bmCode: Int get() = if (isAudioOnly) BM_NORMAL else blendCode(bm)

/** Atur mode. "normal" disimpan sebagai default supaya JSON proyek tetap sama dengan sebelum fitur ini. */
fun setBlend(c: Clip, id: String): Clip {
    val v = blendDef(id).id
    return if (c.bm == v) c else c.copy(bm = v)
}

/**
 * Fungsi blend B(Cb, Cs) satu kanal, nilai 0..1 TANPA premultiply.
 * [cb] = warna di bawah (backdrop), [cs] = warna layer yang di-blend (source).
 */
fun blendChannel(mode: Int, cb: Float, cs: Float): Float = when (mode) {
    BM_MULTIPLY -> cb * cs
    BM_SCREEN -> cb + cs - cb * cs
    BM_OVERLAY -> hardLight(cs, cb)            // overlay = hard light dengan peran dibalik
    BM_SOFT_LIGHT -> softLight(cb, cs)
    BM_HARD_LIGHT -> hardLight(cb, cs)
    BM_ADD -> min(1f, cb + cs)
    BM_DARKEN -> min(cb, cs)
    BM_LIGHTEN -> max(cb, cs)
    BM_DIFFERENCE -> abs(cb - cs)
    BM_COLOR_DODGE -> if (cb <= 0f) 0f else if (cs >= 1f) 1f else min(1f, cb / (1f - cs))
    BM_COLOR_BURN -> if (cb >= 1f) 1f else if (cs <= 0f) 0f else 1f - min(1f, (1f - cb) / cs)
    else -> cs
}

private fun hardLight(cb: Float, cs: Float): Float =
    if (cs <= .5f) cb * 2f * cs else { val s = 2f * cs - 1f; cb + s - cb * s }

private fun softLight(cb: Float, cs: Float): Float {
    if (cs <= .5f) return cb - (1f - 2f * cs) * cb * (1f - cb)
    val d = if (cb <= .25f) ((16f * cb - 12f) * cb + 4f) * cb else sqrt(cb)
    return cb + (2f * cs - 1f) * (d - cb)
}

/**
 * Komposit satu piksel premultiplied [s] (layer, [opacity] belum dikalikan) di atas [d] (backdrop) dengan [mode].
 * Rumus yang sama dengan shader: co = (1 - ab)·cs' + as·ab·B(Cb, Cs) + (1 - as)·cb', ao = as + ab·(1 - as).
 * Larik berisi r, g, b, a premultiplied (0..1). Mode Normal = source-over biasa.
 */
fun blendOver(mode: Int, s: FloatArray, d: FloatArray, opacity: Float = 1f, out: FloatArray = FloatArray(4)): FloatArray {
    val sa = (s[3] * opacity).coerceIn(0f, 1f); val da = d[3]
    if (mode == BM_MATTE || mode == BM_CUT) {
        val k = if (mode == BM_MATTE) 1f - opacity + s[3] * opacity else 1f - s[3] * opacity
        for (i in 0..3) out[i] = d[i] * k
        return out
    }
    for (i in 0..2) {
        val sp = s[i] * opacity; val dp = d[i]
        out[i] = if (mode == BM_NORMAL) sp + (1f - sa) * dp else {
            val cs = if (sa > 1e-4f) (sp / sa).coerceIn(0f, 1f) else 0f
            val cb = if (da > 1e-4f) (dp / da).coerceIn(0f, 1f) else 0f
            (1f - da) * sp + sa * da * blendChannel(mode, cb, cs) + (1f - sa) * dp
        }
    }
    out[3] = sa + da * (1f - sa)
    return out
}
