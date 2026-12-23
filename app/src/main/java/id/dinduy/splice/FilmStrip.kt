package id.dinduy.splice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.File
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

    /** tolMs = selisih waktu yang masih dianggap "frame yang sama" (setengah langkah kuantisasi) */
    class Want(val path: String, val ms: Long, val w: Int, val h: Int, val tolMs: Long)

    private const val LONG_SIDE = 256
    private val cache = object : LruCache<String, ImageBitmap>(40 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().byteCount
        /**
         * Frame yang terbuang dari cache WAJIB ikut keluar dari indeks `have`. Dulu indeks menyebut frame yang sudah tidak ada: `want()` mengira tile sudah
         * tersedia (tidak diminta), `get()` tidak menemukannya (tile kosong), dan tidak ada yang memicu gambar ulang -> tile baru muncul setelah klip diketuk.
         */
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ImageBitmap, newValue: ImageBitmap?) {
            if (newValue != null) return
            val at = key.lastIndexOf('@'); if (at <= 0) return
            val ms = key.substring(at + 1).toLongOrNull() ?: return
            have[key.substring(0, at)]?.remove(ms)
        }
    }
    private val have = ConcurrentHashMap<String, ConcurrentSkipListSet<Long>>()   // path -> waktu (ms) yang ada di cache memori
    private val pending = ConcurrentHashMap<String, List<Want>>()                 // pemilik -> daftar minta terbaru
    /** path yang baru saja gagal didekode -> boleh dicoba lagi setelah waktu ini (ms uptime). Dulu permanen: satu kegagalan sesaat (decoder HW penuh) membuat klip tanpa tile selamanya. */
    private val badUntil = ConcurrentHashMap<String, Long>()
    private val ui = Handler(Looper.getMainLooper())
    private fun isBad(path: String): Boolean {
        val u = badUntil[path] ?: return false
        if (SystemClock.elapsedRealtime() >= u) { badUntil.remove(path); return false }
        return true
    }
    private fun markBad(path: String) {
        badUntil[path] = SystemClock.elapsedRealtime() + 4_000L
        ui.postDelayed({ version.intValue++ }, 4_200L)   // gambar ulang setelah masa tunggu habis, jadi tile diminta lagi tanpa menunggu sentuhan
    }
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
        val need = list.filter { !isBad(it.path) && cache.get(key(it.path, it.ms)) == null && !nearHave(it.path, it.ms, it.tolMs) }
        if (need.isEmpty()) { pending.remove(owner); return }
        pending[owner] = need
        kick()
    }

    /** sudah ada frame (di memori) dalam toleransi tol dari ms? */
    private fun nearHave(path: String, ms: Long, tol: Long): Boolean {
        val s = have[path] ?: return false
        val lo = s.floor(ms); val hi = s.ceiling(ms)
        return (lo != null && ms - lo <= tol) || (hi != null && hi - ms <= tol)
    }

    /* ---------- cache disk (dibangun saat "Optimizing media" lewat ProxyStore, dipakai sebagai alas instan) ---------- */
    @Volatile private var root: File? = null
    private const val DISK_VER = "_f2"   // naik bila cara ambil frame berubah: cache lama (keyframe terdekat -> frame berulang) dibuang

    /** Sumber dekode: proxy all-intra bila siap (tiap frame keyframe -> CLOSEST_SYNC sudah tepat & cepat), selain itu file asli. */
    private class Src(val path: String, val mode: Int)
    private fun srcOf(path: String): Src {
        val px = runCatching { ProxyStore.lookup(path) }.getOrNull()
        return if (px != null && File(px).exists()) Src(px, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        else Src(path, MediaMetadataRetriever.OPTION_CLOSEST)   // file asli bisa berkeyframe jarang (4-10 dtk): wajib frame akurat
    }
    private class DiskIdx(val times: LongArray, val stamp: Long, val complete: Boolean)
    private val disk = ConcurrentHashMap<String, DiskIdx>()
    fun init(ctx: Context) {
        if (root == null) root = File(ctx.applicationContext.filesDir, "filmstrip").apply { mkdirs() }
        runCatching { root?.listFiles()?.forEach { if (it.isDirectory && !it.name.endsWith(DISK_VER)) it.deleteRecursively() } }   // buang cache format lama
    }
    private fun diskDir(path: String): File? { val r = root ?: return null; val f = File(path); return File(r, f.nameWithoutExtension + "_" + f.length() + DISK_VER) }
    fun isDone(path: String): Boolean = diskDir(path)?.let { File(it, ".done").exists() } ?: false
    fun removeDisk(path: String) { diskDir(path)?.deleteRecursively(); disk.remove(path) }

    private fun diskIdx(path: String): DiskIdx? {
        val dir = diskDir(path) ?: return null
        val cur = disk[path]; val now = SystemClock.elapsedRealtime()
        if (cur != null && (cur.complete || now - cur.stamp < 2000L)) return cur
        val names = dir.list() ?: return null
        val ts = names.mapNotNull { if (it.endsWith(".jpg")) it.removeSuffix(".jpg").toLongOrNull() else null }.sorted().toLongArray()
        val idx = DiskIdx(ts, now, File(dir, ".done").exists()); disk[path] = idx; return idx
    }
    private fun nearestDisk(idx: DiskIdx, ms: Long): Long? {
        val a = idx.times; if (a.isEmpty()) return null
        var i = java.util.Arrays.binarySearch(a, ms); if (i >= 0) return a[i]
        i = -i - 1
        return when { i <= 0 -> a[0]; i >= a.size -> a[a.size - 1]; else -> if (ms - a[i - 1] <= a[i] - ms) a[i - 1] else a[i] }
    }

    /**
     * Bangun frame cache di disk untuk SATU video (blok; dipanggil dari worker ProxyStore, jadi progresnya tampil di
     * layar "Optimizing media"). Satu frame per sel waktu (>= 0,5 dtk, maks ~200 frame), disimpan JPEG kecil.
     * Dapat dilanjutkan: file yang sudah ada dilewati. [check] boleh melempar untuk menjeda / membatalkan.
     */
    fun prefetch(path: String, w: Int, h: Int, durSec: Double, progress: (Float) -> Unit, check: () -> Unit) {
        val dir = diskDir(path) ?: return
        if (File(dir, ".done").exists()) return
        dir.mkdirs()
        val dms = (max(durSec, .1) * 1000.0).toLong()
        val grid = max(500L, ((dms / 200L + 99L) / 100L) * 100L)
        val n = (dms / grid).toInt() + 1
        val r = MediaMetadataRetriever()
        try {
            val src = srcOf(path)
            r.setDataSource(src.path)
            val (dw, dh) = scaledDims(w, h, LONG_SIDE)
            for (i in 0 until n) {
                check()
                val ms = min(i * grid + grid / 2, max(0L, dms - 1L))
                val f = File(dir, "$ms.jpg")
                if (!f.exists() || f.length() == 0L) {
                    val b = if (dw > 0) r.getScaledFrameAtTime(ms * 1000L, src.mode, dw, dh) else r.getFrameAtTime(ms * 1000L, src.mode)
                    if (b != null) {
                        val tmp = File(dir, "$ms.tmp")
                        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 72, it) }
                        if (!tmp.renameTo(f)) tmp.delete()
                        b.recycle()
                    }
                }
                progress((i + 1f) / n)
            }
            File(dir, ".done").writeText(grid.toString())
            disk.remove(path)
        } finally { runCatching { r.release() } }
    }

    private fun kick() {
        if (running.compareAndSet(false, true)) exec.execute {
            try { loop() } catch (e: Throwable) { Diag.warn("FilmStrip loop gagal", e) }
            finally { running.set(false); if (pending.isNotEmpty()) kick() }
        }
    }

    private fun loop() {
        while (true) {
            // hanya play / export yang menghentikan; panas cukup memperlambat (dekode thumbnail kecil & murah, dulu thermal>=3 membuat tile tak pernah ter-update)
            if (Perf.playing || Perf.exporting) { if (pending.isEmpty()) return; Thread.sleep(300); continue }
            val e = pending.entries.firstOrNull { it.key.startsWith("ks:") } ?: pending.entries.firstOrNull() ?: return   // strip inspektur (yang sedang dibuka) didahulukan
            if (Perf.hot()) Thread.sleep(60)
            val owner = e.key; val list = e.value
            pending.remove(owner, list)
            // lintasan 1: alas instan dari cache disk (frame terdekat), supaya tile tidak kosong sambil menunggu frame persis
            for (w in list) {
                if (isBad(w.path) || cache.get(key(w.path, w.ms)) != null) continue
                try {
                    val idx = diskIdx(w.path) ?: continue
                    val g = nearestDisk(idx, w.ms) ?: continue
                    if (cache.get(key(w.path, g)) != null) continue
                    val bmp = BitmapFactory.decodeFile(File(diskDir(w.path)!!, "$g.jpg").path) ?: continue
                    cache.put(key(w.path, g), bmp.asImageBitmap())
                    have.getOrPut(w.path) { ConcurrentSkipListSet() }.add(g)
                    version.intValue++
                } catch (t: Throwable) { Diag.warn("FilmStrip disk gagal", t) }
            }
            // lintasan 2: frame persis lewat retriever, hanya yang belum tercakup frame terdekat dalam toleransi
            var first = true
            for ((wi, w) in list.withIndex()) {
                if (!first) {   // daftar baru yang beda sasaran menggantikan / mulai play
                    // play / export menyela: sisa daftar dikembalikan ke antrean (dulu hilang, tile sisanya tak pernah diminta lagi)
                    if (Perf.playing || Perf.exporting) { pending.putIfAbsent(owner, list.subList(wi, list.size)); break }
                    val np = pending[owner]
                    if (np != null && np.firstOrNull()?.let { h -> list.none { it.path == h.path && it.ms == h.ms } } == true) break
                    if (Perf.hot()) Thread.sleep(40)
                }
                if (isBad(w.path) || cache.get(key(w.path, w.ms)) != null || nearHave(w.path, w.ms, w.tolMs)) continue
                first = false
                try {
                    val src = srcOf(w.path)
                    val r = retr(src.path)
                    val (dw, dh) = scaledDims(w.w, w.h, LONG_SIDE)
                    val us = w.ms * 1000L
                    val b = if (dw > 0) r.getScaledFrameAtTime(us, src.mode, dw, dh) else r.getFrameAtTime(us, src.mode)
                    if (b != null) {
                        cache.put(key(w.path, w.ms), b.asImageBitmap())
                        have.getOrPut(w.path) { ConcurrentSkipListSet() }.add(w.ms)
                        version.intValue++
                    }
                } catch (t: Throwable) {
                    markBad(w.path); rets.remove(srcOf(w.path).path)?.let { runCatching { it.release() } }; rets.remove(w.path)?.let { runCatching { it.release() } }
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
        exec.execute { disk.clear(); rets.values.forEach { runCatching { it.release() } }; rets.clear(); cache.evictAll(); have.clear(); badUntil.clear() }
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
internal fun DrawScope.drawFilmStrip(owner: String, m: MediaRef, inn: Double, speed: Double, x0: Float, th: Float, pxPerSec: Float, clipL: Float, clipR: Float, visL: Float, visR: Float, srcOf: ((Double) -> Double)? = null) {
    if (FilmStrip.version.intValue < 0) return   // baca state (nilai dipakai, tidak bisa dibuang optimizer): frame baru siap -> gambar ulang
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
    val wants = if (Perf.playing) null else ArrayList<Pair<Float, FilmStrip.Want>>()
    val gap = (step * 8000.0).toLong().coerceAtLeast(500L)
    clipRect(lo, 0f, hi, th) {
        for (i in i0 until i1) {
            val xl = x0 + i * tw; val cx = xl + tw / 2f
            val tlx = ((cx - x0) / pxPerSec).toDouble()
            val srcT = (if (srcOf != null) srcOf(tlx) else inn + tlx * spd).coerceIn(0.0, srcMax)
            val ms = FilmStrip.bucketMs(srcT, step)
            wants?.add(abs(cx - mid) to FilmStrip.Want(path, ms, m.w, m.h, (step * 500.0).toLong()))
            val bmp = FilmStrip.get(path, ms, gap) ?: continue
            val l = floor(xl).toInt(); val r = ceil(xl + tw).toInt()
            drawImage(bmp, dstOffset = IntOffset(l, 0), dstSize = IntSize(max(1, r - l), th.toInt().coerceAtLeast(1)))
        }
    }
    // saat playback tidak ada yang didekode (pekerja menunggu): jangan membangun daftar + membangunkan pekerja tiap frame (alokasi + kerja UI percuma); sesudah jeda digambar ulang dan diminta lagi
    if (wants != null) { wants.sortBy { it.first }; FilmStrip.want(owner, wants.map { it.second }) }
}
