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
            val tl = (t - c.start).coerceIn(0.0, c.dur); val pr = propsAt(c, tl)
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
        when (l.c.type) {
            "media" -> drawMedia(cv, l, bw, bh, fp, thumb)
            "text" -> drawText(cv, l, bw, bh)
            else -> drawShape(cv, l)
        }
        if (l.o < .999) cv.restore()
        cv.restore()
    }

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

/* ================= audio preview (ExoPlayer, stabil) ================= */

class AudioSync(private val ctx: Context) {
    private val players = HashMap<String, ExoPlayer>()
    fun update(layers: List<Layer>, playing: Boolean) {
        if (!playing) { players.values.forEach { runCatching { it.pause() } }; return }
        val active = layers.filter { l -> val m = l.c.m; m != null && (m.kind == "video" || m.kind == "audio") && m.path != null && File(m.path).exists() }.associateBy { it.c.id }
        players.keys.filter { it !in active }.forEach { players.remove(it)?.release() }
        for ((id, l) in active) {
            val pl = players.getOrPut(id) {
                ExoPlayer.Builder(ctx).build().apply {
                    trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                    setMediaItem(MediaItem.fromUri(Uri.fromFile(File(l.c.m!!.path!!)))); prepare()
                }
            }
            pl.playbackParameters = PlaybackParameters(l.c.speed.toFloat().coerceIn(.25f, 4f))
            val want = (l.srcT * 1000).toLong()
            if (abs(pl.currentPosition - want) > 350) pl.seekTo(want)
            if (!pl.isPlaying) pl.play()
        }
    }
    fun release() { players.values.forEach { runCatching { it.release() } }; players.clear() }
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


