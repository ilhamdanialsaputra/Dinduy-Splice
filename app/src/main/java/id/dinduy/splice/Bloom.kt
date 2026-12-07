package id.dinduy.splice

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Jendela bentuk-bebas untuk morph "numbuh dari tengah": persegi bertepi tumpul di dalam kotak layer,
 * tiap sudut punya radius sendiri (elips supaya tetap tampak bulat sesudah layer di-skala tak-seragam).
 * Isi layer tidak bergerak; jendela yang membesar yang membuka isinya dari tengah ke luar.
 */
class WindowShape(
    private val l: Float, private val t: Float, private val r: Float, private val b: Float,
    private val tlx: Float, private val tly: Float, private val blx: Float, private val bly: Float,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = (r - l).coerceAtLeast(1f); val h = (b - t).coerceAtLeast(1f)
        // radius tidak boleh melebihi setengah sisi (kiri+kanan dan atas+bawah tetap muat)
        val k = minOf(1f, w / (2f * maxOf(tlx, blx, 1f)), h / (maxOf(tly, 1f) + maxOf(bly, 1f)))
        val top = CornerRadius(tlx * k, tly * k); val bot = CornerRadius(blx * k, bly * k)
        return Outline.Rounded(RoundRect(l, t, l + w, t + h, top, top, bot, bot))
    }
}

/** Bentuk satu radius elips di seluruh kotak layer (dipakai wadah group yang di-skala). */
class EllipseCornerShape(private val rx: Float, private val ry: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(rx.coerceAtMost(size.width / 2f), ry.coerceAtMost(size.height / 2f))))
}

fun blend(a: Float, b: Float, t: Float) = a + (b - a) * t
