@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Anchor
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * ObjectsUI.kt — antarmuka sistem objek: panel kontekstual group / multi-select, chip Anchor / Time / Layer
 * untuk klip tunggal, dan sheet hierarki objek. Memakai komponen & bahasa gerak yang sama dengan Inspector.
 * ===================================================================================== */

/** Ketukan ganda di stage / tombol Edit: klip -> inspektur klip, group -> panel objek. */
fun openEdit(ed: EditorState, id: String) {
    if (ed.clipOf(id)?.isGroup == true) { ed.selectIds(listOf(id)); openObjectPanel(ed) } else openInspector(ed, id)
}

/** Panel kontekstual untuk group terpilih atau beberapa objek terpilih (properti bersama, urutan layer, visibility, lock). */
fun openObjectPanel(ed: EditorState) {
    if (ed.selIds.isEmpty()) return
    if (ed.playing) ed.pause()
    val single = ed.selIds.singleOrNull()?.let { ed.clipOf(it)?.isGroup == true } == true
    // ringkas: tinggi mengikuti isi (multi: header + rel; group tunggal: + baris keyframe), sama gaya dengan inspektur klip
    ed.openPanel(PanelSpec(.3f, onClose = { ed.commit() }, fromDock = true, dp = if (single) 252f else 168f, flat = true, morph = true) { ObjectPanel(ed) })
}

private fun iconOf(ed: EditorState, id: String): ImageVector {
    if (ed.clipOf(id)?.isGroup == true) return Icons.Rounded.Layers
    return when (ed.clipOf(id)?.type) { "text" -> Icons.Rounded.Title; "shape" -> Icons.Rounded.Category; else -> if (ed.clipOf(id)?.m?.kind == "image") Icons.Rounded.Image else Icons.Rounded.Movie }
}

private val OBJ_DEF = mapOf("x" to 0.0, "y" to 0.0, "s" to 1.0, "r" to 0.0, "o" to 1.0)
private val OBJ_SHORT = mapOf("x" to "Left–right", "y" to "Up–down", "s" to "Size", "r" to "Rotate", "o" to "Opacity")

@Composable
fun ObjectPanel(ed: EditorState) {
    val ids = ed.selIds
    if (ids.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val single = ids.singleOrNull()?.takeIf { ed.clipOf(it)?.isGroup == true }
    Column(Modifier.fillMaxSize()) {
        ObjHeader(ed, ids, single)
        if (single != null) GroupKeyStrip(ed, single)
        ObjBody(ed, ids, single)
    }
}

@Composable
private fun ObjHeader(ed: EditorState, ids: List<String>, single: String?) {
    val cs = MaterialTheme.colorScheme
    val title = if (single != null) (ed.clipOf(single)?.name ?: "Group") else "${ids.size} objects"
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 2.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val sch = LocalSheetMorph.current
        MorphPart(sch, "tile", true) { Box(Modifier.size(sdp(36f)).clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 7.dp)).background(cs.primaryContainer), Alignment.Center) { Ic(Icons.Rounded.Layers, tint = cs.onPrimaryContainer, size = 20.dp) } }
        MorphPart(sch, "title", true, Modifier.weight(1f).padding(start = 6.dp)) { Column(Modifier.fillMaxWidth()) {
            Text(title, fontSize = ssp(17f), fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val n = ids.sumOf { ed.clipOf(it)?.let { c -> if (c.isGroup) c.leafCount() else 1 } ?: 0 }
            StatusLine(if (ids.size > 1 && single == null) "$n clips · select Group to animate together" else if (n == 1) "1 clip" else "$n clips", true, false)
        } }
        MorphPart(sch, "undo", true) { HeadBtn(Icons.AutoMirrored.Rounded.Undo, { ed.undo() }, ed.canUndo, RoundedCornerShape(20.dp, 7.dp, 7.dp, 20.dp)) }
        MorphPart(sch, "redo", true) { HeadBtn(Icons.AutoMirrored.Rounded.Redo, { ed.redo() }, ed.canRedo, RoundedCornerShape(7.dp, 20.dp, 20.dp, 7.dp)) }
        MorphPart(sch, "done", true) { DoneBtn(ed) }
    }
}

/** Baris animasi untuk SATU group: prev / play / next / tombol keyframe (keyframe group memengaruhi seluruh anggotanya). */
@Composable
private fun GroupKeyStrip(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme; val sch = LocalSheetMorph.current
    MorphPart(sch, "strip", true, Modifier.padding(horizontal = 12.dp).fillMaxWidth(), bg = { cs.surfaceContainerHigh }, hasBg = true, radius = 26.dp) { GroupKeyStripBody(ed, id, sch) }
}

@Composable
private fun GroupKeyStripBody(ed: EditorState, id: String, sch: MorphChannel?) {
    val cs = MaterialTheme.colorScheme
    val times = ed.allKfObj(id); val prevT = times.lastOrNull { it < ed.tc - .03 }; val nextT = times.firstOrNull { it > ed.tc + .03 }
    val at = !ed.playing && times.any { abs(it - ed.tc) < .04 }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).morphBg({ cs.surfaceContainerHigh }, 26.dp, MorphRole(sch, "strip", true)).padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp)) {
        val base = if (times.isEmpty()) "No keyframes yet" else if (at) "On keyframe" else "${times.size} keyframe" + (if (times.size > 1) "s" else "")
        StatusLine(if (ed.isAuto(id)) "$base · Auto" else base, times.isNotEmpty(), at)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            BarBtn(Icons.Rounded.ChevronLeft, RoundedCornerShape(22.dp, 8.dp, 8.dp, 22.dp), enabled = prevT != null) { prevT?.let { ed.animC(it) } }
            BarBtn(if (ed.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ed.playing) RoundedCornerShape(14.dp) else RoundedCornerShape(22.dp), w = if (ed.playing) 60.dp else 52.dp, primary = true) { ed.toggle() }
            BarBtn(Icons.Rounded.ChevronRight, RoundedCornerShape(8.dp, 22.dp, 22.dp, 8.dp), enabled = nextT != null) { nextT?.let { ed.animC(it) } }
            KeyButton(at, Modifier.weight(1f).padding(start = 5.dp)) {
                if (ed.playing) ed.pause(); ed.keyObj(id)
                ed.allKfObj(id).any { abs(it - ed.tc) < .04 }
            }
        }
    }
}

@Composable
private fun ObjDial(ed: EditorState, ids: List<String>, single: String?, def: PropDef) {
    val v = if (single != null) ed.objVal(single, def.k) else project0(ed, ids, def.k)
    DialPanel(def.l, def.icon, def.f(v), v, def.min, def.max, def.step, OBJ_DEF[def.k],
        { if (single != null) ed.setProp(single, def.k, it) else ed.setMulti(ids, def.k, it) }, { ed.commit() })
}
private fun project0(ed: EditorState, ids: List<String>, k: String): Double {
    val tops = ids.distinct(); return if (tops.isEmpty()) 0.0 else tops.map { ed.objVal(it, k) }.average()
}

@Composable
private fun ColumnScope.ObjBody(ed: EditorState, ids: List<String>, single: String?) {
    val cs = MaterialTheme.colorScheme
    val arrange = PROPS.map { d ->
        val moving = single != null && (ed.clipOf(single)?.kf?.get(d.k)?.let { a -> a.any { abs(it.v - a[0].v) > 1e-6 } } ?: false)
        fun cur() = if (single != null) ed.objVal(single, d.k) else project0(ed, ids, d.k)
        RailItem(d.k, OBJ_SHORT[d.k] ?: d.l, d.icon, moving, slider = RailSlider({ cur() }, d.min, d.max, d.step, OBJ_DEF[d.k],
            { if (single != null) ed.setProp(single, d.k, it) else ed.setMulti(ids, d.k, it) }, { ed.commit() }, { d.f(cur()) })) {}
    }
    val manage = mutableListOf<RailItem>()
    manage += RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerControl(ed) }
    manage += RailItem("vis", "Visible", Icons.Rounded.Visibility) { VisLockControl(ed, ids) }
    if (single != null) {
        manage += RailItem("pivx", "Pivot X", Icons.Rounded.Anchor, slider = RailSlider({ ed.clipOf(single)?.ax ?: 0.0 }, -700.0, 700.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(single) { setAnchor(it, v, it.ay, 0.0) }) }, { ed.commit() }, { (ed.clipOf(single)?.ax ?: 0.0).roundToInt().toString() })) {}
        manage += RailItem("pivy", "Pivot Y", Icons.Rounded.Anchor, slider = RailSlider({ ed.clipOf(single)?.ay ?: 0.0 }, -1000.0, 1000.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(single) { setAnchor(it, it.ax, v, 0.0) }) }, { ed.commit() }, { (ed.clipOf(single)?.ay ?: 0.0).roundToInt().toString() })) {}
        manage += RailItem("name", "Name", Icons.Rounded.Tune) { NameControl(ed, single) }
    }
    val all = arrange + manage
    var selKey by remember { mutableStateOf(arrange.first().key) }
    var open by remember { mutableStateOf(false) }
    val idx = all.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    // semua kontrol di dalam capsule rel (seragam dengan inspektur klip); tidak ada panel di bawahnya
    Box(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), Alignment.Center) {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.fillMaxWidth()) { PropRail(all, idx, arrange.size, open, { open = it }) { selKey = all[it].key } }
    }
}

/* ---------- panel kecil: layer, visibility & lock, pivot, nama, anchor, durasi ---------- */

@Composable
internal fun LayerPane(ed: EditorState, ids: List<String>) {
    val rank = ids.mapNotNull { layerRank(ed.project, it, ed.scope) }.minOrNull(); val total = ed.rows.size
    PaneCard {
        Text(if (rank != null) "Layer $rank of $total" else "Layer order", Modifier.padding(start = 4.dp, bottom = 8.dp), fontSize = 12.sp, fontWeight = FontWeight(700), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Front", { ed.layer("front") }, Modifier.weight(1f), Icons.Rounded.FlipToFront)
            Chip("Back", { ed.layer("back") }, Modifier.weight(1f), Icons.Rounded.FlipToBack)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Forward", { ed.layer("forward") }, Modifier.weight(1f), Icons.Rounded.ArrowUpward)
            Chip("Backward", { ed.layer("backward") }, Modifier.weight(1f), Icons.Rounded.ArrowDownward)
        }
    }
}

private fun hiddenOf(ed: EditorState, id: String) = ed.clipOf(id)?.hidden ?: false
private fun lockedOf(ed: EditorState, id: String) = ed.clipOf(id)?.locked ?: false

@Composable
internal fun VisLockPane(ed: EditorState, ids: List<String>) {
    val tops = ids.distinct()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow("Visible", tops.none { hiddenOf(ed, it) }) { v -> ed.setHiddenSel(tops, !v) }
        SwitchRow("Locked", tops.all { lockedOf(ed, it) } && tops.isNotEmpty()) { v -> ed.setLockedSel(tops, v) }
    }
}

@Composable
private fun PivotPane(ed: EditorState, id: String) {
    val g = ed.clipOf(id) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DialPanel("Pivot left–right", Icons.Rounded.Anchor, g.ax.roundToInt().toString(), g.ax, -700.0, 700.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(id) { setAnchor(it, v, it.ay, 0.0) }) }, { ed.commit() })
        DialPanel("Pivot up–down", Icons.Rounded.Anchor, g.ay.roundToInt().toString(), g.ay, -1000.0, 1000.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(id) { setAnchor(it, it.ax, v, 0.0) }) }, { ed.commit() })
    }
}

@Composable
private fun NamePane(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val cur = ed.clipOf(id)?.name ?: ""
    var name by remember(id) { mutableStateOf(cur) }
    LaunchedEffect(name) { if (name.isNotBlank() && name != (ed.clipOf(id)?.name ?: name)) { kotlinx.coroutines.delay(600); ed.renameObj(id, name) } }
    BasicTextField(name, { name = it.take(32) }, Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainer).padding(horizontal = 16.dp, vertical = 16.dp),
        textStyle = TextStyle(color = cs.onSurface, fontSize = 18.sp, fontWeight = FontWeight(650)), cursorBrush = SolidColor(cs.primary), singleLine = true)
}

/** Chip tambahan untuk inspektur klip tunggal: Anchor, Time (durasi), Layer, Visible/Lock. */
@Composable
internal fun AnchorPane(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DialPanel("Anchor left–right", Icons.Rounded.Anchor, c.ax.roundToInt().toString(), c.ax, -700.0, 700.0, 1.0, 0.0, { ed.setAnchorOf(id, it, c.ay) }, { ed.commit() })
        DialPanel("Anchor up–down", Icons.Rounded.Anchor, c.ay.roundToInt().toString(), c.ay, -1000.0, 1000.0, 1.0, 0.0, { ed.setAnchorOf(id, c.ax, it) }, { ed.commit() })
    }
}

@Composable
internal fun DurationPane(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    val mx = if (c.type == "media") ((c.m!!.srcDur - c.inn) / c.speed).coerceIn(.2, 3600.0) else 600.0
    DialPanel("Duration", Icons.Rounded.Timer, fmtKfTime(c.dur), c.dur.coerceIn(.2, mx), .2, max(.4, mx), .1, null, { ed.setDuration(id, it) }, { ed.commit() })
}

internal fun manageItems(ed: EditorState, id: String, c: Clip?): List<RailItem> {
    val mx = if (c != null && c.type == "media") ((c.m!!.srcDur - c.inn) / c.speed).coerceIn(.2, 3600.0) else 600.0
    if (c != null && c.isAudioOnly) return listOf(
        RailItem("time", "Time", Icons.Rounded.Timer, slider = RailSlider({ (ed.clipOf(id)?.dur ?: .2).coerceIn(.2, mx) }, .2, max(.4, mx), .1, null,
            { v -> ed.setDuration(id, v) }, { ed.commit() }, { fmtKfTime(ed.clipOf(id)?.dur ?: .2) })) {},
        RailItem("lock", "Lock", Icons.Rounded.Lock, c.locked) { VisLockControl(ed, listOf(id)) },
    )
    return listOf(
        RailItem("ax", "Anchor X", Icons.Rounded.Anchor, (c?.ax ?: 0.0) != 0.0, slider = RailSlider({ ed.clipOf(id)?.ax ?: 0.0 }, -700.0, 700.0, 1.0, 0.0,
            { v -> ed.setAnchorOf(id, v, ed.clipOf(id)?.ay ?: 0.0) }, { ed.commit() }, { (ed.clipOf(id)?.ax ?: 0.0).roundToInt().toString() })) {},
        RailItem("ay", "Anchor Y", Icons.Rounded.Anchor, (c?.ay ?: 0.0) != 0.0, slider = RailSlider({ ed.clipOf(id)?.ay ?: 0.0 }, -1000.0, 1000.0, 1.0, 0.0,
            { v -> ed.setAnchorOf(id, ed.clipOf(id)?.ax ?: 0.0, v) }, { ed.commit() }, { (ed.clipOf(id)?.ay ?: 0.0).roundToInt().toString() })) {},
        RailItem("time", "Time", Icons.Rounded.Timer, slider = RailSlider({ (ed.clipOf(id)?.dur ?: .2).coerceIn(.2, mx) }, .2, max(.4, mx), .1, null,
            { v -> ed.setDuration(id, v) }, { ed.commit() }, { fmtKfTime(ed.clipOf(id)?.dur ?: .2) })) {},
        RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerControl(ed) },
        RailItem("vis", "Visible", Icons.Rounded.Visibility, c?.hidden == true || c?.locked == true) { VisLockControl(ed, listOf(id)) },
    )
}

/* ---------- kontrol mini di dalam capsule rel: layer, visible & lock, nama ---------- */

@Composable
internal fun RowScope.LayerControl(ed: EditorState) {
    IBtn(Icons.Rounded.FlipToFront, { ed.layer("front") }, tonal = true, size = 40.dp)
    IBtn(Icons.Rounded.FlipToBack, { ed.layer("back") }, tonal = true, size = 40.dp)
    IBtn(Icons.Rounded.ArrowUpward, { ed.layer("forward") }, tonal = true, size = 40.dp)
    IBtn(Icons.Rounded.ArrowDownward, { ed.layer("backward") }, tonal = true, size = 40.dp)
}

@Composable
internal fun RowScope.VisLockControl(ed: EditorState, ids: List<String>) {
    val tops = ids.distinct()
    val vis = tops.none { hiddenOf(ed, it) }; val lk = tops.all { lockedOf(ed, it) } && tops.isNotEmpty()
    IBtn(if (vis) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, { ed.setHiddenSel(tops, vis) }, sel = vis, size = 44.dp)
    IBtn(if (lk) Icons.Rounded.Lock else Icons.Rounded.LockOpen, { ed.setLockedSel(tops, !lk) }, sel = lk, size = 44.dp)
}

@Composable
internal fun RowScope.NameControl(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val cur = ed.clipOf(id)?.name ?: ""
    var name by remember(id) { mutableStateOf(cur) }
    LaunchedEffect(name) { if (name.isNotBlank() && name != (ed.clipOf(id)?.name ?: name)) { kotlinx.coroutines.delay(600); ed.renameObj(id, name) } }
    BasicTextField(name, { name = it.take(32) }, Modifier.weight(1f),
        textStyle = TextStyle(color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(650)), cursorBrush = SolidColor(cs.primary), singleLine = true)
}

/* ---------- hierarki objek: pohon group / klip, tersinkron dengan stage & timeline ---------- */

fun openHierarchy(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.openPanel(PanelSpec(.55f, fromDock = false) { HierarchyPanel(ed) })
}

@Composable
fun HierarchyPanel(ed: EditorState) {
    val cs = MaterialTheme.colorScheme
    val collapsed = remember { mutableStateListOf<String>() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                Text("Objects", fontSize = 22.sp, fontWeight = FontWeight(850), letterSpacing = (-.44).sp, maxLines = 1)
                StatusLine("Front to back · long-press to multi-select", true, false)
            }
            DoneBtn(ed)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 16.dp + navBottom()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val p = ed.project
            if (ed.rows.isEmpty()) Text("Nothing here yet", Modifier.padding(16.dp), color = cs.onSurfaceVariant, fontWeight = FontWeight(650))
            LevelRows(ed, p.tracks, 0, collapsed)
        }
    }
}

@Composable
private fun ColumnScope.LevelRows(ed: EditorState, rows: List<Track>, depth: Int, collapsed: MutableList<String>) {
    val kids = rows.flatMap { it.clips }.sortedBy { c -> rows.indexOfFirst { r -> r.clips.any { it.id == c.id } } }
    kids.forEach { c ->
        val id = c.id
        key(id) {
            val isG = c.isGroup; val open = id !in collapsed
            ObjRow(ed, id, depth, isG, open) { if (open) collapsed.add(id) else collapsed.remove(id) }
            if (isG) AnimatedVisibility(open, enter = expandVertically(), exit = shrinkVertically()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { LevelRows(ed, c.children, depth + 1, collapsed) }
            }
        }
    }
}

@Composable
private fun ObjRow(ed: EditorState, id: String, depth: Int, isGroup: Boolean, open: Boolean, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val picked = id in ed.selIds
    val direct = id in ed.selIds
    val name = ed.clipOf(id)?.let { c -> if (c.type == "text") c.tx!!.text.replace("\n", " ").ifBlank { "Text" } else c.name } ?: ""
    val hidden = hiddenOf(ed, id); val locked = lockedOf(ed, id)
    val rot by animateFloatAsState(if (open) 0f else -90f, m.bounce(1), label = "chev")
    val bg = if (direct) cs.primaryContainer else if (picked) cs.secondaryContainer else cs.surfaceContainer
    MorphSurface({
        if (ed.multiActive) ed.toggleSel(id) else { ed.goTo(id); ed.hap.click() }
    }, Modifier.fillMaxWidth().padding(start = (depth * 18).dp).height(56.dp), rest = if (direct) 16.dp else 22.dp, pressed = 12.dp, scale = .97f, color = bg,
        onLongClick = { if (ed.multiActive) ed.toggleSel(id) else { ed.selectIds(listOf(id)); ed.enterMulti() } }, align = Alignment.CenterStart) {
        Row(Modifier.padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isGroup) Box(Modifier.size(32.dp).graphicsLayer { rotationZ = rot }.clip(RoundedCornerShape(16.dp)).clickableNoRipple(onToggle), Alignment.Center) { Ic(Icons.Rounded.ExpandMore, size = 22.dp) }
            else Spacer(Modifier.width(4.dp))
            Ic(iconOf(ed, id), tint = if (direct) cs.onPrimaryContainer else cs.onSurfaceVariant, size = 22.dp)
            Text(name, Modifier.weight(1f).graphicsLayer { alpha = if (hidden) .45f else 1f }, fontSize = 15.sp, fontWeight = FontWeight(if (isGroup) 750 else 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IBtn(if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, { ed.setHiddenSel(listOf(id), !hidden) }, size = 40.dp, tint = if (hidden) cs.outline else null)
            IBtn(if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, { ed.setLockedSel(listOf(id), !locked) }, size = 40.dp, tint = if (locked) cs.tertiary else cs.outline)
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.then(Modifier.combinedClickable(interactionSource = null, indication = null, onClick = onClick))

/** Rename group dari breadcrumb (tahan chip). */
fun openRename(ed: EditorState, id: String) {
    if (ed.playing) ed.pause()
    ed.openPanel(PanelSpec(.3f, onClose = { ed.commit() }) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("Rename", fontSize = 18.sp, fontWeight = FontWeight(800)); Spacer(Modifier.height(12.dp)); NamePane(ed, id)
        }
    })
}
