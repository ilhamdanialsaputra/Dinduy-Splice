package id.dinduy.splice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.math.*

/* =====================================================================================
 * EnginePreview.kt — sumber video per layer + PreviewEngine (renderer GL di thread khusus).
 * Gambar layer memakai GlCompositor (sama dengan export). Jam utama dari audio.
 * ===================================================================================== */

/* ================= Sumber video: decoder per layer ================= */

internal class PvSeg(val s: Double, val e: Double, val c: Clip, val srcDur: Double,
                     /** group leluhur + klip asli beserta transisinya (lihat TransTime.kt) */ val path: List<TimeStep>)

/** Rangkaian klip bersambung (hasil split) dari file yang sama: satu decoder, tanpa seek di sambungan. */
/** Seberapa awal (dalam frame) sebuah frame boleh digambar: gambar sedikit lebih awal daripada telat, supaya jitter jam di batas frame tidak melompati / mengulang frame. */
internal const val CAP_EARLY = 0.35

/**
 * Batas frame preview. [x] = posisi jam dalam satuan frame proyek (t * fps), [last] = indeks frame yang terakhir digambar (Long.MIN_VALUE = belum ada).
 * Mengembalikan indeks frame yang harus digambar sekarang, atau null bila frame berikutnya belum jatuh tempo (vsync ini dilewati).
 * Maju selalu tepat +1 selama jam berjalan normal (tidak ada frame yang terlompati); lompat mundur / jauh (seek, loop) langsung ke posisi baru.
 */
internal fun frameCapIdx(x: Double, last: Long): Long? {
    if (last == Long.MIN_VALUE || x < last - 1.0) return floor(x + CAP_EARLY).toLong()
    if (x + CAP_EARLY < last + 1.0) return null
    return max(last + 1, floor(x + CAP_EARLY).toLong())
}

/**
 * Kebijakan thermal preview (nilai PowerManager.THERMAL_STATUS_*: MODERATE = 2, SEVERE = 3). HP yang sudah panas throttle CPU / GPU sendiri; terus menggambar
 * 60 fps hanya membuatnya makin panas dan makin lambat. Turunkan target fps preview (audio tetap jalan, export tidak terpengaruh).
 */
internal fun thermalFps(pfps: Int, th: Int): Int = if (pfps <= 0) 0 else if (th >= 3) min(pfps, 24) else if (th >= 2) min(pfps, 30) else pfps

/** Batas atas skala resolusi preview menurut thermal (1 = penuh). Pangkat dua dari skala = jumlah piksel yang digambar. */
internal fun thermalResCap(th: Int): Float = if (th >= 3) .5f else if (th >= 2) .8f else 1f

/**
 * Retriever perangkat lunak ([RetSource]) hanya jalan TERAKHIR. Decoder hardware gagal dibuka ([hwFailed]) -> boleh (sementara, sampai dicoba lagi);
 * jatah decoder penuh saat sedang main -> TIDAK: satu frame tanpa gambar jauh lebih murah daripada retriever 640 px yang menahan frame rate semua layer.
 * Saat pause (scrub) tetap boleh: tidak ada frame rate yang dijaga dan klip tetap terlihat.
 */
internal fun retrieverMayStart(playing: Boolean, hwFailed: Boolean): Boolean = hwFailed || !playing

/** Maksimum sumber retriever bersamaan (dulu 3: tiap sumber = decode software + bitmap CPU). */
internal const val MAX_SOFT_SRC = 1

internal class PvChain(val head: String, val path: String, val segs: Array<PvSeg>) {
    var mw = 0
    var mh = 0
    /** Waktu sumber (detik) untuk waktu timeline t; identik dengan renderFrame. */
    fun srcAt(t: Double): Double {
        var sg = segs[0]
        for (g in segs) { if (t >= g.s) sg = g else break }
        return min(sg.srcDur, srcOnPath(sg.path, t))
    }
    /** Klip di waktu t diputar MUNDUR (reverse): decoder / export harus mencari frame tiap langkah, bukan maju. */
    fun backAt(t: Double): Boolean {
        var sg = segs[0]
        for (g in segs) { if (t >= g.s) sg = g else break }
        return sg.c.isReversed
    }
}

internal fun buildChains(p: Project): HashMap<String, PvChain> {
    val out = HashMap<String, PvChain>()
    val paths = timePaths(p)
    for (rowClips in p.leafRows()) {
        var cur = ArrayList<Clip>()
        val flush = {
            if (cur.isNotEmpty()) {
                val m0 = cur[0].m
                val path = m0?.path
                if (m0 != null && path != null) {
                    val segs = Array(cur.size) { i ->
                        val c = cur[i]
                        PvSeg(c.start, c.start + c.dur, c, c.m?.srcDur ?: 0.0, paths[c.id] ?: listOf(TimeStep(c, TransPad())))
                    }
                    val ch = PvChain(cur[0].id, path, segs)
                    ch.mw = m0.w; ch.mh = m0.h
                    for (c in cur) out[c.id] = ch
                }
                cur = ArrayList()
            }
            Unit
        }
        for (c in rowClips) {
            val m = c.m
            if (c.type != "media" || m == null || m.kind != "video" || m.path == null) { flush(); continue }
            if (cur.isNotEmpty()) {
                val prev = cur[cur.size - 1]
                val tt = c.trans
                val cont = prev.m?.path == m.path && abs(prev.start + prev.dur - c.start) < 0.02 &&
                    (tt == null || tt.type == "none") && abs(prev.speed - c.speed) < 1e-6 && prev.tm == c.tm &&
                    abs(clipSrcAt(prev, prev.dur) - clipSrcAt(c, 0.0)) < 0.02
                if (!cont) flush()
            }
            cur.add(c)
        }
        flush()
    }
    // Chain dengan pemetaan waktu IDENTIK (klip hasil duplikat: file, posisi, in, speed, time map sama) memakai SATU PvChain, jadi satu decoder + satu tekstur untuk
    // semuanya. Dulu empat salinan klip yang sama membuka empat decoder HW (jatah habis -> sumber lambat / patah) dan mendekode frame yang sama empat kali.
    val canon = ArrayList<PvChain>(); val seen = java.util.IdentityHashMap<PvChain, PvChain>()
    for (en in out.entries) {
        val ch = en.value
        val shared = seen[ch] ?: (canon.firstOrNull { sameMapping(it, ch) } ?: ch.also { canon.add(it) }).also { seen[ch] = it }
        if (shared !== ch) en.setValue(shared)
    }
    return out
}

private fun sameMapping(a: PvChain, b: PvChain): Boolean {
    if (a.path != b.path || a.segs.size != b.segs.size) return false
    for (i in a.segs.indices) {
        val x = a.segs[i]; val y = b.segs[i]
        if (x.s != y.s || x.e != y.e || x.srcDur != y.srcDur) return false
        val p = x.c; val q = y.c
        if (p.inn != q.inn || p.speed != q.speed || p.dur != q.dur || p.tm != q.tm) return false
        if (x.path.size != y.path.size) return false
        for (k in x.path.indices) {
            val u = x.path[k]; val v = y.path[k]
            if (u.pad != v.pad || u.c.start != v.c.start || u.c.inn != v.c.inn || u.c.dur != v.c.dur || u.c.speed != v.c.speed || u.c.tm != v.c.tm) return false
        }
    }
    return true
}

internal abstract class PvSource(@Volatile var chain: PvChain) : VideoTex {
    var key = ""
    @Volatile var lastUse = 0L
    /** terakhir dipakai untuk MENGGAMBAR (0 = baru sekadar preroll) */
    var lastDraw = 0L
    @Volatile override var dispW = 0
    @Volatile override var dispH = 0
    @Volatile var failed = false
    @Volatile var presented = 0
    @Volatile var dropped = 0
    override var hasFrame = false
    override val texM = FloatArray(16)
    init { System.arraycopy(GL_ID4, 0, texM, 0, 16) }
    abstract override val oes: Boolean
    abstract override val tex: Int
    abstract val isHw: Boolean
    abstract val isProxy: Boolean
    abstract val label: String
    @Volatile var presentedUs = -1L
    @Volatile var fdUs = 33_333L
    @Volatile var eos = false
    val born: Long = SystemClock.elapsedRealtime()
    @Volatile var spinUpMs = -1L
    /** Frame yang tampil sudah di dekat posisi sumber untuk timeline t (siap dipakai play). */
    open fun primedFor(t: Double): Boolean = hasFrame
    abstract fun prepare()
    abstract fun stop()
    abstract fun wake()
    abstract fun glRelease()
}

internal class HwSource(private val eng: PreviewEngine, chain: PvChain, private val path: String, private val lease: CodecBudget.Lease?, override val isProxy: Boolean) : PvSource(chain) {
    override val oes = true
    override val isHw = true
    override val label: String get() = if (isProxy) "HW/proxy" else "HW/original"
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
        if (n > 0) {
            st.getTransformMatrix(texM)
            if (!hasFrame) { spinUpMs = SystemClock.elapsedRealtime() - born; eng.noteSpinUp(spinUpMs) }
            hasFrame = true
        }
    }
    override fun primedFor(t: Double): Boolean {
        if (failed) return true
        if (!hasFrame) return false
        val want = (chain.srcAt(t) * 1_000_000.0).toLong()
        return eos || (presentedUs >= 0 && abs(presentedUs - want) <= 3 * fdUs)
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
            fdUs = fd
            val c = openDecoder(fmt.getString(MediaFormat.KEY_MIME) ?: "video/avc", fmt, surface); codec = c

            val info = MediaCodec.BufferInfo()
            val hIdx = IntArray(3); val hPts = LongArray(3); var hN = 0
            var inEos = false; var outEos = false; var started = false; var afterSeek = true
            var presentedPts = -1L; var frontier = -1L; var lastDq = -1L; var idle = 0
            var prevWant = Long.MIN_VALUE
            while (alive) {
                val want = wantUs()
                // mundur (reverse): tiap frame = seek ke frame itu (proxy all-intra), cukup satu sampel per seek
                val stepBack = prevWant != Long.MIN_VALUE && want < prevWant
                prevWant = want
                var busy = false
                if (!started || (!afterSeek && presentedPts >= 0 && want < presentedPts - fd / 2 - 1) ||
                    (!outEos && frontier >= 0 && want - frontier > 1_000_000L)) {
                    for (i in 0 until hN) c.releaseOutputBuffer(hIdx[i], false)
                    hN = 0
                    e.seekTo(max(0L, want), MediaExtractor.SEEK_TO_PREVIOUS_SYNC); c.flush()
                    inEos = false; outEos = false; eos = false; started = true; afterSeek = true
                    presentedPts = -1L; frontier = -1L; lastDq = -1L; busy = true
                }
                var fed = 0
                val feedMax = if (stepBack || afterSeek && presentedPts < 0 && chain.backAt(if (eng.clock.running) eng.clock.now() else eng.pausedT)) 1 else 3
                while (!inEos && fed < feedMax) {
                    val ii = c.dequeueInputBuffer(0); if (ii < 0) break
                    val b = c.getInputBuffer(ii)
                    val n = if (b != null) e.readSampleData(b, 0) else -1
                    if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                    else { c.queueInputBuffer(ii, 0, n, e.sampleTime, 0); e.advance() }
                    fed++; busy = true
                }
                while (hN < 2 && !outEos) {
                    val oi = c.dequeueOutputBuffer(info, 0)
                    if (oi >= 0) {
                        busy = true
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { outEos = true; eos = true }
                        if (info.size > 0) {
                            val pts = info.presentationTimeUs
                            if (lastDq >= 0) { val d = pts - lastDq; if (d in 4_000L..250_000L) { fd = (fd * 3 + d) / 4; fdUs = fd } }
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
                        presentedPts = p0; presentedUs = p0; afterSeek = false
                        hIdx[0] = hIdx[1]; hPts[0] = hPts[1]; hIdx[1] = hIdx[2]; hPts[1] = hPts[2]; hN--; busy = true
                    }
                }
                if (!busy) {
                    idle++
                    val waitNs = if (!eng.clock.running) 20_000_000L
                        else if (hN >= 1 && hPts[0] > want) min(8_000_000L, max(1_000_000L, (hPts[0] - want) * 1000L - 1_000_000L))
                        else if (idle > 6) 8_000_000L else 2_000_000L
                    LockSupport.parkNanos(waitNs)
                } else idle = 0
            }
        } catch (t: Throwable) {
            if (alive) { failed = true; Diag.warn("decoder gagal (${chain.head})", t); eng.requestRender() }
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ext?.release() }
            CodecBudget.release(lease)
            eng.sourceEnded(this)
        }
    }
}

/** Fallback: MediaMetadataRetriever di thread sendiri (latest-wins). Dipakai saat codec gagal atau budget decoder habis. */
internal class RetSource(private val eng: PreviewEngine, chain: PvChain, private val path: String, private val mw: Int, private val mh: Int) : PvSource(chain) {
    override val oes = false
    override val isHw = false
    override val isProxy = false
    override val label: String get() = "RET"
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

/** raw = true: aw/ah dipakai apa adanya sebagai ukuran area kanvas (preview, ikut animasi rasio); false = dibatasi ke ukuran kanvas proyek (export) */
/** Saklar fitur: false = perilaku lama persis (bila ada yang aneh di perangkat, matikan satu per satu untuk mencari penyebabnya) */
const val ADAPTIVE_PREVIEW_RES = true

class GlStage(val k: Float, val cx: Float, val cy: Float, val aw: Float, val ah: Float, val raw: Boolean = false)

class PreviewEngine(private val ctx: Context, private val audio: AudioSync) {
    val clock = MasterClock()
    @Volatile @set:JvmName("setPausedRaw") var pausedT = 0.0
    @Volatile var onFail: (() -> Unit)? = null
    /** true selama "Preparing" (menunggu audio siap + frame awal semua layer), dipanggil di thread UI */
    @Volatile var onPreparing: ((Boolean) -> Unit)? = null

    private val thread = HandlerThread("SpliceGL", android.os.Process.THREAD_PRIORITY_DISPLAY)
    internal val handler: Handler
    private val mainH = Handler(Looper.getMainLooper())
    @Volatile private var proj: Project? = null
    @Volatile private var stage = GlStage(1f, 0f, 0f, 1000f, 1000f)
    @Volatile private var playGen = 0
    @Volatile private var closing = false
    @Volatile private var suspended = false
    private val missingSet: MutableSet<String> = ConcurrentHashMap.newKeySet<String>()

    // ---- state thread render ----
    private var choreo: Choreographer? = null
    private var egl: EglCore? = null
    private var win: EGLSurface? = null
    private var curSt: SurfaceTexture? = null
    private var glReady = false
    private var vw = 0; private var vh = 0
    private var dirty = true; private var cbPosted = false
    @Volatile private var reqPending = false
    private val srcs = HashMap<String, PvSource>()
    private val srcList = ArrayList<PvSource>()
    private var chains = HashMap<String, PvChain>(); private var chainProj: Project? = null
    private val badPaths = HashMap<String, Long>() // path -> boleh dicoba lagi setelah (uptime ms)
    @Volatile private var liveSrc = 0
    private var lastScan = 0L; private var scanT = -1.0
    private var lastVs = 0L; private var vsync = 16_666_667L
    // batas frame: indeks frame proyek yang terakhir digambar & waktu terkuantisasinya (capT < 0 = pakai waktu jam apa adanya)
    private var capIdx = Long.MIN_VALUE; private var capT = -1.0
    // interval frame yang SEBENARNYA digambar (fps proyek / target thermal bila dibatasi, selain itu vsync); dipakai prefetch mask
    @Volatile private var paceNs = 16_666_667L
    // thermal bertahan 10 dtk setelah level tertinggi terakhir terlihat: status HP sering berkedip 1 <-> 3, dan resolusi tak boleh ikut berkedip (realokasi buffer)
    private var thHold = 0; private var thHoldUntil = 0L
    private fun thermalLevel(now: Long): Int {
        val th = Perf.thermal
        if (th >= thHold || now > thHoldUntil) { thHold = th; thHoldUntil = now + 10_000L }
        return thHold
    }
    // rincian waktu per frame (ns) selama playback, dilaporkan tiap detik di Diag: eval = persiapan + renderFrame, gl = penyerahan perintah GL, swap = menunggu antrean tampil
    private var stN = 0; private var stEval = 0L; private var stGl = 0L; private var stSwap = 0L
    private var stMaxEval = 0L; private var stMaxGl = 0L; private var stMaxSwap = 0L; private var stLayers = 0

    // ---- resolusi adaptif (hanya saat playback; jeda / scrub / export selalu penuh) ----
    private var resScale = 1f; private var resOff = !ADAPTIVE_PREVIEW_RES
    private var resFrames = 0; private var resSlow = 0; private var resGood = 0
    private var resLastDown = 0L; private var resLastUp = 0L; private var resUpFails = 0
    private var sceneFbo = 0; private var sceneTex = 0; private var sceneW = 0; private var sceneH = 0
    private var statFrames = 0; private var statDrops = 0; private var statT = 0L
    private var curNow = 0L
    private var hotSkip = false
    @Volatile private var spinUpAvg = 300.0
    private var hint: PerfHint? = null
    // cache hasil renderFrame untuk frame diam (hanya thread GL)
    private val gpuTimer = GpuTimer()
    private var lsCache: List<Layer>? = null; private var lsP: Project? = null; private var lsT = Double.NaN
    private var lsCe: String? = null; private var lsFid: String? = null; private var lsFm = ""
    private val imgExec = Executors.newSingleThreadExecutor { r -> Thread(r, "SpliceImg").also { it.priority = Thread.MIN_PRIORITY + 1 } }

    // ---- prime-then-play (thread GL) ----
    private var playT = 0.0
    private var audioReady = false
    private var useAudioClock = false
    private var videoPrimed = false
    private var started = false
    private var preparing = false
    private var prepStart = 0L

    private val wl: PowerManager.WakeLock? by lazy {
        runCatching { ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dinduy:play") }.getOrNull()
    }

    private val env = object : CompEnv {
        override fun videoFor(l: Layer): VideoTex? { val ch = chains[l.c.id] ?: return null; return sourceFor(ch, curNow, true) }
        override fun isMissing(l: Layer): Boolean {
            val m = l.c.m; val pth = m?.path
            return if (pth != null) pth in missingSet else (m != null && m.kind != "sample")
        }
        override fun isMissingPath(path: String): Boolean = path in missingSet
        override fun addMissing(path: String) { missingSet.add(path) }
        override fun loadImage(path: String, done: (Bitmap?) -> Unit) {
            if (closing) { done(null); return }
            try {
                imgExec.execute {
                    val b: Bitmap? = try { decodeImage(path, 1536) } catch (e: Throwable) { Diag.warn("decode gambar gagal: $path", e); null }
                    handler.post { done(b) }
                }
            } catch (e: Throwable) { done(null) }
        }
        override fun redraw() { dirty = true; schedule() }
    }
    private val comp = GlCompositor(env)

    private val reqRun = java.lang.Runnable { reqPending = false; dirty = true; schedule() }
    private val wakeRun = java.lang.Runnable { for (i in 0 until srcList.size) srcList[i].wake(); dirty = true; schedule() }
    private val frameCb = Choreographer.FrameCallback { ns -> onVsync(ns) }
    private fun postWake() { handler.post(wakeRun) }
    private val proxyListener: (String) -> Unit = { _ -> if (!closing) postWake() }

    init {
        thread.start(); handler = Handler(thread.looper)
        audio.clock = clock
        ProxyStore.init(ctx)
        ProxyStore.addReadyListener(proxyListener)
        handler.post {
            choreo = Choreographer.getInstance()
            hint = Perf.hint(intArrayOf(android.os.Process.myTid()), 16_000_000L)
        }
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

    /* Draf interaktif: saat parameter / playhead digeser beruntun dan frame-nya berat, gambar sementara di resolusi lebih kecil; begitu jari diam, frame penuh yang tajam digambar ulang. Export tidak tersentuh. */
    @Volatile private var editAt = 0L
    @Volatile private var scrubbing = false
    @Volatile private var measureSharp = false
    private var sharpCostMs = 0f
    private val settleRun = java.lang.Runnable { scrubbing = false; measureSharp = true; dirty = true; schedule() }
    private fun noteEdit() {
        if (clock.running || closing) return
        val now = SystemClock.uptimeMillis()
        if (now - editAt < 250L) scrubbing = true
        editAt = now
        handler.removeCallbacks(settleRun); handler.postDelayed(settleRun, 180L)
    }

    fun setProject(p: Project) { proj = p; audio.setProject(p); noteEdit(); requestRender() }
    fun setPausedT(t: Double) { pausedT = t; noteEdit(); if (!clock.running) { handler.post(wakeRun) } }
    @Volatile private var cropEdit: String? = null
    fun setCropEdit(id: String?) { cropEdit = id; requestRender() }

    /** mode edit efek: id klip + mode ("mask" | "key" | "warp") + latar kotak-kotak (key). Hanya memengaruhi PREVIEW; export tidak pernah memakainya. */
    @Volatile private var fxEditId: String? = null
    @Volatile private var fxEditMode = ""
    @Volatile private var fxChecker = false
    fun setFxEdit(id: String?, mode: String, checker: Boolean) { fxEditId = id; fxEditMode = mode; fxChecker = checker; requestRender() }

    private class PickReq(val id: String, val x: Float, val y: Float, val cb: (Int?) -> Unit)
    @Volatile private var pickReq: PickReq? = null
    /** Eyedropper: warna ASLI media (sebelum key / mask / crop) di titik layar (x, y). Hasil di thread UI; null = transparan / di luar. Permintaan terbaru menang. */
    fun pickColor(id: String, x: Float, y: Float, cb: (Int?) -> Unit) { pickReq = PickReq(id, x, y, cb); requestRender() }

    private fun doPick(p: Project, ls: List<Layer>, q: PickReq): Int? {
        val l = ls.firstOrNull { it.c.id == q.id } ?: return null
        val kFx = l.fx; val kCp = l.cp; val kO = l.o; val kEfx = l.efx; val kGfx = l.gfx; val kBm = l.bm
        try {
            l.fx = null; l.cp = null; l.o = 1.0; l.efx = null; l.gfx = emptyList(); l.bm = BM_NORMAL
            comp.render(p.copy(canvas = p.canvas.copy(bg = 0)), listOf(l), stage, vw, vh)
            val cx = Math.round(q.x).coerceIn(1, max(2, vw - 2)); val cy = (vh - 1 - Math.round(q.y)).coerceIn(1, max(2, vh - 2))
            val buf = java.nio.ByteBuffer.allocateDirect(3 * 3 * 4).order(java.nio.ByteOrder.nativeOrder())
            GLES20.glReadPixels(cx - 1, cy - 1, 3, 3, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            var r = 0; var g = 0; var b = 0; var a = 0
            for (i in 0 until 9) { r += buf.get(i * 4).toInt() and 0xFF; g += buf.get(i * 4 + 1).toInt() and 0xFF; b += buf.get(i * 4 + 2).toInt() and 0xFF; a += buf.get(i * 4 + 3).toInt() and 0xFF }
            if (a < 9 * 24) return null
            val af = a / 9f / 255f
            fun un(v: Int) = ((v / 9f) / 255f / af).coerceIn(0f, 1f)
            return (0xFF shl 24) or ((un(r) * 255).toInt() shl 16) or ((un(g) * 255).toInt() shl 8) or (un(b) * 255).toInt()
        } finally { l.fx = kFx; l.cp = kCp; l.o = kO; l.efx = kEfx; l.gfx = kGfx; l.bm = kBm }
    }
    fun setStage(k: Float, cx: Float, cy: Float, aw: Float, ah: Float) { stage = GlStage(k, cx, cy, aw, ah, true); requestRender() }

    /**
     * Zoom / geser editor titik: geometri baru digambar SEKARANG di thread GL, tidak menunggu vsync thread GL berikutnya.
     * Sebelumnya frame GL baru muncul 1-2 vsync setelah overlay titik / garis (overlay digambar di frame UI yang sama dengan sentuhan), jadi titik
     * "mendahului" shape. Dengan gambar langsung, frame GL hampir selalu siap sebelum RenderThread mengambil tekstur frame ini.
     * Hanya saat jeda (saat putar, vsync yang sudah berjalan yang menggambar). Beberapa panggilan berturut-turut digabung: yang terakhir yang dipakai.
     */
    @Volatile private var nowPending = false
    private val nowRun = java.lang.Runnable {
        nowPending = false
        if (closing) return@Runnable
        if (suspended || clock.running) { dirty = true; schedule(); return@Runnable }
        dirty = false
        try { drawFrame(0L, false) } catch (t: Throwable) { Diag.warn("draw gagal", t) }
    }
    fun setStageNow(k: Float, cx: Float, cy: Float, aw: Float, ah: Float) {
        stage = GlStage(k, cx, cy, aw, ah, true)
        if (closing) return
        if (clock.running) { requestRender(); return }
        if (!nowPending) { nowPending = true; handler.postAtFrontOfQueue(nowRun) }
    }
    /** true selama jari memegang zoom / geser tampilan titik: raster shape / teks tidak dibangun ulang tiap perubahan skala (lihat GlCompositor.rasterFor) */
    fun setViewBusy(b: Boolean) { comp.viewBusy = b; if (!b) requestRender() }
    fun markMissing(path: String, ok: Boolean) { if (ok) missingSet.remove(path) else missingSet.add(path); requestRender() }
    fun ensureProxies(p: Project) {
        val keep = ArrayList<String>()
        for (c in p.leafClips()) {
            val m = c.m; val pth = m?.path
            if (m != null && pth != null && (m.kind == "video" || m.kind == "audio")) { ProxyStore.request(ctx, pth); keep.add(pth) }
        }
        ProxyStore.pin(keep)
    }

    /** Export sedang jalan: lepas semua decoder dan berhenti menggambar (layar menahan frame terakhir). */
    fun setSuspended(on: Boolean) {
        suspended = on
        handler.post { if (on) { dropAll() } else { dirty = true; schedule() } }
    }

    private fun setPreparing(b: Boolean) {
        if (preparing == b) return
        preparing = b
        val cb = onPreparing; if (cb != null) mainH.post { cb(b) }
    }

    fun play(p: Project, t: Double) {
        proj = p; clock.stop(t); pausedT = t
        val g = ++playGen
        audio.setProject(p)
        handler.post {
            if (g != playGen || closing) return@post
            playT = t; audioReady = false; useAudioClock = false; videoPrimed = false; started = false
            prepStart = SystemClock.uptimeMillis(); setPreparing(true)
            for (i in 0 until srcList.size) srcList[i].wake()
            dirty = true; schedule()
            audio.prepare(p, t, g) { clockFromAudio ->
                handler.post { if (g == playGen && !closing) { audioReady = true; useAudioClock = clockFromAudio; tryGo(g) } }
            }
            primePoll(g)
            handler.postDelayed({ if (g == playGen && !started && !closing) { Diag.log("prime timeout, mulai paksa (audio=$audioReady video=$videoPrimed)"); go(g) } }, 1500L)
        }
    }

    private fun primePoll(g: Int) {
        if (g != playGen || closing || started) return
        val p = proj
        if (p == null || primedAll(p, playT)) { videoPrimed = true; tryGo(g); return }
        handler.postDelayed({ primePoll(g) }, 8L)
    }

    private fun primedAll(p: Project, t: Double): Boolean {
        ensureChains(p)
        val now = SystemClock.uptimeMillis(); curNow = now
        var ok = true
        for (l in renderFrame(p, t)) {
            val m = l.c.m
            if (l.c.type != "media" || m == null || m.kind != "video") continue
            val pth = m.path
            if (pth == null || pth in missingSet) continue
            val ch = chains[l.c.id] ?: continue
            val s = sourceFor(ch, now, true) ?: continue
            if (!s.primedFor(t)) ok = false
        }
        return ok
    }

    private fun tryGo(g: Int) { if (g == playGen && !started && audioReady && videoPrimed) go(g) }

    private fun go(g: Int) {
        if (g != playGen || started || closing) return
        started = true
        Diag.lastPrepareMs = SystemClock.uptimeMillis() - prepStart
        runCatching { val w = wl; if (w != null && !w.isHeld) w.acquire(10 * 60_000L) }
        Perf.playing = true
        if (useAudioClock && audioReady) {
            audio.go(g) { handler.post { if (g == playGen) { setPreparing(false); dirty = true; schedule() } } }
        } else {
            audio.go(g) { }
            clock.start(playT); setPreparing(false); dirty = true; schedule()
        }
    }

    /** Hentikan clock; mengembalikan waktu terakhir jika sedang jalan, selain itu null. */
    fun pause(): Double? {
        playGen++
        val was = clock.running
        val t = if (was) clock.now() else pausedT
        audio.stop()
        clock.stop(t)
        Perf.playing = false
        runCatching { val w = wl; if (w != null && w.isHeld) w.release() }
        handler.post { started = false; setPreparing(false) }
        if (was) { pausedT = t; requestRender(); return t }
        return null
    }

    fun hold() { handler.post { dropAll(); dirty = true } }
    fun unhold() { handler.post { dirty = true; schedule() } }
    fun trim() { handler.post { val now = SystemClock.uptimeMillis(); var i = srcList.size - 1; while (i >= 0) { if (now - srcList[i].lastUse > 800L) dropSource(srcList[i]); i-- }; comp.clearCaches() } }

    fun release() {
        if (closing) return
        closing = true; playGen++; clock.stop(pausedT); Perf.playing = false
        ProxyStore.removeReadyListener(proxyListener)
        runCatching { val w = wl; if (w != null && w.isHeld) w.release() }
        handler.post {
            dropAll(); runCatching { comp.clearCaches() }
            val t0 = SystemClock.uptimeMillis()
            fun finish() {
                if (liveSrc > 0 && SystemClock.uptimeMillis() - t0 < 1500L) { handler.postDelayed({ finish() }, 20); return }
                releaseWin(); runCatching { comp.release() }
                runCatching { egl?.release() }; egl = null; glReady = false
                hint?.close()
                thread.quitSafely()
            }
            finish()
        }
        imgExec.shutdown()
    }

    internal fun requestRender() { if (!reqPending && !closing) { reqPending = true; handler.post(reqRun) } }
    internal fun noteSpinUp(ms: Long) { spinUpAvg = spinUpAvg * 0.7 + ms * 0.3 }
    private fun lookahead(): Double = (spinUpAvg * 2.0 / 1000.0 + 0.5).coerceIn(1.0, 4.0)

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

    /** Dibuang TANPA menahan thread UI; jendela EGL dilepas di GL thread, SurfaceTexture dirilis di sana juga. */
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
        comp.init()
        glReady = true
        Diag.log("GL siap, budget decoder avc=${CodecBudget.limit(CodecBudget.Kind.DEC, "avc")} kapasitas=${"%.2f".format(DeviceCaps.decodeUnits)}")
    }

    private fun fail(t: Throwable) {
        Diag.warn("GL gagal", t)
        val f = onFail; if (f != null) mainH.post { f() }
    }

    private fun resetGl() {
        Diag.warn("EGL context hilang, membangun ulang")
        val s = curSt
        dropAll(); comp.resetState(); gpuTimer.reset(); sceneFbo = 0; sceneTex = 0; sceneW = 0; sceneH = 0
        runCatching { win = null; egl?.release() }; egl = null; glReady = false
        if (s != null) attach(s, vw, vh)
    }

    // ================= vsync loop =================

    private fun schedule() {
        val c = choreo ?: return
        if (!cbPosted && !closing) { cbPosted = true; c.postFrameCallback(frameCb) }
    }

    /**
     * Resolusi adaptif: bila banyak vsync terlewat selama playback (proyek berat), preview dirender ke buffer lebih kecil lalu diperbesar dengan blit linear.
     * Beban GPU (isi piksel) turun kuadratnya: 0,64x = ~41% piksel, 0,5x = 25%. Naik lagi pelan-pelan saat lancar; bila naik langsung jatuh lagi, jeda
     * sebelum mencoba lagi dilipatgandakan. Jeda / scrub / export tidak pernah memakainya (tepat dan tajam).
     */
    private fun resFloor(): Float = if (thHold >= 2) .4f else .5f   // saat panas, boleh lebih kasar
    private fun adaptRes(d: Long, pace: Long, tick: Boolean) {
        if (resOff) return
        if (d > pace * 3 / 2) resSlow++      // terlambat dibanding interval frame yang dituju (vsync, atau fps proyek bila dibatasi)
        if (!tick) return                    // vsync yang sengaja dilewati pembatas frame tidak dihitung sebagai frame
        resFrames++
        if (resFrames < 30 && resSlow < 6) return   // transisi pendek: turun segera, tidak menunggu 30 frame
        val now = SystemClock.uptimeMillis()
        val slow = resSlow; resFrames = 0; resSlow = 0
        if (slow >= 6) {
            resGood = 0
            if (resScale > resFloor()) {
                if (now - resLastUp < 4_000L) resUpFails = min(resUpFails + 1, 4)
                resScale = max(resFloor(), resScale * .8f); resLastDown = now
                Diag.log("resolusi preview turun ke ${"%.2f".format(resScale)} ($slow dari 30 vsync terlewat)")
            }
        } else if (slow == 0 && resScale < 1f) {
            resGood++
            if (resGood >= 4 && now - resLastDown >= (4_000L shl resUpFails)) {
                resScale = min(1f, resScale / .8f); if (resScale > .97f) resScale = 1f
                resLastUp = now; resGood = 0
                Diag.log("resolusi preview naik ke ${"%.2f".format(resScale)}")
            }
        } else resGood = 0
    }

    private fun ensureScene(w: Int, h: Int): Boolean {
        if (sceneFbo != 0 && sceneW == w && sceneH == h) return true
        return try {
            val ids = IntArray(1)
            if (sceneTex == 0) { GLES20.glGenTextures(1, ids, 0); sceneTex = ids[0] }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneTex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR); GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE); GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            if (sceneFbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); sceneFbo = ids[0] }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, sceneTex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (ok) { sceneW = w; sceneH = h }
            ok
        } catch (t: Throwable) { false }
    }

    /** Gambar frame ke buffer berukuran `s` x layar, lalu perbesar ke layar. false = tidak bisa (pemanggil menggambar penuh; fitur dimatikan). */
    private fun renderScaled(p: Project, ls: List<Layer>, s: Float): Boolean {
        val sw = max(16, (vw * s).toInt()); val sh = max(16, (vh * s).toInt())
        if (!ensureScene(sw, sh)) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0); resOff = true; resScale = 1f; Diag.warn("resolusi adaptif dimatikan: buffer adegan gagal"); return false }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, sceneFbo)
        val st0 = stage
        comp.render(p, ls, GlStage(st0.k * s, st0.cx * s, st0.cy * s, st0.aw, st0.ah, st0.raw), sw, sh)
        GLES20.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, sceneFbo)
        GLES20.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, vw, vh); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES30.glBlitFramebuffer(0, 0, sw, sh, 0, 0, vw, vh, GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_LINEAR)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return true
    }

    private fun onVsync(ns: Long) {
        cbPosted = false
        if (closing) return
        val running = clock.running
        // Batas frame: layar 120 Hz + proyek 60 / 30 fps tidak perlu digambar tiap vsync. Dulu GPU bekerja 2-4x lebih banyak dari yang terlihat
        // (diag: fps=69 drop=50 = 119 vsync/dtk di layar 120 Hz) dan ritme frame tidak rata. Sekarang digambar sekali per frame proyek, pada
        // waktu frame itu (k / fps) = persis waktu yang dipakai export. Hanya bila layar jelas lebih cepat dari fps proyek; selain itu tiap vsync digambar.
        val thl = if (running) thermalLevel(SystemClock.uptimeMillis()) else 0
        val pfps = thermalFps(proj?.fps ?: 0, if (proj?.id == BENCH_ID) 0 else thl)   // benchmark: termal dicatat, tidak membatasi fps
        val capOn = running && pfps in 1..239 && vsync < 1_000_000_000L / pfps * 5 / 6
        val pace = if (capOn) 1_000_000_000L / pfps else vsync
        paceNs = pace
        // Interval pembaruan UI (playhead / timeline / inspektur) selama playback: tidak pernah lebih cepat dari frame preview yang benar-benar digambar saat HP panas,
        // dan <= 30 fps saat preview sedang berat (resolusi adaptif turun). Tiap pembaruan merekomposisi dan menggambar ulang timeline di rendering UI yang berbagi GPU / CPU
        // dengan preview; diag: preview layar penuh (tanpa timeline) lancar, dengan timeline patah.
        Perf.uiMinNs = if (!running) 0L else if (thl >= 2) max(33_333_333L, pace) else if (!resOff && resScale < .99f) 33_333_333L else 0L
        var d = -1L
        if (running && lastVs != 0L) {
            d = ns - lastVs
            if (d > pace * 3 / 2) statDrops += (d / pace - 1).toInt() else if (d < vsync && d > 4_000_000L) vsync = d
        }
        if (!running) { resFrames = 0; resSlow = 0 }
        lastVs = if (running) ns else 0L
        var skip = false   // (panas: ditangani target fps thermalFps + batas resolusi thermalResCap, bukan lagi "lewati tiap vsync ganjil" yang tak berefek di layar 120 Hz)
        capT = -1.0
        if (!running) capIdx = Long.MIN_VALUE
        else if (capOn && !skip) {   // dirty (frame video baru dsb.) tidak boleh menembus batas fps saat playback
            val idx = frameCapIdx(clock.now(ns) * pfps, capIdx)
            if (idx != null) { capIdx = idx; capT = idx.toDouble() / pfps } else skip = true
        }
        if (d >= 0L) adaptRes(d, pace, !skip)
        if ((running || dirty) && !skip && !suspended) {
            dirty = false
            val w0 = System.nanoTime()
            try { drawFrame(ns, running) } catch (t: Throwable) { Diag.warn("draw gagal", t) }
            hint?.report(System.nanoTime() - w0)
            if (running) statFrames++
        }
        if (running || preparing) {
            schedule()
            val now = SystemClock.uptimeMillis()
            if (now - statT >= 1000L) { logStats(now); statT = now; statFrames = 0; statDrops = 0 }
        }
    }

    private fun logStats(now: Long) {
        var hw = 0; var rc = 0; var pr = 0; var dd = 0; var drift = 0
        val names = ArrayList<String>()
        val ck = clock.now()
        for (i in 0 until srcList.size) {
            val s = srcList[i]; if (s.isHw) hw++ else rc++
            pr += s.presented; dd += s.dropped; s.presented = 0; s.dropped = 0
            names.add(s.label + ":" + s.chain.head)
            if (s.presentedUs >= 0L) { val dm = (((s.chain.srcAt(ck) * 1_000_000.0).toLong() - s.presentedUs) / 1000L).toInt(); if (abs(dm) > abs(drift)) drift = dm }
        }
        Log.i(LOGT, "fps=$statFrames drop=$statDrops dec=$hw ret=$rc decPresent=$pr decDrop=$dd drift=${drift}ms audio=${Diag.audioMode} underruns=${Diag.audioUnderruns} proxy=${ProxyStore.summary()}")
        if (stN > 0) {
            fun ms(v: Long) = String.format("%.1f", v / 1e6)
            Diag.frameLine = "n=$stN eval=${ms(stEval / stN)}/${ms(stMaxEval)} gl=${ms(stGl / stN)}/${ms(stMaxGl)} swap=${ms(stSwap / stN)}/${ms(stMaxSwap)} ms (rata2/maks) layers=$stLayers " +
                "scale=${String.format("%.2f", if (resOff) 1f else min(resScale, thermalResCap(thHold)))} pace=${String.format("%.1f", paceNs / 1e6)}ms thermalHold=$thHold ${comp.pathStats()}"
        }
        stN = 0; stEval = 0L; stGl = 0L; stSwap = 0L; stMaxEval = 0L; stMaxGl = 0L; stMaxSwap = 0L
        Diag.stats.value = Diag.Stats(statFrames, statDrops, hw, CodecBudget.limit(CodecBudget.Kind.DEC, "avc"), names, Diag.audioUnderruns, drift,
            Diag.audioMode, if (clock.audioDriven) "audio" else "system", Perf.thermal, Diag.lastPrepareMs)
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

    private var preEvictAt = 0L
    /** Layer yang sedang tampil lebih penting daripada preroll: lepas sumber HW yang tidak sedang digambar. */
    private fun evictPreroll(now: Long): Boolean {
        var best: PvSource? = null
        for (i in 0 until srcList.size) {
            val s = srcList[i]
            if (!s.isHw || now - s.lastDraw < 600L) continue
            val b = best
            if (b == null || s.lastDraw < b.lastDraw) best = s
        }
        val v = best ?: return false
        preEvictAt = now; dropSource(v); return true
    }

    private fun register(s: PvSource, ch: PvChain, now: Long): PvSource {
        s.key = ch.head; s.lastUse = now; srcs[ch.head] = s; srcList.add(s); liveSrc++
        Diag.log("sumber ${s.label} dibuat ${ch.head}: aktif=${hwCount()}")
        return s
    }

    internal fun sourceEnded(s: PvSource) { handler.post { runCatching { s.glRelease() }; liveSrc-- } }

    private fun tryHw(ch: PvChain, path: String, isProxy: Boolean, now: Long, needNow: Boolean): PvSource? {
        val mime = if (isProxy) "video/avc" else (ProxyStore.cachedProbe(ch.path)?.mime?.takeIf { it.isNotEmpty() } ?: "video/avc")
        val px = ch.mw.toLong() * ch.mh
        val holder = arrayOfNulls<PvSource>(1)
        fun grab(): CodecBudget.Lease? = CodecBudget.acquire(CodecBudget.Owner.PREVIEW, CodecBudget.Kind.DEC, mime, px, "pv:" + ch.head) {
            val s = holder[0]; if (s != null) handler.post { dropSource(s) }
        }
        var lease = grab()
        if (lease == null && evictOne(now, true)) lease = grab()
        if (lease == null && needNow && evictPreroll(now)) lease = grab()
        if (lease == null) return null
        return try {
            val s = HwSource(this, ch, path, lease, isProxy); holder[0] = s
            register(s, ch, now)
        } catch (e: Throwable) {
            CodecBudget.release(lease)
            Diag.warn("HwSource gagal", e); badPaths[ch.path] = now + 5_000L; null
        }
    }

    private fun sourceFor(ch: PvChain, now: Long, allowRet: Boolean): PvSource? {
        if (suspended) return null
        var ex = srcs[ch.head]
        // id klip tetap sama setelah Replace, tetapi file-nya beda: decoder lama tidak boleh dipakai lagi
        if (ex != null && ex.chain.path != ch.path) { dropSource(ex); ex = null }
        if (ex != null) {
            if (!ex.failed) { ex.chain = ch; ex.lastUse = now; if (allowRet) ex.lastDraw = now; return ex }
            if (ex.isHw) badPaths[ch.path] = now + 5_000L // sementara: coba lagi 5 dtk lagi, bukan permanen
            dropSource(ex)
            if (!ex.isHw) return null
        }
        val orig = ch.path
        val bt = badPaths[orig]
        if (bt == null || now > bt) {
            if (bt != null) badPaths.remove(orig)
            val prox = ProxyStore.lookup(orig)
            val s = tryHw(ch, prox ?: orig, prox != null, now, allowRet)
            if (s != null) { if (allowRet) s.lastDraw = now; return s }
            // slot baru saja dibebaskan dari preroll: tunggu sebentar, jangan jatuh ke decoder software
            if (now - preEvictAt < 300L) return null
        }
        if (!allowRet) return null
        if (!retrieverMayStart(clock.running, badPaths[orig] != null)) return null
        var rc = 0; for (i in 0 until srcList.size) if (!srcList[i].isHw) rc++
        if (rc >= MAX_SOFT_SRC && !evictOne(now, false)) return null
        val sc = if (ch.mw > 0 && ch.mh > 0) min(1.0, 640.0 / max(ch.mw, ch.mh)) else 0.0
        return try { register(RetSource(this, ch, orig, (ch.mw * sc).roundToInt(), (ch.mh * sc).roundToInt()), ch, now) }
        catch (e: Throwable) { null }
    }

    private fun ensureChains(p: Project) {
        if (p !== chainProj) {
            chains = buildChains(p); chainProj = p; lastScan = 0L; comp.prune(p)
            var i = srcList.size - 1
            while (i >= 0) { val s = srcList[i]; val n = chains[s.key]; if (n != null && n.path != s.chain.path) dropSource(s); i-- }
        }
    }

    private fun scanPreroll(p: Project, t: Double, now: Long) {
        val look = lookahead()
        for (c in p.leafClips().asReversed()) {   // lapisan terbawah (video utama) dapat slot lebih dulu
            val m = c.m ?: continue
            if (c.type != "media" || m.kind != "video") continue
            var st = c.start; val ct = c.trans
            if (ct != null && ct.type != "none") st -= ct.dur / 2
            if (st > t && st - t <= look) { val ch = chains[c.id] ?: continue; sourceFor(ch, now, false) }
        }
        var i = srcList.size - 1
        while (i >= 0) {
            val s = srcList[i]
            if (now - s.lastUse > (if (clock.running) 5000L else 45000L)) dropSource(s)   // saat pause tetap hangat: play berikutnya tidak spin-up decoder dari nol
            // titik aman: proxy sudah siap -> alihkan sumber yang masih memakai file asli (saat pause, atau layer sedang tak dipakai)
            else if (s.isHw && !s.isProxy && ProxyStore.lookup(s.chain.path) != null && (!clock.running || now - s.lastUse > 250L)) {
                Diag.log("mengalihkan ${s.chain.head} ke proxy"); dropSource(s)
            }
            i--
        }
    }

    // ================= penggambaran =================

    private fun drawFrame(ns: Long, running: Boolean) {
        val e = egl
        if (!glReady || e == null) return
        val q0 = System.nanoTime(); var q1 = q0; var q2 = q0; var nLayers = 0
        val p = proj
        val now = SystemClock.uptimeMillis(); curNow = now
        val t = if (running) { val q = capT; if (q >= 0.0) q else clock.now(ns) } else pausedT
        if (p != null) {
            ensureChains(p)
            if (now - lastScan > 120L || (!running && t != scanT)) { scanPreroll(p, t, now); lastScan = now; scanT = t }
        }
        val qv = System.nanoTime()
        for (i in 0 until srcList.size) srcList[i].prepare()
        val qe = System.nanoTime()
        val w = win
        if (w == null || vw <= 0 || vh <= 0) return
        if (p != null) {
            val ce = cropEdit; val fid = fxEditId; val fmode = fxEditMode
            // Saat jeda, frame yang sama (proyek sama, waktu sama, mode edit sama) tidak dievaluasi ulang: zoom / geser stage, overlay titik, dan
            // pergantian seleksi memicu puluhan redraw per detik, dan renderFrame membuat ulang semua Layer + efek + gaya + cakupan mask tiap kali.
            val cached = lsCache
            val ls: List<Layer> = if (!running && cached != null && p === lsP && t == lsT && ce == lsCe && fid == lsFid && fmode == lsFm) cached
            else renderFrame(p, t).also { lsCache = it; lsP = p; lsT = t; lsCe = ce; lsFid = fid; lsFm = fmode }
            // mode edit crop: layer yang sedang di-crop digambar UTUH (overlay UI menggelapkan bagian di luar bingkai)
            if (ce != null) for (l in ls) if (l.c.id == ce) l.cp = null
            // edit mask: warp dimatikan (overlay mask menggambar di ruang gambar asli); hantu menunjukkan bagian yang terpotong
            if (fid != null && fmode == "mask") for (l in ls) if (l.c.id == fid) l.fx?.warp = null
            comp.ghostId = if (fid != null && fmode == "mask") fid else null
            comp.checker = fid != null && fmode == "key" && fxChecker
            val pq = pickReq
            if (pq != null) { pickReq = null; val argb = runCatching { doPick(p, ls, pq) }.getOrNull(); mainH.post { pq.cb(argb) } }
            // gambar gagal di tengah jalan bisa meninggalkan Layer yang termutasi (opacity / mask sementara): buang cache supaya tidak ikut ke frame berikutnya
            comp.frameDt = paceNs / 1_000_000_000.0   // jarak ke frame BERIKUTNYA yang benar-benar digambar (prefetch mask)
            q1 = System.nanoTime()
            nLayers = ls.size
            val bench = running && p.id == BENCH_ID
            if (bench) {
                BenchLog.begin(t)
                BenchLog.stage(ST_PREROLL, qv - q0); BenchLog.stage(ST_VIDEO, qe - qv); BenchLog.stage(ST_EVAL, q1 - qe)
                gpuTimer.begin()
            }
            try {
                val rs = if (running && !resOff && p.id != BENCH_ID) min(resScale, thermalResCap(thHold))
                    else if (!running && !resOff && scrubbing && sharpCostMs > 18f) kotlin.math.sqrt(16f / sharpCostMs).coerceIn(.5f, 1f) else 1f
                val measure = !running && measureSharp && rs >= .99f
                val m0 = if (measure) { GLES20.glFinish(); System.nanoTime() } else 0L
                if (rs >= .99f || !renderScaled(p, ls, rs)) comp.render(p, ls, stage, vw, vh)
                if (measure) { GLES20.glFinish(); sharpCostMs = (System.nanoTime() - m0) / 1e6f; measureSharp = false }
            } catch (t2: Throwable) { lsCache = null; throw t2 }
            finally { if (bench) gpuTimer.end() }
            q2 = System.nanoTime()
        }
        else { GLES20.glViewport(0, 0, vw, vh); GLES20.glDisable(GLES20.GL_SCISSOR_TEST); GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT) }
        if (!e.swap(w)) {
            val err = EGL14.eglGetError()
            if (err == EGL14.EGL_CONTEXT_LOST) resetGl()
            else { Diag.warn("swap gagal 0x" + Integer.toHexString(err)); releaseWin() }
        }
        if (running) {
            val q3 = System.nanoTime(); val a = q1 - q0; val b = q2 - q1; val c = q3 - q2
            stN++; stEval += a; stGl += b; stSwap += c; stLayers = nLayers
            if (p?.id == BENCH_ID) BenchLog.end(b, c, nLayers, Perf.thermal)
            if (a > stMaxEval) stMaxEval = a; if (b > stMaxGl) stMaxGl = b; if (c > stMaxSwap) stMaxSwap = c
        }
    }
}
