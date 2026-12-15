package id.dinduy.splice

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.dp
import kotlin.math.*

/* =====================================================================================
 * PenEdit.kt — editor jalur pen yang DIPAKAI BERSAMA: mask pen (FxUI.kt), titik vektor shape, dan jalur teks lengkung (VecUI.kt).
 * Gestur & gambar overlay sama persis: ketuk = titik, tarik = kurva, ketuk jalur = sisipkan titik tanpa mengubah bentuk,
 * seret titik / gagang. Yang berbeda hanya ke mana nilai ditulis -> [PenHost].
 * ===================================================================================== */

internal interface PenHost {
    /** jalur tertutup (mask, shape) atau terbuka (jalur teks) */
    val closed: Boolean
    /** titik pada waktu playhead sekarang */
    fun nodes(): List<PenNode>
    /** tulis nilai titik (jumlah titik sama dengan nodes()); host keyframe-aware memakai jalur setProps */
    fun set(nodes: List<PenNode>)
    /** sisipkan titik di segmen seg (parameter t) tanpa mengubah bentuk; indeks titik baru = seg + 1 */
    fun split(seg: Int, t: Double)
    /** tambah titik di ujung jalur */
    fun append(x: Double, y: Double)
}

private fun bezPt(a: Double, b: Double, c: Double, d: Double, t: Double): Double { val u = 1 - t; return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d }

/** Gambar jalur + titik + gagang titik terpilih. [scr] memetakan koordinat titik (pecahan) ke layar. */
internal fun DrawScope.drawPenOverlay(nodes: List<PenNode>, closed: Boolean, sel: Int, scr: (Double, Double) -> Offset, primary: Color, tertiary: Color) {
    val dark = Color.Black.copy(alpha = .38f)
    if (nodes.size >= 2) {
        val path = Path(); val n = nodes.size; val last = if (closed && n >= 3) n else n - 1
        val p0 = scr(nodes[0].x, nodes[0].y); path.moveTo(p0.x, p0.y)
        for (i in 0 until last) {
            val a = nodes[i]; val b = nodes[(i + 1) % n]
            val c1 = scr(a.x + a.ox, a.y + a.oy); val c2 = scr(b.x + b.ix, b.y + b.iy); val e = scr(b.x, b.y)
            path.cubicTo(c1.x, c1.y, c2.x, c2.y, e.x, e.y)
        }
        drawPath(path, dark, style = Stroke(3.6.dp.toPx(), join = StrokeJoin.Round)); drawPath(path, primary, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
    }
    if (sel in nodes.indices) {
        val n = nodes[sel]; val p = scr(n.x, n.y)
        if (penIsSmooth(n)) {
            val ho = scr(n.x + n.ox, n.y + n.oy); val hi = scr(n.x + n.ix, n.y + n.iy)
            drawLine(primary, hi, ho, 1.5.dp.toPx())
            for (h in listOf(ho, hi)) { drawCircle(Color.White, 5.5.dp.toPx(), h); drawCircle(primary, 5.5.dp.toPx(), h, style = Stroke(1.8.dp.toPx())) }
        }
        drawCircle(primary, 9.dp.toPx(), p); drawCircle(Color.White, 9.dp.toPx(), p, style = Stroke(2.dp.toPx()))
    }
    nodes.forEachIndexed { i, n ->
        if (i == sel) return@forEachIndexed
        val p = scr(n.x, n.y)
        drawCircle(Color.White, 6.5.dp.toPx(), p); drawCircle(if (i == 0) tertiary else primary, 6.5.dp.toPx(), p, style = Stroke(2.2.dp.toPx()))
    }
}

/**
 * Gestur pen. Ruang titik: lokal layer = (cx, cy) + R(deg) · (x · bw · s, y · bh · s). Mask pen: (cx, cy, deg, s) dari mask; shape: 0, 0, 0, 1 dengan
 * (bw, bh) = kotak shape; jalur teks: 0, 0, 0, 1 dengan bw = bh = TEXT_PATH_REF.
 */
internal suspend fun AwaitPointerEventScope.penGestureCore(
    ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float, lay: Layer,
    bw: Float, bh: Float, s0: Float, cx: Float, cy: Float, deg: Float, host: PenHost,
) {
    val tf = FxTf(lay, g)
    val s = s0.coerceAtLeast(.01f)
    val rad = Math.toRadians(deg.toDouble()); val cs = cos(rad).toFloat(); val sn = sin(rad).toFloat()
    fun lxF(fx: Double, fy: Double) = cx + fx.toFloat() * bw * s * cs - fy.toFloat() * bh * s * sn
    fun lyF(fx: Double, fy: Double) = cy + fx.toFloat() * bw * s * sn + fy.toFloat() * bh * s * cs
    fun scr(fx: Double, fy: Double) = tf.s(lxF(fx, fy), lyF(fx, fy))
    fun fracX(px: Float, py: Float): Double = ((cs * (tf.lx(px, py) - cx) + sn * (tf.ly(px, py) - cy)) / (bw * s)).toDouble()
    fun fracY(px: Float, py: Float): Double = ((-sn * (tf.lx(px, py) - cx) + cs * (tf.ly(px, py) - cy)) / (bh * s)).toDouble()

    val orig = ed.project; val sel0 = ed.penSel
    var nodes = host.nodes()
    val px0 = down.position.x; val py0 = down.position.y
    val hit = 28f * dn
    var mode = 0; var idx = -1      // 1 geser titik, 2 gagang keluar, 3 gagang masuk, 4 titik baru (tarik = bentuk gagang)
    val sel = ed.penSel
    if (sel in nodes.indices && penIsSmooth(nodes[sel])) {
        val n = nodes[sel]
        val ho = scr(n.x + n.ox, n.y + n.oy); val hi = scr(n.x + n.ix, n.y + n.iy)
        if (hypot(ho.x - px0, ho.y - py0) < hit) { mode = 2; idx = sel } else if (hypot(hi.x - px0, hi.y - py0) < hit) { mode = 3; idx = sel }
    }
    if (mode == 0) {
        var bd = hit
        nodes.forEachIndexed { i, n -> val o = scr(n.x, n.y); val d = hypot(o.x - px0, o.y - py0); if (d < bd) { bd = d; idx = i; mode = 1 } }
        if (mode == 1) { ed.penSel = idx; ed.hap.tick() }
    }
    if (mode == 0 && nodes.size >= 2) {
        // ketuk di jalur -> sisipkan titik tanpa mengubah bentuk
        var bd = 22f * dn; var bs = -1; var bt = 0.0
        val n = nodes.size; val segs = if (host.closed && n >= 3) n else n - 1
        for (i in 0 until segs) {
            val a = nodes[i]; val b = nodes[(i + 1) % n]
            var prev: Offset? = null
            for (k in 0..16) {
                val t = k / 16.0
                val o = scr(bezPt(a.x, a.x + a.ox, b.x + b.ix, b.x, t), bezPt(a.y, a.y + a.oy, b.y + b.iy, b.y, t))
                val pv = prev
                if (pv != null) {
                    val ex = o.x - pv.x; val ey = o.y - pv.y; val l2 = ex * ex + ey * ey
                    val u = if (l2 > 1e-6f) (((px0 - pv.x) * ex + (py0 - pv.y) * ey) / l2).coerceIn(0f, 1f) else 0f
                    val d = hypot(pv.x + ex * u - px0, pv.y + ey * u - py0)
                    if (d < bd) { bd = d; bs = i; bt = (k - 1 + u) / 16.0 }
                }
                prev = o
            }
        }
        if (bs >= 0) {
            host.split(bs, bt.coerceIn(.02, .98)); nodes = host.nodes(); idx = bs + 1; mode = 1
            ed.penSel = idx; ed.hap.click()
        }
    }
    if (mode == 0) {
        host.append(fracX(px0, py0).coerceIn(-.7, .7), fracY(px0, py0).coerceIn(-.7, .7))
        nodes = host.nodes(); idx = nodes.size - 1; mode = 4
        ed.penSel = idx; ed.hap.click()
    }
    if (idx !in nodes.indices) { ed.commit(); return }
    val n0 = nodes[idx]
    val fx0 = fracX(px0, py0); val fy0 = fracY(px0, py0)
    val slop = 4f * dn
    var moved = false
    ed.fxActive = true
    val anchor = if (mode == 1) scr(n0.x, n0.y) else down.position
    PointView.loupe = anchor
    try {
        while (true) {
            val ev = awaitPointerEvent(); val pressed = ev.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                // jari kedua di awal sentuhan = zoom: batalkan titik yang baru dibuat / digeser
                if (!moved || pressed[0].uptimeMillis - down.uptimeMillis < 220) { ed.live(orig); ed.penSel = sel0; pointZoom(); break }
                ev.changes.forEach { it.consume() }; continue
            }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            if (!ch.pressed) break
            if (!moved && hypot(ch.position.x - px0, ch.position.y - py0) < slop) continue
            moved = true
            val fx = fracX(ch.position.x, ch.position.y); val fy = fracY(ch.position.x, ch.position.y)
            val list = nodes.toMutableList()
            when (mode) {
                1 -> list[idx] = n0.copy(x = (n0.x + fx - fx0).coerceIn(-.75, .75), y = (n0.y + fy - fy0).coerceIn(-.75, .75))
                4 -> list[idx] = n0.copy(ox = fx - n0.x, oy = fy - n0.y, ix = -(fx - n0.x), iy = -(fy - n0.y))
                2 -> {
                    val ox = fx - n0.x; val oy = fy - n0.y
                    val collinear = abs(n0.ix * n0.oy - n0.iy * n0.ox) < 1e-5
                    list[idx] = if (collinear) n0.copy(ox = ox, oy = oy, ix = -ox, iy = -oy) else n0.copy(ox = ox, oy = oy)
                }
                3 -> {
                    val ix = fx - n0.x; val iy = fy - n0.y
                    val collinear = abs(n0.ix * n0.oy - n0.iy * n0.ox) < 1e-5
                    list[idx] = if (collinear) n0.copy(ix = ix, iy = iy, ox = -ix, oy = -iy) else n0.copy(ix = ix, iy = iy)
                }
            }
            host.set(list)
            PointView.loupe = anchor + (ch.position - down.position)
            ch.consume()
        }
    } finally {
        ed.fxActive = false
        PointView.loupe = Offset.Unspecified
        ed.commit()
    }
}
