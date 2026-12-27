package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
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
    val t = remember { mutableFloatStateOf(.75f) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) withFrameNanos { t.floatValue = (it - start) / 1e9f }
    }
    return remember { { t.floatValue } }
}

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

/** Slot kosong: garis bentuk yang berubah-ubah pelan dengan tanda tambah. */
@Composable
internal fun EmptyBlob(color: Color, clock: () -> Float, modifier: Modifier) {
    val path = remember { Path() }
    Canvas(modifier) {
        val time = clock(); val r = min(size.width, size.height) * .30f
        morphing(path, time * .6f, r)
        withTransform({ translate(center.x, center.y); rotate(time * 18f, Offset.Zero) }) {
            drawPath(path, color.copy(alpha = .5f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        val a = r * .32f
        drawLine(color, center - Offset(a, 0f), center + Offset(a, 0f), 2.5.dp.toPx(), StrokeCap.Round)
        drawLine(color, center - Offset(0f, a), center + Offset(0f, a), 2.5.dp.toPx(), StrokeCap.Round)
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

/** Lingkaran "gambar tangan": jari-jari sedikit goyah dan ujungnya menyilang. */
private fun DrawScope.sketchRing(path: Path, c: Offset, r: Float, seed: Int, color: Color, width: Float) {
    path.reset()
    val n = 22; val start = seed % 7 * .5f
    for (i in 0..n + 2) {
        val a = start + i * 2f * PI.toFloat() / n
        val q = r * (1f + sketchNoise(i + seed * 31) * .11f) + (i - n).coerceAtLeast(0) * 1.2.dp.toPx()
        val x = c.x + cos(a) * q; val y = c.y + sin(a) * q
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun sketchNoise(i: Int): Float { val s = sin(i * 12.9898f) * 43758.547f; return s - floor(s) - .5f }

/**
 * Ilustrasi motion blur bergaya coretan tangan: bola memantul; makin besar [shutter] makin panjang jejak dan garis lajunya,
 * makin tinggi [samples] makin rapat bayangannya. Goresan bergetar tiap 120 ms (line boil).
 */
@Composable
internal fun BlurArt(on: Boolean, shutter: Double, samples: Double, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val amount by animateFloatAsState(if (on) (shutter / 360.0).toFloat().coerceIn(0f, 2f) else 0f, spring(.6f, 200f), label = "blur-k")
    val clock = rememberClock()
    val path = remember { Path() }
    Canvas(modifier.clipToBounds()) {
        val time = clock(); val boil = (time / .12f).toInt()
        val u = (time * .42f) % 1f
        val r = min(size.height * .17f, 22.dp.toPx())
        val w = min(size.width * .82f, 320.dp.toPx()); val x0 = (size.width - w) / 2
        val floorY = size.height * .86f; val amp = (floorY - r * 2.4f).coerceAtLeast(0f)
        fun at(v: Float) = Offset(x0 + w * v, floorY - r - amp * abs(sin(v * 2f * PI.toFloat())))
        fun jit(i: Int) = sketchNoise(i + boil * 97) * 2.4.dp.toPx()
        val fade = sstep(0f, .08f, u) * (1f - sstep(.92f, 1f, u))

        // lantai: dua goresan yang tidak persis sama
        for (pass in 0..1) drawLine(cs.outline.copy(alpha = if (pass == 0) .8f else .35f),
            Offset(x0 + jit(pass), floorY + jit(pass + 2) + pass * 2.dp.toPx()), Offset(x0 + w + jit(pass + 4), floorY + jit(pass + 6)),
            1.8.dp.toPx(), StrokeCap.Round)

        val k = amount.coerceAtLeast(0f)
        val spread = .16f * k
        val ghosts = (samples / 3.5).roundToInt().coerceIn(2, 7)
        if (k > .02f) {
            for (g in ghosts downTo 1) {
                val v = u - spread * g / ghosts
                if (v < 0f) continue
                val a = (.62f * (1f - g / (ghosts + 1f)) * fade).coerceIn(0f, 1f)
                sketchRing(path, at(v), r * (1f - .12f * g / ghosts), boil + g * 5, cs.primary.copy(alpha = a), 1.6.dp.toPx())
            }
            // garis laju di belakang bola, mengikuti lengkung lintasan
            for (line in -1..1) {
                path.reset(); var started = false
                for (i in 0..8) {
                    val v = u - spread * .35f - spread * 1.3f * i / 8f
                    if (v < 0f) break
                    val q = at(v) + Offset(jit(i + line * 20) * .7f, line * r * .7f + jit(i + line * 40) * .7f)
                    if (!started) { path.moveTo(q.x, q.y); started = true } else path.lineTo(q.x, q.y)
                }
                if (started) drawPath(path, cs.primary.copy(alpha = (.75f - .2f * abs(line)) * fade * k.coerceAtMost(1f)), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        // bola utama: isi tonal, arsiran, lalu dua lintasan pensil
        val c = at(u)
        drawCircle(cs.primaryContainer.copy(alpha = fade), r * .92f, c)
        for (i in -1..1) {
            val o = i * r * .34f
            drawLine(cs.primary.copy(alpha = .7f * fade), c + Offset(-r * .38f + o + jit(60 + i), r * .34f + o), c + Offset(r * .34f + o, -r * .38f + o + jit(70 + i)), 1.4.dp.toPx(), StrokeCap.Round)
        }
        sketchRing(path, c, r, boil, cs.onSurface.copy(alpha = fade), 2.4.dp.toPx())
        sketchRing(path, c, r * .98f, boil + 3, cs.onSurface.copy(alpha = .4f * fade), 1.3.dp.toPx())
    }
}
