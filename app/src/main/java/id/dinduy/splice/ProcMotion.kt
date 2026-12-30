package id.dinduy.splice

import kotlin.math.*

/* =====================================================================================
 * ProcMotion.kt — efek gerak prosedural (PURE): Oscillate, Swing, Random displacement, Blink.
 *
 * Bukan shader: hasilnya digabung ke POSE klip bersama preset dock Motion (MotionFx.kt). Jadi urutannya
 * transform + parent -> gerak prosedural -> distorsi UV -> tiles -> motion blur -> warna, dan semuanya saling
 * terlihat: Motion tile mengikuti gerakannya, Motion blur ikut mengaburkannya, anak (parenting) ikut bergerak.
 * Semua parameter bisa di-keyframe.
 * ===================================================================================== */

const val EFX_OSC = "osc2"
const val EFX_PSWING = "pswing"
const val EFX_RSHAKE = "rshake"
const val EFX_BLINK = "blink"
private val PROC_TYPES = setOf(EFX_OSC, EFX_PSWING, EFX_RSHAKE, EFX_BLINK)

/** Jumlah siklus yang sudah ditempuh. Frekuensi yang di-keyframe diintegralkan, supaya fasenya tidak melompat. */
private fun cycles(c: Clip, key: String, tl: Double): Double {
    if (c.kf[key].isNullOrEmpty()) return evalProp(c, key, tl) * tl
    val n = ceil(tl * 60).toInt().coerceIn(0, 2400)
    if (n == 0) return 0.0
    val h = tl / n
    var sum = 0.0
    for (i in 0 until n) sum += evalProp(c, key, (i + .5) * h)
    return sum * h
}

private fun hashN(i: Double, seed: Double): Double {
    val v = sin(i * 12.9898 + seed * 78.233) * 43758.5453
    return (v - floor(v)) * 2 - 1
}

/** Pose klip di waktu lokal [tl]: preset Motion + efek gerak di tumpukan efek. null = diam. */
fun procPose(c: Clip, tl: Double, cw: Double, ch: Double, fps: Int): Pose? {
    var o = motionPose(c.mo, tl, c.dur, cw, ch)
    for (e in c.efx) {
        if (!e.on || e.type !in PROC_TYPES) continue
        val p = o ?: Pose().also { o = it }
        fun v(n: String) = evalProp(c, efxKey(e.id, n), tl)
        when (e.type) {
            EFX_OSC -> {
                val w = sin(cycles(c, efxKey(e.id, "freq"), tl) * 2 * PI) * v("mag")
                val a = Math.toRadians(v("angle"))
                p.dx += cos(a) * w; p.dy += sin(a) * w
            }
            EFX_PSWING -> {
                val a1 = v("a1"); val a2 = v("a2")
                p.rot += (a1 + a2) / 2 - (a2 - a1) / 2 * cos(cycles(c, efxKey(e.id, "freq"), tl) * 2 * PI + Math.toRadians(v("phase")))
            }
            EFX_RSHAKE -> {
                val seed = v("seed"); val mag = v("mag"); val rate = v("smooth")
                if (rate > 0.0) {
                    // mulus gaya Alight Motion: posisi acak disambung halus, digerakkan Evolution
                    val u = v("evo") * rate
                    val n = floor(u); val f = u - n; val k = f * f * (3 - 2 * f)
                    p.dx += (hashN(n, seed) * (1 - k) + hashN(n + 1, seed) * k) * mag
                    p.dy += (hashN(n + 17.17, seed + 3) * (1 - k) + hashN(n + 18.17, seed + 3) * k) * mag
                } else {
                    // satu posisi acak per frame proyek (preview = export)
                    val n = floor(tl * fps.coerceAtLeast(1) + 1e-6) + floor(v("evo"))
                    p.dx += hashN(n, seed) * mag; p.dy += hashN(n + 17.17, seed + 3) * mag
                }
            }
            EFX_BLINK -> {
                val half = floor(cycles(c, efxKey(e.id, "freq"), tl) * 2 + 1e-6).toLong()
                if (half % 2L != 0L) p.alpha = 0.0
            }
        }
    }
    return o
}
