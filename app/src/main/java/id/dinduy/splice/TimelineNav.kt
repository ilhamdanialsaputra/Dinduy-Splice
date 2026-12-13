package id.dinduy.splice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/* =====================================================================================
 * TimelineNav.kt — navigasi cerdas playhead (tombol kiri / kanan di ruler).
 *
 * Dua jenis, empat tombol (kiri -> kanan di layar): [Far kiri] [Near kiri] | playhead | [Near kanan] [Far kanan]
 *
 *  - NEAR : titik penting TERDEKAT di arah itu. Titik = keyframe, penanda (marker), awal / akhir klip, awal / akhir timeline.
 *  - FAR  : lompat ke LANDMARK berikutnya: penanda, batas klip, atau ujung timeline. Seluruh keyframe di antaranya
 *           (satu "kelompok" key) dilewati sekaligus. Tahan tombol Far = langsung ke awal / akhir keseluruhan timeline.
 *
 * Konteks klip terpilih (tiap titik dicari dalam WAKTU, tidak pernah dalam piksel, jadi zoom tidak berpengaruh):
 *  - playhead di dalam klip terpilih dan bergerak ke arah dalam -> hanya titik klip itu (key, awal, akhir) + penanda + ujung timeline.
 *    Titik klip lain yang kebetulan lewat di rentang itu tidak mengganggu, dan playhead tidak pernah melewati ujung klip.
 *  - selain itu (tidak ada klip terpilih, di luar klip, atau bergerak keluar dari klip) -> semua klip di container aktif.
 *
 * Navigasi HANYA memindahkan playhead: tidak ada data editing yang disentuh.
 * ===================================================================================== */

/** Satu klip di container aktif. `kf` = waktu key ABSOLUT di container (sudah ditambah start), terurut. */
class NavClip(val id: String, val start: Double, val end: Double, val kf: DoubleArray)

/** Snapshot titik navigasi container aktif (semua waktu = waktu container). `lo`/`hi` = awal / akhir timeline container. */
class NavData(val clips: List<NavClip>, val markers: DoubleArray, val lo: Double, val hi: Double)

/** Geometri tombol di ruler (dp, dihitung dari tengah = playhead). Kepala playhead (±40dp) tetap milik gestur kepala. */
internal const val NAV_INNER_DP = 40f
internal const val NAV_SEG_DP = 24f
internal const val NAV_MIN_W_DP = 230f
/** tahan tombol Far selama ini (ms) = lompat ke awal / akhir timeline */
internal const val NAV_LONG_MS = 420L

object TimelineNav {
    /** Toleransi waktu (dtk): titik yang lebih dekat dari ini ke playhead dianggap "sudah di sana". Menjamin setiap tekan selalu maju. */
    const val EPS = 0.002

    /**
     * Titik tujuan berikutnya dari [from] ke arah [dir] (+1 kanan, -1 kiri), atau NaN bila tidak ada.
     * [far] = hanya landmark (keyframe dilewati). [sel] = klip terpilih di container ini (boleh kosong).
     */
    fun find(d: NavData, sel: List<NavClip>, from: Double, dir: Int, far: Boolean, eps: Double = EPS): Double {
        val fwd = dir > 0
        var best = Double.NaN
        fun take(p: Double) {
            if (p < d.lo - eps || p > d.hi + eps) return
            if (fwd) { if (p > from + eps && (best.isNaN() || p < best)) best = p }
            else { if (p < from - eps && (best.isNaN() || p > best)) best = p }
        }
        var a = Double.MAX_VALUE; var b = -Double.MAX_VALUE
        for (c in sel) { if (c.start < a) a = c.start; if (c.end > b) b = c.end }
        val inside = sel.isNotEmpty() && from >= a - eps && from <= b + eps && (if (fwd) from < b - eps else from > a + eps)
        for (m in d.markers) take(m)
        take(d.lo); take(d.hi)
        val src = if (inside) sel else d.clips
        for (c in src) {
            take(c.start); take(c.end)
            if (!far) for (k in c.kf) take(k)
        }
        return best
    }

    /** Awal ([dir] < 0) atau akhir ([dir] > 0) keseluruhan timeline container. */
    fun edge(d: NavData, dir: Int): Double = if (dir > 0) d.hi else d.lo

    /** Bit i menyala = tombol i punya tujuan valid. Tombol: 0 = Far kiri, 1 = Near kiri, 2 = Near kanan, 3 = Far kanan. */
    fun mask(d: NavData, sel: List<NavClip>, from: Double): Int {
        var m = 0
        if (!find(d, sel, from, -1, true).isNaN()) m = m or 1
        if (!find(d, sel, from, -1, false).isNaN()) m = m or 2
        if (!find(d, sel, from, 1, false).isNaN()) m = m or 4
        if (!find(d, sel, from, 1, true).isNaN()) m = m or 8
        return m
    }

    /** Tombol di ruler yang kena sentuhan (x relatif lebar [w] px, kerapatan [d]); -1 = bukan tombol. */
    fun btnAt(x: Float, w: Float, d: Float): Int {
        if (w < NAV_MIN_W_DP * d) return -1
        val dx = x - w / 2f; val ax = abs(dx); val inner = NAV_INNER_DP * d; val seg = NAV_SEG_DP * d
        if (ax < inner || ax >= inner + 2f * seg) return -1
        val near = ax < inner + seg
        return if (dx < 0f) (if (near) 1 else 0) else (if (near) 2 else 3)
    }
}

/**
 * Panel tombol: dua kapsul kecil mengapit kepala playhead. Hanya menggambar; sentuhannya ditangani timelineInput
 * (HitKind.Nav), supaya satu pipeline gestur dan geser dari area ini tetap jadi scrub. Meredup saat scrub / play
 * supaya angka waktu dan penanda di ruler tetap terbaca.
 */
@Composable
internal fun NavPad(ed: EditorState, nd: NavData, bg: Color) {
    val cs = MaterialTheme.colorScheme
    val selNav by remember(nd) { derivedStateOf { ed.navSel(nd) } }
    val mask by remember(nd) { derivedStateOf { TimelineNav.mask(nd, selNav, ed.tc) } }
    val calm by animateFloatAsState(if (ed.scrubbing || ed.playing) .4f else 1f, tween(160), label = "navA")
    val on = cs.onSurface; val onV = cs.onSurfaceVariant; val hot = cs.primary
    Canvas(Modifier.fillMaxWidth().height(30.dp)) {
        val w = size.width
        if (w < NAV_MIN_W_DP.dp.toPx()) return@Canvas
        val cx = w / 2f; val inner = NAV_INNER_DP.dp.toPx(); val seg = NAV_SEG_DP.dp.toPx()
        val h = 24.dp.toPx(); val top = 3.dp.toPx(); val r = h / 2f
        val m = mask; val press = ed.navPress; val a = calm
        for (si in 0..1) {
            val sgn = if (si == 0) -1f else 1f
            val x0 = if (si == 0) cx - inner - 2f * seg else cx + inner
            // dasar pekat (menutup tick ruler di bawahnya) + isi tonal tipis
            drawRoundRect(bg.copy(alpha = .94f * a), Offset(x0, top), Size(2f * seg, h), CornerRadius(r))
            drawRoundRect(on.copy(alpha = .08f * a), Offset(x0, top), Size(2f * seg, h), CornerRadius(r))
            // tombol: indeks 0..3 kiri -> kanan. Segmen dalam (dekat playhead) = Near, luar = Far.
            val farIdx = if (si == 0) 0 else 3; val nearIdx = if (si == 0) 1 else 2
            val xFar = if (si == 0) x0 else x0 + seg; val xNear = if (si == 0) x0 + seg else x0
            for (k in 0..1) {
                val idx = if (k == 0) farIdx else nearIdx
                val sx = if (k == 0) xFar else xNear
                val en = ((m shr idx) and 1) == 1
                if (press == idx && en) clipRect(sx, top, sx + seg, top + h) { drawRoundRect(hot.copy(alpha = .30f), Offset(x0, top), Size(2f * seg, h), CornerRadius(r)) }
                val col = if (press == idx && en) hot else if (k == 0) onV else on
                navGlyph(sx + seg / 2f, top + h / 2f, sgn, k == 0, col.copy(alpha = (if (en) .92f else .26f) * a))
            }
            drawLine(on.copy(alpha = .16f * a), Offset(x0 + seg, top + 6.dp.toPx()), Offset(x0 + seg, top + h - 6.dp.toPx()), 1.dp.toPx())
        }
    }
}

/** Chevron tunggal (Near) atau ganda (Far) menghadap [dir] (-1 kiri, +1 kanan), terpusat di (cx, cy). */
private fun DrawScope.navGlyph(cx: Float, cy: Float, dir: Float, double: Boolean, col: Color) {
    val u = 1.dp.toPx(); val hh = 4.6f * u; val ww = 3.2f * u; val sw = 2f * u; val gap = 3.8f * u
    val n = if (double) 2 else 1
    val total = ww + (n - 1) * gap
    for (i in 0 until n) {
        val tip = if (dir < 0f) (cx - total / 2f) + i * gap else (cx + total / 2f) - i * gap
        val wing = tip - dir * ww
        drawLine(col, Offset(wing, cy - hh), Offset(tip, cy), sw, StrokeCap.Round)
        drawLine(col, Offset(wing, cy + hh), Offset(tip, cy), sw, StrokeCap.Round)
    }
}
