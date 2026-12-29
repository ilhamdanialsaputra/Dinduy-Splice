package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.*

/* =====================================================================================
 * EffectsEmpty.kt — sheet Effects saat klip belum punya efek: cerita "efek = lapisan di atas klip".
 * Digambar 2D; perspektifnya dihitung sendiri lalu tiap lapisan dipetakan ke segi empat (setPolyToPoly).
 *
 * Satu putaran [LOOP] detik:
 *   hasil lama terbang ke arah kamera dan klip asli rebah -> tiga lapisan efek jatuh menghantam bergiliran
 *   -> tumpukan merekah sambil berputar satu putaran penuh -> menghantam jadi satu, berdiri menghadap depan.
 * ===================================================================================== */

private const val LOOP = 6.6f
private const val MERGE = 5.05f                 // saat semua lapisan menyatu
private const val SIDE = 256                    // sisi gambar tiap lapisan
private const val PAD = 12                      // tepi bening supaya pinggiran tetap halus setelah dimiringkan
private const val CAM = 3.5f                    // jarak kamera: makin kecil makin ekstrem perspektifnya
private val EMPH = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val SWING = CubicBezierEasing(.65f, 0f, .15f, 1f)
private val HITS = floatArrayOf(1.27f, 1.82f, 2.37f, MERGE)

private fun seg(t: Float, start: Float, dur: Float) = ((t - start) / dur).coerceIn(0f, 1f)

private class FxPanes(val base: Bitmap, val layers: List<Bitmap>, val result: Bitmap, val side: Bitmap)

/** [shadow] / [light] = dua warna tema untuk perubahan "Color" (duotone). */
private fun buildPanes(photo: Bitmap, shadow: Int, light: Int, rim: Int, edge: Int, glass: Int): FxPanes {
    val full = SIDE + 2 * PAD
    val box = RectF(PAD.toFloat(), PAD.toFloat(), (PAD + SIDE).toFloat(), (PAD + SIDE).toFloat())
    val round = 34f
    fun blank() = Bitmap.createBitmap(full, full, Bitmap.Config.ARGB_8888)
    // duotone: gelap -> [shadow], terang -> [light]
    fun channel(c: Int, shift: Int) = ((c shr shift) and 255).toFloat()
    val duotone = FloatArray(20).also { m ->
        intArrayOf(16, 8, 0).forEachIndexed { row, shift ->
            val span = (channel(light, shift) - channel(shadow, shift)) / 255f
            m[row * 5] = span * .299f; m[row * 5 + 1] = span * .587f; m[row * 5 + 2] = span * .114f; m[row * 5 + 4] = channel(shadow, shift)
        }
        m[18] = 1f
    }
    fun android.graphics.Canvas.picture(opacity: Int, toned: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(SIDE.toFloat() / photo.width, SIDE.toFloat() / photo.height); postTranslate(PAD.toFloat(), PAD.toFloat()) })
        }
        if (toned) p.colorFilter = ColorMatrixColorFilter(ColorMatrix(duotone))
        p.alpha = opacity
        drawRoundRect(box, round, round, p)
    }
    fun android.graphics.Canvas.mosaic(opacity: Int) {
        val n = 8
        val c = SIDE.toFloat() / n
        val small = Bitmap.createScaledBitmap(photo, n * 4, n * 4, true)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until n) for (j in 0 until n) {
            val px = small.getPixel(i * 4 + 2, j * 4 + 2)
            val lum = (channel(px, 16) * .299f + channel(px, 8) * .587f + channel(px, 0) * .114f) / 255f
            p.color = androidx.core.graphics.ColorUtils.blendARGB(shadow, light, lum)
            p.alpha = if ((i + j) % 2 == 0) opacity else (opacity * .28f).toInt()
            drawRoundRect(PAD + i * c + 2, PAD + j * c + 2, PAD + (i + 1) * c - 2, PAD + (j + 1) * c - 2, 8f, 8f, p)
        }
    }
    fun android.graphics.Canvas.dots(opacity: Int) {
        val c = SIDE / 7f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; alpha = opacity }
        for (i in 0..6) for (j in 0..6) {
            val k = hypot(i - 3f, j - 3f) / 4.24f
            drawCircle(PAD + (i + .5f) * c, PAD + (j + .5f) * c, c * (.40f - .26f * k), p)
        }
    }
    fun android.graphics.Canvas.border() {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = rim; alpha = 235 }
        drawRoundRect(RectF(box).apply { inset(2.5f, 2.5f) }, round - 2.5f, round - 2.5f, p)
    }
    fun pane(draw: android.graphics.Canvas.() -> Unit) = blank().also { android.graphics.Canvas(it).draw() }
    fun solid(fill: Int) = pane { drawRoundRect(box, round, round, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }) }

    return FxPanes(
        base = pane { picture(255, false) },
        layers = listOf(
            pane { picture(240, true); border() },
            pane { mosaic(240); border() },
            pane { drawRoundRect(box, round, round, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = glass }); dots(245); border() },
        ),
        result = pane { picture(255, true); mosaic(120); dots(120); border() },
        side = solid(edge),
    )
}

/** Kamera: putar (yaw), dongakkan (pitch), perspektif, lalu muatkan tumpukan ke kanvas. Tanpa alokasi per frame. */
private class Cam {
    var cosPitch = 0f; var sinPitch = 1f; var yaw = 0f; var unit = 1f
    var zoom = 1f; var midX = 0f; var midY = 0f; var cx = 0f; var cy = 0f
    var x = 0f; var y = 0f; var s = 1f

    fun raw(px: Float, h: Float, pz: Float, extraYaw: Float) {
        val a = (yaw + extraYaw) * (PI.toFloat() / 180f)
        val x1 = px * cos(a) - pz * sin(a); val z1 = px * sin(a) + pz * cos(a)
        val up = h * cosPitch + z1 * sinPitch
        val depth = z1 * cosPitch - h * sinPitch
        s = CAM / max(CAM + depth, .7f)
        x = x1 * s * unit; y = -up * s * unit
    }

    fun project(px: Float, h: Float, pz: Float, extraYaw: Float = 0f) {
        raw(px, h, pz, extraYaw)
        x = cx + (x - midX) * zoom; y = cy + (y - midY) * zoom; s *= zoom
    }

    /** bingkai tumpukan (lantai s.d. [top]) supaya tidak pernah keluar kanvas */
    fun fit(width: Float, height: Float, top: Float) {
        var l = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var t = Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in 0..7) {
            raw(if (i % 4 == 0 || i % 4 == 3) -1f else 1f, if (i < 4) 0f else top, if (i % 4 < 2) 1f else -1f, 0f)
            l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y)
        }
        zoom = minOf(1f, height * .82f / (b - t).coerceAtLeast(1f), width * .90f / (r - l).coerceAtLeast(1f))
        midX = (l + r) / 2f; midY = (t + b) / 2f; cx = width / 2f; cy = height / 2f
    }
}

private class Scratch {
    val cam = Cam()
    val path = Path()
    val matrix = Matrix()
    val src = (SIDE + 2 * PAD).toFloat().let { n -> floatArrayOf(0f, 0f, n, 0f, n, n, 0f, n) }
    val dst = FloatArray(8)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
}

private fun DrawScope.quad(k: Scratch, img: Bitmap, h: Float, alpha: Float, yaw: Float, size: Float) {
    if (alpha <= .01f) return
    val e = size * (SIDE + 2f * PAD) / SIDE
    for (i in 0..3) {
        k.cam.project(if (i == 0 || i == 3) -e else e, h, if (i < 2) e else -e, yaw)
        k.dst[i * 2] = k.cam.x; k.dst[i * 2 + 1] = k.cam.y
    }
    if (!k.matrix.setPolyToPoly(k.src, 0, k.dst, 0, 4)) return
    k.paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
    drawIntoCanvas { it.nativeCanvas.drawBitmap(img, k.matrix, k.paint) }
}

/** Lempeng bertebal: tiga salinan sisi di bawahnya, lalu permukaannya. */
private fun DrawScope.slab(k: Scratch, img: Bitmap, side: Bitmap, h: Float, alpha: Float = 1f, yaw: Float = 0f, size: Float = 1f, sideAlpha: Float = .95f) {
    for (j in 3 downTo 1) quad(k, side, h - .022f * j, alpha * sideAlpha, yaw, size)
    quad(k, img, h, alpha, yaw, size)
}

/** Garis persegi membulat yang rebah di ketinggian [h]. */
private fun DrawScope.ring(k: Scratch, h: Float, size: Float, color: Color, alpha: Float, width: Float, yaw: Float = 0f) {
    if (alpha <= .01f) return
    val rr = .27f
    k.path.reset()
    for (corner in 0..3) {
        val sx = if (corner == 0 || corner == 3) 1f else -1f
        val sz = if (corner < 2) 1f else -1f
        for (j in 0..8) {
            val a = (corner * 90f + j * 11.25f) * (PI.toFloat() / 180f)
            k.cam.project((sx * (1 - rr) + rr * cos(a)) * size, h, (sz * (1 - rr) + rr * sin(a)) * size, yaw)
            if (corner == 0 && j == 0) k.path.moveTo(k.cam.x, k.cam.y) else k.path.lineTo(k.cam.x, k.cam.y)
        }
    }
    k.path.close()
    drawPath(k.path, color, alpha = alpha.coerceIn(0f, 1f), style = Stroke(width, join = StrokeJoin.Round))
}

@Composable
internal fun EffectsHero(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.surface.luminance() < .5f
    val ctx = LocalContext.current
    val photo = remember { BitmapFactory.decodeResource(ctx.resources, R.drawable.fx_portrait) }
    val rim = if (dark) cs.onPrimaryContainer else cs.primary
    val edge = if (dark) cs.primaryContainer else lerp(cs.primary, Color.Black, .35f)
    val glass = if (dark) rim.copy(alpha = .15f) else cs.primary.copy(alpha = .6f)
    val shadow = if (dark) cs.primaryContainer else cs.onPrimaryContainer
    val light = if (dark) cs.tertiary else cs.tertiaryContainer
    val panes = remember(shadow, light, rim, edge, glass) { buildPanes(photo, shadow.toArgb(), light.toArgb(), rim.toArgb(), edge.toArgb(), glass.toArgb()) }
    val k = remember { Scratch() }
    val still = LocalMotion.current.reduced
    // jam sendiri: selalu mulai dari awal cerita saat sheet dibuka
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            time += ((now - last) / 1e9f).coerceAtMost(.05f); last = now
        }
    }

    Canvas(modifier.clipToBounds()) {
        val t = if (still) 3.9f else time % LOOP
        val firstLoop = time < LOOP
        val tilt = EMPH.transform(seg(t, .15f, .95f))
        val back = SWING.transform(seg(t, 4.6f, .75f))
        var pitch = 90f - 57f * tilt + 10f * EMPH.transform(seg(t, 2.9f, .7f))
        pitch += (90f - pitch) * back
        var yaw = -38f * tilt + if (still) 0f else 360f * SWING.transform(seg(t, 2.9f, 1.75f))
        yaw += (360f - yaw) * back

        // jarak antar lapisan: rapat, merekah dengan sedikit lewat batas, lalu dihantam rapat lagi
        val o = seg(t, 2.9f, .65f) - 1f
        val open = 1f + 2.2f * o * o * o + 1.2f * o * o
        val close = seg(t, MERGE - .45f, .45f)
        val gap = (.15f + .47f * open) * (1f - close * close * close)
        val merged = t >= MERGE

        var squash = 0f
        for (hit in HITS) { val x = t - hit; if (x > 0f) squash += -.13f * exp(-x * 8f) * sin(x * 21f) }

        var top = 0f
        if (!merged) for (i in 0..2) top += gap * EMPH.transform(seg(t, HITS[i] - .22f, .4f))
        val cam = k.cam
        val a = pitch * (PI.toFloat() / 180f)
        cam.cosPitch = cos(a); cam.sinPitch = sin(a); cam.yaw = yaw
        cam.unit = min(size.height * .30f, size.width * .26f)
        cam.fit(size.width, size.height, top)
        val dp = 1.dp.toPx()

        // lantai: dua garis besar yang ikut berputar
        if (!merged) {
            val show = tilt * (1f - back)
            ring(k, -.05f, 1.35f, cs.primary, show * .28f, 1.5f * dp)
            ring(k, -.05f, 1.75f, cs.primary, show * .14f, 1.5f * dp)
        }

        if (merged) {
            val x = t - MERGE
            slab(k, panes.result, panes.side, squash, size = 1f + .10f * exp(-x * 7f) * sin(x * 16f))
        } else {
            slab(k, panes.base, panes.side, squash)
        }

        // gelombang benturan
        for (n in HITS.indices) {
            val x = (t - HITS[n]) / .6f
            if (x <= 0f || x >= 1f) continue
            val h = if (n == 3) 0f else gap * (n + 1)
            val e = EMPH.transform(x)
            ring(k, h, 1f + e, if (n == 3) cs.tertiary else rim, 1f - x, (7f * (1f - x) + 1f) * dp)
            ring(k, h, 1f + .6f * e, cs.primary, (1f - x) * .6f, (3f * (1f - x) + 1f) * dp)
        }

        // tiga lapisan efek jatuh dari atas sambil terpelintir
        if (!merged) for (i in 0..2) {
            val start = HITS[i] - .42f
            if (t < start) continue
            val q = seg(t, start, .42f)
            val h = gap * (i + 1) + 3f * (1f - q.pow(2.4f)) + if (q >= 1f) squash else 0f
            val twist = (if (i % 2 == 0) 75f else -75f) * (1f - q).pow(1.5f)
            val alpha = min(1f, q * 4f)
            if (q < 1f) for (g in 3 downTo 1) ring(k, h + g * .28f * q, 1f, rim, (.45f - .12f * g) * alpha, 2f * dp, twist)
            slab(k, panes.layers[i], panes.side, h, alpha, twist, 1f + .25f * (1f - q), if (i == 2) .25f else .95f)
        }

        // serpihan
        for (n in HITS.indices) {
            val x = (t - HITS[n]) / .7f
            if (x <= 0f || x >= 1f) continue
            val count = if (n == 3) 18 else 12
            val h = if (n == 3) 0f else gap * (n + 1)
            val e = EMPH.transform(x)
            for (j in 0 until count) {
                val an = j.toFloat() / count * 2f * PI.toFloat() + n * .7f
                val rad = 1.05f + (.75f + .35f * ((j * 7) % 3) / 2f) * e
                cam.project(cos(an) * rad, h + .9f * sin(PI.toFloat() * x) * (.4f + .3f * (j % 3)), sin(an) * rad)
                val r = (if (j % 3 == 0) .085f else .055f) * cam.unit * cam.s * (1f - x * x)
                val color = when (j % 3) { 0 -> cs.tertiary; 1 -> rim; else -> cs.primary }
                val c = Offset(cam.x, cam.y)
                if (j % 2 == 0) drawCircle(color, r, c) else {
                    k.path.reset()
                    for (m in 0..3) {
                        val b = x * 7f + j + m * PI.toFloat() / 2f
                        val px = c.x + r * 1.3f * cos(b); val py = c.y + r * 1.3f * sin(b)
                        if (m == 0) k.path.moveTo(px, py) else k.path.lineTo(px, py)
                    }
                    k.path.close()
                    drawPath(k.path, color)
                }
            }
        }

        // hasil putaran sebelumnya terbang melewati kamera, memperlihatkan klip asli di bawahnya
        if (t < .75f && !firstLoop && !still) {
            val q = seg(t, 0f, .75f)
            slab(k, panes.result, panes.side, .02f + 2.5f * q * q, 1f - q.pow(1.6f), 36f * q * q, 1f + .1f * q)
        }
    }
}
