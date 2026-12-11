package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.*

/* =====================================================================================
 * EffectsUI.kt — sheet tumpukan efek: baris kartu (urutan, mata, tambah) + PropRail untuk
 * parameter efek terpilih. Komponen slider sama dengan inspektur lain.
 * ===================================================================================== */

private val CHIP_W = 124.dp
private val CHIP_GAP = 6.dp

/** PropDef untuk parameter efek (dipakai rel dan halaman Motion curve). */
internal fun efxPropDef(c: Clip, k: String): PropDef? {
    val p = efxParam(c, k) ?: return null
    return PropDef(k, p.label, p.min, p.max, p.step, efxParamIcon(p.k)) { v ->
        when (p.k) {
            "rad" -> v.roundToInt().toString()
            "br" -> (v * 100).roundToInt().toString()
            else -> (v * 100).roundToInt().toString() + "%"
        }
    }
}

private fun efxParamIcon(k: String) = when (k) { "rad" -> Icons.Rounded.BlurOn; "br" -> Icons.Rounded.LightMode; else -> Icons.Rounded.Contrast }
private fun efxIcon(type: String) = if (type == EFX_BLUR) Icons.Rounded.BlurOn else Icons.Rounded.LightMode

private fun efxAllowed(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

private fun efxEdit(ed: EditorState, id: String, f: (Clip) -> Clip) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id, f); ed.hap.click(); ed.commit()
}

/** Buka sheet efek untuk klip media / teks / shape / group. */
fun openEffects(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = 376f, flat = true, morph = true) { EffectsPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

@Composable
fun EffectsPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var selId by remember(id) { mutableStateOf(ed.inspSel["$id#efx"]) }
    var adding by remember(id) { mutableStateOf(false) }
    val cur = c.efx.firstOrNull { it.id == selId } ?: c.efx.firstOrNull()
    fun select(e: String) { selId = e; ed.inspSel["$id#efx"] = e }

    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, c.name, Icons.Rounded.AutoAwesome)
        KeyStrip(ed, id)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 18.dp + navBottom()), Alignment.Center) {
            // baris efek + rel = SATU bagian morph "rail": tumbuh dari capsule dock dan ikut ke halaman kurva bersama-sama
            val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
            MorphPart(sch, "rail", true, Modifier.fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    EffectRow(ed, id, c, cur?.id, adding || c.efx.isEmpty(), { select(it); adding = false }, { adding = !adding }) { type ->
                        if (c.efx.size >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects")
                        else {
                            val nid = uid("e")
                            efxEdit(ed, id) { addEfx(it, type, nid) }
                            select(nid); adding = false
                        }
                    }
                    // tinggi tetap (label + capsule rel), supaya tidak melompat saat daftar masih kosong
                    Box(Modifier.fillMaxWidth().height(86.dp * LocalSheetScale.current), Alignment.Center) {
                        if (cur == null) Text("Pick an effect to start", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(650))
                        else key(cur.id) { EffectRail(ed, id, c, cur) }
                    }
                }
            } }
        }
    }
}

/** Tumbuh bergiliran saat sheet naik, rumus yang sama dengan tile PropRail. */
private fun Modifier.efxGrow(ch: MorphChannel?, i: Int): Modifier = graphicsLayer {
    val gm = ch?.grow("rail") ?: 1f
    if (gm < 1f) {
        val dly = minOf(i, 7) * .05f; val q = sstep(0f, 1f, ((gm - dly) / (1f - dly)).coerceIn(0f, 1f)); val k = .55f + .45f * q
        scaleX = k; scaleY = k; alpha = q
    }
}

@Composable
private fun EffectRail(ed: EditorState, id: String, c: Clip, e: Effect) {
    val items = ArrayList<RailItem>()
    efxDef(e.type)?.params?.forEach { p ->
        val k = efxKey(e.id, p.k)
        efxPropDef(c, k)?.let { items += propItem(ed, id, it, c) }
    }
    items += RailItem("remove", "Remove", Icons.Rounded.Delete, false) {
        Text("Remove effect", Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        IBtn(Icons.Rounded.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, sel = true, size = 40.dp)
    }
    val ik = "$id#efx#${e.id}"
    var selKey by remember { mutableStateOf(ed.inspSel[ik] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    PropRail(items, idx, items.size - 1, ed.railOpen, { ed.railOpen = it }) { selKey = items[it].key; ed.inspSel[ik] = selKey }
}

/** Baris efek: kiri diterapkan lebih dulu. Tekan lama lalu geser untuk mengurutkan. Mode tambah mengganti isi dengan pilihan jenis. */
@Composable
private fun EffectRow(
    ed: EditorState, id: String, c: Clip, selected: String?, adding: Boolean,
    onSelect: (String) -> Unit, onToggleAdd: () -> Unit, onAdd: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sch = LocalSheetMorph.current
    val stride = with(LocalDensity.current) { (CHIP_W + CHIP_GAP).toPx() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragX by remember { mutableFloatStateOf(0f) }

    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (c.efx.isNotEmpty()) Box(
            Modifier.padding(end = CHIP_GAP).size(44.dp).efxGrow(sch, 0).clip(CircleShape).background(cs.primaryContainer).clickable { ed.hap.tick(); onToggleAdd() },
            Alignment.Center,
        ) { Ic(if (adding) Icons.Rounded.Close else Icons.Rounded.Add, tint = cs.onPrimaryContainer, size = 24.dp) }

        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), verticalAlignment = Alignment.CenterVertically) {
            if (adding) EFX_DEFS.forEachIndexed { i, d -> Chip(d.name, { onAdd(d.type) }, Modifier.efxGrow(sch, i + 1), icon = efxIcon(d.type), height = 44.dp) }
            else c.efx.forEachIndexed { i, e ->
                key(e.id) {
                    val on = e.id == selected
                    val dragging = dragId == e.id
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "efx-bg")
                    val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "efx-fg")
                    Row(
                        Modifier.width(CHIP_W).height(44.dp).zIndex(if (dragging) 1f else 0f).efxGrow(sch, i + 1)
                            .graphicsLayer { if (dragging) { translationX = dragX; scaleX = 1.06f; scaleY = 1.06f } }
                            .clip(RoundedCornerShape(if (on) 22.dp else 14.dp)).background(bg)
                            .pointerInput(e.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { if (efxAllowed(ed, id)) { dragId = e.id; dragX = 0f; ed.hap.click(); onSelect(e.id) } },
                                    onDrag = drag@{ ch, d ->
                                        if (dragId != e.id) return@drag
                                        ch.consume(); dragX += d.x
                                        val list = ed.clipOf(id)?.efx ?: return@drag
                                        val i = list.indexOfFirst { it.id == e.id }
                                        val step = if (dragX > stride / 2 && i < list.size - 1) 1 else if (dragX < -stride / 2 && i > 0) -1 else 0
                                        if (step != 0) { ed.modify(id) { moveEfx(it, e.id, i + step) }; dragX -= step * stride; ed.hap.tick() }
                                    },
                                    onDragEnd = { dragId = null; dragX = 0f; ed.commit() },
                                    onDragCancel = { dragId = null; dragX = 0f; ed.commit() },
                                )
                            }
                            .clickable { ed.hap.tick(); onSelect(e.id) }
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            efxDef(e.type)?.name ?: e.type, Modifier.weight(1f).graphicsLayer { alpha = if (e.on) 1f else .45f },
                            color = fg, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Box(Modifier.size(36.dp).clip(CircleShape).clickable { efxEdit(ed, id) { toggleEfx(it, e.id) } }, Alignment.Center) {
                            Ic(if (e.on) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, tint = fg, size = 20.dp)
                        }
                    }
                }
            }
        }
    }
}
