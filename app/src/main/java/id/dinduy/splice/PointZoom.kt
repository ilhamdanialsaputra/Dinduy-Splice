package id.dinduy.splice

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/* Kontrol jari untuk SEMUA editor titik: zoom + geser tampilan stage, kaca pembesar, dan pad geser halus.
 * Editor titik baru: panggil pointZoom() saat jari kedua turun, isi PointView.loupe saat menyeret, tambah cabang di pointNudge(). */
object PointView {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var loupe by mutableStateOf(Offset.Unspecified)
    var vw = 0f; var vh = 0f
    fun reset() { zoom = 1f; pan = Offset.Zero; loupe = Offset.Unspecified }
    /** hanya tampilan yang berubah, proyek tidak disentuh */
    fun geo(g: StageGeo, w: Float, h: Float): StageGeo {
        vw = w; vh = h
        val z = zoom; val p = pan
        return if (z == 1f && p == Offset.Zero) g else StageGeo(g.k * z, w / 2 + (g.cx - w / 2) * z + p.x, h / 2 + (g.cy - h / 2) * z + p.y)
    }
}

/** Dua jari: cubit = zoom (1x-8x) di titik cubitan, geser = pindah tampilan. Selesai saat semua jari diangkat. */
internal suspend fun AwaitPointerEventScope.pointZoom() {
    PointView.loupe = Offset.Unspecified
    var prevMid = Offset.Unspecified; var prevD = 1f
    while (true) {
        val ev = awaitPointerEvent(); val p = ev.changes.filter { it.pressed }
        ev.changes.forEach { it.consume() }
        if (p.isEmpty()) break
        if (p.size < 2) { prevMid = Offset.Unspecified; continue }
        val mid = (p[0].position + p[1].position) / 2f
        val d = (p[0].position - p[1].position).getDistance().coerceAtLeast(1f)
        if (prevMid.isSpecified) {
            val z0 = PointView.zoom; val z = (z0 * d / prevD).coerceIn(1f, 8f)
            val c = Offset(PointView.vw / 2, PointView.vh / 2)
            val n = mid - c - (prevMid - c - PointView.pan) * (z / z0)
            val mx = c.x * (z - 1f); val my = c.y * (z - 1f)
            PointView.zoom = z; PointView.pan = Offset(n.x.coerceIn(-mx, mx), n.y.coerceIn(-my, my))
        }
        prevMid = mid; prevD = d
    }
}

/** Kaca pembesar bawaan Android di kanan atas (pindah ke kiri bila jari ada di bawahnya). [y] negatif = di atas komponen. */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.pointLoupe(y: Float = 66f, at: () -> Offset): Modifier = composed {
    var w by remember { mutableIntStateOf(0) }
    onSizeChanged { w = it.width }.magnifier(
        sourceCenter = { at() },
        magnifierCenter = {
            val o = at(); val r = 64.dp.toPx()
            val under = o.isSpecified && o.x > w - 2 * r && o.y < y.dp.toPx() + r
            Offset(if (under) r else w - r, y.dp.toPx())
        },
        zoom = 2.2f, size = DpSize(112.dp, 112.dp), cornerRadius = 56.dp,
    )
}

private class PointNudge(val count: Int, val sel: Int, val select: (Int) -> Unit, val move: (Double, Double) -> Unit)

private fun pointNudge(ed: EditorState, id: String): PointNudge? {
    val c = ed.clipOf(id) ?: return null
    fun pen(nodes: List<PenNode>, write: (List<PenNode>) -> Unit) = PointNudge(nodes.size, ed.penSel, { ed.penSel = it }) { dx, dy ->
        val i = ed.penSel
        if (i in nodes.indices) write(nodes.toMutableList().also { it[i] = it[i].copy(x = (it[i].x + dx).coerceIn(-.75, .75), y = (it[i].y + dy).coerceIn(-.75, .75)) })
    }
    return when (ed.fxMode) {
        "vec", "tpath" -> vecHost(ed, id, ed.fxMode == "tpath").let { h -> pen(h.nodes()) { h.set(it) } }
        "mask" -> pen(c.fx?.mk?.pen ?: emptyList()) { penWrite(ed, id, it) }
        "warp" -> c.fx?.wp?.let { wp ->
            PointNudge(wp.c * wp.c, ed.warpSel, { ed.warpSel = it }) { dx, dy ->
                val i = ed.warpSel
                if (i >= 0 && i < wp.c * wp.c) {
                    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
                    ed.setProps(id, listOf(
                        WKEYS[i * 2] to (evalProp(c, WKEYS[i * 2], tl) + dx).coerceIn(-.95, .95),
                        WKEYS[i * 2 + 1] to (evalProp(c, WKEYS[i * 2 + 1], tl) + dy).coerceIn(-.95, .95),
                    ))
                }
            }
        }
        else -> null
    }
}

/** Sheet anak "Fine tune": pilih titik + pad lega (gerak 1/4 kecepatan jari), jari tidak menutupi titik. */
internal fun openNudge(ed: EditorState, id: String) {
    if (ed.project.isLockedId(id)) { ed.lockedToast(); return }
    ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { NudgePanel(ed, id) })
}

@Composable
private fun NudgePanel(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val n = pointNudge(ed, id)
    if (n == null) { LaunchedEffect(Unit) { ed.back() }; return }
    fun step(d: Int) {
        if (n.count > 0) { n.select(if (n.sel < 0) 0 else (n.sel + d + n.count) % n.count); ed.hap.tick() }
    }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, "shape", "Fine tune")
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IBtn(Icons.Rounded.ChevronLeft, { step(-1) }, tonal = true)
                Text(if (n.sel in 0 until n.count) "Point ${n.sel + 1} of ${n.count}" else "Pick a point", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IBtn(Icons.Rounded.ChevronRight, { step(1) }, tonal = true)
            }
            Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh).pointerInput(id) {
                detectDragGestures(onDragEnd = { ed.commit() }, onDragCancel = { ed.commit() }) { ch, d ->
                    ch.consume()
                    val s = .25 / size.width.coerceAtLeast(1) / PointView.zoom
                    pointNudge(ed, id)?.move?.invoke(d.x * s, d.y * s)
                }
            }, Alignment.Center) { Text("Slide anywhere to move the point", color = cs.onSurfaceVariant) }
        }
    }
}
