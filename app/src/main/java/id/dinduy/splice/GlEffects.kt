package id.dinduy.splice

import android.opengl.GLES20
import kotlin.math.*

/* =====================================================================================
 * GlEffects.kt — rantai efek lewat FBO (ping-pong). Dipakai GlCompositor, jadi preview
 * dan export memakai shader yang sama. Ukuran dalam piksel KANVAS dikali skala stage,
 * jadi hasilnya setara di resolusi apa pun.
 * ===================================================================================== */

private const val FX_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() { vUv = aPos; gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }
"""

private const val FX_FS = """#version 300 es
precision highp float;
uniform sampler2D uTex;
uniform int uMode;
uniform vec4 uBounds;
uniform vec2 uStep;
uniform float uSigma;
uniform int uTaps;
uniform vec2 uArg;
in vec2 vUv;
out vec4 oColor;
vec4 smp(vec2 uv) { return texture(uTex, clamp(uv, uBounds.xy, uBounds.zw)); }
void main() {
    if (uMode == 1) {
        vec4 sum = smp(vUv);
        float wsum = 1.0;
        for (int i = 1; i <= uTaps; i++) {
            float x = float(i);
            float w = exp(-0.5 * x * x / (uSigma * uSigma));
            sum += (smp(vUv + uStep * x) + smp(vUv - uStep * x)) * w;
            wsum += 2.0 * w;
        }
        oColor = sum / wsum;
    } else if (uMode == 2) {
        vec4 c = smp(vUv);
        vec3 rgb = c.a > 0.0001 ? c.rgb / c.a : vec3(0.0);
        rgb = clamp((rgb - 0.5) * uArg.y + 0.5 + uArg.x, 0.0, 1.0);
        oColor = vec4(rgb * c.a, c.a);
    } else {
        oColor = smp(vUv);
    }
}
"""

internal class GlEffects(private val quad: GlQuad) {
    private class Buf { var fbo = 0; var tex = 0; var w = 0; var h = 0 }
    private val bufs = HashMap<String, Buf>()
    private val prog: Int
    private val uMode: Int; private val uBounds: Int; private val uStep: Int
    private val uSigma: Int; private val uTaps: Int; private val uArg: Int

    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS); val fs = glShader(GLES20.GL_FRAGMENT_SHADER, FX_FS)
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link fx: $log") }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        prog = p
        fun u(n: String) = GLES20.glGetUniformLocation(p, n)
        uMode = u("uMode"); uBounds = u("uBounds"); uStep = u("uStep"); uSigma = u("uSigma"); uTaps = u("uTaps"); uArg = u("uArg")
        GLES20.glUseProgram(p); GLES20.glUniform1i(u("uTex"), 0)
    }

    /** FBO bernama, dibuat sekali dan dipakai ulang antar frame. null bila gagal. Binding framebuffer dikembalikan. */
    private fun buf(name: String, w: Int, h: Int): Buf? {
        val b = bufs.getOrPut(name) { Buf() }
        if (b.fbo != 0 && b.w == w && b.h == h) return b
        val ids = IntArray(1)
        if (b.tex == 0) { GLES20.glGenTextures(1, ids, 0); b.tex = ids[0] }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.tex); glTexInit(GLES20.GL_TEXTURE_2D)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        if (b.fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); b.fbo = ids[0] }
        val keep = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, keep, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b.fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, b.tex, 0)
        val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, keep[0])
        if (!ok) { b.w = 0; b.h = 0; return null }
        b.w = w; b.h = h
        return b
    }

    /** Framebuffer tangkapan untuk satu layer sebelum diberi efek. Mengembalikan (fbo, tekstur). */
    fun capture(vw: Int, vh: Int): Pair<Int, Int>? = buf("cap", vw, vh)?.let { it.fbo to it.tex }

    private fun pass(src: Int, dst: Buf, mode: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fbo)
        GLES20.glViewport(0, 0, dst.w, dst.h)
        GLES20.glUniform1i(uMode, mode)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
        quad.draw()
    }

    /**
     * Jalankan [passes] berurutan pada tekstur seukuran viewport. [bounds] = kotak kanvas dalam UV (min x, min y, max x, max y):
     * sampel di luar kanvas diteruskan dari tepi, supaya preview sama dengan export.
     * Mengubah program, framebuffer, viewport, blend, dan scissor: pemanggil wajib memulihkannya.
     */
    fun apply(src: Int, vw: Int, vh: Int, bounds: FloatArray, passes: List<FxPass>, k: Float): Int {
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glUseProgram(prog)
        GLES20.glUniform4f(uBounds, bounds[0], bounds[1], bounds[2], bounds[3])
        var cur = src
        var n = 0
        for (p in passes) {
            val dst = buf(if (n % 2 == 0) "pp0" else "pp1", vw, vh) ?: break
            val done = when (p.type) {
                EFX_BLUR -> blur(cur, dst, vw, vh, p.a * k * .5f)
                EFX_BC -> { GLES20.glUniform2f(uArg, p.a, p.b); pass(cur, dst, 2); true }
                else -> false
            }
            if (done) { cur = dst.tex; n++ }
        }
        return cur
    }

    /** Gaussian terpisah. Radius besar: perkecil bertahap (setengah demi setengah) dulu supaya jumlah sampel tetap sedikit. */
    private fun blur(src: Int, dst: Buf, vw: Int, vh: Int, sigma: Float): Boolean {
        if (sigma < .3f) return false
        var level = 0
        while (sigma / (1 shl level) > 4f && level < 5) level++
        var tex = src
        for (i in 1..level) {
            val b = buf("down$i", max(1, vw shr i), max(1, vh shr i)) ?: return false
            pass(tex, b, 0); tex = b.tex
        }
        val w = max(1, vw shr level); val h = max(1, vh shr level)
        val s = max(.3f, sigma / (1 shl level))
        GLES20.glUniform1f(uSigma, s); GLES20.glUniform1i(uTaps, ceil(s * 3f).toInt().coerceIn(1, 24))
        val hb = buf("blurH$level", w, h) ?: return false
        GLES20.glUniform2f(uStep, 1f / w, 0f); pass(tex, hb, 1)
        GLES20.glUniform2f(uStep, 0f, 1f / h)
        if (level == 0) pass(hb.tex, dst, 1)
        else {
            val vb = buf("blurV$level", w, h) ?: return false
            pass(hb.tex, vb, 1)
            pass(vb.tex, dst, 0)
        }
        return true
    }

    fun release() {
        for (b in bufs.values) {
            if (b.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(b.fbo), 0)
            if (b.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(b.tex), 0)
        }
        bufs.clear()
        GLES20.glDeleteProgram(prog)
    }
}
