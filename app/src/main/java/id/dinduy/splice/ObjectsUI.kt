@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
fun openObjectPanel(ed: EditorState, section: String = "xform") {
    if (ed.selIds.isEmpty()) return
    if (ed.playing) ed.pause()
    val single = ed.selIds.singleOrNull()?.let { ed.clipOf(it)?.isGroup == true } == true
    // ringkas: tinggi mengikuti isi (multi: header + rel; group tunggal: + baris keyframe), sama gaya dengan inspektur klip
    val spec = PanelSpec(.3f, onClose = { ed.commit() }, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { ObjectPanel(ed, section) }
    if (section == "arrange") spec.middle = {
        VisCapsule(ed, ed.selIds, if (!single) null else ({
            ed.openChild(PanelSpec(.3f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { ObjectPanel(ed, "arrange", 1, "Name") })
        }))
    }
    ed.openPanel(spec)
}

private fun iconOf(ed: EditorState, id: String): ImageVector {
    if (ed.clipOf(id)?.isGroup == true) return Sym.Layers
    return when (ed.clipOf(id)?.type) { "text" -> Sym.Title; "shape" -> Sym.Category; else -> if (ed.clipOf(id)?.m?.kind == "image") Sym.Image else Sym.Movie }
}

private val OBJ_DEF = mapOf("x" to 0.0, "y" to 0.0, "s" to 1.0, "r" to 0.0, "o" to 1.0)
private val OBJ_SHORT = mapOf("x" to "Left–right", "y" to "Up–down", "s" to "Size", "r" to "Rotate", "o" to "Opacity")

@Composable
fun ObjectPanel(ed: EditorState, section: String = "xform", group: Int? = null, groupTitle: String? = null) {
    val ids = ed.selIds
    if (ids.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val single = ids.singleOrNull()?.takeIf { ed.clipOf(it)?.isGroup == true }
    Column(Modifier.fillMaxSize()) {
        ObjHeader(ed, ids, single, section, groupTitle)
        ObjBody(ed, ids, single, section, group)
    }
}

@Composable
private fun ObjHeader(ed: EditorState, ids: List<String>, single: String?, section: String, groupTitle: String? = null) {
    val title = groupTitle ?: if (section == "arrange") "Arrange" else "Transform"
    SheetHeader(ed, title) {
        val n = ids.sumOf { ed.clipOf(it)?.let { c -> if (c.isGroup) c.leafCount() else 1 } ?: 0 }
        StatusLine(if (ids.size > 1 && single == null) "$n clips · select Group to animate together" else if (n == 1) "1 clip" else "$n clips", true, false)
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
private fun ColumnScope.ObjBody(ed: EditorState, ids: List<String>, single: String?, section: String, group: Int? = null) {
    // dipecah seperti inspektur klip: Transform (posisi & ukuran | putar & miring | opacity | pivot) dan Arrange (layer, visible & lock | nama)
    val (all, cuts) = if (section == "arrange") {
        grouped(
            listOf(
                RailItem("layer", "Layer", Sym.FlipToFront) { LayerControl(ed) },
                RailItem("vis", "Visible", Sym.Visibility) { VisLockControl(ed, ids) },
            ),
            if (single != null) listOf(RailItem("name", "Name", Sym.Tune) { NameControl(ed, single) }) else emptyList(),
        )
    } else {
        val xf = transformItems(ed, ids, single)
        val pivots = if (single != null) listOf(
            RailItem("pivx", "Pivot X", Sym.AlignHorizontalCenter, slider = RailSlider({ ed.clipOf(single)?.ax ?: 0.0 }, -700.0, 700.0, 1.0, null,
                { v -> ed.live(ed.project.mapClip(single) { setAnchor(it, v, it.ay, 0.0) }) }, { ed.commit() }, { (ed.clipOf(single)?.ax ?: 0.0).roundToInt().toString() })) {},
            RailItem("pivy", "Pivot Y", Sym.AlignVerticalCenter, slider = RailSlider({ ed.clipOf(single)?.ay ?: 0.0 }, -1000.0, 1000.0, 1.0, null,
                { v -> ed.live(ed.project.mapClip(single) { setAnchor(it, it.ax, v, 0.0) }) }, { ed.commit() }, { (ed.clipOf(single)?.ay ?: 0.0).roundToInt().toString() })) {},
        ) else emptyList()
        grouped(xf.take(5), xf.drop(5).take(4), xf.drop(9), pivots)
    }
    // Arrange: induk = empat tombol urutan layer (Visible / Lock / nama ada di kapsul bilah bawah)
    if (section == "arrange" && group == null) { ArrangeGrid(ed); return }
    // Wizard: induk = kartu tema, anak = rel satu tema (hanya tombol Kembali). Satu tema saja = langsung rel.
    val wg = wizGroups(all, cuts)
    if (group == null && wg.size >= 2) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom())) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.fillMaxSize()) {
                WizardHub(wg) { g -> ed.openChild(PanelSpec(.3f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { ObjectPanel(ed, section, g.index, g.title) }.also { it.wizIdx = g.index }) }
            }
        }
        return
    }
    val pick = if (group != null) wg.getOrNull(group) else null
    val railItems = pick?.items ?: all
    val railCuts = if (pick != null) emptyList() else cuts
    var selKey by remember(section, group) { mutableStateOf(railItems.first().key) }
    var open by remember { mutableStateOf(false) }
    val idx = railItems.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    // semua kontrol di dalam capsule rel (seragam dengan inspektur klip); tidak ada panel di bawahnya
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.fillMaxWidth()) { PageRailFrame("card${group ?: -1}", Modifier.fillMaxWidth()) { PropRail(railItems, idx, 0, open, { open = it }, railCuts) { selKey = railItems[it].key } } }
    }
}

/* ---------- panel kecil: layer, visibility & lock, pivot, nama, anchor, durasi ---------- */

@Composable
internal fun LayerPane(ed: EditorState, ids: List<String>) {
    val rank = ids.mapNotNull { layerRank(ed.project, it, ed.scope) }.minOrNull(); val total = ed.rows.size
    PaneCard {
        Text(if (rank != null) "Layer $rank of $total" else "Layer order", Modifier.padding(start = 4.dp, bottom = 8.dp), fontSize = 12.sp, fontWeight = FontWeight(700), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Front", { ed.layer("front") }, Modifier.weight(1f), Sym.FlipToFront)
            Chip("Back", { ed.layer("back") }, Modifier.weight(1f), Sym.FlipToBack)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Forward", { ed.layer("forward") }, Modifier.weight(1f), Sym.ArrowUpward)
            Chip("Backward", { ed.layer("backward") }, Modifier.weight(1f), Sym.ArrowDownward)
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
        DialPanel("Pivot left–right", Sym.AlignHorizontalCenter, g.ax.roundToInt().toString(), g.ax, -700.0, 700.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(id) { setAnchor(it, v, it.ay, 0.0) }) }, { ed.commit() })
        DialPanel("Pivot up–down", Sym.AlignVerticalCenter, g.ay.roundToInt().toString(), g.ay, -1000.0, 1000.0, 1.0, null,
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
        textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 18.sp, fontWeight = FontWeight(650)), cursorBrush = SolidColor(cs.primary), singleLine = true)
}

/** Chip tambahan untuk inspektur klip tunggal: Anchor, Time (durasi), Layer, Visible/Lock. */
@Composable
internal fun AnchorPane(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DialPanel("Anchor left–right", Sym.Anchor, c.ax.roundToInt().toString(), c.ax, -700.0, 700.0, 1.0, 0.0, { ed.setAnchorOf(id, it, c.ay) }, { ed.commit() })
        DialPanel("Anchor up–down", Sym.Anchor, c.ay.roundToInt().toString(), c.ay, -1000.0, 1000.0, 1.0, 0.0, { ed.setAnchorOf(id, c.ax, it) }, { ed.commit() })
    }
}

@Composable
internal fun DurationPane(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    val mx = if (c.type == "media") maxDurOf(c).coerceIn(.2, 3600.0) else 600.0
    DialPanel("Duration", Sym.Timer, fmtKfTime(c.dur), c.dur.coerceIn(.2, mx), .2, max(.4, mx), .1, null, { ed.setDuration(id, it) }, { ed.commit() })
}

internal fun manageItems(ed: EditorState, id: String, c: Clip?): List<RailItem> {
    val mx = if (c != null && c.type == "media") maxDurOf(c).coerceIn(.2, 3600.0) else 600.0
    if (c != null && c.isAudioOnly) return listOf(
        RailItem("time", "Time", Sym.Timer, slider = RailSlider({ (ed.clipOf(id)?.dur ?: .2).coerceIn(.2, mx) }, .2, max(.4, mx), .1, null,
            { v -> ed.setDuration(id, v) }, { ed.commit() }, { fmtKfTime(ed.clipOf(id)?.dur ?: .2) })) {},
        RailItem("lock", "Lock", Sym.Lock, c.locked) { VisLockControl(ed, listOf(id)) },
    )
    return listOf(
        RailItem("ax", "Anchor X", Sym.Anchor, (c?.ax ?: 0.0) != 0.0, slider = RailSlider({ ed.clipOf(id)?.ax ?: 0.0 }, -700.0, 700.0, 1.0, 0.0,
            { v -> ed.setAnchorOf(id, v, ed.clipOf(id)?.ay ?: 0.0) }, { ed.commit() }, { (ed.clipOf(id)?.ax ?: 0.0).roundToInt().toString() })) {},
        RailItem("ay", "Anchor Y", Sym.Anchor, (c?.ay ?: 0.0) != 0.0, slider = RailSlider({ ed.clipOf(id)?.ay ?: 0.0 }, -1000.0, 1000.0, 1.0, 0.0,
            { v -> ed.setAnchorOf(id, ed.clipOf(id)?.ax ?: 0.0, v) }, { ed.commit() }, { (ed.clipOf(id)?.ay ?: 0.0).roundToInt().toString() })) {},
        RailItem("time", "Time", Sym.Timer, slider = RailSlider({ (ed.clipOf(id)?.dur ?: .2).coerceIn(.2, mx) }, .2, max(.4, mx), .1, null,
            { v -> ed.setDuration(id, v) }, { ed.commit() }, { fmtKfTime(ed.clipOf(id)?.dur ?: .2) })) {},
        RailItem("layer", "Layer", Sym.FlipToFront) { LayerControl(ed) },
        RailItem("vis", "Visible", Sym.Visibility, c?.hidden == true || c?.locked == true) { VisLockControl(ed, listOf(id)) },
    )
}

/* ---------- sheet Arrange: empat tombol besar + kapsul Visible / Lock di bilah bawah ---------- */

@Composable
internal fun ColumnScope.ArrangeGrid(ed: EditorState) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val tools = listOf(
        Triple("front", "To front", Sym.FlipToFront), Triple("forward", "Forward", Sym.ArrowUpward),
        Triple("back", "To back", Sym.FlipToBack), Triple("backward", "Backward", Sym.ArrowDownward),
    )
    MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tools.chunked(2).forEachIndexed { r, pair ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEachIndexed { k, t ->
                        Column(
                            Modifier.weight(1f).fillMaxHeight().popIn(r * 2 + k).melar().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHigh)
                                .clickable { hap.tick(); ed.layer(t.first) },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            Ic(t.third, tint = cs.onSurface, size = 24.dp)
                            Text(t.second, Modifier.padding(top = 4.dp), color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** Kapsul di antara Batal dan Selesai: tampil / sembunyi, kunci, dan (khusus group) ganti nama. Klip audio hanya punya kunci. */
@Composable
internal fun VisCapsule(ed: EditorState, ids: List<String>, onRename: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val tops = ids.distinct()
    if (tops.isEmpty()) return
    val audio = tops.all { ed.clipOf(it)?.isAudioOnly == true }
    val vis = tops.none { hiddenOf(ed, it) }; val lk = tops.all { lockedOf(ed, it) }
    // satu lebar untuk semua jenis (media, shape, grup, sound): mengisi celah yang ada, jarak ke tombol kiri / kanan dijaga bilah
    androidx.compose.foundation.layout.BoxWithConstraints(contentAlignment = Alignment.Center) {
        val w = maxWidth.coerceAtMost(148.dp)
        Row(Modifier.width(w).height(48.dp).clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!audio) Row(
                Modifier.weight(1f).height(40.dp).melar().clip(RoundedCornerShape(20.dp)).background(if (vis) cs.primary else Color.Transparent)
                    .clickable { ed.setHiddenSel(tops, vis) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                val ink = if (vis) cs.onPrimary else cs.onSurface
                Ic(if (vis) Sym.Visibility else Sym.VisibilityOff, tint = ink, size = 20.dp)
                if (onRename == null && w >= 140.dp) Text(if (vis) "Visible" else "Hidden", Modifier.padding(start = 6.dp), color = ink, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
            val lockW = if (audio || onRename != null) Modifier.weight(1f) else Modifier.width(40.dp)
            Row(
                lockW.height(40.dp).melar().clip(RoundedCornerShape(20.dp)).background(if (lk) cs.primary else Color.Transparent)
                    .clickable { ed.setLockedSel(tops, !lk) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
            ) {
                val ink = if (lk) cs.onPrimary else cs.onSurface
                Ic(if (lk) Sym.Lock else Sym.LockOpen, tint = ink, size = 20.dp)
                if (audio) Text(if (lk) "Locked" else "Unlocked", Modifier.padding(start = 8.dp), color = ink, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
            if (onRename != null) Box(Modifier.weight(1f).height(40.dp).melar().clip(RoundedCornerShape(20.dp)).clickable { hap.tick(); onRename() }, Alignment.Center) {
                Ic(Sym.Edit, tint = cs.onSurface, size = 20.dp)
            }
        }
    }
}

/* ---------- kontrol mini di dalam capsule rel: layer, visible & lock, nama ---------- */

@Composable
internal fun RowScope.LayerControl(ed: EditorState) {
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Capsule(Sym.FlipToFront, "To front", "Above everything", false) { ed.layer("front") }
        Capsule(Sym.FlipToBack, "To back", "Below everything", false) { ed.layer("back") }
        Capsule(Sym.ArrowUpward, "Forward", "Up one layer", false) { ed.layer("forward") }
        Capsule(Sym.ArrowDownward, "Backward", "Down one layer", false) { ed.layer("backward") }
    }
}

@Composable
internal fun RowScope.VisLockControl(ed: EditorState, ids: List<String>) {
    val tops = ids.distinct()
    val vis = tops.none { hiddenOf(ed, it) }; val lk = tops.all { lockedOf(ed, it) } && tops.isNotEmpty()
    IBtn(if (vis) Sym.Visibility else Sym.VisibilityOff, { ed.setHiddenSel(tops, vis) }, sel = vis, size = 44.dp)
    IBtn(if (lk) Sym.Lock else Sym.LockOpen, { ed.setLockedSel(tops, !lk) }, sel = lk, size = 44.dp)
}

@Composable
internal fun RowScope.NameControl(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val cur = ed.clipOf(id)?.name ?: ""
    var name by remember(id) { mutableStateOf(cur) }
    LaunchedEffect(name) { if (name.isNotBlank() && name != (ed.clipOf(id)?.name ?: name)) { kotlinx.coroutines.delay(600); ed.renameObj(id, name) } }
    BasicTextField(name, { name = it.take(32) }, Modifier.weight(1f),
        textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(650)), cursorBrush = SolidColor(cs.primary), singleLine = true)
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
            if (isGroup) Box(Modifier.size(32.dp).graphicsLayer { rotationZ = rot }.clip(RoundedCornerShape(16.dp)).clickableNoRipple(onToggle), Alignment.Center) { Ic(Sym.ExpandMore, size = 22.dp) }
            else Spacer(Modifier.width(4.dp))
            Ic(iconOf(ed, id), tint = if (direct) cs.onPrimaryContainer else cs.onSurfaceVariant, size = 22.dp)
            Text(name, Modifier.weight(1f).graphicsLayer { alpha = if (hidden) .45f else 1f }, fontSize = 15.sp, fontWeight = FontWeight(if (isGroup) 750 else 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IBtn(if (hidden) Sym.VisibilityOff else Sym.Visibility, { ed.setHiddenSel(listOf(id), !hidden) }, size = 40.dp, tint = if (hidden) cs.outline else null)
            IBtn(if (locked) Sym.Lock else Sym.LockOpen, { ed.setLockedSel(listOf(id), !locked) }, size = 40.dp, tint = if (locked) cs.tertiary else cs.outline)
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
