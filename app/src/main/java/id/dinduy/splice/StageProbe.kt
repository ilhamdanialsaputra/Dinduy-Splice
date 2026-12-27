package id.dinduy.splice

import android.graphics.Bitmap
import android.view.TextureView

/**
 * Membaca terang / gelapnya preview TEPAT di bawah garis seleksi dan kursor, supaya warnanya bisa memilih putih atau hitam.
 * Titik sampel (px stage) diisi saat menggambar overlay; gambarnya dibaca dari TextureView dalam ukuran kecil.
 */
internal class StageProbe {
    var tv: TextureView? = null
    private val pts = FloatArray(512)
    private var n = 0
    private var caretX = -1f; private var caretY = -1f
    private val canvas = FloatArray(4)
    private var bmp: Bitmap? = null

    fun begin(left: Float, top: Float, right: Float, bottom: Float) {
        n = 0; caretX = -1f; canvas[0] = left; canvas[1] = top; canvas[2] = right; canvas[3] = bottom
    }

    private fun inCanvas(x: Float, y: Float) = x >= canvas[0] && x <= canvas[2] && y >= canvas[1] && y <= canvas[3]

    /** sampel sepanjang sisi a -> b (hanya bagian yang ada di dalam kanvas, di luar itu garisnya terpotong) */
    fun edge(ax: Float, ay: Float, bx: Float, by: Float) {
        for (i in 0 until 8) {
            val t = (i + .5f) / 8f; val x = ax + (bx - ax) * t; val y = ay + (by - ay) * t
            if (n + 2 <= pts.size && inCanvas(x, y)) { pts[n++] = x; pts[n++] = y }
        }
    }

    fun caret(x: Float, y: Float) { caretX = x; caretY = y }

    /** (luma di garis, luma di kursor) 0..1; null bila tidak bisa dibaca. [page] = luma permukaan di luar kanvas. */
    fun read(page: Float): Pair<Float?, Float?>? {
        val v = tv ?: return null
        if (!v.isAvailable || v.width <= 0 || v.height <= 0 || n == 0) return null
        val w = 144; val h = (w.toLong() * v.height / v.width).toInt().coerceIn(1, 640)
        val b = bmp?.takeIf { it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp = it }
        if (runCatching { v.getBitmap(b) }.isFailure) return null
        fun luma(x: Float, y: Float): Float {
            val c = b.getPixel((x * w / v.width).toInt().coerceIn(0, w - 1), (y * h / v.height).toInt().coerceIn(0, h - 1))
            val a = (c ushr 24) / 255f
            val l = (.2126f * ((c shr 16) and 255) + .7152f * ((c shr 8) and 255) + .0722f * (c and 255)) / 255f
            return l * a + page * (1f - a)
        }
        var sum = 0f; var i = 0
        while (i < n) { sum += luma(pts[i], pts[i + 1]); i += 2 }
        return sum / (n / 2) to if (caretX >= 0f) luma(caretX, caretY) else null
    }

    companion object {
        /** histeresis: warna tidak bolak-balik saat latar berada di tengah */
        fun dark(before: Boolean?, luma: Float) = when (before) { null -> luma < .55f; true -> luma < .62f; false -> luma < .46f }
    }
}
