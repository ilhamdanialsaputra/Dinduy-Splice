package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/* =====================================================================================
 * TextAnim.kt — matematika animasi teks (PURE). Satu "unit" = satu karakter, kata, atau baris.
 * Tiap unit punya keadaan (alpha, geser, skala, tampil) pada waktu lokal klip; Painter menerapkannya saat menggambar.
 * Preview = export: dihitung dari waktu klip yang sama, tanpa state.
 * ===================================================================================== */

class UnitAnim(val alpha: Float, val dx: Float, val dy: Float, val scale: Float, val show: Boolean,
               /** derajat */ val rot: Float = 0f, val sx: Float = 1f, val sy: Float = 1f, /** radius blur px */ val blur: Float = 0f, /** ARGB pengganti warna, 0 = tidak */ val tint: Int = 0) {
    val identity: Boolean get() = alpha >= .999f && abs(dx) < .01f && abs(dy) < .01f && abs(scale - 1f) < .001f &&
        abs(rot) < .01f && abs(sx - 1f) < .001f && abs(sy - 1f) < .001f && blur < .3f && tint == 0
}

val TEXT_ANIM_STYLES: List<Pair<String, String>> = listOf(
    "none" to "None", "fade" to "Fade", "slide" to "Slide", "pop" to "Pop", "type" to "Type", "rise" to "Rise", "drop" to "Drop", "zoom" to "Zoom",
    "bounce" to "Bounce", "elastic" to "Elastic", "spin" to "Spin", "flip" to "Flip", "stretch" to "Stretch", "blur" to "Blur in",
    "scatter" to "Scatter", "swing" to "Swing", "glitch" to "Glitch",
)
val TEXT_ANIM_LOOPS: List<Pair<String, String>> = listOf(
    "none" to "None", "wave" to "Wave", "float" to "Float", "bounce" to "Bounce", "pulse" to "Pulse", "swing" to "Swing", "shake" to "Shake",
    "jelly" to "Jelly", "spin" to "Spin", "rainbow" to "Rainbow", "flicker" to "Flicker", "glitch" to "Glitch",
)

private fun noise(i: Int, j: Int): Float { val v = kotlin.math.sin(i * 127.1 + j * 311.7) * 43758.5453; return (v - kotlin.math.floor(v)).toFloat() - .5f }

private fun hue(h: Double): Int {
    val x = ((h % 1.0) + 1.0) % 1.0 * 6.0
    fun ch(n: Double): Int { val k = (n + x) % 6.0; return (255 * (1 - .8 * max(0.0, min(min(k, 4 - k), 1.0)))).toInt().coerceIn(0, 255) }
    return (0xFF shl 24) or (ch(5.0) shl 16) or (ch(3.0) shl 8) or ch(1.0)
}

private fun bounceCurve(x: Double): Double = when {
    x < 1 / 2.75 -> 7.5625 * x * x
    x < 2 / 2.75 -> { val t = x - 1.5 / 2.75; 7.5625 * t * t + .75 }
    x < 2.5 / 2.75 -> { val t = x - 2.25 / 2.75; 7.5625 * t * t + .9375 }
    else -> { val t = x - 2.625 / 2.75; 7.5625 * t * t + .984375 }
}

private fun hashRank(i: Int): Long = ((i + 1L) * 2654435761L) and 0xFFFFFFFFL

/** Peringkat tampil tiap unit: 0 = pertama muncul. fwd (kiri->kanan), rev, mid (dari tengah ke tepi), rand (acak tetap). */
fun orderRanks(order: String, n: Int): IntArray {
    val idx = (0 until n).toMutableList()
    when (order) {
        "rev" -> idx.reverse()
        "mid" -> { val c = (n - 1) / 2.0; idx.sortWith(compareBy<Int>({ abs(it - c) }, { it })) }
        "rand" -> idx.sortBy { hashRank(it) }
    }
    val rank = IntArray(n)
    idx.forEachIndexed { r, i -> rank[i] = r }
    return rank
}

/**
 * Keadaan satu unit. rank = urutan tampil, n = jumlah unit, tl = waktu lokal klip, clipDur = durasi klip, size = ukuran huruf (px).
 * Masuk: unit ke-rank mulai di rank·stagger, berjalan dur detik dengan kurva ease (kurva overshoot / spring = pantulan alami).
 * Keluar (out): urutan sama, unit terakhir selesai tepat di ujung klip.
 */
fun unitAnim(a: TextAnim, rank: Int, n: Int, tl: Double, clipDur: Double, size: Float): UnitAnim =
    withLoop(a, unitEnter(a, rank, n, tl, clipDur, size), rank, tl, size)

private fun unitEnter(a: TextAnim, rank: Int, n: Int, tl: Double, clipDur: Double, size: Float): UnitAnim {
    val dur = max(a.dur, .001)
    val delay = rank * a.stagger
    val eIn = evalEase(a.ease, ((tl - delay) / dur).coerceIn(0.0, 1.0))
    var eOut = 0.0; var outStart = Double.POSITIVE_INFINITY
    if (a.out) {
        val span = (n - 1).coerceAtLeast(0) * a.stagger + dur
        outStart = clipDur - span + rank * a.stagger
        eOut = evalEase(a.ease, ((tl - outStart) / dur).coerceIn(0.0, 1.0))
    }
    val inA = eIn.coerceIn(0.0, 1.0); val outA = eOut.coerceIn(0.0, 1.0)
    return when (a.style) {
        "type" -> UnitAnim(1f, 0f, 0f, 1f, tl >= delay - 1e-9 && tl < outStart)
        "slide" -> {
            val d = a.dist * size
            val sx = when (a.dir) { "left" -> d; "right" -> -d; else -> 0.0 }
            val sy = when (a.dir) { "up" -> d; "down" -> -d; else -> 0.0 }
            val k = 1 - eIn
            val alpha = (inA * (1 - outA)).toFloat()
            UnitAnim(alpha, (sx * k - sx * eOut).toFloat(), (sy * k - sy * eOut).toFloat(), 1f, alpha > .002f)
        }
        "pop" -> {
            val sc = max(0.0, eIn * (1 - eOut)).toFloat()
            val alpha = (min(1.0, inA * 4) * (1 - min(1.0, outA * 4))).toFloat()
            UnitAnim(alpha, 0f, 0f, sc, alpha > .002f && sc > .002f)
        }
        "none" -> UnitAnim(1f, 0f, 0f, 1f, true)
        "fade" -> { val alpha = (inA * (1 - outA)).toFloat(); UnitAnim(alpha, 0f, 0f, 1f, alpha > .002f) }
        else -> {
            // p = progres tampil mentah (0 tersembunyi .. 1 diam), k = sisa gerak (mengikuti kurva ease)
            var p = ((tl - delay) / dur).coerceIn(0.0, 1.0)
            if (a.out) p = min(p, 1.0 - ((tl - outStart) / dur).coerceIn(0.0, 1.0))
            val k = max(1 - eIn, eOut).toFloat()
            val al = (inA * (1 - outA)).toFloat()
            val quick = (p * 3).coerceIn(0.0, 1.0).toFloat()
            val d = (a.dist * size).toFloat()
            val show = al > .002f
            when (a.style) {
                "rise" -> UnitAnim(al, 0f, k * d * .7f, 1f, show)
                "drop" -> UnitAnim(quick, 0f, -k * d * 1.6f, 1f, p > 0)
                "zoom" -> UnitAnim(al, 0f, 0f, 1f + k * 2f * a.dist.toFloat(), show)
                "bounce" -> UnitAnim(quick, 0f, -(1 - bounceCurve(p)).toFloat() * d * 1.5f, 1f, p > 0)
                "elastic" -> {
                    val s = if (p <= 0) 0.0 else Math.pow(2.0, -10 * p) * kotlin.math.sin((p * 10 - .75) * 2 * Math.PI / 3) + 1
                    UnitAnim(quick, 0f, 0f, max(0.0, s).toFloat(), p > 0)
                }
                "spin" -> UnitAnim(al, 0f, 0f, max(0f, 1f - k), show, rot = -k * 270f)
                "flip" -> UnitAnim(al, 0f, 0f, 1f, show, sy = max(.001f, kotlin.math.cos(k.coerceIn(0f, 1f) * 1.5708f)))
                "stretch" -> UnitAnim(al, 0f, 0f, 1f, show, sx = 1f + k * 1.6f, sy = max(.05f, 1f - k * .85f))
                "blur" -> UnitAnim(al, 0f, 0f, 1f + k * .25f, show, blur = max(0f, k) * size * .3f)
                "scatter" -> UnitAnim(al, noise(rank, 1) * d * 4f * k, noise(rank, 2) * d * 4f * k, 1f, show, rot = noise(rank, 3) * 220f * k)
                "swing" -> UnitAnim(quick, 0f, 0f, 1f, p > 0, rot = (kotlin.math.sin((1 - p) * 3 * Math.PI) * (1 - p) * 70).toFloat())
                "glitch" -> {
                    if (p >= 1.0) UnitAnim(1f, 0f, 0f, 1f, true) else {
                        val f = (tl * 24).toInt(); val r = noise(rank * 13 + f, 4)
                        UnitAnim(if (r > -.5f + p.toFloat()) .15f else 1f, noise(rank, f) * size * .9f * (1 - p.toFloat()), noise(f, rank) * size * .3f * (1 - p.toFloat()),
                            1f, p > 0, tint = if (r > .2f) 0xFF00F0FF.toInt() else if (r < -.2f) 0xFFFF2BD6.toInt() else 0)
                    }
                }
                else -> UnitAnim(al, 0f, 0f, 1f, show)
            }
        }
    }
}

/** Gerak ulang per unit di atas animasi masuk / keluar; [i] menggeser fasenya supaya bergelombang. */
private fun withLoop(a: TextAnim, u: UnitAnim, i: Int, tl: Double, size: Float): UnitAnim {
    if (a.loop == "none" || !u.show) return u
    val t = tl * a.speed; val am = a.amp.toFloat(); val tau = 2 * Math.PI
    var alpha = u.alpha; var dx = u.dx; var dy = u.dy; var sc = u.scale; var rot = u.rot; var sx = u.sx; var sy = u.sy; var tint = u.tint
    fun wave(f: Double, ph: Double) = kotlin.math.sin(tau * (t * f - i * ph)).toFloat()
    when (a.loop) {
        "wave" -> dy += wave(1.2, .09) * size * .18f * am
        "float" -> dy += wave(.5, .05) * size * .1f * am
        "bounce" -> dy -= abs(wave(.8, .05)) * size * .28f * am
        "pulse" -> sc *= 1f + wave(1.0, .07) * .14f * am
        "swing" -> rot += wave(.9, .08) * 12f * am
        "shake" -> { val f = (t * 24).toInt(); dx += noise(i, f) * size * .12f * am; dy += noise(f, i + 7) * size * .12f * am; rot += noise(i + 3, f) * 8f * am }
        "jelly" -> { val w = wave(1.5, .08) * .18f * am; sx *= 1f + w; sy *= max(.1f, 1f - w) }
        "spin" -> sx *= max(.03f, abs(kotlin.math.cos(tau * (t * .5 - i * .06)).toFloat()))
        "rainbow" -> tint = hue(t * .35 - i * .055)
        "flicker" -> if (noise(i, (t * 12).toInt()) < -.3f) alpha *= (1f - .75f * min(1f, am))
        "glitch" -> {
            val f = (t * 12).toInt(); val r = noise(i + 1, f)
            if (noise(f, 91) > .2f && abs(r) > .25f) { dx += r * size * .35f * am; tint = if (r > 0) 0xFF00F0FF.toInt() else 0xFFFF2BD6.toInt() }
        }
    }
    return UnitAnim(alpha, dx, dy, sc, true, rot, sx, sy, u.blur, tint)
}
