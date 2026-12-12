package id.dinduy.splice

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/* =====================================================================================
 * ModeTools.kt — peta dock -> mode layar. Satu pintu: openTool(ed, id, tool).
 *   Teks  : text, style, animate, position, color, effects, arrange
 *   Shape : shape, fill, stroke, position, color, effects, arrange
 *   Media : position, crop, color, effects, mask, key, warp, audio (video), arrange
 *   Audio : audio, arrange
 *   Group / multi : position, arrange (+ color, effects untuk group tunggal)
 * Item properti dibangun oleh pembangun lama (transformItems, textStyleItems, maskItems, ...), lalu dibungkus ModeScreen (Mode.kt).
 * ===================================================================================== */

private val ANIM_KEYS = setOf("anim", "aunit", "n:adur", "n:astag", "aease", "adir", "n:adist", "aorder", "aout", "curve")

private fun toolTitle(tool: String, c: Clip?): String = when (tool) {
    "text" -> "Text"; "style" -> "Style"; "animate" -> "Animate"; "position" -> "Position"; "arrange" -> "Arrange"
    "shape" -> "Shape"; "fill" -> "Fill"; "stroke" -> "Stroke"; "crop" -> "Crop"; "color" -> "Color"; "effects" -> "Effects"
    "mask" -> "Mask"; "key" -> "Remove color"; "warp" -> "Warp"; "audio" -> "Audio"; else -> c?.name ?: "Edit"
}

/** Buka mode layar [tool] untuk klip / group [id]. Multi-select: ids = seleksi (hanya position & arrange). */
fun openTool(ed: EditorState, id: String, tool: String, focus: Boolean = false) {
    val c = ed.clipOf(id) ?: return
    val multi = ed.sel is MultiSel
    val ids = if (multi) ed.selIds.ifEmpty { listOf(id) } else listOf(id)
    if (ed.playing) ed.pause()
    if (tool in setOf("mask", "key", "warp", "color", "effects", "crop")) ed.warnBasicPreview(true)
    if (!multi && (ed.tc < c.start || ed.tc > c.start + c.dur)) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!multi && !c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    val session = ModeSession(ed.hist.last)
    when (tool) {
        "crop" -> { ed.cropAspect = null; ed.cropAspectKey = "free" }
        "mask", "key", "warp" -> { ed.penSel = -1; ed.warpSel = -1; ed.pickMode = false; ed.fxActive = false; ed.fxSnap = 0; if (tool == "warp") ed.modify(id) { initWarp(it) } }
        "fill", "stroke" -> {
            val x = viewOf(c).sh?.ext
            val pick = if (tool == "fill") x?.fills?.firstOrNull()?.id else x?.strokes?.firstOrNull()?.id
            if (pick != null) paintSel["$id#s"] = pick
        }
    }
    if (tool == "text" && focus) ed.inspSel["$id#text"] = "text"
    ed.inspSel.remove("$id#$tool").also { if (tool == "text" && focus) ed.inspSel["$id#text"] = "text" }
    val withScrub = !multi
    ed.openPanel(PanelSpec(.40f, onClose = {
        ed.cropId = null; ed.cropAspect = null; ed.cropAspectKey = "free"; ed.cropActive = false; ed.cropSnap = 0
        ed.fxId = null; ed.fxMode = ""; ed.fxActive = false; ed.fxSnap = 0; ed.pickMode = false
        if (tool == "warp") ed.modify(id) { cleanWarp(it) }
        ed.lockId = null; ed.commit()
    }, fromDock = true, dp = modeDp(ed, withScrub, false), flat = true, morph = true, dpFn = { modeDp(ed, withScrub, session.compact) }) {
        ToolPanel(ed, id, ids, tool, session, focus)
    })
    when (tool) { "crop" -> ed.cropId = id; "mask", "key", "warp" -> { ed.fxId = id; ed.fxMode = tool } }
    if (!c.isGroup && !multi) ed.lockId = id
}

@Composable
private fun ToolPanel(ed: EditorState, id: String, ids: List<String>, tool: String, session: ModeSession, focus: Boolean) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val multi = ids.size > 1
    val cs = MaterialTheme.colorScheme
    // teks: state editor di sini supaya tidak hilang saat pindah ikon
    val tf = remember(id) { mutableStateOf(c.tx?.text.orEmpty().let { s -> TextFieldValue(s, if (focus) TextRange(0, s.length) else TextRange(s.length)) }) }
    val fr = remember { FocusRequester() }
    if (tool == "text" && c.type == "text") {
        LaunchedEffect(tf.value.text) { if (tf.value.text != ed.clipOf(id)?.tx?.text) { ed.modify(id) { it.copy(tx = it.tx!!.copy(text = tf.value.text)) }; delay(600); ed.commit() } }
        LaunchedEffect(Unit) { if (focus) { delay(500); runCatching { fr.requestFocus() } } }
    }
    val items: List<RailItem> = when (tool) {
        "position" -> transformItems(ed, ids, if (multi) null else id, if (multi) null else { k ->
            Pair({ val cc = ed.clipOf(id); if (cc == null) -1 else segAt(cc, k, ed.tc - cc.start) }, { sg: Int -> openCurve(ed, id, k, sg) })
        })
        "arrange" -> arrangeItems(ed, id, ids, c)
        "text" -> {
            val t = c.tx
            if (t == null) emptyList() else listOf(
                RailItem("text", "Text", Icons.Rounded.TextFields) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 14.dp)) {
                        BasicTextField(tf.value, { tf.value = it }, Modifier.fillMaxWidth().focusRequester(fr),
                            textStyle = TextStyle(color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(650)), cursorBrush = SolidColor(cs.primary), maxLines = 2)
                    }
                },
                RailItem("font", "Font", Icons.Rounded.Title) {
                    RailSeg(listOf("sans" to "Sans", "serif" to "Serif", "mono" to "Mono"), t.font, { v -> ed.modify(id) { it.copy(tx = it.tx!!.copy(font = v)) }; ed.commit() }, Modifier.weight(1f))
                },
                propItem(ed, id, XPD["ts"]!!, c).copyWith(label = "Size"), propItem(ed, id, XPD["tw"]!!, c).copyWith(label = "Weight"),
            ) + textStyleItems(ed, id, c).filter { it.key == "align" } + listOf(
                RailItem("bg", "Pill", Icons.Rounded.Category, t.bg) {
                    Text("Pill background", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight(650), maxLines = 1)
                    RailToggle(t.bg) { v -> ed.modify(id) { it.copy(tx = it.tx!!.copy(bg = v)) }; ed.commit() }
                },
            )
        }
        "style" -> textStyleItems(ed, id, c).filter { it.key != "align" && it.key !in ANIM_KEYS }.map { if (it.key == "tpaint") it.copyWith(label = "Part") else it }
        "animate" -> textStyleItems(ed, id, c).filter { it.key in ANIM_KEYS }
        "shape" -> {
            val sh = c.sh
            if (sh == null) emptyList() else listOf(
                RailItem("shape", "Shape", Icons.Rounded.Category) {
                    RailShapes(PRESET_SHAPES, sh.shape, { k -> ed.modify(id) { pruneStyle(it.copy(name = SHAPES[k]!!.name, sh = it.sh!!.copy(shape = k))) }; ed.commit() }, Modifier.weight(1f))
                },
                RailItem("points", "Points", Icons.Rounded.Gesture, sh.shape == "path") {
                    Text(if (sh.shape == "path") "Custom path" else "Edit the outline", Modifier.weight(1f).padding(start = 4.dp), fontSize = 15.sp, fontWeight = FontWeight(650), maxLines = 1)
                    Chip("Edit points", { openVec(ed, id, false) }, icon = Icons.Rounded.Gesture, height = 40.dp)
                },
                propItem(ed, id, XPD["ss"]!!, c).copyWith(label = "Size"),
                RailItem("asp", "Stretch", Icons.Rounded.OpenInFull, slider = RailSlider({ ed.clipOf(id)?.sh?.asp ?: 1.0 }, .2, 3.0, .05, 1.0, { v -> ed.modify(id) { it.copy(sh = it.sh!!.copy(asp = v)) } }, { ed.commit() }, { String.format("%.2f", ed.clipOf(id)?.sh?.asp ?: 1.0) })) {},
            )
        }
        "fill", "stroke" -> shapeStyleItems(ed, id, c)
        "crop" -> cropItems(ed, id)
        "color" -> colorItems(ed, id, c)
        "effects" -> effectsItems(ed, id, c)
        "mask" -> maskItems(ed, id, c)
        "key" -> keyItems(ed, id, c)
        "warp" -> warpItems(ed, id, c)
        "audio" -> audioToolItems(ed, id, c)
        else -> emptyList()
    }
    // mode stage: eyedropper Key aktif -> sheet menyusut jadi bilah kecil
    val stageBase = remember(ed.pickMode) { ed.hist.last }
    val stage = if (tool == "key" && ed.pickMode) StageBar(
        "Tap or drag on the image to pick a color",
        onCancel = { ed.rollbackTo(stageBase); ed.pickMode = false }, onDone = { ed.pickMode = false },
    ) else null
    ModeScreen(ed, if (multi) null else id, toolTitle(tool, c), items, "$id#$tool", session, stage)
}

/* ---------------- Arrange ---------------- */

private fun arrangeItems(ed: EditorState, id: String, ids: List<String>, c: Clip): List<RailItem> {
    val out = ArrayList<RailItem>()
    if (ids.size > 1) {
        out += RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerControl(ed) }
        out += RailItem("vis", "Visible", Icons.Rounded.Visibility) { VisLockControl(ed, ids) }
        return out
    }
    if (c.isGroup) {
        out += RailItem("layer", "Layer", Icons.Rounded.FlipToFront) { LayerControl(ed) }
        out += RailItem("vis", "Visible", Icons.Rounded.Visibility) { VisLockControl(ed, ids) }
        out += RailItem("pivx", "Pivot X", Icons.Rounded.Anchor, slider = RailSlider({ ed.clipOf(id)?.ax ?: 0.0 }, -700.0, 700.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(id) { setAnchor(it, v, it.ay, 0.0) }) }, { ed.commit() }, { (ed.clipOf(id)?.ax ?: 0.0).roundToInt().toString() })) {}
        out += RailItem("pivy", "Pivot Y", Icons.Rounded.Anchor, slider = RailSlider({ ed.clipOf(id)?.ay ?: 0.0 }, -1000.0, 1000.0, 1.0, null,
            { v -> ed.live(ed.project.mapClip(id) { setAnchor(it, it.ax, v, 0.0) }) }, { ed.commit() }, { (ed.clipOf(id)?.ay ?: 0.0).roundToInt().toString() })) {}
        out += RailItem("name", "Name", Icons.Rounded.Edit) { NameControl(ed, id) }
        return out
    }
    val manage = manageItems(ed, id, c).associateBy { it.key }
    manage["time"]?.let { out += it }
    if (c.type == "media") {
        out += RailItem("speed", "Speed", Icons.Rounded.Speed, slider = RailSlider({ ed.clipOf(id)?.speed ?: 1.0 }, .25, 4.0, .05, 1.0, { v ->
            val cc = ed.clipOf(id) ?: return@RailSlider
            val f = ed.project.find(id); val next = f?.let { ed.project.rowsAt(it.path).getOrNull(it.ti)?.clips?.getOrNull(it.ci + 1) }
            val used = cc.dur * cc.speed; val lim = next?.let { it.start - cc.start } ?: Double.POSITIVE_INFINITY
            val sp = (v * 100).roundToInt() / 100.0
            ed.modify(id) { it.copy(speed = sp, dur = r3(min(used / sp, lim))) }; ed.seekTo(ed.t)
        }, { ed.commit() }, { "${ed.clipOf(id)?.speed ?: 1.0}x" })) {}
        if (!c.isAudioOnly) {
            if (c.m != null && isNative(c.m)) out += RailItem("fit", "Framing", Icons.Rounded.FitScreen) {
                Chip("Fit", { ed.fitMedia(id, false) }, Modifier.weight(1f)); Chip("Fill", { ed.fitMedia(id, true) }, Modifier.weight(1f))
            } else out += RailItem("fit", "Framing", Icons.Rounded.FitScreen) {
                RailSeg(listOf("cover" to "Fill", "contain" to "Fit"), c.m?.fit ?: "cover", { v -> ed.modify(id) { it.copy(m = it.m!!.copy(fit = v)) }; ed.commit() }, Modifier.weight(1f))
            }
            if (c.m?.kind == "sample") out += RailItem("tone", "Tone", Icons.Rounded.Palette) {
                val hues = listOf(55, 205, 140, 335, 285, 28, 100, 235); val cols = hues.map { oklch(.7, .14, it.toDouble()) }
                RailSwatches(oklch(.7, .14, c.m!!.hue.toDouble()), { col -> val i = cols.indexOf(col); if (i >= 0) { ed.modify(id) { it.copy(m = it.m!!.copy(hue = hues[i])) }; ed.commit() } }, Modifier.weight(1f), list = cols)
            }
        }
    }
    manage["layer"]?.let { out += it }; manage["vis"]?.let { out += it }; manage["lock"]?.let { out += it }
    manage["ax"]?.let { out += it }; manage["ay"]?.let { out += it }
    out += RailItem("name", "Name", Icons.Rounded.Edit) { NameControl(ed, id) }
    return out
}

/* ---------------- Audio ---------------- */

private fun audioToolItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val out = ArrayList<RailItem>()
    if (c.isAudioOnly) { out += propItem(ed, id, XPD["v"]!!, c).copyWith(label = "Volume"); out += audioItems(ed, id, c, false) }
    else out += audioItems(ed, id, c, true).map { if (it.key == "v") it.copyWith(label = "Volume") else it }
    if (c.type == "media" && c.m?.kind == "video") out += RailItem("extract", "Extract", AIcons.Wave) {
        Text("Move the sound onto its own track", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 2)
        Chip("Extract", { ed.extractSelAudio() }, icon = AIcons.Wave, height = 40.dp)
    }
    return out
}

/* ---------------- Color: filter, penyesuaian, kurva, LUT ---------------- */

private fun colorItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val out = ArrayList<RailItem>()
    val e = c.efx.firstOrNull { it.type == EFX_FILTER }
    out += RailItem("filter", "Filter", Icons.Rounded.FilterVintage, e != null) {
        Box(Modifier.weight(1f)) {
            FilterStrip(presetIdOf(e)) { pid ->
                val cur = ed.clipOf(id)?.efx?.firstOrNull { it.id == e?.id }
                when {
                    pid == "none" -> if (cur != null) efxEdit(ed, id) { removeEfx(it, cur.id) }
                    cur != null -> if (cur.ref != presetRef(pid)) efxEdit(ed, id) { cc -> setEfxRef(if (cur.on) cc else toggleEfx(cc, cur.id), cur.id, presetRef(pid)) }
                    else -> addFilter(ed, id, pid)
                }
            }
        }
    }
    if (e != null) {
        val key = efxKey(e.id, "amt")
        fun cur(): Double { val cc = ed.clipOf(id) ?: return 1.0; return valOf(cc, key, (ed.tc - cc.start).coerceIn(0.0, cc.dur)) }
        out += RailItem("filter:amt", "Strength", Icons.Rounded.Opacity, false,
            RailSlider({ cur() }, 0.0, 1.0, .01, 1.0, { v -> ed.setProp(id, key, v) }, { ed.commit() }, { "${(cur() * 100).roundToInt()}%" }),
            curveSeg = { val cc = ed.clipOf(id); if (cc == null) -1 else segAt(cc, key, ed.tc - cc.start) },
            onCurve = { seg -> openCurve(ed, id, key, seg) }).kf(key)
    }
    out += adjustItems(ed, id).first
    out += RailItem("curves", "Curves", Icons.Rounded.Timeline, c.efx.any { it.type == EFX_CURVE && it.on }) {
        Text("Fine tune light and color with a curve", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 2)
        Chip("Open", { openEffectPage(ed, id, EFX_CURVE) }, icon = Icons.Rounded.Timeline, height = 40.dp)
    }
    out += RailItem("lut", "LUT", Icons.Rounded.UploadFile, c.efx.any { it.type == EFX_LUT && it.on }) {
        Text("Apply a .cube color look", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 2)
        Chip("Open", { openEffectPage(ed, id, EFX_LUT) }, icon = Icons.Rounded.UploadFile, height = 40.dp)
    }
    return out
}

/** Halaman khusus (sub-halaman) untuk Curves / LUT. Efek dibuat bila belum ada. */
private fun openEffectPage(ed: EditorState, id: String, type: String) {
    val eid = ensureEfx(ed, id, type) ?: return
    ed.commit()
    ed.panelSub(onClose = { ed.commit() }, frac = .56f) { EffectPage(ed, id, eid, type) }
}

@Composable
private fun EffectPage(ed: EditorState, id: String, eid: String, type: String) {
    val c = ed.clipOf(id); val e = c?.efx?.firstOrNull { it.id == eid }
    if (c == null || e == null) { LaunchedEffect(Unit) { ed.panelBack() }; return }
    Column(Modifier.fillMaxSize().padding(bottom = 12.dp + navBottom())) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (type == EFX_CURVE) "Curves" else "LUT", Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight(850))
            Btn("Done", { ed.panelBack() })
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp), Alignment.Center) {
            if (type == EFX_CURVE) CurveEditor(ed, id, c, e)
            else Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { LutRow(ed, id, e, Modifier.weight(1f)) }
        }
    }
}

/* ---------------- Effects: blur, blend, tumpukan ---------------- */

private fun effectsItems(ed: EditorState, id: String, c: Clip): List<RailItem> {
    val out = ArrayList<RailItem>()
    out += adjustItems(ed, id, listOf(EFX_BLUR)).first.map { it.copyWith(label = "Blur") }
    val def = blendDef(c.bm)
    out += RailItem("blend", "Blend mode", Icons.Rounded.Tonality, def.code != BM_NORMAL) {
        Box(Modifier.weight(1f)) { BlendStrip(def.id) { pid -> if (pid != def.id) efxEdit(ed, id) { setBlend(it, pid) } } }
    }
    out += RailItem("stack", "Effect stack", Icons.Rounded.AutoAwesome, c.efx.isNotEmpty()) {
        Text(if (c.efx.isEmpty()) "No effects yet" else "${c.efx.size} effect" + if (c.efx.size > 1) "s" else "", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight(650), maxLines = 1)
        Chip("Open", { ed.panelSub(onClose = { ed.commit() }, frac = .7f) { EffectStackPage(ed, id) } }, icon = Icons.Rounded.AutoAwesome, height = 40.dp)
    }
    return out
}

/* ---------------- Transition / Canvas / Export (tanpa baris waktu) ---------------- */

fun openTransition(ed: EditorState, id: String) {
    val f = ed.project.find(id) ?: return; val prev = ed.project.rowsAt(f.path).getOrNull(f.ti)?.clips?.getOrNull(f.ci - 1) ?: return
    if (ed.playing) ed.pause(); val t0 = ed.t
    val maxD = (max(.3, min(2.0, min(prev.dur, f.c.dur))) * 100).roundToInt() / 100.0
    val session = ModeSession(ed.hist.last)
    if (f.c.trans == null) ed.modify(id) { it.copy(trans = Trans("slide", min(.8, maxD))) }
    ed.openPanel(PanelSpec(.4f, onClose = { ed.clipOf(id)?.let { if (it.trans?.type == "none") ed.modify(id) { c -> c.copy(trans = null) } }; ed.commit(); ed.seekTo(t0) },
        fromDock = true, dp = modeDp(ed, false, false), flat = true, morph = true) { TransitionMode(ed, id, maxD, session) })
}

@Composable
private fun TransitionMode(ed: EditorState, id: String, maxD: Double, session: ModeSession) {
    val c = ed.clipOf(id) ?: run { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var restart by remember { mutableIntStateOf(0) }
    LaunchedEffect(restart) {
        var ph = 0.0; var last = withFrameNanosCompat()
        while (true) {
            val now = withFrameNanosCompat(); ph += (now - last) / 1e9; last = now
            val cl = ed.clipOf(id) ?: break; val d = cl.trans?.dur ?: .6
            val s0 = max(0.0, cl.start - d / 2 - .6); val s1 = cl.start + d / 2 + .6; val len = s1 - s0 + .4
            ed.seekC(min(s1, s0 + ph % len))
        }
    }
    val cur = c.trans?.type ?: "none"
    val items = listOf(
        RailItem("style", "Style", Icons.Rounded.Animation, cur != "none") {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                (listOf("none" to "None") + TRANS).forEach { (v, l) ->
                    Chip(l, {
                        if (v == "none") ed.modify(id) { it.copy(trans = null) } else ed.modify(id) { it.copy(trans = Trans(v, it.trans?.dur ?: min(.8, maxD))) }
                        restart++
                    }, icon = TRANS_ICONS[v], on = cur == v, height = 44.dp)
                }
            }
        },
        RailItem("dur", "Duration", Icons.Rounded.Timer, false, RailSlider({ ed.clipOf(id)?.trans?.dur ?: .8 }, .2, max(.25, maxD), .05, null,
            { v -> if (ed.clipOf(id)?.trans != null) ed.modify(id) { it.copy(trans = it.trans!!.copy(dur = v)) } }, { restart++; ed.commit() }, { String.format("%.2fs", ed.clipOf(id)?.trans?.dur ?: .8) })) {},
    )
    ModeScreen(ed, null, "Transition", items, "$id#trans", session)
}

private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

fun openCanvasPanel(ed: EditorState) {
    val orig = ed.project.canvas
    val session = ModeSession(ed.hist.last)
    ed.openPanel(PanelSpec(.4f, onClose = { ed.commit() }, fromDock = false, dp = modeDp(ed, false, false), flat = true, morph = true) { CanvasMode(ed, orig, session) })
}

@Composable
private fun CanvasMode(ed: EditorState, orig: CanvasSpec, session: ModeSession) {
    val cv = ed.project.canvas
    fun upd(rid: String, rw: Int, rh: Int, bg: Int) { val (w, h) = canvasSize(rw, rh); ed.live(ed.project.copy(canvas = CanvasSpec(w, h, rid, rw, rh, bg))) }
    val items = listOf(
        RailItem("ratio", "Ratio", Icons.Rounded.AspectRatio) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                RATIOS.forEach { r -> Chip(r.id, { upd(r.id, r.w, r.h, cv.bg); ed.commit() }, on = cv.rid == r.id, height = 44.dp) }
                Chip("Custom", { ed.panelSub(onClose = { ed.commit() }, frac = .54f) { CanvasPanel(ed, orig) } }, icon = Icons.Rounded.Tune, height = 44.dp)
            }
        },
        RailItem("bg", "Background", Icons.Rounded.Palette) {
            RailSwatches(cv.bg, { col -> if (col != null) { upd(cv.rid, cv.rw, cv.rh, col); ed.commit() } }, Modifier.weight(1f), list = listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF141414.toInt()) + PAL.take(8))
        },
    )
    ModeScreen(ed, null, "Canvas", items, "canvas", session)
}

fun openExportPanel(ed: EditorState) {
    if (ExportBus.state.value !is ExportState.Run) ExportBus.state.value = ExportState.Idle
    val session = ModeSession(ed.hist.last)
    ed.openPanel(PanelSpec(.4f, onClose = {}, fromDock = false, dp = modeDp(ed, false, false), flat = true, morph = true) { ExportMode(ed, session) })
}

@Composable
private fun ExportMode(ed: EditorState, session: ModeSession) {
    val ctx = LocalContext.current; val hap = LocalHaptics.current; val scope = rememberCoroutineScope()
    val p = ed.project
    var res by remember { mutableIntStateOf(1080) }; var fps by remember { mutableIntStateOf(p.fps) }
    val st by ExportBus.state.collectAsState()
    val dims = pxDims(p.canvas.rw, p.canvas.rh, res); val mb = max(.3, p.dur() * (res / 1080.0).pow(2) * (fps / 30.0) * .9 * 1.1)
    LaunchedEffect(st) { if (st is ExportState.Fail) { Toasts.show((st as ExportState.Fail).msg); ExportBus.state.value = ExportState.Idle } }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }
    fun start() {
        if (p.dur() <= 0.0) { Toasts.show("Add something to the timeline first"); return }
        if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
        hap.heavy(); ed.beforeExport()
        scope.launch { ed.app.repo.save(ed.project); ExportWorker.start(ctx, ed.project.id, res, fps) }
    }
    val items = listOf(
        RailItem("res", "Quality", Icons.Rounded.Tune) {
            RailSeg(listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K"), res, { res = it }, Modifier.weight(1f))
        },
        RailItem("fps", "Frame rate", Icons.Rounded.Speed) {
            RailSeg(listOf(24 to "24", 30 to "30", 60 to "60"), fps, { fps = it }, Modifier.weight(1f))
        },
        RailItem("go", "Export", Icons.Rounded.Movie, st !is ExportState.Idle) {
            when (val s = st) {
                is ExportState.Run -> {
                    Text(((s.p * 100).roundToInt()).toString() + "%  " + exportPhaseText(s), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 2)
                    Btn("Stop", { ExportWorker.cancel(ctx) }, kind = BK.Tonal, size = BS.Sm)
                }
                is ExportState.Done -> {
                    Text(s.name + ".mp4", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1)
                    Btn("Share", {
                        val i = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(s.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { ctx.startActivity(Intent.createChooser(i, "Share video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Toasts.show("Nothing to share with") }
                    }, icon = Icons.Rounded.Share, size = BS.Sm)
                }
                else -> {
                    Text("${dims.first} × ${dims.second} · about ${String.format("%.1f", mb)} MB", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 2)
                    Btn("Export video", { start() }, icon = Icons.Rounded.Movie, size = BS.Sm)
                }
            }
        },
    )
    ModeScreen(ed, null, "Export", items, "export", session, onDone = { ed.closePanel() })
}
