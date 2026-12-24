package id.dinduy.splice

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * FxUI.kt — tiga mode edit efek gambar, SATU bahasa dengan Crop (Crop.kt):
 *   Mask  : shape (rect / ellipse / polygon / star) atau pen Bézier + feather + invert
 *   Key   : color / hue range / chroma (green screen) / luma, spill suppression, edit area
 *   Warp  : mesh warp (kisi titik kontrol), preset, tarik lembut
 * Sheet SAMA dengan inspektur (header, strip keyframe, rel kapsul). Saat mode aktif, SEMUA gestur stage menjadi gestur efek
 * dan preview dikunci ke klip ini. Semua nilai ditulis lewat jalur keyframe yang sama dengan properti lain (auto-keyframe, kurva, undo).
 * ===================================================================================== */

private fun pct(v: Double) = (v * 100).roundToInt().toString() + "%"

internal val FX_PROPS: List<PropDef> = listOf(
    PropDef("mx", "Mask X", -.8, .8, .005, Sym.ArrowRange) { pct(it) },
    PropDef("my", "Mask Y", -.8, .8, .005, Sym.ArrowsOutput) { pct(it) },
    PropDef("mw", "Width", .02, 1.8, .01, Sym.Width) { pct(it) },
    PropDef("mh", "Height", .02, 1.8, .01, Sym.Height) { pct(it) },
    PropDef("mr", "Rotate", -360.0, 360.0, 1.0, Sym.RotateRight) { it.roundToInt().toString() + "°" },
    PropDef("mq", "Corners", 0.0, 1.0, .01, Sym.RoundedCorner) { pct(it) },
    PropDef("mo", "Opacity", 0.0, 1.0, .01, Sym.Opacity) { pct(it) },
    PropDef("mf", "Feather", 0.0, 1.0, .01, Sym.BlurCircular) { pct(it) },
    PropDef("kt", "Tolerance", 0.0, 1.0, .01, Sym.Target) { pct(it) },
    PropDef("ks", "Softness", 0.0, 1.0, .01, Sym.Deblur) { pct(it) },
    PropDef("kp", "Spill removal", 0.0, 1.0, .01, Sym.CleaningServices) { pct(it) },
    PropDef("kh", "Hue", 0.0, 360.0, 1.0, Sym.Looks) { it.roundToInt().toString() + "°" },
    PropDef("kw", "Hue range", 2.0, 180.0, 1.0, Sym.LineCurve) { "±" + it.roundToInt() + "°" },
    PropDef("kn", "Min color", 0.0, 1.0, .01, Sym.Opacity) { pct(it) },
    PropDef("ll", "Dark point", 0.0, 1.0, .01, Sym.BrightnessLow) { pct(it) },
    PropDef("lh", "Bright point", 0.0, 1.0, .01, Sym.BrightnessHigh) { pct(it) },
    PropDef("lf", "Luma softness", 0.0, 1.0, .01, Sym.LensBlur) { pct(it) },
    PropDef("ea", "Shift hue", -180.0, 180.0, 1.0, Sym.Cycle) { it.roundToInt().toString() + "°" },
    PropDef("es", "Saturation", 0.0, 2.0, .01, Sym.WaterDrop) { pct(it) },
    PropDef("eb", "Brightness", -1.0, 1.0, .01, Sym.Brightness6) { pct(it) },
)

internal val FX_DEFAULTS: Map<String, Double> = mapOf(
    "mx" to 0.0, "my" to 0.0, "mw" to .7, "mh" to .7, "mr" to 0.0, "mq" to 0.0, "mf" to 0.0, "mo" to 1.0,
    "kt" to .3, "ks" to .2, "kp" to 0.0, "kh" to 120.0, "kw" to 30.0, "kn" to .2,
    "ll" to 0.0, "lh" to .5, "lf" to .15, "ea" to 0.0, "es" to 1.0, "eb" to 0.0,
)

private val hinted = HashSet<String>()
private fun hint(mode: String, text: String) { if (hinted.add(mode)) Toasts.show(text) }

/* ---------------- operasi (semua lewat modify + commit => satu langkah undo) ---------------- */

private fun fxOk(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

internal fun setMaskKind(ed: EditorState, id: String, kind: String) {
    if (!fxOk(ed, id)) return
    ed.modify(id) { c -> c.fxMap { s ->
        val old = s.mk; val toPen = kind == "pen"; val wasPen = old.kind == "pen"
        var m = old.copy(kind = kind)
        if (kind != "none") {
            if (old.kind == "none") m = m.copy(x = 0.0, y = 0.0, w = if (toPen) 1.0 else .7, h = .7, r = 0.0)
            else if (toPen != wasPen) m = m.copy(w = if (toPen) 1.0 else .7, h = .7)
        }
        s.copy(mk = m)
    } }
    ed.penSel = -1; ed.hap.click(); ed.commit()
    if (kind == "pen") hint("pen", "Tap to place points · drag to curve")
}

internal fun maskReset(ed: EditorState, id: String) {
    if (!fxOk(ed, id)) return
    ed.modify(id) { c -> c.fxMap { s -> s.copy(mk = MaskSpec(), more = emptyList(), at = 0) }.let { cc -> cc.copy(kf = cc.kf.filterKeys { !isMaskKey(it) }) } }
    ed.penSel = -1; ed.hap.click(); ed.commit()
}

internal fun penWrite(ed: EditorState, id: String, nodes: List<PenNode>) {
    if (autoKeyBlocked(ed.clipOf(id) ?: return, "mx", ed.tc)) { Toasts.show("Move the playhead to a keyframe"); return }
    ed.modify(id) { penApply(it, nodes, ed.tc - it.start) }
}

private fun penNowOf(ed: EditorState, id: String): List<PenNode> {
    val c = ed.clipOf(id) ?: return emptyList()
    return penNow(c, (ed.tc - c.start).coerceIn(0.0, c.dur))
}

internal fun setKeyMode(ed: EditorState, id: String, mode: String) {
    if (!fxOk(ed, id)) return
    ed.modify(id) { c -> c.fxMap { s ->
        var k = s.ky.copy(mode = mode)
        if (mode == "chroma") k = k.copy(act = "remove", sp = if (k.sp < .05) .5 else k.sp)
        s.copy(ky = k)
    } }
    ed.pickMode = mode != "off"; ed.hap.click(); ed.commit()
    if (mode != "off") hint("key-$mode", if (mode == "luma") "Tap the image to pick a brightness" else "Tap or drag on the image to pick a color")
}

private fun setKeyAct(ed: EditorState, id: String, act: String) {
    if (!fxOk(ed, id)) return
    ed.modify(id) { c -> c.fxMap { s -> s.copy(ky = s.ky.copy(act = act)) } }; ed.commit()
}

private fun setKeyColor(ed: EditorState, id: String, argb: Int) {
    ed.modify(id) { c -> c.fxMap { s -> s.copy(ky = s.ky.copy(color = argb)) } }; ed.commit()
}

internal fun keyReset(ed: EditorState, id: String) {
    if (!fxOk(ed, id)) return
    ed.modify(id) { c -> c.fxMap { s -> s.copy(ky = KeySpec()) }.let { cc -> cc.copy(kf = cc.kf.filterKeys { it !in KEY_KEYS }) } }
    ed.pickMode = false; ed.hap.click(); ed.commit()
}

/** Hasil eyedropper -> pengaturan key sesuai metode (color / chroma: warna kunci; range: hue + saturasi minimum; luma: pita di sekitar kecerahan). */
internal fun applyPick(ed: EditorState, id: String, argb: Int) {
    val c = ed.clipOf(id) ?: return; val mode = c.fx?.ky?.mode ?: return
    val hsv = FloatArray(3); android.graphics.Color.colorToHSV(argb, hsv)
    when (mode) {
        "color", "chroma" -> ed.modify(id) { cc -> cc.fxMap { s -> s.copy(ky = s.ky.copy(color = argb)) } }
        "range" -> {
            ed.modify(id) { cc -> cc.fxMap { s -> s.copy(ky = s.ky.copy(color = argb)) } }
            ed.setProps(id, listOf("kh" to hsv[0].toDouble(), "kn" to (hsv[1] * .5).toDouble().coerceIn(.05, .6)))
        }
        "luma" -> {
            val r = ((argb shr 16) and 0xFF) / 255.0; val g = ((argb shr 8) and 0xFF) / 255.0; val b = (argb and 0xFF) / 255.0
            val l = .299 * r + .587 * g + .114 * b
            ed.setProps(id, listOf("ll" to (l - .15).coerceIn(0.0, 1.0), "lh" to (l + .15).coerceIn(0.0, 1.0)))
        }
    }
}

internal fun initWarp(c: Clip): Clip = c.fxMap { s ->
    val n2 = s.wp.c * s.wp.c * 2
    if (s.wp.p.size == n2) s else s.copy(wp = s.wp.copy(p = List(n2) { 0.0 }))
}
/** Keluar dari Warp tanpa perubahan: buang data kosong supaya klip kembali tanpa efek (dan tanpa 32+ properti key). */
internal fun cleanWarp(c: Clip): Clip = c.fxMap { s ->
    if (s.wp.p.isNotEmpty() && s.wp.p.all { abs(it) < 1e-6 } && c.kf.keys.none { isWarpKey(it) }) s.copy(wp = s.wp.copy(p = emptyList())) else s
}

private fun setWarpDensity(ed: EditorState, id: String, n: Int) {
    if (!fxOk(ed, id)) return
    val c = ed.clipOf(id) ?: return; val old = c.fx?.wp ?: return
    if (old.c == n) return
    val hadKeys = c.kf.keys.any { isWarpKey(it) }
    ed.modify(id) { cc -> cc.fxMap { s -> s.copy(wp = WarpSpec(n, warpResample(s.wp.p, s.wp.c, n))) }.let { x -> x.copy(kf = x.kf.filterKeys { !isWarpKey(it) }) } }
    ed.warpSel = -1; ed.hap.click(); ed.commit()
    if (hadKeys) Toasts.show("Warp keyframes cleared for the new grid")
}

private fun warpApply(ed: EditorState, id: String, kind: String) {
    if (!fxOk(ed, id)) return
    val wc = ed.clipOf(id)?.fx?.wp?.c ?: return
    val off = if (kind == "flat") DoubleArray(wc * wc * 2) else warpPreset(kind, wc)
    ed.setProps(id, off.mapIndexed { i, v -> WKEYS[i] to v })
    ed.hap.click(); ed.commit()
}

/* ---------------- masuk mode ---------------- */

/** Masuk mode efek: playhead masuk ke klip, stage dikunci ke klip ini, sheet SAMA dengan inspektur (morph dari dock). */
fun openFx(ed: EditorState, id: String, mode: String) {
    val c = ed.clipOf(id) ?: return; val m = c.m ?: return
    if (c.type != "media" || m.kind == "audio") return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    ed.sel = ClipSel(id)
    // Mask / Key yang belum aktif cuma punya SATU item (Shape / Method): buka langsung supaya pilihannya terlihat, bukan satu ubin kesepian.
    // Setelah aktif, rel kembali seperti biasa (tertutup, ubin per properti).
    ed.railOpen = false
    ed.inspSel.remove("$id#$mode")
    ed.penSel = -1; ed.warpSel = -1; ed.pickMode = false; ed.fxActive = false; ed.fxSnap = 0
    if (mode == "warp") ed.modify(id) { initWarp(it) }
    PointView.newSession(if (mode == "warp") PtTool.Move else PtTool.Idle)   // warp hanya punya alat Move; pen/mask mulai tanpa alat aktif
    val close = {
        ed.fxId = null; ed.fxMode = ""; ed.fxActive = false; ed.fxSnap = 0; ed.pickMode = false; ed.lockId = null
        if (mode == "warp") ed.modify(id) { cleanWarp(it) }
        ed.commit()
    }
    // warp = sheet titik yang pendek (alat, gembok, pencacah) + halaman anak "More" (kisi, preset, ...); mask / key tetap rel biasa
    val mk = c.fx?.mk?.kind ?: "none"
    if (mode == "warp") ed.openPanel(pointSpec(onClose = close) { PointPanel(ed, id, "warp") })
    else if (mode == "mask" && mk != "none") ed.openPanel(PanelSpec(.40f, onClose = close, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { FxPanel(ed, id, mode, true) })
    else ed.openPanel(PanelSpec(.40f, onClose = close, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { FxPanel(ed, id, mode) })
    ed.fxId = id; ed.fxMode = mode; ed.lockId = id
    // pen: langsung ke editor titik; Back jatuh ke kartu mask, bukan ke pemilih jenis
    if (mode == "mask" && mk == "pen") ed.openChild(pointSpec { PointPanel(ed, id, "mask") })
    when (mode) {
        "mask" -> hint("mask", "Pick a shape · drag to move · pinch to resize and rotate")
        "warp" -> hint("warp", "Drag a point to bend the image · pinch to zoom · lock a point for fine control")
        "key" -> hint("key", "Choose a method, then tap a color on the image")
    }
}

/* ---------------- panel ---------------- */

@Composable
fun FxPanel(ed: EditorState, id: String, mode: String, edit: Boolean = false, group: String = "", title: String? = null) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id)?.m != null } }
    val cname by remember(id) { derivedStateOf { ed.clipOf(id)?.name ?: "" } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, "media", title ?: when (mode) { "mask" -> "Mask"; "key" -> "Key"; else -> "Warp" }, when (mode) { "mask" -> Sym.Gesture; "key" -> Sym.Colorize; else -> Sym.GridOn })
        FxBody(ed, id, mode, edit, group)
    }
}

@Composable
private fun ColumnScope.FxBody(ed: EditorState, id: String, mode: String, edit: Boolean, group: String) {
    val c = ed.clipOf(id) ?: return
    // Mask / Key: halaman induk = foto pilihan, halaman anak (edit) = pengaturan saja (tanpa item Shape / Method lagi)
    val off = if (mode == "mask") "none" else "off"
    val kind = if (mode == "mask") c.fx?.mk?.kind ?: "none" else c.fx?.ky?.mode ?: "off"
    val picking = mode != "warp" && !edit
    if (edit && mode != "warp" && kind == off) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    if (picking) LaunchedEffect(Unit) { ed.pickMode = false; ed.penSel = -1; ed.railOpen = false }
    var items = when (mode) { "mask" -> maskItems(ed, id, c).drop(1); "key" -> keyItems(ed, id, c).drop(1); else -> warpItems(ed, id, c) }
    // Mask: wizard kartu (Type, Points, Size & position, Edge)
    if (mode == "mask" && edit) {
        fun groupOf(key: String) = when (key.substringAfterLast(':')) { "nodes" -> "points"; "mw", "mh", "mr", "mq", "pts", "inner", "mx", "my" -> "size"; else -> "edge" }
        if (group.isEmpty()) {
            val name = mapOf("rect" to "Rectangle", "ellipse" to "Ellipse", "poly" to "Polygon", "star" to "Star", "pen" to "Pen")[kind] ?: kind
            val by = items.groupBy { groupOf(it.key) }
            val cards = listOfNotNull(typeCard(name, false), by["points"]?.let { HubCard("points", "Points", it) },
                by["size"]?.let { HubCard("size", "Size & position", it) }, by["edge"]?.let { HubCard("edge", "Edge & layers", it) })
            CardHub(cards) { card, i ->
                if (card.key == "points") { PointView.newSession(); ed.openChild(pointSpec { PointPanel(ed, id, "mask") }) }
                else ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) {
                    if (card.key == "type") FxPanel(ed, id, "mask", false, title = "Type") else FxPanel(ed, id, "mask", true, card.key, card.title)
                }.also { it.wizIdx = i })
            }
            return
        }
        items = items.filter { groupOf(it.key) == group }.ifEmpty { items }
    }
    val ik = "$id#$mode#$group"
    var selKey by remember(id, mode) { mutableStateOf(ed.inspSel[ik] ?: items.firstOrNull()?.key.orEmpty()) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
        val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
        MorphPart(sch, "rail", true, Modifier.pageBody().fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
            if (picking) {
                val types = if (mode == "mask") listOf("none" to "None", "rect" to "Rectangle", "ellipse" to "Ellipse", "poly" to "Polygon", "star" to "Star", "pen" to "Pen")
                    else listOf("off" to "None", "color" to "Color", "range" to "Hue", "chroma" to "Chroma", "luma" to "Luma")
                FxTypePicker(types, kind) { k ->
                    // ketuk yang sudah aktif = langsung edit, nilainya tidak diulang
                    if (k != kind) { if (mode == "mask") setMaskKind(ed, id, k) else setKeyMode(ed, id, k) }
                    val now = ed.clipOf(id)?.fx.let { if (mode == "mask") it?.mk?.kind else it?.ky?.mode }
                    if (mode == "mask") { if (now == k) { if (k == off) ed.closePanel() else openFx(ed, id, mode) } }
                    else if (k != off && now == k) {
                        // mask pen: titiknya diedit di sheet titik yang pendek (rel sisanya = halaman "More"); selain itu rel biasa
                        if (mode == "mask" && k == "pen") { PointView.newSession(); ed.openChild(pointSpec { PointPanel(ed, id, "mask") }) }
                        else ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { FxPanel(ed, id, mode, true) })
                    }
                }
            }
            else PropRail(items, idx, 0, ed.railOpen, { ed.railOpen = it }) { selKey = items[it].key; ed.inspSel[ik] = selKey }
        } }
    }
}

@Composable
private fun ShapeGlyph(kind: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val fg = if (on) cs.onPrimary else cs.onSurface
    Box(Modifier.size(sicon(42f)).melar().clip(RoundedCornerShape(if (on) 20.dp else 12.dp)).background(if (on) cs.primary else cs.surfaceContainerHighest)
        .clickable { hap.click(); onClick() }, Alignment.Center) {
        when (kind) {
            "none" -> Ic(Sym.Block, tint = fg, size = 22.dp)
            "pen" -> Ic(Sym.Gesture, tint = fg, size = 22.dp)
            else -> Canvas(Modifier.size(20.dp)) {
                val w = size.width; val st = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                when (kind) {
                    "rect" -> drawRoundRect(fg, Offset(1.dp.toPx(), 2.dp.toPx()), androidx.compose.ui.geometry.Size(w - 2.dp.toPx(), w - 4.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()), style = st)
                    "ellipse" -> drawOval(fg, Offset(1.dp.toPx(), 3.dp.toPx()), androidx.compose.ui.geometry.Size(w - 2.dp.toPx(), w - 6.dp.toPx()), style = st)
                    "poly" -> { val p = Path(); for (i in 0 until 6) { val a = -PI / 2 + i * PI / 3; val x = w / 2 + cos(a).toFloat() * (w / 2 - 1.5.dp.toPx()); val y = w / 2 + sin(a).toFloat() * (w / 2 - 1.5.dp.toPx()); if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, fg, style = st) }
                    else -> { val p = Path(); for (i in 0 until 10) { val a = -PI / 2 + i * PI / 5; val r = (if (i % 2 == 0) 1f else .45f) * (w / 2 - 1.dp.toPx()); val x = w / 2 + cos(a).toFloat() * r; val y = w / 2 + sin(a).toFloat() * r; if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }; p.close(); drawPath(p, fg, style = st) }
                }
            }
        }
    }
}

private fun slider(ed: EditorState, id: String, c: Clip, k: String, label: String? = null): RailItem {
    val it0 = propItem(ed, id, XPD[k]!!, c)
    return if (label == null) it0 else RailItem(it0.key, label, it0.icon, it0.mark, it0.slider, it0.curveSeg, it0.onCurve, it0.control)
}

@Composable
private fun RowScope.RailNote(text: String) = Text(text, Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)

private fun maskItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val mk = c.fx?.mk ?: MaskSpec(); val on = mk.kind != "none" && (mk.kind != "pen" || mk.pen.size >= 3)
    val items = mutableListOf<RailItem>()
    items += RailItem("shape", "Shape", Sym.Category, mk.kind != "none") {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("none", "rect", "ellipse", "poly", "star", "pen").forEach { k -> ShapeGlyph(k, mk.kind == k) { setMaskKind(ed, id, k) } }
        }
    }
    // titik pen (pilih / geser / tambah / hapus / halus-tajam) ada di sheet titik (PointPanel); di sini hanya yang menyentuh seluruh jalur
    if (mk.kind == "pen") items += RailItem("nodes", "Path", Sym.Gesture, mk.pen.isNotEmpty()) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Smooth all", {
                if (fxOk(ed, id)) { val cur = penNowOf(ed, id); penWrite(ed, id, cur.indices.map { penSmoothAt(cur, it) }); ed.commit(); ed.hap.click() }
            }, icon = Sym.AutoFixHigh)
            Chip("Clear", { if (fxOk(ed, id)) { penWrite(ed, id, emptyList()); ed.penSel = -1; ed.commit(); ed.hap.click() } }, icon = Sym.Refresh)
        }
    }
    if (on) {
        items += slider(ed, id, c, "mf")
        items += slider(ed, id, c, "mo")
        items += RailItem("masks", "Masks", Sym.Layers, c.fx?.more?.isNotEmpty() == true) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val fx = c.fx ?: FxSpec()
                fun go(f: (MutableList<MaskSpec>, Int) -> Int) { if (fxOk(ed, id)) { ed.modify(id) { maskEdit(it, f) }; ed.penSel = -1; ed.commit(); ed.hap.click() } }
                val names = mapOf("add" to "Add", "sub" to "Subtract", "int" to "Intersect")
                val cur = fx.at.coerceIn(0, fx.more.size)
                maskList(fx).forEachIndexed { i, m -> Chip("${i + 1} ${names[m.op]}", { go { _, _ -> i } }, icon = if (i == cur) Sym.Check else Sym.Layers) }
                Chip("New", { go { l, _ -> l.add(MaskSpec(kind = "ellipse", w = .5, h = .5)); l.lastIndex } }, icon = Sym.Add)
                Chip("Mode", { go { l, i -> l[i] = l[i].copy(op = when (l[i].op) { "add" -> "sub"; "sub" -> "int"; else -> "add" }); i } }, icon = Sym.Contrast)
                if (cur > 0) Chip("Move up", { go { l, i -> l.add(i - 1, l.removeAt(i)); i - 1 } }, icon = Sym.KeyboardArrowUp)
                if (fx.more.isNotEmpty()) Chip("Delete", { go { l, i -> l.removeAt(i); i - 1 } }, icon = Sym.Delete)
            }
        }
        items += slider(ed, id, c, "mw", if (mk.kind == "pen") "Size" else "Width")
        if (mk.kind != "pen") items += slider(ed, id, c, "mh")
        items += slider(ed, id, c, "mr")
        if (mk.kind == "rect") items += slider(ed, id, c, "mq")
        if (mk.kind == "poly" || mk.kind == "star") items += RailItem("pts", if (mk.kind == "poly") "Sides" else "Points", Sym.ConversionPath, false,
            slider = RailSlider({ ed.clipOf(id)?.fx?.mk?.n?.toDouble() ?: 6.0 }, 3.0, 12.0, 1.0, 6.0,
                { v -> ed.modify(id) { cc -> cc.fxMap { s -> s.copy(mk = s.mk.copy(n = v.roundToInt())) } } }, { ed.commit() }, { (ed.clipOf(id)?.fx?.mk?.n ?: 6).toString() })) {}
        if (mk.kind == "star") items += RailItem("inner", "Depth", Sym.Tune, false,
            slider = RailSlider({ ed.clipOf(id)?.fx?.mk?.inner ?: .5 }, .15, .9, .01, .5,
                { v -> ed.modify(id) { cc -> cc.fxMap { s -> s.copy(mk = s.mk.copy(inner = v)) } } }, { ed.commit() }, { pct(ed.clipOf(id)?.fx?.mk?.inner ?: .5) })) {}
        items += slider(ed, id, c, "mx"); items += slider(ed, id, c, "my")
        items += RailItem("inv", "Invert", Sym.InvertColors, mk.inv) {
            RailNote(if (mk.inv) "Showing outside the shape" else "Showing inside the shape")
            RailToggle(mk.inv) { v -> if (fxOk(ed, id)) { ed.modify(id) { cc -> cc.fxMap { s -> s.copy(mk = s.mk.copy(inv = v)) } }; ed.commit() } }
        }
        items += RailItem("reset", "Remove", Sym.Refresh, false) {
            RailNote("Remove mask"); IBtn(Sym.Refresh, { maskReset(ed, id) }, sel = true, size = 40.dp)
        }
    }
    return items
}

private fun keyItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val ky = c.fx?.ky ?: KeySpec()
    val items = mutableListOf<RailItem>()
    items += RailItem("method", "Method", Sym.Colorize, ky.mode != "off") {
        RailSeg(listOf("off" to "Off", "color" to "Color", "range" to "Hue", "chroma" to "Chroma", "luma" to "Luma"), ky.mode, { setKeyMode(ed, id, it) }, Modifier.weight(1f))
    }
    if (ky.mode == "off") return items
    items += RailItem("pick", "Pick", Sym.Colorize, ed.pickMode) {
        if (ky.mode != "luma") Box(Modifier.size(30.dp).clip(CircleShape).background(Color(ky.color)))
        RailNote(if (ed.pickMode) "Tap or drag on the image" else if (ky.mode == "luma") "Pick a brightness" else "Pick a color")
        if (ky.mode == "chroma") {
            Chip("Green", { setKeyColor(ed, id, 0xFF1FB454.toInt()) }, height = 34.dp)
            Spacer(Modifier.width(4.dp))
            Chip("Blue", { setKeyColor(ed, id, 0xFF1F5CDC.toInt()) }, height = 34.dp)
            Spacer(Modifier.width(4.dp))
        }
        IBtn(Sym.Colorize, { ed.pickMode = !ed.pickMode }, sel = ed.pickMode, size = 40.dp)
    }
    when (ky.mode) {
        "color", "chroma" -> { items += slider(ed, id, c, "kt"); items += slider(ed, id, c, "ks"); items += slider(ed, id, c, "kp") }
        "range" -> { items += slider(ed, id, c, "kh"); items += slider(ed, id, c, "kw"); items += slider(ed, id, c, "kn"); items += slider(ed, id, c, "ks"); items += slider(ed, id, c, "kp") }
        "luma" -> { items += slider(ed, id, c, "ll"); items += slider(ed, id, c, "lh"); items += slider(ed, id, c, "lf") }
    }
    if (ky.mode != "chroma") {
        items += RailItem("act", "Action", Sym.InvertColors, ky.act != "remove") {
            RailSeg(listOf("remove" to "Remove", "keep" to "Keep only", "edit" to "Edit"), ky.act, { setKeyAct(ed, id, it) }, Modifier.weight(1f))
        }
        if (ky.act == "edit") { items += slider(ed, id, c, "ea"); items += slider(ed, id, c, "es"); items += slider(ed, id, c, "eb") }
    }
    items += RailItem("bg", "Backdrop", Sym.GridOn, false) {
        RailNote("Checkerboard preview"); RailToggle(ed.fxChecker) { ed.fxChecker = it }
    }
    items += RailItem("reset", "Clear", Sym.Refresh, false) {
        RailNote("Clear key"); IBtn(Sym.Refresh, { keyReset(ed, id) }, sel = true, size = 40.dp)
    }
    return items
}

private fun warpItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val wp = c.fx?.wp ?: WarpSpec()
    val moved = wp.p.any { abs(it) > 1e-6 } || c.kf.keys.any { isWarpKey(it) }
    val items = mutableListOf<RailItem>()
    items += RailItem("grid", "Grid", Sym.GridOn, false) {
        RailSeg(listOf(3 to "3×3", 4 to "4×4", 5 to "5×5"), wp.c, { setWarpDensity(ed, id, it) }, Modifier.weight(1f))
    }
    items += RailItem("preset", "Presets", Sym.Style, false) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("bulge" to "Bulge", "pinch" to "Pinch", "wave" to "Wave", "lean" to "Lean", "twist" to "Twist").forEach { (k, l) -> Chip(l, { warpApply(ed, id, k) }) }
        }
    }
    items += RailItem("soft", "Pull", Sym.Tune, ed.warpSoft) {
        RailNote(if (ed.warpSoft) "Neighbors follow" else "Single point"); RailToggle(ed.warpSoft) { ed.warpSoft = it }
    }
    items += RailItem("net", "Grid lines", Sym.GridOn, !ed.warpNet) {
        RailNote(if (ed.warpNet) "Showing the grid" else "Grid hidden"); RailToggle(ed.warpNet) { ed.warpNet = it }
    }
    items += RailItem("flat", "Flatten", Sym.Refresh, moved) {
        RailNote(if (moved) "Back to the original shape" else "Already flat"); IBtn(Sym.Refresh, { warpApply(ed, id, "flat") }, sel = true, enabled = moved, size = 40.dp)
    }
    return items
}

/* ---------------- geometri layar ---------------- */

/** Transformasi layer media: ruang lokal (px kotak, pusat = 0,0) <-> layar. */
internal class FxTf(lay: Layer, g: StageGeo) {
    private val m = lay.drawLin(); private val k = g.k.toDouble()
    private val inv = linInv(m) ?: linId()
    /** skala rata-rata layar (akar |det|) untuk ukuran ambang / handle; tepat untuk layer proporsional */
    val sc = sqrt(abs(linDet(m))).toFloat().coerceAtLeast(1e-4f) * g.k
    val ox = g.cx + (lay.x + lay.dx).toFloat() * g.k; val oy = g.cy + (lay.y + lay.dy).toFloat() * g.k
    fun sx(lx: Float, ly: Float) = ox + ((m[0] * lx + m[2] * ly) * k).toFloat()
    fun sy(lx: Float, ly: Float) = oy + ((m[1] * lx + m[3] * ly) * k).toFloat()
    fun lx(px: Float, py: Float): Float { val dx = (px - ox) / k; val dy = (py - oy) / k; return (inv[0] * dx + inv[2] * dy).toFloat() }
    fun ly(px: Float, py: Float): Float { val dx = (px - ox) / k; val dy = (py - oy) / k; return (inv[1] * dx + inv[3] * dy).toFloat() }
    fun s(lx: Float, ly: Float) = Offset(sx(lx, ly), sy(lx, ly))
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Titik kontur mask geometri di ruang mask (px, pusat mask, sebelum putar): [x0,y0,x1,y1,...], tertutup tanpa pengulangan. */
internal fun maskOutline(m: MaskNow, bw: Float, bh: Float): FloatArray {
    val hw = m.w * bw / 2f; val hh = m.h * bh / 2f
    val out = ArrayList<Float>()
    when (m.kind) {
        "rect" -> {
            val r = (m.q * min(hw, hh)).coerceAtLeast(0f)
            // searah jarum jam (y ke bawah): kanan-atas, kanan-bawah, kiri-bawah, kiri-atas
            val cx = floatArrayOf(hw - r, hw - r, -hw + r, -hw + r); val cy = floatArrayOf(-hh + r, hh - r, hh - r, -hh + r)
            for (k in 0..3) for (s in 0..6) {
                val ang = Math.toRadians((k * 90 - 90 + s * 15).toDouble()).toFloat()
                out += cx[k] + cos(ang) * r; out += cy[k] + sin(ang) * r
            }
        }
        "ellipse" -> for (i in 0 until 72) { val a = i * 2 * PI / 72; out += (cos(a) * hw).toFloat(); out += (sin(a) * hh).toFloat() }
        "poly" -> for (i in 0 until m.n) { val a = -PI / 2 + i * 2 * PI / m.n; out += (cos(a) * hw).toFloat(); out += (sin(a) * hh).toFloat() }
        "star" -> for (i in 0 until m.n * 2) { val a = -PI / 2 + i * PI / m.n; val r = if (i % 2 == 0) 1f else m.inner; out += (cos(a) * hw * r).toFloat(); out += (sin(a) * hh * r).toFloat() }
    }
    return out.toFloatArray()
}

/* ---------------- overlay ---------------- */

internal fun DrawScope.drawFxOverlay(ed: EditorState, l: Layer, bw: Float, bh: Float, g: StageGeo, primary: Color, tertiary: Color) {
    val c = ed.clipOf(l.c.id) ?: return
    val tf = FxTf(l, g)
    val dark = Color.Black.copy(alpha = .38f)
    // bingkai kotak media (halus)
    run {
        val p = Path(); val pts = listOf(-bw / 2 to -bh / 2, bw / 2 to -bh / 2, bw / 2 to bh / 2, -bw / 2 to bh / 2)
        pts.forEachIndexed { i, q -> val o = tf.s(q.first, q.second); if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }; p.close()
        drawPath(p, primary.copy(alpha = .35f), style = Stroke(1.dp.toPx()))
    }
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    when (ed.fxMode) {
        "mask" -> {
            val mn = maskNow(c, tl) ?: return
            val rad = Math.toRadians(mn.r.toDouble()); val cs = cos(rad).toFloat(); val sn = sin(rad).toFloat()
            val cx = mn.x * bw; val cy = mn.y * bh
            if ((ed.fxSnap and 1) != 0) { val a = tf.s(0f, -bh / 2); val b = tf.s(0f, bh / 2); drawLine(tertiary, a, b, 1.5.dp.toPx()) }
            if ((ed.fxSnap and 2) != 0) { val a = tf.s(-bw / 2, 0f); val b = tf.s(bw / 2, 0f); drawLine(tertiary, a, b, 1.5.dp.toPx()) }
            if (mn.kind == "pen") {
                val s = mn.w
                fun lxF(fx: Float, fy: Float) = cx + fx * bw * s * cs - fy * bh * s * sn
                fun lyF(fx: Float, fy: Float) = cy + fx * bw * s * sn + fy * bh * s * cs
                fun scr(fx: Double, fy: Double) = tf.s(lxF(fx.toFloat(), fy.toFloat()), lyF(fx.toFloat(), fy.toFloat()))
                drawPenOverlay(mn.pen, true, ed.penSel, { fx, fy -> scr(fx, fy) }, primary, tertiary, PointView.tool == PtTool.Move && PointView.locked,
                    penCuts(mn.pen, penShapes(c), true).mapTo(HashSet()) { it.idx })
            } else {
                val pts = maskOutline(mn, bw, bh)
                if (pts.size >= 6) {
                    val path = Path()
                    for (i in 0 until pts.size / 2) {
                        val x = pts[2 * i]; val y = pts[2 * i + 1]
                        val o = tf.s(cx + x * cs - y * sn, cy + x * sn + y * cs)
                        if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                    }
                    path.close()
                    drawPath(path, dark, style = Stroke(3.6.dp.toPx(), join = StrokeJoin.Round)); drawPath(path, primary, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                    val hw = mn.w * bw / 2f; val hh = mn.h * bh / 2f
                    for ((hx, hy) in listOf(hw to 0f, -hw to 0f, 0f to hh, 0f to -hh)) {
                        val o = tf.s(cx + hx * cs - hy * sn, cy + hx * sn + hy * cs)
                        drawCircle(Color.White, 8.dp.toPx(), o); drawCircle(primary, 8.dp.toPx(), o, style = Stroke(2.2.dp.toPx()))
                    }
                }
            }
        }
        "warp" -> {
            if (!ed.warpNet) return
            val wc = c.fx?.wp?.c ?: return
            val off = l.fx?.warp ?: FloatArray(wc * wc * 2)
            if (off.size != wc * wc * 2) return
            val tmp = FloatArray(2)
            fun pos(gu: Float, gv: Float): Offset { warpAt(off, wc, gu, gv, tmp); return tf.s(((gu / (wc - 1)) + tmp[0] - .5f) * bw, ((gv / (wc - 1)) + tmp[1] - .5f) * bh) }
            val net = Path()
            val sub = 8
            for (j in 0 until wc) { val p0 = pos(0f, j.toFloat()); net.moveTo(p0.x, p0.y); for (s in 1..(wc - 1) * sub) { val p = pos(s.toFloat() / sub, j.toFloat()); net.lineTo(p.x, p.y) } }
            for (i in 0 until wc) { val p0 = pos(i.toFloat(), 0f); net.moveTo(p0.x, p0.y); for (s in 1..(wc - 1) * sub) { val p = pos(i.toFloat(), s.toFloat() / sub); net.lineTo(p.x, p.y) } }
            drawPath(net, dark, style = Stroke(3.dp.toPx())); drawPath(net, Color.White.copy(alpha = .9f), style = Stroke(1.2.dp.toPx()))
            val lk = PointView.locked && ed.warpSel in 0 until wc * wc
            for (j in 0 until wc) for (i in 0 until wc) {
                val p = pos(i.toFloat(), j.toFloat()); val sel = ed.warpSel == j * wc + i
                if (sel) {
                    if (lk) drawCircle(primary.copy(alpha = .35f), 18.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                    drawCircle(primary, 10.dp.toPx(), p); drawCircle(Color.White, 10.dp.toPx(), p, style = Stroke(2.dp.toPx()))
                }
                else { val al = if (lk) .3f else 1f; drawCircle(Color.White.copy(alpha = al), 5.5.dp.toPx(), p); drawCircle(primary.copy(alpha = al), 5.5.dp.toPx(), p, style = Stroke(2.dp.toPx())) }
            }
        }
        "vec", "tpath" -> drawVecOverlay(ed, l, c, tf, tl, primary, tertiary)
        else -> {}
    }
}

/* ---------------- gestur ---------------- */

private suspend fun AwaitPointerEventScope.drain() { while (true) { val ev = awaitPointerEvent(); if (ev.changes.none { it.pressed }) break } }

/** Semua gestur stage saat mode Mask / Key / Warp aktif. Nilai ditulis lewat jalur keyframe (setProps / modify); commit di akhir gestur = satu langkah undo. */
internal suspend fun AwaitPointerEventScope.fxGesture(ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float) {
    val id = ed.fxId ?: return
    val lay = ed.layerOf(id)
    if (lay == null || ed.project.isLockedId(id)) { if (lay != null) ed.lockedToast(); drain(); return }
    ed.touchStart()
    val W = ed.project.canvas.w.toFloat(); val H = ed.project.canvas.h.toFloat()
    val (bw, bh) = ed.painter.boxOf(lay, W, H)
    when (ed.fxMode) {
        "mask" -> {
            val c0 = ed.clipOf(id) ?: return
            val mn = maskNow(c0, (ed.tc - c0.start).coerceIn(0.0, c0.dur))
            if (mn == null) { drain(); return }
            if (mn.kind == "pen") penGesture(ed, down, g, dn, lay, id, bw, bh, mn) else shapeGesture(ed, down, g, dn, lay, id, bw, bh, mn)
        }
        "key" -> keyGesture(ed, down, id)
        "warp" -> warpGesture(ed, down, g, dn, lay, id, bw, bh)
        "vec", "tpath" -> vecGesture(ed, down, g, dn, lay, id)
        else -> drain()
    }
}

private suspend fun AwaitPointerEventScope.keyGesture(ed: EditorState, down: PointerInputChange, id: String) {
    if (!ed.pickMode) { drain(); return }
    var busy = false; var last = 0L; var any = false
    fun pick(x: Float, y: Float) {
        if (busy) return
        busy = true
        ed.engine.pickColor(id, x, y) { a -> busy = false; if (a != null) { any = true; applyPick(ed, id, a) } }
    }
    ed.fxActive = true
    pick(down.position.x, down.position.y); ed.hap.tick()
    try {
        while (true) {
            val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            if (!ch.pressed) break
            val now = System.currentTimeMillis()
            if (now - last > 45) { last = now; pick(ch.position.x, ch.position.y) }
            ch.consume()
        }
    } finally {
        ed.fxActive = false; ed.pickMode = false
        ed.commit(); ed.hap.confirm()
    }
}

private suspend fun AwaitPointerEventScope.shapeGesture(
    ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float, lay: Layer, id: String, bw: Float, bh: Float, mn: MaskNow,
) {
    val tf = FxTf(lay, g)
    val cx0 = mn.x * bw; val cy0 = mn.y * bh
    val rad = Math.toRadians(mn.r.toDouble()); val cs = cos(rad).toFloat(); val sn = sin(rad).toFloat()
    val hw = mn.w * bw / 2f; val hh = mn.h * bh / 2f
    fun mfx(px: Float, py: Float) = cs * (tf.lx(px, py) - cx0) + sn * (tf.ly(px, py) - cy0)
    fun mfy(px: Float, py: Float) = -sn * (tf.lx(px, py) - cx0) + cs * (tf.ly(px, py) - cy0)
    val hx = floatArrayOf(hw, -hw, 0f, 0f); val hy = floatArrayOf(0f, 0f, hh, -hh)
    val px0 = down.position.x; val py0 = down.position.y
    var mode = -1; var best = 32f * dn
    for (i in 0..3) {
        val o = tf.s(cx0 + hx[i] * cs - hy[i] * sn, cy0 + hx[i] * sn + hy[i] * cs)
        val d = hypot(o.x - px0, o.y - py0); if (d < best) { best = d; mode = i }
    }
    // mode: 0..3 = tepi (kanan, kiri, bawah, atas), -1 = geser
    val sx0 = mfx(px0, py0); val sy0 = mfy(px0, py0)
    val lx0 = tf.lx(px0, py0); val ly0 = tf.ly(px0, py0)
    val slop = 4f * dn; val thr = 8f * dn / tf.sc
    val minH = .015f * bw; val minV = .015f * bh
    var moved = false; var pinch = false; var snapNow = 0
    var pd0 = 1f; var pa0 = 0f; var pmx = 0f; var pmy = 0f
    fun write(vs: List<Pair<String, Double>>) { ed.setProps(id, vs) }
    ed.fxActive = true
    try {
        while (true) {
            val ev = awaitPointerEvent(); val pressed = ev.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                val a = pressed[0].position; val b = pressed[1].position
                val d = hypot(a.x - b.x, a.y - b.y).coerceAtLeast(1f); val ang = atan2(b.y - a.y, b.x - a.x)
                val mx = (a.x + b.x) / 2; val my = (a.y + b.y) / 2
                if (!pinch) { pinch = true; pd0 = d; pa0 = ang; pmx = tf.lx(mx, my); pmy = tf.ly(mx, my) }
                val f = (d / pd0).coerceIn(.2f, 5f)
                var dr = Math.toDegrees((ang - pa0).toDouble()).toFloat()
                var nr = mn.r + dr
                val q = (nr / 45f).roundToInt() * 45f
                snapNow = if (abs(nr - q) < 3f) { nr = q; snapNow or 4 } else snapNow and 4.inv()
                val ncx = cx0 + (tf.lx(mx, my) - pmx); val ncy = cy0 + (tf.ly(mx, my) - pmy)
                write(listOf("mx" to (ncx / bw).toDouble(), "my" to (ncy / bh).toDouble(), "mw" to (mn.w * f).toDouble().coerceIn(.02, 1.8), "mh" to (mn.h * f).toDouble().coerceIn(.02, 1.8), "mr" to nr.toDouble()))
                ed.fxSnap = snapNow; moved = true; ev.changes.forEach { it.consume() }
                continue
            }
            if (pinch) { if (pressed.isEmpty()) break else continue }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            if (!ch.pressed) break
            if (!moved && hypot(ch.position.x - px0, ch.position.y - py0) < slop) continue
            moved = true
            if (mode < 0) {
                var ncx = cx0 + (tf.lx(ch.position.x, ch.position.y) - lx0); var ncy = cy0 + (tf.ly(ch.position.x, ch.position.y) - ly0)
                var sn2 = 0
                if (abs(ncx) < thr) { ncx = 0f; sn2 = sn2 or 1 }
                if (abs(ncy) < thr) { ncy = 0f; sn2 = sn2 or 2 }
                if (sn2 != snapNow && sn2 != 0) ed.hap.tick()
                snapNow = sn2; ed.fxSnap = sn2
                write(listOf("mx" to (ncx / bw).toDouble(), "my" to (ncy / bh).toDouble()))
            } else {
                val dx = mfx(ch.position.x, ch.position.y) - sx0; val dy = mfy(ch.position.x, ch.position.y) - sy0
                var nhw = hw; var nhh = hh; var shx = 0f; var shy = 0f
                when (mode) {
                    0 -> { nhw = max(minH / 2, hw + dx / 2); shx = (nhw - hw) }
                    1 -> { nhw = max(minH / 2, hw - dx / 2); shx = -(nhw - hw) }
                    2 -> { nhh = max(minV / 2, hh + dy / 2); shy = (nhh - hh) }
                    else -> { nhh = max(minV / 2, hh - dy / 2); shy = -(nhh - hh) }
                }
                val ncx = cx0 + shx * cs - shy * sn; val ncy = cy0 + shx * sn + shy * cs
                write(listOf("mx" to (ncx / bw).toDouble(), "my" to (ncy / bh).toDouble(), "mw" to (nhw * 2 / bw).toDouble().coerceIn(.02, 1.8), "mh" to (nhh * 2 / bh).toDouble().coerceIn(.02, 1.8)))
            }
            ch.consume()
        }
    } finally {
        ed.fxActive = false; ed.fxSnap = 0
        if (moved) ed.commit()
    }
}

/** Host pen untuk mask pen: nilai ditulis ke jalur pen mask (statis). Dipakai gestur stage dan sheet titik. */
internal fun maskPenHost(ed: EditorState, id: String): PenHost = object : PenHost {
    override val closed = true
    override fun nodes(): List<PenNode> = penNowOf(ed, id)
    private fun cuts(): List<PenCut> = ed.clipOf(id)?.let { penCuts(nodes(), penShapes(it), true) } ?: emptyList()
    override fun hidden(): Set<Int> = cuts().mapTo(HashSet()) { it.idx }
    override fun set(nodes: List<PenNode>) = penWrite(ed, id, if (nodes.size == this.nodes().size) penExpand(nodes, cuts()) else nodes)
    override fun split(seg: Int, t: Double) = penWrite(ed, id, penSplit(nodes(), seg, t))
    override fun append(x: Double, y: Double) = penWrite(ed, id, nodes() + PenNode(x, y))
    override fun delete(idx: Int) = penWrite(ed, id, nodes().filterIndexed { i, _ -> i != idx })
}

/** Mask pen = editor pen bersama (PenEdit.kt). */
private suspend fun AwaitPointerEventScope.penGesture(
    ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float, lay: Layer, id: String, bw: Float, bh: Float, mn: MaskNow,
) = penGestureCore(ed, down, g, dn, lay, bw, bh, mn.w, mn.x * bw, mn.y * bh, mn.r, maskPenHost(ed, id))

private var lastWarpTapMs = 0L
private var lastWarpTapIdx = -1

/**
 * Warp = alat Move saja (tidak ada titik untuk ditambah / dihapus). Sentuhan dipilih dalam radius 30dp (di luar itu = tidak memegang apa pun, bukan "titik terdekat"),
 * tidak ada yang ditulis sebelum niat jelas, cubit tidak pernah menggeser titik. Bergembok: geser di mana pun = geser relatif titik terpilih (diperhalus menurut kecepatan).
 */
private suspend fun AwaitPointerEventScope.warpGesture(
    ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float, lay: Layer, id: String, bw: Float, bh: Float,
) {
    val c0 = ed.clipOf(id) ?: return
    val wp = c0.fx?.wp ?: return
    val wc = wp.c; val n = wc * wc
    val tl0 = (ed.tc - c0.start).coerceIn(0.0, c0.dur)
    val off0 = DoubleArray(n * 2) { evalProp(c0, WKEYS[it], tl0) }
    val tf = FxTf(lay, g)
    fun scr(i: Int): Offset {
        val u = (i % wc).toFloat() / (wc - 1); val v = (i / wc).toFloat() / (wc - 1)
        return tf.s((u + off0[i * 2].toFloat() - .5f) * bw, (v + off0[i * 2 + 1].toFloat() - .5f) * bh)
    }
    val px0 = down.position.x; val py0 = down.position.y
    val orig = ed.project; val sel0 = ed.warpSel
    val locked = PointView.locked && sel0 in 0 until n
    var idx = -1
    if (locked) idx = sel0
    else {
        var bd = 30f * dn
        for (i in 0 until n) { val o = scr(i); val d = hypot(o.x - px0, o.y - py0); if (d < bd) { bd = d; idx = i } }
    }
    val slop = 8f * dn
    val r = awaitIntent(down, slop)
    when (r.intent) {
        Intent.Gone -> return
        Intent.Zoom -> { pointZoom(); return }
        Intent.Tap -> {
            if (locked) return
            if (idx < 0) { if (sel0 >= 0) { ed.warpSel = -1; ed.hap.tick() }; return }
            ed.warpSel = idx; ed.hap.tick()
            // ketuk dua kali pada titik = kembalikan titik itu ke posisi asal
            val now = System.currentTimeMillis()
            if (lastWarpTapIdx == idx && now - lastWarpTapMs < 320) {
                ed.setProps(id, listOf(WKEYS[idx * 2] to 0.0, WKEYS[idx * 2 + 1] to 0.0)); ed.commit(); ed.hap.click(); lastWarpTapIdx = -1
            } else { lastWarpTapIdx = idx; lastWarpTapMs = now }
            return
        }
        Intent.Drag -> {}
    }
    val first = r.ch ?: return
    lastWarpTapIdx = -1
    if (idx < 0) { if (panOrIgnore(ed, down, first, slop, orig)) pointZoom(); return }
    ed.warpSel = idx
    if (!locked) ed.hap.tick()
    val anchor = scr(idx)
    val lx0 = tf.lx(first.position.x, first.position.y); val ly0 = tf.ly(first.position.x, first.position.y)
    var ax = 0.0; var ay = 0.0; var vs = 0f
    ed.fxActive = true
    PointView.loupe = anchor
    var zoomed = false
    try {
        zoomed = dragUntilUp(ed, down, first, slop, orig) { ch, prev ->
            val dfx: Double; val dfy: Double
            if (locked) {
                // relatif: delta layar -> delta lokal lewat transformasi layer (ikut putar / skala / zoom), diperhalus menurut kecepatan jari
                val dx = ch.position.x - prev.x; val dy = ch.position.y - prev.y
                val dt = (ch.uptimeMillis - ch.previousUptimeMillis).coerceAtLeast(1L) / 1000f
                val v = hypot(dx, dy) / dn / dt; vs = if (vs == 0f) v else vs * .6f + v * .4f
                val gn = nudgeGain(vs)
                ax += (tf.lx(dx * gn, dy * gn) - tf.lx(0f, 0f)) / bw.toDouble(); ay += (tf.ly(dx * gn, dy * gn) - tf.ly(0f, 0f)) / bh.toDouble()
                dfx = ax; dfy = ay
            } else {
                dfx = ((tf.lx(ch.position.x, ch.position.y) - lx0) / bw).toDouble(); dfy = ((tf.ly(ch.position.x, ch.position.y) - ly0) / bh).toDouble()
            }
            val ci = idx % wc; val cj = idx / wc
            val kv = ArrayList<Pair<String, Double>>(n * 2)
            for (j in 0 until n) {
                val d2 = ((j % wc) - ci).toDouble().pow(2) + ((j / wc) - cj).toDouble().pow(2)
                val w = if (j == idx) 1.0 else if (ed.warpSoft && d2 < 5.3) exp(-d2 / (2 * .85 * .85)) else 0.0
                if (w < .02) continue
                kv.add(WKEYS[j * 2] to (off0[j * 2] + dfx * w).coerceIn(-.95, .95))
                kv.add(WKEYS[j * 2 + 1] to (off0[j * 2 + 1] + dfy * w).coerceIn(-.95, .95))
            }
            ed.setProps(id, kv); ed.pushRender()
            PointView.loupe = if (locked) {
                val u = (idx % wc).toFloat() / (wc - 1); val v = (idx / wc).toFloat() / (wc - 1)
                tf.s((u + (off0[idx * 2] + dfx).toFloat() - .5f) * bw, (v + (off0[idx * 2 + 1] + dfy).toFloat() - .5f) * bh)
            } else anchor + (ch.position - first.position)
        }
    } finally {
        ed.fxActive = false
        PointView.loupe = Offset.Unspecified
        ed.commit()
    }
    if (zoomed) { ed.warpSel = sel0; pointZoom() }
}

/** Sorot titik yang kurvanya sedang dibuka (mask pen "pp<i>_<j>" atau titik shape / teks "n:<id>:…"). */
internal fun DrawScope.drawCurvePoint(ed: EditorState, lay: Layer, bw: Float, bh: Float, g: StageGeo, k: String, color: Color) {
    val c = ed.clipOf(lay.c.id) ?: return; val tl = (ed.tc - c.start).coerceIn(0.0, c.dur); val tf = FxTf(lay, g)
    val o = if (k.startsWith("pp")) {
        val mn = maskNow(c, tl) ?: return
        val p = mn.pen.getOrNull(k.drop(2).substringBefore('_').toIntOrNull() ?: return) ?: return
        val rad = Math.toRadians(mn.r.toDouble()); val x = p.coord(0).toFloat() * bw * mn.w; val y = p.coord(1).toFloat() * bh * mn.w
        val co = cos(rad).toFloat(); val si = sin(rad).toFloat()
        tf.s(mn.x * bw + x * co - y * si, mn.y * bh + x * si + y * co)
    } else if (k.startsWith("n:")) {
        val list = vecNodes(c, c.type == "text"); val i = list.indexOfFirst { it.id == k.split(':')[1] }
        val p = nodesAtList(c, list, tl).getOrNull(i) ?: return
        tf.s(p.coord(0).toFloat() * bw, p.coord(1).toFloat() * bh)
    } else return
    drawCircle(color.copy(alpha = .28f), 18.dp.toPx(), o)
    drawCircle(Color.White, 10.dp.toPx(), o, style = Stroke(4.dp.toPx()))
    drawCircle(color, 10.dp.toPx(), o, style = Stroke(2.dp.toPx()))
    drawCircle(color, 4.dp.toPx(), o)
}

/** Nama ramah untuk properti titik, mis. "Point 4 · X". */
internal fun pointLabel(c: Clip, k: String): String? {
    val part: String; val i: Int
    if (k.startsWith("pp")) {
        i = k.drop(2).substringBefore('_').toIntOrNull() ?: return null
        part = listOf("X", "Y", "In X", "In Y", "Out X", "Out Y").getOrElse(k.substringAfter('_').toIntOrNull() ?: 0) { "" }
    } else if (k.startsWith("n:")) {
        i = vecNodes(c, c.type == "text").indexOfFirst { it.id == k.split(':')[1] }
        part = mapOf("x" to "X", "y" to "Y", "ix" to "In X", "iy" to "In Y", "ox" to "Out X", "oy" to "Out Y")[k.substringAfterLast(':')] ?: ""
    } else return null
    return "Point ${i + 1} · $part"
}
