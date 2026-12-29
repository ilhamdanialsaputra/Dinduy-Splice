package id.dinduy.splice

import android.opengl.GLES20
import android.opengl.GLES30
import java.nio.ByteBuffer
import kotlin.math.*

/* =====================================================================================
 * GlEffects.kt — rantai efek lewat FBO (ping-pong). Dipakai GlCompositor, jadi preview
 * dan export memakai shader yang sama. Ukuran dalam piksel KANVAS dikali skala stage,
 * jadi hasilnya setara di resolusi apa pun.
 * ===================================================================================== */

internal const val FX_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() { vUv = aPos; gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }
"""

private const val FX_FS = """#version 300 es
precision highp float;
precision highp sampler3D;
uniform sampler2D uTex;
uniform sampler2D uCurve;
uniform sampler3D uLut;
uniform float uV[5];
uniform float uAmt;
uniform vec3 uLutMin;
uniform vec3 uLutScale;
uniform float uLutSize;
uniform int uMode;
uniform vec4 uBounds;
uniform vec2 uStep;
uniform float uSigma;
uniform int uTaps;
in vec2 vUv;
out vec4 oColor;
vec4 smp(vec2 uv) { return texture(uTex, clamp(uv, uBounds.xy, uBounds.zw)); }
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
// kembaran gradeLight / gradeColor di ColorGrade.kt
vec3 light(vec3 c) {
    c = clamp(c * exp2(uV[0]), 0.0, 1.0);
    float l = dot(c, LUMA);
    float ws = 1.0 - smoothstep(0.0, 0.6, l);
    float wh = smoothstep(0.4, 1.0, l);
    c += uV[4] * ws * (uV[4] > 0.0 ? 1.0 - c : c) * 0.35;
    c += uV[3] * wh * (uV[3] > 0.0 ? 1.0 - c : c) * 0.35;
    return (c - 0.5) * uV[2] + 0.5 + uV[1];
}
vec3 color(vec3 c) {
    c = clamp(c * vec3(1.0 + 0.2 * uV[3], 1.0 - 0.2 * uV[4], 1.0 - 0.2 * uV[3]), 0.0, 1.0);
    float co = cos(radians(uV[2]));
    float si = sin(radians(uV[2]));
    c = clamp(vec3(
        dot(c, vec3(0.213 + co * 0.787 - si * 0.213, 0.715 - co * 0.715 - si * 0.715, 0.072 - co * 0.072 + si * 0.928)),
        dot(c, vec3(0.213 - co * 0.213 + si * 0.143, 0.715 + co * 0.285 + si * 0.140, 0.072 - co * 0.072 - si * 0.283)),
        dot(c, vec3(0.213 - co * 0.213 - si * 0.787, 0.715 - co * 0.715 + si * 0.715, 0.072 + co * 0.928 + si * 0.072))), 0.0, 1.0);
    c = clamp(mix(vec3(dot(c, LUMA)), c, uV[0]), 0.0, 1.0);
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    return mix(vec3(dot(c, LUMA)), c, 1.0 + uV[1] * (1.0 - sat));
}
vec3 curves(vec3 c) {
    vec3 u = c * (255.0 / 256.0) + 0.5 / 256.0;
    return vec3(texture(uCurve, vec2(u.r, 0.5)).r, texture(uCurve, vec2(u.g, 0.5)).g, texture(uCurve, vec2(u.b, 0.5)).b);
}
vec3 lut(vec3 c) {
    vec3 u = clamp((c - uLutMin) * uLutScale, 0.0, 1.0);
    vec3 t = texture(uLut, u * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize).rgb;
    return mix(c, t, uAmt);
}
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
    } else if (uMode >= 2) {
        vec4 c = smp(vUv);
        vec3 rgb = c.a > 0.0001 ? clamp(c.rgb / c.a, 0.0, 1.0) : vec3(0.0);
        if (uMode == 2) rgb = light(rgb);
        else if (uMode == 3) rgb = color(rgb);
        else if (uMode == 4) rgb = curves(rgb);
        else rgb = lut(rgb);
        oColor = vec4(clamp(rgb, 0.0, 1.0) * c.a, c.a);
    } else {
        oColor = smp(vUv);
    }
}
"""


/**
 * Program kedua (opsional) yang MENGGABUNGKAN beberapa efek warna berturutan (Light / Color / Curves / LUT) menjadi SATU pass layar penuh, dan
 * memakai blur Gaussian dengan tap bilinear berpasangan (setengah jumlah fetch, hasil sama). Tiap pass layar penuh = satu kali baca + tulis seluruh
 * viewport: tumpukan 4 efek warna dulu 4 pass, sekarang 1. Gagal dikompilasi -> GlEffects memakai program lama apa adanya.
 */
private const val FX2_FS = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
precision highp sampler3D;
uniform sampler2D uTex;
uniform sampler2D uCurve;
uniform sampler3D uLut;
uniform int uMode;
uniform int uN;
uniform int uOp[4];
uniform float uVs[20];
uniform float uAm[4];
uniform vec3 uLutMin;
uniform vec3 uLutScale;
uniform float uLutSize;
uniform vec4 uBounds;
uniform vec2 uStep;
uniform float uSigma;
uniform int uTaps;
in vec2 vUv;
out vec4 oColor;
float gV[5];
vec4 smp(vec2 uv) { return texture(uTex, clamp(uv, uBounds.xy, uBounds.zw)); }
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);
vec3 light(vec3 c) {
    c = clamp(c * exp2(gV[0]), 0.0, 1.0);
    float l = dot(c, LUMA);
    float ws = 1.0 - smoothstep(0.0, 0.6, l);
    float wh = smoothstep(0.4, 1.0, l);
    c += gV[4] * ws * (gV[4] > 0.0 ? 1.0 - c : c) * 0.35;
    c += gV[3] * wh * (gV[3] > 0.0 ? 1.0 - c : c) * 0.35;
    return (c - 0.5) * gV[2] + 0.5 + gV[1];
}
vec3 color(vec3 c) {
    c = clamp(c * vec3(1.0 + 0.2 * gV[3], 1.0 - 0.2 * gV[4], 1.0 - 0.2 * gV[3]), 0.0, 1.0);
    float co = cos(radians(gV[2]));
    float si = sin(radians(gV[2]));
    c = clamp(vec3(
        dot(c, vec3(0.213 + co * 0.787 - si * 0.213, 0.715 - co * 0.715 - si * 0.715, 0.072 - co * 0.072 + si * 0.928)),
        dot(c, vec3(0.213 - co * 0.213 + si * 0.143, 0.715 + co * 0.285 + si * 0.140, 0.072 - co * 0.072 - si * 0.283)),
        dot(c, vec3(0.213 - co * 0.213 - si * 0.787, 0.715 - co * 0.715 + si * 0.715, 0.072 + co * 0.928 + si * 0.072))), 0.0, 1.0);
    c = clamp(mix(vec3(dot(c, LUMA)), c, gV[0]), 0.0, 1.0);
    float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
    return mix(vec3(dot(c, LUMA)), c, 1.0 + gV[1] * (1.0 - sat));
}
vec3 curves(vec3 c) {
    vec3 u = c * (255.0 / 256.0) + 0.5 / 256.0;
    return vec3(texture(uCurve, vec2(u.r, 0.5)).r, texture(uCurve, vec2(u.g, 0.5)).g, texture(uCurve, vec2(u.b, 0.5)).b);
}
vec3 lutc(vec3 c, float amt) {
    vec3 u = clamp((c - uLutMin) * uLutScale, 0.0, 1.0);
    vec3 t = texture(uLut, u * ((uLutSize - 1.0) / uLutSize) + 0.5 / uLutSize).rgb;
    return mix(c, t, amt);
}
void main() {
    if (uMode == 1) {
        vec4 sum = smp(vUv);
        float wsum = 1.0;
        float inv = 1.0 / (uSigma * uSigma);
        for (int i = 1; i <= uTaps; i += 2) {
            float x1 = float(i);
            float x2 = float(i + 1);
            float w1 = exp(-0.5 * x1 * x1 * inv);
            float w2 = (i + 1 <= uTaps) ? exp(-0.5 * x2 * x2 * inv) : 0.0;
            float w = w1 + w2;
            float off = (x1 * w1 + x2 * w2) / w;
            sum += (smp(vUv + uStep * off) + smp(vUv - uStep * off)) * w;
            wsum += 2.0 * w;
        }
        oColor = sum / wsum;
    } else if (uMode == 2) {
        vec4 c = smp(vUv);
        vec3 rgb = c.a > 0.0001 ? clamp(c.rgb / c.a, 0.0, 1.0) : vec3(0.0);
        for (int o = 0; o < uN; o++) {
            int m = uOp[o];
            for (int k = 0; k < 5; k++) gV[k] = uVs[o * 5 + k];
            if (m == 2) rgb = light(rgb);
            else if (m == 3) rgb = color(rgb);
            else if (m == 4) rgb = curves(rgb);
            else rgb = lutc(rgb, uAm[o]);
            rgb = clamp(rgb, 0.0, 1.0);
        }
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
    private val uSigma: Int; private val uTaps: Int; private val uV: Int; private val uAmt: Int
    private val uLutMin: Int; private val uLutScale: Int; private val uLutSize: Int
    /** tekstur LUT 3D per referensi, dan satu tekstur 256x1 untuk kurva (diunggah ulang hanya saat titiknya berubah) */
    private val luts = HashMap<String, Int>()
    private var curveTex = 0
    private var curveVals: List<Float>? = null

    // ---- program gabungan (opsional; 0 = tidak tersedia -> jalur lama) ----
    private var prog2 = 0
    private var f2Mode = 0; private var f2N = 0; private var f2Op = 0; private var f2Vs = 0; private var f2Am = 0
    private var f2LutMin = 0; private var f2LutScale = 0; private var f2LutSize = 0
    private var f2Bounds = 0; private var f2Step = 0; private var f2Sigma = 0; private var f2Taps = 0
    private val opM = IntArray(4); private val opV = FloatArray(20); private val opA = FloatArray(4)
    private var grpDrew = false
    /** efek katalog (assets/fx), dikompilasi saat pertama dipakai */
    private val lib = GlFxLib()
    // scissor ke kotak kanvas (preview: kanvas biasanya lebih kecil dari layar; export: sama dengan viewport)
    private var clipOn = false; private var cx0 = 0; private var cy0 = 0; private var cx1 = 0; private var cy1 = 0; private var fullW = 1; private var fullH = 1

    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS); val fs = glShader(GLES20.GL_FRAGMENT_SHADER, FX_FS)
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link fx: $log") }
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        prog = p
        fun u(n: String) = GLES20.glGetUniformLocation(p, n)
        uMode = u("uMode"); uBounds = u("uBounds"); uStep = u("uStep"); uSigma = u("uSigma"); uTaps = u("uTaps"); uV = u("uV"); uAmt = u("uAmt")
        uLutMin = u("uLutMin"); uLutScale = u("uLutScale"); uLutSize = u("uLutSize")
        // sampler beda jenis wajib beda unit (unit 1 dipakai mask pen di GlCompositor)
        GLES20.glUseProgram(p); GLES20.glUniform1i(u("uTex"), 0); GLES20.glUniform1i(u("uCurve"), 2); GLES20.glUniform1i(u("uLut"), 3)
        prog2 = try { buildFused() } catch (t: Throwable) { Diag.warn("shader efek gabungan gagal, memakai jalur lama", t); 0 }
    }

    private fun buildFused(): Int {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS)
        val fs = try { glShader(GLES20.GL_FRAGMENT_SHADER, FX2_FS) } catch (t: Throwable) { GLES20.glDeleteShader(vs); throw t }
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link fx2: $log") }
        fun u(n: String) = GLES20.glGetUniformLocation(p, n)
        f2Mode = u("uMode"); f2N = u("uN"); f2Op = u("uOp"); f2Vs = u("uVs"); f2Am = u("uAm")
        f2LutMin = u("uLutMin"); f2LutScale = u("uLutScale"); f2LutSize = u("uLutSize")
        f2Bounds = u("uBounds"); f2Step = u("uStep"); f2Sigma = u("uSigma"); f2Taps = u("uTaps")
        GLES20.glUseProgram(p); GLES20.glUniform1i(u("uTex"), 0); GLES20.glUniform1i(u("uCurve"), 2); GLES20.glUniform1i(u("uLut"), 3)
        return p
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

    /** Buffer tujuan shader ubin (Motion tile ruang layer), terpisah dari ping-pong efek. */
    fun tileTarget(vw: Int, vh: Int): Pair<Int, Int>? = buf("tile", vw, vh)?.let { it.fbo to it.tex }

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
    fun apply(src: Int, vw: Int, vh: Int, bounds: FloatArray, passes: List<FxPass>, k: Float, clip: IntArray? = null, canvas: FloatArray = bounds): Int =
        if (prog2 != 0) apply2(src, vw, vh, bounds, passes, k, clip, canvas) else applyOld(src, vw, vh, bounds, passes, k, canvas)

    /** Satu efek katalog ke [dst]. [canvas] = kotak kanvas penuh (UV), [bounds] = bagian yang terlihat; ukuran dikirim dalam piksel kanvas. */
    private fun custom(src: Int, dst: Buf, p: FxPass, vw: Int, vh: Int, bounds: FloatArray, canvas: FloatArray, k: Float, clip: Boolean, back: Int): Boolean {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fbo)
        GLES20.glViewport(0, 0, dst.w, dst.h)
        if (clip) clipFor(dst.w, dst.h) else GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        val kk = max(k, 1e-4f)
        val ok = lib.draw(quad, src, p, canvas, bounds, (canvas[2] - canvas[0]) * vw / kk, (canvas[3] - canvas[1]) * vh / kk)
        GLES20.glUseProgram(back)
        return ok
    }

    private fun applyOld(src: Int, vw: Int, vh: Int, bounds: FloatArray, passes: List<FxPass>, k: Float, canvas: FloatArray): Int {
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glUseProgram(prog)
        GLES20.glUniform4f(uBounds, bounds[0], bounds[1], bounds[2], bounds[3])
        var cur = src
        var n = 0
        for (p in passes) {
            val dst = buf(if (n % 2 == 0) "pp0" else "pp1", vw, vh) ?: break
            val done = when (p.type) {
                EFX_BLUR -> blur(cur, dst, vw, vh, p.a * k * .5f)
                EFX_BC, EFX_COLOR -> { GLES20.glUniform1fv(uV, 5, p.v.toFloatArray(), 0); pass(cur, dst, if (p.type == EFX_BC) 2 else 3); true }
                EFX_CURVE -> { bindCurve(p.v); pass(cur, dst, 4); true }
                EFX_FILTER, EFX_LUT -> if (bindLut(p.ref)) { GLES20.glUniform1f(uAmt, p.a); pass(cur, dst, 5); true } else false
                else -> custom(cur, dst, p, vw, vh, bounds, canvas, k, false, prog)
            }
            if (done) { cur = dst.tex; n++ }
        }
        return cur
    }

    /* ---------------- jalur gabungan ---------------- */

    private fun setClip(clip: IntArray?, vw: Int, vh: Int) {
        fullW = max(1, vw); fullH = max(1, vh)
        if (clip == null || clip[2] <= 0 || clip[3] <= 0) { clipOn = false; return }
        clipOn = true; cx0 = clip[0]; cy0 = clip[1]; cx1 = clip[0] + clip[2]; cy1 = clip[1] + clip[3]
    }

    /** scissor untuk buffer berukuran dw x dh: kotak kanvas diskalakan, dibulatkan ke luar + 1 texel (tetangga bilinear di tepi kanvas ikut valid) */
    private fun clipFor(dw: Int, dh: Int) {
        if (!clipOn) { GLES20.glDisable(GLES20.GL_SCISSOR_TEST); return }
        val kx = dw.toFloat() / fullW; val ky = dh.toFloat() / fullH
        val x0 = max(0, floor(cx0 * kx).toInt() - 1); val y0 = max(0, floor(cy0 * ky).toInt() - 1)
        val x1 = min(dw, ceil(cx1 * kx).toInt() + 1); val y1 = min(dh, ceil(cy1 * ky).toInt() + 1)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(x0, y0, max(1, x1 - x0), max(1, y1 - y0))
    }

    private fun pass2(src: Int, dst: Buf) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fbo)
        GLES20.glViewport(0, 0, dst.w, dst.h)
        clipFor(dst.w, dst.h)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, src)
        quad.draw()
    }

    /**
     * Sama dengan applyOld, tapi: (1) efek warna berturutan digabung jadi satu pass, (2) blur memakai tap berpasangan, (3) semua pass dibatasi
     * ke kotak kanvas ([clip], x y w h dalam piksel GL). Di luar kanvas tidak pernah ada yang melihat / mencuplik (cuplikan dijepit ke [bounds]).
     */
    private fun apply2(src: Int, vw: Int, vh: Int, bounds: FloatArray, passes: List<FxPass>, k: Float, clip: IntArray?, canvas: FloatArray): Int {
        GLES20.glDisable(GLES20.GL_BLEND)
        setClip(clip, vw, vh)
        GLES20.glUseProgram(prog2)
        GLES20.glUniform4f(f2Bounds, bounds[0], bounds[1], bounds[2], bounds[3])
        var cur = src
        var n = 0
        var i = 0
        while (i < passes.size) {
            val p = passes[i]
            val dst = buf(if (n % 2 == 0) "pp0" else "pp1", vw, vh) ?: break
            var done = false; var used = 1
            when (p.type) {
                EFX_BLUR -> done = blur2(cur, dst, vw, vh, p.a * k * .5f)
                EFX_BC, EFX_COLOR, EFX_CURVE, EFX_FILTER, EFX_LUT -> { used = colorGroup(passes, i, cur, dst); done = grpDrew }
                else -> done = custom(cur, dst, p, vw, vh, bounds, canvas, k, true, prog2)
            }
            if (done) { cur = dst.tex; n++ }
            i += max(1, used)
        }
        return cur
    }

    /** Gabungkan sampai 4 efek warna berturutan mulai [start] jadi satu pass. Mengembalikan jumlah efek yang dikonsumsi; [grpDrew] = ada yang digambar. */
    private fun colorGroup(passes: List<FxPass>, start: Int, src: Int, dst: Buf): Int {
        var n = 0; var j = start; var curve: List<Float>? = null; var lutRef: String? = null
        grpDrew = false
        loop@ while (j < passes.size && n < 4) {
            val p = passes[j]
            when (p.type) {
                EFX_BC, EFX_COLOR -> {
                    opM[n] = if (p.type == EFX_BC) 2 else 3
                    for (q in 0 until 5) opV[n * 5 + q] = p.v.getOrElse(q) { 0f }
                }
                EFX_CURVE -> {
                    val cv = curve
                    if (cv != null && cv != p.v) break@loop      // satu tekstur kurva per pass
                    curve = p.v; opM[n] = 4
                }
                EFX_FILTER, EFX_LUT -> {
                    if (LutStore.get(p.ref) == null) { j++; continue@loop }   // LUT hilang: dilewati (sama dengan jalur lama)
                    val lr = lutRef
                    if (lr != null && lr != p.ref) break@loop    // satu tekstur LUT per pass
                    lutRef = p.ref; opM[n] = 5; opA[n] = p.a
                }
                else -> break@loop
            }
            n++; j++
        }
        val used = j - start
        if (n == 0) return max(1, used)
        val cv = curve; if (cv != null) bindCurve(cv)
        val lr = lutRef; if (lr != null && !bindLut(lr, f2LutMin, f2LutScale, f2LutSize)) return max(1, used)
        GLES20.glUniform1i(f2Mode, 2); GLES20.glUniform1i(f2N, n)
        GLES20.glUniform1iv(f2Op, 4, opM, 0); GLES20.glUniform1fv(f2Vs, 20, opV, 0); GLES20.glUniform1fv(f2Am, 4, opA, 0)
        pass2(src, dst)
        grpDrew = true
        return max(1, used)
    }

    private fun blur2(src: Int, dst: Buf, vw: Int, vh: Int, sigma: Float): Boolean {
        if (sigma < .3f) return false
        var level = 0
        while (sigma / (1 shl level) > 4f && level < 5) level++
        var tex = src
        GLES20.glUniform1i(f2Mode, 0)
        for (i in 1..level) {
            val b = buf("down$i", max(1, vw shr i), max(1, vh shr i)) ?: return false
            pass2(tex, b); tex = b.tex
        }
        val w = max(1, vw shr level); val h = max(1, vh shr level)
        val s = max(.3f, sigma / (1 shl level))
        GLES20.glUniform1i(f2Mode, 1)
        GLES20.glUniform1f(f2Sigma, s); GLES20.glUniform1i(f2Taps, ceil(s * 3f).toInt().coerceIn(1, 24))
        val hb = buf("blurH$level", w, h) ?: return false
        GLES20.glUniform2f(f2Step, 1f / w, 0f); pass2(tex, hb)
        GLES20.glUniform2f(f2Step, 0f, 1f / h)
        if (level == 0) pass2(hb.tex, dst)
        else {
            val vb = buf("blurV$level", w, h) ?: return false
            pass2(hb.tex, vb)
            GLES20.glUniform1i(f2Mode, 0)
            pass2(vb.tex, dst)
        }
        return true
    }

    private fun bytes(rgb: FloatArray): ByteBuffer {
        val bb = ByteBuffer.allocateDirect(rgb.size / 3 * 4)
        for (i in 0 until rgb.size / 3) {
            for (k in 0..2) bb.put((rgb[i * 3 + k].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
            bb.put(-1)
        }
        bb.position(0)
        return bb
    }

    /** untuk efek warna inline di shader layer: ikat tekstur kurva (unit 2) lalu kembalikan unit aktif ke 0 */
    fun bindCurveForInline(v: List<Float>) { bindCurve(v); GLES20.glActiveTexture(GLES20.GL_TEXTURE0) }
    /** idem untuk LUT (unit 3); mengisi uniform program yang sedang dipakai lewat lokasi yang diberikan */
    fun bindLutForInline(ref: String, lMin: Int, lScale: Int, lSize: Int): Boolean { val ok = bindLut(ref, lMin, lScale, lSize); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); return ok }

    private fun bindCurve(v: List<Float>) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        if (curveTex == 0) { val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); curveTex = ids[0]; curveVals = null }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, curveTex)
        if (curveVals != v) {
            glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 256, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes(curveTable(v)))
            curveVals = v
        }
    }

    private fun bindLut(ref: String, lMin: Int = uLutMin, lScale: Int = uLutScale, lSize: Int = uLutSize): Boolean {
        val lut = LutStore.get(ref) ?: return false
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        val tex = luts[ref]
        if (tex != null) GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, tex)
        else {
            val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); luts[ref] = ids[0]
            GLES20.glBindTexture(GLES30.GL_TEXTURE_3D, ids[0]); glTexInit(GLES30.GL_TEXTURE_3D)
            GLES20.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
            GLES30.glTexImage3D(GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8, lut.size, lut.size, lut.size, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes(lut.data))
        }
        GLES20.glUniform3f(lMin, lut.min[0], lut.min[1], lut.min[2])
        GLES20.glUniform3f(lScale, 1f / (lut.max[0] - lut.min[0]), 1f / (lut.max[1] - lut.min[1]), 1f / (lut.max[2] - lut.min[2]))
        GLES20.glUniform1f(lSize, lut.size.toFloat())
        return true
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
        for (t in luts.values) GLES20.glDeleteTextures(1, intArrayOf(t), 0)
        luts.clear()
        lib.release()
        if (curveTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(curveTex), 0); curveTex = 0 }
        GLES20.glDeleteProgram(prog)
        if (prog2 != 0) { GLES20.glDeleteProgram(prog2); prog2 = 0 }
    }
}
