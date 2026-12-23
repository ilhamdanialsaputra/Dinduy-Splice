package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.opengl.GLES20
import android.opengl.GLES30
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** waktu CPU di panggilan GL raster shape kaya, dibaca BenchLog */
@Volatile internal var richGlNs = 0L
@Volatile internal var richRespec = 0
private const val RICH_RING = 32

/**
 * Raster shape KAYA di GPU: banyak fill (solid / gradien linear / radial, dengan titik warna dan opacity), banyak stroke (isi solid / gradien, lebar, cap
 * butt / bulat / persegi, join miter / bevel / bulat dengan batas miter, putus-putus), jalur titik vektor TERBUKA maupun tertutup (kurva Bezier diratakan
 * ke poligon rapat). Hasilnya tekstur RGBA8 premultiplied yang sama dengan jalur Skia (Bitmap -> texImage2D), jadi kode penggambaran layer sesudahnya
 * tidak berubah. Melengkapi [GlVec] (shape polos): yang ini menangani gaya kaya yang dulu selalu jatuh ke Skia di CPU tiap frame saat beranimasi.
 *
 * Satu pass per shape; fragment shader menelusuri segmen (jarak bertanda + winding nonzero untuk fill, primitif badan / sambungan / cap untuk stroke).
 * Raster dibagi PITA baris: tiap pita hanya menelusuri segmen yang berada dalam jangkauan barisnya (daftar indeks dibangun di CPU, satu draw call per
 * pita ber-scissor), jadi biaya ~ piksel x (segmen per pita), bukan piksel x seluruh segmen: shape besar dengan ratusan segmen tetap murah. Perkiraan
 * biaya dihitung persis dari pita itu dan dipakai sebagai gerbang (render(maxCost)): terlalu mahal -> Skia.
 *
 * Aman: [feat] (bitmask RF_*) baru berisi bit setelah self-test per kelompok fitur membandingkan GPU dengan Skia; kelompok yang gagal tidak dipakai,
 * dan shape yang membutuhkannya tetap lewat Skia. Dipanggil di AWAL frame (GlCompositor.prepareShapes) agar tidak memecah render pass adegan.
 */
internal class GlVecRich(private val quad: GlQuad) {
    /** bitmask RF_* fitur yang terbukti cocok dengan Skia (0 = jalur ini mati) */
    var feat = 0; private set
    /** true bila render dengan offset (atlas) identik dengan render di (0, 0) */
    var originOk = false; private set

    private var prog = 0; private var fbo = 0; private var ptsTex = 0
    private val loc = IntArray(NAMES.size)
    private val ptsBuf = java.nio.ByteBuffer.allocateDirect(MAX_PTS * 4 * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
    private val cum = FloatArray(MAX_PTS)
    // pita baris: daftar indeks segmen per pita (texture R32F 4096 x 16)
    private var idxTex = 0
    private val ptsRing = IntArray(RICH_RING); private val idxRing = IntArray(RICH_RING)
    private val idxBuf = java.nio.ByteBuffer.allocateDirect(MAX_IDX * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
    private val idxArr = IntArray(MAX_IDX)
    private val bandCnt = IntArray(MAX_BANDS); private val bandOff = IntArray(MAX_BANDS + 1); private val bandPtr = IntArray(MAX_BANDS)
    private var nB = 1; private var bandH = 1; private var idxTotal = 0
    private val fh = FloatArray(16); private val fg = FloatArray(16)
    private val sa = FloatArray(16); private val sb = FloatArray(16); private val sh = FloatArray(16); private val sg = FloatArray(16)
    private val stopC = FloatArray(RICH_MAX_STOPS_TOTAL * 4); private val stopP = FloatArray(RICH_MAX_STOPS_TOTAL)

    /** Dipanggil sekali dengan konteks EGL current. Tidak pernah melempar. */
    fun init() {
        feat = try { if (setup()) selfTest() else 0 } catch (t: Throwable) { Diag.warn("shape kaya GPU tidak tersedia", t); 0 }
        if (feat == 0) release()
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        Diag.log("shape kaya GPU: " + (if (feat != 0) "aktif fitur=$feat (1 dasar, 2 gradien, 4 jalur terbuka, 8 dash)" else "mati, memakai jalur Skia"))
    }

    private fun setup(): Boolean {
        val vs = glShader(GLES20.GL_VERTEX_SHADER, FX_VS)
        val fs = try { glShader(GLES20.GL_FRAGMENT_SHADER, RICH_FS) } catch (t: Throwable) { GLES20.glDeleteShader(vs); throw t }
        prog = GLES20.glCreateProgram(); GLES20.glAttachShader(prog, vs); GLES20.glAttachShader(prog, fs); GLES20.glLinkProgram(prog)
        val st = IntArray(1); GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, st, 0)
        GLES20.glDeleteShader(vs); GLES20.glDeleteShader(fs)
        if (st[0] == 0) { val log = GLES20.glGetProgramInfoLog(prog); GLES20.glDeleteProgram(prog); prog = 0; throw IllegalStateException("link shape kaya: $log") }
        for (i in NAMES.indices) loc[i] = GLES20.glGetUniformLocation(prog, NAMES[i])
        val ids = IntArray(1)
        for (r in 0 until RICH_RING) {
            GLES20.glGenTextures(1, ids, 0); ptsTex = ids[0]; ptsRing[r] = ids[0]
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_NEAREST, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_NEAREST,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, MAX_PTS, 1, 0, GLES20.GL_RGBA, GLES20.GL_FLOAT, null)
            GLES20.glGenTextures(1, ids, 0); idxTex = ids[0]; idxRing[r] = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, idxTex)
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_NEAREST, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_NEAREST,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
            GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_R32F, IDX_W, MAX_IDX / IDX_W, 0, GLES30.GL_RED, GLES20.GL_FLOAT, null)
        }
        GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
        return GLES20.glGetError() == GLES20.GL_NO_ERROR
    }

    /**
     * Bagi baris raster menjadi pita; pita b memuat indeks tiap segmen (sisi i -> i+1, termasuk sisi penutup) yang rentang y-nya, diperlebar [reach], menyentuh
     * barisnya. Winding fill butuh segmen yang memotong baris piksel (selalu ada di daftar), jarak butuh segmen dalam [reach] (juga). Mengisi bandCnt /
     * bandOff / idxArr / nB / bandH / idxTotal. false = tidak muat (jarang).
     */
    private fun planBands(d: RichDraw, th: Int, reach: Float): Boolean {
        val m = d.m
        var bands = (th / BAND_ROWS).coerceIn(1, MAX_BANDS)
        while (true) {
            val bh = (th + bands - 1) / bands
            java.util.Arrays.fill(bandCnt, 0, bands, 0)
            for (i in 0 until m) {
                val j = if (i + 1 == m) 0 else i + 1
                val ya = d.pts[2 * i + 1]; val yb = d.pts[2 * j + 1]
                val b0 = max(0, floor((min(ya, yb) - reach) / bh).toInt()); val b1 = min(bands - 1, floor((max(ya, yb) + reach) / bh).toInt())
                for (b in b0..b1) bandCnt[b]++
            }
            var tot = 0
            for (b in 0 until bands) { bandOff[b] = tot; tot += bandCnt[b] }
            bandOff[bands] = tot
            if (tot <= MAX_IDX) {
                nB = bands; bandH = bh; idxTotal = tot
                for (b in 0 until bands) bandPtr[b] = bandOff[b]
                for (i in 0 until m) {
                    val j = if (i + 1 == m) 0 else i + 1
                    val ya = d.pts[2 * i + 1]; val yb = d.pts[2 * j + 1]
                    val b0 = max(0, floor((min(ya, yb) - reach) / bh).toInt()); val b1 = min(bands - 1, floor((max(ya, yb) + reach) / bh).toInt())
                    for (b in b0..b1) idxArr[bandPtr[b]++] = i
                }
                return true
            }
            if (bands == 1) return false
            bands = max(1, bands / 2)
        }
    }

    /**
     * Gambar [d] ke [tex] (RGBA8, tw x th). [respec] = alokasi ulang penyimpanan tekstur. false = gagal / tak berlaku: pemanggil memakai Skia.
     * Mengubah: framebuffer, viewport, blend, scissor, program, unit tekstur 0; pemanggil memulihkannya.
     */
    fun render(tex: Int, tw: Int, th: Int, respec: Boolean, d: RichDraw, maxCost: Long = Long.MAX_VALUE,
               atlas: Boolean = false, ox: Int = 0, oy: Int = 0): Boolean {
        if (feat == 0) return false
        return try { draw(tex, tw, th, respec, d, maxCost, atlas, ox, oy) } catch (t: Throwable) { false }
    }

    private fun packPaint(p: GPaint, hdr: FloatArray, g: FloatArray, idx: Int, base: Int): Int {
        hdr[idx * 4] = p.kind.toFloat(); hdr[idx * 4 + 1] = p.op; hdr[idx * 4 + 2] = p.n.toFloat(); hdr[idx * 4 + 3] = base.toFloat()
        g[idx * 4] = p.g0; g[idx * 4 + 1] = p.g1; g[idx * 4 + 2] = p.g2; g[idx * 4 + 3] = p.g3
        for (k in 0 until p.n) { System.arraycopy(p.col, k * 4, stopC, (base + k) * 4, 4); stopP[base + k] = p.pos[k] }
        return base + p.n
    }

    private var fboChecked = false
    // tekstur data bergiliran: menimpa tekstur yang masih dipakai draw sebelumnya memaksa driver menyalin / menunggu
    private var ringAt = 0
    private fun draw(tex: Int, tw: Int, th: Int, respec: Boolean, d: RichDraw, maxCost: Long = Long.MAX_VALUE,
                     atlas: Boolean = false, ox: Int = 0, oy: Int = 0): Boolean {
        val m = d.m
        if (m < 2 || m > MAX_PTS || d.nf > RICH_MAX_PAINTS || d.ns > RICH_MAX_PAINTS) return false
        val total = cumLen(d.pts, m, d.closed, cum)
        var base = 0
        for (i in 0 until d.nf) base = packPaint(d.fills[i], fh, fg, i, base)
        for (i in 0 until d.ns) {
            val s = d.strokes[i]
            base = packPaint(s.paint, sh, sg, i, base)
            sa[i * 4] = s.half; sa[i * 4 + 1] = s.cap.toFloat(); sa[i * 4 + 2] = s.join.toFloat(); sa[i * 4 + 3] = s.miter
            sb[i * 4] = s.dash; sb[i * 4 + 1] = s.gap; sb[i * 4 + 2] = s.doff; sb[i * 4 + 3] = s.op
        }
        if (base > RICH_MAX_STOPS_TOTAL) return false
        // jangkauan terjauh dari sebuah segmen yang masih memengaruhi piksel: fill (anti-alias) 2 px, stroke setengah lebar x miter / cap persegi + 2 px
        var reach = 2f
        for (i in 0 until d.ns) { val s = d.strokes[i]; reach = max(reach, s.half * (if (s.join == 0) max(s.miter, 1f) else 1f) + 2f); reach = max(reach, s.half * 1.5f + 2f) }
        if (!planBands(d, th, reach)) return false
        var iters = 0L
        for (b in 0 until nB) { val rows = min(bandH, th - b * bandH); if (rows > 0) iters += rows.toLong() * tw * bandCnt[b] }
        if (iters * (10 + 3 * d.ns + 2 * max(d.nf - 1, 0)) / 10 > maxCost) return false     // terlalu mahal: biarkan Skia (belum menyentuh state GL)
        val glStart = System.nanoTime()
        if (respec) richRespec++
        ringAt = (ringAt + 1) % RICH_RING; ptsTex = ptsRing[ringAt]; idxTex = idxRing[ringAt]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (!atlas) {   // mode atlas: FBO atlas sudah diikat dan kotaknya sudah dikosongkan pemanggil
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            if (respec) GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
            // cek kelengkapan FBO cukup sekali: bisa membuat CPU menunggu GPU, dan shape beranimasi respec tiap frame
            if (respec && !fboChecked) { if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) return false; fboChecked = true }
        }
        ptsBuf.clear()
        for (i in 0 until m) { ptsBuf.put(d.pts[2 * i]); ptsBuf.put(d.pts[2 * i + 1]); ptsBuf.put(cum[i]); ptsBuf.put(0f) }
        ptsBuf.flip()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ptsTex)
        GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, m, 1, GLES20.GL_RGBA, GLES20.GL_FLOAT, ptsBuf)
        // daftar indeks segmen per pita -> unit 1
        val rowsIdx = (idxTotal + IDX_W - 1) / IDX_W
        idxBuf.clear()
        for (k in 0 until idxTotal) idxBuf.put(idxArr[k].toFloat())
        for (k in idxTotal until rowsIdx * IDX_W) idxBuf.put(0f)
        idxBuf.flip()
        if (rowsIdx > 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, idxTex)
            GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, IDX_W, rowsIdx, GLES30.GL_RED, GLES20.GL_FLOAT, idxBuf)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        }
        GLES20.glViewport(ox, oy, tw, th)
        GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        if (!atlas) { GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT) }     // pita tanpa segmen = di luar bentuk = transparan
        GLES20.glUseProgram(prog)
        GLES20.glUniform1i(loc[U_IDX], 1)
        GLES20.glUniform1i(loc[U_PTS], 0); GLES20.glUniform1i(loc[U_M], m); GLES20.glUniform1i(loc[U_CLOSED], if (d.closed) 1 else 0)
        GLES20.glUniform1f(loc[U_TOTAL], total)
        GLES20.glUniform2f(loc[U_ORIGIN], ox.toFloat(), oy.toFloat())
        GLES20.glUniform1i(loc[U_NF], d.nf); GLES20.glUniform1i(loc[U_NS], d.ns)
        if (d.nf > 0) { GLES20.glUniform4fv(loc[U_FH], d.nf, fh, 0); GLES20.glUniform4fv(loc[U_FG], d.nf, fg, 0) }
        if (d.ns > 0) {
            GLES20.glUniform1iv(loc[U_ABOVE], d.ns, d.above, 0)
            GLES20.glUniform4fv(loc[U_SA], d.ns, sa, 0); GLES20.glUniform4fv(loc[U_SB], d.ns, sb, 0)
            GLES20.glUniform4fv(loc[U_SH], d.ns, sh, 0); GLES20.glUniform4fv(loc[U_SG], d.ns, sg, 0)
        }
        if (base > 0) { GLES20.glUniform4fv(loc[U_STOPC], base, stopC, 0); GLES20.glUniform1fv(loc[U_STOPP], base, stopP, 0) }
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        for (b in 0 until nB) {
            val y0 = b * bandH; val rows = min(bandH, th - y0)
            if (rows <= 0) break
            if (bandCnt[b] == 0) continue
            GLES20.glScissor(ox, oy + y0, tw, rows)
            GLES20.glUniform1i(loc[U_OFF], bandOff[b]); GLES20.glUniform1i(loc[U_CNT], bandCnt[b])
            quad.draw()
        }
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        richGlNs += System.nanoTime() - glStart
        return true
    }

    // ---------------- self-test ----------------

    private fun argb(g: GPaint, i: Int): Int =
        ((g.col[i * 4 + 3] * 255f).roundToInt() shl 24) or ((g.col[i * 4] * 255f).roundToInt() shl 16) or ((g.col[i * 4 + 1] * 255f).roundToInt() shl 8) or (g.col[i * 4 + 2] * 255f).roundToInt()

    /** Sama dengan paintFill (RichText.kt): cat solid / gradien, alpha = a * op. */
    private fun applyPaint(p: Paint, g: GPaint, a: Float) {
        if (g.kind != 0) {
            val cols = IntArray(g.n) { argb(g, it) }; val pos = FloatArray(g.n) { g.pos[it] }
            p.shader = if (g.kind == 1) LinearGradient(g.g0, g.g1, g.g2, g.g3, cols, pos, Shader.TileMode.CLAMP)
            else RadialGradient(g.g0, g.g1, g.g2, cols, pos, Shader.TileMode.CLAMP)
            p.color = Color.BLACK; p.alpha = (255f * a * g.op).roundToInt().coerceIn(0, 255)
        } else {
            p.shader = null; val col = argb(g, 0); p.color = col; p.alpha = (Color.alpha(col) * a * g.op).roundToInt().coerceIn(0, 255)
        }
    }

    private fun skiaRef(n: Int, path: Path, d: RichDraw): ByteArray {
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        try {
            val cv = Canvas(bmp)
            for (i in 0 until d.nf) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG); p.style = Paint.Style.FILL; applyPaint(p, d.fills[i], 1f); cv.drawPath(path, p)
            }
            for (i in 0 until d.ns) {
                val s = d.strokes[i]
                val p = Paint(Paint.ANTI_ALIAS_FLAG); p.style = Paint.Style.STROKE; p.strokeWidth = s.half * 2f
                p.strokeCap = when (s.cap) { 0 -> Paint.Cap.BUTT; 2 -> Paint.Cap.SQUARE; else -> Paint.Cap.ROUND }
                p.strokeJoin = when (s.join) { 0 -> Paint.Join.MITER; 2 -> Paint.Join.BEVEL; else -> Paint.Join.ROUND }
                p.strokeMiter = s.miter
                p.pathEffect = if (s.dash > 0f) DashPathEffect(floatArrayOf(s.dash, max(s.gap, .01f)), s.doff) else null
                applyPaint(p, s.paint, s.op); cv.drawPath(path, p)
            }
            val bb = java.nio.ByteBuffer.allocate(n * n * 4); bmp.copyPixelsToBuffer(bb)
            return bb.array()
        } finally { bmp.recycle() }
    }

    private fun solid(g: GPaint, c: Int, op: Float = 1f) {
        g.kind = 0; g.n = 1; g.op = op; g.pos[0] = 0f
        g.col[0] = ((c shr 16) and 255) / 255f; g.col[1] = ((c shr 8) and 255) / 255f; g.col[2] = (c and 255) / 255f; g.col[3] = ((c ushr 24) and 255) / 255f
    }

    private fun stops(g: GPaint, vararg s: Float) {   // (pos, r, g, b, a) berulang
        g.n = s.size / 5
        for (i in 0 until g.n) { g.pos[i] = s[i * 5]; for (k in 0 until 4) g.col[i * 4 + k] = s[i * 5 + 1 + k] }
    }

    private fun stroke(d: RichDraw, idx: Int, half: Float, cap: Int, join: Int, miter: Float, dash: Float, gap: Float, doff: Float): GStroke {
        val s = d.strokes[idx]; s.half = half; s.cap = cap; s.join = join; s.miter = miter; s.dash = dash; s.gap = gap; s.doff = doff; s.op = 1f
        d.ns = max(d.ns, idx + 1); return s
    }

    /** Satu kasus uji: poligon dari [path] (tepat, atau diratakan), gambar GPU vs Skia; lolos bila selisih rata-rata < meanLim dan maks < maxLim. */
    private fun check(n: Int, tex: Int, path: Path, d: RichDraw, meanLim: Double, maxLim: Int, name: String, badLim: Double = 1.0): Boolean {
        val c = approxContour(path, .05f) ?: return false
        d.pts = c.pts; d.m = c.pts.size / 2; d.closed = c.closed
        val ref = skiaRef(n, path, d)
        if (!draw(tex, n, n, true, d)) return false
        val rb = java.nio.ByteBuffer.allocateDirect(n * n * 4).order(java.nio.ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rb)
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return false
        var sum = 0L; var mx = 0; var bad = 0
        for (i in 0 until n * n * 4) { val dd = abs((rb.get(i).toInt() and 0xFF) - (ref[i].toInt() and 0xFF)); sum += dd; if (dd > mx) mx = dd; if (dd > 128) bad++ }
        val mean = sum.toDouble() / (n * n * 4)
        val badFrac = bad.toDouble() / (n * n * 4)       // bagian sampel yang beda telak: ujung dash keras bisa selisih 1 piksel penuh (maks 255) tanpa ada yang salah
        val ok = mean < meanLim && mx < maxLim && badFrac < badLim
        Diag.log("self-test shape kaya [$name]: rata2=${String.format("%.2f", mean)} maks=$mx beda>128=${String.format("%.2f", badFrac * 100)}% -> " + (if (ok) "lolos" else "GAGAL"))
        return ok
    }

    /** Render [d] (kasus terakhir yang diuji, ukuran n) di (0, 0) lalu di offset dalam tekstur lebih besar (cara atlas) dan bandingkan. */
    private fun originTest(n: Int, tex: Int, d: RichDraw): Boolean {
        val big = IntArray(1)
        GLES20.glGenTextures(1, big, 0)
        try {
            val a = java.nio.ByteBuffer.allocateDirect(n * n * 4); val b = java.nio.ByteBuffer.allocateDirect(n * n * 4)
            if (!draw(tex, n, n, true, d)) return false
            GLES20.glReadPixels(0, 0, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, a)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, big[0]); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 2 * n, 2 * n, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, big[0], 0)
            GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (!draw(0, n, n, false, d, Long.MAX_VALUE, true, 34, 62)) return false
            GLES20.glReadPixels(34, 62, n, n, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, b)
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return false
            for (i in 0 until n * n * 4) if (abs((a.get(i).toInt() and 0xFF) - (b.get(i).toInt() and 0xFF)) > 2) return false
            return true
        } finally { GLES20.glDeleteTextures(1, big, 0) }
    }

    private fun selfTest(): Int {
        val n = 64
        val tex = IntArray(1); GLES20.glGenTextures(1, tex, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0]); glTexInit(GLES20.GL_TEXTURE_2D)
        try {
            val star = Path()
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) 26.0 else 11.0; val a = -Math.PI / 2 + i * Math.PI / 5
                val x = (32 + r * cos(a)).toFloat(); val y = (32 + r * sin(a)).toFloat()
                if (i == 0) star.moveTo(x, y) else star.lineTo(x, y)
            }
            star.close()
            val square = Path(); square.moveTo(12f, 12f); square.lineTo(52f, 12f); square.lineTo(52f, 52f); square.lineTo(12f, 52f); square.close()
            val circle = Path(); circle.addCircle(32f, 32f, 22f, Path.Direction.CW)
            val curve = Path(); curve.moveTo(8f, 50f); curve.cubicTo(20f, 4f, 44f, 60f, 56f, 12f)
            val d = RichDraw()

            // A: fill solid + stroke miter pada sudut tajam (bintang); B: fill transparan + stroke bevel (persegi)
            d.nf = 1; d.ns = 0; solid(d.fills[0], 0xFF3366CC.toInt())
            solid(stroke(d, 0, 1.5f, 0, 0, 4f, 0f, 0f, 0f).paint, 0xFFFFAA00.toInt())
            val a = check(n, tex[0], star, d, 3.5, 150, "dasar-miter")
            d.nf = 1; d.ns = 0; solid(d.fills[0], 0xCC22AA55.toInt())
            solid(stroke(d, 0, 3f, 0, 2, 4f, 0f, 0f, 0f).paint, 0xFF222222.toInt())
            val b = check(n, tex[0], square, d, 3.5, 150, "dasar-bevel")
            val base = a && b
            originOk = base && originTest(n, tex[0], d)

            // C: gradien linear 3 titik warna (alpha beragam) + isi stroke gradien radial, join bulat
            var grad = false
            if (base) {
                d.nf = 1; d.ns = 0
                val f = d.fills[0]; f.kind = 1; f.op = 1f; f.g0 = 10f; f.g1 = 10f; f.g2 = 54f; f.g3 = 54f
                stops(f, 0f, 1f, 0f, 0f, 1f, .5f, 1f, 1f, 0f, .5f, 1f, 0f, 0f, 1f, 1f)
                val s = stroke(d, 0, 2.5f, 1, 1, 4f, 0f, 0f, 0f).paint
                s.kind = 2; s.op = 1f; s.g0 = 32f; s.g1 = 32f; s.g2 = 30f; s.g3 = 0f
                stops(s, 0f, 1f, 1f, 1f, 1f, 1f, 0f, .5f, 0f, 1f)
                grad = check(n, tex[0], circle, d, 4.0, 170, "gradien")
            }

            // D: jalur terbuka (kurva): fill menutup otomatis, cap persegi lalu cap bulat
            var open = false
            if (base) {
                d.nf = 1; d.ns = 0; solid(d.fills[0], 0x8844AACC.toInt())
                solid(stroke(d, 0, 3f, 2, 1, 4f, 0f, 0f, 0f).paint, 0xFF993300.toInt())
                solid(stroke(d, 1, 1f, 1, 1, 4f, 0f, 0f, 0f).paint, 0xFFFFFFFF.toInt())
                open = check(n, tex[0], curve, d, 4.0, 170, "terbuka-cap")
            }

            // E: dash cap butt pada lingkaran; dash cap bulat pada jalur terbuka
            var dash = false
            if (base) {
                d.nf = 0; d.ns = 0
                solid(stroke(d, 0, 1.5f, 0, 1, 4f, 7f, 5f, 0f).paint, 0xFF0044AA.toInt())
                val e1 = check(n, tex[0], circle, d, 5.0, 256, "dash-butt", 0.02)
                d.nf = 0; d.ns = 0
                solid(stroke(d, 0, 1.5f, 1, 1, 4f, 6f, 6f, 2f).paint, 0xFFAA2200.toInt())
                val e2 = check(n, tex[0], curve, d, 5.0, 256, "dash-bulat", 0.02)
                dash = e1 && e2
            }
            return if (base) RF_BASE or (if (grad) RF_GRAD else 0) or (if (open) RF_OPEN else 0) or (if (dash) RF_DASH else 0) else 0
        } finally {
            GLES20.glDeleteTextures(1, tex, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }
    }

    fun release() {
        feat = 0
        if (prog != 0) { GLES20.glDeleteProgram(prog); prog = 0 }
        if (fbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0); fbo = 0 }
        if (ptsTex != 0) { GLES20.glDeleteTextures(RICH_RING, ptsRing, 0); ptsTex = 0 }
        if (idxTex != 0) { GLES20.glDeleteTextures(RICH_RING, idxRing, 0); idxTex = 0 }
    }

    /** Satu kontur hasil perataan path: titik (x, y berselang-seling), tertutup atau terbuka. */
    class Contour(val pts: FloatArray, val closed: Boolean)

    companion object {
        const val MAX_PTS = 2048
        private const val MAX_IDX = 65536; private const val IDX_W = 4096
        private const val MAX_BANDS = 48; private const val BAND_ROWS = 16

        private const val U_PTS = 0; private const val U_M = 1; private const val U_CLOSED = 2; private const val U_TOTAL = 3
        private const val U_NF = 4; private const val U_FH = 5; private const val U_FG = 6
        private const val U_NS = 7; private const val U_SA = 8; private const val U_SB = 9; private const val U_SH = 10; private const val U_SG = 11
        private const val U_STOPC = 12; private const val U_STOPP = 13; private const val U_IDX = 14; private const val U_OFF = 15; private const val U_CNT = 16; private const val U_ABOVE = 17
        private const val U_ORIGIN = 18
        private val NAMES = arrayOf("uPts", "uM", "uClosed", "uTotal", "uNF", "uFH", "uFG", "uNS", "uSA", "uSB", "uSH", "uSG", "uStopC", "uStopP", "uIdx", "uOff", "uCnt", "uAbove", "uOrigin")

        /**
         * Poligon pendekatan SATU kontur [path] (galat <= [err] satuan path), tertutup atau terbuka, atau null (kontur banyak / terlalu banyak titik).
         * Titik sudut garis lurus dipertahankan persis, kurva dipecah sampai dalam galat.
         */
        fun approxContour(path: Path, err: Float): Contour? {
            val pm = PathMeasure(path, false)
            if (pm.length <= 0f) return null
            val closed = pm.isClosed
            if (pm.nextContour()) return null
            val a = path.approximate(err)            // tiap titik = (fraksi, x, y)
            var m = a.size / 3
            if (closed && m >= 2 && a[m * 3 - 2] == a[1] && a[m * 3 - 1] == a[2]) m--   // titik penutup = titik awal
            if (m < 2 || (closed && m < 3) || m > MAX_PTS) return null
            val out = FloatArray(m * 2)
            for (i in 0 until m) { out[i * 2] = a[i * 3 + 1]; out[i * 2 + 1] = a[i * 3 + 2] }
            return Contour(out, closed)
        }

        private const val RICH_FS = """#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;
uniform sampler2D uPts;
uniform int uM;
uniform int uClosed;
uniform float uTotal;
uniform int uNF;
uniform vec4 uFH[4];
uniform vec4 uFG[4];
uniform int uNS;
uniform int uAbove[4];
uniform vec4 uSA[4];
uniform vec4 uSB[4];
uniform vec4 uSH[4];
uniform vec4 uSG[4];
uniform vec4 uStopC[32];
uniform float uStopP[32];
uniform sampler2D uIdx;
uniform int uOff;
uniform int uCnt;
uniform vec2 uOrigin;
out vec4 oColor;

vec3 P(int i) { return texelFetch(uPts, ivec2(i, 0), 0).xyz; }
int segAt(int q) { int k = uOff + q; return int(texelFetch(uIdx, ivec2(k & 4095, k >> 12), 0).r + 0.5); }
float cross2(vec2 a, vec2 b) { return a.x * b.y - a.y * b.x; }
vec4 premul(vec4 c) { return vec4(c.rgb * c.a, c.a); }

vec4 gradColor(vec4 hdr, vec4 g, vec2 p) {
    int kind = int(hdr.x + 0.5);
    int n = int(hdr.z + 0.5);
    int base = int(hdr.w + 0.5);
    if (kind == 0 || n < 2) return premul(uStopC[base]);
    float t;
    if (kind == 1) {
        vec2 d = g.zw - g.xy;
        t = clamp(dot(p - g.xy, d) / max(dot(d, d), 1.0e-8), 0.0, 1.0);
    } else {
        t = clamp(length(p - g.xy) / max(g.z, 1.0e-6), 0.0, 1.0);
    }
    if (t <= uStopP[base]) return premul(uStopC[base]);
    for (int k = 1; k < n; k++) {
        float p1 = uStopP[base + k];
        if (t <= p1) {
            float p0 = uStopP[base + k - 1];
            float f = (t - p0) / max(p1 - p0, 1.0e-6);
            return premul(mix(uStopC[base + k - 1], uStopC[base + k], f));
        }
    }
    return premul(uStopC[base + n - 1]);
}

float dashSD(float s, float dash, float per, float doff) {
    float ph = mod(s + doff, per);     // fase Skia (DashPathEffect): posisi pola di awal jalur = fase, jadi pola di busur s = (s + fase) mod periode
    return (ph < dash) ? -min(ph, dash - ph) : min(ph - dash, per - ph);
}

float edgeIn(vec2 a, vec2 b, vec2 p, float o) { return o * cross2(b - a, p - a) / max(length(b - a), 1.0e-6); }

float triCov(vec2 p, vec2 a, vec2 b, vec2 c) {
    float o = cross2(b - a, c - a) >= 0.0 ? 1.0 : -1.0;
    return clamp(0.5 + min(edgeIn(a, b, p, o), min(edgeIn(b, c, p, o), edgeIn(c, a, p, o))), 0.0, 1.0);
}

float quadCov(vec2 p, vec2 a, vec2 b, vec2 c, vec2 d) {
    float o = cross2(b - a, c - a) >= 0.0 ? 1.0 : -1.0;
    float m1 = min(edgeIn(a, b, p, o), edgeIn(b, c, p, o));
    float m2 = min(edgeIn(c, d, p, o), edgeIn(d, a, p, o));
    return clamp(0.5 + min(m1, m2), 0.0, 1.0);
}

float joinCov(vec2 p, vec2 v, vec2 u1, vec2 n1, vec2 u2, vec2 n2, float h, int join, float lim) {
    float cr = cross2(u1, u2);
    float dt = dot(u1, u2);
    if (abs(cr) < 1.0e-4 && dt > 0.0) return 0.0;
    if (join == 1) return clamp(h + 0.5 - length(p - v), 0.0, 1.0);
    float sd = (cr > 0.0) ? -1.0 : 1.0;
    vec2 o1 = v + sd * n1 * h;
    vec2 o2 = v + sd * n2 * h;
    float cs2 = (1.0 + dot(n1, n2)) * 0.5;
    if (join == 0 && cs2 > 1.0e-6 && inversesqrt(cs2) <= lim) {
        vec2 m = v + sd * (n1 + n2) / (1.0 + dot(n1, n2)) * h;
        return quadCov(p, v, o1, m, o2);
    }
    return triCov(p, v, o1, o2);
}

float capCov(vec2 p, vec2 e, vec2 outv, float h, int cap) {
    vec2 q = p - e;
    float s = dot(q, outv);
    float d = dot(q, vec2(-outv.y, outv.x));
    if (cap == 1) return clamp(h + 0.5 - length(q), 0.0, 1.0);
    if (cap == 2) return clamp(h + 0.5 - abs(d), 0.0, 1.0) * clamp(s + 0.5, 0.0, 1.0) * clamp(h - s + 0.5, 0.0, 1.0);
    return 0.0;
}

float strokeCov(vec2 p, vec4 sa, vec4 sb) {
    float h = sa.x;
    int cap = int(sa.y + 0.5);
    int join = int(sa.z + 0.5);
    float lim = sa.w;
    float dash = sb.x;
    bool dashed = dash > 0.0;
    float per = dash + max(sb.y, 0.01);
    float doff = sb.z;
    int nseg = (uClosed == 1) ? uM : uM - 1;
    float reach = h * max(lim, 1.0) + 2.0;
    float cov = 0.0;
    for (int q = 0; q < uCnt; q++) {
        int i = segAt(q);
        if (i >= nseg) continue;
        int j = (i + 1 == uM) ? 0 : i + 1;
        vec3 a = P(i);
        vec3 b = P(j);
        vec2 e = b.xy - a.xy;
        float len = length(e);
        if (len < 1.0e-5) continue;
        vec2 lo = min(a.xy, b.xy) - reach;
        vec2 hi = max(a.xy, b.xy) + reach;
        if (p.x < lo.x || p.y < lo.y || p.x > hi.x || p.y > hi.y) continue;
        float cumB = (i + 1 == uM) ? uTotal : b.z;
        vec2 u = e / len;
        vec2 n = vec2(-u.y, u.x);
        vec2 w = p - a.xy;
        float s = dot(w, u);
        float d = dot(w, n);
        float along = clamp(s + 0.5, 0.0, 1.0) * clamp(len - s + 0.5, 0.0, 1.0);
        float body;
        if (!dashed) {
            body = clamp(h + 0.5 - abs(d), 0.0, 1.0) * along;
        } else {
            float ed = dashSD(a.z + clamp(s, 0.0, len), dash, per, doff);
            if (cap == 1) body = clamp(h + 0.5 - length(vec2(d, max(ed, 0.0))), 0.0, 1.0) * along;
            else if (cap == 2) body = clamp(h + 0.5 - abs(d), 0.0, 1.0) * clamp(0.5 - (ed - h), 0.0, 1.0) * along;
            else body = clamp(h + 0.5 - abs(d), 0.0, 1.0) * clamp(0.5 - ed, 0.0, 1.0) * along;
        }
        cov = max(cov, body);
        if (uClosed == 1 || i + 1 < nseg) {
            int k = (j + 1 == uM) ? 0 : j + 1;
            vec2 e2 = P(k).xy - b.xy;
            float len2 = length(e2);
            if (len2 > 1.0e-5) {
                vec2 u2 = e2 / len2;
                float vis = dashed ? clamp(0.5 - dashSD(cumB, dash, per, doff), 0.0, 1.0) : 1.0;
                cov = max(cov, joinCov(p, b.xy, u, n, u2, vec2(-u2.y, u2.x), h, join, lim) * vis);
            }
        }
        if (uClosed == 0) {
            if (i == 0) {
                float vis0 = dashed ? clamp(0.5 - dashSD(0.0, dash, per, doff), 0.0, 1.0) : 1.0;
                cov = max(cov, capCov(p, a.xy, -u, h, cap) * vis0);
            }
            if (i == nseg - 1) {
                float vis1 = dashed ? clamp(0.5 - dashSD(uTotal, dash, per, doff), 0.0, 1.0) : 1.0;
                cov = max(cov, capCov(p, b.xy, u, h, cap) * vis1);
            }
        }
    }
    return cov;
}

void main() {
    vec2 p = gl_FragCoord.xy - uOrigin;
    vec4 col = vec4(0.0);
    float cf = 0.0;
    if (uNF > 0) {
        float best = 1.0e30;
        int wn = 0;
        for (int q = 0; q < uCnt; q++) {
            int s = segAt(q);
            int s1 = (s + 1 == uM) ? 0 : s + 1;
            vec2 a = P(s).xy;
            vec2 b = P(s1).xy;
            vec2 e = b - a;
            vec2 w = p - a;
            float t = clamp(dot(w, e) / max(dot(e, e), 1.0e-6), 0.0, 1.0);
            vec2 d = w - e * t;
            best = min(best, dot(d, d));
            if ((a.y <= p.y) != (b.y <= p.y)) {
                float xi = a.x + (p.y - a.y) / (b.y - a.y) * e.x;
                if (xi > p.x) wn += (b.y > a.y) ? 1 : -1;
            }
        }
        float dist = sqrt(best);
        cf = clamp(0.5 - ((wn != 0) ? -dist : dist), 0.0, 1.0);
    }
    // bawah -> atas: sebelum fill ke-i, gambar stroke yang letaknya tepat di bawah fill itu
    for (int i = 0; i <= uNF; i++) {
        for (int k = 0; k < uNS; k++) {
            if (uNF - uAbove[k] != i) continue;
            float cv = strokeCov(p, uSA[k], uSB[k]);
            vec4 pc = gradColor(uSH[k], uSG[k], p) * (uSH[k].y * uSB[k].w * cv);
            col = pc + col * (1.0 - pc.a);
        }
        if (i < uNF) {
            vec4 pc = gradColor(uFH[i], uFG[i], p) * (uFH[i].y * cf);
            col = pc + col * (1.0 - pc.a);
        }
    }
    oColor = col;
}
"""
    }
}
