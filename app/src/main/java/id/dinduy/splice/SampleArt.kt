package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import kotlin.math.*

/* =====================================================================================
 * SampleArt.kt — "foto contoh" untuk semua thumbnail: gradient yang digambar dari warna Material You.
 * Hue diambil dari tema, terang-gelapnya diatur sendiri supaya selalu kontras (juga pada tema yang pucat).
 * Tiap gambar punya bentuk tegas: tanpa tepi, geser / zoom / blur / distorsi tidak akan terlihat.
 * A = lingkaran + dua bukit. B = persegi miring + garis diagonal, hue dan kecerahan dibalik dari A.
 * [cut] = bentuk depan A tanpa latar (untuk pratinjau Key).
 * ===================================================================================== */

private const val ART = 384

internal class Samples(val key: String, val bmpA: Bitmap, val bmpB: Bitmap, bmpCut: Bitmap) {
    val a = bmpA.asImageBitmap()
    val b = bmpB.asImageBitmap()
    val cut = bmpCut.asImageBitmap()
}

@Composable
internal fun rememberSamples(): Samples {
    val cs = MaterialTheme.colorScheme
    val dark = cs.surface.luminance() < .5f
    return remember(cs.primary, cs.tertiary, dark) { SampleArt.of(cs.primary, cs.tertiary, dark) }
}

private object SampleArt {
    private var last: Samples? = null

    @Synchronized
    fun of(primary: Color, tertiary: Color, dark: Boolean): Samples {
        val hA = hueOf(primary)
        // B harus jauh dari A, dan hindari kuning-zaitun (55..135) yang kusam di kecerahan sedang
        fun good(h: Double) = abs(((h - hA + 540.0) % 360.0) - 180.0) >= 90.0 && h !in 55.0..135.0
        val hB = listOf(hueOf(tertiary), (hA + 150.0) % 360.0, (hA + 240.0) % 360.0).firstOrNull(::good) ?: ((hA + 180.0) % 360.0)
        val key = "${if (dark) 'd' else 'l'}${hA.roundToInt()}-${hB.roundToInt()}"
        last?.let { if (it.key == key) return it }
        return Samples(key, sceneA(hA, dark, true), sceneB(hB, dark), sceneA(hA, dark, false)).also { last = it }
    }

    private fun hueOf(c: Color): Double {
        fun lin(v: Float): Double = if (v <= .04045f) v / 12.92 else ((v + .055) / 1.055).pow(2.4)
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = cbrt(.4122214708 * r + .5363325363 * g + .0514459929 * b)
        val m = cbrt(.2119034982 * r + .6806995451 * g + .1073969566 * b)
        val s = cbrt(.0883024619 * r + .2817188376 * g + .6299787005 * b)
        val oa = 1.9779984951 * l - 2.4285922050 * m + .4505937099 * s
        val ob = .0259040371 * l + .7827717662 * m - .8086757660 * s
        return (Math.toDegrees(atan2(ob, oa)) + 360.0) % 360.0
    }

    private fun gradient(x0: Float, y0: Float, x1: Float, y1: Float, from: Int, to: Int) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { shader = LinearGradient(x0, y0, x1, y1, from, to, Shader.TileMode.CLAMP) }

    private fun sceneA(h: Double, dark: Boolean, back: Boolean): Bitmap {
        val out = Bitmap.createBitmap(ART, ART, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val s = ART.toFloat()
        fun tone(light: Double, night: Double, c: Double, hue: Double = h) = oklch(if (dark) night else light, c, hue % 360.0)
        if (back) cv.drawRect(0f, 0f, s, s, gradient(0f, 0f, s, s, tone(.95, .36, .045), tone(.80, .22, .10, h + 40.0)))
        val sun = h + 75.0
        cv.drawCircle(250f, 142f, 56f, gradient(200f, 90f, 300f, 195f, tone(.82, .91, .15, sun), tone(.64, .72, .17, sun)))
        cv.drawPath(
            Path().apply { moveTo(0f, 250f); cubicTo(70f, 170f, 150f, 170f, 225f, 250f); cubicTo(280f, 305f, 330f, 250f, s, 225f); lineTo(s, s); lineTo(0f, s); close() },
            gradient(0f, 180f, s, s, tone(.68, .66, .12), tone(.56, .50, .13)),
        )
        cv.drawPath(
            Path().apply { moveTo(0f, 300f); cubicTo(90f, 340f, 160f, 240f, 250f, 265f); cubicTo(310f, 282f, 350f, 310f, s, 300f); lineTo(s, s); lineTo(0f, s); close() },
            gradient(0f, 250f, s, s, tone(.50, .82, .13), tone(.36, .66, .11)),
        )
        return out
    }

    private fun sceneB(h: Double, dark: Boolean): Bitmap {
        val out = Bitmap.createBitmap(ART, ART, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val s = ART.toFloat()
        fun tone(light: Double, night: Double, c: Double, hue: Double = h) = oklch(if (dark) night else light, c, hue % 360.0)
        cv.drawRect(0f, 0f, s, s, gradient(s, 0f, 0f, s, tone(.68, .80, .13), tone(.46, .60, .14, h + 45.0)))
        val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone(.78, .68, .11); strokeWidth = 30f; strokeCap = Paint.Cap.ROUND }
        for (i in 0..2) cv.drawLine(210f + i * 66f, 350f, 360f + i * 66f, 200f, stripe)
        cv.save()
        cv.rotate(45f, 148f, 185f)
        cv.drawRoundRect(RectF(78f, 115f, 218f, 255f), 40f, 40f, gradient(78f, 115f, 218f, 255f, tone(.97, .30, .04), tone(.87, .20, .09, h + 30.0)))
        cv.restore()
        cv.drawCircle(285f, 118f, 34f, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 18f; color = tone(.96, .28, .05) })
        return out
    }
}
