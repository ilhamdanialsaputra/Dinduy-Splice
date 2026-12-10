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
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Preview bergerak untuk carousel Continue: 10 dtk pertama komposisi dirender SEKALI jadi deretan JPEG di cacheDir,
 * lalu diputar sebagai bitmap biasa di Canvas. Tidak ada player / surface di dalam kartu, jadi morph & geser tidak terganggu.
 */
object MotionStore {
    private const val FPS = 15
    private const val SECONDS = 10.0
    private const val LONG_SIDE = 960
    const val FRAME_MS = 1000L / FPS
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "motion-thumb").apply { priority = Thread.MIN_PRIORITY } }.asCoroutineDispatcher()

    private fun root(ctx: Context) = File(ctx.cacheDir, "motion")
    fun remove(ctx: Context, id: String) { root(ctx).listFiles()?.filter { it.name.startsWith("$id-") }?.forEach { it.deleteRecursively() } }

    /** Daftar frame (dibuat dulu kalau belum ada). Null = belum bisa dibuat sekarang; kartu tetap memakai gambar diam. */
    suspend fun frames(ctx: Context, p: Project): List<File>? = withContext(worker) {
        try {
            val key = Json.encodeToString(p.copy(name = "", ts = 0L)).hashCode()
            val dir = File(root(ctx), "${p.id}-$key")
            dir.listFiles()?.takeIf { it.isNotEmpty() }?.let { return@withContext it.sortedBy { f -> f.name } }
            if (Perf.backgroundPaused()) return@withContext null
            render(ctx, p, dir)
        } catch (e: CancellationException) { throw e }
        catch (e: Throwable) { Diag.warn("motion thumbnail gagal", e); null }
    }

    private suspend fun render(ctx: Context, p: Project, dir: File): List<File>? {
        val dur = min(p.dur(), SECONDS)
        val (w, h) = scaledDims(p.canvas.w, p.canvas.h, LONG_SIDE)
        if (dur <= 0.0 || w <= 0) return null
        val tmp = File(root(ctx), dir.name + ".tmp")
        tmp.deleteRecursively(); tmp.mkdirs()
        // prioritas PROXY (paling rendah): preview editor & export selalu boleh merebut decoder
        val pool = DecoderPool(LONG_SIDE, recycle = true, maxTotal = 2, owner = CodecBudget.Owner.PROXY)
        val images = HashMap<String, Bitmap>()
        val frames = object : FrameProvider {
            override fun missing(l: Layer) = l.c.m?.path?.let { !File(it).exists() } ?: false
            override fun frame(l: Layer): Bitmap? {
                val m = l.c.m ?: return null; val path = m.path ?: return null
                if (!File(path).exists()) return null
                return when (m.kind) {
                    "image" -> images.getOrPut(path) { decodeImage(path, LONG_SIDE) }
                    // gagal decode = batalkan seluruh render, jangan sampai frame hitam ikut tersimpan
                    "video" -> pool.frame(path, (l.srcT * 1e6).toLong()) ?: error("no frame")
                    else -> null
                }
            }
        }
        try {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(out); cv.scale(w / p.canvas.w.toFloat(), h / p.canvas.h.toFloat())
            val painter = Painter()
            val n = (dur * FPS).roundToInt().coerceAtLeast(1)
            for (i in 0 until n) {
                currentCoroutineContext().ensureActive()
                if (Perf.backgroundPaused()) return null
                painter.draw(cv, p, i.toDouble() / FPS, frames)
                File(tmp, "f%04d.jpg".format(java.util.Locale.US, i)).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 86, it) }
            }
            remove(ctx, p.id, except = tmp)
            if (!tmp.renameTo(dir)) return null
            return dir.listFiles()?.sortedBy { it.name }
        } finally { pool.close(); if (tmp.exists()) tmp.deleteRecursively() }
    }

    private fun remove(ctx: Context, id: String, except: File) {
        root(ctx).listFiles()?.filter { it.name.startsWith("$id-") && it.name != except.name }?.forEach { it.deleteRecursively() }
    }
}

/** Frame yang sedang tampil + opasitasnya. Dibaca hanya di fase gambar. */
class MotionPlayer {
    val frame = mutableStateOf<Bitmap?>(null)
    val alpha = mutableFloatStateOf(0f)
    var index = 0
    fun reset() { frame.value = null; alpha.floatValue = 0f; index = 0 }
}

@Composable
fun rememberMotion(p: Project, play: Boolean): MotionPlayer {
    val ctx = LocalContext.current
    val player = remember(p.id, p.tracks, p.canvas) { MotionPlayer() }
    // kartu jadi sumber morph: kembali ke gambar diam, sama persis dengan preview yang terbang
    val source = MorphHub.openId == p.id
    LaunchedEffect(player, source) { if (source) player.reset() }
    LaunchedEffect(player, play) {
        val lifecycle = findComponentActivity(ctx)?.lifecycle ?: return@LaunchedEffect
        if (!play || !android.animation.ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(500)   // tunggu carousel & morph diam dulu
            val files = MotionStore.frames(ctx.applicationContext, p) ?: return@repeatOnLifecycle
            var next = System.nanoTime()
            while (isActive) {
                val i = player.index % files.size
                val b = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(files[i].path) } ?: break
                player.frame.value = b; player.index = i + 1
                if (player.alpha.floatValue == 0f) launch { animate(0f, 1f, animationSpec = tween(280)) { v, _ -> player.alpha.floatValue = v } }
                next += MotionStore.FRAME_MS * 1_000_000L
                val wait = (next - System.nanoTime()) / 1_000_000L
                if (wait > 0) delay(wait) else next = System.nanoTime()
            }
        }
    }
    return player
}
