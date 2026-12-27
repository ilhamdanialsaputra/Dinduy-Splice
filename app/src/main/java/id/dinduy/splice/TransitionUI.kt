package id.dinduy.splice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import kotlin.math.*

/* =====================================================================================
 * TransitionUI.kt — pustaka transisi (kategori -> kisi) dan pengaturan parameternya.
 * Parameter dibaca otomatis dari tiap shader, jadi setiap transisi punya kontrolnya sendiri.
 * ===================================================================================== */

/** Ulangi potongan di sekitar transisi selama sheet transisi terbuka. */
@Composable
internal fun TransPreview(ed: EditorState, id: String, restart: Int) {
    LaunchedEffect(restart) {
        var ph = 0.0; var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }; ph += (now - last) / 1e9; last = now
            val cl = ed.clipOf(id) ?: break; val d = cl.trans?.dur ?: .6
            val s0 = max(0.0, cl.start - d / 2 - .6); val s1 = cl.start + d / 2 + .6; val len = s1 - s0 + .4
            ed.seekC(min(s1, s0 + ph % len))
        }
    }
}

private fun child(ed: EditorState, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = false, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content))

internal fun openTransLibrary(ed: EditorState, id: String, maxD: Double) = child(ed) { TransLibrary(ed, id, maxD) }

internal fun openTransSettings(ed: EditorState, id: String, maxD: Double) =
    ed.openChild(PanelSpec(.40f, fromDock = false, dp = SHEET_TOOL_DP, flat = true, morph = true, doneBack = true) { TransSettings(ed, id, maxD) })

/** Halaman kategori pustaka: tiap kartu memakai thumbnail transisi pertamanya. */
@Composable
private fun TransLibrary(ed: EditorState, id: String, maxD: Double) {
    val all = remember { FxAssets.transitions }
    val cats = remember { TR_CATEGORIES.map { it to trNamesIn(all, it) }.filter { it.second.isNotEmpty() } }
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Transitions") { StatusLine("${all.size} in library", false, false) }
        RailPage {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cats.chunked(3).forEachIndexed { r, row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEachIndexed { k, (cat, list) ->
                            Box(
                                Modifier.weight(1f).height(100.dp).popIn(r * 3 + k).melar().clip(RoundedCornerShape(20.dp))
                                    .clickable { ed.hap.tick(); child(ed) { TransCategory(ed, id, maxD, cat, list) } },
                            ) {
                                TransitionThumbImage(list.first(), Modifier.fillMaxSize())
                                PhotoLabel("$cat ${list.size}", Modifier.align(Alignment.BottomStart))
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransCategory(ed: EditorState, id: String, maxD: Double, cat: String, list: List<String>) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cur = c.trans?.type ?: "none"
    var restart by remember { mutableIntStateOf(0) }
    TransPreview(ed, id, restart)
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, cat) { StatusLine(transName(cur).ifEmpty { "${list.size} transitions" }, cur != "none", false) }
        RailPage {
            ThumbGrid(list.size, { list[it] }) { i ->
                val name = list[i]; val on = cur == GL_TR + name
                ThumbTile(spacedName(name), on, {
                    ed.hap.click()
                    // ketuk lagi transisi yang aktif = buka pengaturannya
                    if (on) openTransSettings(ed, id, maxD)
                    else { ed.modify(id) { it.copy(trans = Trans(GL_TR + name, it.trans?.dur ?: min(.8, maxD))) }; ed.commit(); restart++ }
                }) { TransitionThumbImage(name, Modifier.fillMaxSize()) }
            }
        }
    }
}

@Composable
private fun TransSettings(ed: EditorState, id: String, maxD: Double) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val tr = c.trans
    if (tr == null || !tr.type.startsWith(GL_TR)) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    var restart by remember { mutableIntStateOf(0) }
    TransPreview(ed, id, restart)

    fun trans(): Trans? = ed.clipOf(id)?.trans
    fun put(k: String, v: Double) { ed.modify(id) { x -> x.copy(trans = x.trans?.let { t -> t.copy(p = t.p + (k to v)) }) } }
    fun now(k: String, def: Double) = trans()?.p?.get(k) ?: def

    val items = ArrayList<RailItem>()
    items += dataSlider(ed, "dur", "Duration", Sym.Timer, .1, max(.2, maxD), .05, min(.8, maxD), { trans()?.dur ?: .8 },
        { v -> ed.modify(id) { x -> x.copy(trans = x.trans?.copy(dur = v)) } }) { String.format(java.util.Locale.US, "%.2fs", it) }
    items += RailItem("ease", "Easing", Sym.ShowChart) {
        ChipStrip(listOf("0" to "Linear", "1" to "Smooth", "2" to "Ease in", "3" to "Ease out"), now("_ease", 0.0).roundToInt().toString(),
            { put("_ease", it.toDouble()); ed.commit(); restart++ }, Modifier.weight(1f))
    }
    for (q in FxAssets.paramsOf(tr.type.removePrefix(GL_TR))) {
        val label = spacedName(q.name.replaceFirstChar { it.uppercase() }).replace('_', ' ')
        when {
            q.isColor -> items += RailItem("tp:${q.name}", label, Sym.Palette, tr.p.containsKey(q.name)) {
                val stored = trans()?.p?.get(q.name)
                val sel = stored?.toLong()?.toInt() ?: q.defColor()
                SwatchStrip((listOf(q.defColor()) + FX_SWATCHES).distinct(), sel, { argb -> put(q.name, argb.toDouble()); ed.commit(); restart++ }, Modifier.weight(1f))
            }
            q.isBool -> items += RailItem("tp:${q.name}", label, Sym.Tune, tr.p.containsKey(q.name)) {
                ChipStrip(listOf("0" to "Off", "1" to "On"), now(q.name, q.def[0]).roundToInt().toString(), { put(q.name, it.toDouble()); ed.commit(); restart++ }, Modifier.weight(1f))
            }
            else -> for (i in q.def.indices) {
                val k = q.key(i); val (lo, hi) = q.range(i)
                val suffix = if (q.def.size == 1) "" else " " + listOf("X", "Y", "Z", "W")[i]
                val step = if (q.isInt) 1.0 else if (hi - lo > 20) .5 else .01
                items += dataSlider(ed, "tp:$k", label + suffix, Sym.Tune, lo, hi, step, q.def[i], { now(k, q.def[i]) }, { put(k, it) }) { v ->
                    if (q.isInt) v.roundToInt().toString() else String.format(java.util.Locale.US, "%.2f", v)
                }
            }
        }
    }
    items += RailItem("reset", "Reset", Sym.Refresh) {
        Chip("Reset to default", { ed.modify(id) { x -> x.copy(trans = x.trans?.copy(p = emptyMap())) }; ed.commit(); restart++ }, height = 36.dp)
    }
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, spacedName(tr.type.removePrefix(GL_TR))) { StatusLine("Transition settings", true, false) }
        RailPage { RailOf(ed, "$id#tr#${tr.type}", items) }
    }
}
