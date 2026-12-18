package id.dinduy.splice

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* =====================================================================================
 * EngineProxy.kt — probe media + proxy video (H.264 all-intra 720) + audio proxy (PCM).
 * Jalan di thread latar berprioritas rendah, jeda otomatis saat play/export/panas,
 * retry dengan backoff, progres nyata, cache LRU.
 * ===================================================================================== */

internal class RetryLater(msg: String) : Exception(msg)
internal class Revoked : Exception("revoked")

class MediaProbe(
    val path: String, val w: Int, val h: Int, val rot: Int, val mime: String, val fps: Float,
    val tenBit: Boolean, val hdr: Boolean, val gopUs: Long, val vfr: Boolean, val durUs: Long, val hasAudio: Boolean, val hasVideo: Boolean,
) {
    val dispW: Int get() = if (rot == 90 || rot == 270) h else w
    val dispH: Int get() = if (rot == 90 || rot == 270) w else h
    val longSide: Int get() = max(dispW, dispH)

    fun reasons(): List<String> {
        if (!hasVideo) return emptyList()
        val r = ArrayList<String>()
        if (longSide > 1080) r.add("resolution ${dispW}x$dispH")
        if (fps > 30.5f) r.add("${fps.roundToInt()} fps")
        if (mimeKey(mime) != "avc") r.add(mimeKey(mime).uppercase())
        if (tenBit || hdr) r.add(if (hdr) "HDR" else "10-bit")
        if (gopUs > 1_050_000L) r.add("keyframes every ${gopUs / 1000} ms")
        if (vfr) r.add("variable frame rate")
        return r
    }
    val heavy: Boolean get() = reasons().isNotEmpty()

    fun serialize(): String = listOf("v1", w, h, rot, mime, fps, tenBit, hdr, gopUs, vfr, durUs, hasAudio, hasVideo).joinToString("|")

    companion object {
        fun parse(path: String, s: String): MediaProbe? = try {
            val p = s.trim().split("|")
            if (p.size < 13 || p[0] != "v1") null
            else MediaProbe(path, p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4], p[5].toFloat(), p[6].toBoolean(), p[7].toBoolean(),
                p[8].toLong(), p[9].toBoolean(), p[10].toLong(), p[11].toBoolean(), p[12].toBoolean())
        } catch (e: Throwable) { null }

        fun read(path: String): MediaProbe {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(path)
                var vi = -1; var vf: MediaFormat? = null; var hasA = false
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i); val m = f.getString(MediaFormat.KEY_MIME) ?: ""
                    if (m.startsWith("video/") && vi < 0) { vi = i; vf = f } else if (m.startsWith("audio/")) hasA = true
                }
                if (vi < 0 || vf == null) return MediaProbe(path, 0, 0, 0, "", 0f, false, false, 0L, false, 0L, hasA, false)
                val vfm: MediaFormat = vf
                val mime = vfm.getString(MediaFormat.KEY_MIME) ?: "video/avc"; val key = mimeKey(mime)
                val w = vfm.getInteger(MediaFormat.KEY_WIDTH); val h = vfm.getInteger(MediaFormat.KEY_HEIGHT)
                val rot = if (vfm.containsKey(MediaFormat.KEY_ROTATION)) ((vfm.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
                val prof = if (vfm.containsKey(MediaFormat.KEY_PROFILE)) vfm.getInteger(MediaFormat.KEY_PROFILE) else -1
                val tr = if (vfm.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) vfm.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else -1
                val hdr = tr == MediaFormat.COLOR_TRANSFER_ST2084 || tr == MediaFormat.COLOR_TRANSFER_HLG
                val ten = when (key) {
                    "hevc", "av1" -> prof == 2 || prof >= 0x1000
                    "avc" -> prof == 0x10 || prof == 0x20 || prof == 0x40
                    "vp9" -> prof == 4 || prof == 8 || prof >= 0x1000
                    else -> false
                }
                val durUs = if (vfm.containsKey(MediaFormat.KEY_DURATION)) vfm.getLong(MediaFormat.KEY_DURATION) else 0L
                ex.selectTrack(vi)
                val times = LongArray(10000); var n = 0
                var lastSync = -1L; var maxGap = 0L
                while (n < times.size) {
                    val t = ex.sampleTime; if (t < 0) break
                    if (t > 120_000_000L) break
                    if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) { if (lastSync >= 0) maxGap = max(maxGap, t - lastSync); lastSync = t }
                    times[n++] = t
                    if (!ex.advance()) break
                }
                var vfr = false; var measured = 0f
                if (n > 12) {
                    java.util.Arrays.sort(times, 0, n)
                    val d = LongArray(n - 1) { times[it + 1] - times[it] }
                    val sorted = d.copyOf(); sorted.sort()
                    val med = sorted[sorted.size / 2]
                    if (med > 0) {
                        measured = 1_000_000f / med
                        var dev = 0; for (x in d) if (abs2(x - med) > med * 0.35) dev++
                        vfr = dev > d.size / 20
                    }
                }
                val nominal = runCatching { vfm.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrNull()
                    ?: runCatching { vfm.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrNull() ?: 0f
                val fps = if (nominal in 1f..240f) nominal else if (measured in 1f..240f) measured else 30f
                return MediaProbe(path, w, h, rot, mime, fps, ten, hdr, maxGap, vfr, durUs, hasA, true)
            } finally { runCatching { ex.release() } }
        }
        private fun abs2(x: Long): Long = if (x < 0) -x else x
    }
}

/** Kebutuhan optimasi untuk sebuah proyek (hasil [ProxyStore.pendingFor]). */
class ProxyNeed(val videoPaths: List<String>, val audioPaths: List<String>, val reasons: Map<String, String>) {
    val empty: Boolean get() = videoPaths.isEmpty() && audioPaths.isEmpty()
    val all: List<String> get() = (videoPaths + audioPaths).distinct()
}

/* ---------- penulis proxy (muxer) + gambar GL proxy (dipindahkan dari Engine lama) ---------- */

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
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex); GLES20.glUniform1i(prog.tex, 0); GLES20.glUniform1i(prog.maskTex, 1)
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
    enum class VSt { NONE, QUEUED, BUILDING, READY, SKIP, FAILED }
    enum class ASt { NONE, QUEUED, BUILDING, READY, ABSENT, FAILED }
    enum class FSt { NONE, BUILDING, READY }

    class Info(
        val path: String, val name: String, val v: VSt, val a: ASt, val progress: Float, val etaMs: Long,
        val msg: String, val attempts: Int, val heavy: Boolean, val reasons: String,
        /** frame timeline (filmstrip) direncanakan untuk media ini? */ val fPlanned: Boolean = false,
        /** frame timeline sedang dibangun? */ val fBuilding: Boolean = false,
        /** frame timeline sudah siap (atau tidak diperlukan)? */ val fReady: Boolean = true,
    ) {
        val allDone: Boolean get() = v == VSt.READY && (a == ASt.READY || a == ASt.ABSENT) && fReady
    }

    private class Rec(val path: String, val key: String) {
        @Volatile var v = VSt.NONE
        @Volatile var a = ASt.NONE
        @Volatile var progress = 0f
        @Volatile var startedAt = 0L
        @Volatile var msg = ""
        @Volatile var attempts = 0
        @Volatile var retryAt = 0L
        @Volatile var boost = false
        @Volatile var force = false
        @Volatile var abort = false
        @Volatile var queued = false
        @Volatile var proxyPath: String? = null
        @Volatile var pcmPath: String? = null
        @Volatile var heavy = false
        @Volatile var reasons = ""
        @Volatile var lastUse = SystemClock.elapsedRealtime()
        @Volatile var probed = false
        @Volatile var fr = FSt.NONE
        @Volatile var fProg = 0f
        @Volatile var fPlanned = false
        val audioLock = Any()
    }

    @Volatile private var dir: File? = null
    private val recs = ConcurrentHashMap<String, Rec>()
    private val probes = ConcurrentHashMap<String, MediaProbe>()
    private val queue = ArrayList<Rec>()
    private val wake = LinkedBlockingQueue<Int>()
    private val pinned = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    val tick = MutableStateFlow(0L)
    private var lastPub = 0L
    private val worker: Thread by lazy {
        Thread({ loop() }, "SpliceProxy").also { it.isDaemon = true; it.start() }
    }
    private val cbThread: HandlerThread by lazy { HandlerThread("SpliceProxyCb", android.os.Process.THREAD_PRIORITY_BACKGROUND).also { it.start() } }

    private fun dirOf(ctx: Context): File {
        val d = dir; if (d != null) return d
        val nd = File(ctx.applicationContext.filesDir, "proxy"); nd.mkdirs(); dir = nd; return nd
    }
    private fun key(f: File): String = f.nameWithoutExtension + "_" + f.length()
    fun init(ctx: Context) { dirOf(ctx); Perf.init(ctx); FilmStrip.init(ctx) }

    private fun publish(force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (force || now - lastPub > 150L) { lastPub = now; tick.value = tick.value + 1 }
    }
    fun addReadyListener(l: (String) -> Unit) { listeners.add(l) }
    fun removeReadyListener(l: (String) -> Unit) { listeners.remove(l) }
    private fun notifyReady(path: String) { for (l in listeners) try { l(path) } catch (e: Throwable) { } }

    /** Path proxy video jika sudah siap, selain itu null (preview memakai file asli). Tanpa IO. */
    fun lookup(path: String): String? {
        val r = recs[path] ?: return null
        if (r.v != VSt.READY) return null
        r.lastUse = SystemClock.elapsedRealtime()
        return r.proxyPath
    }

    /** Path PCM audio proxy jika siap. Tanpa IO. */
    fun audioPath(path: String): String? {
        val r = recs[path] ?: return null
        return if (r.a == ASt.READY) r.pcmPath else null
    }

    /** Status audio proxy (untuk gelombang: ABSENT = file tak punya suara). */
    fun audioState(path: String): ASt = recs[path]?.a ?: ASt.NONE

    fun status(path: String): String {
        val r = recs[path] ?: return if (File(path).exists()) "none" else "missing"
        return when (r.v) {
            VSt.READY -> "ready"; VSt.SKIP -> "skip"; VSt.FAILED -> "failed"
            VSt.BUILDING -> "building"; VSt.QUEUED -> "queued"; VSt.NONE -> "none"
        }
    }

    fun summary(): String {
        var b = 0; var f = 0; var q = 0
        for (r in recs.values) { if (r.v == VSt.BUILDING || r.a == ASt.BUILDING) b++ else if (r.queued) q++; if (r.v == VSt.FAILED || r.a == ASt.FAILED) f++ }
        return "building=$b queued=$q failed=$f"
    }

    fun infoOf(path: String): Info? {
        val r = recs[path] ?: return null
        val now = SystemClock.elapsedRealtime()
        val fBuilding = r.fr == FSt.BUILDING
        // progres gabungan: audio / proxy video memakai 80% pertama, frame timeline 20% terakhir (tidak pernah mundur)
        val prog = if (!r.fPlanned) r.progress else if (r.fr == FSt.READY) 1f else if (fBuilding) .8f + .2f * r.fProg else r.progress * .8f
        val busy = r.v == VSt.BUILDING || r.a == ASt.BUILDING || fBuilding
        val eta = if (busy && prog > 0.03f && r.startedAt > 0) ((now - r.startedAt) * (1f - prog) / prog).toLong() else -1L
        return Info(path, File(path).name, r.v, r.a, prog, eta, r.msg, r.attempts, r.heavy, r.reasons, r.fPlanned, fBuilding, !r.fPlanned || r.fr == FSt.READY)
    }

    fun describe(): List<String> {
        val out = ArrayList<String>()
        for (r in recs.values) {
            out.add("${File(r.path).name}: video=${r.v} audio=${r.a} ${(r.progress * 100).toInt()}% attempts=${r.attempts} ${if (r.heavy) "heavy[" + r.reasons + "]" else ""} ${r.msg}")
        }
        if (out.isEmpty()) out.add("(no media tracked)")
        return out
    }

    /** Probe yang sudah ada di memori (tanpa IO), aman dipanggil dari thread GL. */
    fun cachedProbe(path: String): MediaProbe? = probes[path]

    fun probeOf(path: String): MediaProbe? {
        probes[path]?.let { return it }
        val d = dir
        val f = File(path)
        if (d != null && f.exists()) {
            val pf = File(d, key(f) + ".probe")
            if (pf.exists()) MediaProbe.parse(path, runCatching { pf.readText() }.getOrDefault(""))?.let { probes[path] = it; return it }
        }
        if (!f.exists()) return null
        return try {
            val p = MediaProbe.read(path); probes[path] = p
            if (d != null) runCatching { File(d, key(f) + ".probe").writeText(p.serialize()) }
            p
        } catch (e: Throwable) { Diag.warn("probe gagal ${f.name}", e); null }
    }

    private fun refreshFromDisk(r: Rec, d: File) {
        val mp4 = File(d, r.key + ".mp4"); val skip = File(d, r.key + ".skip")
        val pcm = File(d, r.key + ".pcm"); val noA = File(d, r.key + ".noaudio")
        if (mp4.exists() && mp4.length() > 0L) { r.v = VSt.READY; r.proxyPath = mp4.path }
        else if (skip.exists() && !r.force) r.v = VSt.SKIP
        if (pcm.exists() && pcm.length() > 0L) { r.a = ASt.READY; r.pcmPath = pcm.path }
        else if (noA.exists()) r.a = ASt.ABSENT
        if (FilmStrip.isDone(r.path)) r.fr = FSt.READY
    }

    /** Idempoten: pastikan media ini dioptimalkan di latar. */
    fun request(ctx: Context, path: String) { enqueue(ctx, path, false) }

    /** Naikkan prioritas (dipakai gerbang "Optimizing media"): jalan walau sedang play/panas ringan. */
    fun boost(ctx: Context, paths: Collection<String>) { for (p in paths) enqueue(ctx, p, true) }

    /** Paksa proxy video untuk media yang tidak 'berat' sendiri tapi bebannya gabungan terlalu besar. */
    private fun requireProxy(ctx: Context, path: String) {
        val d = dirOf(ctx); val f = File(path); if (!f.exists()) return
        val r = recs.getOrPut(path) { Rec(path, key(f)) }
        if (r.v == VSt.READY || r.force) return
        r.force = true
        File(d, r.key + ".skip").delete()
        if (r.v == VSt.SKIP) r.v = VSt.NONE
        enqueue(ctx, path, true)
    }

    /** Reverse: mundur frame demi frame butuh salinan all-intra (tiap frame = keyframe). Paksa proxy untuk media ini. */
    fun needSeekable(ctx: Context, path: String) { requireProxy(ctx, path) }

    private fun enqueue(ctx: Context, path: String, boost: Boolean) {
        val f = File(path); if (!f.exists() || f.length() == 0L) return
        val d = dirOf(ctx)
        val r = recs.getOrPut(path) { Rec(path, key(f)) }
        synchronized(queue) {
            if (boost) r.boost = true
            if (r.v == VSt.NONE && r.a == ASt.NONE) refreshFromDisk(r, d)
            val vDone = r.v == VSt.READY || r.v == VSt.SKIP
            val aDone = r.a == ASt.READY || r.a == ASt.ABSENT
            val fDone = r.fr == FSt.READY || probes[path]?.hasVideo == false
            if (vDone && aDone && fDone && !(r.force && r.v != VSt.READY)) return
            if (r.queued || r.v == VSt.BUILDING || r.a == ASt.BUILDING) return
            r.queued = true
            if (r.v == VSt.NONE || r.v == VSt.FAILED) r.v = VSt.QUEUED
            if (r.a == ASt.NONE || r.a == ASt.FAILED) r.a = ASt.QUEUED
            queue.add(r)
        }
        worker; wake.offer(1); publish(true)
    }

    fun pin(paths: Collection<String>) { pinned.clear(); pinned.addAll(paths) }

    /** Hapus semua artefak proxy sebuah media (dipanggil saat aset dihapus). */
    fun remove(ctx: Context, path: String) {
        val d = dirOf(ctx)
        val r = recs.remove(path); probes.remove(path)
        if (r != null) { r.abort = true; synchronized(queue) { queue.remove(r) } }
        val k = r?.key ?: runCatching { key(File(path)) }.getOrNull() ?: return
        for (ext in arrayOf("mp4", "skip", "pcm", "noaudio", "probe", "tmp", "pcm.tmp")) File(d, "$k.$ext").delete()
        FilmStrip.removeDisk(path)
        publish(true)
    }

    /** Ulangi proxy yang gagal sekarang juga. */
    fun retryNow(ctx: Context, path: String) { recs[path]?.let { it.retryAt = 0L }; enqueue(ctx, path, true) }

    /**
     * Hitung media yang harus dioptimalkan sebelum preview 'mulus'. BLOK (IO ringan): panggil di thread latar.
     * Berat = salah satu kriteria MediaProbe.heavy, ATAU beban decode gabungan layer yang bertumpuk melebihi kapasitas.
     */
    fun pendingFor(ctx: Context, p: Project): ProxyNeed {
        class Item(val c: Clip, val path: String, val pr: MediaProbe?)
        val items = ArrayList<Item>()
        for (c in p.leafClips()) {
            val m = c.m ?: continue
            if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) continue
            val path = m.path ?: continue
            if (!File(path).exists()) continue
            items.add(Item(c, path, if (m.kind == "video") probeOf(path) else null))
        }
        val reasons = LinkedHashMap<String, String>()
        val vids = LinkedHashSet<String>(); val auds = LinkedHashSet<String>()
        for (it in items) {
            request(ctx, it.path)
            val pr = it.pr
            if (it.c.m?.kind == "video" && pr != null && pr.heavy) { vids.add(it.path); reasons[it.path] = pr.reasons().joinToString(", ") }
            // klip mundur (reverse) butuh proxy all-intra supaya preview bisa mencari tiap frame
            else if (it.c.m?.kind == "video" && pr != null && pr.hasVideo && it.c.isReversed && lookup(it.path) == null) {
                if (vids.add(it.path)) reasons[it.path] = "reverse playback needs a seekable copy"
                requireProxy(ctx, it.path)
            }
        }
        // beban gabungan: sapuan waktu atas klip video
        val vclips = items.filter { it.c.m?.kind == "video" && it.pr != null && it.pr.hasVideo }
        if (vclips.size > 1) {
            val cap = DeviceCaps.decodeUnits
            val edges = ArrayList<Double>()
            for (it in vclips) { edges.add(it.c.start); edges.add(it.c.start + it.c.dur) }
            edges.sort()
            for (i in 0 until edges.size - 1) {
                val a = edges[i]; val b = edges[i + 1]; if (b - a < 0.05) continue
                val mid = (a + b) / 2
                val act = vclips.filter { mid >= it.c.start && mid < it.c.start + it.c.dur }
                if (act.size < 2) continue
                var load = 0.0
                for (x in act) { val pr = x.pr!!; load += if (lookup(x.path) != null) loadUnits(1280, 720, 30.0) else loadUnits(pr.dispW, pr.dispH, pr.fps.toDouble()) }
                if (load > cap) for (x in act) { if (lookup(x.path) == null && vids.add(x.path)) { reasons[x.path] = "${act.size} layers decoded together exceed this device's limit"; requireProxy(ctx, x.path) } }
            }
        }
        // hanya yang belum siap
        val needV = vids.filter { val r = recs[it]; r == null || r.v != VSt.READY || r.fr != FSt.READY }
        for (it in items) {
            val r = recs[it.path]
            if (r != null && r.a != ASt.READY && r.a != ASt.ABSENT) auds.add(it.path)
        }
        val need = ProxyNeed(needV, auds.toList(), reasons)
        if (!need.empty) boost(ctx, need.all)
        return need
    }

    /* ---------------- worker ---------------- */

    private fun nextJob(): Rec? = synchronized(queue) {
        val now = SystemClock.elapsedRealtime()
        var best: Rec? = null
        for (r in queue) {
            if (r.retryAt > now) continue
            val b = best
            if (b == null || (r.boost && !b.boost)) best = r
        }
        if (best != null) queue.remove(best)
        best
    }

    private fun loop() {
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) } catch (e: Throwable) { }
        while (true) {
            val r = nextJob()
            if (r == null) { wake.poll(500, TimeUnit.MILLISECONDS); continue }
            val d = dir ?: continue
            // Pekerjaan yang ditunggu pengguna (gerbang "Optimizing media", boost) jalan di prioritas normal; kelompok BACKGROUND dijatah CPU sangat kecil
            // (sering terkurung di inti kecil), padahal thread inilah yang menyuapi decoder, menggambar GL, dan mengisi encoder.
            try { android.os.Process.setThreadPriority(if (r.boost) android.os.Process.THREAD_PRIORITY_FOREGROUND else android.os.Process.THREAD_PRIORITY_BACKGROUND) } catch (e: Throwable) { }
            // jeda: bukan boost -> tunggu sampai play/export/panas selesai
            var waited = false
            while (Perf.backgroundPaused() && !r.boost && !r.abort) { waited = true; if (r.msg != "Paused while playing, exporting or hot") { r.msg = "Paused while playing, exporting or hot"; publish() }; Thread.sleep(250) }
            if (waited) r.msg = ""
            r.abort = false
            try {
                process(r, d)
                r.attempts = 0; r.msg = ""
            } catch (e: RetryLater) {
                r.msg = e.message ?: "Waiting"; r.retryAt = SystemClock.elapsedRealtime() + 1500L
                Diag.log("proxy ${File(r.path).name}: ${r.msg}, coba lagi")
                requeue(r)
            } catch (e: Revoked) {
                r.msg = "Interrupted, will resume"; r.retryAt = SystemClock.elapsedRealtime() + 1000L
                Diag.log("proxy ${File(r.path).name}: dicabut oleh budget, ulang")
                requeue(r)
            } catch (e: Throwable) {
                r.attempts++
                val back = min(600_000L, 5_000L shl min(10, r.attempts - 1))
                r.retryAt = SystemClock.elapsedRealtime() + back
                r.msg = (e.message ?: e.javaClass.simpleName) + " (retry in ${back / 1000}s)"
                if (r.v == VSt.BUILDING || r.v == VSt.QUEUED) r.v = VSt.FAILED
                if (r.a == ASt.BUILDING || r.a == ASt.QUEUED) r.a = ASt.FAILED
                Diag.warn("proxy ${File(r.path).name} gagal #${r.attempts}", e)
                File(d, r.key + ".tmp").delete(); File(d, r.key + ".pcm.tmp").delete()
                synchronized(queue) { r.queued = true; queue.add(r) } // tetap di antrean; dipilih lagi setelah retryAt
            } finally {
                r.startedAt = 0L
                publish(true)
            }
            trim(d)
        }
    }

    private fun requeue(r: Rec) {
        if (r.v == VSt.BUILDING) r.v = VSt.QUEUED
        if (r.a == ASt.BUILDING) r.a = ASt.QUEUED
        r.progress = 0f
        synchronized(queue) { r.queued = true; queue.add(r) }
    }

    private fun checkpoint(r: Rec) {
        while (true) {
            if (r.abort) throw Revoked()
            if (!(Perf.backgroundPaused() && !r.boost)) return
            Thread.sleep(120)
        }
    }

    private fun process(r: Rec, d: File) {
        synchronized(queue) { r.queued = false }
        val src = File(r.path)
        if (!src.exists()) { r.v = VSt.NONE; r.a = ASt.NONE; r.msg = "Source file missing"; return }
        val pr = probeOf(r.path) ?: throw IOException("Cannot read this media file")
        r.heavy = pr.heavy || r.force
        r.reasons = if (pr.heavy) pr.reasons().joinToString(", ") else if (r.force) "combined load" else ""
        r.fPlanned = pr.hasVideo && r.fr != FSt.READY && !FilmStrip.isDone(r.path)   // dipasang SEBELUM audio/video supaya progres gabungan tidak mundur
        r.startedAt = SystemClock.elapsedRealtime(); r.progress = 0f
        val doAudio = r.a != ASt.READY && r.a != ASt.ABSENT
        val doVideo = pr.hasVideo && r.heavy && r.v != VSt.READY
        val audioW = if (doVideo) 0.12f else 1f
        if (doAudio) {
            buildAudioLocked(r, d, src, audioW, CodecBudget.Owner.PROXY) { checkpoint(r) }
            r.progress = audioW; publish(true)
        }
        if (!pr.hasVideo) { r.v = VSt.SKIP; return }
        if (!r.heavy) { File(d, r.key + ".skip").createNewFile(); r.v = VSt.SKIP; buildFrames(r, pr); return }
        if (doVideo) {
            r.v = VSt.BUILDING; r.msg = "Building preview proxy"; publish(true)
            val res = buildVideo(r, src, d, pr, if (doAudio) audioW else 0f)
            Diag.log("proxy ${src.name}: $res")
            r.v = VSt.READY; r.progress = 1f
            notifyReady(r.path)
        }
        buildFrames(r, pr)
    }

    /** Frame timeline (filmstrip) ke disk: satu fase lagi di job yang sama, progresnya ikut tampil di layar "Optimizing media". */
    private fun buildFrames(r: Rec, pr: MediaProbe) {
        if (r.fr == FSt.READY) return
        if (FilmStrip.isDone(r.path)) { r.fr = FSt.READY; return }
        r.fr = FSt.BUILDING; r.fProg = 0f; r.fPlanned = true
        if (r.startedAt == 0L) r.startedAt = SystemClock.elapsedRealtime()
        r.msg = "Building timeline frames"; publish(true)
        try {
            FilmStrip.prefetch(r.path, pr.dispW, pr.dispH, pr.durUs / 1e6, { f -> r.fProg = f; publish() }) { checkpoint(r) }
        } catch (e: RetryLater) { r.fr = FSt.NONE; throw e
        } catch (e: Revoked) { r.fr = FSt.NONE; throw e
        } catch (e: Throwable) { Diag.warn("frame timeline gagal ${File(r.path).name}", e) }   // tidak fatal: tile tetap diambil on-demand
        r.fr = FSt.READY; r.fProg = 1f; r.msg = ""
        FilmStrip.version.intValue++; publish(true)
    }

    /** Bangun audio proxy (sekali, aman dari dua thread: worker proxy dan export). */
    private fun buildAudioLocked(r: Rec, d: File, src: File, w: Float, owner: CodecBudget.Owner, check: () -> Unit) {
        synchronized(r.audioLock) {
            if (r.a == ASt.READY || r.a == ASt.ABSENT) return
            r.a = ASt.BUILDING; r.msg = "Extracting audio"; publish(true)
            val tmp = File(d, r.key + ".pcm.tmp"); val dst = File(d, r.key + ".pcm")
            val frames = try {
                AudioProxyBuilder.build(src, tmp, owner, check) { f -> r.progress = f * w; publish() }
            } catch (e: Throwable) { if (r.a == ASt.BUILDING) r.a = ASt.QUEUED; throw e }
            if (frames <= 0L) { tmp.delete(); File(d, r.key + ".noaudio").createNewFile(); r.a = ASt.ABSENT }
            else {
                dst.delete()
                if (!tmp.renameTo(dst)) { r.a = ASt.FAILED; throw IOException("Could not store audio proxy") }
                r.pcmPath = dst.path; r.a = ASt.READY
            }
            Diag.log("proxy ${src.name}: audio ${r.a} $frames frame")
        }
    }

    /** Dipakai export: pastikan audio proxy ada (blokir). true bila ada audio yang siap. */
    fun ensureAudioBlocking(ctx: Context, path: String, check: () -> Unit, progress: (Float) -> Unit): Boolean {
        val f = File(path); if (!f.exists()) return false
        val d = dirOf(ctx)
        val r = recs.getOrPut(path) { Rec(path, key(f)) }
        if (r.a == ASt.NONE || r.a == ASt.FAILED || r.a == ASt.QUEUED) { synchronized(queue) { if (r.v == VSt.NONE && r.a == ASt.NONE) refreshFromDisk(r, d) } }
        if (r.a != ASt.READY && r.a != ASt.ABSENT) buildAudioLocked(r, d, f, 1f, CodecBudget.Owner.EXPORT, check)
        progress(1f)
        publish(true)
        return r.a == ASt.READY
    }

    private fun trim(d: File) {
        try {
            val files = d.listFiles() ?: return
            var total = 0L; for (f in files) if (f.name.endsWith(".mp4") || f.name.endsWith(".pcm")) total += f.length()
            val limit = min(4_000_000_000L, max(600_000_000L, d.usableSpace / 6))
            if (total <= limit) return
            val keep = HashSet<String>()
            for (p in pinned) recs[p]?.let { keep.add(it.key) }
            for (r in recs.values) if (r.v == VSt.BUILDING || r.a == ASt.BUILDING) keep.add(r.key)
            val cand = files.filter { (it.name.endsWith(".mp4") || it.name.endsWith(".pcm")) && it.name.substringBefore('.') !in keep }
            val byKey = cand.groupBy { it.name.substringBefore('.') }
            val order = byKey.entries.sortedBy { e ->
                val rr = recs.values.firstOrNull { it.key == e.key }
                rr?.lastUse ?: e.value.maxOf { it.lastModified() }
            }
            for (e in order) {
                if (total <= limit) break
                for (f in e.value) { total -= f.length(); f.delete() }
                File(d, e.key + ".skip").delete(); File(d, e.key + ".noaudio").delete()
                val rr = recs.values.firstOrNull { it.key == e.key }
                if (rr != null) { rr.v = VSt.NONE; rr.a = ASt.NONE; rr.proxyPath = null; rr.pcmPath = null }
                Diag.log("proxy LRU: hapus ${e.key}")
            }
            publish(true)
        } catch (e: Throwable) { Diag.warn("trim proxy gagal", e) }
    }

    /* ---------------- proxy video ---------------- */

    private fun buildVideo(r: Rec, src: File, d: File, pr: MediaProbe, base: Float): String {
        val ext = MediaExtractor()
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var mux: MediaMuxer? = null
        var st: SurfaceTexture? = null; var decSurf: Surface? = null; var core: EglCore? = null; var win: EGLSurface? = null
        var prog: GlProg? = null; var quad: GlQuad? = null
        var dLease: CodecBudget.Lease? = null; var eLease: CodecBudget.Lease? = null
        val tmp = File(d, r.key + ".tmp"); var done = false
        try {
            ext.setDataSource(src.path)
            var ti = -1; var fm: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val f = ext.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { ti = i; fm = f; break }
            }
            val fmt: MediaFormat = fm ?: throw IOException("no video track")
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: throw IOException("no mime")
            val dw = pr.dispW; val dh = pr.dispH
            ext.selectTrack(ti)
            val durUs = if (pr.durUs > 0) pr.durUs else 1L
            val fps = pr.fps.coerceIn(15f, 60f)
            val tickUs = 1_000_000.0 / fps
            val sc = min(1.0, LONG_SIDE.toDouble() / max(dw, dh))
            val ow = max(2, ((dw * sc).roundToInt() / 2) * 2); val oh = max(2, ((dh * sc).roundToInt() / 2) * 2)
            val bitrate = (ow.toLong() * oh * fps * 0.35).toLong().coerceIn(5_000_000L, 30_000_000L)
            val est = bitrate / 8 * (durUs / 1_000_000L)
            if (d.usableSpace < est * 13 / 10 + 50_000_000L) throw IOException("Not enough storage for the preview proxy (needs about ${est / 1_000_000} MB)")

            dLease = CodecBudget.acquire(CodecBudget.Owner.PROXY, CodecBudget.Kind.DEC, mime, dw.toLong() * dh, "proxy-dec") { r.abort = true }
                ?: throw RetryLater("Waiting for a free video decoder")
            eLease = CodecBudget.acquire(CodecBudget.Owner.PROXY, CodecBudget.Kind.ENC, "video/avc", ow.toLong() * oh, "proxy-enc") { r.abort = true }
                ?: throw RetryLater("Waiting for a free video encoder")

            val ef = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, ow, oh)
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            ef.setInteger(MediaFormat.KEY_BIT_RATE, bitrate.toInt()); ef.setInteger(MediaFormat.KEY_FRAME_RATE, fps.roundToInt())
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            ef.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            // non-realtime: encoder berjalan secepat mungkin; ditolak -> konfigurasi lama persis
            var e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = e
            try {
                val ef2 = MediaFormat(ef)
                ef2.setInteger(MediaFormat.KEY_PRIORITY, 1); ef2.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
                e.configure(ef2, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (t: Throwable) {
                runCatching { e.release() }
                e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC); enc = e
                e.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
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
            // listener di thread latar sendiri (bukan main looper)
            s0.setOnFrameAvailableListener(SurfaceTexture.OnFrameAvailableListener { sem.release() }, Handler(cbThread.looper))
            val gl = ProxyGl(c0, ws, pg, qd, ids[0], s0, ow, oh)
            val dc = openDecoder(mime, fmt, sf, fast = true); dec = dc
            ext.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val dInfo = MediaCodec.BufferInfo()
            var inEos = false; var decEos = false; var ended = false
            var outN = 0L; var have = false; var lastPts = 0L; var endAt = 0L; var lastProg = SystemClock.elapsedRealtime()
            var iter = 0
            while (!pm.eos) {
                if ((++iter and 3) == 0) checkpoint(r)
                if (!decEos && SystemClock.elapsedRealtime() - lastProg > 20_000L) throw IllegalStateException("decoder stalled")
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
                            r.progress = base + (1f - base) * (pts.toFloat() / durUs).coerceIn(0f, 1f)
                            publish()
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
                if (ended && SystemClock.elapsedRealtime() - endAt > 15_000L) throw IllegalStateException("encoder did not finish")
            }
            if (pm.frames == 0 || !pm.started) throw IllegalStateException("no frames written")
            m.stop()
            val dst = File(d, r.key + ".mp4"); dst.delete()
            if (!tmp.renameTo(dst)) throw IllegalStateException("rename failed")
            r.proxyPath = dst.path
            done = true
            return "ready ${ow}x$oh ${fps.roundToInt()}fps ${pm.frames} frames"
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            runCatching { mux?.release() }
            runCatching { decSurf?.release() }; runCatching { st?.release() }
            runCatching { prog?.delete() }; runCatching { quad?.delete() }
            runCatching { val w = win; val c = core; if (w != null && c != null) c.destroy(w) }
            runCatching { core?.release() }
            runCatching { ext.release() }
            CodecBudget.release(dLease); CodecBudget.release(eLease)
            if (!done) tmp.delete()
        }
    }
}
