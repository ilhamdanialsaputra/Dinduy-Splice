package id.dinduy.splice

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import kotlin.math.max

/* =====================================================================================
 * CodecBudget.kt — infrastruktur bersama: anggaran codec tunggal, kemampuan perangkat,
 * diagnostik, status performa (thermal, ADPF).
 * ===================================================================================== */

/** Ukuran beban: 1.0 = 1080p30. */
fun loadUnits(w: Int, h: Int, fps: Double): Double =
    (w.toDouble() * h * max(fps, 24.0)) / (1920.0 * 1080.0 * 30.0)

/** Nama mime singkat: avc / hevc / vp9 / av1 / vp8 / audio / lainnya apa adanya. */
fun mimeKey(mime: String): String = when {
    mime.equals("video/avc", true) -> "avc"
    mime.equals("video/hevc", true) -> "hevc"
    mime.contains("vp9", true) -> "vp9"
    mime.contains("vp8", true) -> "vp8"
    mime.contains("av01", true) || mime.contains("av1", true) -> "av1"
    mime.startsWith("audio/", true) -> "audio"
    else -> mime.lowercase()
}

private fun mimeFull(key: String): String = when (key) {
    "avc" -> "video/avc"
    "hevc" -> "video/hevc"
    "vp9" -> "video/x-vnd.on2.vp9"
    "vp8" -> "video/x-vnd.on2.vp8"
    "av1" -> "video/av01"
    else -> key
}

/** Kemampuan decode HW perangkat (dihitung sekali). */
object DeviceCaps {
    /** Kapasitas decode HW dalam satuan 1080p30 (sudah dikalikan faktor praktis 0.6). */
    val decodeUnits: Double by lazy { compute() * 0.6 }

    private fun unitsOf(vc: MediaCodecInfo.VideoCapabilities): Double {
        var u = 0.0
        val tests = arrayOf(
            intArrayOf(1280, 720, 30), intArrayOf(1920, 1080, 30), intArrayOf(1920, 1080, 60),
            intArrayOf(3840, 2160, 30), intArrayOf(3840, 2160, 60),
        )
        val units = doubleArrayOf(0.44, 1.0, 2.0, 4.0, 8.0)
        var viaPoints = false
        try {
            val pps = vc.supportedPerformancePoints
            if (pps != null && pps.isNotEmpty()) {
                viaPoints = true
                for (i in tests.indices) {
                    val probe = MediaCodecInfo.VideoCapabilities.PerformancePoint(tests[i][0], tests[i][1], tests[i][2])
                    var covered = false
                    for (pp in pps) { if (pp.covers(probe)) { covered = true; break } }
                    if (covered) u = max(u, units[i])
                }
            }
        } catch (e: Throwable) { Log.w(LOGT, "performance points gagal: ${e.message}") }
        if (!viaPoints || u <= 0.0) {
            for (i in tests.indices) {
                val ok = try { vc.areSizeAndRateSupported(tests[i][0], tests[i][1], tests[i][2].toDouble()) } catch (e: Throwable) { false }
                if (ok) u = max(u, units[i])
            }
        }
        return u
    }

    private fun compute(): Double {
        var best = 0.0
        try {
            for (ci in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (ci.isEncoder || ci.isSoftwareOnly) continue
                for (mime in arrayOf("video/avc", "video/hevc")) {
                    if (!ci.supportedTypes.contains(mime)) continue
                    val vc = ci.getCapabilitiesForType(mime).videoCapabilities ?: continue
                    best = max(best, unitsOf(vc))
                }
            }
        } catch (e: Throwable) { Log.w(LOGT, "DeviceCaps gagal: ${e.message}") }
        return if (best <= 0.0) 2.0 else best
    }

    /** Apakah encoder HW sanggup (ukuran + fps)? */
    fun encoderSupports(w: Int, h: Int, fps: Int): Boolean {
        try {
            var any = false
            for (ci in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (!ci.isEncoder || !ci.supportedTypes.contains("video/avc")) continue
                any = true
                val vc = ci.getCapabilitiesForType("video/avc").videoCapabilities ?: continue
                if (vc.isSizeSupported(w, h) && vc.areSizeAndRateSupported(w, h, fps.toDouble())) return true
            }
            return !any // tidak ada encoder avc sama sekali: biarkan gagal dengan pesan sendiri
        } catch (e: Throwable) { return true }
    }
}

/**
 * Satu-satunya pintu pembukaan codec. Per-mime dan global; prioritas export > preview > proxy.
 * Beban piksel hanya dicatat (gerbang proxy yang memutuskan), jumlah instance adalah batas keras.
 */
object CodecBudget {
    enum class Owner(val prio: Int) { PROXY(1), PREVIEW(2), EXPORT(3) }
    enum class Kind { DEC, ENC }

    class Lease internal constructor(
        val id: Long, val owner: Owner, val kind: Kind, val key: String, val pixels: Long, val tag: String,
        internal val onRevoke: (() -> Unit)?,
    ) {
        @Volatile var revoked = false
        val since: Long = SystemClock.elapsedRealtime()
    }

    private val lock = Any()
    private val leases = ArrayList<Lease>()
    private var seq = 0L
    private val limitCache = HashMap<String, Int>()

    private fun rawLimit(kind: Kind, key: String): Int {
        if (key == "audio") return 6
        var best = 0
        try {
            val full = mimeFull(key)
            for (ci in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (ci.isEncoder != (kind == Kind.ENC)) continue
                if (ci.isSoftwareOnly) continue
                if (!ci.supportedTypes.contains(full)) continue
                best = max(best, ci.getCapabilitiesForType(full).maxSupportedInstances)
            }
        } catch (e: Throwable) { Log.w(LOGT, "limit codec gagal: ${e.message}") }
        if (best <= 0) best = if (kind == Kind.ENC) 3 else 5
        return if (kind == Kind.DEC) (best - 2).coerceIn(2, 12) else (best - 1).coerceIn(1, 6)
    }

    fun limit(kind: Kind, key: String): Int = synchronized(limitCache) {
        limitCache.getOrPut(kind.name + key) { rawLimit(kind, key) }
    }

    private fun countLocked(kind: Kind, key: String?): Int {
        var n = 0
        for (l in leases) if (l.kind == kind && (key == null || l.key == key)) n++
        return n
    }

    private fun fitsLocked(kind: Kind, key: String): Boolean {
        if (key == "audio") return countLocked(kind, "audio") < limit(kind, key)
        val perMime = countLocked(kind, key) < limit(kind, key)
        // batas global: semua mime video berbagi hardware yang sama
        var glob = 0; for (l in leases) if (l.kind == kind && l.key != "audio") glob++
        val globLimit = max(limit(kind, "avc"), limit(kind, key))
        return perMime && glob < globLimit
    }

    /** Minta slot codec. Null = tidak ada jatah (pemanggil menunggu / mencoba lagi, BUKAN gagal permanen). */
    private val deniedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun acquire(owner: Owner, kind: Kind, mime: String, pixels: Long, tag: String, onRevoke: (() -> Unit)? = null): Lease? {
        val key = mimeKey(mime)
        val victims = ArrayList<Lease>()
        var got: Lease? = null
        synchronized(lock) {
            if (!fitsLocked(kind, key)) {
                val cand = leases.filter { it.kind == kind && it.owner.prio < owner.prio && (it.key == key || key != "audio" && it.key != "audio") }
                    .sortedWith(compareBy({ it.owner.prio }, { it.id }))
                for (v in cand) {
                    if (fitsLocked(kind, key)) break
                    leases.remove(v); v.revoked = true; victims.add(v)
                }
            }
            if (fitsLocked(kind, key)) {
                got = Lease(++seq, owner, kind, key, pixels, tag, onRevoke)
                leases.add(got!!)
            }
        }
        for (v in victims) {
            Diag.log("budget: ${v.owner} ${v.tag} dicabut untuk ${owner} $tag")
            try { v.onRevoke?.invoke() } catch (e: Throwable) { Log.w(LOGT, "onRevoke gagal: ${e.message}") }
        }
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (got == null && nowMs - (deniedAt[tag] ?: 0L) > 2000L) { deniedAt[tag] = nowMs; Diag.log("budget: ${owner} ${kind} $key ditolak ($tag): penuh ${countLocked2(kind, key)}/${limit(kind, key)}") }
        return got
    }

    private fun countLocked2(kind: Kind, key: String): Int = synchronized(lock) { countLocked(kind, key) }

    fun release(l: Lease?) { if (l == null) return; synchronized(lock) { leases.remove(l) } }

    fun countOf(owner: Owner, kind: Kind): Int = synchronized(lock) { leases.count { it.owner == owner && it.kind == kind } }
    fun total(kind: Kind): Int = synchronized(lock) { countLocked(kind, null) }

    /** Beban decode piksel milik preview (satuan 1080p30) — hanya untuk diagnostik. */
    fun previewPixels(): Long = synchronized(lock) { leases.filter { it.owner == Owner.PREVIEW && it.kind == Kind.DEC }.sumOf { it.pixels } }

    fun describe(): List<String> = synchronized(lock) {
        val out = ArrayList<String>()
        for (k in arrayOf("avc", "hevc", "vp9", "av1")) {
            val d = countLocked(Kind.DEC, k); val e = countLocked(Kind.ENC, k)
            if (d > 0 || e > 0 || k == "avc" || k == "hevc") out.add("$k dec $d/${limit(Kind.DEC, k)} enc $e/${limit(Kind.ENC, k)}")
        }
        for (l in leases) out.add("  #${l.id} ${l.owner} ${l.kind} ${l.key} ${l.tag} ${(SystemClock.elapsedRealtime() - l.since) / 1000}s")
        out
    }
}

/** Log + statistik untuk halaman Diagnostics. */
object Diag {
    class Stats(
        val fps: Int = 0, val drops: Int = 0, val decActive: Int = 0, val decBudget: Int = 0,
        val sources: List<String> = emptyList(), val underruns: Int = 0, val driftMs: Int = 0,
        val audioMode: String = "idle", val clockMode: String = "-", val thermal: Int = 0, val prepareMs: Long = -1L,
    )
    val stats = MutableStateFlow(Stats())
    @Volatile var audioUnderruns = 0
    @Volatile var audioMode = "idle"
    @Volatile var lastPrepareMs = -1L
    /** rincian waktu per frame preview (diisi PreviewEngine tiap detik saat play) */
    @Volatile var frameLine = ""
    @Volatile var gateNote = ""
    /** irama frame UI saat play: [0] timeline tampil, [1] timeline tersembunyi (sheet / preview penuh) */
    private val uiN = IntArray(2); private val uiSlow = IntArray(2); private val uiNs = LongArray(2)
    fun uiFrame(dtNs: Long, timeline: Boolean) {
        if (dtNs > 1_000_000_000L) return
        val i = if (timeline) 0 else 1
        uiN[i]++; uiNs[i] += dtNs; if (dtNs > 25_000_000L) uiSlow[i]++
    }
    private fun uiLine(i: Int) = if (uiN[i] == 0) "-" else "n=${uiN[i]} rata2=${uiNs[i] / uiN[i] / 1_000_000}ms lambat=${uiSlow[i] * 100 / uiN[i]}%"
    private val ring = ArrayDeque<String>()
    private val exportRing = ArrayDeque<String>()
    private val t0 = SystemClock.elapsedRealtime()
    private fun stamp(): String { val s = (SystemClock.elapsedRealtime() - t0) / 1000.0; return String.format("%7.2f", s) }

    fun log(msg: String) {
        Log.i(LOGT, msg)
        synchronized(ring) { ring.addLast(stamp() + " " + msg); while (ring.size > 300) ring.removeFirst() }
    }
    fun warn(msg: String, t: Throwable? = null) {
        Log.w(LOGT, msg, t)
        synchronized(ring) { ring.addLast(stamp() + " WARN " + msg + (if (t != null) " (" + t.javaClass.simpleName + ": " + t.message + ")" else "")); while (ring.size > 300) ring.removeFirst() }
    }
    fun exportLog(msg: String) {
        Log.i(LOGT, "export: $msg")
        synchronized(exportRing) { exportRing.addLast(stamp() + " " + msg); while (exportRing.size > 200) exportRing.removeFirst() }
    }
    fun lines(): List<String> = synchronized(ring) { ring.toList() }
    fun exportLines(): List<String> = synchronized(exportRing) { exportRing.toList() }

    fun report(ctx: Context?): String {
        val s = stats.value
        val sb = StringBuilder()
        sb.append("Dinduy Splice diagnostics\n")
        sb.append("device: ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append(" api ").append(android.os.Build.VERSION.SDK_INT).append('\n')
        sb.append("decode capacity units(1080p30): ").append(String.format("%.2f", DeviceCaps.decodeUnits)).append('\n')
        sb.append("preview fps=").append(s.fps).append(" drops/s=").append(s.drops).append(" dec=").append(s.decActive).append('/').append(s.decBudget)
            .append(" audio=").append(s.audioMode).append(" clock=").append(s.clockMode).append(" underruns=").append(s.underruns)
            .append(" drift(ms)=").append(s.driftMs).append(" thermal=").append(s.thermal).append(" prepare(ms)=").append(s.prepareMs).append('\n')
        sb.append("sources: ").append(s.sources.joinToString("; ")).append('\n')
        sb.append("ui timeline: ").append(uiLine(0)).append(" | tanpa timeline: ").append(uiLine(1)).append('\n')
        sb.append(BenchLog.report())
        if (frameLine.isNotEmpty()) sb.append("frame: ").append(frameLine).append('\n')
        sb.append("-- codec budget\n"); for (l in CodecBudget.describe()) sb.append(l).append('\n')
        sb.append("-- proxy\n"); for (l in ProxyStore.describe()) sb.append(l).append('\n')
        sb.append("-- export log\n"); for (l in exportLines()) sb.append(l).append('\n')
        sb.append("-- log\n"); for (l in lines()) sb.append(l).append('\n')
        return sb.toString()
    }
}

/** Sesi ADPF (PerformanceHintManager, API 31). Gagal = no-op. */
class PerfHint(private val session: PerformanceHintManager.Session?) {
    fun report(actualNs: Long) { if (session != null) try { session.reportActualWorkDuration(actualNs) } catch (e: Throwable) { } }
    fun close() { if (session != null) try { session.close() } catch (e: Throwable) { } }
}

object Perf {
    @Volatile var thermal = 0
    @Volatile var playing = false
    @Volatile var exporting = false
    /** jarak minimal (ns) antar pembaruan UI saat playback; 0 = tiap frame. Diisi PreviewEngine. */
    @Volatile var uiMinNs = 0L
    private var inited = false
    private var appCtx: Context? = null

    fun init(ctx: Context) {
        if (inited) return
        inited = true; appCtx = ctx.applicationContext
        try {
            val pm = ctx.applicationContext.getSystemService(PowerManager::class.java)
            thermal = pm.currentThermalStatus
            pm.addThermalStatusListener(Executors.newSingleThreadExecutor()) { st ->
                thermal = st; Diag.log("thermal status=$st")
            }
        } catch (e: Throwable) { Diag.warn("thermal listener gagal", e) }
    }

    /**
     * Pekerjaan latar (proxy) harus berhenti: play / export / panas.
     * [allowExport] = pekerjaan ini boleh tetap jalan selama export (mis. preview bergerak di halaman export); play & panas tetap menghentikannya.
     */
    fun backgroundPaused(allowExport: Boolean = false): Boolean = playing || (exporting && !allowExport) || thermal >= PowerManager.THERMAL_STATUS_MODERATE

    /** Preview diminta menurunkan beban (bukan audio). */
    fun hot(): Boolean = thermal >= PowerManager.THERMAL_STATUS_SEVERE

    fun hint(tids: IntArray, targetNs: Long): PerfHint {
        val c = appCtx ?: return PerfHint(null)
        return try {
            val mgr = c.getSystemService(PerformanceHintManager::class.java)
            PerfHint(mgr?.createHintSession(tids, targetNs))
        } catch (e: Throwable) { PerfHint(null) }
    }
}
