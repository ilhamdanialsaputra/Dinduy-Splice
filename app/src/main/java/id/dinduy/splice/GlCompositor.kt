package id.dinduy.splice

import android.graphics.Bitmap
import android.graphics.RectF
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import kotlin.math.*

/* =====================================================================================
 * GlCompositor.kt — kompositor GL SATU-SATUNYA: dipakai PreviewEngine (layar) dan export
 * (Surface encoder). Digambar dengan kode yang sama => hasil identik. Dipanggil dari satu
 * thread yang memegang konteks EGL.
 * ===================================================================================== */

internal interface VideoTex {
    val oes: Boolean
    val tex: Int
    val texM: FloatArray
    val dispW: Int
    val dispH: Int
    val hasFrame: Boolean
}

internal interface CompEnv {
    /** Tekstur video untuk layer ini (sudah di-latch di thread GL), atau null -> placeholder. */
    fun videoFor(l: Layer): VideoTex?
    fun isMissing(l: Layer): Boolean
    fun isMissingPath(path: String): Boolean
    fun addMissing(path: String)
    /** Muat gambar; [done] dipanggil di thread GL (preview: async, export: langsung). */
    fun loadImage(path: String, done: (Bitmap?) -> Unit)
    fun redraw()
}

internal class PvRaster {
    var tex = 0; var tw = 0; var th = 0
    var l = 0f; var t = 0f; var r = 0f; var b = 0f
    var bw = 0f; var bh = 0f
    var bmp: Bitmap? = null
    val sig = DoubleArray(10); var sigA: String? = null; var sigB: String? = null
    var used = 0L; var valid = false
}

internal class PvImg { var tex = 0; var w = 0; var h = 0; var state = 0 }

/** SDF jalur pen (tekstur R16F) untuk satu klip */
internal class PvPen { var tex = 0; var sig = 0; var tw = 0; var th = 0 }


internal class GlCompositor(private val env: CompEnv) {
    private lateinit var pOes: GlProg
    private lateinit var p2d: GlProg
    private lateinit var quad: GlQuad
    private lateinit var mesh: GlMesh
    private val pens = HashMap<String, PvPen>()
    /** buffer native untuk unggah SDF / cakupan mask (dipakai ulang antar rebuild) */
    private var penBuf: java.nio.FloatBuffer? = null
    /** mode edit preview: id klip yang digambar dengan 'hantu' (versi tanpa mask, samar) di belakangnya, dan latar kotak-kotak untuk melihat transparansi */
    @Volatile var ghostId: String? = null
    @Volatile var checker = false
    /** zoom / geser tampilan sedang dipegang jari: raster yang sudah ada dipakai ulang (hanya diperhalus saat jari lepas), supaya tidak ada lonjakan CPU per langkah skala */
    @Volatile var viewBusy = false
    private var patOn = false
    private var white = 0
    private var curProg: GlProg? = null
    private val painter = Painter()
    private val freeTex = ArrayList<Int>()
    private val rasters = HashMap<String, PvRaster>()
    private val imgs = HashMap<String, PvImg>()
    private val mvp = FloatArray(16)
    private val sigTmp = DoubleArray(10)
    private val cropTmp = FloatArray(5)
    private val zCmp = Comparator<Layer> { a, b -> a.z.compareTo(b.z) }
    private var frameNo = 0L
    private var vw = 0; private var vh = 0
    private var curSt = GlStage(1f, 0f, 0f, 1000f, 1000f)
    private var ready = false
    /** pre-komposisi efek tingkat group: satu FBO per kedalaman group (dibuat hanya saat dibutuhkan) */
    private class Fbo { var fbo = 0; var tex = 0; var w = 0; var h = 0 }
    private val fbos = ArrayList<Fbo>()
    private var curFbo = 0
    private val fxM = FloatArray(16)
    private var effects: GlEffects? = null
    /** blend mode (Blend.kt): null bila shader gagal dikompilasi -> layer ber-blend digambar sebagai Normal */
    private var blender: GlBlend? = null
    /** kotak kanvas dalam piksel GL (x, y, lebar, tinggi) untuk scissor dan batas sampel efek */
    private val sc = IntArray(4)
    private val fxClip = Clip("fx", "media", "fx", 0.0, 1.0)
    private val fp = object : FrameProvider {
        override fun frame(l: Layer): Bitmap? = null
        override fun missing(l: Layer): Boolean = env.isMissing(l)
    }

    /** Harus dipanggil dengan konteks EGL sudah current. */
    fun init() {
        pOes = GlProg(true); p2d = GlProg(false); quad = GlQuad(); mesh = GlMesh()
        white = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, white)
        val bb = java.nio.ByteBuffer.allocateDirect(4); bb.put(byteArrayOf(-1, -1, -1, -1)); bb.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bb)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA); GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        // shader efek gagal dikompilasi -> kompositor tetap jalan, hanya tanpa efek
        effects = runCatching { GlEffects(quad) }.onFailure { Diag.warn("shader efek gagal", it) }.getOrNull()
        blender = runCatching { GlBlend(quad) }.onFailure { Diag.warn("shader blend gagal", it) }.getOrNull()
        curProg = null; ready = true
    }

    fun release() {
        runCatching { maskPool?.shutdownNow() }; maskPool = null
        if (!ready) return
        runCatching { clearCaches() }
        runCatching { releaseFbos() }
        runCatching { effects?.release() }; effects = null
        runCatching { blender?.release() }; blender = null
        runCatching { pOes.delete(); p2d.delete(); quad.delete(); mesh.delete() }
        freeTex.clear(); ready = false
    }

    fun resetState() { shN = 0; shFrame = -1L; prebuilt.clear(); rasters.clear(); imgs.clear(); pens.clear(); freeTex.clear(); fbos.clear(); effects = null; blender = null; curFbo = 0; curProg = null }

    /**
     * Gambar satu frame ke framebuffer yang sedang current (viewport vw x vh), tanpa swap.
     * Persis urutan lama PreviewEngine.drawFrame: clear transparan, scissor ke area kanvas, isi bg, layer terurut z.
     */
    fun render(p: Project, layers: List<Layer>, st: GlStage, vw: Int, vh: Int) {
        if (!ready) return
        frameNo++
        this.vw = vw; this.vh = vh; curSt = st
        curProg = null
        run { val b = IntArray(1); GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, b, 0); curFbo = b[0] }
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat(); val k = st.k
        val hw = (if (st.raw) st.aw else min(st.aw, W)) / 2f * k; val hh = (if (st.raw) st.ah else min(st.ah, H)) / 2f * k
        val x0 = floor(st.cx - hw).toInt().coerceIn(0, vw); val x1 = ceil(st.cx + hw).toInt().coerceIn(0, vw)
        val y0 = floor(st.cy - hh).toInt().coerceIn(0, vh); val y1 = ceil(st.cy + hh).toInt().coerceIn(0, vh)
        if (x1 > x0 && y1 > y0) {
            sc[0] = x0; sc[1] = vh - y1; sc[2] = x1 - x0; sc[3] = y1 - y0
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
            val bg = p.canvas.bg
            val ba = ((bg ushr 24) and 0xFF) / 255f
            GLES20.glClearColor(((bg shr 16) and 0xFF) / 255f * ba, ((bg shr 8) and 0xFF) / 255f * ba, (bg and 0xFF) / 255f * ba, ba)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            if (checker) {
                patOn = true
                val dl = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
                setMvp(dl, st)
                issue(p2d, false, white, GL_ID4, -W / 2, -H / 2, W / 2, H / 2, 1f, 1f, 1f, 1f, W / 2, H / 2, dl, W, H)
                patOn = false
            }
            val ordered = if (layers.size > 1) layers.sortedWith(zCmp) else layers
            prewarmMasks(ordered, W, H)
            drawSeq(ordered, 0, W, H, st)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }
    }

    fun prune(p: Project) = pruneRasters(p)

    private fun releaseFbos() {
        for (f in fbos) {
            if (f.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(f.fbo), 0)
            if (f.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(f.tex), 0)
        }
        fbos.clear()
    }

    private fun bindFbo(id: Int) { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, id); curFbo = id }

    /** FBO untuk kedalaman group `depth`, seukuran viewport. null bila gagal -> pemanggil memakai jalur datar (tanpa efek group). */
    private fun fboFor(depth: Int): Fbo? {
        if (depth >= 6) return null
        while (fbos.size <= depth) fbos.add(Fbo())
        val f = fbos[depth]
        if (f.fbo != 0 && f.w == vw && f.h == vh) return f
        return try {
            val ids = IntArray(1)
            if (f.tex == 0) { GLES20.glGenTextures(1, ids, 0); f.tex = ids[0] }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, f.tex); glTexInit(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, vw, vh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            if (f.fbo == 0) { GLES20.glGenFramebuffers(1, ids, 0); f.fbo = ids[0] }
            val keep = curFbo
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, f.fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, f.tex, 0)
            val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, keep)
            if (ok) { f.w = vw; f.h = vh; f } else null
        } catch (e: Throwable) { null }
    }

    /** Gambar layer terurut z. Layer yang punya efek group di kedalaman `depth` dikelompokkan (anak group berdempetan) dan dirender sebagai SATU objek. */
    private fun drawSeq(ls: List<Layer>, depth: Int, W: Float, H: Float, st: GlStage) {
        var i = 0
        while (i < ls.size) {
            val l = ls[i]
            if (l.gfx.size <= depth) { drawLayer(l, W, H, st); i++; continue }
            val gid = l.gfx[depth].id; var j = i + 1
            while (j < ls.size && ls[j].gfx.size > depth && ls[j].gfx[depth].id == gid) j++
            drawGroup(ls.subList(i, j), l.gfx[depth], depth, W, H, st)
            i = j
        }
    }

    private fun drawGroup(run: List<Layer>, fx: GroupFx, depth: Int, W: Float, H: Float, st: GlStage) {
        val f = fboFor(depth)
        if (f == null) { drawSeq(run, depth + 1, W, H, st); return }
        val parent = curFbo
        bindFbo(f.fbo)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        drawSeq(run, depth + 1, W, H, st)
        bindFbo(parent)
        val tex = applyEffects(f.tex, fx.efx, st)
        // komposit tekstur group ke kotak kanvas (efek group: geser/skala/putar/clip/opacity berlaku pada SELURUH isi)
        val ly = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, fx.dx, fx.dy, fx.dr, fx.sm, fx.clip, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        if (fx.bm != BM_NORMAL && blender != null) {
            // hasil group sudah utuh di `tex`; bila bertransformasi (transisi), gambar dulu ke buffer kosong, baru di-blend
            var t = tex
            val moved = fx.dx != 0.0 || fx.dy != 0.0 || fx.dr != 0.0 || fx.sm != 1.0 || fx.clip != null
            var ready = true
            if (moved) {
                val sc2 = blender?.scratch(vw, vh)
                if (sc2 == null) ready = false
                else {
                    val keep = curFbo
                    bindFbo(sc2.first)
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
                    composite(tex, ly, 1.0, W, H, st)
                    bindFbo(keep)
                    t = sc2.second
                }
            }
            if (ready && blendTo(t, fx.bm, fx.o)) return
        }
        composite(tex, ly, fx.o, W, H, st)
    }

    /**
     * Blend [tex] (premultiplied, seukuran viewport) dengan isi framebuffer aktif memakai [mode], lalu pulihkan state GL.
     * false bila gagal (belum ada yang digambar): pemanggil menempel biasa.
     */
    private fun blendTo(tex: Int, mode: Int, o: Double): Boolean {
        val b = blender ?: return false
        val ok = b.apply(tex, curFbo, vw, vh, mode, o.coerceIn(0.0, 1.0).toFloat(), sc)
        bindFbo(curFbo)
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        curProg = null
        return ok
    }

    /** Tempel tekstur seukuran viewport (isi kotak kanvas) ke framebuffer aktif. */
    private fun composite(tex: Int, ly: Layer, o: Double, W: Float, H: Float, st: GlStage) {
        val k = st.k
        val sx0 = st.cx - W / 2f * k; val sx1 = st.cx + W / 2f * k; val sy0 = st.cy - H / 2f * k; val sy1 = st.cy + H / 2f * k
        java.util.Arrays.fill(fxM, 0f)
        fxM[0] = (sx1 - sx0) / vw; fxM[12] = sx0 / vw
        fxM[5] = (sy1 - sy0) / vh; fxM[13] = 1f - sy1 / vh
        fxM[10] = 1f; fxM[15] = 1f
        setMvp(ly, st)
        issue(p2d, false, tex, fxM, -W / 2, -H / 2, W / 2, H / 2, 1f, 1f, 1f, o.coerceIn(0.0, 1.0).toFloat(), W / 2, H / 2, ly, W, H)
    }

    /** Jalankan tumpukan efek, lalu pulihkan state GL. Framebuffer tujuan = [curFbo]. */
    private fun applyEffects(src: Int, passes: List<FxPass>?, st: GlStage): Int {
        val fxr = effects
        if (passes == null || fxr == null) return src
        val bounds = floatArrayOf((sc[0] + .5f) / vw, (sc[1] + .5f) / vh, (sc[0] + sc[2] - .5f) / vw, (sc[1] + sc[3] - .5f) / vh)
        val out = fxr.apply(src, vw, vh, bounds, passes, st.k, sc)
        bindFbo(curFbo)
        GLES20.glViewport(0, 0, vw, vh)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST); GLES20.glScissor(sc[0], sc[1], sc[2], sc[3])
        curProg = null
        return out
    }

    /** Layer ber-efek: gambar dulu ke tangkapan (opacity 1), olah, baru tempel dengan opacity layer. */
    private fun drawWithEffects(l: Layer, W: Float, H: Float, st: GlStage) {
        val bm = if (blender != null) l.bm else BM_NORMAL
        val cap = if (l.efx != null) effects?.capture(vw, vh) else if (bm != BM_NORMAL) blender?.capture(vw, vh) else null
        if (cap == null) { drawLayer0(l, W, H, st); return }
        val parent = curFbo
        bindFbo(cap.first)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        val o = l.o
        try { l.o = 1.0; drawLayer0(l, W, H, st) } finally { l.o = o; bindFbo(parent) }
        val tex = applyEffects(cap.second, l.efx, st)
        // layer ber-blend: hasil (sudah ber-efek) di-blend dengan isi di bawahnya; gagal -> ditempel Normal
        if (bm != BM_NORMAL && blendTo(tex, bm, o)) return
        val ly = Layer(fxClip, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        composite(tex, ly, o, W, H, st)
    }


    fun clearCaches() {
        shN = 0; shFrame = -1L; prebuilt.clear()
        for (r in rasters.values) { r.bmp?.recycle(); r.bmp = null; r.valid = false; if (r.tex != 0) { GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 } }
        rasters.clear()
        for (pn in pens.values) { if (pn.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(pn.tex), 0) }
        pens.clear()
        for (g in imgs.values) { if (g.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(g.tex), 0) }
        imgs.clear()
    }

    fun newTex2d(): Int {
        if (freeTex.isNotEmpty()) return freeTex.removeAt(freeTex.size - 1)
        val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0]); glTexInit(GLES20.GL_TEXTURE_2D)
        return ids[0]
    }


    private fun useProg(p: GlProg) {
        if (curProg !== p) { GLES20.glUseProgram(p.id); GLES20.glUniform1i(p.tex, 0); GLES20.glUniform1i(p.maskTex, 1); curProg = p }
    }


    private fun setMvp(l: Layer, st: GlStage) {
        val m = l.drawLin(); val k = st.k
        val tx = st.cx + (l.x + l.dx).toFloat() * k; val ty = st.cy + (l.y + l.dy).toFloat() * k
        java.util.Arrays.fill(mvp, 0f)
        // kolom 0 = bayangan sumbu u (a, b), kolom 1 = bayangan sumbu v (c, d); y layar menghadap ke bawah
        mvp[0] = (2.0 * m[0] * k / vw).toFloat(); mvp[1] = (-2.0 * m[1] * k / vh).toFloat()
        mvp[4] = (2.0 * m[2] * k / vw).toFloat(); mvp[5] = (-2.0 * m[3] * k / vh).toFloat()
        mvp[10] = 1f; mvp[12] = 2f * tx / vw - 1f; mvp[13] = 1f - 2f * ty / vh; mvp[15] = 1f
    }

    private fun drawLayer(l: Layer, W: Float, H: Float, st: GlStage) {
        // opacity ~0 + blend Normal = tidak ada piksel yang berubah: lewati seluruh pekerjaan GPU (efek, mask, FBO). Hasil sama persis.
        // Sumber video tetap diminta supaya decoder tetap hangat (fade-in tidak menunggu spin-up).
        if (l.o < 1e-4 && l.bm == BM_NORMAL && l.c.id != ghostId) {
            val m0 = l.c.m
            if (l.c.type == "media" && m0 != null && m0.kind == "video" && m0.path != null && !env.isMissingPath(m0.path)) env.videoFor(l)
            return
        }
        val gid = ghostId; val fxl = l.fx
        if (gid != null && fxl != null && fxl.mt != 0 && l.c.id == gid) {
            // hantu: bagian yang tertutup mask tetap terlihat samar supaya jelas apa yang dipotong
            val mt0 = fxl.mt; val o0 = l.o
            fxl.mt = 0; l.o = o0 * .3
            drawWithEffects(l, W, H, st)
            fxl.mt = mt0; l.o = o0
        }
        drawWithEffects(l, W, H, st)
    }

    private fun drawLayer0(l: Layer, W: Float, H: Float, st: GlStage) {
        val c = l.c; val m = c.m
        val alpha = if (l.o < .999) l.o.coerceIn(0.0, 1.0).toFloat() else 1f
        setMvp(l, st)
        if (c.type == "media" && m != null && m.kind == "video") { drawVideo(l, m, W, H, alpha); return }
        if (c.type == "media" && m != null && m.kind == "image") { drawImage(l, m, W, H, alpha); return }
        drawRaster(l, W, H, st, alpha)
    }

    private fun issue(pr: GlProg, oes: Boolean, tex: Int, texM: FloatArray, l: Float, t: Float, r: Float, b: Float,
                      tr: Float, tg: Float, tb: Float, ta: Float, boxX: Float, boxY: Float, ly: Layer, bw: Float, bh: Float) {
        useProg(pr)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniformMatrix4fv(pr.mvp, 1, false, mvp, 0); GLES20.glUniformMatrix4fv(pr.texM, 1, false, texM, 0)
        GLES20.glUniform4f(pr.rect, l, t, r, b); GLES20.glUniform4f(pr.tint, tr * ta, tg * ta, tb * ta, ta)
        GLES20.glUniform2f(pr.box, boxX, boxY)
        when (val k = ly.clip) {
            is Circ -> { GLES20.glUniform1i(pr.clipT, 1); GLES20.glUniform4f(pr.clipA, (k.pct / 100 * sqrt((bw * bw + bh * bh) / 2.0)).toFloat().coerceAtLeast(0f), 0f, 0f, 0f) }
            is Inset -> {
                val cl = -bw / 2 + (k.left / 100 * bw).toFloat(); val ct = -bh / 2 + (k.top / 100 * bh).toFloat()
                val cr = bw / 2 - (k.right / 100 * bw).toFloat(); val cb = bh / 2 - (k.bottom / 100 * bh).toFloat()
                GLES20.glUniform1i(pr.clipT, 2); GLES20.glUniform4f(pr.clipA, cl, ct, cr, cb)
                GLES20.glUniform2f(pr.clipR, min((cr - cl) / 2, (k.roundPct / 100 * bw).toFloat()), min((cb - ct) / 2, (k.roundPct / 100 * bh).toFloat()))
            }
            null -> GLES20.glUniform1i(pr.clipT, 0)
        }
        val cpv = ly.cp
        if (cpv != null) {
            cropLocalInto(cpv, bw, bh, cropTmp)
            GLES20.glUniform1i(pr.cropOn, 1); GLES20.glUniform4f(pr.crop, cropTmp[0], cropTmp[1], cropTmp[2], cropTmp[3]); GLES20.glUniform1f(pr.cropRad, cropTmp[4])
        } else GLES20.glUniform1i(pr.cropOn, 0)
        GLES20.glUniform1i(pr.pat, if (patOn) 1 else 0)
        val fx = ly.fx
        setFx(pr, fx, ly.c.id, bw, bh)
        val wp = fx?.warp
        if (fx != null && wp != null) { GLES20.glUniform1i(pr.warpOn, 1); mesh.draw(wp, fx.wc) }
        else { GLES20.glUniform1i(pr.warpOn, 0); quad.draw() }
    }

    /** Ukuran tekstur mask: SDF pen tunggal, atau cakupan mask bertumpuk (1,6x lebih rapat). */
    private fun penDims(aspect: Float, stacked: Boolean): IntArray {
        val d = penSdfDims(aspect)
        return if (!stacked) d else intArrayOf(d[0] * 8 / 5, d[1] * 8 / 5)
    }
    private fun penSig(nodes: List<PenNode>, st: List<Triple<MaskNow, String, Float>>?, bw: Float, dims: IntArray): Int =
        (st?.let { it.hashCode() + bw.hashCode() } ?: nodes.hashCode()) * 31 + dims[0] * 1000 + dims[1]

    // ---- berbagi + pra-bangun mask ----
    // Layer kembar (duplikat) dengan mask identik dalam SATU frame membangun & mengunggah cakupan sekali: yang lain memakai tekstur yang sama.
    // Mask yang BERBEDA dibangun paralel di beberapa core sebelum menggambar (dulu satu per satu di thread GL, jadi 4 klip bermask beranimasi = 4x biaya CPU di jalur gambar).
    private class PreKey(val key: Any, val bw: Float, val bh: Float, val w: Int, val h: Int) {
        override fun equals(other: Any?): Boolean = other is PreKey && bw == other.bw && bh == other.bh && w == other.w && h == other.h && (key === other.key || key == other.key)
        override fun hashCode(): Int = (key.hashCode() * 31 + bw.hashCode()) * 31 + w * 1000 + h
    }
    private val prebuilt = HashMap<PreKey, FloatArray>()
    private val shKey = arrayOfNulls<Any>(8); private val shBw = FloatArray(8); private val shBh = FloatArray(8); private val shEnt = arrayOfNulls<PvPen>(8)
    private var shN = 0; private var shFrame = -1L
    private var maskPool: java.util.concurrent.ThreadPoolExecutor? = null
    private fun maskExec(): java.util.concurrent.ThreadPoolExecutor? {
        maskPool?.let { return it }
        val helpers = min(3, Runtime.getRuntime().availableProcessors() - 2)
        if (helpers < 1) return null
        val ex = java.util.concurrent.ThreadPoolExecutor(helpers, helpers, 3L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue<Runnable>()) { r ->
            Thread(r, "SpliceMask").also { it.isDaemon = true; it.priority = Thread.NORM_PRIORITY }
        }
        ex.allowCoreThreadTimeOut(true)
        maskPool = ex
        return ex
    }

    private class PreJob(val key: PreKey, val st: List<Triple<MaskNow, String, Float>>?, val nodes: List<PenNode>?) {
        fun run(): FloatArray = if (st != null) buildCoverage(st, key.w, key.h, key.bw, key.bh) else buildPenSdf(nodes!!, key.w, key.h)
    }

    /** Sebelum menggambar: kumpulkan mask yang HARUS dibangun ulang frame ini (bentuknya berubah), bangun paralel bila ada >= 2 yang berbeda. */
    private fun prewarmMasks(ls: List<Layer>, W: Float, H: Float) {
        prebuilt.clear()
        if (ls.size < 2) return
        var jobs: LinkedHashMap<PreKey, PreJob>? = null
        for (l in ls) {
            val fx = l.fx ?: continue; val c = l.c; val m = c.m ?: continue
            if (c.type != "media" || (m.kind != "video" && m.kind != "image")) continue
            val st = if (fx.mt == 6) fx.stack else null
            val nodes = if (fx.mt == 5) fx.pen else null
            if (st == null && nodes == null) continue
            val (bw, bh) = mediaBox(m, W, H)
            val dims = penDims(bw / max(bh, 1f), st != null)
            val sig = penSig(nodes ?: emptyList(), st, bw, dims)
            val e = pens[c.id]
            if (e != null && e.tex != 0 && e.sig == sig && e.tw == dims[0] && e.th == dims[1]) continue
            // kunci yang sama dengan yang dipakai penTex: pen tunggal tidak membawa bw / bh
            val pk = PreKey(st ?: nodes!!, if (st != null) bw else 0f, if (st != null) bh else 0f, dims[0], dims[1])
            val js = jobs ?: LinkedHashMap<PreKey, PreJob>().also { jobs = it }
            if (!js.containsKey(pk)) js[pk] = PreJob(pk, st, nodes)
        }
        val js = jobs ?: return
        if (js.size < 2) return
        val ex = maskExec() ?: return
        val list = ArrayList(js.values)
        try {
            val futs = ArrayList<java.util.concurrent.Future<FloatArray>>(list.size - 1)
            for (i in 1 until list.size) { val jb = list[i]; futs.add(ex.submit(java.util.concurrent.Callable { jb.run() })) }
            prebuilt[list[0].key] = list[0].run()   // thread GL ikut bekerja, bukan menunggu
            for (i in 1 until list.size) prebuilt[list[i].key] = futs[i - 1].get()
        } catch (t: Throwable) { prebuilt.clear() }   // gagal: penTex membangun di tempat seperti dulu
    }

    private fun penTex(id: String, nodes: List<PenNode>, aspect: Float, st: List<Triple<MaskNow, String, Float>>? = null, bw: Float = 0f, bh: Float = 0f): PvPen? {
        return try {
            val dims = penDims(aspect, st != null); val sig = penSig(nodes, st, bw, dims)
            val key: Any = st ?: nodes
            if (shFrame != frameNo) { shFrame = frameNo; shN = 0 }
            for (q in 0 until shN) {
                val o = shEnt[q]!!
                val k = shKey[q]
                if (o.tex != 0 && o.tw == dims[0] && o.th == dims[1] && shBw[q] == bw && shBh[q] == bh && (k === key || k == key)) return o
            }
            var e = pens[id]; if (e == null) { e = PvPen(); pens[id] = e }
            if (e.tex == 0 || e.sig != sig) {
                val data = prebuilt.remove(PreKey(key, bw, bh, dims[0], dims[1])) ?: if (st != null) buildCoverage(st, dims[0], dims[1], bw, bh) else buildPenSdf(nodes, dims[0], dims[1])
                val fresh = e.tex == 0
                if (fresh) { val ids = IntArray(1); GLES20.glGenTextures(1, ids, 0); e.tex = ids[0] }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
                // satu buffer native dipakai ulang (dulu allocateDirect BARU tiap rebuild: tekanan memori native + GC saat titik pen dianimasikan)
                var fb = penBuf
                if (fb == null || fb.capacity() < data.size) {
                    fb = java.nio.ByteBuffer.allocateDirect(data.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer(); penBuf = fb
                }
                fb!!.clear(); fb.put(data); fb.flip()
                if (fresh || e.tw != dims[0] || e.th != dims[1]) {
                    glTexInit(GLES20.GL_TEXTURE_2D)
                    GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_R16F, dims[0], dims[1], 0, GLES30.GL_RED, GLES20.GL_FLOAT, fb)
                } else {
                    // ukuran sama: isi ulang tanpa mengalokasi ulang penyimpanan tekstur (jauh lebih murah di GPU tile-based)
                    GLES30.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, dims[0], dims[1], GLES30.GL_RED, GLES20.GL_FLOAT, fb)
                }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                e.sig = sig; e.tw = dims[0]; e.th = dims[1]
            }
            if (shN < shEnt.size) { shKey[shN] = key; shBw[shN] = bw; shBh[shN] = bh; shEnt[shN] = e; shN++ }
            e
        } catch (t: Throwable) { GLES20.glActiveTexture(GLES20.GL_TEXTURE0); null }
    }

    /** Kirim efek (mask / key / edit) ke shader. Selalu menulis semua uniform efek, jadi tidak ada sisa dari gambar sebelumnya. */
    private fun setFx(pr: GlProg, fx: FxFrame?, clipId: String, bw: Float, bh: Float) {
        if (fx == null) { GLES20.glUniform1i(pr.maskT, 0); GLES20.glUniform1i(pr.keyT, 0); return }
        var mt = fx.mt
        if (mt != 0) {
            val minD = min(bw, bh)
            val hw = fx.mw * bw / 2f; val hh = fx.mh * bh / 2f
            val corner = fx.mq * min(hw, hh)
            val feather = fx.mf * .3f * minD
            if (mt == 6) {
                val pt = penTex(clipId, emptyList(), bw / max(bh, 1f), fx.stack, bw, bh)
                if (pt == null) mt = 0
                else {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pt.tex); GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glUniform4f(pr.maskD, 1f / (1.5f * bw), 1f / (1.5f * bh), 0f, 1f)
                }
            }
            if (mt == 5) {
                val pt = fx.pen?.let { penTex(clipId, it, bw / max(bh, 1f)) }
                if (pt == null) mt = 0
                else {
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, pt.tex); GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glUniform4f(pr.maskD, 1f / (1.5f * bw), 1f / (1.5f * bh), 1.5f * bw / pt.tw, max(fx.mw, .01f))
                    GLES20.glUniform2f(pr.maskE, pt.tw.toFloat(), pt.th.toFloat())
                }
            }
            GLES20.glUniform1i(pr.maskT, mt)
            if (mt != 0) {
                GLES20.glUniform4f(pr.maskA, fx.mx * bw, fx.my * bh, hw, hh)
                GLES20.glUniform4f(pr.maskB, Math.toRadians(fx.mr.toDouble()).toFloat(), corner, feather, if (fx.inv) 1f else 0f)
            if (mt == 6) { GLES20.glUniform4f(pr.maskA, 0f, 0f, 0f, 0f); GLES20.glUniform4f(pr.maskB, 0f, 0f, 1f, 0f) }
                GLES20.glUniform4f(pr.maskC, fx.mn.toFloat(), fx.minner, 0f, 0f)
            }
        } else GLES20.glUniform1i(pr.maskT, 0)
        GLES20.glUniform1i(pr.keyT, fx.kt)
        if (fx.kt != 0) {
            GLES20.glUniform1i(pr.keyAct, fx.act)
            GLES20.glUniform4f(pr.keyA, fx.ka, fx.kb, fx.kc, 0f)
            GLES20.glUniform4f(pr.keyB, fx.ksoft, fx.kspill, 0f, 0f)
            val k = fx.kcol
            GLES20.glUniform4f(pr.keyC, ((k shr 16) and 0xFF) / 255f, ((k shr 8) and 0xFF) / 255f, (k and 0xFF) / 255f, 1f)
            GLES20.glUniform4f(pr.edit, Math.toRadians(fx.ea.toDouble()).toFloat(), fx.es, fx.eb, 0f)
        }
    }

    private fun drawVideo(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float) {
        val path = m.path
        if (path == null || env.isMissingPath(path)) { drawRaster(l, W, H, curSt, alpha); return }
        val s = env.videoFor(l)
        val (mw, mh) = mediaBox(m, W, H)   // native: rasio asli; format lama / sample: kanvas
        if (s != null && s.hasFrame) {
            val sw = if (s.dispW > 0) s.dispW else m.w; val sh = if (s.dispH > 0) s.dispH else m.h
            var hw = mw / 2; var hh = mh / 2
            if (sw > 0 && sh > 0) {
                val kx = mw / sw; val ky = mh / sh; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
                hw = sw * k / 2; hh = sh * k / 2
            }
            issue(if (s.oes) pOes else p2d, s.oes, s.tex, s.texM, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, mw / 2, mh / 2, l, mw, mh)
        } else {
            issue(p2d, false, white, GL_ID4, -mw / 2, -mh / 2, mw / 2, mh / 2, 0.106f, 0.106f, 0.106f, alpha, mw / 2, mh / 2, l, mw, mh)
        }
    }

    private fun drawImage(l: Layer, m: MediaRef, W: Float, H: Float, alpha: Float) {
        val path = m.path
        if (path == null || env.isMissingPath(path)) { drawRaster(l, W, H, curSt, alpha); return }
        var im = imgs[path]
        if (im == null) { im = PvImg(); imgs[path] = im; startLoad(path, im) }
        val (mw, mh) = mediaBox(m, W, H)
        if (im.state == 1) {
            val kx = mw / im.w; val ky = mh / im.h; val k = if (m.fit != "contain") max(kx, ky) else min(kx, ky)
            val hw = im.w * k / 2; val hh = im.h * k / 2
            issue(p2d, false, im.tex, GL_FLIP, -hw, -hh, hw, hh, 1f, 1f, 1f, alpha, mw / 2, mh / 2, l, mw, mh)
        } else if (im.state == 2) {
            env.addMissing(path); drawRaster(l, W, H, curSt, alpha)
        } else {
            issue(p2d, false, white, GL_ID4, -mw / 2, -mh / 2, mw / 2, mh / 2, 0.106f, 0.106f, 0.106f, alpha, mw / 2, mh / 2, l, mw, mh)
        }
    }

    private fun startLoad(path: String, im: PvImg) {
        env.loadImage(path) { b ->
            if (b == null) im.state = 2
            else {
                try {
                    val bb = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
                    val tex = newTex2d()
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bb, 0)
                    GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                    im.tex = tex; im.w = bb.width; im.h = bb.height; im.state = 1
                    if (bb !== b) bb.recycle()
                } catch (e: Throwable) { im.state = 2 }
                b.recycle()
            }
            env.redraw()
        }
    }

    // ---- raster: teks, shape, sample, placeholder (via Painter yang sama dengan export) ----

    private val tmpR = RectF()

    private fun rsIdx(x: Double): Int = Math.round(ln(x.coerceIn(0.2, 6.0)) / ln(2.0) * 4.0).toInt()

    private fun drawRaster(l: Layer, W: Float, H: Float, st: GlStage, alpha: Float) {
        val r = rasterFor(l, W, H, st) ?: return
        issue(p2d, false, r.tex, GL_FLIP, r.l, r.t, r.r, r.b, 1f, 1f, 1f, alpha, 0f, 0f, l, r.bw, r.bh)
    }

    private fun rasterFor(l: Layer, W: Float, H: Float, st: GlStage): PvRaster? {
        val c = l.c
        var ent = rasters[c.id]
        if (ent == null) { ent = PvRaster(); rasters[c.id] = ent }
        ent.used = frameNo
        val sg = sigTmp; java.util.Arrays.fill(sg, 0.0)
        var a: String? = null; var b: String? = null; var idx = 0
        when (c.type) {
            "text" -> {
                val tx = c.tx ?: return null
                idx = rsIdx(linMag(l.drawLin()) * st.k)
                sg[0] = 1.0; sg[1] = l.ts; sg[2] = l.tw; sg[3] = tx.color.toDouble(); sg[4] = if (tx.bg) 1.0 else 0.0; a = tx.text; b = tx.font
            }
            "shape" -> {
                val sh = c.sh ?: return null
                idx = rsIdx(linMag(l.drawLin()) * st.k)
                sg[0] = 2.0; sg[1] = l.ss; sg[2] = l.sw; sg[3] = sh.asp; sg[4] = sh.fill.toDouble(); sg[5] = sh.stroke?.toDouble() ?: -1e12; a = sh.shape
            }
            else -> {
                val m = c.m ?: return null
                sg[0] = 3.0; sg[1] = if (m.kind == "sample") c.inn + l.tl * c.speed else 0.0; sg[2] = m.hue.toDouble()
                sg[3] = if (env.isMissing(l)) 1.0 else 0.0; sg[4] = if (m.kind == "audio") 1.0 else 0.0; sg[5] = W.toDouble(); sg[6] = H.toDouble(); a = m.kind
            }
        }
        // selama cubit: bitmap yang ada dipertahankan sampai skalanya melenceng > 1 oktaf (idx = 1/4 oktaf per langkah); selebihnya cuma ditarik / ditekan GPU.
        // Membangun ulang (gambar CPU + unggah tekstur sampai 2048x2048) tiap langkah 19% inilah yang membuat shape tersendat saat zoom.
        if (viewBusy && ent.valid && (c.type == "shape" || c.type == "text")) {
            val prev = ent.sig[7].toInt()
            if (kotlin.math.abs(idx - prev) < 5) idx = prev
        }
        sg[7] = idx.toDouble()
        sg[8] = (l.sty?.sig ?: 0L).toDouble()   // gaya kaya (fill / stroke / shadow / animasi / titik): berubah -> raster ulang
        if (!ent.valid || !java.util.Arrays.equals(sg, ent.sig) || ent.sigA != a || ent.sigB != b) {
            buildRaster(ent, l, W, H, idx)
            System.arraycopy(sg, 0, ent.sig, 0, 10); ent.sigA = a; ent.sigB = b
        }
        return if (ent.valid) ent else null
    }

    private fun buildRaster(e: PvRaster, l: Layer, W: Float, H: Float, idx: Int) {
        val c = l.c
        var rs = 2.0.pow(idx / 4.0)
        var left = 0f; var top = 0f; var right = 0f; var bottom = 0f
        when (c.type) {
            "text", "shape" -> {
                // batas gambar (outline, shadow, ruang animasi, titik vektor) dihitung Painter: satu tempat untuk jalur lama dan kaya
                val bx = painter.boxOf(l, W, H); e.bw = bx.first; e.bh = bx.second
                painter.contentBounds(l, W, H, rs, tmpR)
                left = tmpR.left; right = tmpR.right; top = tmpR.top; bottom = tmpR.bottom
            }
            else -> {
                val mm = c.m; val (mw, mh) = if (mm != null) mediaBox(mm, W, H) else (W to H)
                e.bw = mw; e.bh = mh; left = -mw / 2; right = mw / 2; top = -mh / 2; bottom = mh / 2
                rs = 512.0 / max(mw, mh)
            }
        }
        val ew = max(1e-3f, right - left); val eh = max(1e-3f, bottom - top)
        val maxD = max(ew, eh)
        if (maxD * rs > 2048.0) rs = 2048.0 / maxD
        val tw = ceil(ew * rs).toInt().coerceIn(1, 2048); val th = ceil(eh * rs).toInt().coerceIn(1, 2048)
        e.l = left; e.t = top; e.r = left + (tw / rs).toFloat(); e.b = top + (th / rs).toFloat(); e.tw = tw; e.th = th
        val old = e.bmp
        val bmp: Bitmap
        if (old == null || old.isRecycled || old.width != tw || old.height != th) { old?.recycle(); bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888); e.bmp = bmp }
        else { old.eraseColor(0); bmp = old }
        val cv = android.graphics.Canvas(bmp)
        cv.scale(rs.toFloat(), rs.toFloat()); cv.translate(-left, -top)
        painter.drawContent(cv, l, e.bw, e.bh, fp, false)
        if (e.tex == 0) e.tex = newTex2d()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, e.tex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        e.valid = true
    }

    private fun freeRaster(r: PvRaster) {
        r.bmp?.recycle(); r.bmp = null; r.valid = false
        if (r.tex != 0) { if (freeTex.size < 16) freeTex.add(r.tex) else GLES20.glDeleteTextures(1, intArrayOf(r.tex), 0); r.tex = 0 }
    }

    private fun pruneRasters(p: Project) {
        val ids = HashSet<String>()
        for (c in p.leafClips()) ids.add(c.id)
        val it = rasters.entries.iterator()
        while (it.hasNext()) { val en = it.next(); if (en.key !in ids) { freeRaster(en.value); it.remove() } }
        val pit = pens.entries.iterator()
        while (pit.hasNext()) { val en = pit.next(); if (en.key !in ids) { if (en.value.tex != 0) GLES20.glDeleteTextures(1, intArrayOf(en.value.tex), 0); pit.remove() } }
        while (rasters.size > 24) {
            var oldest: String? = null; var ou = Long.MAX_VALUE
            for ((k, v) in rasters) if (v.used < ou) { ou = v.used; oldest = k }
            val ok = oldest ?: break
            rasters.remove(ok)?.let { freeRaster(it) }
        }
    }}
