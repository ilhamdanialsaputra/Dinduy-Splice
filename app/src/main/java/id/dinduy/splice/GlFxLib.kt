package id.dinduy.splice

import android.content.res.AssetManager
import android.opengl.GLES20
import java.util.concurrent.ConcurrentHashMap

/* =====================================================================================
 * GlFxLib.kt — program GL untuk efek katalog (assets/fx) dan transisi pustaka
 * (assets/transitions). Dikompilasi saat pertama dipakai; gagal -> efek dilewati / crossfade,
 * aplikasi tidak pernah crash karena satu shader. Satu instance per konteks GL.
 * ===================================================================================== */

/** Teks shader dari assets. Diisi sekali di [App.onCreate]. Aman dipakai lintas thread. */
object FxAssets {
    @Volatile var am: AssetManager? = null
    private val cache = ConcurrentHashMap<String, String>()
    fun read(path: String): String? = cache[path] ?: runCatching { am!!.open(path).bufferedReader().use { it.readText() } }.getOrNull()?.also { cache[path] = it }

    /** Nama transisi pustaka (tanpa .glsl), urut abjad. */
    val transitions: List<String> by lazy {
        runCatching { am!!.list("transitions").orEmpty().filter { it.endsWith(".glsl") }.map { it.removeSuffix(".glsl") }.sortedBy { it.lowercase() } }.getOrDefault(emptyList())
    }
    private val trParams = ConcurrentHashMap<String, List<TrParam>>()
    fun paramsOf(name: String): List<TrParam> = trParams.getOrPut(name) { read("transitions/$name.glsl")?.let { parseTrParams(it) } ?: emptyList() }
}

private fun linkProg(vsSrc: String, fsSrc: String): Int {
    val vs = glShader(GLES20.GL_VERTEX_SHADER, vsSrc)
    val fs = try { glShader(GLES20.GL_FRAGMENT_SHADER, fsSrc) } catch (t: Throwable) { GLES20.glDeleteShader(vs); throw t }
    val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs)
    GLES20.glBindAttribLocation(p, 0, "aPos")
    GLES20.glLinkProgram(p)
    GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
    val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
    if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link: $log") }
    return p
}

internal class GlFxLib {
    private class Prog(val id: Int) {
        val tex = GLES20.glGetUniformLocation(id, "uTex"); val bounds = GLES20.glGetUniformLocation(id, "uBounds")
        val clamp = GLES20.glGetUniformLocation(id, "uClamp"); val res = GLES20.glGetUniformLocation(id, "uRes")
        val time = GLES20.glGetUniformLocation(id, "uTime"); val p = GLES20.glGetUniformLocation(id, "uP")
    }
    private val progs = HashMap<String, Prog?>()
    private val vals = FloatArray(12)

    private fun source(info: FxInfo): String? {
        val head = FxAssets.read("fx/_header.glsl") ?: return null
        val main = FxAssets.read("fx/_main.glsl") ?: return null
        var body = FxAssets.read("fx/${info.shader}.glsl") ?: return null
        if (body.contains("//#include fnl")) body = body.replace("//#include fnl", FxAssets.read("fx/fnl.glsl") ?: return null)
        val sb = StringBuilder("#version 300 es\n#define VARIANT ").append(info.variant).append('\n')
        info.params.forEachIndexed { i, pr -> sb.append("#define P_").append(pr.k).append(" uP[").append(i).append("]\n") }
        return sb.append(head).append(body).append(main).toString()
    }

    private fun prog(info: FxInfo): Prog? {
        if (progs.containsKey(info.type)) return progs[info.type]
        val p = try { source(info)?.let { Prog(linkProg(FX_VS, it)) } } catch (t: Throwable) { Diag.warn("shader efek ${info.type} gagal", t); null }
        progs[info.type] = p
        return p
    }

    /**
     * Gambar efek [pass] dari tekstur [src] ke framebuffer yang sedang terikat (viewport / scissor diatur pemanggil, blend mati).
     * [canvas] = kotak kanvas dalam UV, [clamp] = batas cuplik, [resW]/[resH] = ukuran kanvas dalam piksel kanvas.
     * false = efek tidak tersedia; tidak ada yang digambar.
     */
    fun draw(quad: GlQuad, src: Int, pass: FxPass, canvas: FloatArray, clamp: FloatArray, resW: Float, resH: Float): Boolean {
        val info = fxInfo(pass.type) ?: return false
        val pr = prog(info) ?: return false
        GLES20.glUseProgram(pr.id)
        GLES20.glUniform1i(pr.tex, 0)
        GLES20.glUniform4f(pr.bounds, canvas[0], canvas[1], canvas[2], canvas[3])
        GLES20.glUniform4f(pr.clamp, clamp[0], clamp[1], clamp[2], clamp[3])
        GLES20.glUniform2f(pr.res, resW, resH)
        GLES20.glUniform1f(pr.time, pass.t)
        for (i in vals.indices) vals[i] = pass.v.getOrElse(i) { 0f }
        GLES20.glUniform1fv(pr.p, vals.size, vals, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
        quad.draw()
        return true
    }

    fun release() { for (p in progs.values) if (p != null) GLES20.glDeleteProgram(p.id); progs.clear() }
}

private const val TR_VS = "attribute vec2 aPos;\nvarying vec2 vUv;\nvoid main() { vUv = aPos; gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }\n"
private const val TR_FADE = "vec4 transition(vec2 uv) { return mix(getFromColor(uv), getToColor(uv), progress); }\n"

internal class GlTransitions(private val quad: GlQuad) {
    private class Prog(val id: Int, val params: List<Pair<TrParam, Int>>) {
        val from = GLES20.glGetUniformLocation(id, "uFrom"); val to = GLES20.glGetUniformLocation(id, "uTo")
        val progress = GLES20.glGetUniformLocation(id, "progress"); val ratio = GLES20.glGetUniformLocation(id, "ratio")
        val bounds = GLES20.glGetUniformLocation(id, "uBounds"); val clamp = GLES20.glGetUniformLocation(id, "uClamp")
    }
    class Buf { var fbo = 0; var tex = 0; var w = 0; var h = 0 }
    private val progs = HashMap<String, Prog?>()
    private val bufs = HashMap<Int, Buf>()

    private fun build(name: String, body: String): Prog? = try {
        val head = FxAssets.read("trwrap/head.glsl"); val main = FxAssets.read("trwrap/main.glsl")
        if (head == null || main == null) null else {
            val id = linkProg(TR_VS, head + body.replace("\r", "") + "\n" + main)
            Prog(id, parseTrParams(body).map { it to GLES20.glGetUniformLocation(id, it.name) })
        }
    } catch (t: Throwable) { Diag.warn("shader transisi $name gagal", t); null }

    private fun prog(name: String): Prog? {
        if (progs.containsKey(name)) return progs[name]
        // nama tidak dikenal atau tidak lolos di GPU ini: crossfade biasa
        val p = FxAssets.read("transitions/$name.glsl")?.let { build(name, it) } ?: build("fade", TR_FADE)
        progs[name] = p
        return p
    }

    /** FBO ke-[slot] seukuran viewport. Binding framebuffer dikembalikan ke [keep]. null bila gagal. */
    fun buffer(slot: Int, w: Int, h: Int, keep: Int): Buf? {
        val b = bufs.getOrPut(slot) { Buf() }
        if (b.fbo != 0 && b.w == w && b.h == h) return b
        val ids = IntArray(1)
        if (b.tex == 0) { GLES20.glGenTextures(1, ids, 0); b.tex = ids[0] }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.tex); glTexInit(GLES20.GL_TEXTURE_2D)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        if (b.fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); b.fbo = ids[0] }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b.fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, b.tex, 0)
        val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, keep)
        if (!ok) { b.w = 0; b.h = 0; return null }
        b.w = w; b.h = h
        return b
    }

    /** Campur [fromTex] -> [toTex] ke framebuffer aktif (blend / scissor diatur pemanggil). */
    fun draw(type: String, fromTex: Int, toTex: Int, progress: Double, params: Map<String, Double>, canvas: FloatArray, clamp: FloatArray, ratio: Float): Boolean {
        val pr = prog(type.removePrefix(GL_TR)) ?: return false
        GLES20.glUseProgram(pr.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, toTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fromTex)
        GLES20.glUniform1i(pr.from, 0); GLES20.glUniform1i(pr.to, 1)
        GLES20.glUniform1f(pr.progress, trEase(params["_ease"] ?: 0.0, progress).toFloat())
        GLES20.glUniform1f(pr.ratio, ratio)
        GLES20.glUniform4f(pr.bounds, canvas[0], canvas[1], canvas[2], canvas[3])
        GLES20.glUniform4f(pr.clamp, clamp[0], clamp[1], clamp[2], clamp[3])
        for ((q, loc) in pr.params) {
            if (loc < 0) continue
            val v = FloatArray(q.def.size) { (params[q.key(it)] ?: q.def[it]).toFloat() }
            if (q.isColor) params[q.name]?.let { argb ->
                val c = argb.toLong().toInt()
                val cc = floatArrayOf(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f, ((c ushr 24) and 255) / 255f)
                for (i in v.indices) v[i] = cc[i]
            }
            when (q.type) {
                "float" -> GLES20.glUniform1f(loc, v[0])
                "int", "bool" -> GLES20.glUniform1i(loc, Math.round(v[0]))
                "vec2" -> GLES20.glUniform2f(loc, v[0], v[1])
                "vec3" -> GLES20.glUniform3f(loc, v[0], v[1], v[2])
                "vec4" -> GLES20.glUniform4f(loc, v[0], v[1], v[2], v[3])
                "ivec2" -> GLES20.glUniform2i(loc, Math.round(v[0]), Math.round(v[1]))
            }
        }
        quad.draw()
        return true
    }

    fun release() {
        for (p in progs.values) if (p != null) GLES20.glDeleteProgram(p.id)
        progs.clear()
        for (b in bufs.values) {
            if (b.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(b.fbo), 0)
            if (b.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(b.tex), 0)
        }
        bufs.clear()
    }
}

/** 0 = linear, 1 = smooth, 2 = pelan di awal, 3 = pelan di akhir */
fun trEase(mode: Double, p: Double): Double {
    val x = p.coerceIn(0.0, 1.0)
    return when (Math.round(mode).toInt()) {
        1 -> x * x * (3 - 2 * x)
        2 -> x * x * x
        3 -> 1 - (1 - x) * (1 - x) * (1 - x)
        else -> x
    }
}
