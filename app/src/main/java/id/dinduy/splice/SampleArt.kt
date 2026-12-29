package id.dinduy.splice

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import kotlin.math.*

/* =====================================================================================
 * SampleArt.kt — "foto contoh" untuk semua thumbnail: gradient abstrak blur dari warna Material You.
 * Hue diambil dari tema (primary, tertiary), terang-gelapnya diatur sendiri supaya selalu kontras.
 * Titik-titik warna dicampur dengan koordinat yang dipelintir, jadi alirannya tetap terbaca saat
 * diblur, digeser, di-zoom, atau didistorsi.
 * A dan B memakai keluarga warna yang berseberangan supaya pergantian transisi langsung terlihat.
 * [cut] = A dengan dua daerah warnanya dibuang (untuk pratinjau Key).
 * ===================================================================================== */

private const val ART = 256
private val POINTS_A = floatArrayOf(.14f, .16f, .84f, .22f, .24f, .84f, .80f, .80f, .52f, .50f)
private val POINTS_B = floatArrayOf(.20f, .24f, .82f, .14f, .14f, .82f, .76f, .74f, .50f, .46f)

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
        val h = hueOf(primary)
        val t = hueOf(tertiary)
        // warna kedua A memakai tertiary; bila terlalu dekat dengan primary, dijauhkan
        val second = if (abs(((t - h + 540.0) % 360.0) - 180.0) >= 40.0) t else h + 70.0
        val key = "${if (dark) 'd' else 'l'}${h.roundToInt()}-${second.roundToInt()}"
        last?.let { if (it.key == key) return it }
        fun tone(light: Double, night: Double, c: Double, hue: Double) = oklch(if (dark) night else light, c, (hue + 360.0) % 360.0)
        val colorsA = intArrayOf(
            tone(.50, .30, .19, h), tone(.72, .64, .20, second), tone(.84, .76, .14, h - 85), tone(.60, .48, .21, h + 20), tone(.93, .90, .06, h + 40),
        )
        val colorsB = intArrayOf(
            tone(.70, .62, .19, h + 125), tone(.91, .87, .15, h + 180), tone(.62, .50, .21, h + 95), tone(.78, .70, .14, h + 245), tone(.95, .93, .07, h + 160),
        )
        val a = IntArray(ART * ART); val cut = IntArray(ART * ART); val b = IntArray(ART * ART)
        mesh(colorsA, POINTS_A, .6f, a, cut)
        mesh(colorsB, POINTS_B, 3.4f, b, null)
        fun bitmap(px: IntArray) = Bitmap.createBitmap(ART, ART, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, ART, 0, 0, ART, ART) }
        return Samples(key, bitmap(a), bitmap(b), bitmap(cut)).also { last = it }
    }

    /** Campuran lima titik warna (bobot 1 / jarak^6) di atas koordinat yang dipelintir gelombang sinus. */
    private fun mesh(colors: IntArray, pts: FloatArray, phase: Float, out: IntArray, cut: IntArray?) {
        val w = FloatArray(colors.size)
        for (y in 0 until ART) for (x in 0 until ART) {
            val u = x / (ART - 1f); val v = y / (ART - 1f)
            val uu = u + .13f * sin(v * 5.6f + phase) + .05f * sin(v * 11f - u * 4f + phase * 2f)
            val vv = v + .13f * sin(u * 5f + phase * 1.7f) + .05f * sin(u * 10f + v * 3f + phase)
            var sum = 0f
            for (i in colors.indices) {
                val dx = uu - pts[i * 2]; val dy = vv - pts[i * 2 + 1]
                val d = dx * dx + dy * dy
                w[i] = 1f / (d * d * d + .00035f); sum += w[i]
            }
            var r = 0f; var g = 0f; var bl = 0f
            for (i in colors.indices) {
                val k = w[i] / sum; val c = colors[i]
                r += k * ((c shr 16) and 255); g += k * ((c shr 8) and 255); bl += k * (c and 255)
            }
            val rgb = (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or bl.toInt().coerceIn(0, 255)
            out[y * ART + x] = (0xFF shl 24) or rgb
            if (cut != null) {
                val keyed = (w[0] + w[2]) / sum
                val alpha = ((1f - (keyed - .35f) / .3f).coerceIn(0f, 1f) * 255f).toInt()
                cut[y * ART + x] = (alpha shl 24) or rgb
            }
        }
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
}
