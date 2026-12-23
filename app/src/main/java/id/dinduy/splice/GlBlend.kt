package id.dinduy.splice

import android.opengl.GLES20
import android.opengl.GLES30

/* =====================================================================================
 * GlBlend.kt — blend mode di GPU. Dipakai GlCompositor (preview dan export memakai kode yang sama).
 *
 * Alur satu layer / group ber-blend:
 *   1. layer digambar dulu ke buffer sendiri (opacity 1), efek di-apply, group dihitung utuh;
 *   2. isi framebuffer tujuan saat ini disalin ke tekstur backdrop (glBlitFramebuffer);
 *   3. satu pass layar penuh membaca layer + backdrop, menghitung rumus blend, dan MENIMPA
 *      framebuffer tujuan (blending GL dimatikan, hasilnya sudah final).
 * Piksel dibaca dengan texelFetch, jadi tidak ada filtering dan tidak ada pergeseran setengah piksel.
 * Rumus = Blend.kt (blendChannel / blendOver): ubah satu, ubah keduanya.
 *
 * Dipisah dari GlEffects: bila shader ini gagal dikompilasi, efek warna / blur tetap jalan dan
 * layer ber-blend digambar sebagai Normal.
 * ===================================================================================== */

private const val BL_VS = """#version 300 es
layout(location = 0) in vec2 aPos;
void main() { gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0); }
"""

private const val BL_FS = """#version 300 es
precision highp float;
uniform sampler2D uSrc;
uniform sampler2D uDst;
uniform int uMode;
uniform float uOp;
out vec4 oColor;

float hardLight(float cb, float cs) {
    float s = 2.0 * cs - 1.0;
    return cs <= 0.5 ? cb * 2.0 * cs : cb + s - cb * s;
}
float softLight(float cb, float cs) {
    if (cs <= 0.5) return cb - (1.0 - 2.0 * cs) * cb * (1.0 - cb);
    float d = cb <= 0.25 ? ((16.0 * cb - 12.0) * cb + 4.0) * cb : sqrt(cb);
    return cb + (2.0 * cs - 1.0) * (d - cb);
}
float dodge(float cb, float cs) {
    if (cb <= 0.0) return 0.0;
    if (cs >= 1.0) return 1.0;
    return min(1.0, cb / (1.0 - cs));
}
float burn(float cb, float cs) {
    if (cb >= 1.0) return 1.0;
    if (cs <= 0.0) return 0.0;
    return 1.0 - min(1.0, (1.0 - cb) / cs);
}
// urutan kode = konstanta BM_* di Blend.kt
float bl(float cb, float cs) {
    switch (uMode) {
        case 1: return cb * cs;
        case 2: return cb + cs - cb * cs;
        case 3: return hardLight(cs, cb);
        case 4: return softLight(cb, cs);
        case 5: return hardLight(cb, cs);
        case 6: return min(1.0, cb + cs);
        case 7: return min(cb, cs);
        case 8: return max(cb, cs);
        case 9: return abs(cb - cs);
        case 10: return dodge(cb, cs);
        case 11: return burn(cb, cs);
        default: return cs;
    }
}
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 s = texelFetch(uSrc, p, 0) * uOp;   // premultiplied; opacity menskala warna dan alpha
    vec4 d = texelFetch(uDst, p, 0);
    if (uMode == 12) { oColor = d * (1.0 - uOp + s.a); return; }
    if (uMode == 13) { oColor = d * (1.0 - s.a); return; }
    vec3 cs = s.a > 0.0001 ? clamp(s.rgb / s.a, 0.0, 1.0) : vec3(0.0);
    vec3 cb = d.a > 0.0001 ? clamp(d.rgb / d.a, 0.0, 1.0) : vec3(0.0);
    vec3 b = vec3(bl(cb.r, cs.r), bl(cb.g, cs.g), bl(cb.b, cs.b));
    vec3 co = (1.0 - d.a) * s.rgb + s.a * d.a * b + (1.0 - s.a) * d.rgb;
    oColor = vec4(co, s.a + d.a * (1.0 - s.a));
}
"""

internal class GlBlend(private val quad: GlQuad) {
    private class Buf { var fbo = 0; var tex = 0; var w = 0; var h = 0 }
    /** tangkapan layer (tanpa efek), hasil group bertransformasi, dan salinan backdrop. Dibuat hanya saat dibutuhkan. */
    private val capBuf = Buf(); private val scratchBuf = Buf(); private val backBuf = Buf()
    private val prog: Int
    /** true: backdrop dibaca langsung dari tile GPU (framebuffer fetch), tanpa glBlitFramebuffer per layer */
    var fetch = false; private set
    private val uMode: Int; private val uOp: Int

    init {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, BL_VS); val ok = IntArray(1)
        fun link(src: String): Int {
            val fs = glShader(GLES20.GL_FRAGMENT_SHADER, src)
            val pr = GLES20.glCreateProgram(); GLES20.glAttachShader(pr, vs); GLES20.glAttachShader(pr, fs); GLES20.glLinkProgram(pr)
            GLES20.glDeleteShader(fs)
            GLES20.glGetProgramiv(pr, GLES20.GL_LINK_STATUS, ok, 0)
            return pr
        }
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        val head = "#version 300 es\n"
        val dst = "vec4 d = texelFetch(uDst, p, 0);"
        val fetchSrc = when {
            "GL_EXT_shader_framebuffer_fetch " in "$ext " -> BL_FS
                .replace(head, head + "#extension GL_EXT_shader_framebuffer_fetch : require\n")
                .replace("out vec4 oColor;", "layout(location = 0) inout vec4 oColor;")
                .replace(dst, "vec4 d = oColor;")
            "GL_ARM_shader_framebuffer_fetch " in "$ext " -> BL_FS
                .replace(head, head + "#extension GL_ARM_shader_framebuffer_fetch : require\n")
                .replace(dst, "vec4 d = gl_LastFragColorARM;")
            else -> null
        }
        var p = 0
        if (fetchSrc != null) {
            p = runCatching { link(fetchSrc) }.getOrDefault(0)
            if (p != 0 && ok[0] != 0) fetch = true else if (p != 0) { GLES20.glDeleteProgram(p); p = 0 }
        }
        if (p == 0) p = link(BL_FS)
        Diag.log("blend GPU: " + if (fetch) "framebuffer fetch (tanpa salin backdrop)" else "salin backdrop")
        if (ok[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link blend: $log") }
        GLES20.glDeleteShader(vs)
        prog = p
        uMode = GLES20.glGetUniformLocation(p, "uMode"); uOp = GLES20.glGetUniformLocation(p, "uOp")
        GLES20.glUseProgram(p)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uSrc"), 0); GLES20.glUniform1i(GLES20.glGetUniformLocation(p, "uDst"), 1)
    }

    /** Pastikan [b] berukuran w x h (RGBA8 + FBO). Binding framebuffer dan tekstur 2D dikembalikan. false bila gagal. */
    private fun ensure(b: Buf, w: Int, h: Int): Boolean {
        if (b.fbo != 0 && b.w == w && b.h == h) return true
        val ids = IntArray(1)
        val keepTex = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_TEXTURE_BINDING_2D, keepTex, 0)
        if (b.tex == 0) { GLES20.glGenTextures(1, ids, 0); b.tex = ids[0] }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, b.tex); glTexInit(GLES20.GL_TEXTURE_2D)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, keepTex[0])
        if (b.fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); b.fbo = ids[0] }
        val keep = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, keep, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, b.fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, b.tex, 0)
        val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, keep[0])
        if (!ok) { b.w = 0; b.h = 0; return false }
        b.w = w; b.h = h
        return true
    }

    /** Tangkapan untuk layer ber-blend yang tidak punya efek. Mengembalikan (fbo, tekstur). */
    fun capture(vw: Int, vh: Int): Pair<Int, Int>? = if (ensure(capBuf, vw, vh)) capBuf.fbo to capBuf.tex else null

    /** Buffer kosong untuk menggambar group yang bertransformasi (transisi) sebelum di-blend. */
    fun scratch(vw: Int, vh: Int): Pair<Int, Int>? = if (ensure(scratchBuf, vw, vh)) scratchBuf.fbo to scratchBuf.tex else null

    /**
     * Blend [srcTex] (premultiplied, seukuran viewport) ke framebuffer [target]. [scissor] = kotak kanvas (x, y, lebar, tinggi) dalam piksel GL;
     * hanya area itu yang disalin dan ditimpa. false bila buffer backdrop gagal dibuat (belum ada yang digambar: pemanggil menempel biasa).
     * Mengubah program, viewport, blend, scissor, dan binding unit tekstur 0 dan 1: pemanggil wajib memulihkannya.
     */
    fun apply(srcTex: Int, target: Int, vw: Int, vh: Int, mode: Int, opacity: Float, scissor: IntArray): Boolean {
        if (!fetch && !ensure(backBuf, vw, vh)) return false
        val x0 = scissor[0]; val y0 = scissor[1]; val x1 = x0 + scissor[2]; val y1 = y0 + scissor[3]
        if (!fetch) {
            // 1) salin backdrop (hanya kotak kanvas)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, target)
            GLES20.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, backBuf.fbo)
            GLES30.glBlitFramebuffer(x0, y0, x1, y1, x0, y0, x1, y1, GLES20.GL_COLOR_BUFFER_BIT, GLES20.GL_NEAREST)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        } else GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, target)
        // 2) satu pass: tulis hasil blend final, tanpa blending GL
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(x0, y0, x1 - x0, y1 - y0)
        GLES20.glUseProgram(prog)
        GLES20.glUniform1i(uMode, mode); GLES20.glUniform1f(uOp, opacity)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, backBuf.tex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTex)
        quad.draw()
        return true
    }

    fun release() {
        for (b in listOf(capBuf, scratchBuf, backBuf)) {
            if (b.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(b.fbo), 0)
            if (b.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(b.tex), 0)
            b.fbo = 0; b.tex = 0; b.w = 0; b.h = 0
        }
        GLES20.glDeleteProgram(prog)
    }
}
