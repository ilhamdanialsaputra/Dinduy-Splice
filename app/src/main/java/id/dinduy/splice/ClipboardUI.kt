package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* =====================================================================================
 * ClipboardUI.kt — sheet "Attributes" (Paste attributes) dan sheet pilihan properti untuk paste titik keyframe.
 *
 * Satu bahasa untuk semuanya: DAFTAR PILIHAN yang lega (baris datar, lingkaran centang, judul + satu baris keterangan) dan satu tombol
 * Paste besar di dasar. Tidak ada kartu bertumpuk; yang tidak relevan untuk sumber disembunyikan, bukan diredupkan.
 *
 *   Salin > 1 klip   : sheet induk = PILIH KLIP SUMBER ([AttrSourcePanel]); ketuk satu = sheet anak daftar atribut ([AttrPanel]).
 *   Salin 1 klip     : langsung [AttrPanel].
 *   Paste titik key  : bila salinan memuat > 1 atribut, [KeyPastePanel] menanyakan atribut mana yang ikut.
 *
 * Atribut = kelompok properti yang membawa nilai + keyframe-nya sekaligus (lihat Clipboard.kt). Setelah Paste, sheet menutup sendiri;
 * konfirmasinya dari getaran + [Flash] besar di tengah layar.
 * ===================================================================================== */

/** Satu baris pilihan. [accent] = keterangan diwarnai (beranimasi). [section] = judul kelompok kecil di atasnya (null = tanpa kelompok). */
internal class PickRow(val id: String, val section: String?, val title: String, val hint: String, val accent: Boolean)

/** Buka sheet Attributes untuk klip / group terpilih (satu atau banyak). Butuh klip di clipboard. */
fun openAttrPaste(ed: EditorState) {
    if (Pasteboard.clips.isEmpty()) { Toasts.show("Copy a clip first"); ed.hap.tick(); return }
    val ids = ed.selIds.filter { ed.clipOf(it) != null }; if (ids.isEmpty()) return
    if (ed.playing) ed.pause()
    val one = ids.singleOrNull()?.let { ed.clipOf(it) }
    val many = Pasteboard.clips.size > 1
    if (!many) Pasteboard.src = 0
    ed.railOpen = false
    ed.openPanel(PanelSpec(.34f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_ATTR_DP, flat = true, morph = true) {
        if (many) AttrSourcePanel(ed) else AttrPanel(ed)
    })
    if (one != null && !one.isGroup) ed.lockId = one.id
}

/** Buka sheet pilihan atribut untuk paste titik keyframe (dipanggil [EditorState.pasteKeySel] bila salinan memuat > 1 atribut). */
fun openKeyPaste(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(PanelSpec(.34f, fromDock = true, dp = SHEET_ATTR_DP, flat = true, morph = true) { KeyPastePanel(ed) })
}

private fun kindIcon(c: Clip): ImageVector = when {
    c.isGroup -> Sym.Layers
    c.type == "text" -> Sym.TextFields
    c.type == "shape" -> Sym.Category
    c.m?.kind == "video" -> Sym.Videocam
    c.m?.kind == "audio" -> Sym.MusicNote
    c.m?.kind == "image" -> Sym.Image
    else -> Sym.Movie
}

/* ================= pilih klip sumber ================= */

@Composable
fun AttrSourcePanel(ed: EditorState) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val items = Pasteboard.clips
    if (items.isEmpty() || ed.selIds.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Attributes") {}
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 22.dp), Alignment.CenterStart) {
                    Text("Use the attributes of which clip?", color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items.forEachIndexed { i, cp ->
                        val c = cp.clip
                        Row(
                            Modifier.fillMaxWidth().height(64.dp).melar().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHigh)
                                .clickable {
                                    hap.click(); Pasteboard.src = i
                                    ed.openChild(PanelSpec(.34f, fromDock = true, dp = SHEET_ATTR_DP, flat = true, morph = true) { AttrPanel(ed) })
                                }.padding(start = 12.dp, end = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(40.dp).clip(CircleShape).background(cs.surfaceContainerHighest), Alignment.Center) { Ic(kindIcon(c), tint = cs.onSurface, size = 22.dp) }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(clipLabel(c), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    String.format(java.util.Locale.US, "%.1fs", c.dur) + if (isArmed(c)) " · Animated" else "",
                                    color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1,
                                )
                            }
                            Ic(Sym.ChevronRight, tint = cs.onSurfaceVariant, size = 22.dp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

/* ================= pilih atribut ================= */

@Composable
fun AttrPanel(ed: EditorState) {
    val src = ed.attrSource
    val dests = ed.selIds.mapNotNull { ed.clipOf(it) }
    if (src == null || dests.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    // hanya yang dimiliki sumber DAN bisa menempel di setidaknya satu klip tujuan; sisanya tidak ditampilkan sama sekali
    val rows = remember(src, ed.selIds.toList()) { attrRows(src).filter { r -> dests.any { attrFits(it, r.def.id) } } }
    val have = rows.map { it.def.id }.toSet()
    val picked = Pasteboard.attrPick.filter { it in have }.toSet()
    val animShown = rows.any { it.animated } || dests.any { isArmed(it) }
    PickSheet(
        ed, "Attributes", "From ${clipLabel(src)}",
        rows.map { PickRow(it.def.id, it.def.section, it.def.title, it.hint, it.animated) }, picked, { Pasteboard.attrPick = it },
        { n -> if (n == 1) "Paste 1 attribute" else "Paste $n attributes" },
        if (animShown) Pasteboard.anim else null, { Pasteboard.anim = it },
    ) { if (ed.pasteAttrSel(picked, Pasteboard.anim)) ed.closePanel() }
}

/* ================= pilih atribut untuk paste titik keyframe ================= */

@Composable
fun KeyPastePanel(ed: EditorState) {
    val kc = Pasteboard.keys
    if (kc == null || ed.kfModeId == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val groups = kc.groups
    val rows = groups.map { g -> val n = kc.times(g); PickRow(g, null, attrTitle(g), if (n == 1) "1 keyframe" else "$n keyframes", true) }
    val picked = (Pasteboard.keyPick ?: groups.toSet()).filter { it in groups }.toSet()
    PickSheet(
        ed, "Paste", "Keyframes from ${kc.from}", rows, picked, { Pasteboard.keyPick = it },
        { n -> if (n == 1) "Paste 1 property" else "Paste $n properties" }, null, {},
    ) { if (ed.pasteKeysOnly(picked)) ed.closePanel() }
}

/* ================= kerangka bersama ================= */

/**
 * Kerangka daftar pilihan: keterangan sumber + "Select all" di atas, daftar yang bisa digulir, lalu bilah bawah (chip Keyframes bila relevan + tombol Paste besar).
 * [anim] null = chip disembunyikan. Tombol mati bila tidak ada yang tercentang.
 */
@Composable
private fun PickSheet(
    ed: EditorState, title: String, caption: String, rows: List<PickRow>, picked: Set<String>, onPicked: (Set<String>) -> Unit,
    action: (Int) -> String, anim: Boolean?, onAnim: (Boolean) -> Unit, onConfirm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, title) {}
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(34.dp).padding(start = 22.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(caption, Modifier.weight(1f), color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (rows.size > 1) {
                        val all = picked.size >= rows.size
                        Text(
                            if (all) "Clear" else "Select all",
                            Modifier.clip(RoundedCornerShape(12.dp)).clickable { hap.click(); onPicked(if (all) emptySet() else rows.map { it.id }.toSet()) }.padding(horizontal = 10.dp, vertical = 6.dp),
                            color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1,
                        )
                    }
                }
                if (rows.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp), Alignment.Center) {
                        Text("Nothing in this clip fits the selection", color = cs.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(600), textAlign = TextAlign.Center)
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                        var last: String? = null
                        for (r in rows) {
                            val sec = r.section
                            if (sec != null && sec != last) { MiniCap(sec); last = sec }
                            PickItem(r, r.id in picked) { hap.click(); onPicked(if (r.id in picked) picked - r.id else picked + r.id) }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (anim != null) {
                        val fg = if (anim) cs.onPrimaryContainer else cs.onSurfaceVariant
                        Row(
                            Modifier.height(52.dp).melar().clip(RoundedCornerShape(26.dp)).background(if (anim) cs.primaryContainer else cs.surfaceContainerHigh)
                                .clickable { hap.click(); onAnim(!anim) }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Ic(Sym.Keyframe, tint = fg, size = 20.dp); Spacer(Modifier.width(8.dp))
                            Text(if (anim) "Keyframes" else "Values only", color = fg, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                        }
                    }
                    val on = picked.isNotEmpty()
                    val fg = if (on) cs.onPrimary else cs.onSurfaceVariant
                    Box(
                        Modifier.weight(1f).height(52.dp).melar().clip(RoundedCornerShape(26.dp)).background(if (on) cs.primary else cs.surfaceContainerHigh)
                            .clickable { if (on) onConfirm() else { hap.tick(); Toasts.show("Pick what to paste") } },
                        Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Ic(Sym.ContentPaste, tint = fg, size = 22.dp); Spacer(Modifier.width(8.dp))
                            Text(if (on) action(picked.size) else "Paste", color = fg, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/** Satu baris pilihan: lingkaran centang, judul, satu baris keterangan. Terpilih = latar halus + lingkaran terisi. */
@Composable
private fun PickItem(r: PickRow, on: Boolean, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.surfaceContainerHigh else cs.surfaceContainerHigh.copy(alpha = 0f), tween(140), label = "pick-bg")
    val fill by animateColorAsState(if (on) cs.primary else cs.primary.copy(alpha = 0f), tween(140), label = "pick-fill")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 58.dp).melar().clip(RoundedCornerShape(20.dp)).background(bg).clickable { onTap() }.padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(fill).border(2.dp, if (on) cs.primary else cs.outlineVariant, CircleShape), Alignment.Center) {
            if (on) Ic(Sym.Check, tint = cs.onPrimary, size = 16.dp)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(r.title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.hint, color = if (r.accent) cs.primary else cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
