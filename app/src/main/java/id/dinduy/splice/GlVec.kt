package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.opengl.GLES20
import android.opengl.GLES30
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Raster shape polos (fill + stroke warna solid) di GPU ke tekstur RGBA8 premultiplied yang sama dengan jalur CPU (Skia -> Bitmap -> texImage2D), jadi
 * seluruh kode penggambaran layer setelahnya tidak berubah. Dulu tiap warna / ukuran / lebar garis yang beranimasi = gambar Skia di CPU + unggah bitmap
 * sampai 2048x2048 per frame per layer; kini poligon dikirim sebagai deretan titik kecil dan fragment shader menghitung cakupan fill (jarak bertanda)
 * dan garis (jarak ke poligon, sambungan bulat = sama dengan strokeJoin ROUND di Painter).
 *
 * Aman: [ok] baru true setelah self-test (sekali, saat init) membandingkan hasil GPU dengan Skia pada bintang bersudut tajam (fill + garis) dan lingkaran
 * transparan; beda terlalu besar / error GL -> false dan SEMUA shape memakai jalur Skia seperti sebelumnya. Hanya dipakai untuk kasus yang terbukti cocok
 * (lihat [GlCompositor.shapeGpuEligible]); gaya kaya (gradien, shadow, dash, titik vektor) tetap lewat Skia.
 *
 * Dipanggil di AWAL frame (sebelum adegan digambar) oleh GlCompositor.prepareShapes: pergantian framebuffer di tengah adegan memecah render pass GPU tile-based.
 */
internal class GlVec(private val quad: GlQuad) {
    var ok = false; private set

    private var prog = 0; private var fbo = 0; private var ptsTex = 0
    // tekstur titik bergiliran: menimpa tekstur yang dipakai draw sebelumnya di render pass yang sama bisa memaksa driver memecah pass
    private val ptsRing = IntArray(RING); private var ringAt = 0
    private var uOrigin = 0
    /** true bila render dengan offset (atlas) identik dengan render di (0, 0) */
    var originOk = false; private set
    private var uPts = 0; private var uM = 0; private var uFill = 0; private var uStroke = 0; private var uHalf = 0
    private val ptsBuf = java.nio.ByteBuffer.allocateDirect(MAX_PTS * 2 * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()

    /** Dipanggil sekali dengan konteks EGL current. Tidak pernah melempar. */
    fun init() {
        ok = try { setup() && selfTest() } catch (t: Throwable) { Diag.warn("shape GPU tidak tersedia", t); false }
        if (!ok) release()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        Diag.log("shape GPU: " + (if (ok) "aktif (lolos self-test)" else "mati, memakai jalur Skia"))
    }

    private fun setup(): Boolean {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS)
        val fs = try { glShader(GLES20.GL_FRAGMENT_SHADER, SHAPE_FS) } catch (t: Throwable) { GLES20.glDeleteShader(vs); throw t }
        prog = GLES20.glCreateProgram(); GLES20.glAttachShader(prog, vs); GLES20.glAttachShader(prog, fs); GLES20.glLinkProgram(prog)
        val st = IntArray(1); GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, st, 0)
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        if (st[0] == 0) { val log = GLES20.glGetProgramInfoLog(prog); GLES20.glDeleteProgram(prog); prog = 0; throw IllegalStateException("link shape: $log") }
        fun u(n: String) = GLES20.glGetUniformLocation(prog, n)
        uPts = u("uPts"); uM = u("uM"); uFill = u("uFill"); uStroke = u("uStroke"); uHalf = u("uHalf"); uOrigin = u("uOrigin")
        val ids = IntArray(1)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        for (r in 0 until RING) {
            GLES20.glGenTextures(1, ids, 0); ptsTex = ids[0]; ptsRing[r] = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_NEAREST, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_NEAREST,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, MAX_PTS, 1, 0, GLES30.GL_RG, GLES20.GL_FLOAT, null)
        }
        GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
        return GLES20.glGetError() == GLES20.GL_NO_ERROR
    }

    /**
     * Gambar poligon tertutup [pts] (x, y berurutan, dalam piksel tekstur; y ke bawah = baris bitmap) ke [tex] (RGBA8, tw x th).
     * [fill] / [stroke] = warna premultiplied RGBA 0..1; [half] = setengah lebar garis dalam piksel (0 = tanpa garis).
     * [respec] = tekstur perlu dialokasikan ulang (baru / ukuran berubah). false = gagal: pemanggil memakai Skia.
     * Mengubah: framebuffer, viewport, blend, scissor, program, unit tekstur 0; pemanggil memulihkannya.
     */
    fun render(tex: Int, tw: Int, th: Int, respec: Boolean, pts: FloatArray, fill: FloatArray, stroke: FloatArray, half: Float,
               atlas: Boolean = false, ox: Int = 0, oy: Int = 0): Boolean {
        if (!ok) return false
        return try { draw(tex, tw, th, respec, pts, fill, stroke, half, atlas, ox, oy) } catch (t: Throwable) { false }
    }

    private var fboChecked = false
    private fun draw(tex: Int, tw: Int, th: Int, respec: Boolean, pts: FloatArray, fill: FloatArray, stroke: FloatArray, half: Float,
                     atlas: Boolean = false, ox: Int = 0, oy: Int = 0): Boolean {
        val m = pts.size / 2
        if (m < 3 || m > MAX_PTS) return false
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (!atlas) {   // mode atlas: FBO atlas sudah diikat pemanggil, tidak ada ganti attachment
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            if (respec) GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
            // cek kelengkapan FBO cukup sekali: bisa membuat CPU menunggu GPU, dan shape beranimasi respec tiap frame
            if (respec && !fboChecked) { if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) return false; fboChecked = true }
        }
        ringAt = (ringAt + 1) % RING; ptsTex = ptsRing[ringAt]
        ptsBuf.clear(); ptsBuf.put(pts, 0, m * 2); ptsBuf.flip()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
        GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, m, 1, GLES30.GL_RG, GLES20.GL_FLOAT, ptsBuf)
        GLES20.glViewport(ox, oy, tw, th)
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glUseProgram(prog)
        GLES20.glUniform1i(uPts, 0); GLES20.glUniform1i(uM, m)
        GLES20.glUniform4f(uFill, fill[0], fill[1], fill[2], fill[3])
        GLES20.glUniform4f(uStroke, stroke[0], stroke[1], stroke[2], stroke[3])
        GLES20.glUniform1f(uHalf, half)
        GLES20.glUniform2f(uOrigin, ox.toFloat(), oy.toFloat())
        quad.draw()
        return true
    }

    // ---------------- self-test ----------------

    /** Referensi Skia: bitmap premultiplied RGBA (urutan memori) n x n. */
    private fun skiaRef(n: Int, path: Path, fill: Int, stroke: Int?, w: Float): ByteArray {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        try {
            val cv = android.graphics.Canvas(bmp)
            val pf = Paint(Paint.ANTI_ALIAS_FLAG); pf.color = fill
            cv.drawPath(path, pf)
            if (stroke != null) {
                val ps = Paint(Paint.ANTI_ALIAS_FLAG); ps.style = Paint.Style.STROKE; ps.strokeJoin = Paint.Join.ROUND; ps.strokeWidth = w; ps.color = stroke
                cv.drawPath(path, ps)
            }
            val bb = java.nio.ByteBuffer.allocate(n * n * 4); bmp.copyPixelsToBuffer(bb)
            return bb.array()
        } finally { bmp.recycle() }
    }

    private fun premul(c: Int): FloatArray {
        val a = ((c ushr 24) and 0xFF) / 255f
        return floatArrayOf(((c shr 16) and 0xFF) / 255f * a, ((c shr 8) and 0xFF) / 255f * a, (c and 0xFF) / 255f * a, a)
    }

    private fun selfTest(): Boolean {
        val n = 64
        val tex = IntArray(1); GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]); glTexInit(GLES20.GL_TEXTURE_2D)
        try {
            // 1) bintang 5 sudut (sudut tajam) dengan fill + garis; 2) lingkaran (fill transparan sebagian, tanpa garis)
            val star = Path(); val sp = FloatArray(20)
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) 26.0 else 11.0; val a = -Math.PI / 2 + i * Math.PI / 5
                val x = (32 + r * cos(a)).toFloat(); val y = (32 + r * sin(a)).toFloat()
                sp[i * 2] = x; sp[i * 2 + 1] = y
                if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
            }
            star.close()
            val circle = Path(); circle.addCircle(32f, 32f, 22f, Path.Direction.CW)
            val cp = approx(circle, .05f) ?: return false
            var worstMean = 0.0; var worstMax = 0
            for (t in 0 until 2) {
                val pts = if (t == 0) sp else cp
                val fillC = if (t == 0) 0xFF3366CC.toInt() else 0xCC22AA55.toInt()
                val strokeC = if (t == 0) 0xFFFFAA00.toInt() else null
                val w = 3f
                val ref = skiaRef(n, if (t == 0) star else circle, fillC, strokeC, w)
                if (!draw(tex[0], n, n, true, pts, premul(fillC), premul(strokeC ?: 0), if (strokeC != null) w / 2 else 0f)) return false
                val rb = java.nio.ByteBuffer.allocateDirect(n * n * 4).order(java.nio.ByteOrder.nativeOrder())
                GLES20.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rb)
                if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return false
                var sum = 0L; var mx = 0
                for (i in 0 until n * n * 4) { val d = abs((rb.get(i).toInt() and 0xFF) - (ref[i].toInt() and 0xFF)); sum += d; if (d > mx) mx = d }
                val mean = sum.toDouble() / (n * n * 4)
                if (mean > worstMean) worstMean = mean; if (mx > worstMax) worstMax = mx
            }
            originOk = originTest(tex[0], sp)
            val pass = worstMean < 3.0 && worstMax < 120
            Diag.log("self-test shape GPU: selisih rata2=${String.format("%.2f", worstMean)}/255 maks=$worstMax/255 -> " + (if (pass) "lolos" else "GAGAL"))
            return pass
        } finally {
            GLES20.glDeleteTextures(1, tex, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
    }

    /** Render bintang di (0, 0) lalu di offset dalam tekstur lebih besar (cara atlas) dan bandingkan. [tex] = tekstur uji 64 x 64. */
    private fun originTest(tex: Int, pts: FloatArray): Boolean {
        val n = 64; val big = IntArray(1)
        GLES20.glGenTextures(1, big, 0)
        try {
            val fill = premul(0xFF3366CC.toInt()); val line = premul(0xFFFFAA00.toInt())
            val a = java.nio.ByteBuffer.allocateDirect(n * n * 4); val b = java.nio.ByteBuffer.allocateDirect(n * n * 4)
            if (!draw(tex, n, n, true, pts, fill, line, 1.5f)) return false
            GLES20.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, a)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, big[0]); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 2 * n, 2 * n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, big[0], 0)
            if (!draw(0, n, n, false, pts, fill, line, 1.5f, true, 34, 62)) return false
            GLES20.glReadPixels(34, 62, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return false
            for (i in 0 until n * n * 4) if (abs((a.get(i).toInt() and 0xFF) - (b.get(i).toInt() and 0xFF)) > 2) return false
            return true
        } finally { GLES20.glDeleteTextures(1, big, 0) }
    }

    fun release() {
        ok = false
        if (prog != 0) { GLES20.glDeleteProgram(prog); prog = 0 }
        if (fbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0); fbo = 0 }
        if (ptsTex != 0) { GLES20.glDeleteTextures(RING, ptsRing, 0); ptsTex = 0 }
    }

    companion object {
        const val MAX_PTS = 2048
        private const val RING = 32

        /**
         * Poligon (x, y berurutan) pendekatan satu kontur TERTUTUP [path] dengan galat <= [err] satuan path, atau null (kontur banyak / terbuka / terlalu
         * banyak titik). Titik sudut garis lurus dipertahankan persis (penting untuk bintang), kurva dipecah sampai dalam galat.
         */
        fun approx(path: Path, err: Float): FloatArray? {
            val pm = android.graphics.PathMeasure(path, false)
            if (pm.length <= 0f || !pm.isClosed || pm.nextContour()) return null
            val a = path.approximate(err)            // tiap titik = (fraksi, x, y)
            var m = a.size / 3
            if (m >= 2 && a[m * 3 - 2] == a[1] && a[m * 3 - 1] == a[2]) m--   // titik penutup = titik awal
            if (m < 3 || m > MAX_PTS) return null
            val out = FloatArray(m * 2)
            for (i in 0 until m) { out[i * 2] = a[i * 3 + 1]; out[i * 2 + 1] = a[i * 3 + 2] }
            return out
        }

        private const val SHAPE_FS = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D uPts;
uniform int uM;
uniform vec4 uFill;
uniform vec4 uStroke;
uniform float uHalf;
uniform vec2 uOrigin;
out vec4 oColor;
void main() {
    vec2 p = gl_FragCoord.xy - uOrigin;
    float best = 1.0e30;
    bool inside = false;
    vec2 a = texelFetch(uPts, ivec2(0, 0), 0).xy;
    for (int s = 0; s < uM; s++) {
        int s1 = (s + 1 == uM) ? 0 : s + 1;
        vec2 b = texelFetch(uPts, ivec2(s1, 0), 0).xy;
        vec2 e = b - a;
        vec2 w = p - a;
        float t = clamp(dot(w, e) / max(dot(e, e), 1.0e-6), 0.0, 1.0);
        vec2 d = w - e * t;
        best = min(best, dot(d, d));
        if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + e.x * (p.y - a.y) / e.y) inside = !inside;
        a = b;
    }
    float dist = sqrt(best);
    float cf = clamp(0.5 - (inside ? -dist : dist), 0.0, 1.0);
    vec4 col = uFill * cf;
    if (uHalf > 0.0) {
        float cs = clamp(uHalf + 0.5 - dist, 0.0, 1.0);
        vec4 sc = uStroke * cs;
        col = sc + col * (1.0 - sc.a);
    }
    oColor = col;
}
"""
    }
}
