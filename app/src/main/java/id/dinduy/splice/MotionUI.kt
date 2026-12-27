package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.*

/* =====================================================================================
 * MotionUI.kt — sheet "Motion": wizard In / Out / Loop / Adjust / Motion blur untuk klip bergambar.
 * ===================================================================================== */

fun openMotion(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { MotionPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

private fun motionName(list: List<Pair<String, String>>, k: String) = list.firstOrNull { it.first == k }?.second ?: "None"

private fun setMotion(ed: EditorState, id: String, f: (MotionSpec) -> MotionSpec) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id) { c -> c.copy(mo = f(c.mo ?: MotionSpec()).takeUnless { it == MotionSpec() }) }
}

private fun child(ed: EditorState, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content))

@Composable
private fun MotionPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val blurOn = c.efx.any { it.type == EFX_MOBLUR && it.on }
    fun info(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector) = listOf(RailItem("v", name, icon))
    val cards = listOf(
        HubCard("in", "In", info(motionName(MOTION_IN, m.enter), Sym.ArrowForward)),
        HubCard("out", "Out", info(motionName(MOTION_IN, m.exit), Sym.ArrowUpward)),
        HubCard("loop", "Loop", info(motionName(MOTION_LOOP, m.loop), Sym.Repeat)),
        HubCard("adj", "Adjust", info("Timing and strength", Sym.Tune)),
        HubCard("blur", "Motion blur", info(if (blurOn) "On" else "Off", Sym.Moving)),
    )
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Motion", Sym.Moving)
        CardHub(cards) { card, _ ->
            child(ed) {
                when (card.key) {
                    "adj" -> MotionAdjust(ed, id)
                    "blur" -> MotionBlurPage(ed, id)
                    else -> MotionPresets(ed, id, card.key)
                }
            }
        }
    }
}

/** Putar ulang bagian yang sedang diatur (awal klip / akhir klip / beberapa detik pertama). */
@Composable
private fun MotionPreview(ed: EditorState, id: String, kind: String, restart: Int) {
    LaunchedEffect(kind, restart) {
        var ph = 0.0; var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }; ph += (now - last) / 1e9; last = now
            val cl = ed.clipOf(id) ?: break; val m = cl.mo ?: MotionSpec()
            val (s0, len) = when (kind) {
                "in" -> cl.start to min(cl.dur, m.inDur + .5)
                "out" -> max(cl.start, cl.start + cl.dur - m.outDur - .4) to min(cl.dur, m.outDur + .4)
                else -> cl.start to min(cl.dur, 3.0)
            }
            ed.seekC(s0 + min(ph % (len + .35), max(0.0, len - .001)))
        }
    }
}

/** Contoh bergerak: kotak kecil memakai rumus pose yang sama dengan render. */
@Composable
private fun MotionDemo(kind: String, key: String, t: () -> Float) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().clipToBounds(), Alignment.Center) {
        Box(Modifier.fillMaxSize(.46f).graphicsLayer {
            if (key == "none") return@graphicsLayer
            val spec = when (kind) {
                "in" -> MotionSpec(enter = key, inDur = .9)
                "out" -> MotionSpec(exit = key, outDur = .9)
                else -> MotionSpec(loop = key, amt = 1.6)
            }
            val tt = (t() * 1.6f).toDouble()
            val p = motionPose(spec, tt, if (kind == "out") 1.2 else 10.0, 1000.0, 1000.0) ?: return@graphicsLayer
            // pose dihitung untuk kanvas 1000 px; diperkecil ke ukuran ubin (ubin = 2.2x kotak)
            val k = size.width * 2.2f / 1000f * (if (kind == "loop") 3f else 1f)
            translationX = p.dx.toFloat() * k; translationY = p.dy.toFloat() * k
            scaleX = p.sx.toFloat(); scaleY = p.sy.toFloat(); rotationZ = p.rot.toFloat(); alpha = p.alpha.toFloat().coerceIn(0f, 1f)
        }.background(cs.primary, RoundedCornerShape(10.dp)))
    }
}

@Composable
private fun MotionPresets(ed: EditorState, id: String, kind: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val list = if (kind == "loop") MOTION_LOOP else MOTION_IN
    val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
    var restart by remember { mutableIntStateOf(0) }
    MotionPreview(ed, id, kind, restart)
    val t by rememberInfiniteTransition(label = "mo").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "mo-t")
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, when (kind) { "in" -> "In"; "out" -> "Out"; else -> "Loop" }, Sym.Moving)
        RailPage {
            ThumbGrid(list.size, { list[it].first }, columns = 4) { i ->
                val (key, name) = list[i]
                ThumbTile(name, key == cur, {
                    ed.hap.click()
                    setMotion(ed, id) { s -> when (kind) { "in" -> s.copy(enter = key); "out" -> s.copy(exit = key); else -> s.copy(loop = key) } }
                    ed.commit(); restart++
                }) { MotionDemo(kind, key) { t } }
            }
        }
    }
}

@Composable
private fun MotionAdjust(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var restart by remember { mutableIntStateOf(0) }
    MotionPreview(ed, id, "all", restart)
    fun cur() = ed.clipOf(id)?.mo ?: MotionSpec()
    val maxD = max(.2, min(5.0, c.dur))
    val sec = { v: Double -> String.format(java.util.Locale.US, "%.2fs", v) }
    val mul = { v: Double -> String.format(java.util.Locale.US, "%.2f×", v) }
    val items = listOf(
        dataSlider(ed, "indur", "In duration", Sym.Timer, .1, maxD, .05, .6, { cur().inDur }, { v -> setMotion(ed, id) { it.copy(inDur = v) } }, sec),
        dataSlider(ed, "outdur", "Out duration", Sym.Timer, .1, maxD, .05, .6, { cur().outDur }, { v -> setMotion(ed, id) { it.copy(outDur = v) } }, sec),
        dataSlider(ed, "amt", "Strength", Sym.Straighten, 0.0, 3.0, .05, 1.0, { cur().amt }, { v -> setMotion(ed, id) { it.copy(amt = v) } }, mul),
        dataSlider(ed, "spd", "Loop speed", Sym.Speed, .1, 4.0, .05, 1.0, { cur().speed }, { v -> setMotion(ed, id) { it.copy(speed = v) } }, mul),
        RailItem("ease", "Easing", Sym.ShowChart) {
            ChipStrip(listOf("smooth" to "Smooth", "linear" to "Linear", "snappy" to "Snappy", "overshoot" to "Overshoot"), cur().ease,
                { k -> setMotion(ed, id) { it.copy(ease = k) }; ed.commit(); restart++ }, Modifier.weight(1f))
        },
        RailItem("clear", "Clear", Sym.Delete) {
            Chip("Remove all motion", { if (efxAllowed(ed, id)) { ed.modify(id) { it.copy(mo = null) }; ed.commit(); ed.hap.click() } }, height = 36.dp)
        },
    )
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Adjust motion", Sym.Tune)
        RailPage { RailOf(ed, "$id#motion#adj", items, listOf(2)) }
    }
}

@Composable
private fun MotionBlurPage(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val e = c.efx.firstOrNull { it.type == EFX_MOBLUR }
    MotionPreview(ed, id, "all", 0)
    val items = ArrayList<RailItem>()
    items += RailItem("on", "Motion blur", Sym.Moving, e?.on == true) {
        Chip(if (e?.on == true) "On" else "Off", {
            if (e == null) {
                if ((ed.clipOf(id)?.efx?.size ?: 0) >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects")
                else { val nid = uid("e"); efxEdit(ed, id) { addEfx(it, EFX_MOBLUR, nid) } }
            } else efxEdit(ed, id) { toggleEfx(it, e.id) }
        }, on = e?.on == true, height = 36.dp)
    }
    if (e != null) efxDef(e.type)?.params?.forEach { p -> efxPropDef(c, efxKey(e.id, p.k))?.let { items += propItem(ed, id, it, c) } }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Motion blur", Sym.Moving)
        RailPage { RailOf(ed, "$id#motion#blur", items) }
    }
}
