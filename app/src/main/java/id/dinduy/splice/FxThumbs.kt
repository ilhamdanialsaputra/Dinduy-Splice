package id.dinduy.splice

import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.Canvas
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/* =====================================================================================
 * FxThumbs.kt — thumbnail efek & transisi dirender dengan shader YANG SAMA seperti video,
 * di satu thread GL sendiri (pbuffer). Hasilnya disimpan di cache kecil.
 * ===================================================================================== */

private const val SIDE = 176

internal object FxThumbs {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "splice-fxthumb").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val cache = object : LruCache<String, ImageBitmap>(20 * 1024 * 1024) { override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 }

    /** bingkai animasi: kecil (132 px, RGB_565) supaya puluhan transisi muat di 16 MB */
    private val anim = object : LruCache<String, Array<ImageBitmap>>(16 * 1024 * 1024) { override fun sizeOf(key: String, value: Array<ImageBitmap>) = value.size * 132 * 132 * 2 }
    private val programs = HashSet<String>()

    private fun draw(g: Gl, name: String, p: Double): ImageBitmap? {
        // program transisi menumpuk bila seluruh pustaka digulir: buang berkala
        if (programs.add(name) && programs.size > 40) { g.tr.release(); g.tr = GlTransitions(g.quad); programs.clear(); programs.add(name) }
        g.begin()
        val unit = floatArrayOf(0f, 0f, 1f, 1f)
        return if (g.tr.draw(GL_TR + name, g.a, g.b, p, emptyMap(), unit, unit, 1f)) g.read() else null
    }

    /** dirender satu bingkai per giliran, jadi banyak kartu berbagi thread GL dan bisa dibatalkan saat tergulir */
    suspend fun frames(ctx: Context, name: String): Array<ImageBitmap>? {
        anim.get(name)?.let { return it }
        val out = ArrayList<ImageBitmap>()
        for (i in 0 until 14) {
            out += withContext(thread) {
                val g = gl(ctx) ?: return@withContext null
                try {
                    draw(g, name, i / 13.0)?.let { Bitmap.createScaledBitmap(it.asAndroidBitmap(), 132, 132, true).copy(Bitmap.Config.RGB_565, false).asImageBitmap() }
                } catch (t: Throwable) { Diag.warn("animasi transisi $name gagal", t); null }
            } ?: return null
        }
        return out.toTypedArray().also { anim.put(name, it) }
    }

    private class Gl(ctx: Context) {
        val egl = EglCore()
        val quad: GlQuad; val fx = GlFxLib(); var tr: GlTransitions
        val a: Int; val b: Int; val fbo: Int
        init {
            check(egl.makePbuffer()) { "pbuffer" }
            quad = GlQuad(); tr = GlTransitions(quad)
            a = upload(ctx, R.drawable.fx_model); b = upload(ctx, R.drawable.fx_beach)
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); val target = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, target); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SIDE, SIDE, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, target, 0)
        }
        /** foto contoh dipotong persegi, diunggah terbalik: baris atas kanvas = V tertinggi, sama seperti di kompositor */
        private fun upload(ctx: Context, res: Int): Int {
            val src = BitmapFactory.decodeResource(ctx.resources, res)
            val s = minOf(src.width, src.height)
            val m = Matrix().apply { setScale(SIDE.toFloat() / s, -SIDE.toFloat() / s) }
            val sq = Bitmap.createBitmap(src, (src.width - s) / 2, (src.height - s) / 2, s, s, m, true)
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]); glTexInit(GLES20.GL_TEXTURE_2D)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, sq, 0)
            return ids[0]
        }
        fun begin() {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo); GLES20.glViewport(0, 0, SIDE, SIDE)
            GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }
        fun read(): ImageBitmap {
            val buf = ByteBuffer.allocateDirect(SIDE * SIDE * 4)
            GLES20.glReadPixels(0, 0, SIDE, SIDE, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val raw = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
            buf.position(0); raw.copyPixelsFromBuffer(buf)
            val out = Bitmap.createBitmap(raw, 0, 0, SIDE, SIDE, Matrix().apply { setScale(1f, -1f) }, false)
            if (out !== raw) raw.recycle()
            return out.asImageBitmap()
        }
    }

    private var gl: Gl? = null
    private var broken = false
    private fun gl(ctx: Context): Gl? {
        if (broken) return null
        return gl ?: try { Gl(ctx.applicationContext).also { gl = it } } catch (t: Throwable) { broken = true; Diag.warn("thumbnail GL tidak tersedia", t); null }
    }

    fun peek(key: String): ImageBitmap? = cache.get(key)

    suspend fun effect(ctx: Context, type: String): ImageBitmap? = cache.get("e:$type") ?: withContext(thread) {
        val info = fxInfo(type)
        if (info == null || info.shader.isEmpty()) return@withContext null
        val g = gl(ctx) ?: return@withContext null
        try {
            g.begin()
            val v = info.params.map { it.init.toFloat() }
            val unit = floatArrayOf(0f, 0f, 1f, 1f)
            if (!g.fx.draw(g.quad, g.a, FxPass(type, v.firstOrNull() ?: 1f, v, t = .7f), unit, unit, 620f, 620f)) null
            else g.read().also { cache.put("e:$type", it) }
        } catch (t: Throwable) { Diag.warn("thumbnail efek $type gagal", t); null }
    }

    suspend fun transition(ctx: Context, name: String): ImageBitmap? = cache.get("t:$name") ?: withContext(thread) {
        val g = gl(ctx) ?: return@withContext null
        try {
            draw(g, name, .45)?.also { cache.put("t:$name", it) }
        } catch (t: Throwable) { Diag.warn("thumbnail transisi $name gagal", t); null }
    }
}

/** Gambar thumbnail efek katalog; selama dirender tampil blok warna. */
@Composable
internal fun FxThumbImage(type: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState(FxThumbs.peek("e:$type"), type) { if (value == null) value = FxThumbs.effect(ctx, type) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        img?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

/** Pratinjau transisi pustaka (shader asli); hanya dirender saat benar-benar tampil, lalu memudar masuk. */
@Composable
internal fun TransitionThumbImage(name: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState(FxThumbs.peek("t:$name"), name) { value = FxThumbs.peek("t:$name") ?: FxThumbs.transition(ctx, name) }
    val still = LocalMotion.current.reduced
    val frames by produceState<Array<ImageBitmap>?>(null, name, still) { if (!still) value = FxThumbs.frames(ctx, name) }
    val clock = rememberClock()
    val phase = remember(name) { (name.hashCode() and 1023) / 1023f * 3.2f }   // tiap kartu bergerak sendiri
    Canvas(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val f = frames
        val pic = if (f == null) img ?: return@Canvas else {
            val c = (clock() + phase) % 3.2f   // tahan A, maju, tahan B, mundur
            val x = when { c < .35f -> 0f; c < 1.45f -> (c - .35f) / 1.1f; c < 1.95f -> 1f; c < 3.05f -> 1f - (c - 1.95f) / 1.1f; else -> 0f }
            f[(x.coerceIn(0f, 1f) * (f.size - 1)).roundToInt()]
        }
        val h = (pic.width * size.height / size.width).roundToInt().coerceIn(1, pic.height)
        drawImage(pic, IntOffset(0, (pic.height - h) / 2), IntSize(pic.width, h), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
}
