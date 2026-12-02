package app.dinduy.splice

import android.graphics.*
import android.media.MediaMetadataRetriever
import android.util.LruCache

/** Satu fungsi gambar untuk preview DAN ekspor, jadi hasilnya pasti sama. */
fun drawContent(c: Canvas, clip: Clip, w: Float, h: Float) {
    val k = w / CW; val cx = w / 2; val cy = h / 2
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = clip.color }
    when (clip.kind) {
        Kind.TEXT -> {
            p.textSize = 120f * k; p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
            val lines = clip.text.split("\n"); val lh = p.fontSpacing
            var y = cy - lh * (lines.size - 1) / 2f - (p.ascent() + p.descent()) / 2f
            lines.forEach { c.drawText(it, cx, y, p); y += lh }
        }
        Kind.SHAPE -> {
            val r = 280f * k
            when (clip.shape) {
                0 -> c.drawRoundRect(RectF(cx - r, cy - r, cx + r, cy + r), 90f * k, 90f * k, p)
                1 -> c.drawCircle(cx, cy, r, p)
                else -> c.drawPath(Path().apply {
                    moveTo(cx, cy - r); lineTo(cx + r, cy + r * 0.8f); lineTo(cx - r, cy + r * 0.8f); close()
                }, p)
            }
        }
        else -> {}
    }
}

fun renderBitmap(clip: Clip): Bitmap =
    Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888).also { drawContent(Canvas(it), clip, CW.toFloat(), CH.toFloat()) }

object Media {
    private val cache = LruCache<String, Bitmap>(80)

    fun duration(path: String): Long {
        val r = MediaMetadataRetriever()
        return try { r.setDataSource(path); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 3000L }
        catch (e: Exception) { 3000L } finally { r.release() }
    }

    fun image(path: String, max: Int): Bitmap? {
        val key = "i$path$max"
        cache.get(key)?.let { return it }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= max && o.outHeight / (s * 2) >= max) s *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = s })?.also { cache.put(key, it) }
    }

    /** Potongan thumbnail untuk filmstrip: satu per [step] ms. */
    fun strip(clip: Clip, step: Long): List<Bitmap> {
        if (clip.kind == Kind.IMAGE) return listOfNotNull(image(clip.src, 160))
        val n = (clip.dur / step + 1).toInt().coerceAtMost(40)
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(clip.src)
            (0 until n).mapNotNull { i ->
                val t = clip.inMs + i * step
                val key = "v${clip.src}$t"
                cache.get(key) ?: r.getFrameAtTime(t * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { b ->
                    val sc = 120f / b.height
                    Bitmap.createScaledBitmap(b, (b.width * sc).toInt().coerceAtLeast(1), 120, true).also { cache.put(key, it) }
                }
            }
        } catch (e: Exception) { emptyList() } finally { r.release() }
    }
}
