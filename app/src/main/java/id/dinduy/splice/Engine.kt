package id.dinduy.splice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.media.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.view.Surface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.media3.common.Player
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.app.NotificationCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.*

/* =====================================================================================
 * Engine.kt — satu-satunya tempat API media/render.
 *
 * KEPUTUSAN SPIKE (lihat SPIKE.md): kompositor sendiri berbasis android.graphics.Canvas.
 *  - renderFrame(project, t)  = SATU fungsi yang menghitung semua layer (posisi, skala, rotasi,
 *    opacity, transisi) -> dipakai preview (Compose) DAN export. Hasil identik.
 *  - Painter.draw(canvas, ...) = satu fungsi gambar, dipanggil dari Compose (nativeCanvas)
 *    dan dari Surface input MediaCodec (lockHardwareCanvas).
 * ===================================================================================== */

class Layer(
    val c: Clip, val x: Double, val y: Double, val s: Double, val r: Double, val o: Double,
    val dx: Double, val dy: Double, val dr: Double, val sm: Double, val clip: TrClip?, val z: Int,
    val tl: Double, val srcT: Double, val ts: Double, val tw: Double, val ss: Double, val sw: Double,
)

fun renderFrame(p: Project, t: Double): List<Layer> {
    val out = ArrayList<Layer>(); val n = p.tracks.size; val cw = p.canvas.w.toDouble()
    p.tracks.forEachIndexed { ti, tr ->
        tr.clips.forEachIndexed { ci, c ->
            val prev = tr.clips.getOrNull(ci - 1); val next = tr.clips.getOrNull(ci + 1)
            var v0 = c.start; var v1 = c.start + c.dur; var fi: Pair<String, Double>? = null; var fo: Pair<String, Double>? = null
            val ct = c.trans
            if (ct != null && ct.type != "none" && prev != null && adj(prev, c)) {
                val d = ct.dur; if (t >= c.start - d / 2 && t <= c.start + d / 2) fi = ct.type to (t - (c.start - d / 2)) / d; v0 -= d / 2
            }
            val nt = next?.trans
            if (next != null && nt != null && nt.type != "none" && adj(c, next)) {
                val d = nt.dur; if (t >= next.start - d / 2 && t <= next.start + d / 2) fo = nt.type to (t - (next.start - d / 2)) / d; v1 += d / 2
            }
            if (!(t >= v0 && t < v1)) return@forEachIndexed
            if (c.hidden || (c.gid != null && p.isHiddenClip(c))) return@forEachIndexed
            val tl = (t - c.start).coerceIn(0.0, c.dur); val pr = worldProps(p, c, tl, propsAt(c, tl)) // group + anchor sudah dikomposisi
            var dx = 0.0; var dy = 0.0; var dr = 0.0; var sm = 1.0; var clip: TrClip? = null
            for (k in 0..1) { val fx = if (k == 0) fi else fo
                if (fx != null) { val r = trFx(fx.first, fx.second, if (k == 0) "in" else "out", cw); dx += r.dx; dy += r.dy; dr += r.dr; sm *= r.sm; if (r.clip != null) clip = r.clip }
            }
            val src = c.m?.let { min(it.srcDur, c.inn + tl * c.speed) } ?: 0.0
            out.add(Layer(c, pr.x, pr.y, pr.s, pr.r, pr.o, dx, dy, dr, sm, clip, (n - ti) * 10 + (if (fi != null) 2 else if (fo != null) 0 else 1), tl, src,
                if (c.type == "text") valOf(c, "ts", tl) else 0.0, if (c.type == "text") valOf(c, "tw", tl) else 0.0,
                if (c.type == "shape") valOf(c, "ss", tl) else 0.0, if (c.type == "shape") valOf(c, "sw", tl) else 0.0))
        }
    }
    return out
}

/* ================= frame providers ================= */

interface FrameProvider { fun frame(l: Layer): Bitmap?
fun missing(l: Layer): Boolean }
object NoFrames : FrameProvider { override fun frame(l: Layer): Bitmap? = null; override fun missing(l: Layer) = false }

private fun scaledDims(w: Int, h: Int, longSide: Int): Pair<Int, Int> {
    if (w <= 0 || h <= 0) return 0 to 0
    val k = min(1.0, longSide.toDouble() / max(w, h)); return max(2, (w * k).roundToInt()) to max(2, (h * k).roundToInt())
}

private fun decodeImage(path: String, longSide: Int): Bitmap {
    val src = ImageDecoder.createSource(File(path))
    return ImageDecoder.decodeBitmap(src) { dec, info, _ ->
        dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val k = max(1, max(info.size.width, info.size.height) / longSide); dec.setTargetSampleSize(k)
    }
}

/* ---------- decoder sekuensial (MediaCodec -> YUV -> Bitmap kecil) ---------- */

/**
 * Decoder video berurutan. Tidak seperti MediaMetadataRetriever (yang decode ulang dari keyframe
 * untuk SETIAP frame), decoder ini maju terus ke depan, jadi playback & export berjalan di
 * kecepatan decoder hardware. Konversi YUV->ARGB langsung di-downscale (sampling) dan diputar
 * sesuai metadata rotasi. Tidak thread-safe: pakai dari satu thread saja.
 */
class SeqDecoder(path: String, private val longSide: Int, private val recycle: Boolean = false) : Closeable {
    private class Fr(val pts: Long, val bmp: Bitmap?)
    private val ext = MediaExtractor()
    private var codec: MediaCodec? = null
    private val info = MediaCodec.BufferInfo()
    private var rot = 0
    private var fdUs = 33_333L
    private var durUs = 0L
    private var inEos = false; private var outEos = false; private var started = false
    private var cur: Fr? = null; private var ahead: Fr? = null; private var lastOut: Bitmap? = null
    private var outW = 2; private var outH = 2
    var lastUsed = 0L

    init {
        try {
            ext.setDataSource(path)
            var ti = -1; var fmt: MediaFormat? = null
            for (i in 0 until ext.trackCount) { val f = ext.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { ti = i; fmt = f; break } }
            if (ti < 0 || fmt == null) throw IOException("no video track")
            ext.selectTrack(ti)
            val w = fmt.getInteger(MediaFormat.KEY_WIDTH); val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) ((fmt.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
            if (fmt.containsKey(MediaFormat.KEY_DURATION)) durUs = fmt.getLong(MediaFormat.KEY_DURATION)
            val fr = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrNull() ?: runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toInt() }.getOrNull()
            if (fr != null && fr in 1..240) fdUs = 1_000_000L / fr
            val dw = if (rot == 90 || rot == 270) h else w; val dh = if (rot == 90 || rot == 270) w else h
            val k = min(1.0, longSide.toDouble() / max(dw, dh)); outW = max(2, (dw * k).roundToInt()); outH = max(2, (dh * k).roundToInt())
            val c = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            c.configure(fmt, null, null, 0); c.start()
        } catch (e: Throwable) { close(); throw e }
    }

    /** posisi frame terakhir yang sudah didecode (us), atau -1. */
    private fun pos(): Long = ahead?.pts ?: cur?.pts ?: -1L
    fun near(t: Long): Boolean { val p = pos(); return p >= 0 && t >= p - fdUs && t - p <= 1_500_000L }

    private fun drop(b: Bitmap?) { if (recycle && b != null && b !== cur?.bmp && b !== ahead?.bmp && b !== lastOut && !b.isRecycled) b.recycle() }

    private fun seek(t: Long) {
        ext.seekTo(max(0L, t), MediaExtractor.SEEK_TO_PREVIOUS_SYNC); codec!!.flush()
        inEos = false; outEos = false; started = true
        val a = cur; val b = ahead; cur = null; ahead = null; drop(a?.bmp); drop(b?.bmp)
    }

    /** Frame yang menutupi waktu [target0] (us pada timeline sumber). */
    fun frameAt(target0: Long): Bitmap? {
        val tg = max(0L, if (durUs > 0) min(target0, durUs - 1) else target0)
        val c = cur; val a = ahead; val p = pos()
        if (!started) seek(tg)
        else if (c != null && tg < c.pts - fdUs / 2) seek(tg)
        else if (c == null && a != null && tg < a.pts - 2 * fdUs) seek(tg)
        else if (p >= 0 && tg - p > 1_500_000L) seek(tg)
        while (true) {
            val nx = ahead ?: pull(tg) ?: break
            if (nx.pts <= tg + fdUs / 2) { val old = cur; cur = nx; ahead = null; drop(old?.bmp) } else { ahead = nx; break }
        }
        val r = cur?.bmp ?: ahead?.bmp ?: lastOut
        if (r != null && r !== lastOut) { val old = lastOut; lastOut = r; drop(old) }
        return r
    }

    private fun pull(tg: Long): Fr? {
        if (outEos) return null
        val c = codec!!; var spins = 0
        while (true) {
            if (!inEos) {
                val ii = c.dequeueInputBuffer(0)
                if (ii >= 0) {
                    val b = c.getInputBuffer(ii)!!; val n = ext.readSampleData(b, 0)
                    if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                    else { c.queueInputBuffer(ii, 0, n, ext.sampleTime, 0); ext.advance() }
                }
            }
            val oi = c.dequeueOutputBuffer(info, 4000)
            if (oi >= 0) {
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                var f: Fr? = null
                if (info.size > 0) {
                    val pts = info.presentationTimeUs
                    if (pts >= tg - 3 * fdUs) {
                        val img = try { c.getOutputImage(oi) } catch (e: Throwable) { null }
                        if (img == null) { c.releaseOutputBuffer(oi, false); throw IllegalStateException("no image") }
                        try { f = Fr(pts, convert(img)) } finally { img.close() }
                    } else f = Fr(pts, null)
                }
                c.releaseOutputBuffer(oi, false)
                if (eos) outEos = true
                if (f != null) return f
                if (eos) return null
                spins = 0
            } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (++spins > 600) throw IOException("decoder stalled")
            }
        }
    }

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v

    private fun convert(img: Image): Bitmap {
        if (img.format != ImageFormat.YUV_420_888) throw IllegalStateException("unsupported format ${img.format}")
        val crop = img.cropRect; val cl = crop.left; val ct = crop.top
        val cw = if (crop.width() > 0) crop.width() else img.width; val ch = if (crop.height() > 0) crop.height() else img.height
        val ow = outW; val oh = outH
        val yP = img.planes[0]; val uP = img.planes[1]; val vP = img.planes[2]
        val yb = yP.buffer; val ub = uP.buffer; val vb = vP.buffer
        val yrs = yP.rowStride; val yps = yP.pixelStride; val urs = uP.rowStride; val ups = uP.pixelStride; val vrs = vP.rowStride; val vps = vP.pixelStride
        val rw = if (rot == 90 || rot == 270) ch else cw; val rh = if (rot == 90 || rot == 270) cw else ch
        val xs = IntArray(ow) { (it.toLong() * rw / ow).toInt() }; val ys = IntArray(oh) { (it.toLong() * rh / oh).toInt() }
        val hd = max(cw, ch) >= 1280
        val kr = if (hd) 1836 else 1634; val kgu = if (hd) 218 else 400; val kgv = if (hd) 546 else 832; val kb = if (hd) 2163 else 2066
        val out = IntArray(ow * oh); var o = 0
        for (oy in 0 until oh) {
            val dy = ys[oy]
            for (ox in 0 until ow) {
                val dx = xs[ox]
                val sx: Int; val sy: Int
                when (rot) { 90 -> { sx = dy; sy = rw - 1 - dx }; 180 -> { sx = cw - 1 - dx; sy = ch - 1 - dy }; 270 -> { sx = rh - 1 - dy; sy = dx }; else -> { sx = dx; sy = dy } }
                val px = cl + sx; val py = ct + sy
                val yy = (yb.get(py * yrs + px * yps).toInt() and 0xFF) - 16
                val cx = px shr 1; val cy = py shr 1
                val u = (ub.get(cy * urs + cx * ups).toInt() and 0xFF) - 128; val v = (vb.get(cy * vrs + cx * vps).toInt() and 0xFF) - 128
                val yc = 1192 * (if (yy < 0) 0 else yy)
                out[o++] = (0xFF shl 24) or (clamp((yc + kr * v) shr 10) shl 16) or (clamp((yc - kgu * u - kgv * v) shr 10) shl 8) or clamp((yc + kb * u) shr 10)
            }
        }
        return Bitmap.createBitmap(out, ow, oh, Bitmap.Config.ARGB_8888)
    }

    override fun close() { runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null; runCatching { ext.release() } }
}

/** Beberapa decoder per file (maks 2) & total dibatasi; dipilih yang posisinya paling dekat. Hanya satu thread. */
class DecoderPool(private val longSide: Int, private val recycle: Boolean = false, private val maxTotal: Int = 4) : Closeable {
    private val byPath = HashMap<String, MutableList<SeqDecoder>>(); private var tick = 0L
    fun frame(path: String, us: Long): Bitmap? {
        val list = byPath.getOrPut(path) { ArrayList() }
        var d = list.firstOrNull { it.near(us) }
        if (d == null) {
            if (list.size < 2) { evictIfFull(); d = SeqDecoder(path, longSide, recycle).also { list.add(it) } }
            else d = list.minByOrNull { it.lastUsed }!!
        }
        d.lastUsed = ++tick
        return d.frameAt(us)
    }
    private fun evictIfFull() {
        while (byPath.values.sumOf { it.size } >= maxTotal) {
            var bp: String? = null; var bd: SeqDecoder? = null
            for ((p, l) in byPath) for (d in l) if (bd == null || d.lastUsed < bd.lastUsed) { bd = d; bp = p }
            if (bd == null || bp == null) return
            bd.close(); byPath[bp]!!.remove(bd)
        }
    }
    fun drop(path: String) { byPath.remove(path)?.forEach { it.close() } }
    override fun close() { byPath.values.forEach { l -> l.forEach { it.close() } }; byPath.clear() }
}

private class Req(val path: String, val m: MediaRef, val q: Int)

/** Preview: decode di thread terpisah, cache LRU, tidak pernah memblok UI. */
class FrameStore(private val scope: CoroutineScope, private val longSide: Int = 640) : FrameProvider, Closeable {
    val version = mutableIntStateOf(0)
    private val cache = object : LruCache<String, Bitmap>(80 * 1024 * 1024) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    private val last = ConcurrentHashMap<String, Bitmap>()
    private val missingSet = ConcurrentHashMap.newKeySet<String>()
    private val seqBad = ConcurrentHashMap.newKeySet<String>()
    private val reqs = ConcurrentHashMap<String, Req>()
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val exec = Executors.newSingleThreadExecutor { Thread(it, "frame-decode").apply { priority = Thread.NORM_PRIORITY } }
    private val dec = exec.asCoroutineDispatcher()
    private val rets = HashMap<String, MediaMetadataRetriever>() // hanya diakses dari thread dec
    private val pool = DecoderPool(longSide)                      // hanya diakses dari thread dec

    fun mark(path: String, ok: Boolean) { if (ok) missingSet.remove(path) else missingSet.add(path) }
    override fun missing(l: Layer) = l.c.m?.path?.let { missingSet.contains(it) } ?: (l.c.m?.kind != "sample")

    override fun frame(l: Layer): Bitmap? {
        val m = l.c.m ?: return null; val path = m.path ?: return null
        if (path in missingSet) return null
        if (m.kind == "image") {
            cache.get(path)?.let { return it }
            schedule("img:$path", Req(path, m, 0)); return null
        }
        if (m.kind != "video") return null
        val q = (l.srcT * 30).roundToInt(); val id = l.c.id
        cache.get("$path@$q")?.let { last[id] = it; return it }
        schedule(id, Req(path, m, q))
        return last[id]
    }

    /** Dipanggil saat play: minta frame sedikit ke depan supaya sudah siap. */
    fun warm(p: Project, t: Double) { for (l in renderFrame(p, t)) frame(l) }

    private fun schedule(id: String, r: Req) { reqs[id] = r; if (running.add(id)) launchWorker(id) }

    private fun launchWorker(id: String) {
        scope.launch(dec) {
            var r: Req? = null
            try {
                while (true) {
                    r = reqs[id] ?: break
                    val rr = r
                    if (id.startsWith("img:")) {
                        if (cache.get(rr.path) == null) { val b = decodeImage(rr.path, longSide); cache.put(rr.path, b); version.intValue++ }
                    } else if (cache.get("${rr.path}@${rr.q}") == null) {
                        val b = decodeVideo(rr)
                        if (b != null) { cache.put("${rr.path}@${rr.q}", b); last[id] = b; version.intValue++ }
                    }
                    if (reqs[id] === rr) break
                }
            } catch (e: Throwable) { r?.let { missingSet.add(it.path) }; version.intValue++ }
            finally { running.remove(id); val n = reqs[id]; if (n != null && n !== r && running.add(id)) launchWorker(id) }
        }
    }

    private fun decodeVideo(r: Req): Bitmap? {
        val us = r.q * 1_000_000L / 30
        if (r.path !in seqBad) {
            try { return pool.frame(r.path, us) } catch (e: Throwable) { seqBad.add(r.path); pool.drop(r.path) }
        }
        return retrieverFrame(r.path, us / 1e6, r.m)
    }

    private fun retrieverFrame(path: String, t: Double, m: MediaRef): Bitmap? {
        val r = rets.getOrPut(path) { MediaMetadataRetriever().apply { setDataSource(path) } }
        val us = (t * 1e6).toLong(); val (w, h) = scaledDims(m.w, m.h, longSide)
        return if (w > 0) r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, w, h) else r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
    }

    /** Lepas codec hardware saat editor ditutup. */
    fun releaseDecoders() { reqs.clear(); last.clear(); scope.launch(dec) { runCatching { pool.close() }; rets.values.forEach { runCatching { it.release() } }; rets.clear(); cache.evictAll() } }

    override fun close() {
        exec.execute { runCatching { pool.close() }; rets.values.forEach { runCatching { it.release() } }; rets.clear() }; exec.shutdown()
    }
}

/** Export: sinkron, kualitas penuh, frame per frame, decoder sekuensial (jauh lebih cepat dari retriever). */
class ExportFrames(private val longSide: Int) : FrameProvider, Closeable {
    private val pool = DecoderPool(longSide, recycle = true, maxTotal = 6)
    private val rets = HashMap<String, MediaMetadataRetriever>()
    private val imgs = HashMap<String, Bitmap>()
    private val lastKey = HashMap<String, Long>(); private val lastBmp = HashMap<String, Bitmap?>()
    private val seqBad = HashSet<String>(); private val bad = HashSet<String>()
    override fun missing(l: Layer) = l.c.m?.path?.let { it in bad } ?: false
    override fun frame(l: Layer): Bitmap? {
        val m = l.c.m ?: return null; val path = m.path ?: return null; if (path in bad) return null
        return try {
            when (m.kind) {
                "image" -> imgs.getOrPut(path) { decodeImage(path, longSide) }
                "video" -> {
                    val us = (l.srcT * 1e6).toLong()
                    if (path !in seqBad) {
                        try { return pool.frame(path, us) } catch (e: Throwable) { seqBad.add(path); pool.drop(path) }
                    }
                    val q = (l.srcT * 60).roundToLong()
                    if (lastKey[path] == q) lastBmp[path] else {
                        val r = rets.getOrPut(path) { MediaMetadataRetriever().apply { setDataSource(path) } }
                        val (w, h) = scaledDims(m.w, m.h, longSide); val u2 = (q / 60.0 * 1e6).toLong()
                        val b = if (w > 0) r.getScaledFrameAtTime(u2, MediaMetadataRetriever.OPTION_CLOSEST, w, h) else r.getFrameAtTime(u2, MediaMetadataRetriever.OPTION_CLOSEST)
                        lastKey[path] = q; lastBmp[path] = b; b
                    }
                }
                else -> null
            }
        } catch (e: Throwable) { bad.add(path); null }
    }
    override fun close() { runCatching { pool.close() }; rets.values.forEach { runCatching { it.release() } }; rets.clear(); imgs.clear() }
}

/* ================= painter (satu-satunya kode gambar layer) ================= */

class Painter {
    private val paths = HashMap<String, Path>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val bmpP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val tmp = Path(); private val rect = RectF(); private val dst = RectF()
    private fun pathOf(k: String) = paths.getOrPut(k) { Path().also { SHAPES[k]!!.build(it) } }

    private val faces = HashMap<String, Typeface>()
    private fun typeface(font: String, weight: Double): Typeface {
        val w = weight.toInt().coerceIn(1, 1000)
        return faces.getOrPut("$font/$w") {
            val base = when (font) { "serif" -> Typeface.SERIF; "mono" -> Typeface.MONOSPACE; else -> Typeface.SANS_SERIF }
            Typeface.create(base, w, false)
        }
    }

    fun boxOf(l: Layer, W: Float, H: Float): Pair<Float, Float> = when (l.c.type) {
        "text" -> { val t = l.c.tx!!; setupText(l); val lines = t.text.split('\n'); val ls = l.ts.toFloat()
            val w = lines.maxOf { txt.measureText(it) } + if (t.bg) ls * .9f else 0f
            val h = lines.size * ls * 1.1f + if (t.bg) ls * .3f else 0f; w to h }
        "shape" -> l.ss.toFloat() to (l.ss * l.c.sh!!.asp).toFloat()
        else -> W to H
    }
    private fun setupText(l: Layer) { val t = l.c.tx!!; txt.textSize = l.ts.toFloat().coerceAtLeast(1f); txt.typeface = typeface(t.font, l.tw); txt.color = t.color }

    fun draw(cv: android.graphics.Canvas, p: Project, t: Double, fp: FrameProvider, thumb: Boolean = false, layers: List<Layer> = renderFrame(p, t)) {
        val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        cv.save(); cv.clipRect(0f, 0f, W, H); cv.drawColor(p.canvas.bg)
        for (l in (if (layers.size > 1) layers.sortedBy { it.z } else layers)) drawLayer(cv, l, W, H, fp, thumb)
        cv.restore()
    }

    private fun drawLayer(cv: android.graphics.Canvas, l: Layer, W: Float, H: Float, fp: FrameProvider, thumb: Boolean) {
        val (bw, bh) = boxOf(l, W, H)
        cv.save()
        cv.translate(W / 2 + (l.x + l.dx).toFloat(), H / 2 + (l.y + l.dy).toFloat())
        cv.rotate((l.r + l.dr).toFloat()); val sc = (l.s * l.sm).toFloat().coerceAtLeast(1e-4f); cv.scale(sc, sc)
        if (l.o < .999) cv.saveLayerAlpha(null, (l.o.coerceIn(0.0, 1.0) * 255).roundToInt())
        when (val k = l.clip) {
            is Circ -> { tmp.reset(); tmp.addCircle(0f, 0f, (k.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat().coerceAtLeast(0f), Path.Direction.CW); cv.clipPath(tmp) }
            is Inset -> {
                rect.set(-bw / 2 + (k.left / 100 * bw).toFloat(), -bh / 2 + (k.top / 100 * bh).toFloat(), bw / 2 - (k.right / 100 * bw).toFloat(), bh / 2 - (k.bottom / 100 * bh).toFloat())
                tmp.reset(); if (!rect.isEmpty) tmp.addRoundRect(rect, min(rect.width() / 2, (k.roundPct / 100 * bw).toFloat()), min(rect.height() / 2, (k.roundPct / 100 * bh).toFloat()), Path.Direction.CW)
                cv.clipPath(tmp)
            }
            null -> {}
        }
        drawContent(cv, l, bw, bh, fp, thumb)
        if (l.o < .999) cv.restore()
        cv.restore()
    }

    /** Isi layer di ruang lokal (origin = pusat layer). Dipakai Painter sendiri dan rasterisasi GL (teks/shape/sample). */
    fun drawContent(cv: android.graphics.Canvas, l: Layer, bw: Float, bh: Float, fp: FrameProvider, thumb: Boolean) {
        when (l.c.type) {
            "media" -> drawMedia(cv, l, bw, bh, fp, thumb)
            "text" -> drawText(cv, l, bw, bh)
            else -> drawShape(cv, l)
        }
    }

    fun shapeBounds(key: String, out: RectF) { pathOf(key).computeBounds(out, true) }
    fun strokeW(l: Layer): Float { val sh = l.c.sh ?: return 0f; val def = SHAPES[sh.shape] ?: return 0f; return if (def.starStroke) 6f else l.sw.toFloat() }

    private fun drawMedia(cv: android.graphics.Canvas, l: Layer, bw: Float, bh: Float, fp: FrameProvider, thumb: Boolean) {
        val m = l.c.m!!
        cv.save(); cv.clipRect(-bw / 2, -bh / 2, bw / 2, bh / 2)
        if (m.kind == "sample") { drawSample(cv, m.hue, l.c.inn + l.tl * l.c.speed, bw, bh, thumb); cv.restore(); return }
        val bmp = fp.frame(l)
        if (bmp != null) {
            val cover = m.fit != "contain"; val kx = bw / bmp.width; val ky = bh / bmp.height; val k = if (cover) max(kx, ky) else min(kx, ky)
            val w = bmp.width * k; val h = bmp.height * k; dst.set(-w / 2, -h / 2, w / 2, h / 2); cv.drawBitmap(bmp, null, dst, bmpP)
        } else if (fp.missing(l) || m.kind == "audio") {
            fill.color = 0xFF2A2A2A.toInt(); cv.drawRect(-bw / 2, -bh / 2, bw / 2, bh / 2, fill)
            txt.color = 0xFFCCCCCC.toInt(); txt.textSize = bw / 14; txt.typeface = Typeface.DEFAULT_BOLD
            cv.drawText(if (m.kind == "audio") "Audio" else "Missing media", 0f, txt.textSize / 3, txt)
        } else { fill.color = 0xFF1B1B1B.toInt(); cv.drawRect(-bw / 2, -bh / 2, bw / 2, bh / 2, fill) }
        cv.restore()
    }

    private fun drawSample(cv: android.graphics.Canvas, hue: Int, t: Double, bw: Float, bh: Float, thumb: Boolean) {
        val h = hue.toDouble(); fill.color = oklch(.78, .1, h); cv.drawRect(-bw / 2, -bh / 2, bw / 2, bh / 2, fill)
        val k = max(bw, bh) / 100f; cv.save(); cv.scale(k, k) // viewBox 100x100, slice
        val cookie = pathOf("cookie")
        if (thumb) {
            cv.save(); cv.scale(.95f, .95f); fill.color = oklch(.9, .08, h + 35); cv.drawPath(cookie, fill); cv.restore()
            fill.color = oklch(.5, .16, h - 25); cv.drawCircle(12f, -10f, 9f, fill)
        } else {
            cv.save(); cv.rotate((t * 26).toFloat()); val s = (.9 * (1 + .07 * sin(t * 2.2))).toFloat(); cv.scale(s, s)
            fill.color = oklch(.9, .08, h + 35); cv.drawPath(cookie, fill); cv.restore()
            fill.color = oklch(.5, .16, h - 25); cv.drawCircle((17 * sin(t * 1.7)).toFloat(), (27 * cos(t * 1.1)).toFloat(), 8f, fill)
            cv.save(); cv.translate(0f, (34 * sin(t * .9 + 1)).toFloat()); cv.rotate((-t * 14).toFloat())
            fill.color = oklch(.97, .03, h); rect.set(-26f, -3.5f, 26f, 3.5f); cv.drawRoundRect(rect, 3.5f, 3.5f, fill); cv.restore()
        }
        cv.restore()
    }

    private fun drawText(cv: android.graphics.Canvas, l: Layer, bw: Float, bh: Float) {
        val t = l.c.tx!!; setupText(l); val ls = l.ts.toFloat(); val lines = t.text.split('\n'); val lh = ls * 1.1f
        if (t.bg) { fill.color = 0xFF111111.toInt(); rect.set(-bw / 2, -bh / 2, bw / 2, bh / 2); cv.drawRoundRect(rect, ls * .4f, ls * .4f, fill) }
        val fm = txt.fontMetrics; val top = -lines.size * lh / 2
        lines.forEachIndexed { i, s -> cv.drawText(s, 0f, top + i * lh + lh / 2 - (fm.ascent + fm.descent) / 2, txt) }
    }

    private fun drawShape(cv: android.graphics.Canvas, l: Layer) {
        val sh = l.c.sh!!; val def = SHAPES[sh.shape]!!
        cv.save(); cv.scale((l.ss / 100).toFloat(), (l.ss * sh.asp / 100).toFloat())
        fill.color = sh.fill; cv.drawPath(pathOf(sh.shape), fill)
        val sc = sh.stroke
        if (sc != null) {
            val w = if (def.starStroke) 6f else l.sw.toFloat()
            if (w > 0f) { stroke.color = sc; stroke.strokeWidth = w; cv.drawPath(pathOf(sh.shape), stroke) }
        }
        cv.restore()
    }
}

/* ================= import (salin ke storage app: tahan restart & izin picker) ================= */

suspend fun importUri(ctx: Context, uri: Uri): Asset = withContext(Dispatchers.IO) {
    val cr = ctx.contentResolver; val mime = cr.getType(uri) ?: ""
    var name = "Clip"
    cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0).substringBeforeLast('.') }
    val id = uid("a"); val dir = File(ctx.filesDir, "media").apply { mkdirs() }; val tdir = File(ctx.filesDir, "thumbs").apply { mkdirs() }
    val f = File(dir, id + "." + (if (mime.startsWith("image")) "img" else "vid"))
    try {
        (cr.openInputStream(uri) ?: throw IOException("Cannot open file")).use { i -> f.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
        val tf = File(tdir, "$id.jpg")
        if (mime.startsWith("image")) {
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSampleSize(max(1, max(info.size.width, info.size.height) / 240)) }
            tf.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 75, it) }
            Asset(id, name, "image", f.path, tf.path, 3.0, bmp.width, bmp.height)
        } else {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.path)
                val hasV = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                val dur = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                if (!hasV) Asset(id, name, "audio", f.path, null, dur.coerceAtLeast(.5))
                else {
                    var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) { val x = w; w = h; h = x }
                    val (tw, th) = scaledDims(w, h, 240)
                    val b = if (tw > 0) r.getScaledFrameAtTime(min(100_000L, (dur * 500_000).toLong()), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th) else null
                    b?.let { tf.outputStream().use { o -> it.compress(Bitmap.CompressFormat.JPEG, 75, o) } }
                    ProxyStore.request(ctx.applicationContext, f.path)
                    Asset(id, name, "video", f.path, if (b != null) tf.path else null, dur.coerceAtLeast(.5), w, h)
                }
            } finally { r.release() }
        }
    } catch (e: Throwable) { f.delete(); throw e }
}

/** Tandai klip yang file sumbernya hilang/rusak (app tidak crash). */
fun verifyMedia(p: Project): Set<String> {
    val bad = HashSet<String>()
    p.tracks.forEach { t -> t.clips.forEach { c -> val m = c.m; if (m != null && m.kind != "sample") { val f = m.path?.let(::File); if (f == null || !f.exists() || f.length() == 0L) bad.add(c.id) } } }
    return bad
}

/* ================= GL preview: clock, EGL, shader ================= */

private const val LOGT = "SpliceGL"
private val GL_ID4 = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
private val GL_FLIP = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)

/** Satu jam utama preview. Snapshot immutable di-swap lewat @Volatile: aman dibaca dari thread mana pun. */
class MasterClock {
    private class St(val running: Boolean, val t: Double, val ns: Long)
    @Volatile private var st = St(false, 0.0, 0L)
    val running: Boolean get() = st.running
    fun now(ns: Long = System.nanoTime()): Double { val s = st; return if (s.running) max(s.t, s.t + (ns - s.ns) / 1e9) else s.t }
    fun start(t: Double) { st = St(true, t, System.nanoTime()) }
    fun stop(t: Double) { st = St(false, t, 0L) }
}

private fun glShader(type: Int, src: String): Int {
    val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
    val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
    if (ok[0] == 0) { val log = GLES20.glGetShaderInfoLog(s); GLES20.glDeleteShader(s); throw IllegalStateException("shader: $log") }
    return s
}

private fun glTexInit(target: Int) {
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
}

private const val GL_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMvp;
uniform vec4 uRect;
uniform mat4 uTexM;
out vec2 vUv;
out vec2 vLoc;
void main() {
    vec2 loc = vec2(mix(uRect.x, uRect.z, aPos.x), mix(uRect.y, uRect.w, aPos.y));
    vLoc = loc;
    vUv = (uTexM * vec4(aPos.x, 1.0 - aPos.y, 0.0, 1.0)).xy;
    gl_Position = uMvp * vec4(loc, 0.0, 1.0);
}
"""

private const val GL_FS_BODY = """in vec2 vUv;
in vec2 vLoc;
uniform vec4 uTint;
uniform vec2 uBox;
uniform int uClipT;
uniform vec4 uClipA;
uniform vec2 uClipR;
out vec4 oColor;
float cvg(float d) {
    float w = max(fwidth(d), 0.0001);
    return clamp(0.5 - d / w, 0.0, 1.0);
}
void main() {
    vec4 c = texture(uTex, vUv);
    float cov = 1.0;
    if (uBox.x > 0.0) {
        vec2 q = abs(vLoc) - uBox;
        cov *= cvg(max(q.x, q.y));
    }
    if (uClipT == 1) {
        cov *= cvg(length(vLoc) - uClipA.x);
    } else if (uClipT == 2) {
        vec2 hs = vec2(uClipA.z - uClipA.x, uClipA.w - uClipA.y) * 0.5;
        if (hs.x <= 0.0 || hs.y <= 0.0) {
            cov = 0.0;
        } else {
            vec2 ctr = vec2(uClipA.x + uClipA.z, uClipA.y + uClipA.w) * 0.5;
            vec2 r = max(uClipR, vec2(0.001));
            vec2 q = abs(vLoc - ctr) - (hs - r);
            float d;
            if (q.x > 0.0 && q.y > 0.0) {
                d = (length(q / r) - 1.0) * min(r.x, r.y);
            } else {
                d = max(q.x - r.x, q.y - r.y);
            }
            cov *= cvg(d);
        }
    }
    oColor = c * uTint * cov;
}
"""

private fun glFs(oes: Boolean): String =
    (if (oes) "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n" else "#version 300 es\n") +
        "precision highp float;\n" + (if (oes) "uniform samplerExternalOES uTex;\n" else "uniform sampler2D uTex;\n") + GL_FS_BODY

private class GlProg(oes: Boolean) {
    val id: Int
    val mvp: Int; val rect: Int; val texM: Int; val tex: Int; val tint: Int; val box: Int; val clipT: Int; val clipA: Int; val clipR: Int
    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, GL_VS); val fs = glShader(GLES20.GL_FRAGMENT_SHADER, glFs(oes))
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link: $log") }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        id = p
        mvp = GLES20.glGetUniformLocation(p, "uMvp"); rect = GLES20.glGetUniformLocation(p, "uRect"); texM = GLES20.glGetUniformLocation(p, "uTexM")
        tex = GLES20.glGetUniformLocation(p, "uTex"); tint = GLES20.glGetUniformLocation(p, "uTint"); box = GLES20.glGetUniformLocation(p, "uBox")
        clipT = GLES20.glGetUniformLocation(p, "uClipT"); clipA = GLES20.glGetUniformLocation(p, "uClipA"); clipR = GLES20.glGetUniformLocation(p, "uClipR")
    }
    fun delete() { GLES20.glDeleteProgram(id) }
}

private class GlQuad {
    private val vbo = IntArray(1)
    init {
        GLES20.glGenBuffers(1, vbo, 0); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0])
        val fb = java.nio.ByteBuffer.allocateDirect(8 * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)); fb.position(0)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 4, fb, GLES20.GL_STATIC_DRAW)
    }
    fun draw() {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo[0]); GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }
    fun delete() { GLES20.glDeleteBuffers(1, vbo, 0) }
}

class EglCore(recordable: Boolean = false) {
    var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY; private set
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var cfg: EGLConfig? = null
    private var pb: EGLSurface = EGL14.EGL_NO_SURFACE
    init {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (dpy == EGL14.EGL_NO_DISPLAY) throw IllegalStateException("no egl display")
        val v = IntArray(2)
        if (!EGL14.eglInitialize(dpy, v, 0, v, 1)) throw IllegalStateException("egl init")
        val attr = if (recordable) intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE)
        else intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
        val cfgs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        if (!EGL14.eglChooseConfig(dpy, attr, 0, cfgs, 0, 1, n, 0) || n[0] <= 0) throw IllegalStateException("no egl config")
        cfg = cfgs[0]
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (ctx == EGL14.EGL_NO_CONTEXT) throw IllegalStateException("no es3 context")
        if (!recordable) pb = EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
    }
    fun makePbuffer(): Boolean = EGL14.eglMakeCurrent(dpy, pb, pb, ctx)
    fun createWindow(win: Any): EGLSurface {
        val s = EGL14.eglCreateWindowSurface(dpy, cfg, win, intArrayOf(EGL14.EGL_NONE), 0)
        if (s == EGL14.EGL_NO_SURFACE) throw IllegalStateException("no window surface")
        return s
    }
    fun makeCurrent(s: EGLSurface): Boolean { val ok = EGL14.eglMakeCurrent(dpy, s, s, ctx); if (ok) EGL14.eglSwapInterval(dpy, 0); return ok }
    fun swap(s: EGLSurface): Boolean = EGL14.eglSwapBuffers(dpy, s)
    fun destroy(s: EGLSurface) { EGL14.eglDestroySurface(dpy, s) }
    fun release() {
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (pb != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, pb)
        if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
        EGL14.eglReleaseThread(); ctx = EGL14.EGL_NO_CONTEXT; pb = EGL14.EGL_NO_SURFACE
    }
}

/** Decoder ke Surface; HDR diminta SDR. Dipakai preview dan proxy. */
private fun openDecoder(mime: String, fmt: MediaFormat, surf: Surface): MediaCodec {
    val hdr = runCatching { val tr = fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER); tr == MediaFormat.COLOR_TRANSFER_ST2084 || tr == MediaFormat.COLOR_TRANSFER_HLG }.getOrDefault(false)
    if (hdr) {
        try {
            val f2 = MediaFormat(fmt); f2.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
            val c = MediaCodec.createDecoderByType(mime)
            try { c.configure(f2, surf, null, 0); c.start(); return c } catch (e: Throwable) { runCatching { c.release() } }
        } catch (e: Throwable) { }
    }
    val c = MediaCodec.createDecoderByType(mime)
    try { c.configure(fmt, surf, null, 0); c.start() } catch (e: Throwable) { runCatching { c.release() }; throw e }
    return c
}

/* ================= Proxy media (H.264 all-intra, CFR) ================= */

private class ProxyMux(private val enc: MediaCodec, private val mux: MediaMuxer) {
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    var eos = false
    var frames = 0
    fun drain(wait: Boolean) {
        while (true) {
            val i = enc.dequeueOutputBuffer(info, if (wait) 10_000L else 0L)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(enc.outputFormat); mux.start(); continue }
            if (i < 0) continue
            val buf = enc.getOutputBuffer(i)
            if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && track >= 0) {
                buf.position(info.offset); buf.limit(info.offset + info.size)
                mux.writeSampleData(track, buf, info); frames++
            }
            val end = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
            enc.releaseOutputBuffer(i, false)
            if (end) { eos = true; return }
        }
    }
    val started: Boolean get() = track >= 0
}

private class ProxyGl(private val core: EglCore, private val win: EGLSurface, private val prog: GlProg, private val quad: GlQuad,
                      private val tex: Int, private val st: SurfaceTexture, private val ow: Int, private val oh: Int) {
    private val texM = FloatArray(16)
    init { System.arraycopy(GL_ID4, 0, texM, 0, 16) }
    fun latch() { st.updateTexImage(); st.getTransformMatrix(texM) }
    fun draw(ptsNs: Long) {
        GLES20.glViewport(0, 0, ow, oh)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(prog.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex); GLES20.glUniform1i(prog.tex, 0)
        GLES20.glUniformMatrix4fv(prog.mvp, 1, false, GL_ID4, 0); GLES20.glUniformMatrix4fv(prog.texM, 1, false, texM, 0)
        GLES20.glUniform4f(prog.rect, -1f, 1f, 1f, -1f); GLES20.glUniform4f(prog.tint, 1f, 1f, 1f, 1f)
        GLES20.glUniform2f(prog.box, 0f, 0f); GLES20.glUniform1i(prog.clipT, 0)
        quad.draw()
        EGLExt.eglPresentationTimeANDROID(core.dpy, win, ptsNs)
        core.swap(win)
    }
}

object ProxyStore {
    private const val LONG_SIDE = 720
    @Volatile private var dir: File? = null
    private val inflight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val exec by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "SpliceProxy")
        }
    }

    private fun dirOf(ctx: Context): File {
        val d = dir; if (d != null) return d
        val nd = File(ctx.applicationContext.filesDir, "proxy"); nd.mkdirs(); dir = nd; return nd
    }
    private fun key(f: File): String = f.nameWithoutExtension + "_" + f.length()
    fun init(ctx: Context) { dirOf(ctx) }

    /** Path proxy jika sudah siap, selain itu null (preview jatuh ke file asli). */
    fun lookup(path: String): String? {
        val d = dir ?: return null
        val f = File(path); if (!f.exists()) return null
        val p = File(d, key(f) + ".mp4")
        return if (p.exists() && p.length() > 0L) p.path else null
    }

    fun status(path: String): String {
        val d = dir ?: return "none"
        val f = File(path); if (!f.exists()) return "missing"
        val k = key(f)
        return when {
            File(d, "$k.mp4").exists() -> "ready"
            File(d, "$k.skip").exists() -> "skip"
            k in failed -> "failed"
            k in inflight -> "building"
            else -> "none"
        }
    }
    fun summary(): String = "building=${inflight.size} failed=${failed.size}"

    fun request(ctx: Context, path: String) {
        val f = File(path); if (!f.exists() || f.length() == 0L) return
        val d = dirOf(ctx); val k = key(f)
        if (File(d, "$k.mp4").exists() || File(d, "$k.skip").exists() || k in failed || !inflight.add(k)) return
        exec.execute {
            try {
                Log.i(LOGT, "proxy $k: mulai")
                Log.i(LOGT, "proxy $k: " + buildProxy(f, d, k))
            } catch (e: Throwable) {
                failed.add(k); File(d, "$k.tmp").delete(); Log.w(LOGT, "proxy $k gagal: ${e.message}")
            } finally { inflight.remove(k) }
        }
    }

    private fun buildProxy(src: File, d: File, k: String): String {
        val ext = MediaExtractor()
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var mux: MediaMuxer? = null
        var st: SurfaceTexture? = null; var decSurf: Surface? = null; var core: EglCore? = null; var win: EGLSurface? = null
        var prog: GlProg? = null; var quad: GlQuad? = null
        val tmp = File(d, "$k.tmp"); var done = false
        try {
            ext.setDataSource(src.path)
            var ti = -1; var fm: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val f = ext.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { ti = i; fm = f; break }
            }
            val fmt: MediaFormat = fm ?: return "tanpa video"
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return "tanpa mime"
            val w0 = fmt.getInteger(MediaFormat.KEY_WIDTH); val h0 = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            val rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) ((fmt.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
            val dw = if (rot == 90 || rot == 270) h0 else w0
            val dh = if (rot == 90 || rot == 270) w0 else h0
            ext.selectTrack(ti)
            var lastSync = -1L; var lastT = 0L; var maxGap = 0L; var n = 0
            while (true) {
                val t = ext.sampleTime; if (t < 0) break
                if ((ext.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) { if (lastSync >= 0) maxGap = max(maxGap, t - lastSync); lastSync = t }
                lastT = t; n++
                if (!ext.advance()) break
            }
            if (lastSync >= 0) maxGap = max(maxGap, lastT - lastSync)
            if (max(dw, dh) <= LONG_SIDE && maxGap <= 500_000L && mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                File(d, "$k.skip").createNewFile(); done = true; return "dilewati (kecil, GOP pendek ${maxGap / 1000}ms)"
            }
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else lastT
            var fps = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
                ?: runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrNull() ?: 0f
            if (fps < 1f && n > 1 && lastT > 0) fps = (n - 1) * 1_000_000f / lastT
            fps = fps.coerceIn(15f, 60f)
            val tickUs = 1_000_000.0 / fps
            val sc = min(1.0, LONG_SIDE.toDouble() / max(dw, dh))
            val ow = max(2, ((dw * sc).roundToInt() / 2) * 2); val oh = max(2, ((dh * sc).roundToInt() / 2) * 2)
            val bitrate = (ow.toLong() * oh * fps * 0.5).toLong().coerceIn(6_000_000L, 40_000_000L)
            val est = bitrate / 8 * (durUs / 1_000_000L)
            if (d.usableSpace < est * 13 / 10 + 50_000_000L) return "ruang penyimpanan kurang"

            val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ow, oh)
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            ef.setInteger(MediaFormat.KEY_BIT_RATE, bitrate.toInt()); ef.setInteger(MediaFormat.KEY_FRAME_RATE, fps.roundToInt())
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            ef.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = e
            e.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val inSurf = e.createInputSurface(); e.start()
            val m = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = m
            val pm = ProxyMux(e, m)

            val c0 = EglCore(true); core = c0
            val ws = c0.createWindow(inSurf); win = ws; c0.makeCurrent(ws)
            val pg = GlProg(true); prog = pg; val qd = GlQuad(); quad = qd
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0]); glTexInit(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
            val s0 = SurfaceTexture(ids[0]); st = s0; val sf = Surface(s0); decSurf = sf
            val sem = Semaphore(0)
            s0.setOnFrameAvailableListener(SurfaceTexture.OnFrameAvailableListener { sem.release() }, Handler(Looper.getMainLooper()))
            val gl = ProxyGl(c0, ws, pg, qd, ids[0], s0, ow, oh)
            val dc = openDecoder(mime, fmt, sf); dec = dc
            ext.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val dInfo = MediaCodec.BufferInfo()
            var inEos = false; var decEos = false; var ended = false
            var outN = 0L; var have = false; var lastPts = 0L; var endAt = 0L; var lastProg = SystemClock.elapsedRealtime()
            while (!pm.eos) {
                if (!decEos && SystemClock.elapsedRealtime() - lastProg > 20_000L) throw IllegalStateException("decoder macet")
                if (!inEos) {
                    val ii = dc.dequeueInputBuffer(2_000)
                    if (ii >= 0) {
                        val b = dc.getInputBuffer(ii)
                        val sz = if (b != null) ext.readSampleData(b, 0) else -1
                        if (sz < 0) { dc.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                        else { dc.queueInputBuffer(ii, 0, sz, ext.sampleTime, 0); ext.advance() }
                    }
                }
                if (!decEos) {
                    val oi = dc.dequeueOutputBuffer(dInfo, 2_000)
                    if (oi >= 0) {
                        val eosF = (dInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        lastProg = SystemClock.elapsedRealtime()
                        val pts = dInfo.presentationTimeUs
                        if (dInfo.size > 0) {
                            sem.drainPermits(); dc.releaseOutputBuffer(oi, true)
                            if (sem.tryAcquire(1, TimeUnit.SECONDS)) {
                                if (have) while (outN * tickUs < pts - tickUs / 2) { gl.draw((outN * tickUs * 1000.0).toLong()); outN++; pm.drain(false) }
                                gl.latch(); have = true; lastPts = pts
                            }
                        } else dc.releaseOutputBuffer(oi, false)
                        if (eosF) decEos = true
                    }
                }
                if (decEos && !ended) {
                    val endUs = max(durUs.toDouble(), lastPts + tickUs)
                    if (have) while (outN * tickUs < endUs) { gl.draw((outN * tickUs * 1000.0).toLong()); outN++; pm.drain(false) }
                    e.signalEndOfInputStream(); ended = true; endAt = SystemClock.elapsedRealtime()
                }
                pm.drain(ended)
                if (ended && SystemClock.elapsedRealtime() - endAt > 15_000L) throw IllegalStateException("encoder tidak selesai")
            }
            if (pm.frames == 0 || !pm.started) throw IllegalStateException("tanpa frame")
            m.stop()
            if (!tmp.renameTo(File(d, "$k.mp4"))) throw IllegalStateException("rename gagal")
            done = true
            return "siap ${ow}x$oh ${fps.roundToInt()}fps ${pm.frames} frame"
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            runCatching { mux?.release() }
            runCatching { decSurf?.release() }; runCatching { st?.release() }
            runCatching { prog?.delete() }; runCatching { quad?.delete() }
            runCatching { val w = win; val c = core; if (w != null && c != null) c.destroy(w) }
            runCatching { core?.release() }
            runCatching { ext.release() }
            if (!done) tmp.delete()
        }
    }
}

/* ================= Sumber video: decoder per layer ================= */

internal class PvSeg(val s: Double, val e: Double, val inn: Double, val speed: Double, val srcDur: Double)

/** Rangkaian klip bersambung (hasil split) dari file yang sama: satu decoder, tanpa seek di sambungan. */
internal class PvChain(val head: String, val path: String, val segs: Array<PvSeg>) {
    var mw = 0
    var mh = 0
    /** Waktu sumber (detik) untuk waktu timeline t; identik dengan renderFrame. */
    fun srcAt(t: Double): Double {
        var sg = segs[0]
        for (g in segs) { if (t >= g.s) sg = g else break }
        val tl = (t - sg.s).coerceIn(0.0, max(0.0, sg.e - sg.s))
        return min(sg.srcDur, sg.inn + tl * sg.speed)
    }
}

private fun buildChains(p: Project): HashMap<String, PvChain> {
    val out = HashMap<String, PvChain>()
    for (tr in p.tracks) {
        var cur = ArrayList<Clip>()
        val flush = {
            if (cur.isNotEmpty()) {
                val m0 = cur[0].m
                val path = m0?.path
                if (m0 != null && path != null) {
                    val segs = Array(cur.size) { i -> val c = cur[i]; PvSeg(c.start, c.start + c.dur, c.inn, c.speed, c.m?.srcDur ?: 0.0) }
                    val ch = PvChain(cur[0].id, path, segs)
                    ch.mw = m0.w; ch.mh = m0.h
                    for (c in cur) out[c.id] = ch
                }
                cur = ArrayList()
            }
            Unit
        }
        for (c in tr.clips) {
            val m = c.m
            if (c.type != "media" || m == null || m.kind != "video" || m.path == null) { flush(); continue }
            if (cur.isNotEmpty()) {
                val prev = cur[cur.size - 1]
                val tt = c.trans
                val cont = prev.m?.path == m.path && abs(prev.start + prev.dur - c.start) < 0.02 &&
                    (tt == null || tt.type == "none") && abs(prev.speed - c.speed) < 1e-6 &&
                    abs((prev.inn + prev.dur * prev.speed) - c.inn) < 0.02
                if (!cont) flush()
            }
            cur.add(c)
        }
        flush()
    }
    return out
}

internal abstract class PvSource(@Volatile var chain: PvChain) {
    var key = ""
    @Volatile var lastUse = 0L
    @Volatile var dispW = 0
    @Volatile var dispH = 0
    @Volatile var failed = false
    @Volatile var presented = 0
    @Volatile var dropped = 0
    var hasFrame = false
    val texM = FloatArray(16)
    init { System.arraycopy(GL_ID4, 0, texM, 0, 16) }
    abstract val oes: Boolean
    abstract val tex: Int
    abstract val isHw: Boolean
    abstract fun prepare()
    abstract fun stop()
    abstract fun wake()
    abstract fun glRelease()
}

internal class HwSource(private val eng: PreviewEngine, chain: PvChain, private val path: String) : PvSource(chain) {
    override val oes = true
    override val isHw = true
    override val tex: Int
    private val st: SurfaceTexture
    private val surface: Surface
    private var pending = 0
    @Volatile private var alive = true
    private val thread: Thread

    init {
        val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); tex = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex); glTexInit(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        st = SurfaceTexture(tex); surface = Surface(st)
        st.setOnFrameAvailableListener(SurfaceTexture.OnFrameAvailableListener { pending++; eng.requestRender() }, eng.handler)
        thread = Thread({ loop() }, "SpliceDec")
        thread.priority = Thread.NORM_PRIORITY + 1
        thread.start()
    }

    override fun prepare() {
        if (pending <= 0) return
        var n = 0
        while (pending > 0) { pending--; try { st.updateTexImage(); n++ } catch (e: Throwable) { pending = 0 } }
        if (n > 0) { st.getTransformMatrix(texM); hasFrame = true }
    }
    override fun stop() { alive = false; LockSupport.unpark(thread) }
    override fun wake() { LockSupport.unpark(thread) }
    override fun glRelease() {
        runCatching { st.setOnFrameAvailableListener(null) }; runCatching { surface.release() }; runCatching { st.release() }
        GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
    }

    private fun wantUs(): Long {
        val ck = eng.clock
        val t = if (ck.running) ck.now() else eng.pausedT
        return (chain.srcAt(t) * 1_000_000.0).toLong()
    }

    private fun loop() {
        var ext: MediaExtractor? = null; var codec: MediaCodec? = null
        try {
            val e = MediaExtractor(); ext = e; e.setDataSource(path)
            var ti = -1; var fm: MediaFormat? = null
            for (i in 0 until e.trackCount) {
                val f = e.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { ti = i; fm = f; break }
            }
            val fmt: MediaFormat = fm ?: throw IOException("tanpa track video")
            e.selectTrack(ti)
            val w = fmt.getInteger(MediaFormat.KEY_WIDTH); val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            val rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) ((fmt.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
            dispW = if (rot == 90 || rot == 270) h else w; dispH = if (rot == 90 || rot == 270) w else h
            var fd = 33_333L
            val fr = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
                ?: runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrNull() ?: 0f
            if (fr in 1f..240f) fd = (1_000_000f / fr).toLong()
            val c = openDecoder(fmt.getString(MediaFormat.KEY_MIME) ?: "video/avc", fmt, surface); codec = c

            val info = MediaCodec.BufferInfo()
            val hIdx = IntArray(3); val hPts = LongArray(3); var hN = 0
            var inEos = false; var outEos = false; var started = false; var afterSeek = true
            var presentedPts = -1L; var frontier = -1L; var lastDq = -1L; var idle = 0
            while (alive) {
                val want = wantUs()
                var busy = false
                if (!started || (!afterSeek && presentedPts >= 0 && want < presentedPts - fd / 2 - 1) ||
                    (!outEos && frontier >= 0 && want - frontier > 1_000_000L)) {
                    for (i in 0 until hN) c.releaseOutputBuffer(hIdx[i], false)
                    hN = 0
                    e.seekTo(max(0L, want), MediaExtractor.SEEK_TO_PREVIOUS_SYNC); c.flush()
                    inEos = false; outEos = false; started = true; afterSeek = true
                    presentedPts = -1L; frontier = -1L; lastDq = -1L; busy = true
                }
                var fed = 0
                while (!inEos && fed < 3) {
                    val ii = c.dequeueInputBuffer(0); if (ii < 0) break
                    val b = c.getInputBuffer(ii)
                    val n = if (b != null) e.readSampleData(b, 0) else -1
                    if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                    else { c.queueInputBuffer(ii, 0, n, e.sampleTime, 0); e.advance() }
                    fed++; busy = true
                }
                while (hN < 3 && !outEos) {
                    val oi = c.dequeueOutputBuffer(info, 0)
                    if (oi >= 0) {
                        busy = true
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                        if (info.size > 0) {
                            val pts = info.presentationTimeUs
                            if (lastDq >= 0) { val d = pts - lastDq; if (d in 4_000L..250_000L) fd = (fd * 3 + d) / 4 }
                            lastDq = pts; frontier = max(frontier, pts)
                            hIdx[hN] = oi; hPts[hN] = pts; hN++
                        } else c.releaseOutputBuffer(oi, false)
                    } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { busy = true }
                    else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                }
                val tol = fd / 2
                while (hN >= 2 && hPts[1] <= want + tol) {
                    c.releaseOutputBuffer(hIdx[0], false); if (eng.clock.running) dropped++
                    hIdx[0] = hIdx[1]; hPts[0] = hPts[1]; hIdx[1] = hIdx[2]; hPts[1] = hPts[2]; hN--; busy = true
                }
                if (hN >= 1) {
                    val p0 = hPts[0]
                    val due = p0 <= want + tol
                    val show = if (due) (want < p0 + fd + tol || hN >= 2 || outEos) else afterSeek
                    if (show && p0 != presentedPts) {
                        c.releaseOutputBuffer(hIdx[0], true); presented++
                        presentedPts = p0; afterSeek = false
                        hIdx[0] = hIdx[1]; hPts[0] = hPts[1]; hIdx[1] = hIdx[2]; hPts[1] = hPts[2]; hN--; busy = true
                    }
                }
                if (!busy) { idle++; LockSupport.parkNanos(if (idle > 6) 20_000_000L else 2_000_000L) } else idle = 0
            }
        } catch (t: Throwable) {
            if (alive) { failed = true; Log.w(LOGT, "decoder gagal (${chain.head}): ${t.message}"); eng.requestRender() }
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ext?.release() }
            eng.sourceEnded(this)
        }
    }
}

/** Fallback: MediaMetadataRetriever di thread sendiri (latest-wins). Dipakai saat codec gagal atau budget decoder habis. */
internal class RetSource(private val eng: PreviewEngine, chain: PvChain, private val path: String, private val mw: Int, private val mh: Int) : PvSource(chain) {
    override val oes = false
    override val isHw = false
    override val tex: Int
    private val out = AtomicReference<Bitmap?>(null)
    @Volatile private var alive = true
    private val thread: Thread

    init {
        val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); tex = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); glTexInit(GLES20.GL_TEXTURE_2D)
        System.arraycopy(GL_FLIP, 0, texM, 0, 16)
        thread = Thread({ loop() }, "SpliceRet")
        thread.priority = Thread.NORM_PRIORITY - 1
        thread.start()
    }

    override fun prepare() {
        val b = out.getAndSet(null) ?: return
        try {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
            dispW = b.width; dispH = b.height; hasFrame = true
        } catch (e: Throwable) { Log.w(LOGT, "upload frame fallback gagal") }
        b.recycle()
    }
    override fun stop() { alive = false; LockSupport.unpark(thread) }
    override fun wake() { LockSupport.unpark(thread) }
    override fun glRelease() { GLES20.glDeleteTextures(1, intArrayOf(tex), 0); out.getAndSet(null)?.recycle() }

    private fun loop() {
        var r: MediaMetadataRetriever? = null
        try {
            val rr = MediaMetadataRetriever(); r = rr; rr.setDataSource(path)
            var last = Long.MIN_VALUE
            while (alive) {
                val ck = eng.clock
                val t = if (ck.running) ck.now() else eng.pausedT
                val us = (chain.srcAt(t) * 1_000_000.0).toLong()
                if (abs(us - last) > 20_000L) {
                    last = us
                    val b = if (mw > 0 && mh > 0) rr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, mw, mh)
                            else rr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (b != null) { out.getAndSet(b)?.recycle(); eng.requestRender() }
                } else LockSupport.parkNanos(15_000_000L)
            }
        } catch (t: Throwable) { if (alive) failed = true }
        finally { runCatching { r?.release() }; eng.sourceEnded(this) }
    }
}

/* ================= PreviewEngine: renderer OpenGL ES 3.0 di thread khusus ================= */

class GlStage(val k: Float, val cx: Float, val cy: Float, val aw: Float, val ah: Float)

private class PvRaster {
    var tex = 0; var tw = 0; var th = 0
    var l = 0f; var t = 0f; var r = 0f; var b = 0f
    var bw = 0f; var bh = 0f
    var bmp: Bitmap? = null
    val sig = DoubleArray(8); var sigA: String? = null; var sigB: String? = null
    var used = 0L; var valid = false
}

private class PvImg { var tex = 0; var w = 0; var h = 0; var state = 0 }

private fun decoderBudget(): Int {
    var best = 0
    try {
        for (ci in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (ci.isEncoder || ci.isSoftwareOnly) continue
            if (!ci.supportedTypes.contains("video/avc")) continue
            best = max(best, ci.getCapabilitiesForType("video/avc").maxSupportedInstances)
        }
    } catch (e: Throwable) { }
    if (best <= 0) best = 4
    return (best - 3).coerceIn(2, 10)
}

class PreviewEngine(private val ctx: Context, private val audio: AudioSync) {
    val clock = MasterClock()
    @Volatile @set:JvmName("setPausedRaw") var pausedT = 0.0
    @Volatile var onFail: (() -> Unit)? = null

    private val thread = HandlerThread("SpliceGL", android.os.Process.THREAD_PRIORITY_DISPLAY)
    internal val handler: Handler
    private val mainH = Handler(Looper.getMainLooper())
    @Volatile private var proj: Project? = null
    @Volatile private var stage = GlStage(1f, 0f, 0f, 1000f, 1000f)
    @Volatile private var playGen = 0
    @Volatile private var closing = false
    private val missingSet: MutableSet<String> = ConcurrentHashMap.newKeySet<String>()

    // ---- state thread render ----
    private var choreo: Choreographer? = null
    private var egl: EglCore? = null
    private var win: EGLSurface? = null
    private var curSt: SurfaceTexture? = null
    private var glReady = false
    private var vw = 0; private var vh = 0
    private lateinit var pOes: GlProg
    private lateinit var p2d: GlProg
    private lateinit var quad: GlQuad
    private var white = 0
    private var curProg: GlProg? = null
    private val painter = Painter()
    private var dirty = true; private var cbPosted = false
    @Volatile private var reqPending = false
    private val freeTex = ArrayList<Int>()
    private val rasters = HashMap<String, PvRaster>()
    private val imgs = HashMap<String, PvImg>()
    private val srcs = HashMap<String, PvSource>()
    private val srcList = ArrayList<PvSource>()
    private var chains = HashMap<String, PvChain>(); private var chainProj: Project? = null
    private val badPaths = HashSet<String>()
    private val budget by lazy { decoderBudget() }
    @Volatile private var liveSrc = 0
    private var lastScan = 0L; private var scanT = -1.0
    private var lastVs = 0L; private var vsync = 16_666_667L
    private var statFrames = 0; private var statDrops = 0; private var statT = 0L
    private var frameNo = 0L
    private val mvp = FloatArray(16)
    private val sigTmp = DoubleArray(8)
    private val zCmp = Comparator<Layer> { a, b -> a.z.compareTo(b.z) }
    private val imgExec = Executors.newSingleThreadExecutor { r -> Thread(r, "SpliceImg").also { it.priority = Thread.MIN_PRIORITY + 1 } }

    private val glFp = object : FrameProvider {
        override fun frame(l: Layer): Bitmap? = null
        override fun missing(l: Layer): Boolean {
            val m = l.c.m; val pth = m?.path
            return if (pth != null) pth in missingSet else (m != null && m.kind != "sample")
        }
    }
    private val reqRun = java.lang.Runnable { reqPending = false; dirty = true; schedule() }
    private val wakeRun = java.lang.Runnable { for (i in 0 until srcList.size) srcList[i].wake(); dirty = true; schedule() }
    private val frameCb = Choreographer.FrameCallback { ns -> onVsync(ns) }

    init {
        thread.start(); handler = Handler(thread.looper)
        audio.clock = clock
        ProxyStore.init(ctx)
        handler.post { choreo = Choreographer.getInstance() }
    }

    // ================= API publik (thread mana pun) =================

    /** dipanggil sekali (thread UI) saat stage GL selesai menggambar frame pertamanya */
    @Volatile var onFirstFrame: (() -> Unit)? = null

    val listener: TextureView.SurfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { attach(s, w, h) }
        override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) { handler.post { vw = w; vh = h; dirty = true; schedule() } }
        override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { detach(s); return false }
        override fun onSurfaceTextureUpdated(s: SurfaceTexture) { onFirstFrame?.let { onFirstFrame = null; it() } }
    }

    fun setProject(p: Project) { proj = p; audio.setProject(p); requestRender() }
    fun setPausedT(t: Double) { pausedT = t; if (!clock.running) { handler.post(wakeRun) } }
    fun setStage(k: Float, cx: Float, cy: Float, aw: Float, ah: Float) { stage = GlStage(k, cx, cy, aw, ah); requestRender() }
    fun markMissing(path: String, ok: Boolean) { if (ok) missingSet.remove(path) else missingSet.add(path); requestRender() }
    fun ensureProxies(p: Project) {
        for (tr in p.tracks) for (c in tr.clips) { val m = c.m; val pth = m?.path; if (m != null && pth != null && m.kind == "video") ProxyStore.request(ctx, pth) }
    }

    fun play(p: Project, t: Double) {
        proj = p; clock.stop(t); pausedT = t
        val g = ++playGen
        handler.post(wakeRun)
        audio.start(p, t) { if (g == playGen && !closing) { clock.start(t); handler.post(wakeRun) } }
    }

    /** Hentikan clock; mengembalikan waktu terakhir jika sedang jalan, selain itu null. */
    fun pause(): Double? {
        playGen++
        val was = clock.running
        val t = if (was) clock.now() else pausedT
        clock.stop(t); audio.stop()
        if (was) { pausedT = t; requestRender(); return t }
        return null
    }

    fun hold() { handler.post { dropAll(); dirty = true } }
    fun unhold() { handler.post { dirty = true; schedule() } }
    fun trim() { handler.post { val now = SystemClock.uptimeMillis(); var i = srcList.size - 1; while (i >= 0) { if (now - srcList[i].lastUse > 800L) dropSource(srcList[i]); i-- }; clearCaches() } }

    fun release() {
        if (closing) return
        closing = true; playGen++; clock.stop(pausedT)
        handler.post {
            dropAll(); clearCaches()
            val t0 = SystemClock.uptimeMillis()
            fun finish() {
                if (liveSrc > 0 && SystemClock.uptimeMillis() - t0 < 1500L) { handler.postDelayed({ finish() }, 20); return }
                releaseWin(); runCatching { if (glReady) { pOes.delete(); p2d.delete(); quad.delete() } }
                runCatching { egl?.release() }; egl = null; glReady = false
                thread.quitSafely()
            }
            finish()
        }
        imgExec.shutdown()
    }

    internal fun requestRender() { if (!reqPending && !closing) { reqPending = true; handler.post(reqRun) } }

    // ================= EGL / surface =================

    private fun attach(s: SurfaceTexture, w: Int, h: Int) {
        if (closing) return
        handler.post {
            try {
                if (!glReady) initGl()
                val e = egl ?: return@post
                releaseWin()
                val sf = e.createWindow(s)
                if (!e.makeCurrent(sf)) throw IllegalStateException("makeCurrent gagal")
                win = sf; curSt = s; vw = w; vh = h; dirty = true; schedule()
            } catch (t: Throwable) { fail(t) }
        }
    }

    /** Dibuang TANPA menahan thread UI: sebelumnya menunggu GL thread (hingga 1 detik) tepat saat animasi tutup selesai = frame macet lalu kartu muncul mendadak (kedip). Sekarang jendela EGL dilepas di GL thread, lalu SurfaceTexture dirilis di sana juga (listener mengembalikan false). */
    private fun detach(s: SurfaceTexture) {
        val posted = runCatching { handler.post { if (curSt === s) releaseWin(); runCatching { s.release() } } }.getOrDefault(false)
        if (!posted) runCatching { s.release() }
    }

    private fun releaseWin() {
        val w = win; val e = egl
        if (w != null && e != null) { e.makePbuffer(); e.destroy(w) }
        win = null; curSt = null
    }

    private fun initGl() {
        val e = EglCore(false); egl = e
        if (!e.makePbuffer()) throw IllegalStateException("pbuffer gagal")
        pOes = GlProg(true); p2d = GlProg(false); quad = GlQuad()
        white = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, white)
        val bb = java.nio.ByteBuffer.allocateDirect(4); bb.put(byteArrayOf(-1, -1, -1, -1)); bb.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bb)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        glReady = true; curProg = null
        Log.i(LOGT, "GL siap, budget decoder=$budget")
    }

    private fun fail(t: Throwable) {
        Log.e(LOGT, "GL gagal: ${t.message}", t)
        val f = onFail; if (f != null) mainH.post { f() }
    }

    private fun resetGl() {
        Log.w(LOGT, "EGL context hilang, membangun ulang")
        val s = curSt
        dropAll(); rasters.clear(); imgs.clear(); freeTex.clear(); curProg = null
        runCatching { win = null; egl?.release() }; egl = null; glReady = false
        if (s != null) attach(s, vw, vh)
    }

    // ================= vsync loop =================

    private fun schedule() {
        val c = choreo ?: return
        if (!cbPosted && !closing) { cbPosted = true; c.postFrameCallback(frameCb) }
    }

    private fun onVsync(ns: Long) {
        cbPosted = false
        if (closing) return
        val running = clock.running
        if (running && lastVs != 0L) {
            val d = ns - lastVs; statFrames++
            if (d > vsync * 3 / 2) statDrops += (d / vsync - 1).toInt() else if (d < vsync && d > 4_000_000L) vsync = d
        }
        lastVs = if (running) ns else 0L
        if (running || dirty) {
            dirty = false
            try { drawFrame(ns, running) } catch (t: Throwable) { Log.e(LOGT, "draw gagal: ${t.message}", t) }
        }
        if (running) {
            schedule()
            val now = SystemClock.uptimeMillis()
            if (now - statT >= 1000L) { logStats(now); statT = now; statFrames = 0; statDrops = 0 }
        }
    }

    private fun logStats(now: Long) {
        var hw = 0; var rc = 0; var pr = 0; var dd = 0
        for (i in 0 until srcList.size) { val s = srcList[i]; if (s.isHw) hw++ else rc++; pr += s.presented; dd += s.dropped; s.presented = 0; s.dropped = 0 }
        Log.i(LOGT, "fps=$statFrames drop=$statDrops dec=$hw/$budget ret=$rc decPresent=$pr decDrop=$dd proxy=${ProxyStore.summary()}")
    }

    // ================= manajemen sumber =================

    private fun hwCount(): Int { var n = 0; for (i in 0 until srcList.size) if (srcList[i].isHw) n++; return n }

    private fun dropSource(s: PvSource) {
        s.stop(); srcList.remove(s)
        if (srcs[s.key] === s) srcs.remove(s.key)
    }
    private fun dropAll() { var i = srcList.size - 1; while (i >= 0) { dropSource(srcList[i]); i-- } }

    private fun evictOne(now: Long, hwOnly: Boolean): Boolean {
        var best: PvSource? = null
        for (i in 0 until srcList.size) {
            val s = srcList[i]
            if (hwOnly && !s.isHw) continue
            if (now - s.lastUse < 600L) continue
            val b = best
            if (b == null || s.lastUse < b.lastUse) best = s
        }
        val v = best ?: return false
        dropSource(v); return true
    }

    private fun register(s: PvSource, ch: PvChain, now: Long): PvSource {
        s.key = ch.head; s.lastUse = now; srcs[ch.head] = s; srcList.add(s); liveSrc++
        Log.i(LOGT, "sumber ${if (s.isHw) "HW" else "RET"} dibuat ${ch.head}: aktif=${hwCount()}/$budget")
        return s
    }

    internal fun sourceEnded(s: PvSource) { handler.post { runCatching { s.glRelease() }; liveSrc-- } }

    private fun sourceFor(ch: PvChain, now: Long, allowRet: Boolean): PvSource? {
        val ex = srcs[ch.head]
        if (ex != null) {
            if (!ex.failed) { ex.chain = ch; ex.lastUse = now; return ex }
            if (ex.isHw) badPaths.add(ch.path)
            dropSource(ex)
            if (!ex.isHw) return null
        }
        val orig = ch.path
        if (orig !in badPaths) {
            if (hwCount() >= budget) evictOne(now, true)
            if (hwCount() < budget) {
                try { return register(HwSource(this, ch, ProxyStore.lookup(orig) ?: orig), ch, now) }
                catch (e: Throwable) { Log.w(LOGT, "HwSource gagal: ${e.message}"); badPaths.add(orig) }
            }
        }
        if (!allowRet) return null
        var rc = 0; for (i in 0 until srcList.size) if (!srcList[i].isHw) rc++
        if (rc >= 3 && !evictOne(now, false)) return null
        val sc = if (ch.mw > 0 && ch.mh > 0) min(1.0, 960.0 / max(ch.mw, ch.mh)) else 0.0
        return try { register(RetSource(this, ch, orig, (ch.mw * sc).roundToInt(), (ch.mh * sc).roundToInt()), ch, now) }
        catch (e: Throwable) { null }
    }

    private fun scanPreroll(p: Project, t: Double, now: Long) {
        for (tr in p.tracks) for (c in tr.clips) {
            val m = c.m ?: continue
            if (c.type != "media" || m.kind != "video") continue
            var st = c.start; val ct = c.trans
            if (ct != null && ct.type != "none") st -= ct.dur / 2
            if (st > t && st - t <= 1.0) { val ch = chains[c.id] ?: continue; sourceFor(ch, now, false) }
        }
        var i = srcList.size - 1
        while (i >= 0) { val s = srcList[i]; if (now - s.lastUse > 5000L) dropSource(s); i-- }
    }

    private fun clearCaches() {
        for (r in rasters.values) { r.bmp?.recycle(); r.bmp = null; r.valid = false; if (r.tex != 0) { GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 } }
        rasters.clear()
        for (g in imgs.values) { if (g.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(g.tex), 0) }
        imgs.clear()
    }

    internal fun newTex2d(): Int {
        if (freeTex.isNotEmpty()) return freeTex.removeAt(freeTex.size - 1)
        val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]); glTexInit(GLES20.GL_TEXTURE_2D)
        return ids[0]
    }

    // ================= penggambaran =================

    private fun useProg(p: GlProg) {
        if (curProg !== p) { GLES20.glUseProgram(p.id); GLES20.glUniform1i(p.tex, 0); curProg = p }
    }

    private fun drawFrame(ns: Long, running: Boolean) {
        val e = egl
        if (!glReady || e == null) return
        frameNo++
        val p = proj
        val now = SystemClock.uptimeMillis()
        val t = if (running) clock.now(ns) else pausedT
        if (p != null) {
            if (p !== chainProj) { chains = buildChains(p); chainProj = p; lastScan = 0L; pruneRasters(p) }
            if (now - lastScan > 120L || (!running && t != scanT)) { scanPreroll(p, t, now); lastScan = now; scanT = t }
        }
        for (i in 0 until srcList.size) srcList[i].prepare()
        val w = win
        if (w == null || vw <= 0 || vh <= 0) return
        val st = stage
        curProg = null
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (p != null) {
            val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat(); val k = st.k
            val hw = min(st.aw, W) / 2f * k; val hh = min(st.ah, H) / 2f * k
            val x0 = floor(st.cx - hw).toInt().coerceIn(0, vw); val x1 = ceil(st.cx + hw).toInt().coerceIn(0, vw)
            val y0 = floor(st.cy - hh).toInt().coerceIn(0, vh); val y1 = ceil(st.cy + hh).toInt().coerceIn(0, vh)
            if (x1 > x0 && y1 > y0) {
                GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(x0, vh - y1, x1 - x0, y1 - y0)
                val bg = p.canvas.bg
                val ba = ((bg ushr 24) and 0xFF) / 255f
                GLES20.glClearColor(((bg shr 16) and 0xFF) / 255f * ba, ((bg shr 8) and 0xFF) / 255f * ba, (bg and 0xFF) / 255f * ba, ba)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val layers = renderFrame(p, t)
                val ordered = if (layers.size > 1) layers.sortedWith(zCmp) else layers
                for (l in ordered) drawLayer(l, W, H, st, now)
                GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            }
        }
        if (!e.swap(w)) {
            val err = EGL14.eglGetError()
            if (err == EGL14.EGL_CONTEXT_LOST) resetGl()
            else { Log.w(LOGT, "swap gagal 0x" + Integer.toHexString(err)); releaseWin() }
        }
    }

    private fun setMvp(l: Layer, st: GlStage) {
        val sc = (l.s * l.sm).toFloat().coerceAtLeast(1e-4f)
        val th = Math.toRadians(l.r + l.dr)
        val c = cos(th).toFloat(); val s = sin(th).toFloat()
        val a = sc * c * st.k; val b = sc * s * st.k
        val tx = st.cx + (l.x + l.dx).toFloat() * st.k; val ty = st.cy + (l.y + l.dy).toFloat() * st.k
        java.util.Arrays.fill(mvp, 0f)
        mvp[0] = 2f * a / vw; mvp[1] = -2f * b / vh
        mvp[4] = -2f * b / vw; mvp[5] = -2f * a / vh
        mvp[10] = 1f; mvp[12] = 2f * tx / vw - 1f; mvp[13] = 1f - 2f * ty / vh; mvp[15] = 1f
    }

    private fun drawLayer(l: Layer, W: Float, H: Float, st: GlStage, now: Long) {
        val c = l.c; val m = c.m
        val alpha = if (l.o < .999) l.o.coerceIn(0.0, 1.0).toFloat() else 1f
        setMvp(l, st)
        if (c.type == "media" && m != null && m.kind == "video") { drawVideo(l, m, W, H, alpha, now); return }
        if (c.type == "media" && m != null && m.kind == "image") { drawImage(l, m, W, H, alpha); return }
        drawRaster(l, W, H, st, alpha)
    }

    private fun issue(pr: GlProg, oes: Boolean, tex: Int, texM: FloatArray, l: Float, t: Float, r: Float, b: Float,
                      tr: Float, tg: Float, tb: Float, ta: Float, boxX: Float, boxY: Float, ly: Layer, bw: Float, bh: Float) {
        useProg(pr)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniformMatrix4fv(pr.mvp, 1, false, mvp, 0); GLES20.glUniformMatrix4fv(pr.texM, 1, false, texM, 0)
        GLES20.glUniform4f(pr.rect, l, t, r, b); GLES20.glUniform4f(pr.tint, tr * ta, tg * ta, tb * ta, ta)
        GLES20.glUniform2f(pr.box, boxX, boxY)
        when (val k = ly.clip) {
            is Circ -> { GLES20.glUniform1i(pr.clipT, 1); GLES20.glUniform4f(pr.clipA, (k.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat().coerceAtLeast(0f), 0f, 0f, 0f) }
            is Inset -> {
                val cl = -bw / 2 + (k.left / 100 * bw).toFloat(); val ct = -bh / 2 + (k.top / 100 * bh).toFloat()
                val cr = bw / 2 - (k.right / 100 * bw).toFloat(); val cb = bh / 2 - (k.bottom / 100 * bh).toFloat()
                GLES20.glUniform1i(pr.clipT, 2); GLES20.glUniform4f(pr.clipA, cl, ct, cr, cb)
                GLES20.glUniform2f(pr.clipR, min((cr - cl) / 2, (k.roundPct / 100 * bw).toFloat()), min((cb - ct) / 2, (k.roundPct / 100 * bh).toFloat()))
            }
            null -> GLES20.glUniform1i(pr.clipT, 0)
        }
        quad.draw()
    }

    private fun drawVideo(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float, now: Long) {
        val path = m.path
        if (path == null || path in missingSet) { drawRaster(l, W, H, stage, alpha); return }
        val ch = chains[l.c.id]
        val s = if (ch != null) sourceFor(ch, now, true) else null
        if (s != null && s.hasFrame) {
            val sw = if (s.dispW > 0) s.dispW else m.w; val sh = if (s.dispH > 0) s.dispH else m.h
            var hw = W / 2; var hh = H / 2
            if (sw > 0 && sh > 0) {
                val kx = W / sw; val ky = H / sh; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
                hw = sw * k / 2; hh = sh * k / 2
            }
            issue(if (s.oes) pOes else p2d, s.oes, s.tex, s.texM, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, W / 2, H / 2, l, W, H)
        } else {
            issue(p2d, false, white, GL_ID4, -W / 2, -H / 2, W / 2, H / 2, 0.106f, 0.106f, 0.106f, alpha, W / 2, H / 2, l, W, H)
        }
    }

    private fun drawImage(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float) {
        val path = m.path
        if (path == null || path in missingSet) { drawRaster(l, W, H, stage, alpha); return }
        var im = imgs[path]
        if (im == null) { im = PvImg(); imgs[path] = im; startLoad(path, im) }
        if (im.state == 1) {
            val kx = W / im.w; val ky = H / im.h; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
            val hw = im.w * k / 2; val hh = im.h * k / 2
            issue(p2d, false, im.tex, GL_FLIP, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, W / 2, H / 2, l, W, H)
        } else if (im.state == 2) {
            missingSet.add(path); drawRaster(l, W, H, stage, alpha)
        } else {
            issue(p2d, false, white, GL_ID4, -W / 2, -H / 2, W / 2, H / 2, 0.106f, 0.106f, 0.106f, alpha, W / 2, H / 2, l, W, H)
        }
    }

    private fun startLoad(path: String, im: PvImg) {
        if (closing) { im.state = 2; return }
        try {
            imgExec.execute {
                val b: Bitmap? = try { decodeImage(path, 1536) } catch (e: Throwable) { null }
                handler.post {
                    if (b == null) im.state = 2
                    else {
                        try {
                            val bb = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
                            val tex = newTex2d()
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bb, 0)
                            im.tex = tex; im.w = bb.width; im.h = bb.height; im.state = 1
                            if (bb !== b) bb.recycle()
                        } catch (e: Throwable) { im.state = 2 }
                        b.recycle()
                    }
                    dirty = true; schedule()
                }
            }
        } catch (e: Throwable) { im.state = 2 }
    }

    // ---- raster: teks, shape, sample, placeholder (via Painter yang sama dengan export) ----

    private val tmpR = RectF()

    private fun rsIdx(x: Double): Int = Math.round(ln(x.coerceIn(0.2, 6.0)) / ln(2.0) * 4.0).toInt()

    private fun drawRaster(l: Layer, W: Float, H: Float, st: GlStage, alpha: Float) {
        val r = rasterFor(l, W, H, st) ?: return
        issue(p2d, false, r.tex, GL_FLIP, r.l, r.t, r.r, r.b, 1f, 1f, 1f, alpha, 0f, 0f, l, r.bw, r.bh)
    }

    private fun rasterFor(l: Layer, W: Float, H: Float, st: GlStage): PvRaster? {
        val c = l.c
        var ent = rasters[c.id]
        if (ent == null) { ent = PvRaster(); rasters[c.id] = ent }
        ent.used = frameNo
        val sg = sigTmp; java.util.Arrays.fill(sg, 0.0)
        var a: String? = null; var b: String? = null; var idx = 0
        when (c.type) {
            "text" -> {
                val tx = c.tx ?: return null
                idx = rsIdx(l.s * l.sm * st.k)
                sg[0] = 1.0; sg[1] = l.ts; sg[2] = l.tw; sg[3] = tx.color.toDouble(); sg[4] = if (tx.bg) 1.0 else 0.0; a = tx.text; b = tx.font
            }
            "shape" -> {
                val sh = c.sh ?: return null
                idx = rsIdx(l.s * l.sm * st.k)
                sg[0] = 2.0; sg[1] = l.ss; sg[2] = l.sw; sg[3] = sh.asp; sg[4] = sh.fill.toDouble(); sg[5] = sh.stroke?.toDouble() ?: -1e12; a = sh.shape
            }
            else -> {
                val m = c.m ?: return null
                sg[0] = 3.0; sg[1] = if (m.kind == "sample") c.inn + l.tl * c.speed else 0.0; sg[2] = m.hue.toDouble()
                sg[3] = if (glFp.missing(l)) 1.0 else 0.0; sg[4] = if (m.kind == "audio") 1.0 else 0.0; sg[5] = W.toDouble(); sg[6] = H.toDouble(); a = m.kind
            }
        }
        sg[7] = idx.toDouble()
        if (!ent.valid || !java.util.Arrays.equals(sg, ent.sig) || ent.sigA != a || ent.sigB != b) {
            buildRaster(ent, l, W, H, idx)
            System.arraycopy(sg, 0, ent.sig, 0, 8); ent.sigA = a; ent.sigB = b
        }
        return if (ent.valid) ent else null
    }

    private fun buildRaster(e: PvRaster, l: Layer, W: Float, H: Float, idx: Int) {
        val c = l.c
        var rs = 2.0.pow(idx / 4.0)
        var left = 0f; var top = 0f; var right = 0f; var bottom = 0f
        when (c.type) {
            "text" -> {
                val bx = painter.boxOf(l, W, H); e.bw = bx.first; e.bh = bx.second
                val pad = max(l.ts.toFloat() * .25f, (2.0 / rs).toFloat())
                left = -e.bw / 2 - pad; right = e.bw / 2 + pad; top = -e.bh / 2 - pad; bottom = e.bh / 2 + pad
            }
            "shape" -> {
                val sh = c.sh!!
                e.bw = l.ss.toFloat(); e.bh = (l.ss * sh.asp).toFloat()
                painter.shapeBounds(sh.shape, tmpR)
                val sw = painter.strokeW(l); val hw = if (sh.stroke != null && sw > 0f) sw / 2 else 0f
                val sx = (l.ss / 100).toFloat(); val sy = (l.ss * sh.asp / 100).toFloat(); val px = (2.0 / rs).toFloat()
                val x0 = (tmpR.left - hw) * sx; val x1 = (tmpR.right + hw) * sx; val y0 = (tmpR.top - hw) * sy; val y1 = (tmpR.bottom + hw) * sy
                left = min(x0, x1) - px; right = max(x0, x1) + px; top = min(y0, y1) - px; bottom = max(y0, y1) + px
            }
            else -> {
                e.bw = W; e.bh = H; left = -W / 2; right = W / 2; top = -H / 2; bottom = H / 2
                rs = 512.0 / max(W, H)
            }
        }
        val ew = max(1e-3f, right - left); val eh = max(1e-3f, bottom - top)
        val maxD = max(ew, eh)
        if (maxD * rs > 2048.0) rs = 2048.0 / maxD
        val tw = ceil(ew * rs).toInt().coerceIn(1, 2048); val th = ceil(eh * rs).toInt().coerceIn(1, 2048)
        e.l = left; e.t = top; e.r = left + (tw / rs).toFloat(); e.b = top + (th / rs).toFloat(); e.tw = tw; e.th = th
        val old = e.bmp
        val bmp: Bitmap
        if (old == null || old.isRecycled || old.width != tw || old.height != th) { old?.recycle(); bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888); e.bmp = bmp }
        else { old.eraseColor(0); bmp = old }
        val cv = android.graphics.Canvas(bmp)
        cv.scale(rs.toFloat(), rs.toFloat()); cv.translate(-left, -top)
        painter.drawContent(cv, l, e.bw, e.bh, glFp, false)
        if (e.tex == 0) e.tex = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        e.valid = true
    }

    private fun freeRaster(r: PvRaster) {
        r.bmp?.recycle(); r.bmp = null; r.valid = false
        if (r.tex != 0) { if (freeTex.size < 16) freeTex.add(r.tex) else GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 }
    }

    private fun pruneRasters(p: Project) {
        val ids = HashSet<String>()
        for (tr in p.tracks) for (c in tr.clips) ids.add(c.id)
        val it = rasters.entries.iterator()
        while (it.hasNext()) { val en = it.next(); if (en.key !in ids) { freeRaster(en.value); it.remove() } }
        while (rasters.size > 24) {
            var oldest: String? = null; var ou = Long.MAX_VALUE
            for ((k, v) in rasters) if (v.used < ou) { ou = v.used; oldest = k }
            val ok = oldest ?: break
            rasters.remove(ok)?.let { freeRaster(it) }
        }
    }
}

/* ================= audio preview (ExoPlayer di thread audio sendiri) ================= */

class AudioSync(private val ctx: Context) {
    @Volatile var clock: MasterClock? = null
    @Volatile private var proj: Project? = null
    private val th = HandlerThread("SpliceAudio").also { it.start() }
    private val h = Handler(th.looper)

    private class Ap(val player: ExoPlayer) {
        var playing = false; var posed = false; var adj = 0; var speed = 1f; var touch = 0L
    }
    // semua di bawah ini hanya disentuh dari thread audio
    private val players = HashMap<String, Ap>()
    private val hasAudio = HashMap<String, Boolean>()
    private var gen = 0
    private var lastPrune = 0L
    @Volatile private var running = false
    private val tickRun = java.lang.Runnable { tick() }

    fun setProject(p: Project) { proj = p }

    /** Kompatibilitas lama: hanya menghentikan audio saat tidak play. */
    fun update(layers: List<Layer>, playing: Boolean) { if (!playing) stop() }

    /** Siapkan semua player di posisi t, tunggu READY semua, panggil onReady (thread audio), lalu mulai. */
    fun start(p: Project, t: Double, onReady: () -> Unit) {
        proj = p
        h.post {
            running = false; h.removeCallbacks(tickRun); pauseAll()
            val g = ++gen
            val list = ArrayList<Ap>()
            for (tr in p.tracks) for (c in tr.clips) {
                val end = c.start + c.dur
                if (!((t >= c.start && t < end) || (c.start > t && c.start - t < 1.5))) continue
                val ap = ensure(c) ?: continue
                ap.player.seekTo(srcMs(c, t)); ap.posed = true; ap.touch = SystemClock.uptimeMillis(); list.add(ap)
            }
            waitReady(g, list, SystemClock.uptimeMillis(), onReady)
        }
    }

    private fun waitReady(g: Int, aps: List<Ap>, t0: Long, onReady: () -> Unit) {
        if (g != gen) return
        var ok = true
        for (a in aps) { val s = a.player.playbackState; if (s != Player.STATE_READY && s != Player.STATE_ENDED) { ok = false; break } }
        if (ok || SystemClock.uptimeMillis() - t0 > 600L) { onReady(); running = true; tick(); return }
        h.postDelayed({ waitReady(g, aps, t0, onReady) }, 8)
    }

    fun stop() { h.post { running = false; gen++; h.removeCallbacks(tickRun); pauseAll() } }

    private fun pauseAll() { for (a in players.values) { if (a.playing) { runCatching { a.player.pause() }; a.playing = false }; a.posed = false } }

    private fun srcMs(c: Clip, t: Double): Long {
        val tl = (t - c.start).coerceIn(0.0, max(0.0, c.dur))
        val sd = c.m?.srcDur ?: 0.0
        return (min(sd, c.inn + tl * c.speed) * 1000).toLong()
    }

    private fun checkAudio(path: String): Boolean {
        val e = MediaExtractor()
        return try {
            e.setDataSource(path)
            var ok = false
            for (i in 0 until e.trackCount) if ((e.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) ok = true
            ok
        } catch (t: Throwable) { false } finally { runCatching { e.release() } }
    }

    private fun ensure(c: Clip): Ap? {
        val ex = players[c.id]; if (ex != null) return ex
        val m = c.m ?: return null
        val path = m.path ?: return null
        if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) return null
        if (!File(path).exists()) return null
        var ha = hasAudio[path]
        if (ha == null) { ha = checkAudio(path); hasAudio[path] = ha }
        if (!ha) return null
        val pl = ExoPlayer.Builder(ctx).setLooper(th.looper).build()
        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        pl.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))); pl.playWhenReady = false; pl.prepare()
        val ap = Ap(pl); players[c.id] = ap
        return ap
    }

    private fun tick() {
        if (!running) return
        val p = proj; val ck = clock
        val now = SystemClock.uptimeMillis()
        if (p != null && ck != null) {
            val t = ck.now()
            for (tr in p.tracks) for (c in tr.clips) {
                val m = c.m ?: continue
                if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) continue
                val active = t >= c.start && t < c.start + c.dur
                val soon = !active && c.start > t && c.start - t < 1.5
                if (!active && !soon) { val o = players[c.id]; if (o != null && o.playing) { o.player.pause(); o.playing = false; o.posed = false }; continue }
                val ap = ensure(c) ?: continue
                ap.touch = now
                val want = srcMs(c, t)
                if (soon) { if (!ap.posed) { ap.player.seekTo(want); ap.posed = true }; continue }
                val sp = c.speed.toFloat().coerceIn(.25f, 4f)
                if (!ap.playing) {
                    if (ap.speed != sp || ap.adj != 0) { ap.player.playbackParameters = PlaybackParameters(sp); ap.speed = sp; ap.adj = 0 }
                    if (abs(ap.player.currentPosition - want) > 30L) ap.player.seekTo(want)
                    ap.player.play(); ap.playing = true; ap.posed = false
                } else {
                    val dur = ap.player.duration
                    if (dur != C.TIME_UNSET && want >= dur - 60L) continue
                    val drift = ap.player.currentPosition - want
                    val ad = abs(drift)
                    if (ad > 180L) { ap.player.seekTo(want); ap.adj = 0; ap.player.playbackParameters = PlaybackParameters(sp) }
                    else {
                        val dir = if (drift > 0) -1 else 1
                        val adj = if (ad > 40L) dir * 2 else if (ad > 15L) dir else if (ad < 8L) 0 else ap.adj
                        if (adj != ap.adj || ap.speed != sp) { ap.adj = adj; ap.speed = sp; ap.player.playbackParameters = PlaybackParameters(sp * (1f + adj * 0.04f)) }
                    }
                }
            }
            if (now - lastPrune > 500L) { lastPrune = now; prune(p, now) }
        }
        h.postDelayed(tickRun, 20)
    }

    private fun prune(p: Project, now: Long) {
        val ids = HashSet<String>()
        for (tr in p.tracks) for (c in tr.clips) ids.add(c.id)
        val it = players.entries.iterator()
        while (it.hasNext()) {
            val en = it.next(); val a = en.value
            if (en.key !in ids || (!a.playing && now - a.touch > 6000L)) { runCatching { a.player.release() }; it.remove() }
        }
    }

    fun release() {
        h.post {
            running = false; gen++; h.removeCallbacks(tickRun)
            for (a in players.values) runCatching { a.player.release() }
            players.clear(); th.quitSafely()
        }
    }
}

/* ================= export ================= */

sealed interface ExportState {
    data object Idle : ExportState
    data class Run(val p: Float) : ExportState
    data class Done(val uri: String, val name: String) : ExportState
    data class Fail(val msg: String) : ExportState
}
object ExportBus { val state = MutableStateFlow<ExportState>(ExportState.Idle) }

fun friendly(e: Throwable): String {
    val m = e.message ?: ""
    return when {
        m.contains("ENOSPC", true) || m.contains("space", true) -> "Storage is full. Free up some space and try again."
        e is IOException -> "Could not write the video file."
        e is IllegalArgumentException || e is IllegalStateException || e is MediaCodec.CodecException -> "This device's encoder can't handle that size or frame rate. Try a lower resolution."
        else -> "Export failed: " + (m.ifBlank { e.javaClass.simpleName })
    }
}

suspend fun exportProject(ctx: Context, p: Project, res: Int, fps: Int, onProgress: (Float) -> Unit): Uri = withContext(Dispatchers.IO) {
    val (W, H) = pxDims(p.canvas.rw, p.canvas.rh, res)
    val total = ceil(p.dur() * fps).toInt().coerceAtLeast(1)
    val safe = p.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "video" }
    val cv = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, "$safe-${System.currentTimeMillis() / 1000}.mp4")
        put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/DinduySplice")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: throw IOException("Cannot create output file")
    var pfd: ParcelFileDescriptor? = null; var enc: MediaCodec? = null; var mux: MediaMuxer? = null; var surface: Surface? = null
    val frames = ExportFrames(max(W, H)); var ok = false; var muxStarted = false
    try {
        pfd = resolver.openFileDescriptor(uri, "w") ?: throw IOException("Cannot open output file")
        mux = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, (W.toLong() * H * fps * .08).toInt().coerceIn(2_000_000, 80_000_000))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); surface = enc.createInputSurface(); enc.start()
        val e = enc!!; val mx = mux!!
        coroutineScope {
            val drain = async(Dispatchers.IO) { // PTS ditimpa: n / fps (Canvas -> Surface memakai jam sistem)
                val info = MediaCodec.BufferInfo(); var track = -1; var n = 0L
                while (true) {
                    ensureActive()
                    val i = e.dequeueOutputBuffer(info, 10_000)
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mx.addTrack(e.outputFormat); mx.start(); muxStarted = true }
                    else if (i >= 0) {
                        val buf = e.getOutputBuffer(i)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxStarted) {
                            info.presentationTimeUs = n * 1_000_000L / fps; n++
                            buf.position(info.offset); buf.limit(info.offset + info.size); mx.writeSampleData(track, buf, info)
                        }
                        val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        e.releaseOutputBuffer(i, false); if (eos) break
                    }
                }
            }
            val painter = Painter(); val sx = W.toFloat() / p.canvas.w; val sy = H.toFloat() / p.canvas.h; val s = surface!!
            for (f in 0 until total) {
                ensureActive(); if (drain.isCompleted) drain.await()
                val canvas = s.lockHardwareCanvas()
                try { canvas.save(); canvas.scale(sx, sy); painter.draw(canvas, p, f.toDouble() / fps, frames); canvas.restore() } finally { s.unlockCanvasAndPost(canvas) }
                onProgress((f + 1f) / total)
            }
            e.signalEndOfInputStream(); drain.await()
        }
        mux!!.stop(); ok = true
    } finally {
        runCatching { enc?.stop() }; runCatching { enc?.release() }; runCatching { surface?.release() }
        runCatching { mux?.release() }; runCatching { pfd?.close() }; frames.close()
        if (ok) resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) else runCatching { resolver.delete(uri, null, null) }
    }
    uri
}

class ExportWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private fun notif(text: String, pct: Int, ongoing: Boolean = true, openUri: Uri? = null): Notification {
        val b = NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Dinduy Splice").setContentText(text)
            .setOngoing(ongoing).setOnlyAlertOnce(true).setProgress(if (ongoing) 100 else 0, pct, false)
        if (ongoing) b.addAction(android.R.drawable.ic_delete, "Cancel", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
        if (openUri != null) b.setContentIntent(PendingIntent.getActivity(applicationContext, 0, Intent(Intent.ACTION_VIEW).setDataAndType(openUri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PendingIntent.FLAG_IMMUTABLE))
        return b.build()
    }
    override suspend fun getForegroundInfo() = ForegroundInfo(NOTIF_ID, notif("Exporting…", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    override suspend fun doWork(): Result {
        val repo = (applicationContext as App).repo
        val p = repo.load(inputData.getString("id") ?: return Result.failure()) ?: return Result.failure()
        val res = inputData.getInt("res", 1080); val fps = inputData.getInt("fps", 30)
        runCatching { setForeground(getForegroundInfo()) }
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        val wl = applicationContext.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dinduy:export").apply { acquire(60 * 60_000L) }
        ExportBus.state.value = ExportState.Run(0f); var lastPct = -1
        return try {
            val uri = exportProject(applicationContext, p, res, fps) { pr ->
                ExportBus.state.value = ExportState.Run(pr)
                val pc = (pr * 100).toInt(); if (pc != lastPct && pc % 2 == 0) { lastPct = pc; nm.notify(NOTIF_ID, notif("Exporting… $pc%", pc)) }
            }
            ExportBus.state.value = ExportState.Done(uri.toString(), p.name)
            nm.notify(NOTIF_ID + 1, notif("Export finished", 100, false, uri)); Result.success()
        } catch (e: CancellationException) {
            ExportBus.state.value = ExportState.Idle; throw e
        } catch (e: Throwable) {
            ExportBus.state.value = ExportState.Fail(friendly(e)); Result.failure()
        } finally { if (wl.isHeld) wl.release() }
    }

    companion object {
        const val CHANNEL = "export"; const val NOTIF_ID = 4201
        fun ensureChannel(ctx: Context) { ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Export", NotificationManager.IMPORTANCE_LOW)) }
        fun start(ctx: Context, projectId: String, res: Int, fps: Int) {
            ExportBus.state.value = ExportState.Run(0f)
            WorkManager.getInstance(ctx).enqueueUniqueWork("export", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ExportWorker>().setInputData(workDataOf("id" to projectId, "res" to res, "fps" to fps))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build())
        }
        fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork("export"); ExportBus.state.value = ExportState.Idle }
    }
}


