package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.*

/* =====================================================================================
 * MotionFx.kt — preset gerak Masuk / Keluar / Ulang untuk klip apa pun yang punya gambar
 * (video, foto, teks, shape, stiker, group). PURE: dihitung dari waktu klip saja, jadi
 * preview = export, ikut motion blur, dan ikut template.
 * Ditambahkan DI ATAS keyframe: keyframe tidak pernah diubah.
 * ===================================================================================== */

@Serializable data class MotionSpec(
    val enter: String = "none", val exit: String = "none", val loop: String = "none",
    val inDur: Double = .6, val outDur: Double = .6,
    /** kecepatan loop (x) */ val speed: Double = 1.0,
    /** kekuatan semua gerak (x) */ val amt: Double = 1.0,
    /** smooth | linear | snappy | overshoot */ val ease: String = "smooth",
) {
    val isIdle: Boolean get() = enter == "none" && exit == "none" && loop == "none"
    fun sane() = copy(
        inDur = if (inDur.isFinite()) inDur.coerceIn(.05, 10.0) else .6, outDur = if (outDur.isFinite()) outDur.coerceIn(.05, 10.0) else .6,
        speed = if (speed.isFinite()) speed.coerceIn(0.0, 8.0) else 1.0, amt = if (amt.isFinite()) amt.coerceIn(0.0, 3.0) else 1.0,
    )
}

val MOTION_IN: List<Pair<String, String>> = listOf(
    "none" to "None", "fade" to "Fade", "rise" to "Rise", "sink" to "Sink", "slide_left" to "Left", "slide_right" to "Right",
    "slide_up" to "Top", "slide_down" to "Bottom", "zoom_in" to "Grow", "zoom_out" to "Shrink", "pop" to "Pop",
    "elastic" to "Elastic", "bounce" to "Bounce", "drop" to "Drop", "spin" to "Spin", "spiral" to "Spiral", "roll" to "Roll",
    "swing" to "Swing", "flip_x" to "Flip", "flip_y" to "Tumble", "stretch" to "Stretch", "squash" to "Squash", "whip" to "Whip", "glitch" to "Glitch",
)
val MOTION_LOOP: List<Pair<String, String>> = listOf(
    "none" to "None", "float" to "Float", "pulse" to "Pulse", "breathe" to "Breathe", "heartbeat" to "Beat", "wiggle" to "Wiggle",
    "shake" to "Shake", "swing" to "Swing", "bounce" to "Bounce", "jelly" to "Jelly", "spin" to "Spin", "orbit" to "Orbit",
    "drift" to "Drift", "flip" to "Flip", "flicker" to "Flicker", "tada" to "Tada",
)

class Pose(var dx: Double = 0.0, var dy: Double = 0.0, var sx: Double = 1.0, var sy: Double = 1.0, var rot: Double = 0.0, var alpha: Double = 1.0)

internal fun motionEase(e: String, p: Double): Double = if (e.startsWith("c:")) evalEase(decEase(e), p) else when (e) {
    "linear" -> p
    "snappy" -> if (p >= 1.0) 1.0 else 1.0 - 2.0.pow(-10.0 * p)
    "overshoot" -> { val q = p - 1.0; 1.0 + 2.70158 * q * q * q + 1.70158 * q * q }
    else -> { val q = 1.0 - p; 1.0 - q * q * q }
}

private fun bounceOut(x: Double): Double {
    val n = 7.5625; val d = 2.75
    return when {
        x < 1 / d -> n * x * x
        x < 2 / d -> { val t = x - 1.5 / d; n * t * t + .75 }
        x < 2.5 / d -> { val t = x - 2.25 / d; n * t * t + .9375 }
        else -> { val t = x - 2.625 / d; n * t * t + .984375 }
    }
}

private fun noise1(i: Double, seed: Int): Double { val v = sin(i * 127.1 + seed * 311.7) * 43758.5453; return (v - floor(v)) - .5 }

/** Keadaan "masuk" pada progres p (0 = belum tampil, 1 = di tempat). Keluar memakai fungsi yang sama dengan p dibalik. */
private fun enterPose(o: Pose, preset: String, p: Double, ease: String, a: Double, cw: Double, ch: Double) {
    if (preset == "none" || p >= 1.0) return
    val e = motionEase(ease, p.coerceIn(0.0, 1.0)); val k = 1.0 - e
    val fadeIn = (p * 3.0).coerceIn(0.0, 1.0)
    val unit = max(cw, ch) / 1000.0
    when (preset) {
        "fade" -> o.alpha *= p.coerceIn(0.0, 1.0)
        "rise" -> { o.dy += k * 120 * unit * a; o.alpha *= fadeIn }
        "sink" -> { o.dy -= k * 120 * unit * a; o.alpha *= fadeIn }
        "slide_left" -> o.dx -= k * cw * a
        "slide_right" -> o.dx += k * cw * a
        "slide_up" -> o.dy -= k * ch * a
        "slide_down" -> o.dy += k * ch * a
        "zoom_in" -> { val s = max(.001, 1 - k * min(1.0, .7 * a)); o.sx *= s; o.sy *= s; o.alpha *= fadeIn }
        "zoom_out" -> { val s = max(.001, 1 + k * 1.2 * a); o.sx *= s; o.sy *= s; o.alpha *= fadeIn }
        "pop" -> { val s = max(.001, motionEase("overshoot", p)); o.sx *= s; o.sy *= s; o.alpha *= (p * 6).coerceIn(0.0, 1.0) }
        "elastic" -> { val s = max(.001, if (p <= 0) 0.0 else 2.0.pow(-10 * p) * sin((p * 10 - .75) * 2 * PI / 3) * min(a, 1.5) + 1); o.sx *= s; o.sy *= s; o.alpha *= (p * 6).coerceIn(0.0, 1.0) }
        "bounce" -> { o.dy -= (1 - bounceOut(p)) * ch * .5 * a; o.alpha *= (p * 8).coerceIn(0.0, 1.0) }
        "drop" -> { val f = 1 - p * p; o.dy -= f * ch * a; o.sy *= 1 + .5 * p * f; o.sx *= max(.2, 1 - .2 * p * f) }
        "spin" -> { o.rot -= k * 360 * a; val s = max(.001, e); o.sx *= s; o.sy *= s; o.alpha *= fadeIn }
        "spiral" -> { o.rot -= k * 540 * a; val s = max(.001, e); o.sx *= s; o.sy *= s; o.dx += cos(k * 2 * PI) * k * cw * .4 * a; o.dy += sin(k * 2 * PI) * k * cw * .4 * a }
        "roll" -> { o.dx -= k * cw * .8 * a; o.rot -= k * 360; o.alpha *= fadeIn }
        "swing" -> { o.rot += sin(k * 3 * PI) * k * 45 * a; o.alpha *= fadeIn }
        "flip_x" -> { o.sx *= max(.001, cos(k * PI / 2)); o.alpha *= fadeIn }
        "flip_y" -> { o.sy *= max(.001, cos(k * PI / 2)); o.alpha *= fadeIn }
        "stretch" -> { o.sx *= 1 + k * 2 * a; o.sy *= max(.05, 1 - k * .8); o.alpha *= fadeIn }
        "squash" -> { o.sy *= 1 + k * 2 * a; o.sx *= max(.05, 1 - k * .8); o.alpha *= fadeIn }
        "whip" -> { o.dx += k * k * cw * 1.2 * a; o.sx *= 1 + k * .9; o.alpha *= fadeIn }
        "glitch" -> {
            val f = floor(p * 24)
            o.dx += noise1(f, 3) * k * cw * .35 * a; o.dy += noise1(f, 9) * k * ch * .08 * a
            o.sx *= 1 + max(0.0, noise1(f, 5)) * k
            if (noise1(f, 7) < -.5 + k * .5) o.alpha *= .15
        }
    }
}

private fun loopPose(o: Pose, preset: String, t: Double, a: Double, cw: Double, ch: Double) {
    if (preset == "none" || a <= 0.0) return
    val unit = max(cw, ch) / 1000.0
    val tau = 2 * PI
    fun scale(s: Double) { val v = max(.001, s); o.sx *= v; o.sy *= v }
    when (preset) {
        "float" -> o.dy += sin(t * tau * .5) * 22 * unit * a
        "pulse" -> scale(1 + .09 * a * sin(t * tau))
        "breathe" -> scale(1 + .06 * a * (0.5 - .5 * cos(t * tau * .25)) * 2)
        "heartbeat" -> { val f = (t * 1.1) - floor(t * 1.1); scale(1 + .2 * a * (exp(-((f - .12) * 14).pow(2)) + .7 * exp(-((f - .34) * 14).pow(2)))) }
        "wiggle" -> o.rot += sin(t * tau * 2) * 6 * a
        "shake" -> { val f = floor(t * 24); o.dx += noise1(f, 1) * 28 * unit * a; o.dy += noise1(f, 2) * 28 * unit * a; o.rot += noise1(f, 4) * 3 * a }
        "swing" -> o.rot += sin(t * tau * .7) * 15 * a
        "bounce" -> o.dy -= abs(sin(t * PI * 1.4)) * 60 * unit * a
        "jelly" -> { val w = sin(t * tau * 1.6) * .13 * a; o.sx *= max(.05, 1 + w); o.sy *= max(.05, 1 - w) }
        "spin" -> o.rot += t * 180 * a
        "orbit" -> { o.dx += cos(t * tau * .5) * 40 * unit * a; o.dy += sin(t * tau * .5) * 40 * unit * a }
        "drift" -> { o.dx += sin(t * .9) * 40 * unit * a; o.dy += sin(t * 1.3 + 1.7) * 30 * unit * a; o.rot += sin(t * .7) * 3 * a }
        "flip" -> o.sx *= max(.001, abs(cos(t * PI * .7)))
        "flicker" -> if (noise1(floor(t * 14), 11) < -.22) o.alpha *= (1 - .75 * min(1.0, a))
        "tada" -> { val f = (t * .7) - floor(t * .7); if (f < .45) { val q = sin(f / .45 * PI); o.rot += sin(f * tau * 9) * 9 * q * a; scale(1 + .12 * q * a) } }
    }
}

/** Pose tambahan klip di waktu lokal tl; null = tidak ada gerak. */
fun motionPose(m: MotionSpec?, tl: Double, dur: Double, cw: Double, ch: Double): Pose? {
    if (m == null || m.isIdle || m.amt <= 0.0) return null
    val o = Pose()
    val inD = min(m.inDur, dur).coerceAtLeast(.01); val outD = min(m.outDur, dur).coerceAtLeast(.01)
    if (m.enter != "none" && tl < inD) enterPose(o, m.enter, tl / inD, m.ease, m.amt, cw, ch)
    if (m.exit != "none" && tl > dur - outD) enterPose(o, m.exit, (dur - tl) / outD, m.ease, m.amt, cw, ch)
    loopPose(o, m.loop, tl * m.speed, m.amt, cw, ch)
    return o
}

fun applyPose(q: Props, m: Pose?): Props = if (m == null) q else {
    val sx = max(.001, m.sx)
    q.copy(x = q.x + m.dx, y = q.y + m.dy, s = q.s * sx, ar = q.ar * m.sy / sx, r = q.r + m.rot, o = q.o * m.alpha)
}
