package id.dinduy.splice

import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.animateColorAsState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Canvas
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.provider.OpenableColumns
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
    return PropDef(k, p.label, p.min, p.max, p.step, efxParamIcon(p.k)) { v -> efxFmt(p.k, v) }
}

/** Format angka parameter efek (dipakai rel efek, sheet Adjust, dan halaman Motion curve). */
internal fun efxFmt(k: String, v: Double): String = when (k) {
    "rad" -> v.roundToInt().toString()
    "hue" -> "${v.roundToInt()}°"
    "ex" -> String.format(java.util.Locale.US, "%+.2f", v)
    "ct", "sat", "amt" -> "${(v * 100).roundToInt()}%"
    else -> (v * 100).roundToInt().toString()
}

internal fun efxParamIcon(k: String) = when (k) {
    "rad" -> Sym.BlurOn; "ex" -> Sym.Exposure; "br" -> Sym.LightMode; "ct" -> Sym.Contrast
    "hi" -> Sym.WbSunny; "sd" -> Sym.DarkMode; "sat" -> Sym.InvertColors; "vib" -> Sym.Colorize
    "hue" -> Sym.Palette; "tmp" -> Sym.Thermostat; "tnt" -> Sym.Tonality; "amt" -> Sym.Opacity
    else -> Sym.Timeline
}
private fun efxIcon(type: String) = when (type) {
    EFX_BLUR -> Sym.BlurOn; EFX_BC -> Sym.LightMode; EFX_COLOR -> Sym.Palette
    EFX_FILTER -> Sym.FilterVintage; EFX_CURVE -> Sym.Timeline; else -> Sym.Gradient
}

internal fun efxAllowed(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

internal fun efxEdit(ed: EditorState, id: String, f: (Clip) -> Clip) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id, f); ed.hap.click(); ed.commit()
}

private val ROW_H = 62.dp
private val ROW_GAP = 6.dp

/**
 * Buka sheet efek untuk klip media / teks / shape / group.
 * Sheet induk = DAFTAR efek (satu kartu lebar per efek, urutan atas -> bawah = urutan render). Satu ketukan membuka efeknya sebagai SHEET ANAK
 * (parameter di rel, editor kurva, atau pemilih filter); "Add effect" membuka sheet anak pemilih jenis efek, lalu efek barunya langsung terbuka (alur 2 langkah).
 * Ketiga halaman setinggi sama (SHEET_EFFECTS_DP) supaya perpindahan induk <-> anak tidak melompat.
 */
fun openEffects(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { EffectsPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

/** Sheet anak: satu efek. Tombol Kembali / hapus efek = balik ke daftar. */
internal fun openEffect(ed: EditorState, id: String, eid: String) {
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { EffectPage(ed, id, eid) })
}

/** Sheet anak: pilih jenis efek yang akan ditambahkan. Selesai di sini kembali ke daftar efek (sheet induk), tidak menutup semuanya. */
internal fun openEffectPicker(ed: EditorState, id: String) {
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true) { PickerPage(ed, id) })
}

/** Tambah efek [type] lalu langsung buka editornya. [fromChild]: dipanggil dari sheet pemilih, jadi kembali ke daftar dulu supaya Kembali dari editor jatuh ke daftar. */
private fun addEffect(ed: EditorState, id: String, type: String, fromChild: Boolean) {
    val c = ed.clipOf(id) ?: return
    if (!efxAllowed(ed, id)) return
    if (c.efx.size >= EFX_MAX) { Toasts.show("Maximum $EFX_MAX effects"); return }
    val nid = uid("e")
    efxEdit(ed, id) { keyNewEfx(addEfx(it, type, nid), nid, ed.t) }
    if (fromChild) ed.back()
    openEffect(ed, id, nid)
}

/** Ringkasan satu baris untuk kartu efek: apa yang sudah diubah (nilai dasar, bukan nilai di playhead). */
private fun efxSummary(e: Effect): String {
    val d = efxDef(e.type) ?: return ""
    return when (e.type) {
        EFX_FILTER -> {
            val pid = if (e.ref.isEmpty()) "none" else e.ref.removePrefix(presetRef(""))
            (colorPreset(pid)?.name ?: "Filter") + " · " + efxFmt("amt", e.p["amt"] ?: 1.0)
        }
        EFX_LUT -> (if (e.ref.isEmpty()) "No file yet" else LutStore.label(e.ref)) + " · " + efxFmt("amt", e.p["amt"] ?: 1.0)
        EFX_CURVE -> "Tone curve"
        else -> {
            val changed = d.params.filter { p -> abs((e.p[p.k] ?: p.def) - p.def) > 1e-6 }
            if (changed.isEmpty()) "No changes yet" else changed.take(2).joinToString(" · ") { p -> p.label + " " + efxFmt(p.k, e.p[p.k] ?: p.def) }
        }
    }
}

/** Halaman induk: kosong -> langsung pemilih jenis efek (langkah 1 wizard); ada efek -> daftar kartu. */
@Composable
fun EffectsPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Effects", Sym.AutoAwesome)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            // daftar / pemilih = SATU bagian morph "rail": tumbuh dari capsule dock
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxSize()) {
                EffectList(ed, id, c)
            }
        }
    }
}

/** Halaman anak: pemilih jenis efek. */
@Composable
private fun PickerPage(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Add effect", Sym.AutoAwesome)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxSize()) { EffectPicker(ed, id, true) }
        }
    }
}

/** Halaman anak: satu efek. Efek dihapus (tombol Remove, pilih "None" di filter, undo) -> otomatis kembali ke daftar. */
@Composable
private fun EffectPage(ed: EditorState, id: String, eid: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val e = c.efx.firstOrNull { it.id == eid }
    if (e == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, efxDef(e.type)?.name ?: "Effect", efxIcon(e.type))
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
            val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
            // rel efek ikut ke halaman kurva (sub-halaman) bersama-sama, sama seperti sheet alat lain
            MorphPart(sch, "rail", true, Modifier.pageBody().fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
                // tinggi tetap (label + capsule rel)
                Box(Modifier.fillMaxWidth().height((SheetDims.DIAL_H + SheetDims.STAGE_H).dp), Alignment.Center) {
                    key(e.id) {
                        when (e.type) {
                            EFX_CURVE -> CurveEditor(ed, id, c, e)
                            // filter: deretan thumbnail (sama dengan sheet Filters) + slider kekuatan
                            EFX_FILTER -> FilterPicker(ed, id, e, removeOnNone = true)
                            else -> EffectRail(ed, id, c, e)
                        }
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
    if (e.type == EFX_LUT) items.add(0, RailItem("src", "File", Sym.UploadFile, e.ref.isNotEmpty()) { LutRow(ed, id, e, Modifier.weight(1f)) })
    items += RailItem("on", "Active", if (e.on) Sym.Visibility else Sym.VisibilityOff, !e.on) {
        Text(if (e.on) "Effect is on" else "Effect is off", Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        RailToggle(e.on) { efxEdit(ed, id) { toggleEfx(it, e.id) } }
    }
    items += RailItem("remove", "Remove", Sym.Delete, false) {
        Text("Remove effect", Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        IBtn(Sym.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, sel = true, size = 40.dp)
    }
    val ik = "$id#efx#${e.id}"
    var selKey by remember { mutableStateOf(ed.inspSel[ik] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    PropRail(items, idx, items.size - 2, ed.railOpen, { ed.railOpen = it }) { selKey = items[it].key; ed.inspSel[ik] = selKey }
}

/** Kisi jenis efek 2 kolom: ikon + nama + satu baris keterangan. Dipakai sebagai pemilih (sheet anak) dan sebagai isi awal saat belum ada efek. */
@Composable
private fun EffectPicker(ed: EditorState, id: String, fromChild: Boolean) {
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val scroll = rememberScrollState()
    val pvF = LocalSheetPv.current
    val headPx = with(LocalDensity.current) { (SheetDims.HEAD + (SheetDims.HEAD_C - SheetDims.HEAD) * pvF().coerceIn(0f, 1f)).dp.toPx() }
    BarSearchSlot(ed) { bar ->
        val grid = panel[0].rootRect(); val cap = bar.capsule.rootRect(); val back = bar.back.rootRect()
        if (grid != null && cap != null && back != null) ed.search = SearchReq(
            if (fromChild) "Add effect" else "Effects", "Search effects", EFX_DEFS.map { SearchItem(it.type, it.name, it.type) }, EFX_CARD_H, 10.dp,
            // isi ini duduk tepat di bawah header sheet
            Rect(grid.left, grid.top - headPx, grid.right, grid.bottom), grid, cap, back, bar.done.rootRect(), scroll.value, pvF(), true,
            { type -> addEffect(ed, id, type, fromChild) },
        ) { type, onClick -> EffectCard(EFX_DEFS.first { it.type == type }.name, type, Modifier, onClick) }
    }
    val keys = remember { EFX_DEFS.map { it.type } }
    Box(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }.clipToBounds()) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp)) {
            SlideGrid(keys, keys, EFX_CARD_H) { i, type -> EffectCard(EFX_DEFS[i].name, type, Modifier.popIn(i)) { ed.hap.tick(); addEffect(ed, id, type, fromChild) } }
        }
    }
}

private val EFX_CARD_H = 112.dp

@Composable
private fun EffectCard(name: String, type: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(EFX_CARD_H).melar().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick)) {
        EffectThumb(type, Modifier.fillMaxSize())
        PhotoLabel(name, Modifier.align(Alignment.BottomStart))
    }
}

/**
 * Daftar efek: tombol "Add effect" di atas (tidak ikut tergulir), lalu satu kartu per efek. Atas = diterapkan lebih dulu.
 * Ketuk = buka efek (sheet anak), mata = nyala / mati, tekan lama lalu geser vertikal = ubah urutan.
 */
@Composable
private fun EffectList(ed: EditorState, id: String, c: Clip) {
    val cs = MaterialTheme.colorScheme; val sch = LocalSheetMorph.current
    val stride = with(LocalDensity.current) { (ROW_H + ROW_GAP).toPx() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    // Padding horizontal + vertikal ada DI DALAM kolom gulir (bukan di luarnya): kartu yang memuai saat ditahan / diseret tidak
    // lagi terpotong tepi gulir (dulu kartu paling atas terpotong pembatas di bawah tombol Add effect).
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(48.dp).efxGrow(sch, 0).melar().clip(RoundedCornerShape(24.dp)).background(cs.primaryContainer)
                .clickable { ed.hap.tick(); if (c.efx.size >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects") else openEffectPicker(ed, id) }.padding(horizontal = 18.dp),
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            Ic(Sym.Add, tint = cs.onPrimaryContainer, size = 22.dp); Spacer(Modifier.width(8.dp))
            Text("Add effect", color = cs.onPrimaryContainer, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
        }
        if (c.efx.isEmpty()) Text("No effects yet", Modifier.fillMaxWidth().padding(top = 28.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
            c.efx.forEachIndexed { i, e ->
                key(e.id) {
                    val dragging = dragId == e.id
                    // geser halus saat urutan berubah (kartu lain meluncur ke slot barunya)
                    val off = remember { Animatable(0f) }
                    var last by remember { mutableIntStateOf(i) }
                    LaunchedEffect(i) {
                        if (last != i) {
                            if (dragId == e.id) last = i
                            else { off.snapTo(off.value + (last - i) * stride); last = i; off.animateTo(0f, spring(.8f, 420f)) }
                        }
                    }
                    fun drop() { val from = dragY; scope.launch { off.snapTo(from); dragId = null; dragY = 0f; off.animateTo(0f, spring(.7f, 450f)) }; ed.commit() }
                    Box(
                        Modifier.fillMaxWidth().height(ROW_H).zIndex(if (dragging) 1f else 0f).efxGrow(sch, i + 1).melar()
                            .graphicsLayer { if (dragging) { translationY = dragY; scaleX = 1.03f; scaleY = 1.03f } else translationY = off.value + if (dragId == e.id) 0f else (last - i) * stride }
                            .clip(RoundedCornerShape(22.dp))
                            .pointerInput(e.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { if (efxAllowed(ed, id)) { dragId = e.id; dragY = 0f; ed.hap.click() } },
                                    onDrag = drag@{ ch, d ->
                                        if (dragId != e.id) return@drag
                                        ch.consume(); dragY += d.y
                                        val list = ed.clipOf(id)?.efx ?: return@drag
                                        val at = list.indexOfFirst { it.id == e.id }
                                        val step = if (dragY > stride / 2 && at < list.size - 1) 1 else if (dragY < -stride / 2 && at > 0) -1 else 0
                                        if (step != 0) { ed.modify(id) { moveEfx(it, e.id, at + step) }; dragY -= step * stride; ed.hap.tick() }
                                    },
                                    onDragEnd = { drop() },
                                    onDragCancel = { drop() },
                                )
                            }
                            .clickable { ed.hap.tick(); openEffect(ed, id, e.id) }
                            
                    ) {
                        EffectThumb(e.type, Modifier.fillMaxSize(), R.drawable.fx_beach, e.on)
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.6f), Color.Transparent, Color.Black.copy(.45f)))))
                        Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(if (e.on) cs.primaryContainer else cs.surfaceContainerHigh), Alignment.Center) {
                            Ic(efxIcon(e.type).fillIf(e.on), tint = if (e.on) cs.onPrimaryContainer else cs.onSurfaceVariant, size = 22.dp)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp).graphicsLayer { alpha = if (e.on) 1f else .5f }) {
                            Text(efxDef(e.type)?.name ?: e.type, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(efxSummary(e), color = Color.White.copy(.8f), fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable { efxEdit(ed, id) { toggleEfx(it, e.id) } }, Alignment.Center) {
                            Ic(if (e.on) Sym.Visibility else Sym.VisibilityOff, tint = Color.White, size = 20.dp)
                        }
                        Ic(Sym.ChevronRight, Modifier.padding(end = 6.dp), tint = Color.White, size = 22.dp)
                        }
                    }
                }
            }
            if (c.efx.size > 1) Text(
                "Applied top to bottom · hold and drag to reorder", Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

/** Impor file .cube (disalin ke penyimpanan aplikasi) dan pilih dari yang sudah diimpor. */
@Composable
private fun LutRow(ed: EditorState, id: String, e: Effect, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var luts by remember { mutableStateOf(LutStore.list()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { q -> if (q.moveToFirst()) q.getString(0) else null } ?: "LUT.cube"
                    require(name.endsWith(".cube", true)) { "Pick a .cube file" }
                    val bytes = checkNotNull(ctx.contentResolver.openInputStream(uri)) { "Could not open the file" }.use { ins ->
                        // InputStream.readNBytes baru ada di API 33, minSdk 31
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536)
                        while (out.size() <= LUT_MAX_BYTES) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                        out.toByteArray()
                    }
                    require(bytes.size <= LUT_MAX_BYTES) { "LUT file is too large" }
                    LutStore.import(name, bytes.decodeToString())
                }
            }
            res.onSuccess { ref -> luts = LutStore.list(); efxEdit(ed, id) { setEfxRef(it, e.id, ref) } }
                .onFailure { Toasts.show(it.message ?: "Could not import this LUT") }
        }
    }
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), verticalAlignment = Alignment.CenterVertically) {
        Chip("Import .cube", { pick.launch(arrayOf("*/*")) }, icon = Sym.UploadFile, height = 40.dp * LocalSheetScale.current)
        if (e.ref.isNotEmpty() && e.ref !in luts) Chip("Missing: ${LutStore.label(e.ref)}", {}, on = true, height = 40.dp * LocalSheetScale.current)
        luts.forEach { ref -> Chip(LutStore.label(ref), { efxEdit(ed, id) { setEfxRef(it, e.id, ref) } }, on = e.ref == ref, height = 40.dp * LocalSheetScale.current) }
    }
}

private const val LUT_MAX_BYTES = 12 * 1024 * 1024

/**
 * COLOR Curves (kurva nada gambar / video) di sheet Effect. BUKAN Motion curve (easing antar-keyframe): tidak ada template, tidak ada tingkat sheet.
 * Pilih kanal (All / R / G / B), lalu geser salah satu dari lima titik ke arah mana pun. Titik bisa di-keyframe.
 * Desain: bidang plot dengan grid seperempat, garis diagonal sebagai acuan "tanpa perubahan", area berwarna di bawah kurva,
 * kurva kanal lain samar di belakang, titik dengan halo saat dipegang + garis bantu ke sumbu + nilai (%) di pojok.
 */
@Composable
private fun CurveEditor(ed: EditorState, id: String, c: Clip, e: Effect) {
    val cs = MaterialTheme.colorScheme
    var ch by remember { mutableStateOf(ed.inspSel["$id#crv#${e.id}"] ?: "m") }
    var active by remember { mutableIntStateOf(-1) }       // titik yang terakhir dipegang (diberi halo)
    var dragging by remember { mutableStateOf(false) }
    var loupe by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    fun tintOf(k: String) = when (k) { "r" -> Color(0xFFE5484D); "g" -> Color(0xFF30A46C); "b" -> Color(0xFF3E8BFF); else -> cs.primary }
    val keys = curveKeys(e.id, ch)
    // nilai semua kanal di playhead (kanal aktif = tebal, lainnya = samar)
    val allNow = CURVE_CHANNELS.associateWith { k -> curveKeys(e.id, k).map { evalProp(c, it, tl).toFloat() } }
    val now = allNow[ch] ?: keys.map { evalProp(c, it, tl).toFloat() }
    val ys = now.take(CURVE_PTS); val xs = now.drop(CURVE_PTS)
    // segmen easing: key pertama di kanal ini yang nilainya berubah di sekitar playhead
    val seg = keys.firstNotNullOfOrNull { k -> segAt(c, k, ed.tc - c.start).takeIf { it >= 0 }?.let { k to it } }
    val line = tintOf(ch)
    val halo by animateFloatAsState(if (dragging) 1f else 0f, spring(.6f, 500f), label = "crv-halo")
    val tm = rememberTextMeasurer(cacheSize = 16)
    val hint = remember(cs.onSurfaceVariant) { TextStyle(fontFamily = UiFont, color = cs.onSurfaceVariant.copy(alpha = .75f), fontSize = 9.5.sp, fontWeight = FontWeight(650)) }
    val readStyle = remember(line) { TextStyle(fontFamily = UiFont, color = line, fontSize = 11.5.sp, fontWeight = FontWeight(800)) }
    // satu baris kontrol di atas (kanal + reset / easing / hapus), kurva memakai lebar penuh
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHighest).padding(3.dp)) {
                CURVE_CHANNELS.forEach { k ->
                    val tint = tintOf(k)
                    val wd by animateDpAsState(if (k == ch) 58.dp else 38.dp, spring(.5f, 500f), label = "crv-w")
                    val fill by animateColorAsState(if (k == ch) tint else tint.copy(alpha = 0f), tween(220), label = "crv-c")
                    Box(
                        Modifier.melar().width(wd.coerceAtLeast(0.dp)).fillMaxHeight().clip(RoundedCornerShape(15.dp)).background(fill)
                            .clickable { ed.hap.tick(); ch = k; active = -1; ed.inspSel["$id#crv#${e.id}"] = k },
                        Alignment.Center,
                    ) { Text(if (k == "m") "All" else k.uppercase(), color = if (k == ch) Color.White.takeIf { k != "m" } ?: cs.onPrimary else if (k == "m") cs.onSurface else tint, fontSize = 13.sp, fontWeight = FontWeight(750)) }
                }
            }
            Spacer(Modifier.weight(1f))
            IBtn(Sym.Refresh, {
                val flat = List(CURVE_PTS) { it / (CURVE_PTS - 1.0) }
                ed.editCurve(id, e.id, ch) { cl, t -> setCurveChannel(cl, e.id, ch, flat, flat, t) }
                active = -1; ed.hap.click(); ed.commit()
            }, size = 36.dp)
            if (seg != null) IBtn(Sym.ShowChart, { openCurve(ed, id, seg.first, seg.second) }, sel = true, size = 36.dp)
            IBtn(Sym.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, size = 36.dp)
        }
        Canvas(
            Modifier.weight(1f).fillMaxWidth().pointLoupe(-56f) { loupe }.clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh)
                .pointerInput(id, e.id, ch) {
                    val padX = 14.dp.toPx(); val padT = 14.dp.toPx(); val padB = 22.dp.toPx()
                    var idx = -1
                    var grab = Offset.Zero   // jarak titik ke jari, supaya titik tidak melompat saat dipegang
                    detectDragGestures(
                        onDragStart = start@{ o ->
                            idx = -1
                            val cc = ed.clipOf(id) ?: return@start
                            if (!efxAllowed(ed, id)) return@start
                            val t = (ed.tc - cc.start).coerceIn(0.0, cc.dur)
                            val v = curveKeys(e.id, ch).map { evalProp(cc, it, t).toFloat() }
                            val w = size.width - 2 * padX; val h = size.height - padT - padB
                            val spots = List(CURVE_PTS) { Offset(padX + v[CURVE_PTS + it] * w, padT + (1f - v[it]) * h) }
                            idx = spots.indices.minByOrNull { (spots[it] - o).getDistanceSquared() } ?: -1
                            if (idx >= 0) { grab = spots[idx] - o; active = idx; dragging = true; loupe = spots[idx]; ed.hap.tick() }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            if (idx >= 0) {
                                val p = change.position + grab
                                loupe = p
                                val x = ((p.x - padX) / (size.width - 2 * padX)).toDouble()
                                val y = 1.0 - (p.y - padT) / (size.height - padT - padB)
                                ed.editCurve(id, e.id, ch) { cl, t -> moveCurvePoint(cl, e.id, ch, idx, x, y, t) }
                            }
                        },
                        onDragEnd = { dragging = false; loupe = Offset.Unspecified; ed.commit() }, onDragCancel = { dragging = false; loupe = Offset.Unspecified; ed.commit() },
                    )
                },
        ) {
            val dn = density
            val padX = 14.dp.toPx(); val padT = 14.dp.toPx(); val padB = 22.dp.toPx()
            val w = size.width - 2 * padX; val h = size.height - padT - padB
            fun at(x: Float, y: Float) = Offset(padX + x * w, padT + (1f - y) * h)
            val dash = PathEffect.dashPathEffect(floatArrayOf(7f * dn, 6f * dn), 0f)
            fun curvePath(v: List<Float>, close: Boolean): Path {
                val vy = v.take(CURVE_PTS); val vx = v.drop(CURVE_PTS)
                val p = Path()
                for (q in 0..64) { val x = q / 64f; val o = at(x, curveAt(vx, vy, x).coerceIn(0f, 1f)); if (q == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                if (close) { p.lineTo(at(1f, 0f).x, at(1f, 0f).y); p.lineTo(at(0f, 0f).x, at(0f, 0f).y); p.close() }
                return p
            }
            // bidang plot + grid seperempat (bayangan / midtone / highlight)
            drawRoundRect(cs.surface.copy(alpha = .55f), at(0f, 1f), Size(w, h), CornerRadius(10f * dn))
            for (q in 1..3) {
                val f = q / 4f
                val a = if (q == 2) .9f else .5f
                drawLine(cs.outlineVariant.copy(alpha = a), at(f, 0f), at(f, 1f), 1f * dn)
                drawLine(cs.outlineVariant.copy(alpha = a), at(0f, f), at(1f, f), 1f * dn)
            }
            drawRoundRect(cs.outlineVariant, at(0f, 1f), Size(w, h), CornerRadius(10f * dn), style = Stroke(1f * dn))
            drawLine(cs.outline.copy(alpha = .55f), at(0f, 0f), at(1f, 1f), 1.2f * dn, pathEffect = dash)   // acuan: tanpa perubahan
            drawText(tm, "Shadows", Offset(padX + 2f * dn, size.height - padB + 5f * dn), hint)
            val hl = tm.measure("Highlights", hint)
            drawText(tm, "Highlights", Offset(padX + w - hl.size.width - 2f * dn, size.height - padB + 5f * dn), hint)
            // kanal lain samar di belakang
            CURVE_CHANNELS.forEach { k -> if (k != ch) allNow[k]?.let { v -> drawPath(curvePath(v, false), tintOf(k).copy(alpha = .3f), style = Stroke(1.6f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
            // area di bawah kurva aktif + kurva aktif
            drawPath(curvePath(now, true), Brush.verticalGradient(listOf(line.copy(alpha = .24f), line.copy(alpha = 0f)), startY = padT, endY = padT + h))
            drawPath(curvePath(now, false), line, style = Stroke(3f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round))
            // garis bantu ke sumbu + nilai saat titik dipegang
            if (active in 0 until CURVE_PTS) {
                val pt = at(xs[active], ys[active])
                if (halo > .01f) {
                    drawLine(line.copy(alpha = .5f * halo), pt, Offset(pt.x, at(0f, 0f).y), 1.4f * dn, pathEffect = dash)
                    drawLine(line.copy(alpha = .5f * halo), pt, Offset(padX, pt.y), 1.4f * dn, pathEffect = dash)
                    drawText(tm, "In ${(xs[active] * 100).roundToInt()}%   Out ${(ys[active] * 100).roundToInt()}%", Offset(padX + 8f * dn, padT + 6f * dn), readStyle)
                }
            }
            for (i in 0 until CURVE_PTS) {
                val pt = at(xs[i], ys[i]); val on = i == active
                if (on) drawCircle(line.copy(alpha = .16f + .12f * halo), (15f + 7f * halo) * dn, pt)
                drawCircle(cs.surface, (if (on) 9f else 7.5f) * dn, pt)
                drawCircle(line, (if (on) 6.5f else 5.5f) * dn, pt)
            }
        }
    }
}
