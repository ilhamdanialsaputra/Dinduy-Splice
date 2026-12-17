package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/* =====================================================================================
 * ClipboardUI.kt — Paste: SATU tombol di dock, bercabang dua.
 *
 *   Dock "Paste"
 *     tanpa klip tujuan  -> langsung tempel sebagai klip baru (hanya itu artinya)
 *     ada klip tujuan    -> sheet "Paste" ([PasteChoicePanel]): dua kartu besar
 *         Clip        -> klip baru di playhead (langsung, sheet menutup)
 *         Attributes  -> sheet anak [AttrPanel]: ubin atribut, pilih, tombol "Paste" di bilah bawah
 *
 * Aturan atribut (tidak ada mode ganda): atribut yang ditempel menjadi SAMA dengan sumbernya. Bila sumber beranimasi (ubin bertanda berlian)
 * keyframe-nya ikut; bila diam, nilainya. Tidak ada pilihan "values only": nilai dari keyframe MANA tidak pernah jelas. Untuk menempel
 * keyframe tertentu, pakai mode Keys (pilih titiknya sendiri, Copy, Paste di playhead; lihat [KeyPastePanel]).
 *
 * Tombol aksi ada di bilah bawah sheet (SheetAction), menggantikan "Selesai": tidak ada dua tombol bawah yang bertumpuk.
 * ===================================================================================== */

/** Buka Paste untuk klip / group terpilih. Tanpa klip tujuan = tempel klip baru saja. */
fun openPaste(ed: EditorState) {
    if (Pasteboard.clips.isEmpty()) { Toasts.show("Copy a clip first"); ed.hap.tick(); return }
    val ids = ed.selIds.filter { ed.clipOf(it) != null }
    if (ids.isEmpty()) { ed.paste(); return }
    if (ed.playing) ed.pause()
    val one = ids.singleOrNull()?.let { ed.clipOf(it) }
    ed.railOpen = false
    ed.openPanel(PanelSpec(.3f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_PASTE_DP, flat = true, morph = true) { PasteChoicePanel(ed) }.also { it.bare = true })
    if (one != null && !one.isGroup) ed.lockId = one.id
}

/** Buka sheet pilihan atribut untuk paste titik keyframe (dipanggil [EditorState.pasteKeySel] bila salinan memuat > 1 atribut). */
fun openKeyPaste(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(PanelSpec(.34f, fromDock = true, dp = SHEET_ATTR_DP, flat = true, morph = true) { KeyPastePanel(ed) }.also {
        it.action = SheetAction(
            { val n = keyPicked().size; if (n > 1) "Paste $n" else "Paste" },
            { keyPicked().isNotEmpty() },
            { if (ed.pasteKeysOnly(keyPicked())) ed.closePanel() },
        )
    })
}

/* ================= data bersama ================= */

/** Atribut yang ditawarkan: dimiliki klip sumber DAN bisa menempel di setidaknya satu klip tujuan. Yang lain tidak ditampilkan sama sekali. */
private fun attrRowsFor(ed: EditorState): List<AttrRow> {
    val src = ed.attrSource ?: return emptyList()
    val dests = ed.selIds.mapNotNull { ed.clipOf(it) }
    return attrRows(src).filter { r -> dests.any { attrFits(it, r.def.id) } }
}

private fun pickedAttrs(ed: EditorState): Set<String> {
    val have = attrRowsFor(ed).map { it.def.id }.toSet()
    return Pasteboard.attrPick.filter { it in have }.toSet()
}

private fun keyPicked(): Set<String> {
    val groups = Pasteboard.keys?.groups ?: return emptySet()
    return (Pasteboard.keyPick ?: groups.toSet()).filter { it in groups }.toSet()
}

private fun attrSpec(ed: EditorState): PanelSpec =
    PanelSpec(.34f, fromDock = true, dp = SHEET_ATTR_DP, flat = true, morph = true) { AttrPanel(ed) }.also {
        it.wizIdx = 0   // judul "Attributes" di kartu pilihan TERBANG jadi judul sheet ini
        it.action = SheetAction(
            { val n = pickedAttrs(ed).size; if (n > 1) "Paste $n" else "Paste" },
            { pickedAttrs(ed).isNotEmpty() },
            { if (ed.pasteAttrSel(pickedAttrs(ed), true)) ed.closePanel() },
        )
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

private fun attrIcon(id: String): ImageVector = when (id) {
    AT_POS -> Sym.OpenWith
    AT_SIZE -> Sym.OpenInFull
    AT_ROT -> Sym.RotateRight
    AT_SKEW -> Sym.Transform
    AT_OPA -> Sym.Opacity
    AT_ANCHOR -> Sym.Anchor
    AT_EFX -> Sym.AutoAwesome
    AT_BLEND -> Sym.Tonality
    AT_MASK -> Sym.Gesture
    AT_KEY -> Sym.Colorize
    AT_WARP -> Sym.GridOn
    AT_CROP -> Sym.Crop
    AT_TEXT -> Sym.TextFields
    AT_SHAPE -> Sym.Category
    AT_AUDIO -> Sym.VolumeUp
    else -> Sym.Tune
}

/** Nama pendek klip sumber: jenisnya saja; bila ada beberapa jenis yang sama diberi nomor ("Text 1", "Text 2"). */
private fun srcLabels(items: List<ClipCopy>): List<String> {
    val kinds = items.map { clipKindLabel(it.clip) }
    val seen = HashMap<String, Int>()
    return kinds.map { k ->
        val n = (seen[k] ?: 0) + 1; seen[k] = n
        if (kinds.count { it == k } > 1) "$k $n" else k
    }
}

/* ================= sheet "Paste": pintu ================= */

@Composable
fun PasteChoicePanel(ed: EditorState) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val clips = Pasteboard.clips
    val nSel = ed.selIds.count { ed.clipOf(it) != null }
    if (clips.isEmpty() || nSel == 0) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val fits = attrRowsFor(ed).isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Paste") {}
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChoiceTile(
                    icon = Sym.ContentPaste, title = "Clip", hint = if (clips.size > 1) "${clips.size} clips" else "New layer",
                    container = cs.primaryContainer, content = cs.onPrimaryContainer, enabled = true, idx = 0, pairKey = null, modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { hap.confirm(); ed.closePanel(); ed.paste() }
                ChoiceTile(
                    icon = Sym.Tune, title = "Attributes", hint = if (!fits) "Nothing fits" else if (nSel > 1) "On $nSel clips" else "On this clip",
                    container = cs.secondaryContainer, content = cs.onSecondaryContainer, enabled = fits, idx = 1, pairKey = "wt0", modifier = Modifier.weight(1f).fillMaxHeight(),
                ) { hap.click(); ed.openChild(attrSpec(ed)) }
            }
        }
    }
}

/** Kartu besar: sudut membulat penuh, menciut jadi hampir siku saat ditekan (morph bentuk), masuk dengan pegas yang sedikit membal. */
@Composable
private fun ChoiceTile(
    icon: ImageVector, title: String, hint: String, container: Color, content: Color, enabled: Boolean, idx: Int, pairKey: String?, modifier: Modifier, onTap: () -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) 18.dp else 36.dp, spring(.5f, 520f), label = "choice-r")
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(40L + idx * 60L); enter.animateTo(1f, spring(.6f, 360f)) }
    val titleUi: @Composable () -> Unit = { Text(title, color = content, fontSize = 18.sp, fontWeight = FontWeight(750), maxLines = 1) }
    Box(
        modifier.graphicsLayer { val e = enter.value; translationY = (1f - e) * 28.dp.toPx(); val k = .88f + .12f * e; scaleX = k; scaleY = k; alpha = (e * 2.5f).coerceIn(0f, 1f) * (if (enabled) 1f else .4f) }
            .melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(container)
            .clickable(src, null, enabled = enabled) { onTap() },
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(content.copy(alpha = .12f)), Alignment.Center) { Ic(icon, tint = content, size = 26.dp) }
            Column {
                if (pairKey != null) PagePart(pairKey) { titleUi() } else titleUi()
                Text(hint, color = content.copy(alpha = .72f), fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/* ================= sheet "Attributes" ================= */

@Composable
fun AttrPanel(ed: EditorState) {
    val src = ed.attrSource
    val dests = ed.selIds.mapNotNull { ed.clipOf(it) }
    if (src == null || dests.isEmpty()) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val rows = attrRowsFor(ed)
    val picked = pickedAttrs(ed)
    val items = rows.map { GridItem(it.def.id, attrIcon(it.def.id), it.def.title, it.animated) }
    val clips = Pasteboard.clips
    PickSheet(
        ed, "Attributes", items, picked, { Pasteboard.attrPick = it }, legend = true,
        lead = if (clips.size > 1) ({ SourceChips(clips, Pasteboard.src) { Pasteboard.src = it } }) else null,
        from = if (clips.size > 1) null else clipKindLabel(src),
    )
}

/* ================= paste titik keyframe ================= */

@Composable
fun KeyPastePanel(ed: EditorState) {
    val kc = Pasteboard.keys
    if (kc == null || ed.kfModeId == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val items = kc.groups.map { g -> GridItem(g, attrIcon(g), attrTitle(g), true, kc.times(g).toString()) }
    PickSheet(ed, "Paste", items, keyPicked(), { Pasteboard.keyPick = it }, legend = false, lead = null, from = null)
}

/* ================= kerangka bersama ================= */

internal class GridItem(val id: String, val icon: ImageVector, val label: String, val animated: Boolean, val badge: String? = null)

/**
 * Kerangka pilihan: (chip sumber) + baris keterangan tipis ("All" / "None" di kanan) + ubin 3 kolom yang bisa digulir.
 * Tombol Paste TIDAK di sini: ia ada di bilah bawah sheet ([SheetAction]).
 */
@Composable
private fun PickSheet(
    ed: EditorState, title: String, items: List<GridItem>, picked: Set<String>, onPicked: (Set<String>) -> Unit,
    legend: Boolean, lead: (@Composable () -> Unit)?, from: String?,
) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, title) {}
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize()) {
                if (lead != null) lead()
                Row(Modifier.fillMaxWidth().height(36.dp).padding(start = 22.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (from != null) Text("From $from", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1)
                        if (legend && items.any { it.animated }) {
                            if (from != null) Spacer(Modifier.width(10.dp))
                            Ic(Sym.Keyframe, tint = cs.primary, size = 12.dp); Spacer(Modifier.width(4.dp))
                            Text("animated", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1)
                        }
                    }
                    if (items.size > 1) {
                        val all = picked.size >= items.size
                        Text(
                            if (all) "None" else "All",
                            Modifier.clip(RoundedCornerShape(14.dp)).clickable { hap.click(); onPicked(if (all) emptySet() else items.map { it.id }.toSet()) }.padding(horizontal = 12.dp, vertical = 6.dp),
                            color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1,
                        )
                    }
                }
                if (items.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp), Alignment.Center) {
                        Text("Nothing fits", color = cs.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(600), textAlign = TextAlign.Center)
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.chunked(3).forEachIndexed { r, line ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                line.forEachIndexed { c, gi ->
                                    key(gi.id) {
                                        val on = gi.id in picked
                                        AttrTile(gi, on, r * 3 + c, Modifier.weight(1f)) { hap.click(); onPicked(if (on) picked - gi.id else picked + gi.id) }
                                    }
                                }
                                repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
}

/**
 * Ubin pilihan: ikon + satu kata. Terpilih = warna penuh + bentuk MENGUAP dari hampir lingkaran jadi persegi lembut (morph bentuk, pegas membal)
 * + denyut kecil; tanpa lingkaran centang. Berlian kecil = atribut beranimasi (keyframe ikut). Masuk bertingkat dari kiri ke kanan.
 */
@Composable
private fun AttrTile(item: GridItem, on: Boolean, idx: Int, modifier: Modifier, onTap: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val r by animateDpAsState(if (on) 14.dp else 30.dp, spring(.55f, 420f), label = "tile-r")
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, tween(150), label = "tile-bg")
    val fg by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, tween(150), label = "tile-fg")
    val enter = remember { Animatable(0f) }
    val pop = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(30L + minOf(idx, 11) * 26L); enter.animateTo(1f, spring(.62f, 380f)) }
    LaunchedEffect(on) {
        if (first) { first = false; return@LaunchedEffect }
        pop.snapTo(.9f); pop.animateTo(1f, spring(.38f, 480f))
    }
    Box(
        modifier.height(84.dp)
            .graphicsLayer { val e = enter.value; translationY = (1f - e) * 18.dp.toPx(); val k = (.86f + .14f * e) * pop.value; scaleX = k; scaleY = k; alpha = (e * 2.5f).coerceIn(0f, 1f) }
            .melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg)
            .clickable(role = Role.Checkbox) { onTap() },
        Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Ic(item.icon, tint = fg, size = 26.dp)
            Text(item.label, color = if (on) cs.onPrimaryContainer else cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item.badge != null) { Text(item.badge, color = fg, fontSize = 11.sp, fontWeight = FontWeight(700), maxLines = 1); Spacer(Modifier.width(3.dp)) }
            if (item.animated) Ic(Sym.Keyframe, tint = if (on) cs.onPrimaryContainer else cs.primary, size = 13.dp)
        }
    }
}

/** Pilih klip sumber (hanya muncul bila yang disalin lebih dari satu): chip tonal, yang terpilih membulat penuh dan berwarna. */
@Composable
private fun SourceChips(items: List<ClipCopy>, cur: Int, onPick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val labels = remember(items) { srcLabels(items) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, cp ->
            val on = i == cur
            val r by animateDpAsState(if (on) 20.dp else 12.dp, spring(.55f, 420f), label = "chip-r")
            val bg by animateColorAsState(if (on) cs.secondaryContainer else cs.surfaceContainerHigh, tween(150), label = "chip-bg")
            val fg = if (on) cs.onSecondaryContainer else cs.onSurfaceVariant
            Row(
                Modifier.height(40.dp).melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg)
                    .clickable { hap.click(); onPick(i) }.padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ic(kindIcon(cp.clip), tint = fg, size = 18.dp); Spacer(Modifier.width(7.dp))
                Text(labels[i], color = fg, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
        }
    }
}
