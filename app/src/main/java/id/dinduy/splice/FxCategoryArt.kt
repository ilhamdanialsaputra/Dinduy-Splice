package id.dinduy.splice

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import kotlin.math.*

/* =====================================================================================
 * FxCategoryArt.kt — gambar bergerak per kategori efek. Warna datar, tanpa gradient / glow / blur.
 * Tiap gambar digambar dari satu progres p (0..1) yang tertutup: p = 0 sama persis dengan p = 1, jadi tidak pernah
 * melompat saat giliran selesai. Pose diam (p = 0) sudah cukup untuk membedakan kategori.
 * ===================================================================================== */

internal class FxTone(val container: Color, val ink: Color, val onContainer: Color)

private fun fxHue(cat: String): Double = when (cat) {
    "Motion" -> 255.0; "Blur" -> 205.0; "Glitch" -> 335.0; "Retro" -> 68.0; "Color" -> 28.0
    "Distort" -> 300.0; "Stylize" -> 148.0; "Light" -> 95.0; else -> 178.0
}

/** Warna tonal datar per kategori, mengikuti tema terang / gelap. */
@Composable
internal fun fxTone(cat: String): FxTone {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    return remember(cat, dark) {
        val h = fxHue(cat)
        FxTone(
            Color(oklch(if (dark) .30 else .93, if (dark) .048 else .036, h)),
            Color(oklch(if (dark) .83 else .52, if (dark) .11 else .14, h)),
            Color(oklch(if (dark) .94 else .26, .03, h)),
        )
    }
}

private fun smooth(x: Float) = x * x * (3f - 2f * x)
/** 0 -> 1 -> 0 halus dalam satu putaran. */
private fun bump(p: Float) = .5f - .5f * cos(p * 2f * PI.toFloat())
private const val TAU = 6.2831855f

/** Bentuk bergelombang tertutup: [lobes] tonjolan sebesar [amp] (0 = lingkaran). */
private fun Path.blob(c: Offset, r: Float, lobes: Int, amp: Float, phase: Float = 0f, sx: Float = 1f, sy: Float = 1f): Path {
    reset()
    for (i in 0..72) {
        val a = i / 72f * TAU
        val q = r * (1f + amp * cos(lobes * a + phase))
        val x = c.x + cos(a) * q * sx; val y = c.y + sin(a) * q * sy
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
    return this
}

/**
 * [lane] 0..2 = bergiliran (hanya sepertiga ubin yang bergerak sekaligus, supaya tidak ramai);
 * lane < 0 = selalu bergerak pelan (dipakai bila gambarnya sendirian).
 */
@Composable
internal fun FxCategoryArt(cat: String, tone: FxTone, lane: Int, modifier: Modifier) {
    val clock = rememberClock()
    val still = LocalMotion.current.reduced
    val path = remember { Path() }
    Canvas(modifier.clipToBounds()) {
        val t = clock()
        val p = when {
            still -> 0f
            lane < 0 -> smooth((t / 3.4f) % 1f)
            else -> { val s = t / 2.6f; val slot = floor(s).toInt(); if (slot % 3 == lane) smooth(s - slot) else 0f }
        }
        val u = min(size.width, size.height) * .5f
        if (u < 1f) return@Canvas
        when (cat) {
            "Motion" -> artMotion(path, tone, p, u)
            "Blur" -> artBlur(path, tone, p, u)
            "Glitch" -> artGlitch(path, tone, p, u)
            "Retro" -> artRetro(tone, p, u)
            "Color" -> artColor(path, tone, p, u)
            "Distort" -> artDistort(path, tone, p, u)
            "Stylize" -> artStylize(path, tone, p, u)
            "Light" -> artLight(path, tone, p, u)
            else -> artParticles(path, tone, p, u)
        }
    }
}

/** Bentuk meluncur ke kanan, keluar, lalu masuk lagi dari kiri, dengan jejak. */
private fun DrawScope.artMotion(path: Path, tone: FxTone, p: Float, u: Float) {
    val w = size.width
    fun shift(q: Float): Float = if (q < .5f) { val k = q * 2f; k * k * w } else { val k = 1f - (q - .5f) * 2f; -k * k * w }
    for (i in 3 downTo 0) {
        val q = (p - i * .035f + 1f) % 1f
        val x = center.x + u * .48f + shift(q) - i * u * .46f
        path.blob(Offset(x, center.y), u * (.46f - i * .035f), 4, .07f, q * TAU)
        drawPath(path, tone.ink, alpha = if (i == 0) 1f else .46f - i * .11f)
    }
}

/** Bayangan berlapis yang menyatu jadi satu lalu merekah lagi. */
private fun DrawScope.artBlur(path: Path, tone: FxTone, p: Float, u: Float) {
    val spread = u * .3f * (1f - bump(p))
    for (i in 3 downTo 0) {
        val o = Offset(center.x + spread * (1.1f - i * .75f), center.y - spread * (.5f - i * .34f))
        path.blob(o, u * .5f, 6, .06f + .05f * bump(p))
        drawPath(path, tone.ink, alpha = if (i == 0) 1f else .48f - i * .11f)
    }
}

private val SLICES = arrayOf(
    floatArrayOf(.20f, -.13f, .08f, -.22f), floatArrayOf(-.18f, .22f, -.10f, .12f), floatArrayOf(.04f, .04f, .26f, -.06f),
    floatArrayOf(-.24f, -.06f, -.02f, .24f), floatArrayOf(.14f, -.22f, -.20f, .02f), floatArrayOf(.0f, .0f, .0f, .0f),
)

/** Bentuk teriris empat, irisannya bergeser patah-patah. */
private fun DrawScope.artGlitch(path: Path, tone: FxTone, p: Float, u: Float) {
    val r = u * .62f
    val step = p * SLICES.size
    val i = floor(step).toInt()
    val f = smooth(((step - i) / .35f).coerceIn(0f, 1f))
    val a = SLICES[i % SLICES.size]; val b = SLICES[(i + 1) % SLICES.size]
    path.blob(center, r, 4, .08f)
    val h = r * 2.16f / 4f
    for (s in 0..3) {
        val off = (a[s] + (b[s] - a[s]) * f) * u
        val top = center.y - r * 1.08f + s * h
        clipRect(0f, top, size.width, top + h - u * .05f) {
            translate(off * 1.7f, 0f) { drawPath(path, tone.ink, alpha = .34f) }
            translate(off, 0f) { drawPath(path, tone.ink) }
        }
    }
}

/** Potongan film berjalan sambil sedikit goyang. */
private fun DrawScope.artRetro(tone: FxTone, p: Float, u: Float) {
    val w = min(size.width * .86f, u * 3f); val h = u * 1.3f
    val left = center.x - w / 2f; val top = center.y - h / 2f
    rotate(sin(p * TAU * 2f) * 3.5f, center) {
        drawRoundRect(tone.ink, Offset(left, top), Size(w, h), CornerRadius(u * .18f))
        clipRect(left, top, left + w, top + h) {
            val period = w / 2.3f
            for (i in -1..3) {
                val x = left + i * period + p * period
                drawRoundRect(tone.container, Offset(x + u * .08f, top + h * .25f), Size(period - u * .16f, h * .5f), CornerRadius(u * .1f))
            }
            val hp = period / 4f
            for (i in -4..12) {
                val x = left + i * hp + p * period
                drawRoundRect(tone.container, Offset(x + hp * .28f, top + h * .07f), Size(hp * .44f, h * .1f), CornerRadius(u * .03f))
                drawRoundRect(tone.container, Offset(x + hp * .28f, top + h * .83f), Size(hp * .44f, h * .1f), CornerRadius(u * .03f))
            }
        }
    }
}

/** Tiga bulatan warna memutar, merapat jadi satu bentuk, lalu berpisah. */
private fun DrawScope.artColor(path: Path, tone: FxTone, p: Float, u: Float) {
    val m = bump(p)
    val d = u * .38f * (1f - m)
    val cols = arrayOf(tone.ink, Color(oklch(.78, .14, 90.0)), Color(oklch(.70, .12, 210.0)))
    for (i in 0..2) {
        val a = TAU * (p + i / 3f) - TAU / 4f
        drawCircle(cols[i], u * .36f, Offset(center.x + cos(a) * d, center.y + sin(a) * d), alpha = .94f)
    }
    val k = smooth(((m - .55f) / .45f).coerceIn(0f, 1f))
    if (k > 0f) { path.blob(center, u * (.34f + .22f * k), 7, .09f * k, p * TAU); drawPath(path, tone.ink, alpha = k) }
}

/** Bentuk meliuk, melar dan bergelombang. */
private fun DrawScope.artDistort(path: Path, tone: FxTone, p: Float, u: Float) {
    val s = sin(p * TAU)
    path.blob(center, u * .56f, 5, .17f, p * TAU * 2f, 1.22f + .26f * s, 1f - .16f * s)
    drawPath(path, tone.ink)
    path.blob(center, u * .28f, 5, .2f, -p * TAU * 2f, 1.22f + .26f * s, 1f - .16f * s)
    drawPath(path, tone.container)
}

/** Titik-titik (halftone) berubah jadi garis luar lalu kembali. */
private fun DrawScope.artStylize(path: Path, tone: FxTone, p: Float, u: Float) {
    val b = bump(p)
    val r = u * .68f
    val step = r / 3.2f
    if (b < .98f) for (gy in -3..3) for (gx in -3..3) {
        val x = gx * step; val y = gy * step
        val d = sqrt(x * x + y * y) / r
        if (d <= 1.02f) drawCircle(tone.ink, step * (.52f - .24f * d) * (1f - .7f * b), Offset(center.x + x, center.y + y), alpha = 1f - b)
    }
    path.blob(center, r * (1.08f - .08f * b), 6, .07f, p * TAU)
    drawPath(path, tone.ink, alpha = .28f + .72f * b, style = Stroke(u * (.05f + .08f * b), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Matahari datar yang berdenyut. */
private fun DrawScope.artLight(path: Path, tone: FxTone, p: Float, u: Float) {
    val k = bump((p * 2f) % 1f)
    path.blob(center, u * (.33f + .07f * k), 8, .02f + .08f * k)
    drawPath(path, tone.ink)
    rotate(p * 45f, center) {
        for (i in 0 until 8) {
            val a = i / 8f * TAU
            val r0 = u * (.54f + .03f * k); val r1 = r0 + u * (.13f + .17f * k)
            drawLine(tone.ink, Offset(center.x + cos(a) * r0, center.y + sin(a) * r0), Offset(center.x + cos(a) * r1, center.y + sin(a) * r1), u * .12f, StrokeCap.Round)
        }
    }
}

private val PARTS = arrayOf(
    floatArrayOf(.14f, .10f, 0f, 1f), floatArrayOf(.34f, .62f, 1f, .8f), floatArrayOf(.52f, .30f, 2f, 1.15f), floatArrayOf(.72f, .80f, 3f, .9f),
    floatArrayOf(.88f, .42f, 0f, .7f), floatArrayOf(.24f, .88f, 2f, .65f), floatArrayOf(.62f, .04f, 1f, .95f), floatArrayOf(.44f, .72f, 0f, .55f),
    floatArrayOf(.82f, .18f, 2f, .6f),
)

/** Bentuk kecil-kecil beterbangan ke atas. */
private fun DrawScope.artParticles(path: Path, tone: FxTone, p: Float, u: Float) {
    val w = min(size.width, u * 3f); val x0 = center.x - w / 2f
    for (q in PARTS) {
        val f = ((q[1] - p) % 1f + 1f) % 1f
        val s = u * .17f * q[3]
        val o = Offset(x0 + q[0] * w + sin((p + q[1]) * TAU) * u * .09f, f * size.height)
        val a = (min(f, 1f - f) / .16f).coerceIn(0f, 1f)
        when (q[2].toInt()) {
            0 -> drawCircle(tone.ink, s * .85f, o, alpha = a)
            1 -> rotate(f * 360f, o) { drawRoundRect(tone.ink, Offset(o.x - s * .75f, o.y - s * .75f), Size(s * 1.5f, s * 1.5f), CornerRadius(s * .35f), alpha = a) }
            2 -> { path.blob(o, s, 4, .24f, f * TAU); drawPath(path, tone.ink, alpha = a) }
            else -> { path.blob(o, s, 3, .22f, -f * TAU); drawPath(path, tone.ink, alpha = a) }
        }
    }
}

/**
 * Sheet Effects kosong: satu bentuk ekspresif di tengah, tiga "efek" mengorbit. Bergiliran satu efek menyelam ke
 * dalamnya; bentuk berubah, warnanya berganti, lapisan di belakang merekah lalu merapat. Tanpa bingkai.
 */
@Composable
internal fun EffectsHero(modifier: Modifier) {
    val clock = rememberClock()
    val still = LocalMotion.current.reduced
    val cs = MaterialTheme.colorScheme
    val path = remember { Path() }
    val cols = arrayOf(cs.primary, cs.tertiary, cs.secondary)
    Canvas(modifier.clipToBounds()) {
        val t = if (still) 0f else clock()
        val s = t / 2.4f
        val act = floor(s).toInt(); val f = s - act
        val r = min(size.width * .14f, size.height * .25f)
        if (r < 1f) return@Canvas
        val e = smooth(((f - .42f) / .4f).coerceIn(0f, 1f))
        val hit = sin(((f - .42f) / .5f).coerceIn(0f, 1f) * PI.toFloat())
        val a = LOADER_FNS[act % LOADER_FNS.size]; val b = LOADER_FNS[(act + 1) % LOADER_FNS.size]
        fun shape(c: Offset, radius: Float, turn: Float): Path {
            path.reset()
            for (i in 0..72) {
                val an = i / 72.0 * 2.0 * PI
                val q = ((a(an) + (b(an) - a(an)) * e) / 45.0).toFloat() * radius
                val x = c.x + cos(an.toFloat() + turn) * q; val y = c.y + sin(an.toFloat() + turn) * q
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }
        val main = lerp(cols[act % 3], cols[(act + 1) % 3], e)
        val turn = t * .35f
        val pop = 1f + .16f * hit
        // lapisan efek di belakang
        val spread = r * (.16f + .34f * hit)
        drawPath(shape(Offset(center.x - spread, center.y + spread * .55f), r * pop * .98f, turn - .35f), cs.secondaryContainer)
        drawPath(shape(Offset(center.x + spread, center.y - spread * .55f), r * pop * .98f, turn + .35f), cs.primaryContainer)
        drawPath(shape(center, r * pop, turn), main)
        // tiga efek yang mengorbit; giliran aktif menyelam ke tengah lalu keluar lagi
        for (i in 0..2) {
            val reach = if (i != act % 3) 1f else if (f < .5f) 1f - smooth((f / .5f).coerceIn(0f, 1f)) else smooth(((f - .6f) / .4f).coerceIn(0f, 1f))
            val an = t * .55f + i * TAU / 3f
            val o = Offset(center.x + cos(an) * r * 1.95f * reach, center.y + sin(an) * r * 1.45f * reach)
            val k = r * .24f * (.35f + .65f * reach)
            val col = cols[(i + 1) % 3]
            when (i) {
                0 -> drawCircle(col, k, o)
                1 -> rotate(t * 60f % 360f, o) { drawRoundRect(col, Offset(o.x - k * .9f, o.y - k * .9f), Size(k * 1.8f, k * 1.8f), CornerRadius(k * .5f)) }
                else -> { path.blob(o, k * 1.1f, 4, .34f, -t * 1.2f); drawPath(path, col) }
            }
        }
    }
}
