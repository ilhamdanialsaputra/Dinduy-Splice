package id.dinduy.splice

import android.opengl.GLES20
import android.opengl.GLES30
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * SDF pen (mask tipe 5) dan cakupan mask bertumpuk (tipe 6) dihitung di GPU, ke tekstur R16F yang sama dengan jalur CPU: fragment shader menelusuri
 * segmen poligon (titik dari satu sumber bersama dengan CPU: penSdfPoints / maskPolyPts). Tidak ada hitungan CPU, unggah tekstur, maupun selisih frame
 * saat mask beranimasi; juga dipakai export (tepat, tanpa pekerja latar belakang).
 *
 * Aman: [ok] baru true setelah self-test (sekali, saat init) membandingkan hasil GPU dengan pembangun CPU pada pen melengkung dan tumpukan mask; render
 * ke R16F tidak didukung / hasil beda -> false dan seluruh jalur CPU (SdfPool) berjalan seperti sebelumnya. Dipanggil di AWAL frame sebelum adegan
 * digambar, supaya pergantian framebuffer tidak memecah render pass adegan di GPU tile-based.
 */
internal class GlMask(private val quad: GlQuad) {
    var ok = false; private set

    private var progSdf = 0; private var progCov = 0
    private var fbo = 0; private var ptsTex = 0
    // bergiliran: menimpa tekstur titik yang masih dipakai draw sebelumnya bisa membuat driver menyalin / menunggu
    private val ptsRing = IntArray(RING); private var ringAt = 0
    /** waktu CPU (ns) sejak [takeTimes]: ikat target, unggah titik, gambar. Untuk diagnostik benchmark. */
    private val times = LongArray(3)
    fun takeTimes(out: LongArray) { for (i in 0 until 3) { out[i] = times[i]; times[i] = 0L } }
    private val uA = FloatArray(BATCH * 4); private val uOps = IntArray(BATCH)
    private val scratch = IntArray(2); private var scW = 0; private var scH = 0
    private val ptsBuf = java.nio.ByteBuffer.allocateDirect(MAX_PTS * 2 * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()

    // lokasi uniform
    private var sM = 0; private var sPts = 0
    private var cN = 0; private var cA = 0; private var cPts = 0; private var cPrev = 0; private var cScale = 0; private var cOrg = 0
    private var cOp = 0; private var cInit = 0; private var cFirst = 0

    /** Dipanggil sekali dengan konteks EGL current. Tidak pernah melempar. */
    fun init() {
        ok = try { setup() && selfTest() } catch (t: Throwable) { Diag.warn("mask GPU tidak tersedia", t); false }
        if (!ok) release()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        Diag.log("mask GPU: " + (if (ok) "aktif (lolos self-test)" else "mati, memakai jalur CPU"))
    }

    private fun setup(): Boolean {
        val ext = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        if (!ext.contains("GL_EXT_color_buffer_float") && !ext.contains("GL_EXT_color_buffer_half_float")) return false
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS)
        val f1 = glShader(GLES20.GL_FRAGMENT_SHADER, SDF_FS)
        val f2 = try { glShader(GLES20.GL_FRAGMENT_SHADER, COV_FS) } catch (t: Throwable) { GLES20.glDeleteShader(vs); GLES20.glDeleteShader(f1); throw t }
        progSdf = link(vs, f1); progCov = link(vs, f2)
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(f1); GLES20.glDeleteShader(f2)
        fun u(p: Int, n: String) = GLES20.glGetUniformLocation(p, n)
        sM = u(progSdf, "uM"); sPts = u(progSdf, "uPts")
        cN = u(progCov, "uN"); cA = u(progCov, "uA"); cPts = u(progCov, "uPts"); cPrev = u(progCov, "uPrev"); cScale = u(progCov, "uScale"); cOrg = u(progCov, "uOrg")
        cOp = u(progCov, "uOp"); cInit = u(progCov, "uInit"); cFirst = u(progCov, "uFirst")
        val ids = IntArray(2)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        for (r in 0 until RING) {
            GLES20.glGenTextures(1, ids, 0); ptsTex = ids[0]; ptsRing[r] = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
            nearest()
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, MAX_PTS, BATCH, 0, GLES30.GL_RG, GLES20.GL_FLOAT, null)
        }
        GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
        return GLES20.glGetError() == GLES20.GL_NO_ERROR
    }

    private fun link(vs: Int, fs: Int): Int {
        val p = GLES20.glCreateProgram(); GLES20.glAttachShader(p, vs); GLES20.glAttachShader(p, fs); GLES20.glLinkProgram(p)
        val st = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, st, 0)
        if (st[0] == 0) { val log = GLES20.glGetProgramInfoLog(p); GLES20.glDeleteProgram(p); throw IllegalStateException("link mask: $log") }
        return p
    }

    private fun nearest() {
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    /** Pastikan [tex] (R16F tw x th) ada; true bila framebuffer ke tekstur itu lengkap. */
    private fun ensureR16(tex: Int, tw: Int, th: Int, fresh: Boolean): Boolean {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        if (fresh) {
            glTexInit(GLES20.GL_TEXTURE_2D)
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_R16F, tw, th, 0, GLES30.GL_RED, GLES20.GL_FLOAT, null)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        return !fresh || GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
    }

    private fun ensureScratch(tw: Int, th: Int): Boolean {
        if (scratch[0] != 0 && scW == tw && scH == th) return true
        if (scratch[0] == 0) { val ids = IntArray(2); GLES20.glGenTextures(2, ids, 0); scratch[0] = ids[0]; scratch[1] = ids[1] }
        for (i in 0 until 2) if (!ensureR16(scratch[i], tw, th, true)) return false
        scW = tw; scH = th
        return true
    }

    /** Pindah ke tekstur titik berikutnya (sekali per draw). */
    private fun nextPts() {
        ringAt = (ringAt + 1) % RING; ptsTex = ptsRing[ringAt]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
    }

    private fun upload(pts: FloatArray, row: Int = 0) {
        val m = pts.size / 2
        if (m == 0) return
        ptsBuf.clear(); ptsBuf.put(pts); ptsBuf.flip()
        GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, row, m, 1, GLES30.GL_RG, GLES20.GL_FLOAT, ptsBuf)
    }

    /** Seluruh target ditimpa satu quad: isi lama tidak perlu dimuat ulang / dipertahankan. */
    private fun discard() = GLES30.glInvalidateFramebuffer(GLES20.GL_FRAMEBUFFER, 1, intArrayOf(GLES20.GL_COLOR_ATTACHMENT0), 0)

    private fun prep(tw: Int, th: Int) {
        GLES20.glViewport(0, 0, tw, th)
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
    }

    /**
     * Isi e.tex dari [key]. true = e diperbarui (e.key = key). false = gagal / tidak berlaku: pemanggil memakai jalur CPU.
     * Mengubah: framebuffer, viewport, blend, scissor, program, unit tekstur 0 dan 1; pemanggil memulihkannya.
     */
    fun render(e: PvPen, key: SdfKey): Boolean {
        if (!ok) return false
        return try { if (key.kind == 0) renderPen(e, key) else renderCov(e, key) } catch (t: Throwable) { false }
    }

    private fun lap(i: Int, from: Long): Long { val now = System.nanoTime(); times[i] += now - from; return now }

    private fun target(e: PvPen, key: SdfKey): Boolean {
        val fresh = e.tex == 0 || e.tw != key.tw || e.th != key.th
        if (e.tex == 0) { val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); e.tex = ids[0] }
        if (!ensureR16(e.tex, key.tw, key.th, fresh)) return false
        return true
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderPen(e: PvPen, key: SdfKey): Boolean {
        val pts = penSdfPoints(key.src as List<PenNode>, key.tw, key.th)
        val m = pts.size / 2
        if (m < 3 || m > MAX_PTS) return false
        var n0 = System.nanoTime()
        if (!target(e, key)) return false
        discard()
        n0 = lap(0, n0)
        nextPts(); upload(pts)
        n0 = lap(1, n0)
        prep(key.tw, key.th)
        GLES20.glUseProgram(progSdf)
        GLES20.glUniform1i(sPts, 0); GLES20.glUniform1i(sM, m)
        quad.draw()
        lap(2, n0)
        e.key = key; e.sig = key.hashCode(); e.tw = key.tw; e.th = key.th
        return true
    }

    @Suppress("UNCHECKED_CAST")
    private fun renderCov(e: PvPen, key: SdfKey): Boolean {
        val st = key.src as List<Triple<MaskNow, String, Float>>
        if (st.isEmpty()) return false
        val bw = key.bw; val bh = key.bh
        val sx = 1.5f * bw / key.tw; val sy = 1.5f * bh / key.th
        val polys = ArrayList<FloatArray>(st.size)
        for ((mk, _, _) in st) { val p = maskPolyPts(mk, bw, bh); if (p.size / 2 > MAX_PTS) return false; polys.add(p) }
        // semua mask (sampai BATCH) digabung dalam SATU pass; hanya tumpukan lebih panjang yang butuh tekstur perantara
        val batches = (st.size + BATCH - 1) / BATCH
        if (batches > 1 && !ensureScratch(key.tw, key.th)) return false
        for (b in 0 until batches) {
            val from = b * BATCH; val n = min(BATCH, st.size - from)
            var n0 = System.nanoTime()
            if (b == batches - 1) { if (!target(e, key)) return false }
            else { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo); GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, scratch[b and 1], 0) }
            discard()
            n0 = lap(0, n0)
            nextPts()
            java.util.Arrays.fill(uA, 0f); java.util.Arrays.fill(uOps, 0)
            for (k in 0 until n) {
                val (mk, op, o) = st[from + k]
                upload(polys[from + k], k)
                uA[4 * k] = (polys[from + k].size / 2).toFloat(); uA[4 * k + 1] = max(mk.f * .3f * min(bw, bh), max(sx, sy))
                uA[4 * k + 2] = if (mk.inv) 1f else 0f; uA[4 * k + 3] = o
                uOps[k] = when (op) { "sub" -> 1; "int" -> 2; else -> 0 }
            }
            n0 = lap(1, n0)
            prep(key.tw, key.th)
            GLES20.glUseProgram(progCov)
            GLES20.glUniform1i(cPts, 0); GLES20.glUniform1i(cPrev, 1); GLES20.glUniform1i(cN, n)
            GLES20.glUniform4fv(cA, BATCH, uA, 0); GLES20.glUniform1iv(cOp, BATCH, uOps, 0)
            GLES20.glUniform2f(cScale, sx, sy); GLES20.glUniform2f(cOrg, -.75f * bw, -.75f * bh)
            GLES20.glUniform1f(cInit, if (st[0].second == "add") 0f else 1f)
            GLES20.glUniform1i(cFirst, if (b == 0) 1 else 0)
            if (b > 0) { GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, scratch[(b - 1) and 1]); GLES20.glActiveTexture(GLES20.GL_TEXTURE0) }
            quad.draw()
            lap(2, n0)
        }
        e.key = key; e.sig = key.hashCode(); e.tw = key.tw; e.th = key.th
        return true
    }

    // ---------------- self-test ----------------

    private fun readBack(tex: Int, tw: Int, th: Int): FloatArray? {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        val fb = java.nio.ByteBuffer.allocateDirect(tw * th * 4 * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        GLES20.glReadPixels(0, 0, tw, th, GLES20.GL_RGBA, GLES20.GL_FLOAT, fb)
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return null
        val out = FloatArray(tw * th)
        for (i in 0 until tw * th) out[i] = fb.get(i * 4)
        return out
    }

    private fun worst(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return Float.MAX_VALUE
        var w = 0f
        for (i in a.indices) { val d = abs(a[i] - b[i]); if (d > w || d.isNaN()) w = if (d.isNaN()) Float.MAX_VALUE else d }
        return w
    }

    private fun selfTest(): Boolean {
        val e1 = PvPen(); val e2 = PvPen()
        try {
            // 1) pen melengkung (sisi lurus + kurva), kisi kecil
            val nodes = listOf(PenNode(-.2, -.1, -.05, .1, .05, -.1), PenNode(.2, -.15), PenNode(.25, .2, .1, 0.0, -.1, 0.0), PenNode(-.15, .2))
            val k1 = SdfKey(0, nodes, 48, 32, 0f, 0f)
            if (!renderPen(e1, k1)) return false
            val g1 = readBack(e1.tex, 48, 32) ?: return false
            val d1 = worst(g1, buildPenSdf(nodes, 48, 32))
            // 2) tumpukan: elips (add, feather) lalu persegi (sub, inversi, opasitas)
            val m1 = MaskNow("ellipse", 0f, 0f, .6f, .5f, 15f, 0f, .2f, false, 5, .4f, emptyList())
            val m2 = MaskNow("rect", .1f, 0f, .3f, .3f, 0f, .2f, 0f, true, 5, .4f, emptyList())
            val st = listOf(Triple(m1, "add", 1f), Triple(m2, "sub", .8f))
            val k2 = SdfKey(1, st, 64, 36, 800f, 450f)
            if (!renderCov(e2, k2)) return false
            val g2 = readBack(e2.tex, 64, 36) ?: return false
            val d2 = worst(g2, buildCoverage(st, 64, 36, 800f, 450f))
            // 3) tumpukan lebih panjang dari satu pass (jalur tekstur perantara)
            val long = List(BATCH + 2) { st[it % 2] }
            val k3 = SdfKey(1, long, 64, 36, 800f, 450f)
            if (!renderCov(e2, k3)) return false
            val g3 = readBack(e2.tex, 64, 36) ?: return false
            val d3 = worst(g3, buildCoverage(long, 64, 36, 800f, 450f))
            val pass = d1 < 0.25f && d2 < 0.02f && d3 < 0.02f
            times.fill(0L)
            Diag.log("self-test mask GPU: selisih sdf=$d1 cakupan=$d2 panjang=$d3 -> " + (if (pass) "lolos" else "GAGAL"))
            return pass
        } finally {
            for (e in listOf(e1, e2)) if (e.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(e.tex), 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
    }

    fun release() {
        ok = false
        if (progSdf != 0) { GLES20.glDeleteProgram(progSdf); progSdf = 0 }
        if (progCov != 0) { GLES20.glDeleteProgram(progCov); progCov = 0 }
        if (fbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0); fbo = 0 }
        if (ptsTex != 0) { GLES20.glDeleteTextures(RING, ptsRing, 0); ptsTex = 0 }
        if (scratch[0] != 0) { GLES20.glDeleteTextures(2, scratch, 0); scratch[0] = 0; scratch[1] = 0 }
        scW = 0; scH = 0
    }

    companion object {
        const val MAX_PTS = 2048
        private const val RING = 8
        /** mask per pass; sama dengan ukuran array di COV_FS */
        private const val BATCH = 8

        private const val SDF_FS = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D uPts;
uniform int uM;
out vec4 oColor;
void main() {
    vec2 p = gl_FragCoord.xy;
    float best = 3600.0;
    int wn = 0;
    vec2 a = texelFetch(uPts, ivec2(0, 0), 0).xy;
    for (int s = 0; s < uM; s++) {
        int s1 = (s + 1 == uM) ? 0 : s + 1;
        vec2 b = texelFetch(uPts, ivec2(s1, 0), 0).xy;
        vec2 e = b - a;
        vec2 w = p - a;
        float l2 = dot(e, e);
        float t = l2 > 1e-9 ? dot(w, e) / l2 : 0.0;
        t = clamp(t, 0.0, 1.0);
        vec2 d = w - e * t;
        best = min(best, dot(d, d));
        if ((a.y <= p.y) != (b.y <= p.y)) {
            float xi = a.x + (p.y - a.y) / (b.y - a.y) * e.x;
            if (xi > p.x) wn += (b.y > a.y) ? 1 : -1;
        }
        a = b;
    }
    float dist = sqrt(best);
    float v = (wn != 0) ? -dist : dist;
    oColor = vec4(clamp(v, -60.0, 60.0), 0.0, 0.0, 1.0);
}
"""

        private const val COV_FS = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D uPts;     // baris k = titik mask ke-k
uniform sampler2D uPrev;
uniform int uN;
uniform vec4 uA[8];         // jumlah titik, lunak, inversi, opasitas
uniform int uOp[8];
uniform vec2 uScale;
uniform vec2 uOrg;
uniform float uInit;
uniform int uFirst;
out vec4 oColor;
void main() {
    vec2 p = gl_FragCoord.xy * uScale + uOrg;
    float acc = (uFirst == 1) ? uInit : texelFetch(uPrev, ivec2(gl_FragCoord.xy), 0).r;
    for (int k = 0; k < uN; k++) {
        int m = int(uA[k].x);
        float best = 1.0e30;
        bool inside = false;
        if (m > 0) {
            vec2 a = texelFetch(uPts, ivec2(0, k), 0).xy;
            for (int s = 0; s < m; s++) {
                int s1 = (s + 1 == m) ? 0 : s + 1;
                vec2 b = texelFetch(uPts, ivec2(s1, k), 0).xy;
                vec2 e = b - a;
                vec2 w = p - a;
                float t = clamp(dot(w, e) / max(dot(e, e), 1.0e-6), 0.0, 1.0);
                vec2 d = w - e * t;
                best = min(best, dot(d, d));
                if ((a.y > p.y) != (b.y > p.y) && p.x < a.x + e.x * (p.y - a.y) / e.y) inside = !inside;
                a = b;
            }
        }
        float dist = sqrt(best);
        float v = clamp(0.5 - (inside ? -dist : dist) / uA[k].y, 0.0, 1.0);
        if (uA[k].z > 0.5) v = 1.0 - v;
        v *= uA[k].w;
        if (uOp[k] == 1) acc = acc * (1.0 - v);
        else if (uOp[k] == 2) acc = acc * v;
        else acc = acc + v - acc * v;
    }
    oColor = vec4(acc, 0.0, 0.0, 1.0);
}
"""
    }
}
