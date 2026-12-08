package id.dinduy.splice

import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListSet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/* =====================================================================================
 * FilmStrip.kt — frame demi frame di klip video (timeline utama) dan di strip keyframe inspektur.
 *
 * - Tiap tile = satu frame asli video pada waktu sumber di tengah tile. Lebar tile tetap (tinggi x aspek),
 *   jadi saat zoom yang berubah adalah WAKTU tiap tile: frame-nya ikut menyesuaikan.
 * - Waktu dikuantisasi ke "langkah" (1/30 dtk ... 30 dtk) mengikuti zoom, supaya cache dipakai ulang.
 * - Frame yang belum ada diganti frame terdekat yang sudah ada (tidak pernah kosong / berkedip saat zoom).
 * - Dekode di SATU thread latar prioritas rendah, latest-wins per pemilik, berhenti saat play / export / panas.
 * - Tidak menyentuh CodecBudget: hanya MediaMetadataRetriever (OPTION_CLOSEST_SYNC, cepat), maks 3 file terbuka.
 * ===================================================================================== */
object FilmStrip {
    /** naik tiap ada frame baru -> gambar ulang (dibaca di draw scope) */
    val version = mutableIntStateOf(0)

    class Want(val path: String, val ms: Long, val w: Int, val h: Int)

    private const val LONG_SIDE = 256
    private val cache = object : LruCache<String, ImageBitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().byteCount
    }
    private val have = ConcurrentHashMap<String, ConcurrentSkipListSet<Long>>()   // path -> waktu (ms) yang pernah masuk cache
    private val pending = ConcurrentHashMap<String, List<Want>>()                 // pemilik -> daftar minta terbaru
    private val bad = ConcurrentHashMap.newKeySet<String>()
    private val rets = LinkedHashMap<String, MediaMetadataRetriever>()            // hanya diakses dari thread filmstrip
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "filmstrip").apply { priority = Thread.MIN_PRIORITY } }
    private val running = AtomicBoolean(false)

    private val STEPS = doubleArrayOf(1 / 30.0, .1, .2, .5, 1.0, 2.0, 5.0, 10.0, 30.0)
    fun step(tileSrcSec: Double): Double = STEPS.lastOrNull { it <= tileSrcSec } ?: STEPS[0]
    fun bucketMs(srcT: Double, step: Double): Long = (Math.round(srcT / step) * step * 1000.0).toLong()
    private fun key(path: String, ms: Long) = "$path@$ms"

    /** Frame tepat di ms, atau frame terdekat yang sudah ada (maks selisih maxGapMs); null bila belum ada apa pun. */
    fun get(path: String, ms: Long, maxGapMs: Long): ImageBitmap? {
        cache.get(key(path, ms))?.let { return it }
        val s = have[path] ?: return null
        val lo = s.floor(ms); val hi = s.ceiling(ms)
        val near = when { lo == null -> hi; hi == null -> lo; else -> if (ms - lo <= hi - ms) lo else hi } ?: return null
        if (abs(near - ms) > maxGapMs) return null
        val b = cache.get(key(path, near))
        if (b == null) s.remove(near)
        return b
    }

    /** Daftar frame yang diperlukan pemilik (satu klip / satu strip). Mengganti daftar lama (latest-wins). */
    fun want(owner: String, list: List<Want>) {
        val need = list.filter { it.path !in bad && cache.get(key(it.path, it.ms)) == null }
        if (need.isEmpty()) { pending.remove(owner); return }
        pending[owner] = need
        kick()
    }

    private fun kick() {
        if (running.compareAndSet(false, true)) exec.execute {
            try { loop() } catch (e: Throwable) { Diag.warn("FilmStrip loop gagal", e) }
            finally { running.set(false); if (pending.isNotEmpty()) kick() }
        }
    }

    private fun loop() {
        while (true) {
            if (Perf.backgroundPaused()) { if (pending.isEmpty()) return; Thread.sleep(300); continue }
            val e = pending.entries.firstOrNull() ?: return
            val owner = e.key; val list = e.value
            pending.remove(owner, list)
            var first = true
            for (w in list) {
                if (!first && (pending.containsKey(owner) || Perf.backgroundPaused())) break   // daftar baru menggantikan / mulai play
                first = false
                if (w.path in bad || cache.get(key(w.path, w.ms)) != null) continue
                try {
                    val r = retr(w.path)
                    val (dw, dh) = scaledDims(w.w, w.h, LONG_SIDE)
                    val us = w.ms * 1000L
                    val b = if (dw > 0) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, dw, dh) else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (b != null) {
                        cache.put(key(w.path, w.ms), b.asImageBitmap())
                        have.getOrPut(w.path) { ConcurrentSkipListSet() }.add(w.ms)
                        version.intValue++
                    }
                } catch (t: Throwable) {
                    bad.add(w.path); rets.remove(w.path)?.let { runCatching { it.release() } }
                    Diag.warn("FilmStrip dekode gagal: ${w.path}", t)
                }
            }
        }
    }

    private fun retr(path: String): MediaMetadataRetriever {
        rets.remove(path)?.let { rets[path] = it; return it }   // pindah ke urutan terbaru
        val r = MediaMetadataRetriever().apply { setDataSource(path) }
        rets[path] = r
        while (rets.size > 3) { val k = rets.keys.first(); rets.remove(k)?.let { runCatching { it.release() } } }
        return r
    }

    /** Dipanggil saat editor ditutup. */
    fun release() {
        pending.clear()
        exec.execute { rets.values.forEach { runCatching { it.release() } }; rets.clear(); cache.evictAll(); have.clear(); bad.clear() }
    }
}

/**
 * Gambar filmstrip satu klip video. Koordinat canvas lokal (y 0..th).
 * @param x0       x canvas untuk waktu klip 0 (boleh negatif / di luar layar)
 * @param th       tinggi tile (px)
 * @param pxPerSec px per detik waktu klip (zoom)
 * @param clipL/R  batas kiri/kanan klip di canvas (px)
 * @param visL/R   batas yang terlihat di canvas (px); hanya tile di irisan ini yang digambar / diminta
 */
internal fun DrawScope.drawFilmStrip(owner: String, m: MediaRef, inn: Double, speed: Double, x0: Float, th: Float, pxPerSec: Float, clipL: Float, clipR: Float, visL: Float, visR: Float) {
    FilmStrip.version.intValue   // baca state: frame baru siap -> gambar ulang
    val path = m.path ?: return
    if (pxPerSec <= 0f || th <= 1f) return
    val asp = if (m.w > 0 && m.h > 0) m.w.toFloat() / m.h else 16f / 9f
    val tw = (th * asp).coerceAtLeast(8f)
    val spd = if (speed > 0.0) speed else 1.0
    val step = FilmStrip.step((tw / pxPerSec * spd).toDouble())
    val lo = max(clipL, visL); val hi = min(clipR, visR)
    if (hi <= lo) return
    val i0 = floor((lo - x0) / tw).toInt().coerceAtLeast(0)
    val i1 = ceil((hi - x0) / tw).toInt()
    if (i1 <= i0 || i1 - i0 > 400) return
    val srcMax = max(0.0, m.srcDur - .05)
    val mid = (lo + hi) / 2f
    val wants = ArrayList<Pair<Float, FilmStrip.Want>>()
    val gap = (step * 8000.0).toLong().coerceAtLeast(500L)
    clipRect(lo, 0f, hi, th) {
        for (i in i0 until i1) {
            val xl = x0 + i * tw; val cx = xl + tw / 2f
            val srcT = (inn + ((cx - x0) / pxPerSec) * spd).coerceIn(0.0, srcMax)
            val ms = FilmStrip.bucketMs(srcT, step)
            wants.add(abs(cx - mid) to FilmStrip.Want(path, ms, m.w, m.h))
            val bmp = FilmStrip.get(path, ms, gap) ?: continue
            val l = floor(xl).toInt(); val r = ceil(xl + tw).toInt()
            drawImage(bmp, dstOffset = IntOffset(l, 0), dstSize = IntSize(max(1, r - l), th.toInt().coerceAtLeast(1)))
        }
    }
    wants.sortBy { it.first }
    FilmStrip.want(owner, wants.map { it.second })
}
