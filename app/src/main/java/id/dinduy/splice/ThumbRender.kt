package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import java.util.concurrent.Executors
import kotlin.math.*

/* =====================================================================================
 * ThumbRender.kt — thumbnail proyek yang memakai efek warna. Canvas hardware tidak bisa
 * menjalankan matematika per piksel, jadi frame dirender ke bitmap di thread latar dengan
 * rumus yang sama dengan shader. Selama belum jadi, tampil pendekatan matriks warna.
 * draw() hanya boleh dipanggil dari thread utama.
 * ===================================================================================== */

private fun hasColorEfx(c: Clip): Boolean =
    !c.hidden && (c.efx.any { it.on && it.type != EFX_BLUR } || c.children.any { t -> t.clips.any { hasColorEfx(it) } })

object ThumbRender {
    private class Entry(val p: Project, val frames: List<Bitmap?>, val bmp: Bitmap)
    private val cache = object : LruCache<String, Entry>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Entry) = value.bmp.byteCount }
    private val pending = HashSet<String>()
    private val version = mutableIntStateOf(0)
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "thumb-grade").apply { priority = Thread.MIN_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    private val worker = Painter().apply { softLong = LONG }   // hanya dipakai di thread exec
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private const val LONG = 720f

    fun draw(cv: Canvas, painter: Painter, p: Project, fp: FrameProvider) {
        if (p.tracks.none { r -> r.clips.any { hasColorEfx(it) } }) { painter.draw(cv, p, 0.0, fp, effects = true); return }
        version.intValue   // baca state: hasil siap -> gambar ulang
        val layers = renderFrame(p, 0.0)
        // frame diambil di thread utama (ThumbStore tidak aman lintas thread)
        val frames = layers.map { if (it.c.type == "media") fp.frame(it) else null }
        val hit = cache.get(p.id)
        val fresh = hit != null && hit.p === p && hit.frames == frames
        if (!fresh && pending.add(p.id)) {
            val byId = HashMap<String, Bitmap?>(); layers.forEachIndexed { i, l -> byId[l.c.id] = frames[i] }
            val missing = layers.filter { fp.missing(it) }.map { it.c.id }.toHashSet()
            val snap = object : FrameProvider {
                override fun frame(l: Layer) = byId[l.c.id]
                override fun missing(l: Layer) = l.c.id in missing
            }
            exec.execute {
                val bmp = runCatching {
                    val w = p.canvas.w.toFloat(); val h = p.canvas.h.toFloat(); val k = min(1f, LONG / max(w, h))
                    Bitmap.createBitmap(max(1, (w * k).roundToInt()), max(1, (h * k).roundToInt()), Bitmap.Config.ARGB_8888).also {
                        val c = Canvas(it); c.scale(it.width / w, it.height / h)
                        worker.draw(c, p, 0.0, snap, layers = layers, effects = true)
                    }
                }.onFailure { Diag.warn("thumbnail warna gagal", it) }.getOrNull()
                // gagal: kunci dibiarkan di pending supaya tidak dicoba ulang tiap frame
                if (bmp != null) main.post { cache.put(p.id, Entry(p, frames, bmp)); pending.remove(p.id); version.intValue++ }
            }
        }
        if (hit != null && hit.p === p) cv.drawBitmap(hit.bmp, null, RectF(0f, 0f, p.canvas.w.toFloat(), p.canvas.h.toFloat()), paint)
        else painter.draw(cv, p, 0.0, fp, layers = layers, effects = true)
    }
}
