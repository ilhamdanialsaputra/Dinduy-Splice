package id.dinduy.splice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/* =====================================================================================
 * EngineAudio.kt — audio: audio proxy (PCM 48 kHz stereo s16), mixer tunggal -> satu AudioTrack,
 * jam utama dari AudioTrack.getTimestamp, time-stretch WSOLA (pitch terjaga), fallback ExoPlayer.
 * Mixer yang SAMA dipakai preview (realtime) dan export (offline).
 * ===================================================================================== */

internal const val MIX_RATE = 48000
internal const val BLOCK = 960 // 20 ms

/* ---------------- audio proxy: decode -> PCM s16le stereo 48 kHz ---------------- */

object AudioProxyBuilder {
    /**
     * Ekstrak track audio pertama dari [src] ke [dst] (PCM s16le stereo 48 kHz, tanpa header).
     * Mengembalikan jumlah frame; 0 = tidak ada track audio. [check] dipanggil berkala dan boleh
     * memblok (jeda) atau melempar (batal). Melempar RetryLater bila jatah codec penuh.
     */
    internal fun build(src: File, dst: File, owner: CodecBudget.Owner, check: () -> Unit, progress: (Float) -> Unit): Long {
        val ext = MediaExtractor()
        var codec: MediaCodec? = null
        var lease: CodecBudget.Lease? = null
        var out: BufferedOutputStream? = null
        var ok = false
        try {
            ext.setDataSource(src.path)
            var ti = -1; var fmt: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val f = ext.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { ti = i; fmt = f; break }
            }
            if (ti < 0 || fmt == null) return 0L
            ext.selectTrack(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return 0L
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            lease = CodecBudget.acquire(owner, CodecBudget.Kind.DEC, mime, 0L, "audio-proxy") ?: throw RetryLater("audio decoder busy")
            val c = MediaCodec.createDecoderByType(mime); codec = c
            c.configure(fmt, null, null, 0); c.start()
            val o = BufferedOutputStream(FileOutputStream(dst), 1 shl 16); out = o

            var inRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else MIX_RATE
            var inCh = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var enc = AudioFormat.ENCODING_PCM_16BIT
            val info = MediaCodec.BufferInfo()
            var inEos = false; var outEos = false
            var iter = 0; var lastProg = SystemClock.elapsedRealtime()
            // resampler linear: p0 (frame i-1), p1 (frame i), nextOut = posisi sumber (frame) dari sampel keluaran berikutnya
            var i = -1L; var nextOut = 0.0
            var p0l = 0f; var p0r = 0f; var p1l = 0f; var p1r = 0f
            var framesOut = 0L
            val ob = ByteBuffer.allocate(1 shl 15).order(ByteOrder.LITTLE_ENDIAN)
            var lastPtsUs = 0L

            while (!outEos) {
                if ((++iter and 15) == 0) check()
                if (SystemClock.elapsedRealtime() - lastProg > 20_000L) throw IOException("audio decoder stalled")
                if (!inEos) {
                    val ii = c.dequeueInputBuffer(4_000)
                    if (ii >= 0) {
                        val b = c.getInputBuffer(ii)
                        val n = if (b != null) ext.readSampleData(b, 0) else -1
                        if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                        else { c.queueInputBuffer(ii, 0, n, ext.sampleTime, 0); ext.advance() }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 4_000)
                if (oi >= 0) {
                    lastProg = SystemClock.elapsedRealtime()
                    if (info.size > 0) {
                        val buf = c.getOutputBuffer(oi)
                        if (buf != null) {
                            buf.position(info.offset); buf.limit(info.offset + info.size); buf.order(ByteOrder.LITTLE_ENDIAN)
                            val bps = if (enc == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                            val frames = info.size / (bps * max(1, inCh))
                            val ratio = inRate.toDouble() / MIX_RATE
                            for (f in 0 until frames) {
                                var l: Float; var r: Float
                                if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                                    l = buf.getFloat(); r = if (inCh >= 2) buf.getFloat() else l
                                    for (k in 2 until inCh) buf.getFloat()
                                } else {
                                    l = buf.getShort() / 32768f; r = if (inCh >= 2) buf.getShort() / 32768f else l
                                    for (k in 2 until inCh) buf.getShort()
                                }
                                i++
                                p0l = p1l; p0r = p1r; p1l = l; p1r = r
                                if (i == 0L) { p0l = l; p0r = r }
                                while (nextOut <= i.toDouble()) {
                                    val fr = (nextOut - (i - 1)).toFloat().coerceIn(0f, 1f)
                                    val ol = p0l + (p1l - p0l) * fr; val orr = p0r + (p1r - p0r) * fr
                                    ob.putShort((ol * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                                    ob.putShort((orr * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                                    framesOut++
                                    if (ob.remaining() < 4) { o.write(ob.array(), 0, ob.position()); ob.clear() }
                                    nextOut += ratio
                                }
                            }
                            lastPtsUs = info.presentationTimeUs
                        }
                    }
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEos = true
                    c.releaseOutputBuffer(oi, false)
                    if (durUs > 0 && (iter and 7) == 0) progress((lastPtsUs.toFloat() / durUs).coerceIn(0f, 1f))
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) inCh = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    enc = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    if (enc != AudioFormat.ENCODING_PCM_FLOAT) enc = AudioFormat.ENCODING_PCM_16BIT
                }
            }
            if (ob.position() > 0) o.write(ob.array(), 0, ob.position())
            o.flush()
            progress(1f)
            ok = true
            return framesOut
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }
            CodecBudget.release(lease)
            runCatching { out?.close() }
            runCatching { ext.release() }
            if (!ok) dst.delete()
        }
    }
}

/* ---------------- PCM file reader ---------------- */

/** Sumber PCM acak (frame stereo s16): file biasa atau tampilan terbalik untuk reverse. */
internal interface PcmSrc {
    val frames: Long
    fun read(pos: Long, dst: ShortArray, dOff: Int, n: Int): Int
}

internal class PcmFile(path: String) : Closeable, PcmSrc {
    private val raf = RandomAccessFile(path, "r")
    override val frames: Long = raf.length() / 4
    private val buf = ByteArray(32768 * 4)
    private var cacheStart = -1L
    private var cacheN = 0

    private fun fill(p: Long) {
        raf.seek(p * 4)
        val n = raf.read(buf, 0, buf.size)
        cacheStart = p; cacheN = if (n > 0) n / 4 else 0
    }

    /** Baca hingga n frame mulai frame [pos] ke dst (interleaved, mulai indeks short dOff). Mengembalikan frame terbaca. */
    override fun read(pos: Long, dst: ShortArray, dOff: Int, n: Int): Int {
        if (pos < 0L || pos >= frames || n <= 0) return 0
        var done = 0; var p = pos
        while (done < n && p < frames) {
            if (cacheStart < 0L || p < cacheStart || p >= cacheStart + cacheN) fill(p)
            val avail = (cacheStart + cacheN - p).toInt()
            if (avail <= 0) break
            val take = min(avail, n - done)
            var bi = ((p - cacheStart) * 4).toInt(); var di = dOff + done * 2
            for (k in 0 until take * 2) {
                dst[di++] = (((buf[bi + 1].toInt()) shl 8) or (buf[bi].toInt() and 0xFF)).toShort()
                bi += 2
            }
            done += take; p += take
        }
        return done
    }

    override fun close() { runCatching { raf.close() } }
}

/* ---------------- sumber frame berurutan + resampler (geser nada) ---------------- */

/** Sumber audio berurutan (stereo float interleaved). [pull] MENIMPA dst[0 until frames*2]. */
internal interface FrameSrc { fun pull(dst: FloatArray, frames: Int) }

/** Baca PCM berurutan dari frame [pos] (di luar file = hening). */
internal class PcmSeq(private val pcm: PcmFile, private var pos: Long) : FrameSrc {
    private val tmp = ShortArray(2048 * 2)
    override fun pull(dst: FloatArray, frames: Int) {
        var done = 0
        while (done < frames) {
            val n = min(2048, frames - done)
            java.util.Arrays.fill(tmp, 0, n * 2, 0.toShort())
            pcm.read(pos, tmp, 0, n)
            val b = done * 2
            for (i in 0 until n * 2) dst[b + i] = tmp[i] / 32768f
            pos += n; done += n
        }
    }
}

/**
 * Resampler linear: membaca sumber dengan kecepatan [ratio] frame sumber per frame keluaran (ratio > 1 = nada naik).
 * Dipakai untuk geser nada (dan mode kaset: speed ikut nada). Posisi dilacak absolut supaya lompatan besar (ratio besar) aman.
 */
internal class Resampler(private val src: FrameSrc, private val ratio: Double) : FrameSrc {
    private companion object { const val CH = 1024 }
    private val buf = FloatArray((CH + 8) * 2)
    private val inb = FloatArray(CH * 2)
    private var have = 0
    private var base = 0L      // indeks stream sumber dari buf[0]
    private var total = 0L     // total frame yang sudah ditarik dari sumber
    private var pos = 0.0      // posisi baca absolut (frame sumber)

    override fun pull(dst: FloatArray, frames: Int) {
        var o = 0
        while (o < frames) {
            val i = Math.floor(pos).toLong()
            if (i + 2 > total) {
                val keepFrom = min(i, total)
                val drop = (keepFrom - base).toInt()
                if (drop > 0) { System.arraycopy(buf, drop * 2, buf, 0, (have - drop) * 2); have -= drop; base += drop }
                src.pull(inb, CH)
                System.arraycopy(inb, 0, buf, have * 2, CH * 2)
                have += CH; total += CH
                continue
            }
            val a = (i - base).toInt() * 2
            val f = (pos - i).toFloat()
            dst[o * 2] = buf[a] + (buf[a + 2] - buf[a]) * f
            dst[o * 2 + 1] = buf[a + 1] + (buf[a + 3] - buf[a + 1]) * f
            pos += ratio; o++
        }
    }
}

/* ---------------- time-stretch WSOLA (pitch terjaga), sumber acak dari PcmFile ---------------- */

/** Tampilan TERBALIK dari sebuah PCM (reverse): frame ke-j tampilan = frame (frames-1-j) asli. Satu instance per suara (buffer sendiri). */
internal class RevPcm(private val p: PcmFile) : PcmSrc {
    override val frames: Long get() = p.frames
    private var tmp = ShortArray(4096 * 2)
    override fun read(pos: Long, dst: ShortArray, dOff: Int, n: Int): Int {
        if (pos < 0L || pos >= frames || n <= 0) return 0
        val cnt = min(n.toLong(), frames - pos).toInt()
        if (tmp.size < cnt * 2) tmp = ShortArray(cnt * 2)
        java.util.Arrays.fill(tmp, 0, cnt * 2, 0.toShort())
        p.read(frames - pos - cnt, tmp, 0, cnt)
        for (i in 0 until cnt) { val j = cnt - 1 - i; dst[dOff + 2 * i] = tmp[2 * j]; dst[dOff + 2 * i + 1] = tmp[2 * j + 1] }
        return cnt
    }
}

/**
 * Gaya kaset dengan peta posisi bebas: frame keluaran o membaca sumber di posAt(o) (frame, boleh pecahan), interpolasi linear.
 * Nada ikut kecepatan. Dipakai untuk kurva kecepatan tanpa kunci nada. Membaca satu rentang berurutan per blok, jadi aman untuk reverse.
 */
internal class MapSeq(private val pcm: PcmSrc, private val posAt: (Double) -> Double) : FrameSrc {
    private var o = 0L
    private var buf = ShortArray(4096)
    override fun pull(dst: FloatArray, frames: Int) {
        var done = 0
        while (done < frames) {
            val n = min(2048, frames - done)
            val pa = posAt(o.toDouble()); val pb = posAt((o + n - 1).toDouble())
            val lo = Math.floor(min(pa, pb)).toLong() - 1L
            val hi = Math.ceil(max(pa, pb)).toLong() + 2L
            val len = (hi - lo + 1L).coerceIn(2L, (1L shl 18)).toInt()
            if (buf.size < len * 2) buf = ShortArray(len * 2)
            java.util.Arrays.fill(buf, 0, len * 2, 0.toShort())
            val s0 = max(0L, lo); val skip = (s0 - lo).toInt()
            if (skip < len && s0 < pcm.frames) pcm.read(s0, buf, skip * 2, len - skip)
            for (i in 0 until n) {
                val p = posAt((o + i).toDouble()); val fi = Math.floor(p)
                val fr = (p - fi).toFloat()
                val k = (fi.toLong() - lo).toInt().coerceIn(0, len - 2)
                val a0 = buf[k * 2].toFloat(); val a1 = buf[k * 2 + 1].toFloat()
                dst[(done + i) * 2] = (a0 + (buf[k * 2 + 2] - a0) * fr) / 32768f
                dst[(done + i) * 2 + 1] = (a1 + (buf[k * 2 + 3] - a1) * fr) / 32768f
            }
            o += n; done += n
        }
    }
}

/**
 * Suara klip dengan peta waktu khusus (reverse / kurva kecepatan), mulai di waktu lokal klip tl0.
 * Nada dijaga: WSOLA mengikuti peta waktu (posAt), lalu semiton lewat Resampler. Mode kaset: MapSeq (nada ikut kecepatan sesaat).
 */
internal fun mappedVoice(pcm: PcmFile, c: Clip, tl0: Double): FrameSrc {
    val rev = c.isReversed
    val view: PcmSrc = if (rev) RevPcm(pcm) else pcm
    val tot = pcm.frames.toDouble()
    fun vpos(tl: Double): Double { val s = clipSrcAt(c, tl).coerceAtLeast(0.0) * MIX_RATE; return if (rev) tot - s else s }
    val semi = 2.0.pow(c.au.pit.coerceIn(-12.0, 12.0) / 12.0)
    if (c.au.keep) {
        val st = Stretcher(view) { o -> vpos(tl0 + o / semi / MIX_RATE) }
        return if (abs(semi - 1.0) > 1e-4) Resampler(st, semi) else st
    }
    val p0 = vpos(tl0)
    return MapSeq(view) { o -> p0 + semi * (vpos(tl0 + o / MIX_RATE) - p0) }
}

internal class Stretcher(private val pcm: PcmSrc, private val posAt: (Double) -> Double) : FrameSrc {
    constructor(pcm: PcmSrc, srcStart: Double, speed: Double) : this(pcm, { o -> srcStart + o * speed })
    private companion object {
        const val N = 1024
        const val HS = 512
        const val DELTA = 256
        val WIN = FloatArray(N) { (0.5 - 0.5 * cos(2.0 * PI * it / N)).toFloat() }
    }
    private val ola = FloatArray(N * 2)
    private val seg = ShortArray((N + 2 * DELTA) * 2)
    private val tpl = ShortArray(HS * 2)
    private val segMono = FloatArray(N + 2 * DELTA)
    private val tplMono = FloatArray(HS)
    private val hop = FloatArray(HS * 2)
    private var hopPos = HS
    private var k = 0L
    private var prevS = 0L

    private fun fetch(start: Long, n: Int, dst: ShortArray) {
        java.util.Arrays.fill(dst, 0, n * 2, 0.toShort())
        if (start + n <= 0L || start >= pcm.frames) return
        val s0 = max(0L, start); val skip = (s0 - start).toInt()
        pcm.read(s0, dst, skip * 2, n - skip)
    }

    private fun produce() {
        val a = posAt((k * HS + N / 2).toDouble()) - N / 2
        val an = Math.round(a)
        var s = an
        fetch(an - DELTA, N + 2 * DELTA, seg)
        if (k > 0L) {
            fetch(prevS + HS, HS, tpl)
            for (i in 0 until HS) tplMono[i] = (tpl[2 * i].toInt() + tpl[2 * i + 1].toInt()) * (1f / 65536f)
            for (i in 0 until N + 2 * DELTA) segMono[i] = (seg[2 * i].toInt() + seg[2 * i + 1].toInt()) * (1f / 65536f)
            var best = -1e30f; var bo = DELTA
            var off = 0
            while (off <= 2 * DELTA) {
                var dot = 0f; var en = 1e-4f
                for (i in 0 until HS) { val x = segMono[off + i]; dot += x * tplMono[i]; en += x * x }
                val sc = dot / sqrt(en)
                if (sc > best) { best = sc; bo = off }
                off += 2
            }
            s = an - DELTA + bo
        }
        val fo = (s - (an - DELTA)).toInt().coerceIn(0, 2 * DELTA)
        for (i in 0 until N) {
            val w = WIN[i] / 32768f
            ola[2 * i] += w * seg[2 * (fo + i)].toFloat()
            ola[2 * i + 1] += w * seg[2 * (fo + i) + 1].toFloat()
        }
        System.arraycopy(ola, 0, hop, 0, HS * 2)
        System.arraycopy(ola, HS * 2, ola, 0, (N - HS) * 2)
        java.util.Arrays.fill(ola, (N - HS) * 2, N * 2, 0f)
        hopPos = 0; prevS = s; k++
    }

    override fun pull(dst: FloatArray, frames: Int) { java.util.Arrays.fill(dst, 0, frames * 2, 0f); mixInto(dst, 0, frames) }

    /** Tambahkan [frames] frame keluaran ke acc (float interleaved) mulai indeks float accOff. */
    fun mixInto(acc: FloatArray, accOff: Int, frames: Int) {
        var done = 0
        while (done < frames) {
            if (hopPos >= HS) produce()
            val take = min(frames - done, HS - hopPos)
            val base = accOff + done * 2; val hb = hopPos * 2
            for (i in 0 until take * 2) acc[base + i] += hop[hb + i]
            hopPos += take; done += take
        }
    }
}

/* ---------------- inti mixer (dipakai realtime & offline) ---------------- */

internal class AudioMixCore(private val pcmFor: (String) -> PcmFile?) {
    @Volatile var project: Project? = null
    private class Voice(val sig: String, val pcm: PcmFile, val src: FrameSrc?, var srcPos: Long)
    private val voices = HashMap<String, Voice>()
    private var startT = 0.0
    private var g = 0L
    // silang suara di sambungan transisi (dihitung ulang hanya bila proyek berganti)
    private var crossFor: Project? = null
    private var crosses = HashMap<String, AudioCross>()
    private val acc = FloatArray(BLOCK * 2 * 4)
    private val tmp = ShortArray(BLOCK * 2 * 4)
    private val vb = FloatArray(BLOCK * 2 * 4)

    val startTime: Double get() = startT
    fun reset(t: Double) { voices.clear(); startT = t; g = 0L }
    fun framesRendered(): Long = g

    /** Hasilkan [frames] frame (<= 4*BLOCK) ke out (interleaved s16). */
    fun mix(out: ShortArray, frames: Int) {
        java.util.Arrays.fill(acc, 0, frames * 2, 0f)
        val p = project
        if (p != null) {
            if (p !== crossFor) { crosses = audioCrosses(p); crossFor = p }
            for (c in p.leafClips()) {
                val m = c.m ?: continue
                if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) continue
                if (c.isFrozen) { if (voices.isNotEmpty()) voices.remove(c.id); continue }   // klip beku (freeze frame) senyap
                val gs = Math.round((c.start - startT) * MIX_RATE)
                val ge = Math.round((c.start + c.dur - startT) * MIX_RATE)
                // di sambungan transisi klip berbunyi sedikit lebih lama / lebih awal (sisa footage) sambil bersilang
                val cross = crosses[c.id]
                val from = if (cross == null) gs else Math.round((c.start - cross.inExt - startT) * MIX_RATE)
                val to = if (cross == null) ge else Math.round((c.start + c.dur + cross.outExt - startT) * MIX_RATE)
                if (to <= g || from >= g + frames) { if (voices.isNotEmpty()) voices.remove(c.id); continue }
                val path = m.path ?: continue
                val s0 = max(0L, from - g).toInt()
                val e0 = min(frames.toLong(), to - g).toInt()
                val n = e0 - s0
                if (n <= 0) continue
                val sig = path + "|" + c.start + "|" + c.dur + "|" + c.inn + "|" + c.speed + "|" + c.au.pit + "|" + c.au.keep + "|" + (c.tm?.hashCode() ?: 0)
                var v = voices[c.id]
                if (v == null || v.sig != sig) {
                    val pcm = pcmFor(path) ?: continue
                    val srcFrame = c.inn * MIX_RATE + ((g + s0 - gs).toDouble()) * c.speed
                    // nada: P = rasio nada akhir; speed S. Peregangan waktu (WSOLA) S/P lalu resample P => sumber berjalan S per detik, nada P.
                    val pr = pitchRatio(c); val sp = c.speed
                    val needStretch = abs(sp / pr - 1.0) > 1e-4; val needResample = abs(pr - 1.0) > 1e-4
                    val src: FrameSrc? = when {
                        c.tmOn -> mappedVoice(pcm, c, (g + s0 - gs).toDouble() / MIX_RATE)   // reverse / kurva kecepatan (peta waktu bebas)
                        !needStretch && !needResample -> null
                        needStretch && !needResample -> Stretcher(pcm, srcFrame, sp)
                        !needStretch -> Resampler(PcmSeq(pcm, Math.round(srcFrame)), pr)
                        else -> Resampler(Stretcher(pcm, srcFrame, sp / pr), pr)
                    }
                    v = Voice(sig, pcm, src, Math.round(srcFrame)); voices[c.id] = v
                }
                if (v.src != null) v.src.pull(vb, n)
                else {
                    java.util.Arrays.fill(tmp, 0, n * 2, 0.toShort())
                    v.pcm.read(v.srcPos, tmp, 0, n)
                    for (i in 0 until n * 2) vb[i] = tmp[i] / 32768f
                    v.srcPos += n
                }
                // gain: volume (+ keyframe + kurva) x fade x mute, ditarik linear sepanjang blok (tanpa "klik")
                val tl0 = (g + s0 - gs).toDouble() / MIX_RATE
                val tl1 = tl0 + n.toDouble() / MIX_RATE
                var g0 = clipGain(c, if (cross == null) tl0 else tl0.coerceIn(0.0, max(0.0, c.dur - 1e-3))).toFloat()
                var g1 = clipGain(c, if (cross == null) tl1 else tl1.coerceIn(0.0, max(0.0, c.dur - 1e-3))).toFloat()
                if (cross != null) { g0 *= crossGain(cross, c.start + tl0).toFloat(); g1 *= crossGain(cross, c.start + tl1).toFloat() }
                val base = s0 * 2
                if (g0 == g1) { if (g0 != 0f) for (i in 0 until n * 2) acc[base + i] += vb[i] * g0 }
                else {
                    val dg = (g1 - g0) / n
                    for (f in 0 until n) { val gg = g0 + dg * f; acc[base + 2 * f] += vb[2 * f] * gg; acc[base + 2 * f + 1] += vb[2 * f + 1] * gg }
                }
            }
        }
        for (i in 0 until frames * 2) {
            val x = acc[i]; val a = abs(x)
            val y = if (a <= 0.8f) x else { val s = 0.8f + 0.2f * tanh((a - 0.8f) / 0.2f); if (x < 0f) -s else s }
            out[i] = (y * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
        g += frames
    }
}

/** Ada audio yang bisa diputar di proyek pada/sesudah t? (berdasarkan audio proxy yang siap) */
internal fun projectHasAudio(p: Project, t: Double): Boolean {
    for (c in p.leafClips()) {
        val m = c.m ?: continue
        if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) continue
        if (c.start + c.dur <= t) continue
        val path = m.path ?: continue
        if (ProxyStore.audioPath(path) != null) return true
    }
    return false
}

/* ---------------- mixer realtime -> satu AudioTrack ---------------- */

internal class AudioMixer(private val clockOf: () -> MasterClock?) {
    private sealed class Cmd {
        class Prepare(val gen: Int, val p: Project, val t: Double, val onReady: (Boolean) -> Unit) : Cmd()
        class Go(val gen: Int, val onStarted: () -> Unit) : Cmd()
        object Stop : Cmd()
        object Quit : Cmd()
    }
    private val q = LinkedBlockingQueue<Cmd>()
    private val pcms = HashMap<String, PcmFile>()
    private val core = AudioMixCore { path -> pcmOf(path) }
    private val thread: Thread
    @Volatile private var alive = true
    @Volatile private var muted = false
    @Volatile var failed = false; private set

    private var track: AudioTrack? = null
    private var state = 0 // 0 idle, 1 prepared, 2 playing
    private var curGen = 0
    private var startedCb: (() -> Unit)? = null
    private var awaitingTs = false
    private var playAtNs = 0L
    private var lastAnchorNs = 0L
    private var lastUnder = 0
    private var lastUnderCheck = 0L
    private val blk = ShortArray(BLOCK * 2)
    private val ts = AudioTimestamp()
    private var hint: PerfHint? = null

    init {
        thread = Thread({ run() }, "SpliceMixer")
        thread.isDaemon = true
        thread.start()
    }

    fun setProject(p: Project) { core.project = p }
    fun prepare(gen: Int, p: Project, t: Double, onReady: (Boolean) -> Unit) { q.offer(Cmd.Prepare(gen, p, t, onReady)) }
    fun go(gen: Int, onStarted: () -> Unit) { q.offer(Cmd.Go(gen, onStarted)) }
    fun stop() { muted = true; q.offer(Cmd.Stop) }
    fun quit() { alive = false; q.offer(Cmd.Quit) }

    private fun pcmOf(path: String): PcmFile? {
        pcms[path]?.let { return it }
        val f = ProxyStore.audioPath(path) ?: return null
        return try { PcmFile(f).also { pcms[path] = it } } catch (e: Throwable) { Diag.warn("buka PCM gagal", e); null }
    }

    private fun closePcms() { for (p in pcms.values) p.close(); pcms.clear() }

    private fun makeTrack(): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(MIX_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val bytes = max(minBuf * 2, BLOCK * 4 * 8)
        val tr = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(MIX_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (tr.state != AudioTrack.STATE_INITIALIZED) { runCatching { tr.release() }; throw IllegalStateException("AudioTrack tidak terinisialisasi") }
        return tr
    }

    private fun dropTrack() {
        val t = track; track = null
        if (t != null) { runCatching { t.pause() }; runCatching { t.flush() }; runCatching { t.release() } }
    }

    private fun run() {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (e: Throwable) { }
        hint = Perf.hint(intArrayOf(Process.myTid()), 10_000_000L)
        try {
            while (alive) {
                val cmd = if (state == 2) q.poll() else q.poll(100, TimeUnit.MILLISECONDS)
                if (cmd != null) handle(cmd)
                if (state == 2) pump()
            }
        } catch (t: Throwable) {
            failed = true; Diag.warn("mixer thread mati", t)
        } finally {
            dropTrack(); closePcms(); hint?.close()
        }
    }

    private fun handle(c: Cmd) {
        when (c) {
            is Cmd.Prepare -> {
                try {
                    dropTrack(); state = 0; awaitingTs = false; muted = false
                    curGen = c.gen
                    val t0 = SystemClock.elapsedRealtime()
                    val tr = makeTrack(); track = tr
                    core.project = c.p; core.reset(c.t)
                    for (i in 0 until 5) { core.mix(blk, BLOCK); tr.write(blk, 0, BLOCK * 2) }
                    state = 1
                    Diag.audioMode = "mixer"; Diag.lastPrepareMs = SystemClock.elapsedRealtime() - t0
                    c.onReady(true)
                } catch (t: Throwable) {
                    failed = true; state = 0; dropTrack()
                    Diag.warn("mixer prepare gagal -> fallback ExoPlayer", t)
                    Diag.audioMode = "exoplayer-fallback"
                    c.onReady(false)
                }
            }
            is Cmd.Go -> {
                if (c.gen != curGen || state != 1) return
                val tr = track ?: return
                try {
                    tr.play(); state = 2; awaitingTs = true; startedCb = c.onStarted
                    playAtNs = System.nanoTime(); lastAnchorNs = 0L; lastUnder = 0; lastUnderCheck = SystemClock.elapsedRealtime()
                } catch (t: Throwable) { failed = true; Diag.warn("AudioTrack.play gagal", t); c.onStarted(); state = 0; dropTrack() }
            }
            Cmd.Stop -> { state = 0; awaitingTs = false; startedCb = null; dropTrack(); closePcms() }
            Cmd.Quit -> { alive = false }
        }
    }

    private fun pump() {
        val tr = track ?: run { state = 0; return }
        val t0 = System.nanoTime()
        core.mix(blk, BLOCK)
        val w = tr.write(blk, 0, BLOCK * 2) // blokir -> mengatur kecepatan
        if (w < 0) {
            Diag.warn("AudioTrack.write error $w")
            if (w == AudioTrack.ERROR_DEAD_OBJECT) { failed = true; state = 0; dropTrack() }
            return
        }
        hint?.report(System.nanoTime() - t0)
        val ck = clockOf()
        val nowNs = System.nanoTime()
        if (ck != null && !muted) {
            if (awaitingTs) {
                var ok = false
                try { ok = tr.getTimestamp(ts) && ts.framePosition > 0L } catch (e: Throwable) { }
                if (ok) {
                    ck.startAudio(core.startTime + ts.framePosition.toDouble() / MIX_RATE, ts.nanoTime)
                    awaitingTs = false; lastAnchorNs = nowNs; Diag.audioMode = "mixer"
                    startedCb?.invoke(); startedCb = null
                } else if (nowNs - playAtNs > 600_000_000L) {
                    // timestamp tidak tersedia: perkirakan dari posisi head
                    val head = tr.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    ck.startAudio(core.startTime + head.toDouble() / MIX_RATE, nowNs)
                    awaitingTs = false; lastAnchorNs = nowNs
                    Diag.warn("AudioTrack timestamp tidak tersedia, pakai playbackHeadPosition")
                    startedCb?.invoke(); startedCb = null
                }
            } else if (nowNs - lastAnchorNs > 40_000_000L) {
                var ok = false
                try { ok = tr.getTimestamp(ts) } catch (e: Throwable) { }
                if (ok && ts.framePosition > 0L) ck.anchor(core.startTime + ts.framePosition.toDouble() / MIX_RATE, ts.nanoTime)
                lastAnchorNs = nowNs
            }
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastUnderCheck > 1000L) {
            lastUnderCheck = now
            try { val u = tr.underrunCount; if (u > lastUnder) { Diag.audioUnderruns += (u - lastUnder); lastUnder = u } } catch (e: Throwable) { }
        }
    }
}

/* ---------------- fallback darurat: ExoPlayer per klip (hanya bila mixer gagal) ---------------- */

internal class LegacyAudio(private val ctx: Context, private val clockOf: () -> MasterClock?) {
    private val th = HandlerThread("SpliceAudioLegacy").also { it.start() }
    private val h = Handler(th.looper)
    private class Ap(val player: ExoPlayer, val path: String) { var playing = false; var posed = false; var adj = 0; var speed = 1f; var touch = 0L }
    private val players = HashMap<String, Ap>()
    private val hasAudio = HashMap<String, Boolean>()
    private var gen = 0
    private var lastPrune = 0L
    @Volatile private var running = false
    @Volatile private var proj: Project? = null
    private val tickRun = java.lang.Runnable { tick() }

    fun setProject(p: Project) { proj = p }

    fun prepare(p: Project, t: Double, onReady: () -> Unit) {
        proj = p
        h.post {
            running = false; h.removeCallbacks(tickRun); pauseAll()
            val g = ++gen
            val list = ArrayList<Ap>()
            for (c in p.leafClips()) {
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
        if (ok || SystemClock.uptimeMillis() - t0 > 600L) { onReady(); return }
        h.postDelayed({ waitReady(g, aps, t0, onReady) }, 8)
    }

    fun go() { h.post { running = true; tick() } }
    fun stop() { h.post { running = false; gen++; h.removeCallbacks(tickRun); pauseAll() } }
    private fun pauseAll() { for (a in players.values) { if (a.playing) { runCatching { a.player.pause() }; a.playing = false }; a.posed = false } }

    private fun srcMs(c: Clip, t: Double): Long {
        val tl = (t - c.start).coerceIn(0.0, max(0.0, c.dur))
        val sd = c.m?.srcDur ?: 0.0
        return (min(sd, clipSrcAt(c, tl)) * 1000).toLong()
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
        val ex = players[c.id]
        if (ex != null) {
            if (ex.path == c.m?.path) return ex
            runCatching { ex.player.release() }; players.remove(c.id)   // media klip diganti
        }
        val m = c.m ?: return null
        val path = m.path ?: return null
        if (c.type != "media" || (m.kind != "video" && m.kind != "audio")) return null
        if (c.tmOn) return null   // fallback ExoPlayer tidak bisa mundur / berkurva: klip itu senyap di jalur darurat
        if (!File(path).exists()) return null
        var ha = hasAudio[path]
        if (ha == null) { ha = checkAudio(path); hasAudio[path] = ha }
        if (!ha) return null
        val pl = ExoPlayer.Builder(ctx).setLooper(th.looper).build()
        pl.trackSelectionParameters = pl.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        pl.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path)))); pl.playWhenReady = false; pl.prepare()
        val ap = Ap(pl, path); players[c.id] = ap
        return ap
    }

    private fun tick() {
        if (!running) return
        val p = proj; val ck = clockOf()
        val now = SystemClock.uptimeMillis()
        if (p != null && ck != null) {
            val t = ck.now()
            for (c in p.leafClips()) {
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
        for (c in p.leafClips()) ids.add(c.id)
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

/* ---------------- fasad: API lama AudioSync dipertahankan ---------------- */

class AudioSync(private val ctx: Context) {
    @Volatile var clock: MasterClock? = null
    @Volatile private var proj: Project? = null
    private var mixer: AudioMixer? = null
    private var legacy: LegacyAudio? = null
    @Volatile private var useLegacy = false
    @Volatile private var lastWasLegacy = false
    private val lock = Any()

    private fun mixerOrNull(): AudioMixer? = synchronized(lock) {
        if (useLegacy) return null
        val m = mixer
        if (m != null && !m.failed) return m
        if (m != null) { m.quit(); mixer = null }
        val n = AudioMixer { clock }; mixer = n; n
    }
    private fun legacyOrNew(): LegacyAudio = synchronized(lock) { legacy ?: LegacyAudio(ctx) { clock }.also { legacy = it } }

    fun setProject(p: Project) { proj = p; mixer?.setProject(p); legacy?.setProject(p) }

    /** Kompatibilitas lama: hanya menghentikan audio saat tidak play. */
    fun update(layers: List<Layer>, playing: Boolean) { if (!playing) stop() }

    /**
     * Siapkan audio di posisi t. [onReady] (thread mana pun) dipanggil dengan true bila audio mixer yang jadi
     * jam utama, false bila tidak ada audio / memakai jam sistem (fallback atau proyek tanpa suara).
     */
    fun prepare(p: Project, t: Double, gen: Int, onReady: (Boolean) -> Unit) {
        proj = p
        if (!projectHasAudio(p, t)) { stopQuiet(); lastWasLegacy = false; Diag.audioMode = "silent"; onReady(false); return }
        val m = mixerOrNull()
        if (m != null) {
            lastWasLegacy = false
            m.prepare(gen, p, t) { ok ->
                if (ok) onReady(true)
                else { useLegacy = true; lastWasLegacy = true; legacyOrNew().prepare(p, t) { onReady(false) } }
            }
        } else { lastWasLegacy = true; Diag.audioMode = "exoplayer-fallback"; legacyOrNew().prepare(p, t) { onReady(false) } }
    }

    /** Mulai memutar yang sudah disiapkan. [onStarted] dipanggil saat jam audio mulai (mode mixer) atau segera (fallback). */
    fun go(gen: Int, onStarted: () -> Unit) {
        if (lastWasLegacy) { legacy?.go(); onStarted() } else mixer?.go(gen, onStarted) ?: onStarted()
    }

    /** API lama. */
    fun start(p: Project, t: Double, onReady: () -> Unit) { prepare(p, t, 0) { _ -> go(0) { onReady() } } }

    private fun stopQuiet() { mixer?.stop(); legacy?.stop() }
    fun stop() { stopQuiet() }

    fun release() {
        synchronized(lock) {
            mixer?.quit(); mixer = null
            legacy?.release(); legacy = null
        }
    }
}
