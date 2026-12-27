package id.dinduy.splice

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * MotionUI.kt — sheet "Motion" (wizard).
 *   Motion ─┬─ In / Out / Loop : kisi 2 kolom + Search (pola sheet Font)
 *           ├─ Adjust ─┬─ Timing   ─ slider besar
 *           │          ├─ Strength ─ slider besar
 *           │          └─ Easing   ─ 4 kartu kurva
 *           └─ Blur   ─┬─ Shutter  ─ ilustrasi + slider
 *                      └─ Quality  ─ ilustrasi + slider
 * Judul & gambar kartu TERBANG ke sheet anaknya (pasangan "wt$i" / "mo$i", lihat SheetMorph.kt).
 * Gambar bergerak ada di MotionArt.kt.
 * ===================================================================================== */

/* indeks judul terbang; anak dan cucu dibuat unik supaya tidak salah berpasangan */
private const val W_IN = 0
private const val W_OUT = 1
private const val W_LOOP = 2
private const val W_ADJ = 3
private const val W_BLUR = 4
private const val W_TIME = 10
private const val W_POWER = 11
private const val W_EASE = 12
private const val W_SHUTTER = 20
private const val W_QUALITY = 21

private val PRESET_H = 112.dp
private val MOTION_EASES = listOf("smooth" to "Smooth", "linear" to "Linear", "snappy" to "Snappy", "overshoot" to "Spring")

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

private fun child(ed: EditorState, wiz: Int, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content).also { it.wizIdx = wiz })

private fun motionName(list: List<Pair<String, String>>, k: String) = list.firstOrNull { it.first == k }?.second ?: "None"

private fun setMotion(ed: EditorState, id: String, f: (MotionSpec) -> MotionSpec) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id) { c -> c.copy(mo = f(c.mo ?: MotionSpec()).takeUnless { it == MotionSpec() }) }
}

private fun secText(v: Double) = String.format(java.util.Locale.US, "%.2fs", v)
private fun mulText(v: Double) = String.format(java.util.Locale.US, "%.2f×", v)

/* ================= kerangka halaman ================= */

/** Header + badan setinggi sheet. */
@Composable
private fun MotionPage(ed: EditorState, id: String, title: String, modifier: Modifier = Modifier, body: @Composable ColumnScope.() -> Unit) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize().then(modifier)) {
        InspHeader(ed, id, c.type, title, Sym.Moving)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
        }
    }
}

/**
 * Kartu wizard expressive. [wide] = pil mendatar (ikon di kiri), selain itu kartu tinggi dengan gambar besar.
 * Aktif = warna primaryContainer + sudut membulat penuh; ditekan = sudut mengencang (morph pegas).
 */
@Composable
private fun HubTile(
    ed: EditorState, wiz: Int, title: String, sub: String, on: Boolean, modifier: Modifier,
    wide: Boolean = false, onOpen: () -> Unit, art: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 16.dp else if (on) 36.dp else 24.dp, spring(.55f, 380f), label = "hub-r")
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, spring(1f, 500f), label = "hub-bg")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    val page = LocalPage.current
    val skipPop = remember { page != null && page.ch.p() < .999f }
    val key = "wt$wiz"
    val base = (if (skipPop) modifier else modifier.popIn(wiz % 10)).pageUnpaired(key, wiz % 10).melar()
        .pageCardBg(key, bg, radius).clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))
        .clickable(src, LocalIndication.current) { ed.hap.tick(); onOpen() }
    val name: @Composable () -> Unit = {
        PagePart(key) { Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false) }
    }
    val value: @Composable () -> Unit = {
        AnimatedContent(sub, Modifier.pageContent(), transitionSpec = {
            (slideInVertically(spring(.7f, 420f)) { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
        }, label = "hub-sub") {
            Text(it, color = fg.copy(alpha = .72f), fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (wide) Row(base.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        PagePart("mo$wiz", Modifier.size(40.dp)) { art() }
        Column(Modifier.padding(start = 10.dp)) { name(); value() }
    } else Column(base.padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PagePart("mo$wiz", Modifier.weight(1f).fillMaxWidth()) { art() }
        name(); value()
    }
}

/** Ikon dalam bulatan; aktif = bulatan terisi dan menjadi kotak membulat. */
@Composable
private fun TileIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean) {
    val cs = MaterialTheme.colorScheme
    val r by animateDpAsState(if (on) 13.dp else 20.dp, spring(.45f, 420f), label = "ti-r")
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(if (on) cs.primary else cs.surfaceContainerHighest), Alignment.Center) {
        Ic(icon, tint = if (on) cs.onPrimary else cs.onSurface, size = 22.dp)
    }
}

/* ================= induk ================= */

@Composable
private fun MotionPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val blurOn = c.efx.any { it.type == EFX_MOBLUR && it.on }
    val clock = rememberClock()
    MotionPage(ed, id, "Motion") {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((wiz, kind, title) in listOf(Triple(W_IN, "in", "In"), Triple(W_OUT, "out", "Out"), Triple(W_LOOP, "loop", "Loop"))) {
                val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
                val on = cur != "none"
                HubTile(ed, wiz, title, motionName(if (kind == "loop") MOTION_LOOP else MOTION_IN, cur), on, Modifier.weight(1f).fillMaxHeight(),
                    onOpen = { child(ed, wiz) { MotionPresets(ed, id, kind) } }) {
                    val cs = MaterialTheme.colorScheme
                    if (on) MotionStage(kind, cur, if (on) cs.primary else cs.onSurface, clock, true, Modifier.fillMaxSize())
                    else EmptyBlob(cs.onSurfaceVariant, clock, Modifier.fillMaxSize())
                }
            }
        }
        Row(Modifier.height(72.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HubTile(ed, W_ADJ, "Adjust", "Fine-tune", false, Modifier.weight(1f).fillMaxHeight(), wide = true,
                onOpen = { child(ed, W_ADJ) { MotionAdjust(ed, id) } }) { TileIcon(Sym.Tune, false) }
            HubTile(ed, W_BLUR, "Blur", if (blurOn) "On" else "Off", blurOn, Modifier.weight(1f).fillMaxHeight(), wide = true,
                onOpen = { child(ed, W_BLUR) { MotionBlurPage(ed, id) } }) { TileIcon(Sym.Moving, blurOn) }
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

/* ================= In / Out / Loop ================= */

@Composable
private fun MotionPresets(ed: EditorState, id: String, kind: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val list = if (kind == "loop") MOTION_LOOP else MOTION_IN
    val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
    val wiz = when (kind) { "in" -> W_IN; "out" -> W_OUT; else -> W_LOOP }
    val title = when (kind) { "in" -> "In"; "out" -> "Out"; else -> "Loop" }
    var restart by remember { mutableIntStateOf(0) }
    MotionPreview(ed, id, kind, restart)
    val clock = rememberClock()
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val area = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val scroll = rememberScrollState()
    val pvF = LocalSheetPv.current
    // gambar kartu induk mendarat di kartu yang terpilih saat halaman dibuka (hanya bila terlihat tanpa menggulir)
    val landing = remember { list.indexOfFirst { it.first == cur }.takeIf { it in 0..3 } ?: -1 }

    fun selected(k: String): Boolean {
        val s = ed.clipOf(id)?.mo ?: MotionSpec()
        return k == when (kind) { "in" -> s.enter; "out" -> s.exit; else -> s.loop }
    }
    fun pick(k: String) {
        if (selected(k)) { restart++; return }
        ed.hap.click()
        setMotion(ed, id) { s -> when (kind) { "in" -> s.copy(enter = k); "out" -> s.copy(exit = k); else -> s.copy(loop = k) } }
        ed.commit(); restart++
    }

    BarSearchSlot(ed) { bar ->
        val sheet = panel[0].rootRect(); val grid = area[0].rootRect(); val cap = bar.capsule.rootRect(); val back = bar.back.rootRect()
        if (sheet != null && grid != null && cap != null && back != null) ed.search = SearchReq(
            title, "Search animations", list.map { SearchItem(it.first, it.second, it.first) }, PRESET_H, 8.dp,
            sheet, grid, cap, back, bar.done.rootRect(), scroll.value, pvF(), false, { k -> pick(k) },
        ) { k, onClick ->
            PresetCard(kind, k, motionName(list, k), selected(k), clock, false, Modifier, onClick)
        }
    }

    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        InspHeader(ed, id, c.type, title, Sym.Moving)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { area[0] = it }.clipToBounds()) {
                val keys = remember { list.map { it.first } }
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                    SlideGrid(keys, keys, PRESET_H) { i, k ->
                        PresetCard(kind, k, list[i].second, cur == k, clock, i == landing, Modifier.popIn(i)) { pick(k) }
                    }
                }
            }
        }
    }
}

/** Kartu preset: panggung animasi + nama. Terpilih = warna primary, sudut kapsul, goyang kenyal. */
@Composable
private fun PresetCard(
    kind: String, key: String, name: String, on: Boolean, clock: () -> Float, landing: Boolean,
    modifier: Modifier, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val radius by animateDpAsState(if (on) 44.dp else if (pressed) 36.dp else 22.dp, spring(.42f, 340f), label = "pre-r")
    val squish by animateFloatAsState(if (pressed) .95f else 1f, spring(.45f, 600f), label = "pre-p")
    val jelly = remember { Animatable(0f) }
    var was by remember { mutableStateOf(on) }
    LaunchedEffect(on) {
        if (was == on) return@LaunchedEffect
        was = on
        if (!m.reduced) jelly.animateTo(0f, spring(.24f, 360f), initialVelocity = if (on) 2.4f else -1f)
    }
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(200), label = "pre-bg")
    val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(200), label = "pre-fg")
    val ink = if (on) cs.onPrimary else cs.primary
    Column(
        modifier.fillMaxWidth().height(PRESET_H)
            .graphicsLayer { val j = jelly.value; scaleX = squish + j; scaleY = squish - j * .9f }
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(bg)
            .clickable(src, LocalIndication.current, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val stage: @Composable () -> Unit = {
            if (key == "none") Box(Modifier.fillMaxSize(), Alignment.Center) { Ic(Sym.Block, tint = fg, size = 30.dp) }
            else MotionStage(kind, key, ink, clock, on, Modifier.fillMaxSize())
        }
        val slot = Modifier.weight(1f).fillMaxWidth()
        if (landing) PagePart("mo${when (kind) { "in" -> W_IN; "out" -> W_OUT; else -> W_LOOP }}", slot) { stage() }
        else Box(slot) { stage() }
        Text(name, Modifier.padding(bottom = 12.dp), color = fg, fontSize = 13.sp, fontWeight = FontWeight(if (on) 800 else 650), maxLines = 1)
    }
}

/* ================= Adjust ================= */

@Composable
private fun MotionAdjust(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    val m = c.mo ?: MotionSpec()
    val clock = rememberClock()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Adjust") {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            HubTile(ed, W_TIME, "Timing", secText(m.inDur), m.inDur != .6 || m.outDur != .6, cell,
                onOpen = { child(ed, W_TIME) { MotionTiming(ed, id) } }) { TimingArt(cs.primary, clock, Modifier.fillMaxSize()) }
            HubTile(ed, W_POWER, "Strength", mulText(m.amt), m.amt != 1.0 || m.speed != 1.0, cell,
                onOpen = { child(ed, W_POWER) { MotionStrength(ed, id) } }) { StrengthArt(cs.primary, m.amt.toFloat(), clock, Modifier.fillMaxSize()) }
            HubTile(ed, W_EASE, "Easing", motionName(MOTION_EASES, m.ease), m.ease != "smooth", cell,
                onOpen = { child(ed, W_EASE) { MotionEasing(ed, id) } }) { EaseArt(m.ease, cs.primary, clock, Modifier.fillMaxSize().padding(14.dp)) }
        }
        val any = c.mo != null
        val dim by animateFloatAsState(if (any) 1f else .4f, label = "reset-a")
        Row(
            Modifier.fillMaxWidth().height(56.dp).pageStagger(2).graphicsLayer { alpha = dim }.melar()
                .clip(CircleShape).background(cs.surfaceContainerHigh)
                .clickable(enabled = any) { if (efxAllowed(ed, id)) { ed.modify(id) { it.copy(mo = null) }; ed.commit(); ed.hap.confirm() } },
            Arrangement.Center, Alignment.CenterVertically,
        ) {
            Ic(Sym.Delete, tint = cs.onSurface, size = 20.dp)
            Text("Reset motion", Modifier.padding(start = 8.dp), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(700))
        }
    }
}

/** Kartu slider besar: judul + angka besar (ketuk angka = kembali ke bawaan) + trek tebal. */
@Composable
private fun SliderCard(
    ed: EditorState, title: String, value: Double, min: Double, max: Double, step: Double, def: Double,
    text: String, set: (Double) -> Unit, end: () -> Unit, modifier: Modifier, curve: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val changed = abs(value - def) > 1e-6
    val radius by animateDpAsState(if (changed) 34.dp else 24.dp, spring(.55f, 380f), label = "sc-r")
    Column(modifier.clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(cs.surfaceContainerHigh).padding(horizontal = 18.dp), Arrangement.Center) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
            if (curve != null) IBtn(Sym.ShowChart, curve, size = 36.dp, tonal = true)
            Text(
                text,
                Modifier.padding(start = 8.dp).clip(CircleShape).clickable(enabled = changed) { ed.hap.click(); set(def); end() }.padding(horizontal = 6.dp),
                color = if (changed) cs.primary else cs.onSurfaceVariant,
                style = TextStyle(fontFamily = UiFont, fontSize = 26.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
        DSlider(value, min, max, set, step = step, tall = true, onEnd = end)
    }
}

@Composable
private fun MotionTiming(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val maxD = max(.2, min(5.0, c.dur))
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Timing") {
        SliderCard(ed, "In", m.inDur, .1, maxD, .05, .6, secText(m.inDur), { v -> setMotion(ed, id) { it.copy(inDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth().pageStagger(0))
        SliderCard(ed, "Out", m.outDur, .1, maxD, .05, .6, secText(m.outDur), { v -> setMotion(ed, id) { it.copy(outDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth().pageStagger(1))
    }
}

@Composable
private fun MotionStrength(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Strength") {
        SliderCard(ed, "Amount", m.amt, 0.0, 3.0, .05, 1.0, mulText(m.amt), { v -> setMotion(ed, id) { it.copy(amt = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth().pageStagger(0))
        SliderCard(ed, "Loop speed", m.speed, .1, 4.0, .05, 1.0, mulText(m.speed), { v -> setMotion(ed, id) { it.copy(speed = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth().pageStagger(1))
    }
}

@Composable
private fun MotionEasing(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cur = (c.mo ?: MotionSpec()).ease
    var restart by remember { mutableIntStateOf(0) }
    val clock = rememberClock()
    val landing = remember { cur }
    MotionPreview(ed, id, "all", restart)
    MotionPage(ed, id, "Easing") {
        MOTION_EASES.chunked(2).forEachIndexed { r, pair ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { k, (key, name) ->
                    val cs = MaterialTheme.colorScheme
                    val on = key == cur
                    val radius by animateDpAsState(if (on) 40.dp else 22.dp, spring(.45f, 360f), label = "ea-r")
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(200), label = "ea-bg")
                    val fg = if (on) cs.onPrimary else cs.onSurface
                    Column(
                        Modifier.weight(1f).fillMaxHeight().pageStagger(r * 2 + k).melar().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(bg)
                            .clickable { ed.hap.click(); setMotion(ed, id) { it.copy(ease = key) }; ed.commit(); restart++ }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val art: @Composable () -> Unit = { EaseArt(key, if (on) cs.onPrimary else cs.primary, clock, Modifier.fillMaxSize()) }
                        val slot = Modifier.weight(1f).fillMaxWidth()
                        if (key == landing) PagePart("mo$W_EASE", slot) { art() } else Box(slot) { art() }
                        Text(name, color = fg, fontSize = 13.sp, fontWeight = FontWeight(if (on) 800 else 650), maxLines = 1)
                    }
                }
            }
        }
    }
}

/* ================= Motion blur ================= */

private fun blurParam(ed: EditorState, id: String, k: String, def: Double): Double {
    val c = ed.clipOf(id) ?: return def
    val e = c.efx.firstOrNull { it.type == EFX_MOBLUR } ?: return def
    return evalProp(c, efxKey(e.id, k), (ed.tc - c.start).coerceIn(0.0, c.dur))
}

/** Induk blur: ilustrasi + sakelar; saat aktif muncul dua kartu anak (Shutter, Quality). */
@Composable
private fun MotionBlurPage(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    val e = c.efx.firstOrNull { it.type == EFX_MOBLUR }
    val on = e?.on == true
    val shutter = blurParam(ed, id, "shutter", 180.0)
    val samples = blurParam(ed, id, "samples", 10.0)
    fun toggle() {
        if (e != null) efxEdit(ed, id) { toggleEfx(it, e.id) }
        else if (c.efx.size >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects")
        else { val nid = uid("e"); efxEdit(ed, id) { addEfx(it, EFX_MOBLUR, nid) } }
    }
    if (!isArmed(c)) MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Blur") {
        PagePart("mo$W_BLUR", Modifier.weight(1f).fillMaxWidth()) { BlurArt(on, shutter, samples, Modifier.fillMaxSize()) }
        val r by animateDpAsState(if (on) 34.dp else 24.dp, spring(.55f, 380f), label = "bl-r")
        Row(
            Modifier.fillMaxWidth().height(64.dp).pageStagger(1).melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp)))
                .background(cs.surfaceContainerHigh).clickable { toggle() }.padding(start = 20.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Motion blur", Modifier.weight(1f), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(750))
            DSwitch(on) { toggle() }
        }
        AnimatedVisibility(
            on,
            enter = expandVertically(spring(.75f, 380f)) + fadeIn(tween(220, 60)) + scaleIn(spring(.65f, 380f), .9f),
            exit = shrinkVertically(spring(1f, 500f)) + fadeOut(tween(120)),
        ) {
            Row(Modifier.fillMaxWidth().height(68.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HubTile(ed, W_SHUTTER, "Shutter", "${shutter.roundToInt()}°", false, Modifier.weight(1f).fillMaxHeight(), wide = true,
                    onOpen = { child(ed, W_SHUTTER) { MotionBlurParam(ed, id, "shutter", "Shutter") } }) { TileIcon(Sym.Speed, false) }
                HubTile(ed, W_QUALITY, "Quality", "${samples.roundToInt()}", false, Modifier.weight(1f).fillMaxHeight(), wide = true,
                    onOpen = { child(ed, W_QUALITY) { MotionBlurParam(ed, id, "samples", "Quality") } }) { TileIcon(Sym.Tune, false) }
            }
        }
    }
}

/** Satu parameter blur. Slider memakai [propItem], jadi keyframe dan kurva tetap jalan. */
@Composable
private fun MotionBlurParam(ed: EditorState, id: String, k: String, title: String) {
    val c = ed.clipOf(id)
    val e = c?.efx?.firstOrNull { it.type == EFX_MOBLUR }
    val def = if (c != null && e != null) efxPropDef(c, efxKey(e.id, k)) else null
    if (c == null || def == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val item = propItem(ed, id, def, c)
    val s = item.slider ?: return
    val seg = item.curveSeg?.invoke() ?: -1
    if (!isArmed(c)) MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, title) {
        // ilustrasi yang sama dengan halaman induk: ia bermorph ukuran, bukan diganti
        PagePart("mo$W_BLUR", Modifier.weight(1f).fillMaxWidth()) {
            BlurArt(true, blurParam(ed, id, "shutter", 180.0), blurParam(ed, id, "samples", 10.0), Modifier.fillMaxSize())
        }
        SliderCard(ed, title, s.value(), s.min, s.max, s.step, s.def ?: s.min, s.text(), s.onChange, s.onEnd,
            Modifier.fillMaxWidth().height(108.dp).pageStagger(1), if (seg >= 0) ({ item.onCurve?.invoke(seg); Unit }) else null)
    }
}
