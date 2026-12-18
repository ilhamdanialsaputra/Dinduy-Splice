package id.dinduy.splice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Preview bergerak untuk carousel Continue: 10 dtk pertama komposisi dirender jadi deretan JPEG di cacheDir,
 * lalu diputar sebagai bitmap biasa di Canvas (tanpa player / surface di dalam kartu, jadi morph & geser tidak terganggu).
 *
 * Kenapa sekarang cepat:
 * - STREAMING: kartu mulai bergerak begitu beberapa frame pertama siap (bukan menunggu 150 frame selesai semua).
 *   Render terus berjalan di depan pemutaran; frame ditulis atomik (tmp -> rename) jadi yang terbaca selalu utuh.
 * - PARALEL: tiga kartu dirender di tiga thread sendiri-sendiri, jadi ketiganya bergerak bersamaan.
 * - BISA DILANJUT: render yang terpotong (keluar dari home, buka editor) disimpan; berikutnya lanjut dari frame terakhir, tidak mulai dari nol.
 * - Satu render per proyek, dipakai bersama (ref-count): efek yang restart tidak memicu render ganda.
 * - Ukuran frame mengikuti sisi PENDEK (kartu 4:3 memakai crop/cover), RGB_565 + inBitmap saat diputar: hemat memori & GC.
 */
object MotionStore {
    private const val FPS = 15
    private const val SECONDS = 10.0
    private const val SHORT_SIDE = 540
    private const val LONG_MAX = 1280
    private const val VER = "v3"
    private const val DONE = "done"
    const val FRAME_MS = 1000L / FPS
    /** frame minimal yang harus siap sebelum kartu mulai bergerak (~0,3 dtk): cukup untuk tidak langsung tersendat, tetap terasa instan */
    const val BUFFER = 5
    private const val EXPORT_YIELD_MS = 24L
    private val exec = Executors.newFixedThreadPool(3) { Thread(it, "motion-thumb").apply { priority = Thread.NORM_PRIORITY - 1 } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + exec)
    private val clips = HashMap<String, Clip>()

    class Clip internal constructor(val dir: File, val total: Int) {
        /** jumlah frame berurutan yang sudah siap dibaca (0..total); -1 = render gagal (akan dicoba lagi) */
        val ready = MutableStateFlow(0)
        @Volatile var done = false
        internal var refs = 0
        /** jumlah pemakai "eager" (halaman export): render boleh jalan walau export sedang berlangsung */
        @Volatile internal var eager = 0
        internal var job: Job? = null
        fun file(i: Int) = File(dir, "f%04d.jpg".format(java.util.Locale.US, i))
    }

    private fun root(ctx: Context) = File(ctx.cacheDir, "motion")
    fun remove(ctx: Context, id: String) {
        synchronized(clips) { clips.entries.removeAll { (k, c) -> (k.startsWith("$id-")).also { if (it) c.job?.cancel() } } }
        root(ctx).listFiles()?.filter { it.name.startsWith("$id-") }?.forEach { it.deleteRecursively() }
    }

    /** Ambil (dan mulai render kalau perlu) klip bergerak proyek ini. Wajib dipasangkan dengan [release]. Null = tidak ada yang bisa diputar. */
    suspend fun acquire(ctx: Context, p: Project, eager: Boolean = false): Clip? {
        val dur = min(p.dur(), SECONDS)
        if (dur <= 0.0 || p.canvas.w <= 0 || p.canvas.h <= 0) return null
        val key = withContext(Dispatchers.Default) { Json.encodeToString(p.copy(name = "", ts = 0L)).hashCode() }
        val app = ctx.applicationContext
        val dir = File(root(app), "${p.id}-$VER-$key")
        val total = (dur * FPS).roundToInt().coerceAtLeast(1)
        return synchronized(clips) {
            val c = clips.getOrPut(dir.name) { Clip(dir, total) }
            c.refs++
            if (eager) c.eager++
            if (!c.done && c.job?.isActive != true) start(app, p, c)
            c
        }
    }

    fun release(c: Clip, eager: Boolean = false) = synchronized(clips) {
        c.refs = (c.refs - 1).coerceAtLeast(0)
        if (eager) c.eager = (c.eager - 1).coerceAtLeast(0)
        // tidak ada kartu yang menonton: hentikan render (decoder dilepas), frame yang sudah jadi tetap tersimpan untuk dilanjutkan
        if (c.refs == 0) { c.job?.cancel(); c.job = null }
    }

    /** dipanggil kartu setelah render gagal (mis. decoder sedang dipakai editor): coba lagi */
    fun retry(ctx: Context, p: Project, c: Clip) = synchronized(clips) { if (c.refs > 0 && !c.done && c.job?.isActive != true) start(ctx.applicationContext, p, c) }

    private fun start(ctx: Context, p: Project, c: Clip) {
        c.job = scope.launch {
            try {
                if (File(c.dir, DONE).exists()) { c.done = true; c.ready.value = c.total; return@launch }
                // cache lama proyek ini (isi / versi lain) dibuang
                root(ctx).listFiles()?.filter { it.name.startsWith("${p.id}-") && it.name != c.dir.name }?.forEach { it.deleteRecursively() }
                c.dir.mkdirs()
                var from = 0
                while (from < c.total && c.file(from).exists()) from++
                c.ready.value = from
                if (from < c.total) render(p, c, from)
                File(c.dir, DONE).createNewFile()
                c.done = true; c.ready.value = c.total
            } catch (e: CancellationException) { throw e }
            catch (e: Throwable) { Diag.warn("motion thumbnail gagal", e); c.ready.value = -1 }
        }
    }

    /** pengguna "eager" (halaman export) mengabaikan jeda karena export; play & panas tetap menghentikan */
    private fun paused(c: Clip) = Perf.backgroundPaused(allowExport = c.eager > 0)

    private suspend fun render(p: Project, c: Clip, from: Int) {
        val W = p.canvas.w; val H = p.canvas.h
        var s = SHORT_SIDE.toFloat() / min(W, H)
        if (max(W, H) * s > LONG_MAX) s = LONG_MAX.toFloat() / max(W, H)
        s = min(s, 1f)
        val w = max(2, (W * s).roundToInt()); val h = max(2, (H * s).roundToInt()); val long = max(w, h)
        // prioritas PROXY (paling rendah): preview editor & export selalu boleh merebut decoder
        val pool = DecoderPool(long, recycle = true, maxTotal = 2, owner = CodecBudget.Owner.PROXY)
        val images = HashMap<String, Bitmap>()
        val frames = object : FrameProvider {
            override fun missing(l: Layer) = l.c.m?.path?.let { !File(it).exists() } ?: false
            override fun frame(l: Layer): Bitmap? {
                val m = l.c.m ?: return null; val path = m.path ?: return null
                if (!File(path).exists()) return null
                return when (m.kind) {
                    "image" -> images.getOrPut(path) { decodeImage(path, long) }
                    // gagal decode = hentikan render, jangan sampai frame hitam ikut tersimpan
                    "video" -> pool.frame(path, (l.srcT * 1e6).toLong()) ?: error("no frame")
                    else -> null
                }
            }
        }
        try {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(out); cv.scale(w / W.toFloat(), h / H.toFloat())
            val painter = Painter()
            for (i in from until c.total) {
                currentCoroutineContext().ensureActive()
                // editor memutar / export / panas: lepas decoder dan tunggu, lalu lanjut dari frame ini
                if (paused(c)) { pool.close(); while (paused(c)) delay(300) }
                painter.draw(cv, p, i.toDouble() / FPS, frames, effects = true)
                val f = c.file(i); val tmp = File(c.dir, f.name + ".part")
                tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 84, it) }
                if (!tmp.renameTo(f)) error("rename")
                c.ready.value = i + 1
                // halaman export memakai klip ini selagi encoder bekerja: beri encoder ruang napas (pemutaran hanya butuh 15 fps, render tetap di depan)
                if (c.eager > 0 && Perf.exporting) delay(EXPORT_YIELD_MS)
            }
        } finally { pool.close() }
    }
}

/** Frame yang sedang tampil + opasitasnya. Dibaca hanya di fase gambar. */
class MotionPlayer {
    val frame = mutableStateOf<Bitmap?>(null)
    val alpha = mutableFloatStateOf(0f)
    var index = 0
    /** dua bitmap bergantian (inBitmap): decode selalu ke bitmap yang TIDAK sedang tampil, tanpa alokasi baru tiap frame */
    internal val spare = arrayOfNulls<Bitmap>(2)
    internal var flip = 0
    fun reset() { frame.value = null; alpha.floatValue = 0f; index = 0; spare[0] = null; spare[1] = null }
}

/**
 * [warm] = kartu terlihat di home (render boleh jalan), [play] = boleh bergerak.
 * [eager] = dipakai halaman export: render tetap jalan selama export, dan tidak ikut di-reset oleh morph kartu.
 * Ketiga kartu Continue memakai ini bersamaan; masing-masing punya jam sendiri.
 */
@Composable
fun rememberMotion(p: Project, play: Boolean, warm: Boolean = play, eager: Boolean = false): MotionPlayer {
    val ctx = LocalContext.current
    val player = remember(p.id, p.tracks, p.canvas) { MotionPlayer() }
    val pr = rememberUpdatedState(p)
    // kartu jadi sumber morph: kembali ke gambar diam, sama persis dengan preview yang terbang
    val source = MorphHub.openId == p.id
    LaunchedEffect(player, source) { if (source && !eager) player.reset() }
    LaunchedEffect(player, play, warm) {
        if (!warm || !android.animation.ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        val lifecycle = findComponentActivity(ctx)?.lifecycle ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val clip = MotionStore.acquire(ctx, pr.value, eager) ?: return@repeatOnLifecycle
            try {
                if (!play) awaitCancellation()   // hanya menyiapkan frame (kartu terlihat tetapi sedang memilih / dll.)
                var tries = 0
                // awal: tunggu sedikit buffer supaya gerak pertama tidak langsung tersendat (frame 0 = gambar diam, jadi menunggu tidak terlihat)
                if (player.frame.value == null) clip.ready.first { it < 0 || it >= min(MotionStore.BUFFER, clip.total) }
                var next = System.nanoTime()
                while (isActive) {
                    val r = clip.ready.value
                    if (r < 0) {
                        if (tries++ >= 3) awaitCancellation()
                        delay(1200L * tries); MotionStore.retry(ctx, pr.value, clip)
                        clip.ready.first { it >= 0 }; next = System.nanoTime(); continue
                    }
                    var i = player.index
                    if (i >= clip.total) i = 0
                    if (i >= r) {
                        // frame ini belum dirender: tahan frame terakhir sebentar (render ada di depan, biasanya hanya beberapa ms)
                        clip.ready.first { it > i || it < 0 }; next = System.nanoTime(); continue
                    }
                    val target = player.spare[player.flip].takeIf { it !== player.frame.value }
                    val b = withContext(Dispatchers.IO) {
                        val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565; inMutable = true; inBitmap = target }
                        runCatching { BitmapFactory.decodeFile(clip.file(i).path, o) }.getOrNull()
                            ?: runCatching { BitmapFactory.decodeFile(clip.file(i).path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565; inMutable = true }) }.getOrNull()
                    }
                    player.index = i + 1
                    if (b == null) continue
                    player.spare[player.flip] = b; player.flip = 1 - player.flip
                    player.frame.value = b
                    if (player.alpha.floatValue == 0f) launch { animate(0f, 1f, animationSpec = tween(120)) { v, _ -> player.alpha.floatValue = v } }
                    next += MotionStore.FRAME_MS * 1_000_000L
                    val wait = (next - System.nanoTime()) / 1_000_000L
                    if (wait > 0) delay(wait) else next = System.nanoTime()
                }
            } finally { MotionStore.release(clip, eager) }
        }
    }
    return player
}
