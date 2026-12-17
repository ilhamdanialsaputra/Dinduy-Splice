package id.dinduy.splice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min

/* =====================================================================================
 * ClipboardUI.kt — sheet "Attributes" (Paste attributes).
 *
 * Bahasa yang sama dengan wizard (Wizard.kt): sheet induk berisi kartu lebar bertema (ikon dalam cakram, judul, keterangan).
 * Bedanya hanya satu: kartu di sini tidak membuka sheet anak, melainkan LANGSUNG menempelkan kategori itu ke klip terpilih
 * (satu langkah undo). Sheet tetap terbuka, kartu yang sudah ditempel berubah warna (sama seperti titik "sudah diubah" di kartu wizard),
 * jadi beberapa kategori bisa ditempel berurutan lalu Selesai.
 * Keterangan kartu dibaca dari klip sumber di clipboard, jadi user melihat APA yang akan ditempel sebelum mengetuk.
 * ===================================================================================== */

private class AttrCardDef(val kind: String, val icon: ImageVector, val title: String, val hint: String, val ok: Boolean)

private fun attrCards(src: Clip): List<AttrCardDef> {
    val names = effectNames(src); val n = keyframeCount(src)
    return listOf(
        AttrCardDef(ATTR_EFFECTS, Sym.AutoAwesome, "Effects", if (names.isEmpty()) "Nothing to paste" else names.joinToString(" · "), names.isNotEmpty()),
        AttrCardDef(ATTR_TRANSFORM, Sym.OpenInFull, "Transform", if (src.isAudioOnly) "Nothing to paste" else "Position · Size · Rotate · Skew · Opacity · Anchor", !src.isAudioOnly),
        AttrCardDef(ATTR_KEYFRAMES, Sym.Keyframe, "Keyframes", if (n == 0) "No keyframes" else if (n == 1) "1 keyframe" else "$n keyframes", n > 0),
    )
}

/** Buka sheet Attributes untuk klip / group terpilih (satu atau banyak). Butuh klip di clipboard. */
fun openAttrPaste(ed: EditorState) {
    if (Pasteboard.clips.isEmpty()) { Toasts.show("Copy a clip first"); ed.hap.tick(); return }
    val ids = ed.selIds.filter { ed.clipOf(it) != null }; if (ids.isEmpty()) return
    if (ed.playing) ed.pause()
    val one = ids.singleOrNull()?.let { ed.clipOf(it) }
    // transform pada klip beranimasi = auto-keyframe di playhead: playhead harus di dalam klip (sama seperti membuka inspektur)
    if (one != null && (ed.tc < one.start || ed.tc > one.start + one.dur)) ed.seekC(one.start + min(.5, one.dur / 2))
    ed.railOpen = false
    ed.openPanel(PanelSpec(.34f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { AttrPastePanel(ed) })
    if (one != null && !one.isGroup) ed.lockId = one.id
}

@Composable
fun AttrPastePanel(ed: EditorState) {
    val cs = MaterialTheme.colorScheme
    val src = ed.attrSource
    if (src == null || ed.selIds.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cards = remember(src) { attrCards(src) }
    var done by remember { mutableStateOf(setOf<String>()) }
    val hap = LocalHaptics.current
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Attributes") {}
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            // tinggi dan jarak sama dengan WizardHub 1-3 tema (kartu lebar bertumpuk), jadi sheet tidak terasa lain dari wizard lain
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cards.forEachIndexed { i, d ->
                    AttrCard(d, i, d.kind in done, Modifier.weight(1f).fillMaxWidth()) {
                        hap.tick()
                        if (ed.pasteAttr(d.kind)) done = done + d.kind
                    }
                }
                Text(
                    "From “${src.name.ifBlank { "Clip" }}”", Modifier.fillMaxWidth(), color = cs.onSurfaceVariant, fontSize = 12.sp,
                    fontWeight = FontWeight(650), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun AttrCard(d: AttrCardDef, i: Int, done: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier.popIn(i).melar().graphicsLayer { alpha = if (d.ok) 1f else .42f }
            .clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHigh)
            .clickable(enabled = d.ok) { onTap() }.padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), Alignment.Center) {
            Box(Modifier.matchParentSize().clip(CircleShape).background(if (done) cs.primaryContainer else cs.surfaceContainerHighest))
            Ic(d.icon, tint = if (done) cs.onPrimaryContainer else cs.onSurface, size = 22.dp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(d.title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(d.hint, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Ic(if (done) Sym.Check else Sym.ContentPaste, tint = if (done) cs.primary else cs.onSurfaceVariant, size = 22.dp)
    }
}
