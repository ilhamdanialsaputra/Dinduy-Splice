package id.dinduy.splice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLExt
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.math.*

/* =====================================================================================
 * EngineExport.kt — export GPU: decoder HW -> SurfaceTexture -> GlCompositor (SAMA dengan preview)
 * -> Surface encoder; audio: mixer yang sama dirender offline -> AAC; muxer ke file sementara privat,
 * lalu disalin ke MediaStore (fase Saving). Status jujur: fase, progres monoton, ETA, watchdog.
 * ===================================================================================== */

enum class ExportPhase { Queued, Preparing, Rendering, Finalizing, Saving }

sealed interface ExportState {
    data object Idle : ExportState
    data class Run(
        val p: Float, val phase: ExportPhase = ExportPhase.Preparing, val etaMs: Long = -1L,
        val note: String? = null, val elapsedMs: Long = 0L,
    ) : ExportState
    data class Done(val uri: String, val name: String, val warn: String? = null) : ExportState
    data class Fail(val msg: String) : ExportState
}

object ExportBus {
    val state = MutableStateFlow<ExportState>(ExportState.Idle)
    @Volatile var cancelFlag = false
    /** true bila export terakhir jatuh ke jalur Canvas (mask, key warna, dan warp tidak ikut tergambar) */
    @Volatile var usedFallback = false
    @Volatile var abortHook: (() -> Unit)? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    fun requestCancel() { cancelFlag = true; try { abortHook?.invoke() } catch (e: Throwable) { } }
}

internal class ExportException(msg: String, val fatal: Boolean = true) : Exception(msg)
private class ExportStall(msg: String) : Exception(msg)
private class EncSample(val data: ByteArray, val ptsUs: Long, val flags: Int)

fun friendly(e: Throwable): String {
    if (e is ExportException) return e.message ?: "Export failed."
    if (e is ExportStall) return "The export stopped making progress and was cancelled. Try a lower resolution or frame rate."
    val m = e.message ?: ""
    return when {
        m.contains("ENOSPC", true) || m.contains("space", true) -> "Storage is full. Free up some space and try again."
        e is IOException -> "Could not write the video file."
        e is IllegalArgumentException || e is IllegalStateException || e is MediaCodec.CodecException -> "This device's encoder can't handle that size or frame rate. Try a lower resolution."
        else -> "Export failed: " + (m.ifBlank { e.javaClass.simpleName })
    }
}

/* ---------------- sumber video export: decoder HW berurutan ke SurfaceTexture ---------------- */

private val expCb: HandlerThread by lazy { HandlerThread("SpliceExportCb").also { it.start() } }

private class ExpSource(val chain: PvChain, private val path: String, private val lease: CodecBudget.Lease, private val chk: () -> Unit) : VideoTex {
    override val oes = true
    override val tex: Int
    override val texM = FloatArray(16)
    override var dispW = 0
    override var dispH = 0
    override var hasFrame = false
    var lastFrame = 0
    private val ext = MediaExtractor()
    private var codec: MediaCodec? = null
    private val st: SurfaceTexture
    private val surface: Surface
    private val sem = Semaphore(0)
    private val info = MediaCodec.BufferInfo()
    private val hIdx = IntArray(2); private val hPts = LongArray(2); private var hN = 0
    private var inEos = false; private var outEos = false; private var started = false
    private var shownPts = Long.MIN_VALUE; private var frontier = -1L
    private var fd = 33_333L
    /** pts frame terakhir yang keluar dari decoder: selisih antar-frame dipelajari (sama dengan preview), supaya video VFR / tanpa KEY_FRAME_RATE tidak salah pilih frame */
    private var lastDq = -1L

    init {
        System.arraycopy(GL_ID4, 0, texM, 0, 16)
        val ids = IntArray(1); android.opengl.GLES20.glGenTextures(1, ids, 0); tex = ids[0]
        android.opengl.GLES20.glBindTexture(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex); glTexInit(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        st = SurfaceTexture(tex); surface = Surface(st)
        st.setOnFrameAvailableListener(SurfaceTexture.OnFrameAvailableListener { sem.release() }, Handler(expCb.looper))
        try {
            ext.setDataSource(path)
            var ti = -1; var fm: MediaFormat? = null
            for (i in 0 until ext.trackCount) { val f = ext.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) { ti = i; fm = f; break } }
            val fmt = fm ?: throw IOException("no video track")
            ext.selectTrack(ti)
            val w = fmt.getInteger(MediaFormat.KEY_WIDTH); val h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
            val rot = if (fmt.containsKey(MediaFormat.KEY_ROTATION)) ((fmt.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360 else 0
            dispW = if (rot == 90 || rot == 270) h else w; dispH = if (rot == 90 || rot == 270) w else h
            val fr = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }.getOrNull() ?: runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrNull() ?: 0f
            if (fr in 1f..240f) fd = (1_000_000f / fr).toLong()
            codec = openDecoder(fmt.getString(MediaFormat.KEY_MIME) ?: "video/avc", fmt, surface, fast = true)
        } catch (e: Throwable) { release(); throw e }
    }

    private fun seek(us: Long) {
        ext.seekTo(max(0L, us), MediaExtractor.SEEK_TO_PREVIOUS_SYNC); codec!!.flush()
        hN = 0; inEos = false; outEos = false; started = true; frontier = -1L; lastDq = -1L
    }

    private fun feed() {
        val c = codec!!; var n = 0
        while (!inEos && n < 4) {
            val ii = c.dequeueInputBuffer(0); if (ii < 0) break
            val b = c.getInputBuffer(ii)
            val sz = if (b != null) ext.readSampleData(b, 0) else -1
            if (sz < 0) { c.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
            else { c.queueInputBuffer(ii, 0, sz, ext.sampleTime, 0); ext.advance() }
            n++
        }
    }

    private fun fill(n: Int) {
        val c = codec!!; var spins = 0
        while (hN < n && !outEos) {
            feed()
            val oi = c.dequeueOutputBuffer(info, 5_000)
            if (oi >= 0) {
                spins = 0
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                if (info.size > 0) {
                    val pts = info.presentationTimeUs
                    if (lastDq >= 0) { val d = pts - lastDq; if (d in 4_000L..250_000L) fd = (fd * 3 + d) / 4 }
                    lastDq = pts
                    hIdx[hN] = oi; hPts[hN] = pts; frontier = max(frontier, pts); hN++
                }
                else c.releaseOutputBuffer(oi, false)
            } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) {
                chk()
                if (++spins > 1000) throw ExportStall("video decoder stalled")
            }
        }
    }

    private fun shift() { hIdx[0] = hIdx[1]; hPts[0] = hPts[1]; hN-- }

    /** Pastikan tekstur memuat frame yang menutupi waktu sumber [want] (us). */
    fun advance(want: Long, back: Boolean = false) {
        val c = codec!!; val tol = fd / 2
        if (!started) seek(want)
        // mundur (reverse): setiap frame yang diminta lebih awal dari yang tampil = seek (ambang normal akan menahan frame sampai 3 langkah)
        else if (back && shownPts != Long.MIN_VALUE && want < shownPts - tol) seek(want)
        else if ((shownPts != Long.MIN_VALUE && want < shownPts - fd * 2) || (frontier >= 0 && want - frontier > 1_500_000L)) seek(want)
        while (true) {
            fill(1)
            if (hN == 0) break
            if (hPts[0] > want + tol && hasFrame) break
            fill(2)
            if (hN >= 2 && hPts[1] <= want + tol) { c.releaseOutputBuffer(hIdx[0], false); shift(); continue }
            break
        }
        if (hN >= 1 && (hPts[0] <= want + tol || !hasFrame) && hPts[0] != shownPts) {
            sem.drainPermits()
            c.releaseOutputBuffer(hIdx[0], true)
            val pts = hPts[0]; shift()
            if (!sem.tryAcquire(3, TimeUnit.SECONDS)) throw ExportStall("decoder output surface timeout")
            st.updateTexImage(); st.getTransformMatrix(texM)
            shownPts = pts; hasFrame = true
        }
    }

    fun release() {
        runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null
        runCatching { ext.release() }
        runCatching { st.setOnFrameAvailableListener(null) }; runCatching { surface.release() }; runCatching { st.release() }
        runCatching { android.opengl.GLES20.glDeleteTextures(1, intArrayOf(tex), 0) }
        CodecBudget.release(lease)
    }
}

/** Drain encoder video -> muxer, sisipkan sampel audio berurutan waktu (satu thread penulis). */
private class ExportDrain(
    private val enc: MediaCodec, private val mux: MediaMuxer, private val audioFmt: MediaFormat?, private val audio: List<EncSample>,
    private val fps: Int, private val encFps: Int, private val overridePts: Boolean,
) : Thread("SpliceExportDrain") {
    @Volatile var error: Throwable? = null
    @Volatile var finished = false
    @Volatile var frames = 0L
    @Volatile var lastOutAt = SystemClock.elapsedRealtime()
    @Volatile var stopNow = false
    var muxStarted = false; private set

    override fun run() {
        val info = MediaCodec.BufferInfo(); val ai = MediaCodec.BufferInfo()
        var vTrack = -1; var aTrack = -1; var a = 0; var n = 0L
        fun writeAudio(s: EncSample) {
            if (aTrack < 0) return
            ai.set(0, s.data.size, s.ptsUs, s.flags)
            mux.writeSampleData(aTrack, java.nio.ByteBuffer.wrap(s.data), ai)
        }
        try {
            while (!stopNow) {
                val i = enc.dequeueOutputBuffer(info, 10_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    vTrack = mux.addTrack(enc.outputFormat)
                    if (audioFmt != null) aTrack = mux.addTrack(audioFmt)
                    mux.start(); muxStarted = true
                } else if (i >= 0) {
                    lastOutAt = SystemClock.elapsedRealtime()
                    val buf = enc.getOutputBuffer(i)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0
                    if (info.size > 0 && muxStarted && buf != null) {
                        if (overridePts) info.presentationTimeUs = n * 1_000_000L / fps
                        else if (encFps != fps) info.presentationTimeUs = info.presentationTimeUs * encFps / fps
                        n++
                        while (a < audio.size && audio[a].ptsUs <= info.presentationTimeUs + 300_000L) writeAudio(audio[a++])
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        mux.writeSampleData(vTrack, buf, info); frames++
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    enc.releaseOutputBuffer(i, false)
                    if (eos) { while (a < audio.size) writeAudio(audio[a++]); break }
                }
            }
        } catch (t: Throwable) { error = t } finally { finished = true }
    }
}

/* ---------------- sesi export ---------------- */

private class ExportSession(
    private val ctx: Context, private val p: Project, private val res: Int, private var fps: Int,
    private val job: Job, private val report: (ExportState.Run) -> Unit,
) {
    private var encFps = fps
    private val t0 = SystemClock.elapsedRealtime()
    @Volatile private var curPhase = ExportPhase.Preparing
    @Volatile private var progMax = 0f
    @Volatile private var note: String? = null
    @Volatile private var lastPub = 0L
    @Volatile private var renderStart = 0L
    @Volatile private var renderFrac = 0f
    @Volatile private var saveStart = 0L
    @Volatile private var saveFrac = 0f
    @Volatile private var estBytes = 0L
    @Volatile private var lastProgressAt = SystemClock.elapsedRealtime()

    private var W = 0; private var H = 0
    private var total = 1
    private var bitrate = 0
    private var audio: List<EncSample> = emptyList()
    private var audioFmt: MediaFormat? = null
    private val dir = File(ctx.cacheDir, "export").apply { mkdirs() }

    fun chk() {
        if (ExportBus.cancelFlag) throw CancellationException("cancelled")
        job.ensureActive()
    }

    private fun eta(): Long {
        val now = SystemClock.elapsedRealtime()
        val saveEst = if (estBytes > 0) estBytes / 40_000L else 1500L // ms @ ~40 MB/s
        return when (curPhase) {
            ExportPhase.Rendering -> if (renderFrac > 0.03f) ((now - renderStart) * (1f - renderFrac) / renderFrac).toLong() + saveEst else -1L
            ExportPhase.Finalizing -> saveEst
            ExportPhase.Saving -> if (saveFrac > 0.05f) ((now - saveStart) * (1f - saveFrac) / saveFrac).toLong() else saveEst
            else -> -1L
        }
    }

    fun publish(phase: ExportPhase, frac: Float, force: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (phase != curPhase) { Diag.exportLog("fase $phase (${(now - t0) / 1000.0}s)"); curPhase = phase }
        if (frac > progMax) progMax = frac
        if (!force && now - lastPub < 200L) return
        lastPub = now
        report(ExportState.Run(progMax.coerceIn(0f, 1f), curPhase, eta(), note, now - t0))
    }
    fun heartbeat() { publish(curPhase, progMax, true) }

    fun run(): Uri {
        Perf.exporting = true; ExportBus.cancelFlag = false; ExportBus.usedFallback = false
        Diag.exportLog("mulai ${p.name} res=$res fps=$fps")
        var tmp: File? = null
        try {
            cleanOld()
            prepare()
            var attempt = 0
            while (true) {
                try { if (attempt == 1) ExportBus.usedFallback = true; tmp = encode(attempt == 1); break }
                catch (e: Throwable) {
                    if (e is CancellationException || ExportBus.cancelFlag) throw e
                    if (e is ExportException && e.fatal) throw e
                    Diag.warn("export attempt $attempt gagal", e); Diag.exportLog("attempt $attempt gagal: ${e.message}")
                    if (attempt == 1) throw e
                    attempt++
                    note = if (p.usesGlOnlyFx()) "Compatibility mode: masks, keying, warp and effects are skipped" else "Switched to compatibility mode (slower)"
                    progMax = max(progMax, 0.08f); publish(ExportPhase.Preparing, progMax, true)
                }
            }
            return save(tmp!!)
        } finally {
            Perf.exporting = false; ExportBus.abortHook = null
            runCatching { tmp?.delete() }
        }
    }

    private fun cleanOld() {
        val cut = System.currentTimeMillis() - 3_600_000L
        dir.listFiles()?.forEach { if (it.lastModified() < cut) it.delete() }
    }

    /* ---------- Preparing ---------- */

    private fun prepare() {
        publish(ExportPhase.Preparing, 0.01f, true)
        var (w, h) = pxDims(p.canvas.rw, p.canvas.rh, res)
        var rr = res
        val ladder = intArrayOf(2160, 1440, 1080, 720, 540, 480)
        // fps proyek TIDAK diturunkan. Export bukan realtime: bila encoder hanya mengaku sanggup 30 fps di ukuran ini, ia diberi timeline yang
        // direntangkan (30 fps) lalu timestamp dipadatkan lagi ke 60 fps saat muxing. Semua frame tetap ada.
        var adj = false
        while (true) {
            val e = intArrayOf(fps, 30, 24).firstOrNull { it <= fps && DeviceCaps.encoderSupports(w, h, it) }
            if (e != null) { encFps = e; break }
            adj = true
            val next = ladder.firstOrNull { it < rr } ?: throw ExportException("This device's encoder can't encode this video size.")
            rr = next; val d = pxDims(p.canvas.rw, p.canvas.rh, rr); w = d.first; h = d.second
        }
        if (adj) { note = "Adjusted to ${w}x$h at $fps fps (this device's encoder limit)"; Diag.exportLog(note!!) }
        W = w; H = h
        Diag.exportLog("fps output=$fps encoder=$encFps")
        total = ceil(p.dur() * fps).toInt().coerceAtLeast(1)
        bitrate = (W.toLong() * H * fps * .12).toInt().coerceIn(2_000_000, 80_000_000)   // .12 bit/piksel/frame: gerak cepat + tepi tajam (logo, teks) membuat rate-control .08 menjatuhkan frame
        estBytes = (bitrate.toLong() / 8) * ceil(p.dur()).toLong().coerceAtLeast(1L) + 128_000L / 8 * ceil(p.dur()).toLong().coerceAtLeast(1L)
        val need = estBytes * 12 / 10 + 32_000_000L
        val cacheFree = ctx.cacheDir.usableSpace
        val extFree = runCatching { Environment.getExternalStorageDirectory().usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (cacheFree < need || extFree < need)
            throw ExportException("Not enough storage. About ${need / 1_000_000} MB is needed; free up some space and try again.")
        publish(ExportPhase.Preparing, 0.02f, true)
        renderAudio()
        publish(ExportPhase.Preparing, 0.08f, true)
    }

    private fun renderAudio() {
        if (!projectHasAudioAny()) { Diag.exportLog("tanpa audio"); return }
        val paths = LinkedHashSet<String>()
        for (c in p.leafClips()) { val m = c.m ?: continue; if (c.type == "media" && (m.kind == "video" || m.kind == "audio")) m.path?.let { if (File(it).exists()) paths.add(it) } }
        var i = 0
        for (path in paths) {
            chk()
            try { ProxyStore.ensureAudioBlocking(ctx, path, { chk() }) { } }
            catch (e: Throwable) {
                if (e is CancellationException) throw e
                Diag.warn("audio proxy export gagal ${File(path).name}", e); note = "Audio of some clips could not be read"
            }
            i++; publish(ExportPhase.Preparing, 0.02f + 0.02f * i / paths.size)
        }
        if (!projectHasAudio(p, 0.0)) { Diag.exportLog("audio proxy tidak tersedia"); return }
        val totalFrames = Math.round(p.dur() * MIX_RATE)
        val pcms = HashMap<String, PcmFile>()
        val core = AudioMixCore { path ->
            pcms[path] ?: ProxyStore.audioPath(path)?.let { f -> try { PcmFile(f).also { pcms[path] = it } } catch (e: Throwable) { null } }
        }
        core.project = p; core.reset(0.0)
        val lease = CodecBudget.acquire(CodecBudget.Owner.EXPORT, CodecBudget.Kind.ENC, "audio/mp4a-latm", 0L, "export-aac")
        var ae: MediaCodec? = null
        try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, MIX_RATE, 2)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 128_000); fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC); ae = e
            e.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); e.start()
            val list = ArrayList<EncSample>()
            val info = MediaCodec.BufferInfo(); val blk = ShortArray(BLOCK * 2)
            var fed = 0L; var inEos = false; var outEos = false; var iter = 0
            var lastOut = SystemClock.elapsedRealtime()
            while (!outEos) {
                chk()
                if (!inEos) {
                    val ii = e.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val b = e.getInputBuffer(ii)!!; b.clear()
                        if (fed >= totalFrames) { e.queueInputBuffer(ii, 0, 0, fed * 1_000_000L / MIX_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                        else {
                            val n = min(BLOCK.toLong(), totalFrames - fed).toInt()
                            if (b.capacity() < n * 4) throw IllegalStateException("AAC input buffer too small")
                            core.mix(blk, n)
                            b.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(blk, 0, n * 2)
                            e.queueInputBuffer(ii, 0, n * 4, fed * 1_000_000L / MIX_RATE, 0); fed += n
                            if ((++iter and 31) == 0) publish(ExportPhase.Preparing, 0.04f + 0.04f * (fed.toFloat() / totalFrames))
                        }
                    }
                }
                val oi = e.dequeueOutputBuffer(info, 5_000)
                if (oi >= 0) {
                    lastOut = SystemClock.elapsedRealtime()
                    val ob = e.getOutputBuffer(oi)
                    if (info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && ob != null) {
                        val bytes = ByteArray(info.size); ob.position(info.offset); ob.limit(info.offset + info.size); ob.get(bytes)
                        list.add(EncSample(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
                    }
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                    e.releaseOutputBuffer(oi, false)
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) audioFmt = e.outputFormat
                else if (SystemClock.elapsedRealtime() - lastOut > 20_000L) throw ExportStall("audio encoder stalled")
            }
            audio = list
            Diag.exportLog("audio: ${list.size} sampel AAC, $totalFrames frame")
        } finally {
            runCatching { ae?.stop() }; runCatching { ae?.release() }
            CodecBudget.release(lease)
            for (pf in pcms.values) pf.close()
        }
    }

    private fun projectHasAudioAny(): Boolean {
        for (c in p.leafClips()) { val m = c.m ?: continue; if (c.type == "media" && (m.kind == "video" || m.kind == "audio") && m.path != null) return true }
        return false
    }

    /* ---------- encode (GL atau Canvas) ---------- */

    private fun makeEncoder(): Pair<MediaCodec, CodecBudget.Lease> {
        var lease: CodecBudget.Lease? = null
        for (i in 0 until 8) { lease = CodecBudget.acquire(CodecBudget.Owner.EXPORT, CodecBudget.Kind.ENC, "video/avc", W.toLong() * H, "export-enc"); if (lease != null) break; chk(); Thread.sleep(150) }
        val l = lease ?: throw ExportException("The video encoder is busy. Close other video apps and try again.")
        /** level 2 = semua petunjuk; 1 = profil High + VBR saja; 0 = polos. Tiap tingkat dicoba bila yang di atasnya ditolak, supaya satu kunci yang tak didukung tidak menghilangkan VBR. */
        fun fmt(level: Int): MediaFormat {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H)
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            f.setInteger(MediaFormat.KEY_BIT_RATE, (bitrate.toLong() * encFps / fps).toInt()); f.setInteger(MediaFormat.KEY_FRAME_RATE, encFps); f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, max(1, fps / encFps))
            if (level >= 1) {
                f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                // VBR: adegan motion graphic berganti-ganti rumit / sederhana; mode bitrate tetap (CBR) menjatuhkan frame saat gerak cepat, hasilnya patah.
                f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
            if (level >= 2) {
                // Warna eksplisit (BT.709, rentang terbatas, SDR): tanpa tag ini pemutar menebak (sering BT.601) sehingga warna hasil export beda dari preview.
                f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                // non-realtime: encoder boleh berjalan secepat mungkin
                f.setInteger(MediaFormat.KEY_PRIORITY, 1); f.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            }
            return f
        }
        fun mk(level: Int): MediaCodec {
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try { e.configure(fmt(level), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); return e } catch (t: Throwable) { runCatching { e.release() }; throw t }
        }
        return try {
            var e: MediaCodec? = null
            var lv = 2
            while (e == null) {
                try { e = mk(lv) } catch (t: Throwable) {
                    Diag.exportLog("encoder level $lv ditolak: ${t.message}")
                    if (lv == 0) throw t
                    lv--
                }
            }
            Diag.exportLog("encoder level $lv, ${bitrate / 1000} kbps @$fps")
            e!! to l
        } catch (t: Throwable) { CodecBudget.release(l); throw t }
    }

    private fun encode(canvasMode: Boolean): File {
        val tmp = File(dir, "export-${System.currentTimeMillis()}.mp4")
        var enc: MediaCodec? = null; var lease: CodecBudget.Lease? = null; var mux: MediaMuxer? = null; var surface: Surface? = null
        var drain: ExportDrain? = null
        var ok = false
        publish(ExportPhase.Preparing, max(progMax, 0.08f), true)
        Diag.exportLog("encode mode=${if (canvasMode) "canvas" else "gl"} ${W}x$H @$fps total=$total")
        val hint = Perf.hint(intArrayOf(android.os.Process.myTid()), 8_000_000L)   // target pendek: CPU tetap di clock tinggi selama export
        try {
            val pr = makeEncoder(); val e = pr.first; enc = e; lease = pr.second
            val sf = e.createInputSurface(); surface = sf; e.start()
            ExportBus.abortHook = { runCatching { e.release() } }
            val m = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); mux = m
            val dr = ExportDrain(e, m, audioFmt, audio, fps, encFps, canvasMode); drain = dr
            dr.start()
            renderStart = SystemClock.elapsedRealtime(); lastProgressAt = renderStart
            val wd = Thread({
                try {
                    while (!dr.finished && !ExportBus.cancelFlag) {
                        Thread.sleep(1000)
                        if (SystemClock.elapsedRealtime() - lastProgressAt > 25_000L && !dr.finished) {
                            Diag.exportLog("watchdog: tidak ada kemajuan 25 dtk, membatalkan encoder")
                            stalled = true; runCatching { e.release() }; break
                        }
                    }
                } catch (t: Throwable) { }
            }, "SpliceExportWd")
            wd.isDaemon = true; wd.start()
            try {
                if (canvasMode) renderCanvas(sf, hint) else renderGl(sf, hint)
                chk()
                runCatching { e.signalEndOfInputStream() }
                publish(ExportPhase.Finalizing, 0.90f, true)
                val until = SystemClock.elapsedRealtime() + 30_000L
                while (!dr.finished) { chk(); if (SystemClock.elapsedRealtime() > until || stalled) throw ExportStall("encoder did not finish"); Thread.sleep(20) }
                dr.error?.let { throw it }
                if (!dr.muxStarted || dr.frames == 0L) throw IllegalStateException("no frames were encoded")
                val lost = total - dr.frames
                if (lost > max(2L, total / 50L)) {
                    // encoder menjatuhkan frame (rate-control): gerak terlihat patah walau render benar. Dicatat + diberitahukan.
                    Diag.exportLog("PERINGATAN: encoder menjatuhkan $lost dari $total frame")
                    note = "This device's encoder skipped $lost of $total frames, so fast motion may look choppy. Try a lower resolution or frame rate."
                }
                m.stop()
                publish(ExportPhase.Finalizing, 0.92f, true)
                ok = true
            } catch (t: Throwable) {
                if (stalled && t !is CancellationException) throw ExportStall("stalled")
                // eglSwapBuffers gagal = surface encoder sudah ditinggalkan, artinya ENCODER mati lebih dulu: laporkan penyebab aslinya (error codec / muxer), bukan gejalanya.
                val root = dr.error
                if (root != null && root !== t && t !is CancellationException) { Diag.exportLog("penyebab asli: $root"); throw root }
                throw t
            }
            return tmp
        } finally {
            stalled = false
            ExportBus.abortHook = null
            drain?.stopNow = true
            runCatching { drain?.join(2000) }
            runCatching { enc?.stop() }; runCatching { enc?.release() }; runCatching { surface?.release() }
            runCatching { mux?.release() }
            CodecBudget.release(lease)
            hint.close()
            if (!ok) tmp.delete()
        }
    }
    @Volatile private var stalled = false

    private fun frameDone(f: Int, hint: PerfHint, w0: Long) {
        hint.report(System.nanoTime() - w0)
        val now = SystemClock.elapsedRealtime(); lastProgressAt = now
        renderFrac = (f + 1f) / total
        publish(ExportPhase.Rendering, 0.08f + 0.82f * renderFrac)
    }

    private fun renderGl(surface: Surface, hint: PerfHint) {
        val core = EglCore(true)
        var win: android.opengl.EGLSurface? = null
        val sources = HashMap<String, ExpSource>()
        var comp: GlCompositor? = null
        val chains = buildChains(p)
        val bad = HashSet<String>()
        for (c in p.leafClips()) { val m = c.m; val pth = m?.path; if (m != null && m.kind != "sample" && (pth == null || !File(pth).exists())) { if (pth != null) bad.add(pth) } }
        var curT = 0.0; var frameNo = 0
        val cw = p.canvas.w.toFloat(); val ch = p.canvas.h.toFloat()
        val env = object : CompEnv {
            override fun videoFor(l: Layer): VideoTex? {
                val chn = chains[l.c.id] ?: return null
                val path = chn.path
                if (path in bad) return null
                var s = sources[chn.head]
                if (s == null) {
                    try {
                        var lease: CodecBudget.Lease? = null
                        for (i in 0 until 6) {
                            lease = CodecBudget.acquire(CodecBudget.Owner.EXPORT, CodecBudget.Kind.DEC, ProxyStore.cachedProbe(path)?.mime?.takeIf { it.isNotEmpty() } ?: "video/avc",
                                chn.mw.toLong() * chn.mh, "export-dec") { }
                            if (lease != null) break
                            // jatah penuh: lepas sumber yang paling lama tidak dipakai (bukan layer ini)
                            val victim = sources.values.filter { it.lastFrame < frameNo }.minByOrNull { it.lastFrame }
                            if (victim != null) { sources.remove(victim.chain.head); victim.release() } else { chk(); Thread.sleep(120) }
                        }
                        val ls = lease ?: throw ExportException("This device can't decode that many video layers at once during export.", fatal = false)
                        s = try { ExpSource(chn, path, ls) { chk() } } catch (t: Throwable) { CodecBudget.release(ls); throw t }
                        sources[chn.head] = s
                    } catch (t: Throwable) {
                        if (t is CancellationException || t is ExportStall) throw t
                        if (t is ExportException) throw t
                        Diag.warn("export: decoder gagal ${File(path).name}", t); Diag.exportLog("media tidak bisa di-decode: ${File(path).name}")
                        note = "Some media could not be decoded and was replaced by a placeholder"; bad.add(path); return null
                    }
                }
                val sx: ExpSource = s ?: return null
                sx.lastFrame = frameNo
                sx.advance((chn.srcAt(curT) * 1_000_000.0).toLong(), chn.backAt(curT))
                return sx
            }
            override fun isMissing(l: Layer): Boolean { val m = l.c.m; val pth = m?.path; return if (pth != null) pth in bad else (m != null && m.kind != "sample") }
            override fun isMissingPath(path: String) = path in bad
            override fun addMissing(path: String) { bad.add(path) }
            override fun loadImage(path: String, done: (android.graphics.Bitmap?) -> Unit) { done(try { decodeImage(path, 2048) } catch (e: Throwable) { null }) }
            override fun redraw() {}
        }
        try {
            val ws = core.createWindow(surface); win = ws
            if (!core.makeCurrent(ws)) throw IllegalStateException("EGL makeCurrent failed")
            val cp = GlCompositor(env); comp = cp; cp.init()
            val k = max(W / cw, H / ch)
            val stage = GlStage(k, W / 2f, H / 2f, cw, ch)
            for (f in 0 until total) {
                chk()
                val w0 = System.nanoTime()
                curT = f.toDouble() / fps; frameNo = f
                cp.render(p, renderFrame(p, curT), stage, W, H)
                EGLExt.eglPresentationTimeANDROID(core.dpy, ws, f * 1_000_000_000L / encFps)
                if (!core.swap(ws)) throw IllegalStateException("eglSwapBuffers failed (frame $f, EGL 0x${Integer.toHexString(EGL14.eglGetError())})")
                // lepas decoder yang tak dipakai > 1 dtk
                if (f % 15 == 0 && sources.isNotEmpty()) {
                    val it = sources.entries.iterator()
                    while (it.hasNext()) { val en = it.next(); if (f - en.value.lastFrame > fps) { en.value.release(); it.remove() } }
                }
                frameDone(f, hint, w0)
            }
        } finally {
            for (s in sources.values) s.release(); sources.clear()
            runCatching { comp?.release() }
            runCatching { val w = win; if (w != null) core.destroy(w) }
            runCatching { core.release() }
        }
    }

    private fun renderCanvas(surface: Surface, hint: PerfHint) {
        val frames = ExportFrames(max(W, H))
        val painter = Painter(); val sx = W.toFloat() / p.canvas.w; val sy = H.toFloat() / p.canvas.h
        try {
            for (f in 0 until total) {
                chk()
                val w0 = System.nanoTime()
                val canvas = surface.lockHardwareCanvas()
                try { canvas.save(); canvas.scale(sx, sy); painter.draw(canvas, p, f.toDouble() / fps, frames); canvas.restore() } finally { surface.unlockCanvasAndPost(canvas) }
                frameDone(f, hint, w0)
            }
        } finally { frames.close() }
    }

    /* ---------- Saving ---------- */

    private fun save(tmp: File): Uri {
        publish(ExportPhase.Saving, 0.92f, true)
        saveStart = SystemClock.elapsedRealtime(); saveFrac = 0f
        val len = tmp.length()
        val ext = runCatching { Environment.getExternalStorageDirectory().usableSpace }.getOrDefault(Long.MAX_VALUE)
        if (ext < len + 16_000_000L) throw ExportException("Not enough storage to save the video (${(len + 16_000_000L) / 1_000_000} MB needed).")
        val safe = p.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "video" }
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$safe-${System.currentTimeMillis() / 1000}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/DinduySplice")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: throw IOException("Cannot create output file")
        var ok = false
        try {
            val out = resolver.openOutputStream(uri, "w") ?: throw IOException("Cannot open output file")
            out.use { o ->
                tmp.inputStream().use { i ->
                    val buf = ByteArray(1 shl 20); var done = 0L
                    while (true) {
                        chk()
                        val n = i.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        saveFrac = if (len > 0) (done.toFloat() / len) else 1f
                        lastProgressAt = SystemClock.elapsedRealtime()
                        publish(ExportPhase.Saving, 0.92f + 0.08f * saveFrac)
                    }
                }
                o.flush()
                runCatching { (o as? FileOutputStream)?.fd?.sync() }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            ok = true
            publish(ExportPhase.Saving, 1f, true)
            Diag.exportLog("selesai ${(SystemClock.elapsedRealtime() - t0) / 1000.0}s, ${len / 1000} KB")
            return uri
        } finally {
            if (!ok) runCatching { resolver.delete(uri, null, null) }
        }
    }
}

/** Export penuh. Dipanggil dari ExportWorker; seluruh kerja blokir berjalan di satu thread khusus (konteks EGL tetap). */
suspend fun exportProject(ctx: Context, p: Project, res: Int, fps: Int, report: (ExportState.Run) -> Unit): Uri = coroutineScope {
    val job = coroutineContext[Job]!!
    val session = ExportSession(ctx.applicationContext, p, res, fps, job, report)
    val hb = launch(Dispatchers.Default) { while (isActive) { delay(400); session.heartbeat() } }
    val disp = Executors.newSingleThreadExecutor { r -> Thread({ try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) } catch (e: Throwable) { }; r.run() }, "SpliceExportGL") }.asCoroutineDispatcher()
    try {
        withContext(disp) { session.run() }
    } finally { hb.cancel(); disp.close() }
}

class ExportWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private fun notif(text: String, pct: Int, ongoing: Boolean = true, openUri: Uri? = null): Notification {
        val b = NotificationCompat.Builder(applicationContext, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_upload).setContentTitle("Dinduy Splice").setContentText(text)
            .setOngoing(ongoing).setOnlyAlertOnce(true).setProgress(if (ongoing) 100 else 0, pct, false)
        if (ongoing) b.addAction(android.R.drawable.ic_delete, "Cancel", WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
        if (openUri != null) b.setContentIntent(PendingIntent.getActivity(applicationContext, 0, Intent(Intent.ACTION_VIEW).setDataAndType(openUri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), PendingIntent.FLAG_IMMUTABLE))
        return b.build()
    }
    private fun fgType(): Int = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    override suspend fun getForegroundInfo() = ForegroundInfo(NOTIF_ID, notif("Exporting…", 0), fgType())

    override suspend fun doWork(): Result {
        val repo = (applicationContext as App).repo
        val p = repo.load(inputData.getString("id") ?: return Result.failure()) ?: return Result.failure()
        val res = inputData.getInt("res", 1080); val fps = inputData.getInt("fps", 30)
        val t0 = SystemClock.elapsedRealtime()
        ExportBus.cancelFlag = false
        ExportBus.state.value = ExportState.Run(0f, ExportPhase.Preparing, -1L, null, 0L)
        var fgNote: String? = null
        try { setForeground(getForegroundInfo()) }
        catch (e: Throwable) { fgNote = "Running without a notification. Keep Dinduy Splice open until it finishes."; Diag.warn("setForeground gagal", e); Diag.exportLog("setForeground gagal: ${e.message}") }
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        val wl = applicationContext.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dinduy:export").apply { acquire(60 * 60_000L) }
        var lastNotif = 0L
        return try {
            val uri = exportProject(applicationContext, p, res, fps) { run ->
                val st = if (run.note == null && fgNote != null) run.copy(note = fgNote) else run
                if (ExportBus.state.value is ExportState.Run) ExportBus.state.value = st
                val now = SystemClock.elapsedRealtime()
                if (now - lastNotif > 500L) {
                    lastNotif = now
                    val pc = (run.p * 100).toInt()
                    nm.notify(NOTIF_ID, notif("${run.phase.name} $pc%", pc))
                }
            }
            val warn = if (ExportBus.usedFallback && p.usesGlOnlyFx()) "Exported in compatibility mode: masks, color keying, warp and effects are not applied in this video." else null
            ExportBus.state.value = ExportState.Done(uri.toString(), p.name, warn)
            nm.notify(NOTIF_ID + 1, notif("Export finished", 100, false, uri)); Result.success()
        } catch (e: CancellationException) {
            Diag.exportLog("dibatalkan setelah ${(SystemClock.elapsedRealtime() - t0) / 1000}s")
            ExportBus.state.value = ExportState.Idle; throw e
        } catch (e: Throwable) {
            Diag.warn("export gagal", e); Diag.exportLog("GAGAL: ${e.javaClass.simpleName}: ${e.message}")
            ExportBus.state.value = ExportState.Fail(friendly(e)); Result.failure()
        } finally { if (wl.isHeld) wl.release(); nm.cancel(NOTIF_ID); Perf.exporting = false }
    }

    companion object {
        const val CHANNEL = "export"; const val NOTIF_ID = 4201
        fun ensureChannel(ctx: Context) { ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Export", NotificationManager.IMPORTANCE_LOW)) }

        fun start(ctx: Context, projectId: String, res: Int, fps: Int) {
            val app = ctx.applicationContext
            ExportBus.cancelFlag = false
            ExportBus.state.value = ExportState.Run(0f, ExportPhase.Queued, -1L, null, 0L)
            Diag.exportLog("diminta: res=$res fps=$fps (antre)")
            val req = OneTimeWorkRequestBuilder<ExportWorker>().setInputData(workDataOf("id" to projectId, "res" to res, "fps" to fps))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
            val wm = WorkManager.getInstance(app)
            wm.enqueueUniqueWork("export", ExistingWorkPolicy.REPLACE, req)
            // watchdog antrean: bedakan "antre" dan "jalan"
            ExportBus.scope.launch {
                delay(3_000L)
                var waited = 3_000L
                while (true) {
                    val wi = try { wm.getWorkInfoById(req.id).get() } catch (e: Throwable) { null }
                    val cur = ExportBus.state.value
                    if (cur !is ExportState.Run || cur.phase != ExportPhase.Queued) return@launch
                    if (wi == null || wi.state.isFinished) return@launch
                    if (wi.state == WorkInfo.State.RUNNING) return@launch
                    ExportBus.state.value = cur.copy(note = "Waiting for the system to start the export…", elapsedMs = waited)
                    if (waited >= 20_000L) {
                        Diag.exportLog("watchdog antrean: sistem tidak memulai pekerjaan dalam 20 dtk")
                        wm.cancelWorkById(req.id)
                        ExportBus.state.value = ExportState.Fail("Android delayed the export (background limits or battery saver). Keep the app open, turn off battery saver and try again.")
                        return@launch
                    }
                    delay(1_000L); waited += 1_000L
                }
            }
        }

        fun cancel(ctx: Context) {
            ExportBus.requestCancel()
            WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork("export")
            ExportBus.state.value = ExportState.Idle
        }
    }
}
