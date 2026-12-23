package id.dinduy.splice

import android.opengl.GLES20

/*
 * Atlas raster shape: semua shape kecil / sedang digambar ke SATU tekstur lewat SATU FBO, jadi tidak ada ganti attachment (= render pass baru di GPU
 * tile-based) dan alokasi ulang tekstur per shape. Tiap klip memegang satu kotak yang bertahan antar frame (shape diam / ditunda tidak digambar ulang).
 * Shape yang lebih besar dari [MAX_SHAPE] tetap memakai tekstur sendiri.
 */

private const val CELL = 32
/** tepi transparan di sekeliling isi, supaya sampling linear tidak mengambil piksel kotak tetangga */
private const val PAD = 2
private const val MAX_SHAPE = 448

/** Alokator kotak di atas grid n x n sel (n <= 64): satu Long = satu baris sel. Tanpa dependensi Android, bisa diuji di JVM. */
internal class CellGrid(val n: Int) {
    private val rows = LongArray(n)

    private fun mask(x: Int, w: Int): Long = (if (w >= 64) -1L else (1L shl w) - 1L) shl x

    /** Posisi kotak w x h sel sebagai y * n + x, atau -1 bila tidak muat. */
    fun alloc(w: Int, h: Int): Int {
        if (w < 1 || h < 1 || w > n || h > n) return -1
        for (y in 0..n - h) {
            var used = 0L
            for (j in 0 until h) used = used or rows[y + j]
            for (x in 0..n - w) {
                val m = mask(x, w)
                if (used and m == 0L) {
                    for (j in 0 until h) rows[y + j] = rows[y + j] or m
                    return y * n + x
                }
            }
        }
        return -1
    }

    fun free(at: Int, w: Int, h: Int) {
        val m = mask(at % n, w)
        for (j in 0 until h) rows[at / n + j] = rows[at / n + j] and m.inv()
    }
}

internal class ShapeAtlas(val size: Int) {
    var tex = 0; private set
    var fbo = 0; private set
    private var grid = CellGrid(size / CELL)

    /** Alokasi tekstur + FBO. Mengubah binding framebuffer (jadi 0) dan tekstur unit aktif; pemanggil memulihkannya. */
    fun create(): Boolean {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0); tex = ids[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex); glTexInit(GLES20.GL_TEXTURE_2D)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, size, size, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glGenFramebuffers(1, ids, 0); fbo = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        val ok = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        if (ok) { GLES20.glDisable(GLES20.GL_SCISSOR_TEST); GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT) }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        if (!ok) release()
        return ok
    }

    fun fits(tw: Int, th: Int) = tw <= MAX_SHAPE && th <= MAX_SHAPE && tw + 2 * PAD <= size && th + 2 * PAD <= size

    private fun cells(px: Int) = (px + 2 * PAD + CELL - 1) / CELL

    /** Pastikan [e] punya kotak untuk isi tw x th. false = atlas penuh. */
    fun place(e: PvRaster, tw: Int, th: Int): Boolean {
        val cw = cells(tw); val ch = cells(th)
        if (e.slot >= 0 && e.cw == cw && e.ch == ch) return true
        free(e)
        val at = grid.alloc(cw, ch)
        if (at < 0) return false
        e.slot = at; e.cw = cw; e.ch = ch
        return true
    }

    fun free(e: PvRaster) {
        if (e.slot >= 0) grid.free(e.slot, e.cw, e.ch)
        e.slot = -1
    }

    fun originX(e: PvRaster) = (e.slot % grid.n) * CELL + PAD
    fun originY(e: PvRaster) = (e.slot / grid.n) * CELL + PAD

    /** Kosongkan seluruh kotak [e] (termasuk tepi). FBO atlas harus sedang terikat. */
    fun clear(e: PvRaster) {
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor((e.slot % grid.n) * CELL, (e.slot / grid.n) * CELL, e.cw * CELL, e.ch * CELL)
        GLES20.glClearColor(0f, 0f, 0f, 0f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
    }

    /** Matriks uv untuk isi [e] (padanan GL_FLIP pada tekstur sendiri). */
    fun texMatrix(e: PvRaster, out: FloatArray) {
        java.util.Arrays.fill(out, 0f)
        out[0] = e.aw.toFloat() / size; out[5] = -e.ah.toFloat() / size
        out[10] = 1f; out[15] = 1f
        out[12] = originX(e).toFloat() / size; out[13] = (originY(e) + e.ah).toFloat() / size
    }

    fun release() {
        if (fbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0); fbo = 0 }
        if (tex != 0) { GLES20.glDeleteTextures(1, intArrayOf(tex), 0); tex = 0 }
        grid = CellGrid(size / CELL)
    }
}
