package id.dinduy.splice

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
 * Gestur & gambar overlay sama persis; yang berbeda hanya ke mana nilai ditulis -> [PenHost].
 * Gestur mengikuti alat aktif (PointView.tool, lihat PointEdit.kt) supaya satu sentuhan hanya berarti satu hal:
 *   Move   : ketuk titik = pilih, tarik titik / gagang = geser, ketuk kosong = lepas pilihan (TIDAK PERNAH menambah titik).
 *            Bergembok: hanya titik terpilih; geser di mana pun = geser relatif titik itu (pelan = halus).
 *   Add    : ketuk = titik baru, ketuk jalur = sisipkan titik tanpa mengubah bentuk, tarik = bentuk gagang titik baru. Titik lama tidak tergeser.
 *   Delete : ketuk titik = hapus.
 * Tidak ada yang ditulis sebelum niat jari jelas (ketuk / geser / zoom); cubit tidak pernah menggeser titik.
 * ===================================================================================== */

internal interface PenHost {
    /** jalur tertutup (mask, shape) atau terbuka (jalur teks) */
    val closed: Boolean
    /** titik pada waktu playhead sekarang */
    fun nodes(): List<PenNode>
    /** indeks titik yang tidak ditampilkan di keyframe ini (lihat PenShare.kt) */
    fun hidden(): Set<Int> = emptySet()
    /** tulis nilai titik (jumlah titik sama dengan nodes()); host keyframe-aware memakai jalur setProps */
    fun set(nodes: List<PenNode>)
    /** sisipkan titik di segmen seg (parameter t) tanpa mengubah bentuk; indeks titik baru = seg + 1 */
    fun split(seg: Int, t: Double)
    /** tambah titik di ujung jalur */
    fun append(x: Double, y: Double)
    /** hapus titik idx (berlaku di semua waktu) */
    fun delete(idx: Int)
}

private fun bezPt(a: Double, b: Double, c: Double, d: Double, t: Double): Double { val u = 1 - t; return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d }

private fun DrawScope.drawLockBadge(c: Offset, primary: Color) {
    val r = 9.dp.toPx(); val w = 7.dp.toPx(); val h = 5.dp.toPx()
    drawCircle(primary, r, c); drawCircle(Color.White, r, c, style = Stroke(1.5.dp.toPx()))
    drawRoundRect(Color.White, Offset(c.x - w / 2, c.y - h / 2 + 1.5.dp.toPx()), Size(w, h), CornerRadius(1.2.dp.toPx()))
    drawArc(Color.White, 180f, 180f, false, Offset(c.x - 2.2.dp.toPx(), c.y - h / 2 - 2.dp.toPx()), Size(4.4.dp.toPx(), 5.dp.toPx()), style = Stroke(1.2.dp.toPx()))
}

/** Gambar jalur + titik + gagang titik terpilih. [scr] memetakan koordinat titik (pecahan) ke layar. [locked]: titik lain diredupkan, titik terpilih diberi cincin + gembok. */
internal fun DrawScope.drawPenOverlay(nodes: List<PenNode>, closed: Boolean, selRaw: Int, scr: (Double, Double) -> Offset, primary: Color, tertiary: Color, locked: Boolean = false, hidden: Set<Int> = emptySet()) {
    val sel = if (selRaw in hidden) -1 else selRaw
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
    val lk = locked && sel in nodes.indices
    if (sel in nodes.indices) {
        val n = nodes[sel]; val p = scr(n.x, n.y)
        if (penIsSmooth(n)) {
            val ho = scr(n.x + n.ox, n.y + n.oy); val hi = scr(n.x + n.ix, n.y + n.iy)
            drawLine(primary, hi, ho, 1.5.dp.toPx())
            for (h in listOf(ho, hi)) { drawCircle(Color.White, 5.5.dp.toPx(), h); drawCircle(primary, 5.5.dp.toPx(), h, style = Stroke(1.8.dp.toPx())) }
        }
        if (lk) drawCircle(primary.copy(alpha = .35f), 17.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        drawCircle(primary, 9.dp.toPx(), p); drawCircle(Color.White, 9.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        if (lk) drawLockBadge(Offset(p.x + 17.dp.toPx(), p.y - 17.dp.toPx()), primary)
    }
    val a = if (lk) .3f else 1f; val r = if (lk) 5.dp else 6.5.dp
    nodes.forEachIndexed { i, n ->
        if (i == sel || i in hidden) return@forEachIndexed
        val p = scr(n.x, n.y)
        drawCircle(Color.White.copy(alpha = a), r.toPx(), p); drawCircle((if (i == 0) tertiary else primary).copy(alpha = a), r.toPx(), p, style = Stroke(2.2.dp.toPx()))
    }
}

/** Segmen jalur terdekat dari (px, py) dalam radius [r] px layar: (indeks segmen, parameter t), atau null. */
private fun pathHit(nodes: List<PenNode>, closed: Boolean, px: Float, py: Float, r: Float, scr: (Double, Double) -> Offset): Pair<Int, Double>? {
    if (nodes.size < 2) return null
    var bd = r; var bs = -1; var bt = 0.0
    val n = nodes.size; val segs = if (closed && n >= 3) n else n - 1
    for (i in 0 until segs) {
        val a = nodes[i]; val b = nodes[(i + 1) % n]
        var prev: Offset? = null
        for (k in 0..16) {
            val t = k / 16.0
            val o = scr(bezPt(a.x, a.x + a.ox, b.x + b.ix, b.x, t), bezPt(a.y, a.y + a.oy, b.y + b.iy, b.y, t))
            val pv = prev
            if (pv != null) {
                val ex = o.x - pv.x; val ey = o.y - pv.y; val l2 = ex * ex + ey * ey
                val u = if (l2 > 1e-6f) (((px - pv.x) * ex + (py - pv.y) * ey) / l2).coerceIn(0f, 1f) else 0f
                val d = hypot(pv.x + ex * u - px, pv.y + ey * u - py)
                if (d < bd) { bd = d; bs = i; bt = (k - 1 + u) / 16.0 }
            }
            prev = o
        }
    }
    return if (bs >= 0) bs to bt.coerceIn(.02, .98) else null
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

    val tool = PointView.tool
    val orig = ed.project; val sel0 = ed.penSel
    val nodes = host.nodes()
    val hid = host.hidden(); val selV = if (sel0 in hid) -1 else sel0
    val px0 = down.position.x; val py0 = down.position.y
    val slop = 8f * dn
    val locked = tool == PtTool.Move && PointView.locked && selV in nodes.indices

    // ---- 1. hit-test (belum menulis apa pun) ----
    val xs = FloatArray(nodes.size); val ys = FloatArray(nodes.size)
    nodes.forEachIndexed { i, n -> val o = scr(n.x, n.y); xs[i] = if (i in hid) 1e9f else o.x; ys[i] = if (i in hid) 1e9f else o.y }
    var hox = Float.NaN; var hoy = Float.NaN; var hix = Float.NaN; var hiy = Float.NaN
    // gagang hanya ada (dan hanya bisa dipegang) di alat Move
    if (tool == PtTool.Move && selV in nodes.indices && penIsSmooth(nodes[selV])) {
        val n = nodes[selV]
        val ho = scr(n.x + n.ox, n.y + n.oy); val hi = scr(n.x + n.ix, n.y + n.iy)
        hox = ho.x; hoy = ho.y; hix = hi.x; hiy = hi.y
    }
    val hit = pickPoint(px0, py0, xs, ys, if (tool == PtTool.Move) selV else -1, hox, hoy, hix, hiy, 24f * dn, 18f * dn, locked)

    // ---- 2. niat jari ----
    val r = awaitIntent(down, slop)
    when (r.intent) {
        Intent.Gone -> return
        Intent.Zoom -> { pointZoom(); return }
        Intent.Tap -> {
            when (tool) {
                PtTool.Move -> {
                    if (hit.kind == 1) { ed.penSel = hit.idx; ed.hap.tick() }
                    else if (hit.kind == 0 && !locked && sel0 >= 0) { ed.penSel = -1; ed.hap.tick() }   // ketuk kosong = lepas pilihan, TIDAK menambah titik
                }
                PtTool.Add -> {
                    if (hit.kind == 1) { ed.penSel = hit.idx; ed.hap.tick() }
                    else {
                        val ph = pathHit(nodes, host.closed, px0, py0, 22f * dn, ::scr)
                        if (ph != null) { host.split(ph.first, ph.second); ed.penSel = ph.first + 1 }
                        else { host.append(fracX(px0, py0).coerceIn(-.7, .7), fracY(px0, py0).coerceIn(-.7, .7)); ed.penSel = host.nodes().size - 1 }
                        ed.hap.click(); ed.commit()
                    }
                }
                PtTool.Idle -> {}
                PtTool.Delete -> if (hit.kind == 1) { host.delete(hit.idx); ed.penSel = -1; ed.hap.click(); ed.commit() }
            }
            return
        }
        Intent.Drag -> {}
    }
    val first = r.ch ?: return

    // ---- 3. geser ----
    fun finish(zoomed: Boolean) { if (zoomed) { ed.penSel = sel0 } }
    // tidak ada yang dipegang (atau alat Delete / titik lama di alat Add): geser tampilan bila di-zoom, selain itu diabaikan
    val blank = when (tool) { PtTool.Move -> false; PtTool.Add -> hit.kind == 1; PtTool.Delete, PtTool.Idle -> true }
    if (blank) { if (panOrIgnore(ed, down, first, slop, orig)) pointZoom(); return }

    var mode = 1          // 1 geser titik, 2 gagang keluar, 3 gagang masuk, 4 titik baru (tarik = bentuk gagang), 5 geser relatif (gembok)
    var idx = -1
    if (tool == PtTool.Add) {
        val ph = pathHit(nodes, host.closed, px0, py0, 22f * dn, ::scr)
        if (ph != null) { host.split(ph.first, ph.second); idx = ph.first + 1; mode = 1 }
        else { host.append(fracX(px0, py0).coerceIn(-.7, .7), fracY(px0, py0).coerceIn(-.7, .7)); idx = host.nodes().size - 1; mode = 4 }
        ed.penSel = idx; ed.hap.click()
    } else if (tool == PtTool.Move && hit.kind == 0 && !locked) { idx = 0; mode = 6 }   // geser area kosong = pindahkan seluruh bentuk
    else if (hit.kind == 0 || (locked && hit.kind == 1)) { idx = sel0; mode = 5 }   // gembok: geser di mana pun = geser relatif (jari tidak menutupi titik)
    else { idx = hit.idx; mode = hit.kind; if (hit.kind == 1) { ed.penSel = idx; ed.hap.tick() } }
    val base = host.nodes()
    if (idx !in base.indices) { ed.commit(); return }
    val n0 = base[idx]
    val fx0 = fracX(first.position.x, first.position.y); val fy0 = fracY(first.position.x, first.position.y)
    val anchor = if (mode == 1 || mode == 5) scr(n0.x, n0.y) else first.position
    var ax = 0.0; var ay = 0.0; var vs = 0f
    ed.fxActive = true
    PointView.loupe = anchor
    var zoomed = false
    try {
        zoomed = dragUntilUp(ed, down, first, slop, orig) { ch, prev ->
            val list = base.toMutableList()
            when (mode) {
                1 -> { val fx = fracX(ch.position.x, ch.position.y); val fy = fracY(ch.position.x, ch.position.y)
                    list[idx] = n0.copy(x = (n0.x + fx - fx0).coerceIn(-.75, .75), y = (n0.y + fy - fy0).coerceIn(-.75, .75)) }
                4 -> { val fx = fracX(ch.position.x, ch.position.y); val fy = fracY(ch.position.x, ch.position.y)
                    list[idx] = n0.copy(ox = fx - n0.x, oy = fy - n0.y, ix = -(fx - n0.x), iy = -(fy - n0.y)) }
                2, 3 -> {
                    val fx = fracX(ch.position.x, ch.position.y); val fy = fracY(ch.position.x, ch.position.y)
                    val collinear = abs(n0.ix * n0.oy - n0.iy * n0.ox) < 1e-5
                    if (mode == 2) { val ox = n0.ox + fx - fx0; val oy = n0.oy + fy - fy0; list[idx] = if (collinear) n0.copy(ox = ox, oy = oy, ix = -ox, iy = -oy) else n0.copy(ox = ox, oy = oy) }
                    else { val ix = n0.ix + fx - fx0; val iy = n0.iy + fy - fy0; list[idx] = if (collinear) n0.copy(ix = ix, iy = iy, ox = -ix, oy = -iy) else n0.copy(ix = ix, iy = iy) }
                }
                6 -> {
                    val dx = fracX(ch.position.x, ch.position.y) - fx0; val dy = fracY(ch.position.x, ch.position.y) - fy0
                    val mx = max(-.75 - base.minOf { it.x }, min(.75 - base.maxOf { it.x }, dx)); val my = max(-.75 - base.minOf { it.y }, min(.75 - base.maxOf { it.y }, dy))
                    base.forEachIndexed { i, n -> list[i] = n.copy(x = n.x + mx, y = n.y + my) }
                }
                5 -> {
                    // geser relatif: delta layar -> delta titik LEWAT transformasi layer (ikut putar / skala / zoom), diperhalus menurut kecepatan jari
                    val dx = ch.position.x - prev.x; val dy = ch.position.y - prev.y
                    val dt = (ch.uptimeMillis - ch.previousUptimeMillis).coerceAtLeast(1L) / 1000f
                    val v = hypot(dx, dy) / dn / dt; vs = if (vs == 0f) v else vs * .6f + v * .4f
                    val gn = nudgeGain(vs)
                    ax += fracX(dx * gn, dy * gn) - fracX(0f, 0f); ay += fracY(dx * gn, dy * gn) - fracY(0f, 0f)
                    list[idx] = n0.copy(x = (n0.x + ax).coerceIn(-.75, .75), y = (n0.y + ay).coerceIn(-.75, .75))
                }
            }
            host.set(list); ed.pushRender()
            PointView.loupe = if (mode == 5) list[idx].let { scr(it.x, it.y) } else anchor + (ch.position - first.position)
        }
    } finally {
        ed.fxActive = false
        PointView.loupe = Offset.Unspecified
        ed.commit()
    }
    finish(zoomed)
    if (zoomed) pointZoom()
}
