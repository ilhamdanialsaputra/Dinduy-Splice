package id.dinduy.splice

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Lock
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/* =====================================================================================
 * AudioUI.kt — fitur audio: ikon, gelombang M3 Expressive (timeline, strip keyframe, perekam), perekam suara.
 *
 * Gelombang (satu fungsi gambar, dipakai di mana-mana -> bahasa visual sama):
 *  - bar kapsul bulat (tidak ada sudut tajam); bagian hening jadi garis BERGELOMBANG ala M3 Expressive wavy indicator, bukan garis datar;
 *  - tinggi bar = puncak sinyal x gain sebenarnya (volume + keyframe + kurva + fade + mute), jadi yang terlihat = yang terdengar;
 *  - bar yang sudah dilewati playhead berwarna penuh, sisanya redup; bar di dekat playhead MENGEMBUNG kontinu (lebar, tinggi, warna aksen)
 *    seperti keyframe -> memantul halus saat scrub / play tanpa state animasi tambahan.
 * ===================================================================================== */

/** Ikon audio di satu tempat (file lain memakai AIcons.X, jadi tidak perlu impor ikon baru satu-satu). */
object AIcons {
    val Mic = Icons.Rounded.Mic
    val Music = Icons.Rounded.MusicNote
    val Wave = Icons.Rounded.GraphicEq
    val VolUp = Icons.Rounded.VolumeUp
    val VolOff = Icons.Rounded.VolumeOff
    val Stop = Icons.Rounded.Stop
    val Pause = Icons.Rounded.Pause
    val Play = Icons.Rounded.PlayArrow
    val Library = Icons.Rounded.LibraryMusic
    val AudioFile = Icons.Rounded.AudioFile
    val Pitch = Icons.Rounded.MusicNote
    val Keep = Icons.Rounded.Lock
    val FadeIn = Icons.AutoMirrored.Rounded.TrendingUp
    val FadeOut = Icons.AutoMirrored.Rounded.TrendingDown
}

/* ================= peaks ================= */

/**
 * Peaks gelombang per file sumber: 1 byte (0..255) per 1/PER_SEC detik, dihitung dari audio proxy PCM (satu thread latar prioritas rendah),
 * di-cache di memori dan di samping file PCM (`.pk`). [get] TIDAK pernah memblok: null selagi proxy / peaks belum siap.
 */
object Waveform {
    const val PER_SEC = 50
    private const val BIN = 48000 / PER_SEC
    private val cache = ConcurrentHashMap<String, ByteArray>()
    private val busy = ConcurrentHashMap<String, Boolean>()
    private val exec by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "SpliceWave").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY } } }

    fun get(path: String): ByteArray? {
        cache[path]?.let { return it }
        val pcm = ProxyStore.audioPath(path) ?: return null
        if (busy.putIfAbsent(path, true) != null) return null
        exec.execute {
            try { (load(pcm) ?: compute(pcm))?.let { cache[path] = it } }
            catch (e: Throwable) { Diag.warn("waveform gagal", e) }
            finally { busy.remove(path) }
        }
        return null
    }

    /** true bila menunggu tidak ada gunanya (file ini memang tidak punya suara). */
    fun hopeless(path: String): Boolean = ProxyStore.audioState(path) == ProxyStore.ASt.ABSENT

    private fun load(pcm: String): ByteArray? {
        val f = File("$pcm.pk2")
        return if (f.exists() && f.length() > 0L) runCatching { f.readBytes() }.getOrNull() else null
    }

    private fun compute(pcm: String): ByteArray? {
        val src = File(pcm); if (!src.exists()) return null
        val n = (src.length() / 4 + BIN - 1) / BIN
        if (n <= 0L || n > 50_000_000L) return null
        val out = ByteArray(n.toInt())
        RandomAccessFile(src, "r").use { raf ->
            val chunk = ByteArray(BIN * 4 * 8)
            val bb = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
            var bin = 0
            while (true) {
                var got = 0
                while (got < chunk.size) { val r = raf.read(chunk, got, chunk.size - got); if (r <= 0) break; got += r }
                if (got <= 0) break
                val frames = got / 4; bb.clear()
                var fi = 0
                while (fi < frames) {
                    val take = min(BIN, frames - fi); var mx = 0
                    for (k in 0 until take) {
                        val l = abs(bb.getShort((fi + k) * 4).toInt()); val r = abs(bb.getShort((fi + k) * 4 + 2).toInt())
                        val q = if (l > r) l else r; if (q > mx) mx = q
                    }
                    if (bin < out.size) out[bin] = min(255, mx * 255 / 32768).toByte()
                    bin++; fi += take
                }
            }
        }
        // normalisasi: puncak ke-99 jadi ~penuh, supaya rekaman pelan pun punya bentuk yang jelas (bukan garis datar)
        val sorted = out.map { it.toInt() and 0xFF }.sorted()
        val p99 = max(24, sorted[(sorted.size * 0.99).toInt().coerceAtMost(sorted.size - 1)])
        val k = 250f / p99
        for (i in out.indices) out[i] = min(255, ((out[i].toInt() and 0xFF) * k).toInt()).toByte()
        runCatching { val tmp = File("$pcm.pk2.tmp"); tmp.writeBytes(out); tmp.renameTo(File("$pcm.pk2")) }
        return out
    }
}

/** Peaks gelombang untuk file sumber; null selagi audio proxy / peaks belum siap (dicek ulang berkala; berhenti bila file tak punya suara). */
@Composable
fun rememberPeaks(path: String?): ByteArray? {
    var v by remember(path) { mutableStateOf<ByteArray?>(if (path == null) null else Waveform.get(path)) }
    LaunchedEffect(path) {
        if (path == null) return@LaunchedEffect
        var tries = 0
        while (v == null && !Waveform.hopeless(path)) {
            val b = Waveform.get(path)
            if (b != null) { v = b; break }
            tries++; delay(if (tries < 40) 300L else 1500L)
        }
    }
    return v
}

/** Puncak (0..1) di sekitar waktu sumber srcT, selebar +-halfSpan detik. */
private fun peakAt(pk: ByteArray, srcT: Double, halfSpan: Double): Float {
    if (pk.isEmpty()) return 0f
    val b0 = floor((srcT - halfSpan) * Waveform.PER_SEC).toInt().coerceAtLeast(0)
    val b1 = ceil((srcT + halfSpan) * Waveform.PER_SEC).toInt().coerceAtMost(pk.size - 1)
    if (b1 < b0) return 0f
    val step = max(1, (b1 - b0) / 24)
    var mx = 0; var b = b0
    while (b <= b1) { val v = pk[b].toInt() and 0xFF; if (v > mx) mx = v; b += step }
    return mx / 255f
}

/* ================= gambar gelombang ================= */

private const val WAVE_SILENT = .035f

/** Garis bergelombang (hening): M3 Expressive wavy line. Fase dikunci ke x0 supaya tidak "berenang" saat digeser. */
private fun DrawScope.drawWavy(xa: Float, xb: Float, cy: Float, x0: Float, col: Color) {
    if (xb - xa < 1f) return
    val dn = density; val amp = 2.3f * dn; val wl = 9f * dn; val step = 2f * dn
    val p = Path(); var x = xa; var first = true
    while (x <= xb + .01f) {
        val y = cy + amp * sin(((x - x0) / wl * 2f * PI.toFloat()))
        if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
        x += step
    }
    drawPath(p, col, style = Stroke(width = 2.6f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Penanda gelombang yang belum siap dihitung: garis bergelombang di sepanjang klip. */
internal fun DrawScope.drawWaveSkeleton(c: Clip, pxPerSec: Float, x0: Float, top: Float, h: Float, visL: Float, visR: Float, col: Color) {
    val xa = max(visL, x0); val xb = min(visR, x0 + c.dur.toFloat() * pxPerSec)
    drawWavy(xa, xb, top + h / 2f, x0, col)
}

/**
 * Gambar gelombang klip `c`.
 * [pxPerSec] px per detik timeline; [x0] x (px) waktu lokal klip 0 di kanvas ini; [top]/[h] pita vertikal; [visL]/[visR] rentang x yang terlihat;
 * [phx] x playhead. [live] = tinggi bar mengikuti gain sebenarnya (volume, keyframe, fade, mute).
 */
internal fun DrawScope.drawWaveform(
    pk: ByteArray, c: Clip, pxPerSec: Float, x0: Float, top: Float, h: Float, visL: Float, visR: Float, phx: Float,
    idle: Color, played: Color, accent: Color, live: Boolean = true,
) {
    if (pxPerSec <= 0f || h <= 2f) return
    val dn = density
    val barW = 3.4f * dn; val pitch = 5.2f * dn; val cy = top + h / 2f; val maxH = h * .98f
    val total = c.dur.toFloat() * pxPerSec
    val nBars = ceil(total / pitch).toInt()
    val i0 = max(0, floor((visL - x0) / pitch).toInt() - 1)
    val i1 = min(nBars, ceil((visR - x0) / pitch).toInt() + 1)
    if (i1 <= i0) return
    val reach = 26f * dn
    val halfSpan = (pitch / pxPerSec * c.speed.toFloat() / 2f).toDouble()
    val tmOn = c.tmOn   // reverse / kurva kecepatan: waktu sumber dan lebar sampel gelombang ikut peta waktu klip
    val dtBar = (pitch / pxPerSec).toDouble()

    fun colorAt(x: Float): Color = if (x <= phx) played else idle
    fun silentRun(a: Int, b: Int) {   // bar a..b-1 hening
        if (b <= a) return
        val xa = x0 + a * pitch; val xb = x0 + b * pitch
        if (b - a >= 3) drawWavy(xa + pitch * .25f, xb - pitch * .25f, cy, x0, colorAt((xa + xb) / 2f))
        else for (i in a until b) {
            val xc = x0 + (i + .5f) * pitch
            drawCircle(colorAt(xc), barW / 2f, Offset(xc, cy))
        }
    }

    var runStart = -1; var end = i0
    for (i in i0 until i1) {
        val tl = (i + .5f) * pitch / pxPerSec
        if (tl > c.dur) break
        end = i + 1
        val xc = x0 + (i + .5f) * pitch
        val srcT = if (tmOn) clipSrcAt(c, tl.toDouble()) else c.inn + tl * c.speed
        val hs = if (tmOn) abs(clipSrcAt(c, tl + dtBar / 2) - clipSrcAt(c, max(0.0, tl - dtBar / 2))) / 2.0 + 1e-4 else halfSpan
        var a = peakAt(pk, srcT, hs).pow(.7f)
        if (live) a = (a * clipGain(c, tl.toDouble()).toFloat()).coerceIn(0f, 1f)
        if (a < WAVE_SILENT) { if (runStart < 0) runStart = i; continue }
        if (runStart >= 0) { silentRun(runStart, i); runStart = -1 }
        // gembung dekat playhead (kontinu): kurva smoothstep jarak -> lebar, tinggi, warna
        val u = (1f - abs(xc - phx) / reach).coerceIn(0f, 1f); val k = u * u * (3f - 2f * u)
        val hh = max(barW, min(h, a * maxH * (1f + .22f * k)))
        val w = barW * (1f + .55f * k)
        val col = lerp(colorAt(xc), accent, k)
        if (hh <= barW * 1.02f) drawCircle(col, w / 2f, Offset(xc, cy))
        else drawLine(col, Offset(xc, cy - hh / 2f + w / 2f), Offset(xc, cy + hh / 2f - w / 2f), w, StrokeCap.Round)
    }
    if (runStart >= 0) silentRun(runStart, end)
}

/* ================= perekam suara ================= */

/**
 * Perekam suara (MediaRecorder -> AAC .m4a mono 48 kHz). Hasilnya diperlakukan seperti file audio impor: proxy PCM dibangun ProxyStore,
 * jadi preview, export, waveform, speed/pitch semuanya memakai jalur yang sama.
 */
class VoiceRec(private val ctx: Context) {
    private var mr: MediaRecorder? = null
    private var file: File? = null
    var paused by mutableStateOf(false); private set
    private var accMs = 0L; private var segStart = 0L

    fun start(): Boolean {
        val dir = File(ctx.filesDir, "media").apply { mkdirs() }
        val f = File(dir, uid("a") + ".m4a")
        var r: MediaRecorder? = null
        return try {
            r = MediaRecorder(ctx)
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1); r.setAudioSamplingRate(48000); r.setAudioEncodingBitRate(160_000)
            r.setOutputFile(f.path)
            r.prepare(); r.start()
            mr = r; file = f; accMs = 0L; segStart = SystemClock.elapsedRealtime()
            true
        } catch (e: Throwable) {
            runCatching { r?.release() }; runCatching { f.delete() }; mr = null; file = null
            false
        }
    }

    /** Level suara terkini 0..1 (akar supaya suara pelan tetap terlihat). */
    fun level(): Float {
        val r = mr ?: return 0f
        if (paused) return 0f
        return try { sqrt((r.maxAmplitude / 32767f).coerceIn(0f, 1f)) } catch (_: Throwable) { 0f }
    }

    /** Lama rekaman (detik), tidak menghitung jeda. */
    fun elapsed(): Double = (accMs + (if (paused || mr == null) 0L else SystemClock.elapsedRealtime() - segStart)) / 1000.0

    fun togglePause() {
        val r = mr ?: return
        try {
            if (paused) { r.resume(); segStart = SystemClock.elapsedRealtime(); paused = false }
            else { r.pause(); accMs += SystemClock.elapsedRealtime() - segStart; paused = true }
        } catch (_: Throwable) {}
    }

    /** Berhenti dan simpan: (file, durasi detik), atau null bila gagal / kependekan (file dihapus). */
    fun stop(): Pair<File, Double>? {
        val r = mr ?: return null; val f = file ?: return null
        val el = elapsed(); mr = null; file = null
        val ok = try { r.stop(); true } catch (_: Throwable) { false } finally { runCatching { r.release() } }
        if (!ok || el < .3) { runCatching { f.delete() }; return null }
        return f to (probeDur(f) ?: el)
    }

    fun cancel() {
        val r = mr; val f = file; mr = null; file = null
        if (r != null) { runCatching { r.stop() }; runCatching { r.release() } }
        f?.let { runCatching { it.delete() } }
    }

    private fun probeDur(f: File): Double? = try {
        val m = MediaMetadataRetriever()
        try { m.setDataSource(f.path); m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { it / 1000.0 } } finally { m.release() }
    } catch (_: Throwable) { null }
}

/* ================= bar rekaman (isi capsule dock saat merekam) ================= */

private fun fmtRec(t: Double): String {
    val s = max(0.0, t); val m = (s / 60).toInt(); val r = s - m * 60
    return String.format(java.util.Locale.US, "%d:%04.1f", m, r)
}

/**
 * Capsule dock berubah jadi bar rekaman: titik rekam yang MORPH (bulat berdenyut -> kotak membulat saat dijeda), gelombang hidup yang menggulir
 * (bar baru masuk dari kanan, bar lama memudar), penghitung waktu, tombol jeda. Tombol berhenti = kotak centang di kanan capsule (DoneBox).
 * Playhead ikut berjalan selama merekam.
 */
@Composable
fun RecBar(ed: EditorState) {
    val rec = ed.rec ?: return
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val levels = remember(rec) { mutableStateListOf<Float>() }
    var el by remember(rec) { mutableDoubleStateOf(0.0) }
    LaunchedEffect(rec) {
        while (true) {
            levels.add(rec.level()); if (levels.size > 90) levels.removeAt(0)
            el = rec.elapsed()
            val tg = ed.toGlobal(ed.recAt + el)
            ed.recExtent = tg                    // timeline ikut memanjang melewati akhir proyek selama merekam
            ed.seekTo(tg)
            delay(45)
        }
    }
    val pulse by rememberInfiniteTransition(label = "recp").animateFloat(.78f, 1f, infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "recpv")
    val paused = rec.paused
    val corner by animateDpAsState(if (paused) 4.dp else 8.dp, m.bounce(2), label = "recc")
    val dot by animateDpAsState(if (paused) 15.dp else 16.dp, m.bounce(2), label = "recd")
    val err = cs.error; val onSurf = cs.onSurface
    Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(cs.errorContainer), Alignment.Center) {
            Box(Modifier.size(dot).graphicsLayer { val q = if (paused) 1f else pulse; scaleX = q; scaleY = q }.clip(RoundedCornerShape(corner)).background(err))
        }
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp)) {
            val dn = density; val barW = 3f * dn; val pitch = 5.5f * dn; val cy = size.height / 2f; val maxH = size.height * .72f
            val n = min(levels.size, (size.width / pitch).toInt())
            for (j in 0 until n) {
                val lv = levels[levels.size - 1 - j]
                val xc = size.width - barW / 2f - j * pitch
                val hh = max(barW, lv.pow(.9f) * maxH)
                val age = j / max(1f, (size.width / pitch))
                val col = if (j == 0 && !paused) err else onSurf.copy(alpha = (1f - age * .72f).coerceIn(.28f, 1f))
                if (hh <= barW * 1.02f) drawCircle(col, barW / 2f, Offset(xc, cy))
                else drawLine(col, Offset(xc, cy - hh / 2f + barW / 2f), Offset(xc, cy + hh / 2f - barW / 2f), barW, StrokeCap.Round)
            }
            if (n == 0) drawLine(onSurf.copy(alpha = .3f), Offset(0f, cy), Offset(size.width, cy), barW, StrokeCap.Round)
        }
        Text(fmtRec(el), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(800), style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 6.dp))
        MorphSurface({ rec.togglePause(); hap.click() }, Modifier.size(44.dp), rest = 22.dp, pressed = 12.dp, scale = .9f, color = cs.surfaceContainerHighest) {
            Ic(if (paused) AIcons.Mic else AIcons.Pause, tint = cs.onSurface, size = 22.dp)
        }
        Box(Modifier.width(6.dp))
        MorphSurface({ hap.confirm(); ed.stopRec() }, Modifier.size(44.dp), rest = 14.dp, pressed = 10.dp, scale = .9f, color = cs.primary) {
            Ic(Icons.Rounded.Stop, tint = cs.onPrimary, size = 24.dp)
        }
        Box(Modifier.width(4.dp))
    }
}


/* ================= potongan UI audio bersama ================= */

/** "+3 st" / "-2 st" / "0 st" untuk geser nada. */
fun fmtSt(v: Double): String { val r = Math.round(v).toInt(); return (if (r > 0) "+" else "") + r + " st" }

/** Detik fade: "0.8s" / "Off". */
fun fmtFade(v: Double): String = if (v < .05) "Off" else String.format(java.util.Locale.US, "%.1fs", v)

/** Kartu aset audio di pustaka media: tonal, gelombang M3 Expressive (atau garis bergelombang selagi peaks dihitung), ikon not. */
@Composable
fun AudioArt(a: Asset, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val pk = rememberPeaks(a.path)
    val clip = remember(a.id, a.dur) { cAudio(a, 0.0) }
    val on = cs.onSecondaryContainer
    Box(modifier.background(cs.secondaryContainer)) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            val pps = size.width / max(.5f, a.dur.toFloat()); val top = size.height * .38f; val hh = size.height * .3f
            if (pk != null) drawWaveform(pk, clip, pps, 0f, top, hh, 0f, size.width, -1f, on.copy(alpha = .55f), on, on, live = false)
            else drawWaveSkeleton(clip, pps, 0f, top, hh, 0f, size.width, on.copy(alpha = .55f))
        }
        Ic(AIcons.Music, Modifier.align(Alignment.TopStart).padding(10.dp), tint = on, size = 22.dp)
    }
}
