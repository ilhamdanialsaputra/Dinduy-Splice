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

/** Efek tingkat group yang harus tampil sebagai SATU objek (pre-komposisi ke tekstur offscreen): transisi ber-clip/skala/rotasi, atau opacity group. */
class GroupFx(val id: String, val dx: Double, val dy: Double, val dr: Double, val sm: Double, val clip: TrClip?, val o: Double, val efx: List<FxPass>? = null,
              /** blend mode group (kode BM_*): hasil group dihitung utuh dulu, baru di-blend dengan isi di bawahnya */
              val bm: Int = BM_NORMAL,
              /** group sedang dalam transisi pustaka (gl:...) */
              val trn: TrnTag? = null) {
    /** diisi bila efek group dikerjakan di ruang group (Motion tile, atau distorsi + motion blur): lihat [groupSpace] */
    var space: DoubleArray? = null
    /** [space] pada tiap sub-waktu motion blur (urutan sama dengan [Layer.mb]) */
    var spaceMb: Array<DoubleArray>? = null
}

/** Efek klip ini perlu dikerjakan di ruang layer / group supaya urutannya distorsi -> tile -> motion blur. */
fun needsLayerSpace(c: Clip): Boolean {
    var tile = false; var blur = false; var warp = false
    for (e in c.efx) {
        if (!e.on) continue
        if (e.type == FX_TILE) tile = true
        else if (e.type == EFX_MOBLUR) blur = true
        else if (fxInfo(e.type)?.cat == "Distort") warp = true
    }
    return tile || (blur && warp)
}

/** Satu sisi transisi pustaka: [pair] = id klip yang masuk (sama untuk kedua sisi), [p] = progres 0..1. */
class TrnTag(val pair: String, val type: String, val p: Double, val incoming: Boolean, val params: Map<String, Double>)

/**
 * Satu layer = satu klip DAUN. Transform sudah dikomposisi dengan semua group leluhur (jalur datar / flatten).
 * `path` = id group leluhur dari luar ke dalam (untuk hit-test, bounds, seleksi). `gfx` = efek tingkat group (luar -> dalam) yang harus
 * dirender lewat FBO oleh GlCompositor; jalur Painter/Canvas mengabaikannya (flatten tanpa efek group).
 */
class Layer(
    val c: Clip, var x: Double, var y: Double, var s: Double, var r: Double, var o: Double,
    var dx: Double, var dy: Double, var dr: Double, var sm: Double, var clip: TrClip?, var z: Int,
    val tl: Double, val srcT: Double, val ts: Double, val tw: Double, val ss: Double, val sw: Double,
    val path: List<String> = emptyList(), var gfx: List<GroupFx> = emptyList(),
    /** crop bingkai media [l, t, r, b, q] (pecahan kotak media) atau null = tanpa crop. `var`: mode edit crop mematikannya di preview supaya bagian terpotong tetap terlihat. */
    var cp: DoubleArray? = null,
    /** efek gambar (mask / key / warp) yang sudah dievaluasi, atau null. `var`: mode edit preview mematikan sebagian (lihat PreviewEngine). */
    var fx: FxFrame? = null,
    /** rasio skala Y/X (1 = proporsional) dan skew X/Y (derajat), sudah dikomposisi dengan group leluhur */
    var ar: Double = 1.0, var skx: Double = 0.0, var sky: Double = 0.0,
    /** tumpukan efek yang sudah dievaluasi, atau null. `var`: eyedropper mematikannya sebentar. */
    var efx: List<FxPass>? = null,
    /** blend mode layer (kode BM_*), BM_NORMAL = source-over biasa. `var`: eyedropper mematikannya sebentar. */
    var bm: Int = BM_NORMAL,
    /** gaya teks / shape kaya yang sudah dievaluasi (lihat Paints.kt), atau null = klip lama: jalur gambar lama persis */
    val sty: StyleFrame? = null,
    /** transisi pustaka yang sedang berlangsung pada klip ini */
    var trn: TrnTag? = null,
) {
    /** motion blur: pose pada sub-waktu di dalam bukaan shutter (lihat [fillMotionBlur]); null = tidak bergerak / tidak aktif */
    var mb: Array<DoubleArray>? = null
    /** [shutter dtk, jumlah sampel] bila klip / leluhurnya memakai efek Motion blur */
    var mbCfg: DoubleArray? = null
    /** skala asli untuk memilih resolusi raster teks / shape saat pose diganti sementara (Motion tile); 0 = pakai pose sekarang */
    var rsMag = 0.0
    /** waktu animasi (stiker, teks); sama dengan [tl] kecuali di sekitar transisi, lihat TransTime.kt */
    var atl = tl
    /** Matriks linear layer (tanpa efek transisi): R · K(skx, sky) · S(s, s·ar). */
    fun lin(): DoubleArray = linOf(s, s * ar, skx, sky, r)
    /** Matriks linear akhir untuk digambar: efek transisi (putar `dr`, skala `sm`) dikerjakan DI LUAR transform layer. */
    fun drawLin(): DoubleArray {
        val l0 = lin(); if (dr == 0.0 && sm == 1.0) return l0
        return linMul(linOf(sm.coerceAtLeast(1e-4), sm.coerceAtLeast(1e-4), 0.0, 0.0, dr), l0)
    }
}

/** [poseOnly] = hanya transform (sampel motion blur): efek, mask, dan gaya tidak dievaluasi. */
private class RCtx(val cw: Double, val ch: Double, val fps: Int, val poseOnly: Boolean = false) { val out = ArrayList<Layer>(); val keys = ArrayList<IntArray>() }

/** Pengaturan motion blur milik klip ini sendiri, atau null. */
private fun mblurOf(c: Clip, tl: Double, fps: Int): DoubleArray? {
    if (c.efx.isEmpty()) return null
    val e = c.efx.firstOrNull { it.on && it.type == EFX_MOBLUR } ?: return null
    val angle = evalProp(c, efxKey(e.id, "shutter"), tl)
    if (angle < 1.0) return null
    val n = evalProp(c, efxKey(e.id, "samples"), tl).roundToInt().coerceIn(4, 24)
    val tune = evalProp(c, efxKey(e.id, "tune"), tl).coerceIn(0.0, 4.0)
    if (angle * tune < 1.0) return null
    var on = 0
    if (evalProp(c, efxKey(e.id, "pos"), tl) >= .5) on = on or MB_POS
    if (evalProp(c, efxKey(e.id, "scl"), tl) >= .5) on = on or MB_SCALE
    if (evalProp(c, efxKey(e.id, "ang"), tl) >= .5) on = on or MB_ANGLE
    if (on == 0) return null
    return doubleArrayOf(angle * tune / 360.0 / fps.coerceAtLeast(1), n.toDouble(), on.toDouble())
}

private const val MB_POS = 1
private const val MB_SCALE = 2
private const val MB_ANGLE = 4
/** komponen [poseOf] per saklar: x y s r dx dy dr sm ar skx sky */
private val MB_OF = intArrayOf(MB_POS, MB_POS, MB_SCALE, MB_ANGLE, MB_POS, MB_POS, MB_ANGLE, MB_SCALE, MB_SCALE, MB_ANGLE, MB_ANGLE)

private fun poseOf(l: Layer) = doubleArrayOf(l.x, l.y, l.s, l.r, l.dx, l.dy, l.dr, l.sm, l.ar, l.skx, l.sky)

/** Isi [Layer.mb]: render ulang transform di beberapa sub-waktu di dalam bukaan shutter. Sampel pertama = pose tengah. */
private fun fillMotionBlur(p: Project, rows: List<Track>, t: Double, res: List<Layer>) {
    val wanted = res.filter { it.mbCfg != null }
    if (wanted.isEmpty()) return
    for ((key, group) in wanted.groupBy { it.mbCfg!![0] to it.mbCfg!![1].toInt() }) {
        val (shutter, n) = key
        val poses = group.map { l -> arrayListOf(poseOf(l)) }
        // group yang efeknya dikerjakan di ruang group: transformnya dicatat pada sub-waktu yang sama
        val spaced = group.flatMap { it.gfx }.filter { it.space != null }.distinctBy { it.id }
        val spaceAt = spaced.map { ArrayList<DoubleArray>(n) }
        for (i in 0 until n) {
            val ts = t + shutter * (i / (n - 1.0) - .5)
            val ctx = RCtx(p.canvas.w.toDouble(), p.canvas.h.toDouble(), p.fps, poseOnly = true)
            renderRows(ctx, rows, ts, emptyList(), IntArray(0), 0, emptyList())
            val byId = ctx.out.associateBy { it.c.id }
            group.forEachIndexed { j, l -> poses[j].add(byId[l.c.id]?.let { poseOf(it) } ?: poses[j][0]) }
            spaced.forEachIndexed { g, fx ->
                val at = ctx.out.firstNotNullOfOrNull { l -> l.gfx.firstOrNull { it.id == fx.id }?.space }
                spaceAt[g].add(at ?: fx.space!!)
            }
        }
        spaced.forEachIndexed { g, fx -> fx.spaceMb = spaceAt[g].toTypedArray() }
        group.forEachIndexed { j, l ->
            val c = poses[j][0]
            // komponen yang dimatikan ditahan di pose tengah, jadi tidak ikut mengaburkan
            val on = l.mbCfg!![2].toInt()
            for (a in poses[j]) for (k in a.indices) if (on and MB_OF[k] == 0) a[k] = c[k]
            val moving = poses[j].any { a -> a.indices.any { k -> abs(a[k] - c[k]) > (if (k == 2 || k == 7 || k == 8) .002 else .25) } }
            if (moving) { poses[j].removeAt(0); l.mb = poses[j].toTypedArray() }
        }
    }
}

private fun cmpKey(a: IntArray, b: IntArray): Int {
    val n = min(a.size, b.size)
    for (i in 0 until n) { if (a[i] != b[i]) return a[i].compareTo(b[i]) }
    return a.size.compareTo(b.size)
}

/**
 * SATU-SATUNYA sumber kebenaran tampilan. Rekursif: klip group aktif di t (termasuk jendela transisi) memanggil dirinya untuk anak pada
 * tau = (t - start) + inn, lalu menggabungkan transform group. Urutan z hierarkis (anak group berdempetan di slot z group).
 */
fun renderFrame(p: Project, t: Double): List<Layer> {
    val ctx = RCtx(p.canvas.w.toDouble(), p.canvas.h.toDouble(), p.fps)
    // macro slider template diterapkan di sini (salinan hasil di-cache), data proyek tidak pernah ditimpa
    val rows = resolveControls(p).tracks
    renderRows(ctx, rows, t, emptyList(), IntArray(0), 0, emptyList())
    val idx = ctx.out.indices.sortedWith { a, b -> cmpKey(ctx.keys[a], ctx.keys[b]) }
    val res = ArrayList<Layer>(idx.size)
    var rank = 0
    for (i in idx) { val l = ctx.out[i]; l.z = rank++; res.add(l) }
    isolateMattes(res)
    fillMotionBlur(p, rows, t, res)
    return res
}

private fun renderRows(ctx: RCtx, rows: List<Track>, t: Double, parents: List<Pair<Clip, Props>>, zpre: IntArray, depth: Int, path: List<String>) {
    val n = rows.size; val cw = ctx.cw
    rows.forEachIndexed { ti, tr ->
        tr.clips.forEachIndexed { ci, c ->
            val prev = tr.clips.getOrNull(ci - 1); val next = tr.clips.getOrNull(ci + 1)
            var v0 = c.start; var v1 = c.start + c.dur; var fi: Pair<String, Double>? = null; var fo: Pair<String, Double>? = null
            val ct = c.trans
            if (ct != null && ct.type != "none" && prev != null && adj(prev, c)) {
                val d = ct.dur; if (t >= c.start - d / 2 && t <= c.start + d / 2) fi = ct.type to ((t - (c.start - d / 2)) / d).let { x -> if (ct.type.startsWith(GL_TR)) x else if ("_ease" in ct.p) trEaseOf(ct.p, x) else x }; v0 -= d / 2
            }
            val nt = next?.trans
            if (next != null && nt != null && nt.type != "none" && adj(c, next)) {
                val d = nt.dur; if (t >= next.start - d / 2 && t <= next.start + d / 2) fo = nt.type to ((t - (next.start - d / 2)) / d).let { x -> if (nt.type.startsWith(GL_TR)) x else if ("_ease" in nt.p) trEaseOf(nt.p, x) else x }; v1 += d / 2
            }
            if (!(t >= v0 && t < v1)) return@forEachIndexed
            if (c.hidden || c.isAudioOnly) return@forEachIndexed   // klip audio tidak punya gambar: hanya didengar (mixer)
            val tl = (t - c.start).coerceIn(0.0, c.dur)
            // waktu SUMBER selama transisi (kedua klip tetap berjalan, lihat TransTime.kt); keyframe tetap memakai tl
            val pad = transPad(prev, c, next)
            val atl = transLocal(c, t - c.start, pad, footage = false)   // stiker, teks, efek, dock Motion: ikut tidak berhenti
            var dx = 0.0; var dy = 0.0; var dr = 0.0; var sm = 1.0; var clip: TrClip? = null
            for (k in 0..1) { val fx = if (k == 0) fi else fo
                if (fx != null) { val r = trFx(fx.first, fx.second, if (k == 0) "in" else "out", cw); dx += r.dx; dy += r.dy; dr += r.dr; sm *= r.sm; if (r.clip != null) clip = r.clip }
            }
            val key = zpre + intArrayOf((n - ti) * 10 + (if (fi != null) 2 else if (fo != null) 0 else 1))
            val motion = procPose(c, atl, cw, ctx.ch, ctx.fps)
            // transisi pustaka: dua sisi ditandai, dicampur shader di GlCompositor
            var trn: TrnTag? = null
            if (fi != null && fi.first.startsWith(GL_TR) && ct != null) trn = TrnTag(c.id, fi.first, fi.second.coerceIn(0.0, 1.0), true, ct.p)
            else if (fo != null && fo.first.startsWith(GL_TR) && next != null && nt != null) trn = TrnTag(next.id, fo.first, fo.second.coerceIn(0.0, 1.0), false, nt.p)
            if (c.type == GROUP) {
                if (depth >= MAX_DEPTH) return@forEachIndexed
                val gp = applyPose(propsAt(c, tl), motion)
                val tau = transLocal(c, t - c.start, pad).coerceIn(0.0, max(0.0, c.dur - 1e-4)) + c.inn
                val start = ctx.out.size
                renderRows(ctx, c.children, tau, parents + (c to gp), key, depth + 1, path + c.id)
                val count = ctx.out.size - start
                if (count > 0) {
                    val needFx = clip != null || dr != 0.0 || sm != 1.0 || trn != null
                    val gefx = effectsAt(c, tl, atl)   // ikut dihitung di sampel motion blur: keputusan FBO harus sama
                    val gbm = c.bmCode
                    // blend mode wajib lewat FBO: isi group harus jadi SATU gambar dulu sebelum di-blend
                    val viaFbo = needFx || gefx != null || gbm != BM_NORMAL || (gp.o < .999 && count >= 2)
                    val fx = if (viaFbo) GroupFx(c.id, dx, dy, dr, sm, clip, gp.o, gefx, gbm, trn) else null
                    if (fx != null && gefx != null && needsLayerSpace(c)) fx.space = groupSpace(parents + (c to gp))
                    val gmb = if (ctx.poseOnly) null else mblurOf(c, tl, ctx.fps)
                    for (i in start until ctx.out.size) {
                        val l = ctx.out[i]
                        if (gmb != null && l.mbCfg == null) l.mbCfg = gmb
                        if (fx != null) l.gfx = listOf(fx) + l.gfx
                        else { l.o *= gp.o; l.dx += dx; l.dy += dy }
                    }
                }
                return@forEachIndexed
            }
            var q = applyPose(parented(rows, c, t, live = ParentMotion(cw, ctx.ch, ctx.fps)), motion)
            if (c.sh?.shape == NULL_SHAPE) q = q.copy(o = 0.0)   // null object: hanya induk transform, tidak pernah tergambar
            for (k in parents.indices.reversed()) { val (g, gp) = parents[k]; q = composeGroupP(g, gp, q) }
            val src = if (c.m != null) transSrc(c, t - c.start, pad) else 0.0
            var cp = if (c.type == "media") cropAt(c, tl) else null
            var fxSrc = c
            // lapisan baseOffset (pan / zoom user) di ATAS animasi: bingkai tetap, isi yang bergeser
            val off = if (c.type == "media") offsetPose(c, q, cp, cw.toFloat(), ctx.ch.toFloat(), dr, sm) else null
            if (off != null) { q = off.q; cp = off.cp; fxSrc = off.fxClip; dx += off.dx; dy += off.dy }
            ctx.out.add(Layer(c, q.x, q.y, q.s, q.r, q.o, dx, dy, dr, sm, clip, 0, tl, src,
                if (c.type == "text") valOf(c, "ts", tl) else 0.0, if (c.type == "text") valOf(c, "tw", tl) else 0.0,
                if (c.type == "shape") valOf(c, "ss", tl) else 0.0, if (c.type == "shape") valOf(c, "sw", tl) else 0.0, path,
                cp = cp, fx = if (c.type == "media" && !ctx.poseOnly) fxAt(fxSrc, tl) else null,
                ar = q.ar, skx = q.skx, sky = q.sky, efx = if (ctx.poseOnly) null else effectsAt(c, tl, atl), bm = c.bmCode,
                sty = if ((c.type == "text" || c.type == "shape") && !ctx.poseOnly) styleAt(c, tl, atl) else null, trn = trn)
                .also { it.atl = atl; if (!ctx.poseOnly) it.mbCfg = mblurOf(c, tl, ctx.fps) })
            ctx.keys.add(key)
        }
    }
}

/* ================= frame providers ================= */

interface FrameProvider { fun frame(l: Layer): Bitmap?
fun missing(l: Layer): Boolean }
object NoFrames : FrameProvider { override fun frame(l: Layer): Bitmap? = null; override fun missing(l: Layer) = false }

internal fun scaledDims(w: Int, h: Int, longSide: Int): Pair<Int, Int> {
    if (w <= 0 || h <= 0) return 0 to 0
    val k = min(1.0, longSide.toDouble() / max(w, h)); return max(2, (w * k).roundToInt()) to max(2, (h * k).roundToInt())
}

internal fun decodeImage(path: String, longSide: Int): Bitmap {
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
class SeqDecoder(path: String, private val longSide: Int, private val recycle: Boolean = false, owner: CodecBudget.Owner = CodecBudget.Owner.PREVIEW) : Closeable {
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
    private var lease: CodecBudget.Lease? = null
    @Volatile private var revoked = false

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
            val mimeS = fmt.getString(MediaFormat.KEY_MIME)!!
            lease = CodecBudget.acquire(owner, CodecBudget.Kind.DEC, mimeS, w.toLong() * h, "seq") { revoked = true }
                ?: throw IOException("no decoder budget")
            val c = MediaCodec.createDecoderByType(mimeS)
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

    override fun close() { runCatching { codec?.stop() }; runCatching { codec?.release() }; codec = null; runCatching { ext.release() }; CodecBudget.release(lease); lease = null }
}

/** Beberapa decoder per file (maks 2) & total dibatasi; dipilih yang posisinya paling dekat. Hanya satu thread. */
class DecoderPool(private val longSide: Int, private val recycle: Boolean = false, private val maxTotal: Int = 4, private val owner: CodecBudget.Owner = CodecBudget.Owner.PREVIEW) : Closeable {
    private val byPath = HashMap<String, MutableList<SeqDecoder>>(); private var tick = 0L
    fun frame(path: String, us: Long): Bitmap? {
        val list = byPath.getOrPut(path) { ArrayList() }
        var d = list.firstOrNull { it.near(us) }
        if (d == null) {
            if (list.size < 2) { evictIfFull(); d = SeqDecoder(path, longSide, recycle, owner).also { list.add(it) } }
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
    private val seqBad = ConcurrentHashMap<String, Long>() // path -> boleh dicoba lagi setelah (ms)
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
        val nb = seqBad[r.path]
        if (nb == null || SystemClock.elapsedRealtime() > nb) {
            try { seqBad.remove(r.path); return pool.frame(r.path, us) }
            catch (e: Throwable) { seqBad[r.path] = SystemClock.elapsedRealtime() + 8_000L; pool.drop(r.path); Diag.warn("FrameStore seq decoder gagal, retry 8s", e) }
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
    private val pool = DecoderPool(longSide, recycle = true, maxTotal = 3, owner = CodecBudget.Owner.EXPORT)
    private val rets = HashMap<String, MediaMetadataRetriever>()
    private val imgs = HashMap<String, Bitmap>()
    private val lastKey = HashMap<String, Long>(); private val lastBmp = HashMap<String, Bitmap?>()
    private val seqBad = HashMap<String, Long>(); private val bad = HashSet<String>()
    override fun missing(l: Layer) = l.c.m?.path?.let { it in bad } ?: false
    override fun frame(l: Layer): Bitmap? {
        val m = l.c.m ?: return null; val path = m.path ?: return null; if (path in bad) return null
        return try {
            when (m.kind) {
                "image" -> imgs.getOrPut(path) { decodeImage(path, longSide) }
                "video" -> {
                    val us = (l.srcT * 1e6).toLong()
                    val nb = seqBad[path]
                    if (nb == null || SystemClock.elapsedRealtime() > nb) {
                        try { seqBad.remove(path); return pool.frame(path, us) } catch (e: Throwable) { seqBad[path] = SystemClock.elapsedRealtime() + 5_000L; pool.drop(path); Diag.warn("ExportFrames seq decoder gagal", e) }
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
    private val tmp = Path(); private val rect = RectF(); private val dst = RectF(); private val mtx = android.graphics.Matrix()
    private val rich = RichPaint()
    private fun pathOf(k: String) = paths.getOrPut(k) { Path().also { SHAPES[k]!!.build(it) } }

    private fun typeface(font: String, weight: Double): Typeface = AppFonts.face(font, weight.toInt().coerceIn(1, 1000))

    /** Posisi kursor di akhir teks, ruang lokal layer: [x, y tengah, setengah tinggi, sudut derajat]. */
    fun caretOf(l: Layer): FloatArray? {
        val t = l.c.tx ?: return null; val size = l.ts.toFloat().coerceAtLeast(1f)
        val st = l.sty?.text
        if (st != null) return rich.caret(t, st, size, typeface(t.font, l.tw))
        setupText(l); val lines = t.text.split('\n'); val lh = size * 1.1f
        return floatArrayOf(txt.measureText(lines.last()) / 2f, -lines.size * lh / 2 + (lines.size - .5f) * lh, size * .48f, 0f)
    }

    fun boxOf(l: Layer, W: Float, H: Float): Pair<Float, Float> = when (l.c.type) {
        "text" -> { val t = l.c.tx!!; val ts = l.sty?.text
            if (ts != null) rich.textBox(t, ts, l.ts.toFloat().coerceAtLeast(1f), typeface(t.font, l.tw))
            else {
                setupText(l); val lines = t.text.split('\n'); val ls = l.ts.toFloat()
                val w = lines.maxOf { txt.measureText(it) } + if (t.bg) ls * .9f else 0f
                val h = lines.size * ls * 1.1f + if (t.bg) ls * .3f else 0f; w to h
            } }
        "shape" -> l.ss.toFloat() to (l.ss * l.c.sh!!.asp).toFloat()
        else -> { val m = l.c.m; if (l.c.type == "media" && m != null) mediaBox(m, W, H) else W to H }
    }
    private val cr5 = FloatArray(5)
    /** Bingkai terlihat layer di ruang lokal [kiri, atas, kanan, bawah, radius]: crop untuk media, kotak penuh untuk lainnya. Dipakai hit-test & kotak seleksi. */
    /** Batas gambar teks / shape (termasuk outline, shadow, ruang animasi) di ruang lokal layer: ukuran raster GL. rs = skala raster. */
    fun contentBounds(l: Layer, W: Float, H: Float, rs: Double, out: RectF) {
        val st = l.sty
        if (l.c.type == "text") {
            val t = l.c.tx!!
            val ts = st?.text
            if (ts != null) { rich.textBounds(t, ts, l.ts.toFloat().coerceAtLeast(1f), typeface(t.font, l.tw), rs, out); return }
            val (bw, bh) = boxOf(l, W, H); val pad = max(l.ts.toFloat() * .25f, (2.0 / rs).toFloat())
            out.set(-bw / 2 - pad, -bh / 2 - pad, bw / 2 + pad, bh / 2 + pad); return
        }
        val sh = l.c.sh ?: return
        val ss = st?.shape
        if (ss != null) { rich.shapeBounds(l, ss, if (ss.nodes == null) pathOf(sh.shape) else null, rs, out); return }
        shapeBounds(sh.shape, rect)
        val sw = strokeW(l); val hw = if (sh.stroke != null && sw > 0f) sw / 2 else 0f
        val sx = (l.ss / 100).toFloat(); val sy = (l.ss * sh.asp / 100).toFloat(); val px = (2.0 / rs).toFloat()
        val x0 = (rect.left - hw) * sx; val x1 = (rect.right + hw) * sx; val y0 = (rect.top - hw) * sy; val y1 = (rect.bottom + hw) * sy
        out.set(min(x0, x1) - px, min(y0, y1) - px, max(x0, x1) + px, max(y0, y1) + px)
    }
    fun frameOf(l: Layer, W: Float, H: Float, out: FloatArray) { val (bw, bh) = boxOf(l, W, H); cropLocalInto(l.cp, bw, bh, out) }
    private fun setupText(l: Layer) { val t = l.c.tx!!; txt.textSize = l.ts.toFloat().coerceAtLeast(1f); txt.typeface = typeface(t.font, l.tw); txt.color = t.color }

    fun draw(cv: android.graphics.Canvas, p: Project, t: Double, fp: FrameProvider, thumb: Boolean = false, layers: List<Layer> = renderFrame(p, t), effects: Boolean = false) {
        val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        cv.save(); cv.clipRect(0f, 0f, W, H); cv.drawColor(p.canvas.bg)
        val ordered = if (layers.size > 1) layers.sortedBy { it.z } else layers
        // canvas hardware memakai RenderEffect, canvas bitmap memakai versi software
        if (effects) drawSeqFx(cv, ordered, 0, W, H, fp, thumb)
        else for (l in ordered) drawLayer(cv, l, W, H, fp, thumb)
        cv.restore()
    }

    /* Blend mode jalur Canvas (cadangan bila GL gagal, dan thumbnail): objek digambar ke layer sementara lalu ditempel dengan BlendMode Android. */
    private val blendPaint = Paint()
    private fun androidBlend(code: Int): BlendMode? = when (code) {
        BM_MULTIPLY -> BlendMode.MULTIPLY; BM_SCREEN -> BlendMode.SCREEN; BM_OVERLAY -> BlendMode.OVERLAY
        BM_SOFT_LIGHT -> BlendMode.SOFT_LIGHT; BM_HARD_LIGHT -> BlendMode.HARD_LIGHT; BM_ADD -> BlendMode.PLUS
        BM_DARKEN -> BlendMode.DARKEN; BM_LIGHTEN -> BlendMode.LIGHTEN; BM_DIFFERENCE -> BlendMode.DIFFERENCE
        BM_COLOR_DODGE -> BlendMode.COLOR_DODGE; BM_COLOR_BURN -> BlendMode.COLOR_BURN
        BM_MATTE -> BlendMode.DST_IN; BM_CUT -> BlendMode.DST_OUT
        else -> null
    }
    /** Buka layer ber-blend; true = pemanggil wajib `cv.restore()` setelah menggambar. */
    private fun beginBlend(cv: android.graphics.Canvas, code: Int, o: Double): Boolean {
        val m = androidBlend(code) ?: return false
        blendPaint.reset(); blendPaint.blendMode = m; blendPaint.alpha = (o.coerceIn(0.0, 1.0) * 255).roundToInt()
        cv.saveLayer(null, blendPaint)
        return true
    }

    /** Sama urutannya dengan GlCompositor.drawSeq: efek group membungkus seluruh anaknya, efek klip membungkus layernya. */
    private fun drawSeqFx(cv: android.graphics.Canvas, ls: List<Layer>, depth: Int, W: Float, H: Float, fp: FrameProvider, thumb: Boolean) {
        var i = 0
        while (i < ls.size) {
            val l = ls[i]
            if (l.gfx.size <= depth) {
                // blend DI LUAR efek: efek membungkus layer di RenderNode sendiri, jadi blend harus membungkus RenderNode itu
                val bl = beginBlend(cv, l.bm, 1.0)
                withEffects(cv, l.efx, W, H) { c -> drawLayer(c, l, W, H, fp, thumb, blend = false) }
                if (bl) cv.restore()
                i++; continue
            }
            val gid = l.gfx[depth].id; var j = i + 1
            while (j < ls.size && ls[j].gfx.size > depth && ls[j].gfx[depth].id == gid) j++
            val run = ls.subList(i, j)
            val gbl = beginBlend(cv, l.gfx[depth].bm, l.gfx[depth].o)
            val iso = !gbl && l.gfx[depth].id.startsWith("matte:")
            if (iso) cv.saveLayer(null, null)
            withEffects(cv, l.gfx[depth].efx, W, H) { c -> drawSeqFx(c, run, depth + 1, W, H, fp, thumb) }
            if (gbl || iso) cv.restore()
            i = j
        }
    }

    private fun withEffects(cv: android.graphics.Canvas, passes: List<FxPass>?, W: Float, H: Float, body: (android.graphics.Canvas) -> Unit) {
        if (passes == null) { body(cv); return }
        if (!cv.isHardwareAccelerated) { drawSoftFx(cv, passes, W, H, body); return }
        val effect = renderEffectOf(passes)
        if (effect == null) { body(cv); return }
        val node = RenderNode("efx")
        node.setPosition(0, 0, W.roundToInt(), H.roundToInt())
        node.setRenderEffect(effect)
        val rc = node.beginRecording()
        try { body(rc) } finally { node.endRecording() }
        cv.drawRenderNode(node)
    }

    /** sisi terpanjang bitmap kerja efek software */
    var softLong = 360f

    /** Untuk canvas bitmap (frame preview gerak): gambar ke bitmap kecil, olah, lalu tempel. */
    private fun drawSoftFx(cv: android.graphics.Canvas, passes: List<FxPass>, W: Float, H: Float, body: (android.graphics.Canvas) -> Unit) {
        val s = min(1f, softLong / max(W, H))
        val w = max(1, (W * s).roundToInt()); val h = max(1, (H * s).roundToInt())
        var bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp); c.scale(w / W, h / H); body(c)
        for (p in passes) when (p.type) {
            EFX_BLUR -> {
                val r = (p.a * .5f * s).roundToInt()
                if (r > 0) {
                    // salin mentah (premultiplied): semua kanal diperlakukan sama
                    val buf = java.nio.IntBuffer.allocate(w * h); bmp.copyPixelsToBuffer(buf)
                    boxBlur(buf.array(), w, h, r)
                    buf.rewind(); bmp.copyPixelsFromBuffer(buf)
                }
            }
            else -> colorFnOf(p)?.let { fn ->
                val buf = java.nio.IntBuffer.allocate(w * h); bmp.copyPixelsToBuffer(buf)
                gradePixels(buf.array(), fn)
                buf.rewind(); bmp.copyPixelsFromBuffer(buf)
            }
        }
        cv.drawBitmap(bmp, null, RectF(0f, 0f, W, H), Paint(Paint.FILTER_BITMAP_FLAG))
        bmp.recycle()
    }

    /** Padanan shader di GlEffects: blur sigma = radius / 2, efek warna didekati matriks (khusus thumbnail). Ukuran dalam piksel kanvas. */
    private fun renderEffectOf(passes: List<FxPass>): RenderEffect? {
        var out: RenderEffect? = null
        for (p in passes) {
            val next = when (p.type) {
                EFX_BLUR -> {
                    // radius Android -> sigma = 0.57735 * radius + 0.5
                    val r = (p.a * .5f - .5f) / .57735f
                    if (r <= 0f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP)
                }
                else -> colorFnOf(p)?.let { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(colorMatrixApprox(it))) }
            } ?: continue
            val prev = out
            out = if (prev == null) next else RenderEffect.createChainEffect(next, prev)
        }
        return out
    }

    private fun drawLayer(cv: android.graphics.Canvas, l: Layer, W: Float, H: Float, fp: FrameProvider, thumb: Boolean, blend: Boolean = true) {
        val (bw, bh) = boxOf(l, W, H)
        // jalur Canvas tidak menjalankan shader transisi: klip masuk memudar di atas klip keluar
        val tg = l.trn
        val lo = if (tg != null && tg.incoming) l.o * tg.p else l.o
        cv.save()
        cv.translate(W / 2 + (l.x + l.dx).toFloat(), H / 2 + (l.y + l.dy).toFloat())
        val dl = l.drawLin(); mtx.setValues(floatArrayOf(dl[0].toFloat(), dl[2].toFloat(), 0f, dl[1].toFloat(), dl[3].toFloat(), 0f, 0f, 0f, 1f)); cv.concat(mtx)
        // layer ber-blend: opacity ikut di paint layer; jalur efek (blend = false) sudah membungkusnya dari luar
        val bl = blend && beginBlend(cv, l.bm, lo)
        if (!bl && lo < .999) cv.saveLayerAlpha(null, (lo.coerceIn(0.0, 1.0) * 255).roundToInt())
        when (val k = l.clip) {
            is Circ -> { tmp.reset(); tmp.addCircle(0f, 0f, (k.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat().coerceAtLeast(0f), Path.Direction.CW); cv.clipPath(tmp) }
            is Inset -> {
                rect.set(-bw / 2 + (k.left / 100 * bw).toFloat(), -bh / 2 + (k.top / 100 * bh).toFloat(), bw / 2 - (k.right / 100 * bw).toFloat(), bh / 2 - (k.bottom / 100 * bh).toFloat())
                tmp.reset(); if (!rect.isEmpty) tmp.addRoundRect(rect, min(rect.width() / 2, (k.roundPct / 100 * bw).toFloat()), min(rect.height() / 2, (k.roundPct / 100 * bh).toFloat()), Path.Direction.CW)
                cv.clipPath(tmp)
            }
            null -> {}
        }
        val cpv = l.cp
        if (cpv != null) {
            cropLocalInto(cpv, bw, bh, cr5); rect.set(cr5[0], cr5[1], cr5[2], cr5[3])
            tmp.reset(); tmp.addRoundRect(rect, cr5[4], cr5[4], Path.Direction.CW); cv.clipPath(tmp)
        }
        drawContent(cv, l, bw, bh, fp, thumb)
        if (bl || lo < .999) cv.restore()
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
    /** Path preset (satuan path, di-cache): untuk raster GPU. Jangan diubah. */
    fun shapePath(key: String): Path = pathOf(key)
    fun strokeW(l: Layer): Float { val sh = l.c.sh ?: return 0f; val def = SHAPES[sh.shape] ?: return 0f; return if (def.starStroke) 6f else l.sw.toFloat() }

    private fun drawMedia(cv: android.graphics.Canvas, l: Layer, bw: Float, bh: Float, fp: FrameProvider, thumb: Boolean) {
        val m = l.c.m!!
        cv.save(); cv.clipRect(-bw / 2, -bh / 2, bw / 2, bh / 2)
        if (m.kind == "sample") { drawSample(cv, m.hue, l.c.inn + l.atl * l.c.speed, bw, bh, thumb); cv.restore(); return }
        val bmp = fp.frame(l)
        if (bmp != null) {
            val cover = m.fit != "contain"; val kx = bw / bmp.width; val ky = bh / bmp.height; val k = if (cover) max(kx, ky) else min(kx, ky)
            val sp = spriteOf(m.path)
            if (sp == null) { val w = bmp.width * k; val h = bmp.height * k; dst.set(-w / 2, -h / 2, w / 2, h / 2); cv.drawBitmap(bmp, null, dst, bmpP) }
            else {
                val f = spriteFrame(sp, l.atl); val fw = bmp.width / sp[0]; val fh = bmp.height / sp[1]
                val src = android.graphics.Rect((f % sp[0]) * fw, (f / sp[0]) * fh, (f % sp[0] + 1) * fw, (f / sp[0] + 1) * fh)
                val kk = if (cover) max(bw / fw, bh / fh) else min(bw / fw, bh / fh)
                dst.set(-fw * kk / 2, -fh * kk / 2, fw * kk / 2, fh * kk / 2); cv.drawBitmap(bmp, src, dst, bmpP)
            }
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
        val t = l.c.tx!!
        val ts = l.sty?.text
        if (ts != null) { rich.drawText(cv, t, ts, l.ts.toFloat().coerceAtLeast(1f), typeface(t.font, l.tw), bw, bh); return }
        setupText(l); val ls = l.ts.toFloat(); val lines = t.text.split('\n'); val lh = ls * 1.1f
        if (t.bg) { fill.color = 0xFF111111.toInt(); rect.set(-bw / 2, -bh / 2, bw / 2, bh / 2); cv.drawRoundRect(rect, ls * .4f, ls * .4f, fill) }
        val fm = txt.fontMetrics; val top = -lines.size * lh / 2
        lines.forEachIndexed { i, s -> cv.drawText(s, 0f, top + i * lh + lh / 2 - (fm.ascent + fm.descent) / 2, txt) }
    }

    private fun drawShape(cv: android.graphics.Canvas, l: Layer) {
        val sh = l.c.sh!!
        val ss = l.sty?.shape
        if (ss != null) { rich.drawShape(cv, l, ss, if (ss.nodes == null) pathOf(sh.shape) else null); return }
        val def = SHAPES[sh.shape]!!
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

internal const val THUMB_SIDE = 960

/** Versi tajam untuk thumbnail lama yang kecil. Null kalau file aslinya sudah tidak ada. */
internal fun sharpThumb(m: MediaRef, out: File): Bitmap? {
    val src = m.path?.let(::File)?.takeIf { it.exists() } ?: return null
    val b = when (m.kind) {
        "image" -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(src)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val k = min(1.0, THUMB_SIDE.toDouble() / max(info.size.width, info.size.height))
            d.setTargetSize(max(1, (info.size.width * k).roundToInt()), max(1, (info.size.height * k).roundToInt()))
        }
        "video" -> MediaMetadataRetriever().let { r ->
            try {
                r.setDataSource(src.path)
                val dur = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                val (w, h) = scaledDims(m.w, m.h, THUMB_SIDE)
                if (w > 0) r.getScaledFrameAtTime(min(100_000L, (dur * 500_000).toLong()), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h) else null
            } finally { r.release() }
        }
        else -> null
    } ?: return null
    val tmp = File(out.path + ".tmp")
    tmp.outputStream().use { b.compress(if (b.hasAlpha() && m.kind == "image") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }
    tmp.renameTo(out)
    return b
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
            var srcW = 0; var srcH = 0
            val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                srcW = info.size.width; srcH = info.size.height
                val k = min(1.0, THUMB_SIDE.toDouble() / max(srcW, srcH)); d.setTargetSize(max(1, (srcW * k).roundToInt()), max(1, (srcH * k).roundToInt())) }
            // gambar dengan alpha (PNG / WebP / ...) disimpan sebagai PNG supaya transparansinya tidak jadi hitam di thumbnail
            val hasA = bmp.hasAlpha() && runCatching { var any = false; val px = IntArray(bmp.width); for (y in 0 until bmp.height step 4) { bmp.getPixels(px, 0, bmp.width, 0, y, bmp.width, 1); if (px.any { (it ushr 24) < 250 }) { any = true; break } }; any }.getOrDefault(false)
            val tfa = if (hasA) File(tdir, "$id.png") else tf
            tfa.outputStream().use { if (hasA) bmp.compress(Bitmap.CompressFormat.PNG, 100, it) else bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val ds = max(1, max(srcW, srcH) / 240)
            Asset(id, name, "image", f.path, tfa.path, 3.0, srcW / ds, srcH / ds)
        } else {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.path)
                val hasV = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                val dur = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                if (!hasV) { ProxyStore.request(ctx.applicationContext, f.path); Asset(id, name, "audio", f.path, null, dur.coerceAtLeast(.5)) }
                else {
                    var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) { val x = w; w = h; h = x }
                    val (tw, th) = scaledDims(w, h, THUMB_SIDE)
                    val b = if (tw > 0) r.getScaledFrameAtTime(min(100_000L, (dur * 500_000).toLong()), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, tw, th) else null
                    b?.let { tf.outputStream().use { o -> it.compress(Bitmap.CompressFormat.JPEG, 92, o) } }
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
    p.leafClips().forEach { c -> val m = c.m; if (m != null && m.kind != "sample") { val f = m.path?.let(::File); if (f == null || !f.exists() || f.length() == 0L) bad.add(c.id) } }
    return bad
}

/* ================= GL preview: clock, EGL, shader ================= */

internal const val LOGT = "SpliceGL"
internal val GL_ID4 = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
internal val GL_FLIP = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)

/**
 * Satu jam utama preview. Snapshot immutable di-swap lewat @Volatile: aman dibaca dari thread mana pun.
 * Mode sistem: berjalan dari System.nanoTime. Mode audio: jangkar (t, ns) diperbarui terus dari
 * AudioTrack.getTimestamp oleh thread mixer, sehingga video mengikuti audio.
 */
class MasterClock {
    private class St(val running: Boolean, val t: Double, val ns: Long, val audio: Boolean)
    @Volatile private var st = St(false, 0.0, 0L, false)
    val running: Boolean get() = st.running
    val audioDriven: Boolean get() = st.audio
    fun now(ns: Long = System.nanoTime()): Double { val s = st; return if (s.running) max(s.t, s.t + (ns - s.ns) / 1e9) else s.t }
    fun start(t: Double) { st = St(true, t, System.nanoTime(), false) }
    fun stop(t: Double) { st = St(false, t, 0L, false) }
    /** Mulai dengan jam audio: (t) = posisi timeline yang sedang terdengar pada waktu sistem (ns). */
    fun startAudio(t: Double, ns: Long) { st = St(true, t, ns, true) }
    /** Koreksi jangkar dari timestamp audio. Tidak pernah mundur untuk selisih kecil (< 40 ms). */
    fun anchor(t: Double, ns: Long) {
        val s = st; if (!s.running || !s.audio) return
        val cur = max(s.t, s.t + (ns - s.ns) / 1e9)
        val d = t - cur
        val nt = if (d >= 0.0 || d < -0.040) t else cur
        st = St(true, nt, ns, true)
    }
}

internal fun glShader(type: Int, src: String): Int {
    val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
    val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
    if (ok[0] == 0) { val log = GLES20.glGetShaderInfoLog(s); GLES20.glDeleteShader(s); throw IllegalStateException("shader: $log") }
    return s
}

internal fun glTexInit(target: Int) {
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
}

private const val GL_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aWarp;
uniform mat4 uMvp;
uniform vec4 uRect;
uniform mat4 uTexM;
uniform int uWarpOn;
out vec2 vUv;
out vec2 vLoc;
void main() {
    vec2 loc = vec2(mix(uRect.x, uRect.z, aPos.x), mix(uRect.y, uRect.w, aPos.y));
    vLoc = loc;
    vUv = (uTexM * vec4(aPos.x, 1.0 - aPos.y, 0.0, 1.0)).xy;
    vec2 q = uWarpOn == 1 ? aWarp : aPos;
    vec2 wl = vec2(mix(uRect.x, uRect.z, q.x), mix(uRect.y, uRect.w, q.y));
    gl_Position = uMvp * vec4(wl, 0.0, 1.0);
}
"""

private const val GL_FS_BODY = """in vec2 vUv;
in vec2 vLoc;
uniform vec4 uTint;
uniform vec2 uBox;
uniform int uClipT;
uniform vec4 uClipA;
uniform vec2 uClipR;
uniform int uCropOn;
uniform vec4 uCrop;
uniform float uCropRad;
uniform highp sampler2D uMaskTex;
uniform highp sampler2D uMaskPts;
uniform int uMaskM;
uniform int uStackN;          // mask bertumpuk: jumlah mask yang tepinya dihitung persis (0 = pakai tekstur saja)
uniform vec4 uStackA[8];      // jumlah titik, lunak (px), inversi, opasitas
uniform int uStackOp[8];
uniform float uStackInit;
uniform int uMaskT;
uniform vec4 uMaskA;
uniform vec4 uMaskB;
uniform vec4 uMaskC;
uniform vec4 uMaskD;
uniform vec2 uMaskE;
uniform int uKeyT;
uniform int uKeyAct;
uniform vec4 uKeyA;
uniform vec4 uKeyB;
uniform vec4 uKeyC;
uniform vec4 uEdit;
uniform int uPat;
out vec4 oColor;
float cvg(float d) {
    float w = max(fwidth(d), 0.0001);
    return clamp(0.5 - d / w, 0.0, 1.0);
}
vec2 cbcr(vec3 c) { return vec2(-0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b, 0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b); }
float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
vec3 ycc2rgb(float y, vec2 cc) { return vec3(y + 1.402 * cc.y, y - 0.344136 * cc.x - 0.714136 * cc.y, y + 1.772 * cc.x); }
vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}
vec3 hueRot(vec3 c, float a) {
    vec3 k = vec3(0.57735);
    float cs = cos(a); float sn = sin(a);
    return c * cs + cross(k, c) * sn + k * dot(k, c) * (1.0 - cs);
}
float sdStarQ(vec2 q, float n, float rho) {
    float an = 3.14159265 / n;
    float a = atan(q.x, q.y);
    float bn = mod(a + an, 2.0 * an) - an;
    vec2 p = length(q) * vec2(sin(abs(bn)), cos(bn));
    vec2 A = vec2(0.0, 1.0);
    vec2 B = rho * vec2(sin(an), cos(an));
    vec2 e = B - A; vec2 w = p - A;
    vec2 d = w - e * clamp(dot(w, e) / dot(e, e), 0.0, 1.0);
    float s = e.x * w.y - e.y * w.x;
    return length(d) * (s > 0.0 ? 1.0 : -1.0);
}
float sdPolyQ(vec2 q, float n) {
    float an = 3.14159265 / n;
    float a = atan(q.x, q.y);
    float bn = mod(a, 2.0 * an) - an;
    return length(q) * cos(bn) - cos(an);
}
// jarak bertanda persis (texel) ke poligon pen: dipakai di sekitar tepi, supaya sudut runcing tetap runcing
float penExact(vec2 p) {
    float best = 1.0e12;
    int wn = 0;
    vec2 a = texelFetch(uMaskPts, ivec2(uMaskM - 1, 0), 0).xy;
    for (int s = 0; s < uMaskM; s++) {
        vec2 b = texelFetch(uMaskPts, ivec2(s, 0), 0).xy;
        vec2 e = b - a;
        vec2 w = p - a;
        float t = clamp(dot(w, e) / max(dot(e, e), 1.0e-9), 0.0, 1.0);
        vec2 q = w - e * t;
        best = min(best, dot(q, q));
        if ((a.y <= p.y) != (b.y <= p.y)) {
            float xi = a.x + (p.y - a.y) / (b.y - a.y) * e.x;
            if (xi > p.x) wn += (b.y > a.y) ? 1 : -1;
        }
        a = b;
    }
    return wn != 0 ? -sqrt(best) : sqrt(best);
}
// cakupan seluruh tumpukan pada titik p (px ruang kotak): aturan yang sama dengan pembangun tekstur (GlMask.COV_FS)
float stackExact(vec2 p, float aa) {
    float acc = uStackInit;
    for (int k = 0; k < uStackN; k++) {
        int m = int(uStackA[k].x);
        float best = 1.0e30;
        bool inside = false;
        if (m > 0) {
            vec2 a = texelFetch(uMaskPts, ivec2(m - 1, k), 0).xy;
            for (int s = 0; s < m; s++) {
                vec2 b = texelFetch(uMaskPts, ivec2(s, k), 0).xy;
                vec2 e = b - a;
                vec2 w = p - a;
                float t = clamp(dot(w, e) / max(dot(e, e), 1.0e-6), 0.0, 1.0);
                vec2 d = w - e * t;
                best = min(best, dot(d, d));
                if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + e.x * (p.y - a.y) / e.y) inside = !inside;
                a = b;
            }
        }
        float dist = sqrt(best);
        float v = clamp(0.5 - (inside ? -dist : dist) / max(uStackA[k].y, aa), 0.0, 1.0);
        if (uStackA[k].z > 0.5) v = 1.0 - v;
        v *= uStackA[k].w;
        if (uStackOp[k] == 1) acc = acc * (1.0 - v);
        else if (uStackOp[k] == 2) acc = acc * v;
        else acc = acc + v - acc * v;
    }
    return acc;
}
float maskDist() {
    vec2 p = vLoc - uMaskA.xy;
    float cs = cos(uMaskB.x); float sn = sin(uMaskB.x);
    p = vec2(cs * p.x + sn * p.y, -sn * p.x + cs * p.y);
    if (uMaskT == 6) {
        vec2 at = vLoc * uMaskD.xy + 0.5;
        float cov = texture(uMaskTex, at).r;
        if (uStackN > 0) {
            // tekstur hanya dipercaya di daerah rata; di sekitar tepi (tetangga berbeda) dihitung persis
            float aa = max(length(fwidth(vLoc)), 0.001);
            vec2 texel = 1.0 / vec2(textureSize(uMaskTex, 0));
            float lo = cov, hi = cov;
            for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) {
                float c = texture(uMaskTex, at + vec2(float(i), float(j)) * texel).r;
                lo = min(lo, c); hi = max(hi, c);
            }
            if (hi - lo > 0.004) cov = stackExact(vLoc, aa);
        }
        return 0.5 - cov;
    }
    if (uMaskT == 1) {
        vec2 h = uMaskA.zw;
        float r = min(uMaskB.y, min(h.x, h.y));
        vec2 q = abs(p) - h + r;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }
    if (uMaskT == 2) {
        vec2 h = max(uMaskA.zw, vec2(0.001));
        float k0 = length(p / h);
        float k1 = length(p / (h * h));
        return k1 > 1.0e-6 ? k0 * (k0 - 1.0) / k1 : -min(h.x, h.y);
    }
    if (uMaskT == 3 || uMaskT == 4) {
        vec2 h = max(uMaskA.zw, vec2(0.001));
        vec2 q = p / h; q.y = -q.y;
        float d = uMaskT == 3 ? sdPolyQ(q, uMaskC.x) : sdStarQ(q, uMaskC.x, uMaskC.y);
        return d * min(h.x, h.y);
    }
    float sc = max(uMaskD.w, 0.001);
    vec2 pf = p / sc;
    vec2 uv = pf * uMaskD.xy + 0.5;
    vec2 ex = max(abs(uv - 0.5) - 0.5, 0.0);
    float d = texture(uMaskTex, clamp(uv, 0.0, 1.0)).r;
    d += length(ex * uMaskE);
    // tekstur jarak kasar (±1 texel = beberapa piksel): di dekat tepi diganti hitungan persis
    if (uMaskM > 2 && abs(d) < 1.6) d = mix(penExact(uv * uMaskE), d, smoothstep(1.1, 1.6, abs(d)));
    return d * uMaskD.z * sc;
}
float keySel(vec3 rgb) {
    if (uKeyT == 1) {
        vec2 d2 = cbcr(rgb) - cbcr(uKeyC.rgb);
        float dy = luma(rgb) - luma(uKeyC.rgb);
        float d = length(vec3(d2, dy * 0.5));
        return 1.0 - smoothstep(uKeyA.x, uKeyA.x + max(uKeyB.x, 0.001), d);
    }
    if (uKeyT == 3) {
        float d = distance(cbcr(rgb), cbcr(uKeyC.rgb));
        return 1.0 - smoothstep(uKeyA.x, uKeyA.x + max(uKeyB.x, 0.001), d);
    }
    if (uKeyT == 2) {
        vec3 hsv = rgb2hsv(rgb);
        float dh = abs(mod(hsv.x * 360.0 - uKeyA.x + 180.0, 360.0) - 180.0);
        float sh = 1.0 - smoothstep(uKeyA.y, uKeyA.y + max(uKeyB.x, 0.5), dh);
        float ss = smoothstep(uKeyA.z - 0.06, uKeyA.z + 0.06, hsv.y);
        float sv = smoothstep(0.02, 0.1, hsv.z);
        return sh * ss * sv;
    }
    float L = luma(rgb);
    float s = max(uKeyB.x, 0.002);
    return smoothstep(uKeyA.x - s, uKeyA.x, L) * (1.0 - smoothstep(uKeyA.y, uKeyA.y + s, L));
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
    if (uCropOn == 1) {
        vec2 chs = (uCrop.zw - uCrop.xy) * 0.5;
        vec2 cq = abs(vLoc - (uCrop.xy + uCrop.zw) * 0.5) - (chs - vec2(uCropRad));
        cov *= cvg(length(max(cq, 0.0)) + min(max(cq.x, cq.y), 0.0) - uCropRad);
    }
    if (uMaskT != 0) {
        float md = maskDist();
        float w = max(uMaskB.z, fwidth(md));
        float a = clamp(0.5 - md / max(w, 0.0001), 0.0, 1.0);
        a = a * a * (3.0 - 2.0 * a);
        if (uMaskB.w > 0.5) a = 1.0 - a;
        cov *= a;
    }
    if (uKeyT != 0) {
        float a0 = c.a;
        vec3 rgb = a0 > 0.0001 ? clamp(c.rgb / a0, 0.0, 1.0) : vec3(0.0);
        float sel = keySel(rgb);
        float ka = 1.0;
        if (uKeyAct == 0) { ka = 1.0 - sel; }
        else if (uKeyAct == 1) { ka = sel; }
        else {
            vec3 e = hueRot(rgb, uEdit.x);
            float g = luma(e);
            e = mix(vec3(g), e, uEdit.y) + uEdit.z;
            rgb = mix(rgb, clamp(e, 0.0, 1.0), sel);
        }
        if (uKeyB.y > 0.0) {
            vec2 pc = cbcr(rgb); vec2 kc = cbcr(uKeyC.rgb);
            float kl = length(kc);
            if (kl > 0.001) {
                vec2 kd = kc / kl;
                float comp = max(dot(pc, kd), 0.0);
                float near = 1.0 - smoothstep(0.0, 0.55, distance(pc, kc));
                pc -= kd * comp * uKeyB.y * near;
                rgb = clamp(ycc2rgb(luma(rgb), pc), 0.0, 1.0);
            }
        }
        float na = a0 * ka;
        c = vec4(rgb * na, na);
    }
    if (uPat == 1) {
        vec2 g = floor(vLoc / 26.0);
        float ch = mod(g.x + g.y, 2.0);
        c = vec4(vec3(mix(0.74, 0.88, ch)), 1.0);
    }
    oColor = c * uTint * cov;
}
"""

/**
 * Efek warna (Light / Color / Curves / LUT, sampai 4) dijalankan LANGSUNG di shader layer: tanpa tangkapan FBO, tanpa pass layar penuh, tanpa komposit.
 * Dulu satu layer bereferfek warna = tangkap + pass + tempel (3 pass layar penuh); kini satu gambar. Matematikanya salinan GlEffects (FX2): warna diolah
 * setelah mask / key / tint dan sebelum opacity layer, sama persis dengan urutan jalur tangkapan.
 */
private const val FX_INLINE_DECL = """
precision highp sampler3D;
uniform int uFxN;
uniform int uFxOp[4];
uniform float uFxV[20];
uniform float uFxAm[4];
uniform vec3 uFxLutMin;
uniform vec3 uFxLutScale;
uniform float uFxLutSize;
uniform sampler2D uFxCurve;
uniform sampler3D uFxLut;
float fxV[5];
const vec3 FX_LUMA = vec3(0.2126, 0.7152, 0.0722);
vec3 fxLight(vec3 c) {
    c = clamp(c * exp2(fxV[0]), 0.0, 1.0);
    float l = dot(c, FX_LUMA);
    float ws = 1.0 - smoothstep(0.0, 0.6, l);
    float wh = smoothstep(0.4, 1.0, l);
    c += fxV[4] * ws * (fxV[4] > 0.0 ? 1.0 - c : c) * 0.35;
    c += fxV[3] * wh * (fxV[3] > 0.0 ? 1.0 - c : c) * 0.35;
    return (c - 0.5) * fxV[2] + 0.5 + fxV[1];
}
vec3 fxColor(vec3 c) {
    c = clamp(c * vec3(1.0 + 0.2 * fxV[3], 1.0 - 0.2 * fxV[4], 1.0 - 0.2 * fxV[3]), 0.0, 1.0);
    float co = cos(radians(fxV[2]));
    float si = sin(radians(fxV[2]));
    c = clamp(vec3(
        dot(c, vec3(0.213 + co * 0.787 - si * 0.213, 0.715 - co * 0.715 - si * 0.715, 0.072 - co * 0.072 + si * 0.928)),
        dot(c, vec3(0.213 - co * 0.213 + si * 0.143, 0.715 + co * 0.285 + si * 0.140, 0.072 - co * 0.072 - si * 0.283)),
        dot(c, vec3(0.213 - co * 0.213 - si * 0.787, 0.715 - co * 0.715 + si * 0.715, 0.072 + co * 0.928 + si * 0.072))), 0.0, 1.0);
    c = clamp(mix(vec3(dot(c, FX_LUMA)), c, fxV[0]), 0.0, 1.0);
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    return mix(vec3(dot(c, FX_LUMA)), c, 1.0 + fxV[1] * (1.0 - sat));
}
vec3 fxCurves(vec3 c) {
    vec3 u = c * (255.0 / 256.0) + 0.5 / 256.0;
    return vec3(texture(uFxCurve, vec2(u.r, 0.5)).r, texture(uFxCurve, vec2(u.g, 0.5)).g, texture(uFxCurve, vec2(u.b, 0.5)).b);
}
vec3 fxLut(vec3 c, float amt) {
    vec3 u = clamp((c - uFxLutMin) * uFxLutScale, 0.0, 1.0);
    vec3 t = texture(uFxLut, u * ((uFxLutSize - 1.0) / uFxLutSize) + 0.5 / uFxLutSize).rgb;
    return mix(c, t, amt);
}
"""

private const val FX_INLINE_APPLY = """    vec4 oc = c * uTint * cov;
    if (uFxN > 0 && oc.a > 0.0001) {
        vec3 rgb = clamp(oc.rgb / oc.a, 0.0, 1.0);
        for (int o = 0; o < uFxN; o++) {
            int m = uFxOp[o];
            for (int k = 0; k < 5; k++) fxV[k] = uFxV[o * 5 + k];
            if (m == 2) rgb = fxLight(rgb);
            else if (m == 3) rgb = fxColor(rgb);
            else if (m == 4) rgb = fxCurves(rgb);
            else rgb = fxLut(rgb, uFxAm[o]);
            rgb = clamp(rgb, 0.0, 1.0);
        }
        oc = vec4(rgb * oc.a, oc.a);
    }
    oColor = oc;
}"""

internal fun glFsBody(inline: Boolean): String {
    if (!inline) return GL_FS_BODY
    val a = "void main() {\n    vec4 c = texture(uTex, vUv);"
    val b = "    oColor = c * uTint * cov;\n}"
    check(GL_FS_BODY.contains(a) && GL_FS_BODY.contains(b)) { "shader utama berubah: titik sisip efek inline tidak ditemukan" }
    return GL_FS_BODY.replace(a, FX_INLINE_DECL + a).replace(b, FX_INLINE_APPLY)
}

private fun glFs(oes: Boolean, inline: Boolean = false): String =
    (if (oes) "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n" else "#version 300 es\n") +
        "precision highp float;\n" + (if (oes) "uniform samplerExternalOES uTex;\n" else "uniform sampler2D uTex;\n") + glFsBody(inline)

internal class GlProg(oes: Boolean, inline: Boolean = false) {
    val id: Int
    /** efek warna inline (-1 bila program dibuat tanpa efek inline) */
    val fxN: Int; val fxOp: Int; val fxV: Int; val fxAm: Int; val fxLutMin: Int; val fxLutScale: Int; val fxLutSize: Int
    val mvp: Int; val rect: Int; val texM: Int; val tex: Int; val tint: Int; val box: Int; val clipT: Int; val clipA: Int; val clipR: Int
    val cropOn: Int; val crop: Int; val cropRad: Int
    val maskTex: Int; val maskT: Int; val maskA: Int; val maskB: Int; val maskC: Int; val maskD: Int; val maskE: Int
    val keyT: Int; val keyAct: Int; val keyA: Int; val keyB: Int; val keyC: Int; val edit: Int; val pat: Int; val warpOn: Int
    val maskM: Int; val stackN: Int; val stackA: Int; val stackOp: Int; val stackInit: Int
    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, GL_VS); val fs = glShader(GLES20.GL_FRAGMENT_SHADER, glFs(oes, inline))
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link: $log") }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        id = p
        fun u(n: String) = GLES20.glGetUniformLocation(p, n)
        mvp = u("uMvp"); rect = u("uRect"); texM = u("uTexM"); tex = u("uTex"); tint = u("uTint"); box = u("uBox")
        clipT = u("uClipT"); clipA = u("uClipA"); clipR = u("uClipR")
        cropOn = u("uCropOn"); crop = u("uCrop"); cropRad = u("uCropRad")
        maskTex = u("uMaskTex"); maskT = u("uMaskT"); maskA = u("uMaskA"); maskB = u("uMaskB"); maskC = u("uMaskC"); maskD = u("uMaskD"); maskE = u("uMaskE")
        keyT = u("uKeyT"); keyAct = u("uKeyAct"); keyA = u("uKeyA"); keyB = u("uKeyB"); keyC = u("uKeyC"); edit = u("uEdit"); pat = u("uPat"); warpOn = u("uWarpOn")
        maskM = u("uMaskM"); stackN = u("uStackN"); stackA = u("uStackA"); stackOp = u("uStackOp"); stackInit = u("uStackInit")
        // sampler beda jenis wajib beda unit (uTex = 0 bisa samplerExternalOES), juga untuk pemakai yang tidak pernah memasang mask (proxy)
        GLES20.glUseProgram(p); GLES20.glUniform1i(maskTex, 1); GLES20.glUniform1i(u("uMaskPts"), 4)
        if (inline) {
            fxN = u("uFxN"); fxOp = u("uFxOp"); fxV = u("uFxV"); fxAm = u("uFxAm"); fxLutMin = u("uFxLutMin"); fxLutScale = u("uFxLutScale"); fxLutSize = u("uFxLutSize")
            GLES20.glUseProgram(p); GLES20.glUniform1i(u("uFxCurve"), 2); GLES20.glUniform1i(u("uFxLut"), 3); GLES20.glUniform1i(fxN, 0)
        } else { fxN = -1; fxOp = -1; fxV = -1; fxAm = -1; fxLutMin = -1; fxLutScale = -1; fxLutSize = -1 }
    }
    fun delete() { GLES20.glDeleteProgram(id) }
}

/** Mesh warp: kisi (c-1)*WARP_SUB+1 vertex per sisi, vertex = [u, v, u+dx, v+dy]. Buffer di-upload tiap gambar (dinamis). */
internal class GlMesh {
    private val bufs = IntArray(2)
    private var cfg = -1; private var idxCount = 0
    private var verts = FloatArray(0)
    private var fb: java.nio.FloatBuffer? = null
    init { GLES20.glGenBuffers(2, bufs, 0) }
    private fun ensure(c: Int) {
        if (cfg == c) return
        val g = warpGridN(c); val n = (g - 1) * (g - 1) * 6
        val sb = java.nio.ByteBuffer.allocateDirect(n * 2).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
        for (j in 0 until g - 1) for (i in 0 until g - 1) {
            val a = (j * g + i).toShort(); val b = (j * g + i + 1).toShort(); val d = ((j + 1) * g + i).toShort(); val e = ((j + 1) * g + i + 1).toShort()
            sb.put(a); sb.put(d); sb.put(b); sb.put(b); sb.put(d); sb.put(e)
        }
        sb.position(0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, bufs[1])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, n * 2, sb, GLES20.GL_STATIC_DRAW)
        idxCount = n
        verts = FloatArray(g * g * 4)
        fb = java.nio.ByteBuffer.allocateDirect(g * g * 16).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        cfg = c
    }
    fun draw(off: FloatArray, c: Int) {
        ensure(c)
        buildWarpMesh(off, c, WARP_SUB, verts)
        val f = fb ?: return
        f.position(0); f.put(verts, 0, verts.size); f.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, bufs[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, verts.size * 4, f, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glEnableVertexAttribArray(0); GLES20.glEnableVertexAttribArray(1)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 16, 0)
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 16, 8)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, bufs[1])
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, idxCount, GLES20.GL_UNSIGNED_SHORT, 0)
        GLES20.glDisableVertexAttribArray(1)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }
    fun delete() { GLES20.glDeleteBuffers(2, bufs, 0) }
}

internal class GlQuad {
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

/**
 * Decoder ke Surface; HDR diminta SDR. Dipakai preview, proxy, dan export. Buka decoder HW ke Surface. `fast` = pekerjaan non-realtime (export / proxy): minta codec berjalan secepat mungkin (prioritas best-effort + operating rate
 * maksimum, resep transcode Android). Bila codec menolak format itu, dicoba lagi tanpa petunjuk, jadi tidak pernah lebih buruk dari sebelumnya.
 * Preview TIDAK memakai fast (butuh prioritas realtime).
 */
internal fun openDecoder(mime: String, fmt: MediaFormat, surf: Surface, fast: Boolean = false): MediaCodec {
    val hdr = runCatching { val tr = fmt.getInteger(MediaFormat.KEY_COLOR_TRANSFER); tr == MediaFormat.COLOR_TRANSFER_ST2084 || tr == MediaFormat.COLOR_TRANSFER_HLG }.getOrDefault(false)
    fun hint(f: MediaFormat): MediaFormat = MediaFormat(f).also { it.setInteger(MediaFormat.KEY_PRIORITY, 1); it.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt()) }
    val tries = ArrayList<MediaFormat>(4)
    if (hdr) { val f2 = MediaFormat(fmt); f2.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO); if (fast) tries.add(hint(f2)); tries.add(f2) }
    if (fast) tries.add(hint(fmt))
    for (f in tries) {
        try {
            val c = MediaCodec.createDecoderByType(mime)
            try { c.configure(f, surf, null, 0); c.start(); return c } catch (e: Throwable) { runCatching { c.release() } }
        } catch (e: Throwable) { }
    }
    val c = MediaCodec.createDecoderByType(mime)
    try { c.configure(fmt, surf, null, 0); c.start() } catch (e: Throwable) { runCatching { c.release() }; throw e }
    return c
}

