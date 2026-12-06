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
    if (ed.project.isGroup(id)) { ed.selectIds(listOf(id)); openObjectPanel(ed) } else openInspector(ed, id)
}

/** Panel kontekstual untuk group terpilih atau beberapa objek terpilih (properti bersama, urutan layer, visibility, lock). */
fun openObjectPanel(ed: EditorState) {
    if (ed.selIds.isEmpty()) return
    if (ed.playing) ed.pause()
    ed.openPanel(PanelSpec(.52f, onClose = { ed.commit() }, fromDock = true) { ObjectPanel(ed) })
}

private fun iconOf(ed: EditorState, id: String): ImageVector {
    if (ed.project.isGroup(id)) return Icons.Rounded.Layers
    return when (ed.clipOf(id)?.type) { "text" -> Icons.Rounded.Title; "shape" -> Icons.Rounded.Category; else -> if (ed.clipOf(id)?.m?.kind == "image") Icons.Rounded.Image else Icons.Rounded.Movie }
}

private val OBJ_DEF = mapOf("x" to 0.0, "y" to 0.0, "s" to 1.0, "r" to 0.0, "o" to 1.0)
private val OBJ_SHORT = mapOf("x" to "Left–right", "y" to "Up–down", "s" to "Size", "r" to "Rotate", "o" to "Opacity")

@Composable
fun ObjectPanel(ed: EditorState) {
    val ids = ed.selIds
    if (ids.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val single = ids.singleOrNull()?.takeIf { ed.project.isGroup(it) }
    Column(Modifier.fillMaxSize()) {
        ObjHeader(ed, ids, single)
        if (single != null) GroupKeyStrip(ed, single)
        else Box(Modifier.padding(horizontal = 18.dp)) { StatusLine(if (ids.size > 1) "Group them to animate together" else "Edit values for the selection", false, false) }
        ObjBody(ed, ids, single)
    }
}

@Composable
private fun ObjHeader(ed: EditorState, ids: List<String>, single: String?) {
    val cs = MaterialTheme.colorScheme
    val title = if (single != null) (ed.project.group(single)?.name ?: "Group") else "${ids.size} objects"
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 7.dp)).background(cs.primaryContainer), Alignment.Center) { Ic(Icons.Rounded.Layers, tint = cs.onPrimaryContainer, size = 22.dp) }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val n = ed.project.expandClips(ids).size
            StatusLine(if (n == 1) "1 clip" else "$n clips", true, false)
        }
        HeadBtn(Icons.AutoMirrored.Rounded.Undo, { ed.undo() }, ed.canUndo, RoundedCornerShape(20.dp, 7.dp, 7.dp, 20.dp))
        HeadBtn(Icons.AutoMirrored.Rounded.Redo, { ed.redo() }, ed.canRedo, RoundedCornerShape(7.dp, 20.dp, 20.dp, 7.dp))
        DoneBtn(ed)
    }
}

/** Baris animasi untuk SATU group: prev / play / next / tombol keyframe (keyframe group memengaruhi seluruh anggotanya). */
@Composable
private fun GroupKeyStrip(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val times = ed.allKfObj(id); val prevT = times.lastOrNull { it < ed.t - .03 }; val nextT = times.firstOrNull { it > ed.t + .03 }
    val at = !ed.playing && times.any { abs(it - ed.t) < .04 }
    Column(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainerHigh).padding(start = 12.dp, end = 5.dp, top = 5.dp, bottom = 5.dp)) {
        val base = if (times.isEmpty()) "No keyframes yet" else if (at) "On keyframe" else "${times.size} keyframe" + (if (times.size > 1) "s" else "")
        StatusLine(if (ed.isAuto(id)) "$base · Auto" else base, times.isNotEmpty(), at)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            BarBtn(Icons.Rounded.ChevronLeft, RoundedCornerShape(22.dp, 8.dp, 8.dp, 22.dp), enabled = prevT != null) { prevT?.let { ed.animT(it) } }
            BarBtn(if (ed.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (ed.playing) RoundedCornerShape(14.dp) else RoundedCornerShape(22.dp), w = if (ed.playing) 60.dp else 52.dp, primary = true) { ed.toggle() }
            BarBtn(Icons.Rounded.ChevronRight, RoundedCornerShape(8.dp, 22.dp, 22.dp, 8.dp), enabled = nextT != null) { nextT?.let { ed.animT(it) } }
            KeyButton(at, Modifier.weight(1f).padding(start = 5.dp)) {
                if (ed.playing) ed.pause(); ed.keyObj(id)
                ed.allKfObj(id).any { abs(it - ed.t) < .04 }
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
    val tops = ed.project.topLevel(ids); return if (tops.isEmpty()) 0.0 else tops.map { ed.objVal(it, k) }.average()
}

@Composable
private fun ColumnScope.ObjBody(ed: EditorState, ids: List<String>, single: String?) {
    val cs = MaterialTheme.colorScheme
    val arrange = PROPS.map { d ->
        val moving = single != null && (ed.project.group(single)?.kf?.get(d.k)?.let { a -> a.any { abs(it.v - a[0].v) > 1e-6 } } ?: false)
        fun cur() = if (single != null) ed.objVal(single, d.k) else project0(ed, ids, d.k)
        RailItem(d.k, OBJ_SHORT[d.k] ?: d.l, d.icon, moving, slider = RailSlider({ cur() }, d.min, d.max, d.step, OBJ_DEF[d.k],
            { if (single != null) ed.setProp(single, d.k, it) else ed.setMulti(ids, d.k, it) }, { ed.commit() }, { d.f(cur()) })) {}
    }
    val manage = mutableListOf<RailItem>()
    manage += RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerPane(ed, ids) }
    manage += RailItem("vis", "Visible", Icons.Rounded.Visibility) { VisLockPane(ed, ids) }
    if (single != null) {
        manage += RailItem("pivot", "Pivot", Icons.Rounded.Anchor) { PivotPane(ed, single) }
        manage += RailItem("name", "Name", Icons.Rounded.Tune) { NamePane(ed, single) }
    }
    val all = arrange + manage
    var selKey by remember { mutableStateOf(arrange.first().key) }
    val idx = all.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    PropRail(all, idx, arrange.size) { selKey = all[it].key }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 16.dp + navBottom())) {
        androidx.compose.animation.AnimatedContent(idx, transitionSpec = {
            val f = targetState > initialState
            (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(320)) { if (f) it / 6 else -it / 6 } + fadeIn(androidx.compose.animation.core.tween(220, 60))) togetherWith
                (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(260)) { if (f) -it / 6 else it / 6 } + fadeOut(androidx.compose.animation.core.tween(110)))
        }, label = "objpane") { n -> Box(Modifier.padding(horizontal = 12.dp)) { all.getOrNull(n)?.content?.invoke() } }
    }
}

/* ---------- panel kecil: layer, visibility & lock, pivot, nama, anchor, durasi ---------- */

@Composable
internal fun LayerPane(ed: EditorState, ids: List<String>) {
    val rank = ids.mapNotNull { layerRank(ed.project, it) }.minOrNull(); val total = ed.project.tracks.size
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

private fun hiddenOf(ed: EditorState, id: String) = ed.clipOf(id)?.hidden ?: ed.project.group(id)?.hidden ?: false
private fun lockedOf(ed: EditorState, id: String) = ed.clipOf(id)?.locked ?: ed.project.group(id)?.locked ?: false

@Composable
internal fun VisLockPane(ed: EditorState, ids: List<String>) {
    val tops = ed.project.topLevel(ids)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow("Visible", tops.none { hiddenOf(ed, it) }) { v -> ed.setHiddenSel(tops, !v) }
        SwitchRow("Locked", tops.all { lockedOf(ed, it) } && tops.isNotEmpty()) { v -> ed.setLockedSel(tops, v) }
    }
}

@Composable
private fun PivotPane(ed: EditorState, id: String) {
    val g = ed.project.group(id) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DialPanel("Pivot left–right", Icons.Rounded.Anchor, g.ax.roundToInt().toString(), g.ax, -700.0, 700.0, 1.0, null,
            { v -> ed.live(ed.project.mapGroup(id) { setGroupPivot(it, v, it.ay) }) }, { ed.commit() })
        DialPanel("Pivot up–down", Icons.Rounded.Anchor, g.ay.roundToInt().toString(), g.ay, -1000.0, 1000.0, 1.0, null,
            { v -> ed.live(ed.project.mapGroup(id) { setGroupPivot(it, it.ax, v) }) }, { ed.commit() })
    }
}

@Composable
private fun NamePane(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val cur = ed.project.group(id)?.name ?: ""
    var name by remember(id) { mutableStateOf(cur) }
    LaunchedEffect(name) { if (name.isNotBlank() && name != (ed.project.group(id)?.name ?: name)) { kotlinx.coroutines.delay(600); ed.renameObj(id, name) } }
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

internal fun manageItems(ed: EditorState, id: String, c: Clip?): List<RailItem> = listOf(
    RailItem("anchor", "Anchor", Icons.Rounded.Anchor, (c?.ax ?: 0.0) != 0.0 || (c?.ay ?: 0.0) != 0.0) { AnchorPane(ed, id) },
    RailItem("time", "Time", Icons.Rounded.Timer) { DurationPane(ed, id) },
    RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerPane(ed, listOf(id)) },
    RailItem("vis", "Visible", Icons.Rounded.Visibility, c?.hidden == true || c?.locked == true) { VisLockPane(ed, listOf(id)) },
)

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
            if (p.tracks.isEmpty()) Text("Nothing here yet", Modifier.padding(16.dp), color = cs.onSurfaceVariant, fontWeight = FontWeight(650))
            LevelRows(ed, null, 0, collapsed)
        }
    }
}

/** Urutan tampil: yang paling depan (baris timeline teratas) di atas. */
private fun orderKey(p: Project, id: String) = layerRank(p, id) ?: Int.MAX_VALUE

@Composable
private fun ColumnScope.LevelRows(ed: EditorState, parent: String?, depth: Int, collapsed: MutableList<String>) {
    val p = ed.project
    val kids = p.childIds(parent).sortedBy { orderKey(p, it) }
    kids.forEach { id ->
        key(id) {
            val isG = p.isGroup(id); val open = id !in collapsed
            ObjRow(ed, id, depth, isG, open) { if (open) collapsed.add(id) else collapsed.remove(id) }
            if (isG) AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { LevelRows(ed, id, depth + 1, collapsed) }
            }
        }
    }
}

@Composable
private fun ObjRow(ed: EditorState, id: String, depth: Int, isGroup: Boolean, open: Boolean, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val picked = id in ed.selIds || (!isGroup && ed.isPicked(id))
    val direct = id in ed.selIds
    val name = ed.clipOf(id)?.let { c -> if (c.type == "text") c.tx!!.text.replace("\n", " ").ifBlank { "Text" } else c.name } ?: ed.project.group(id)?.name ?: ""
    val hidden = hiddenOf(ed, id); val locked = lockedOf(ed, id)
    val rot by animateFloatAsState(if (open) 0f else -90f, m.bounce(1), label = "chev")
    val bg = if (direct) cs.primaryContainer else if (picked) cs.secondaryContainer else cs.surfaceContainer
    MorphSurface({
        if (ed.multiActive) ed.toggleSel(id) else { ed.selectIds(listOf(id)); ed.hap.click() }
        ed.clipOf(id)?.let { c -> if (ed.t < c.start || ed.t > c.start + c.dur) ed.animT(c.start + min(.2, c.dur / 2)) }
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
