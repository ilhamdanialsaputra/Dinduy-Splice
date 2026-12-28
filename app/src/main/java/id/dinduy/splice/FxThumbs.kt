package id.dinduy.splice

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

    private class Gl(ctx: Context) {
        val egl = EglCore()
        val quad: GlQuad; val fx = GlFxLib(); var tr: GlTransitions
        val a: Int; val b: Int; val fbo: Int
        var trCount = 0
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
            // program transisi menumpuk bila seluruh pustaka digulir: buang berkala
            if (++g.trCount > 40) { g.tr.release(); g.tr = GlTransitions(g.quad); g.trCount = 0 }
            g.begin()
            val unit = floatArrayOf(0f, 0f, 1f, 1f)
            if (!g.tr.draw(GL_TR + name, g.a, g.b, .45, emptyMap(), unit, unit, 1f)) null
            else g.read().also { cache.put("t:$name", it) }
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
    // sudah ada di cache = langsung penuh; baru dirender = memudar masuk
    val a by animateFloatAsState(if (img != null) 1f else 0f, tween(180), label = "tr-thumb")
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        img?.let { Image(it, null, Modifier.matchParentSize(), alpha = a, contentScale = ContentScale.Crop) }
    }
}
