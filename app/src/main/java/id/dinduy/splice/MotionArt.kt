package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlin.math.*

/* =====================================================================================
 * MotionArt.kt — gambar bergerak untuk sheet Motion. Jam dibaca HANYA di fase gambar (tanpa recomposition).
 * ===================================================================================== */

/** Detik berjalan. Gerak dikurangi = diam di satu pose yang enak dilihat. */
@Composable
internal fun rememberClock(): () -> Float {
    val still = LocalMotion.current.reduced
    // jam bersama (bukan mulai dari nol): gambar yang sama di dua halaman berada di pose yang persis sama
    val t = remember { mutableFloatStateOf(clockNow) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        while (true) withFrameNanos { clockNow = (it % 1_400_000_000_000L) / 1e9f; t.floatValue = clockNow }
    }
    return remember { { t.floatValue } }
}

private var clockNow = .75f

private const val SEG = 72
/** Bentuk expressive (cookie, bintang lembut, persegi, segi enam) sebagai jari-jari per sudut, sudah dinormalkan. */
private val RADII: List<FloatArray> by lazy { LOADER_FNS.map { f -> FloatArray(SEG) { (f(it * 2 * PI / SEG) / 45.0).toFloat() } } }

/** Isi [path] dengan bentuk morph antara bentuk [a] dan [b], berpusat di (0,0). */
private fun blob(path: Path, a: Int, b: Int, e: Float, r: Float) {
    path.reset()
    val x = RADII[a % RADII.size]; val y = RADII[b % RADII.size]
    for (i in 0 until SEG) {
        val an = (i * 2 * PI / SEG).toFloat(); val q = (x[i] + (y[i] - x[i]) * e) * r
        if (i == 0) path.moveTo(cos(an) * q, sin(an) * q) else path.lineTo(cos(an) * q, sin(an) * q)
    }
    path.close()
}

/** Morph berkeliling semua bentuk; tiap pergantian ada jeda diam lalu meluncur. */
private fun morphing(path: Path, time: Float, r: Float) {
    val ph = time / 1.2f; val i = ph.toInt(); val f = ((ph - i - .25f) / .75f).coerceIn(0f, 1f)
    blob(path, i, i + 1, f * f * (3 - 2 * f), r)
}

/** Panggung preset: bentuk bergerak dengan rumus pose yang sama dengan render, plus jejak bayangan. */
@Composable
internal fun MotionStage(kind: String, key: String, color: Color, clock: () -> Float, live: Boolean, modifier: Modifier) {
    val spec = remember(kind, key) {
        when (kind) {
            "in" -> MotionSpec(enter = key, inDur = .9)
            "out" -> MotionSpec(exit = key, outDur = .9)
            else -> MotionSpec(loop = key, amt = 1.6)
        }
    }
    val path = remember { Path() }
    Canvas(modifier.clipToBounds()) {
        val time = clock()
        val side = min(size.width, size.height)
        if (live) morphing(path, time, side * .32f)
        else { val s = when (kind) { "in" -> 3; "out" -> 2; else -> 0 }; blob(path, s, s, 0f, side * .32f) }
        val k = side * 2.2f / 1000f * (if (kind == "loop") 3f else 1f)
        val tt = if (kind == "loop") time.toDouble() else (time % 1.8f).toDouble()
        // 3 = bayangan terjauh, 0 = benda utama
        for (g in 3 downTo 0) {
            val at = tt - g * .055
            if (at < 0) continue
            val p = if (kind == "out") motionPose(spec, min(at, 1.499), 1.5, 1000.0, 1000.0) else motionPose(spec, at, 1e6, 1000.0, 1000.0)
            val alpha = ((p?.alpha ?: 1.0).toFloat() * (if (g == 0) 1f else .3f / g)).coerceIn(0f, 1f)
            if (alpha <= .01f) continue
            withTransform({
                translate(size.width / 2 + (p?.dx?.toFloat() ?: 0f) * k, size.height / 2 + (p?.dy?.toFloat() ?: 0f) * k)
                rotate(p?.rot?.toFloat() ?: 0f, Offset.Zero)
                scale(p?.sx?.toFloat() ?: 1f, p?.sy?.toFloat() ?: 1f, Offset.Zero)
            }) { drawPath(path, color, alpha = alpha) }
        }
    }
}

/** Dua batang waktu yang memanjang bergantian. */
@Composable
internal fun TimingArt(color: Color, clock: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val t = clock(); val w = size.width * .6f; val x = (size.width - w) / 2; val sw = 10.dp.toPx()
        for (i in 0..1) {
            val y = size.height / 2 + (i * 2 - 1) * 10.dp.toPx()
            val f = .5f - .5f * cos(t * 2.4f + i * 1.8f)
            drawLine(color.copy(alpha = .22f), Offset(x, y), Offset(x + w, y), sw, StrokeCap.Round)
            drawLine(color, Offset(x, y), Offset(x + w * (.15f + .85f * f), y), sw, StrokeCap.Round)
        }
    }
}

/** Bentuk yang berdenyut sebesar kekuatan gerak. */
@Composable
internal fun StrengthArt(color: Color, amt: Float, clock: () -> Float, modifier: Modifier) {
    val path = remember { Path() }
    Canvas(modifier) {
        val t = clock(); val r = min(size.width, size.height) * .22f
        val beat = sin(t * 3.4f) * .11f * amt
        morphing(path, t * .5f, r)
        withTransform({ translate(center.x, center.y) }) {
            withTransform({ scale(1.55f + beat * 2f, 1.55f + beat * 2f, Offset.Zero) }) { drawPath(path, color.copy(alpha = .2f)) }
            withTransform({ scale(1f + beat, 1f + beat, Offset.Zero) }) { drawPath(path, color) }
        }
    }
}

/** Grafik kurva easing dengan titik yang menyusurinya. */
@Composable
internal fun EaseArt(ease: String, color: Color, clock: () -> Float, modifier: Modifier) {
    val path = remember { Path() }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        fun pt(p: Float) = Offset(p * w, h * (.88f - .7f * motionEase(ease, p.toDouble()).toFloat()))
        path.reset()
        for (i in 0..40) { val q = pt(i / 40f); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
        drawPath(path, color.copy(alpha = .55f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val p = ((clock() % 1.6f) / 1.15f).coerceAtMost(1f)
        drawCircle(color, 6.dp.toPx(), pt(p))
    }
}

private val TRAVEL = CubicBezierEasing(.3f, 0f, 0f, 1f)

/** Posisi 0..1 bolak-balik: meluncur 1 detik (emphasized), diam .4 detik. */
private fun shuttle(at: Float): Float {
    val leg = floor(at / 1.4f).toInt()
    val e = TRAVEL.transform((at - leg * 1.4f).coerceIn(0f, 1f))
    return if (leg % 2 == 0) e else 1f - e
}

/**
 * Ilustrasi motion blur: bentuk expressive meluncur sambil berputar dan morph. Jejaknya disampel dari posisi beberapa saat
 * sebelumnya, persis cara kerja motion blur: [shutter] = panjang rentang waktu, [samples] = jumlah sampel.
 */
@Composable
internal fun BlurArt(on: Boolean, shutter: Double, samples: Double, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val amount by animateFloatAsState(if (on) (shutter / 360.0).toFloat().coerceIn(0f, 2f) else 0f, spring(.8f, 220f), label = "blur-k")
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, spring(1f, 300f), label = "blur-bg")
    val ink by animateColorAsState(if (on) cs.primary else cs.onSurfaceVariant, spring(1f, 300f), label = "blur-ink")
    val clock = rememberClock()
    val path = remember { Path() }
    Canvas(modifier.clip(RoundedCornerShape(28.dp)).background(bg)) {
        val time = clock()
        val r = min(size.height * .3f, 38.dp.toPx())
        val x0 = r * 1.7f; val travel = (size.width - 2 * x0).coerceAtLeast(0f)
        fun shape(at: Float, alpha: Float) {
            val u = shuttle(at)
            blob(path, 0, 2, u, r)
            withTransform({ translate(x0 + travel * u, size.height / 2); rotate(u * 180f, Offset.Zero) }) { drawPath(path, ink, alpha = alpha) }
        }
        drawLine(ink.copy(alpha = .16f), Offset(x0, size.height / 2), Offset(x0 + travel, size.height / 2), 6.dp.toPx(), StrokeCap.Round)
        val window = .22f * amount.coerceAtLeast(0f)
        if (window > .004f) {
            val n = samples.roundToInt().coerceIn(4, 24)
            for (i in n downTo 1) {
                val k = i.toFloat() / n
                shape(time - window * k, (1.8f / n * (1.15f - k)).coerceIn(0f, 1f))
            }
        }
        shape(time, 1f)
    }
}
