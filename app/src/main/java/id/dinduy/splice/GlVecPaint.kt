package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/* =====================================================================================
 * GlVecPaint.kt — data + hitung murni (tanpa GL / Android) untuk raster shape KAYA di GPU (GlVecRich): fill gradien, stroke ber-cap / join / dash, jalur
 * titik vektor terbuka. Semua geometri gradien diturunkan dengan rumus yang sama dengan fillShader (RichText.kt), supaya hasil GPU = hasil Skia.
 * ===================================================================================== */

internal const val RICH_MAX_STOPS = 8            // titik warna per cat
internal const val RICH_MAX_STOPS_TOTAL = 32     // seluruh cat dalam satu shape (ukuran larik uniform di shader)
internal const val RICH_MAX_PAINTS = 4           // fill dan stroke, masing-masing

/** Fitur yang dibutuhkan satu shape / yang lolos self-test (bitmask). */
internal const val RF_BASE = 1    // fill + stroke solid, sambungan miter / bevel / bulat
internal const val RF_GRAD = 2    // gradien linear / radial (fill dan isi stroke)
internal const val RF_OPEN = 4    // jalur terbuka + cap butt / persegi / bulat
internal const val RF_DASH = 8    // stroke putus-putus

/** Satu cat (fill atau isi stroke). Warna TIDAK premultiplied RGBA 0..1 (Skia menginterpolasi gradien tanpa premultiply). Geometri dalam piksel raster. */
internal class GPaint {
    var kind = 0                      // 0 solid, 1 linear, 2 radial
    var n = 1
    var op = 1f
    val col = FloatArray(RICH_MAX_STOPS * 4)
    val pos = FloatArray(RICH_MAX_STOPS)
    /** linear: (x0, y0, x1, y1); radial: (cx, cy, r, 0) */
    var g0 = 0f; var g1 = 0f; var g2 = 0f; var g3 = 0f
}

internal class GStroke {
    val paint = GPaint()
    var half = 0f                     // setengah lebar (px raster)
    var cap = 1                       // 0 butt, 1 bulat, 2 persegi
    var join = 1                      // 0 miter, 1 bulat, 2 bevel
    var miter = 4f
    var dash = 0f; var gap = 0f; var doff = 0f
    var op = 1f
}

/** Satu gambar shape kaya: poligon (px raster) + cat. Dipakai ulang antar frame (tanpa alokasi). */
internal class RichDraw {
    var pts = FloatArray(0)           // x, y berselang-seling
    var m = 0
    var closed = true
    var total = 0f                    // panjang busur seluruh jalur (tertutup: termasuk sisi penutup)
    var nf = 0
    val above = IntArray(RICH_MAX_PAINTS)   // fill di atas tiap stroke
    val fills = Array(RICH_MAX_PAINTS) { GPaint() }
    var ns = 0
    val strokes = Array(RICH_MAX_PAINTS) { GStroke() }
}

private fun setCol(p: GPaint, i: Int, c: Int) {
    p.col[i * 4] = ((c shr 16) and 255) / 255f; p.col[i * 4 + 1] = ((c shr 8) and 255) / 255f
    p.col[i * 4 + 2] = (c and 255) / 255f; p.col[i * 4 + 3] = ((c ushr 24) and 255) / 255f
}

/**
 * Isi [out] dari [f]. (bl, bt, br, bb) = kotak batas path (satuan path) yang dipakai fillShader; titik path (x, y) menjadi piksel raster
 * ((x * sc - ox) * rs, (y * sc - oy) * rs). false = tidak bisa (terlalu banyak titik warna).
 */
internal fun fillToGPaint(f: FillNow, bl: Float, bt: Float, br: Float, bb: Float, sc: Double, ox: Float, oy: Float, rs: Double, out: GPaint): Boolean {
    val n = f.colors.size
    if (n > RICH_MAX_STOPS) return false
    fun px(x: Float) = ((x * sc - ox) * rs).toFloat()
    fun py(y: Float) = ((y * sc - oy) * rs).toFloat()
    out.op = f.op
    if (f.kind == 0 || n < 2) { out.kind = 0; out.n = 1; setCol(out, 0, f.colors[0]); out.pos[0] = 0f; return true }
    out.kind = f.kind; out.n = n
    for (i in 0 until n) { setCol(out, i, f.colors[i]); out.pos[i] = f.pos[i] }
    val w = br - bl; val h = bb - bt
    if (f.kind == 1) {
        val a = Math.toRadians(f.ang.toDouble()); val dx = cos(a).toFloat(); val dy = sin(a).toFloat()
        val half = (abs(dx) * w + abs(dy) * h) / 2f
        val cx = (bl + br) / 2f; val cy = (bt + bb) / 2f
        out.g0 = px(cx - dx * half); out.g1 = py(cy - dy * half); out.g2 = px(cx + dx * half); out.g3 = py(cy + dy * half)
    } else {
        val rad = max(1e-3f, f.rad * max(w, h))
        out.g0 = px(bl + f.cx * w); out.g1 = py(bt + f.cy * h); out.g2 = (rad * sc * rs).toFloat(); out.g3 = 0f
    }
    return true
}

/** Panjang busur kumulatif tiap titik (cum[0] = 0). Mengembalikan panjang total (tertutup: ditambah sisi penutup). */
internal fun cumLen(pts: FloatArray, m: Int, closed: Boolean, cum: FloatArray): Float {
    if (m <= 0) return 0f
    var s = 0f; cum[0] = 0f
    for (i in 1 until m) { s += hypot(pts[2 * i] - pts[2 * i - 2], pts[2 * i + 1] - pts[2 * i - 1]); cum[i] = s }
    if (closed && m > 1) s += hypot(pts[0] - pts[2 * m - 2], pts[1] - pts[2 * m - 1])
    return s
}

/**
 * Fitur GPU yang dibutuhkan gaya shape ini (RF_*), atau -1 bila melewati batas (terlalu banyak cat / titik warna) dan harus lewat Skia.
 * Jalur terbuka = titik vektor tak tertutup, atau kurang dari 3 titik (penPath hanya menutup bila >= 3 titik).
 */
internal fun richNeedBits(ss: ShapeStyleNow): Int {
    if (ss.fills.size > RICH_MAX_PAINTS || ss.strokes.size > RICH_MAX_PAINTS) return -1
    var need = RF_BASE; var stops = 0
    fun paint(f: FillNow): Boolean {
        if (f.colors.size > RICH_MAX_STOPS) return false
        val solid = f.kind == 0 || f.colors.size < 2
        if (!solid) need = need or RF_GRAD
        stops += if (solid) 1 else f.colors.size
        return true
    }
    for (f in ss.fills) if (!paint(f)) return -1
    for (s in ss.strokes) { if (!paint(s.fill)) return -1; if (s.dash > 0f) need = need or RF_DASH }
    if (stops > RICH_MAX_STOPS_TOTAL) return -1
    val n = ss.nodes
    if (n != null && (!ss.closed || n.size < 3)) need = need or RF_OPEN
    return need
}
