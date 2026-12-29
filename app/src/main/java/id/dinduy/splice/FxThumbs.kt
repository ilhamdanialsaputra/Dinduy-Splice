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
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
private const val FX_FRAMES = 20       // bingkai per putaran thumbnail efek
private const val FX_LOOP = 2f         // detik per putaran

/** Kekuatan efek sepanjang satu putaran (0..1): asli -> naik -> tahan -> turun, jadi sambungannya mulus. */
private fun fxEnvelope(u: Float): Float {
    val x = when { u < .1f -> 0f; u < .35f -> (u - .1f) / .25f; u < .8f -> 1f; else -> 1f - (u - .8f) / .2f }.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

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
    private suspend fun animate(key: String, count: Int, frame: (Gl, Int) -> ImageBitmap?): Array<ImageBitmap>? {
        anim.get(key)?.let { return it }
        val out = ArrayList<ImageBitmap>(count)
        for (i in 0 until count) {
            out += withContext(thread) {
                val g = gl() ?: return@withContext null
                try {
                    frame(g, i)?.let { Bitmap.createScaledBitmap(it.asAndroidBitmap(), 132, 132, true).copy(Bitmap.Config.RGB_565, false).asImageBitmap() }
                } catch (t: Throwable) { Diag.warn("animasi thumbnail $key gagal", t); null }
            } ?: return null
        }
        return out.toTypedArray().also { anim.put(key, it) }
    }

    suspend fun frames(art: Samples, name: String): Array<ImageBitmap>? =
        animate("${art.key}:$name", 14) { g, i -> g.use(art); draw(g, name, i / 13.0) }

    /** satu bingkai efek pada foto contoh; [k] = kekuatan, [t] = waktu shader */
    private fun drawFx(g: Gl, ctx: Context, info: FxInfo, k: Float, t: Float): ImageBitmap? {
        val v = info.params.map { it.init.toFloat() }.toMutableList()
        // "amt" selalu parameter pertama dan 0 = efek mati
        if (info.params.firstOrNull()?.k == "amt") v[0] = v[0] * k
        val src = g.photo(ctx)
        g.begin()
        val unit = floatArrayOf(0f, 0f, 1f, 1f)
        return if (g.fx.draw(g.quad, src, FxPass(info.type, v.firstOrNull() ?: 1f, v, t = t), unit, unit, 620f, 620f)) g.read() else null
    }

    suspend fun effectFrames(ctx: Context, type: String): Array<ImageBitmap>? {
        val info = fxInfo(type)
        if (info == null || info.shader.isEmpty()) return null
        val app = ctx.applicationContext
        return animate("fx:$type", FX_FRAMES) { g, i ->
            val u = i / FX_FRAMES.toFloat()
            drawFx(g, app, info, fxEnvelope(u), .7f + u * FX_LOOP)
        }
    }

    private class Gl {
        val egl = EglCore()
        val quad: GlQuad; val fx = GlFxLib(); var tr: GlTransitions
        var a = 0; var b = 0; val fbo: Int
        private var artKey = ""
        private var photoTex = 0
        init {
            check(egl.makePbuffer()) { "pbuffer" }
            quad = GlQuad(); tr = GlTransitions(quad)
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0); val target = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, target); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SIDE, SIDE, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, target, 0)
        }
        /** foto contoh untuk efek, diunggah sekali */
        fun photo(ctx: Context): Int {
            if (photoTex == 0) photoTex = upload(BitmapFactory.decodeResource(ctx.resources, R.drawable.fx_portrait))
            return photoTex
        }
        /** ganti tekstur transisi bila tema berubah */
        fun use(art: Samples) {
            if (artKey == art.key) return
            if (artKey.isNotEmpty()) GLES20.glDeleteTextures(2, intArrayOf(a, b), 0)
            a = upload(art.bmpA); b = upload(art.bmpB); artKey = art.key
        }
        /** gambar contoh (persegi), diunggah terbalik: baris atas kanvas = V tertinggi, sama seperti di kompositor */
        private fun upload(src: Bitmap): Int {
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
    private fun gl(): Gl? {
        if (broken) return null
        return gl ?: try { Gl().also { gl = it } } catch (t: Throwable) { broken = true; Diag.warn("thumbnail GL tidak tersedia", t); null }
    }

    fun peek(key: String): ImageBitmap? = cache.get(key)

    suspend fun effect(ctx: Context, type: String): ImageBitmap? = cache.get("e:$type") ?: withContext(thread) {
        val info = fxInfo(FX_THUMB_ALIAS[type] ?: type)
        if (info == null || info.shader.isEmpty()) return@withContext null
        val g = gl() ?: return@withContext null
        try { drawFx(g, ctx.applicationContext, info, 1f, .7f)?.also { cache.put("e:$type", it) } }
        catch (t: Throwable) { Diag.warn("thumbnail efek $type gagal", t); null }
    }

    suspend fun transition(art: Samples, name: String): ImageBitmap? = cache.get("t:${art.key}:$name") ?: withContext(thread) {
        val g = gl() ?: return@withContext null
        try {
            g.use(art)
            draw(g, name, .45)?.also { cache.put("t:${art.key}:$name", it) }
        } catch (t: Throwable) { Diag.warn("thumbnail transisi $name gagal", t); null }
    }
}

/** Thumbnail efek katalog yang bergerak; gambar diam dulu, lalu animasi begitu semua bingkainya siap. */
@Composable
internal fun FxThumbImage(type: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState(FxThumbs.peek("e:$type"), type) { value = FxThumbs.peek("e:$type"); if (value == null) value = FxThumbs.effect(ctx, type) }
    val still = LocalMotion.current.reduced
    val frames by produceState<Array<ImageBitmap>?>(null, type, still) { value = null; if (!still) value = FxThumbs.effectFrames(ctx, type) }
    val clock = rememberClock()
    val phase = remember(type) { (type.hashCode() and 1023) / 1023f * FX_LOOP }   // tiap kartu bergerak sendiri
    Canvas(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        val f = frames
        val pic = if (f == null) img ?: return@Canvas
            else f[(((clock() + phase) % FX_LOOP) / FX_LOOP * f.size).toInt().coerceIn(0, f.size - 1)]
        // potong tengah mengisi kartu, lebar maupun tinggi
        val s = maxOf(size.width / pic.width, size.height / pic.height)
        val w = (size.width / s).roundToInt().coerceIn(1, pic.width)
        val h = (size.height / s).roundToInt().coerceIn(1, pic.height)
        drawImage(pic, IntOffset((pic.width - w) / 2, (pic.height - h) / 2), IntSize(w, h), IntOffset.Zero, IntSize(size.width.roundToInt(), size.height.roundToInt()))
    }
}

/** Pratinjau transisi pustaka (shader asli); hanya dirender saat benar-benar tampil, lalu memudar masuk. */
@Composable
internal fun TransitionThumbImage(name: String, modifier: Modifier) {
    val art = rememberSamples()
    val img by produceState(FxThumbs.peek("t:${art.key}:$name"), name, art.key) { FxThumbs.transition(art, name)?.let { value = it } }
    val still = LocalMotion.current.reduced
    val frames by produceState<Array<ImageBitmap>?>(null, name, still, art.key) { if (!still) value = FxThumbs.frames(art, name) }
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
