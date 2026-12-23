package id.dinduy.splice

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

/* =====================================================================================
 * VecUI.kt — mode edit titik vektor, SATU bahasa dengan Mask pen (FxUI.kt) dan memakai editor pen yang sama (PenEdit.kt):
 *   "vec"   : titik shape. Shape preset otomatis jadi shape "Path" (aproksimasi bentuknya). Titik BISA di-keyframe: pindah playhead,
 *             geser titik / gagang = key baru (auto-keyframe) -> bentuk berubah mulus antar key (morph). Tambah / hapus titik berlaku di SEMUA waktu.
 *   "tpath" : jalur lengkung untuk teks (statis). Teks mengikuti jalur ini.
 * Stage = gestur pen (alat Move / Add / Delete + gembok, lihat PointEdit.kt); sheet = PointPanel (pendek: alat, gembok, pencacah titik) dengan halaman
 * anak "More" (VecPanel: rel Close / Preset / Smooth all / Clear). Mode memakai slot ed.fxId / ed.fxMode seperti Mask / Key / Warp.
 * ===================================================================================== */

private val vecHinted = HashSet<String>()
private fun vecHint(k: String, text: String) { if (vecHinted.add(k)) Toasts.show(text) }

private fun vecOk(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

internal fun vecHost(ed: EditorState, id: String, text: Boolean): PenHost = object : PenHost {
    override val closed: Boolean get() = if (text) false else ed.clipOf(id)?.sh?.ext?.closed != false
    override fun nodes(): List<PenNode> { val c = ed.clipOf(id) ?: return emptyList(); return vecAt(c, text, (ed.tc - c.start).coerceIn(0.0, c.dur)) }
    private fun cuts(): List<PenCut> = ed.clipOf(id)?.let { penCuts(nodes(), vecShapes(it, text), closed) } ?: emptyList()
    override fun hidden(): Set<Int> = cuts().mapTo(HashSet()) { it.idx }
    override fun set(next: List<PenNode>) {
        val c = ed.clipOf(id) ?: return
        val list = vecNodes(c, text); val old = nodes()
        if (list.size != next.size || old.size != next.size) return
        val nodes = penExpand(next, cuts())
        if (text) {
            // jalur teks statis: tulis ke nilai dasar
            ed.modify(id) { cc -> setTextExt(cc) { e -> e.copy(path = e.path.mapIndexed { i, v -> val n = nodes[i]; VNode(v.id, n.x, n.y, n.ix, n.iy, n.ox, n.oy) }) } }
            return
        }
        val kv = ArrayList<Pair<String, Double>>()
        for (i in nodes.indices) {
            val n = nodes[i]; val o = old[i]; val nid = list[i].id
            if (n.x != o.x) kv += nodeKey(nid, "x") to n.x
            if (n.y != o.y) kv += nodeKey(nid, "y") to n.y
            if (n.ix != o.ix) kv += nodeKey(nid, "ix") to n.ix
            if (n.iy != o.iy) kv += nodeKey(nid, "iy") to n.iy
            if (n.ox != o.ox) kv += nodeKey(nid, "ox") to n.ox
            if (n.oy != o.oy) kv += nodeKey(nid, "oy") to n.oy
        }
        if (kv.isNotEmpty()) ed.setProps(id, kv)
    }
    override fun split(seg: Int, t: Double) { ed.modify(id) { vecInsert(it, text, seg, t) } }
    override fun append(x: Double, y: Double) { val shut = closed; ed.modify(id) { vecAppend(it, text, x, y, (ed.tc - it.start).coerceIn(0.0, it.dur), shut) } }
    override fun delete(idx: Int) { ed.modify(id) { vecDelete(it, text, idx) } }
}

/** Masuk mode titik. text = false: titik shape; text = true: jalur lengkung teks. */
fun openVec(ed: EditorState, id: String, text: Boolean) {
    val c = ed.clipOf(id) ?: return
    if (c.type != (if (text) "text" else "shape")) return
    if (!vecOk(ed, id)) return
    if (ed.playing) ed.pause()
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    ed.sel = ClipSel(id)
    ed.modify(id) { cc ->
        if (text) setTextExt(cc) { e -> e.copy(onPath = true, path = if (e.path.size >= 2) e.path else defaultTextPath()) } else convertToPath(cc)
    }
    ed.commit()
    ed.railOpen = false; ed.inspSel.remove("$id#vec"); ed.penSel = -1; ed.fxActive = false; ed.fxSnap = 0
    PointView.newSession()
    ed.openChild(pointSpec(onClose = {
        ed.fxId = null; ed.fxMode = ""; ed.fxActive = false; ed.fxSnap = 0; ed.lockId = null; ed.penSel = -1
        ed.commit()
    }) { PointPanel(ed, id, if (text) "tpath" else "vec") })
    ed.fxId = id; ed.fxMode = if (text) "tpath" else "vec"; ed.lockId = id
    if (text) vecHint("tpath", "Drag a point to bend the line · use Add for new points")
    else vecHint("vec", "Drag a point to move it · use Add for new points · move the playhead to animate")
}

/** Matikan jalur lengkung teks dan keluar dari mode. */
private fun removeTextCurve(ed: EditorState, id: String) {
    if (!vecOk(ed, id)) return
    ed.modify(id) { setTextExt(it) { e -> e.copy(onPath = false) } }
    ed.commit(); ed.hap.click(); ed.back()
}

@Composable
fun VecPanel(ed: EditorState, id: String, text: Boolean) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id) != null } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, if (text) "text" else "shape", if (text) "Curve options" else "Path options", if (text) Sym.Timeline else Sym.Gesture)
        VecBody(ed, id, text)
    }
}

@Composable
private fun ColumnScope.VecBody(ed: EditorState, id: String, text: Boolean) {
    val c = ed.clipOf(id) ?: return
    val items = vecItems(ed, id, c, text)
    val ik = "$id#vec"
    var selKey by remember(id) { mutableStateOf(ed.inspSel[ik] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
        val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
        MorphPart(sch, "rail", true, Modifier.pageBody().fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
            PropRail(items, idx, 1, ed.railOpen, { ed.railOpen = it }) { selKey = items[it].key; ed.inspSel[ik] = selKey }
        } }
    }
}

@Composable
private fun RowScope.VNote(t: String) = Text(t, Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)

private fun vecItems(ed: EditorState, id: String, c: Clip, text: Boolean): List<RailItem> {
    val items = mutableListOf<RailItem>()
    val host = vecHost(ed, id, text)
    val nodes = host.nodes()
    val sel = ed.penSel; val has = sel in nodes.indices
    // titik sendiri (pilih / geser / tambah / hapus / halus-tajam) ada di sheet utama (PointPanel); di sini hanya yang menyentuh seluruh jalur
    items += RailItem("nodes", "Path", Sym.Gesture, nodes.isNotEmpty()) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Smooth all", {
                if (vecOk(ed, id)) { ed.modify(id) { vecSmoothAll(it, text, host.closed) }; ed.commit(); ed.hap.click() }
            }, icon = Sym.AutoFixHigh)
            if (!text) Chip("Clear", { if (vecOk(ed, id)) { ed.modify(id) { vecClear(it, false) }; ed.penSel = -1; ed.commit(); ed.hap.click() } }, icon = Sym.Refresh)
        }
    }
    if (!text) {
        val closed = c.sh?.ext?.closed != false
        items += RailItem("closed", "Close", Sym.Category, !closed) {
            VNote(if (closed) "Closed shape" else "Open line")
            RailToggle(closed) { v -> if (vecOk(ed, id)) { ed.modify(id) { vecSetClosed(it, v) }; ed.commit() } }
        }
        items += RailItem("back", "Preset", Sym.Refresh) {
            VNote("Start over from a preset")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (k in listOf("circle", "square", "star", "heart")) Chip(SHAPES[k]?.name ?: k, {
                    if (vecOk(ed, id)) {
                        // ganti titik dengan preset; key titik lama dibuang
                        ed.modify(id) { cc ->
                            val sh = cc.sh; val x = sh?.ext
                            if (sh == null || x == null) cc else pruneStyle(cc.copy(sh = sh.copy(ext = x.copy(vp = presetVNodes(k), closed = true))))
                        }
                        ed.penSel = -1; ed.commit(); ed.hap.click()
                    }
                }, height = 36.dp)
            }
        }
    } else {
        items += RailItem("off", "Remove", Sym.Refresh) {
            VNote("Back to straight text")
            IBtn(Sym.Refresh, { removeTextCurve(ed, id) }, sel = true, size = 40.dp)
        }
    }
    return items
}

/* ---------------- overlay & gestur ---------------- */

private fun boxFor(ed: EditorState, lay: Layer, text: Boolean): Pair<Float, Float> {
    if (text) return TEXT_PATH_REF.toFloat() to TEXT_PATH_REF.toFloat()
    return ed.painter.boxOf(lay, ed.project.canvas.w.toFloat(), ed.project.canvas.h.toFloat())
}

internal fun DrawScope.drawVecOverlay(ed: EditorState, l: Layer, c: Clip, tf: FxTf, tl: Double, primary: Color, tertiary: Color) {
    val text = ed.fxMode == "tpath"
    val nodes = vecAt(c, text, tl)
    val (bw, bh) = boxFor(ed, l, text)
    val closed = if (text) false else c.sh?.ext?.closed != false
    drawPenOverlay(nodes, closed, ed.penSel, { fx, fy -> tf.s((fx * bw).toFloat(), (fy * bh).toFloat()) }, primary, tertiary, PointView.tool == PtTool.Move && PointView.locked,
        penCuts(nodes, vecShapes(c, text), closed).mapTo(HashSet()) { it.idx })
}

internal suspend fun AwaitPointerEventScope.vecGesture(ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float, lay: Layer, id: String) {
    val text = ed.fxMode == "tpath"
    val (bw, bh) = boxFor(ed, lay, text)
    penGestureCore(ed, down, g, dn, lay, bw, bh, 1f, 0f, 0f, 0f, vecHost(ed, id, text))
}
