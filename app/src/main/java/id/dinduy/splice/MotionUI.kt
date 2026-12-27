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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay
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
 *           ├─ Adjust ─┬─ Timing / Strength : slider besar
 *           │          └─ Easing            : 4 kartu kurva
 *           └─ Blur   ─── Shutter / Quality : ilustrasi + slider
 * Transisi = container transform: kartu yang diketuk melar jadi halaman anaknya (lihat [motionNav]).
 * Gambar bergerak ada di MotionArt.kt.
 * ===================================================================================== */

/** Kartu asal sebuah halaman anak: kotaknya (koordinat root) dan warnanya. */
private class Origin(val rect: Rect, val color: Color)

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
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { MotionPanel(ed, id) }.also { it.layer = 1 })
    if (!c.isGroup) ed.lockId = id
}

private fun child(ed: EditorState, layer: Int, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content).also { it.layer = layer })

private fun motionName(list: List<Pair<String, String>>, k: String) = list.firstOrNull { it.first == k }?.second ?: "None"

private fun setMotion(ed: EditorState, id: String, f: (MotionSpec) -> MotionSpec) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id) { c -> c.copy(mo = f(c.mo ?: MotionSpec()).takeUnless { it == MotionSpec() }) }
}

private fun secText(v: Double) = String.format(java.util.Locale.US, "%.2fs", v)
private fun mulText(v: Double) = String.format(java.util.Locale.US, "%.2f×", v)

/* ================= kerangka & transisi ================= */

/**
 * Container transform. Halaman anak tumbuh dari kartu asalnya (bidang + sudut + warna melebur, isi menyusul);
 * halaman di belakangnya mundur sedikit sambil memudar. Kembali = kebalikannya. Semua dari satu pegas.
 */
@Composable
private fun Modifier.motionNav(origin: Origin?): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val surface = MaterialTheme.colorScheme.surface
    val at = remember { arrayOf(Offset.Zero) }
    fun open() = if (page.isB) page.ch.p() else 1f - page.ch.p()
    return onGloballyPositioned { at[0] = it.positionInRoot() }
        .drawWithContent {
            val q = open()
            if (!deeper || origin == null || q >= .999f) { drawContent(); return@drawWithContent }
            val box = lerp(origin.rect.translate(-at[0].x, -at[0].y), Rect(Offset.Zero, size), q.coerceIn(-.02f, 1f))
            val radius = CornerRadius(20.dp.toPx() + 8.dp.toPx() * q.coerceIn(0f, 1f))
            val color = lerp(origin.color, surface, sstep(.05f, .65f, q))
            drawRoundRect(color.copy(alpha = sstep(0f, .16f, q)), box.topLeft, box.size, radius)
            clipPath(Path().apply { addRoundRect(RoundRect(box, radius)) }) { this@drawWithContent.drawContent() }
        }
        .graphicsLayer {
            val q = open().coerceIn(0f, 1f)
            if (deeper && origin != null) {
                if (q >= .999f) return@graphicsLayer
                val c = origin.rect.center - at[0]
                alpha = sstep(.2f, .72f, q)
                translationX = (c.x - size.width / 2) * (1f - q); translationY = (c.y - size.height / 2) * (1f - q)
                val k = .86f + .14f * q; scaleX = k; scaleY = k
            } else {
                val away = 1f - q
                alpha = 1f - sstep(0f, .6f, away)
                val k = 1f - .07f * away; scaleX = k; scaleY = k
            }
        }
}

/** Header + badan setinggi sheet. */
@Composable
private fun MotionPage(ed: EditorState, id: String, title: String, origin: Origin?, body: @Composable ColumnScope.() -> Unit) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, title, Sym.Moving)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize().motionNav(origin).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
        }
    }
}

/** Bidang yang bisa diketuk untuk membuka anak: sudut membulat saat ditekan, lalu menjadi asal container transform. */
@Composable
private fun NavSurface(
    ed: EditorState, color: Color, modifier: Modifier,
    topStart: Dp = 24.dp, topEnd: Dp = 24.dp, bottomEnd: Dp = 24.dp, bottomStart: Dp = 24.dp,
    onOpen: (Origin) -> Unit, content: @Composable BoxScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    @Composable
    fun corner(rest: Dp) = animateDpAsState(if (pressed) 30.dp else rest, spring(.55f, 420f), label = "nav-r").value.coerceAtLeast(0.dp)
    val shape = RoundedCornerShape(corner(topStart), corner(topEnd), corner(bottomEnd), corner(bottomStart))
    Box(
        modifier.onGloballyPositioned { at[0] = it }.melar().clip(shape).background(color)
            .clickable(src, LocalIndication.current) {
                val r = at[0].rootRect() ?: return@clickable
                ed.hap.tick(); onOpen(Origin(r, color))
            },
        content = content,
    )
}

@Composable
private fun SwapText(text: String, color: Color) {
    AnimatedContent(text, transitionSpec = {
        (slideInVertically(spring(.8f, 420f)) { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut())
    }, label = "swap") {
        Text(it, color = color, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Kartu tinggi dengan gambar besar (halaman Adjust). */
@Composable
private fun HubTile(ed: EditorState, title: String, sub: String, on: Boolean, modifier: Modifier, onOpen: (Origin) -> Unit, art: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, spring(1f, 500f), label = "hub-bg")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    NavSurface(ed, bg, modifier, onOpen = onOpen) {
        Column(Modifier.fillMaxSize().padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth()) { art() }
            Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false)
            SwapText(sub, fg.copy(alpha = .72f))
        }
    }
}

/** Ikon dalam bulatan; aktif = terisi dan menjadi kotak membulat. */
@Composable
private fun TileIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean) {
    val cs = MaterialTheme.colorScheme
    val r by animateDpAsState(if (on) 13.dp else 20.dp, spring(.45f, 420f), label = "ti-r")
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(if (on) cs.primary else cs.surfaceContainerHighest), Alignment.Center) {
        Ic(icon, tint = if (on) cs.onPrimary else cs.onSurface, size = 22.dp)
    }
}

/** Separuh pasangan bawah (Adjust | Blur). */
@Composable
private fun PairItem(
    ed: EditorState, title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, first: Boolean,
    modifier: Modifier, onOpen: (Origin) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val out = 24.dp; val inner = 6.dp
    NavSurface(ed, cs.surfaceContainerHigh, modifier, if (first) out else inner, if (first) inner else out, if (first) inner else out, if (first) out else inner, onOpen) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TileIcon(icon, on)
            Column(Modifier.padding(start = 12.dp)) {
                Text(title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
                SwapText(sub, if (on) cs.primary else cs.onSurfaceVariant)
            }
        }
    }
}

/* ================= induk ================= */

/** Induk bergaya daftar berkelompok Google: tiga baris menyatu (In, Out, Loop) lalu satu pasangan (Adjust | Blur). */
@Composable
private fun MotionPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    val m = c.mo ?: MotionSpec()
    val blurOn = c.efx.any { it.type == EFX_MOBLUR && it.on }
    val clock = rememberClock()
    MotionPage(ed, id, "Motion", null) {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val rows = listOf(Triple("in", "In", Sym.ArrowForward), Triple("out", "Out", Sym.ArrowUpward), Triple("loop", "Loop", Sym.Repeat))
            rows.forEachIndexed { i, (kind, title, icon) ->
                val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
                val on = cur != "none"
                val top = if (i == 0) 24.dp else 6.dp; val bottom = if (i == rows.lastIndex) 24.dp else 6.dp
                NavSurface(ed, cs.surfaceContainerHigh, Modifier.weight(1f).fillMaxWidth(), top, top, bottom, bottom,
                    onOpen = { o -> child(ed, 2) { MotionPresets(ed, id, kind, o) } }) {
                    Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val r by animateDpAsState(if (on) 13.dp else 20.dp, spring(.45f, 420f), label = "av-r")
                        val avatar by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHighest, spring(1f, 500f), label = "av-bg")
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(avatar), Alignment.Center) {
                            if (on) MotionStage(kind, cur, cs.onPrimaryContainer, clock, true, Modifier.fillMaxSize())
                            else Ic(icon, tint = cs.onSurface, size = 22.dp)
                        }
                        Text(title, Modifier.weight(1f).padding(start = 14.dp), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(750), maxLines = 1)
                        val pill by animateColorAsState(if (on) cs.primary else Color.Transparent, spring(1f, 500f), label = "pill")
                        Box(Modifier.clip(CircleShape).background(pill).animateContentSize(spring(.75f, 420f)).padding(horizontal = 12.dp, vertical = 5.dp)) {
                            SwapText(motionName(if (kind == "loop") MOTION_LOOP else MOTION_IN, cur), if (on) cs.onPrimary else cs.onSurfaceVariant)
                        }
                        Ic(Sym.ChevronRight, Modifier.padding(start = 4.dp), tint = cs.onSurfaceVariant, size = 20.dp)
                    }
                }
            }
        }
        Row(Modifier.height(64.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            PairItem(ed, "Adjust", "Fine-tune", Sym.Tune, false, true, Modifier.weight(1f).fillMaxHeight()) { o -> child(ed, 2) { MotionAdjust(ed, id, o) } }
            PairItem(ed, "Blur", if (blurOn) "On" else "Off", Sym.Moving, blurOn, false, Modifier.weight(1f).fillMaxHeight()) { o -> child(ed, 2) { MotionBlurPage(ed, id, o) } }
        }
    }
}

/** Putar ulang bagian yang sedang diatur (awal klip / akhir klip / beberapa detik pertama). */
@Composable
private fun MotionPreview(ed: EditorState, id: String, kind: String, restart: Int) {
    LaunchedEffect(kind, restart) {
        // seek video + decode di tengah transisi membuat morph patah: tunggu dulu
        if (restart == 0) delay(520)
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
private fun MotionPresets(ed: EditorState, id: String, kind: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val list = if (kind == "loop") MOTION_LOOP else MOTION_IN
    val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
    val title = when (kind) { "in" -> "In"; "out" -> "Out"; else -> "Loop" }
    var restart by remember { mutableIntStateOf(0) }
    MotionPreview(ed, id, kind, restart)
    val clock = rememberClock()
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val area = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val scroll = rememberScrollState()
    val pvF = LocalSheetPv.current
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
            PresetCard(kind, k, motionName(list, k), selected(k), clock, Modifier, onClick)
        }
    }

    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        InspHeader(ed, id, c.type, title, Sym.Moving)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Box(Modifier.fillMaxSize().onGloballyPositioned { area[0] = it }.motionNav(origin).clipToBounds()) {
                val keys = remember { list.map { it.first } }
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                    SlideGrid(keys, keys, PRESET_H) { i, k ->
                        PresetCard(kind, k, list[i].second, cur == k, clock, Modifier) { pick(k) }
                    }
                }
            }
        }
    }
}

/** Kartu preset: panggung animasi + nama. Terpilih = warna primary, sudut kapsul, goyang kenyal. */
@Composable
private fun PresetCard(
    kind: String, key: String, name: String, on: Boolean, clock: () -> Float,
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
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (key == "none") Box(Modifier.fillMaxSize(), Alignment.Center) { Ic(Sym.Block, tint = fg, size = 30.dp) }
            else MotionStage(kind, key, ink, clock, on, Modifier.fillMaxSize())
        }
        Text(name, Modifier.padding(bottom = 12.dp), color = fg, fontSize = 13.sp, fontWeight = FontWeight(if (on) 800 else 650), maxLines = 1)
    }
}

/* ================= Adjust ================= */

@Composable
private fun MotionAdjust(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    val m = c.mo ?: MotionSpec()
    val clock = rememberClock()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Adjust", origin) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            HubTile(ed, "Timing", secText(m.inDur), m.inDur != .6 || m.outDur != .6, cell,
                onOpen = { o -> child(ed, 3) { MotionTiming(ed, id, o) } }) { TimingArt(cs.primary, clock, Modifier.fillMaxSize()) }
            HubTile(ed, "Strength", mulText(m.amt), m.amt != 1.0 || m.speed != 1.0, cell,
                onOpen = { o -> child(ed, 3) { MotionStrength(ed, id, o) } }) { StrengthArt(cs.primary, m.amt.toFloat(), clock, Modifier.fillMaxSize()) }
            HubTile(ed, "Easing", motionName(MOTION_EASES, m.ease), m.ease != "smooth", cell,
                onOpen = { o -> child(ed, 3) { MotionEasing(ed, id, o) } }) { EaseArt(m.ease, cs.primary, clock, Modifier.fillMaxSize().padding(14.dp)) }
        }
        val any = c.mo != null
        val dim by animateFloatAsState(if (any) 1f else .4f, label = "reset-a")
        Row(
            Modifier.fillMaxWidth().height(56.dp).graphicsLayer { alpha = dim }.melar()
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
private fun MotionTiming(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val maxD = max(.2, min(5.0, c.dur))
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Timing", origin) {
        SliderCard(ed, "In", m.inDur, .1, maxD, .05, .6, secText(m.inDur), { v -> setMotion(ed, id) { it.copy(inDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth())
        SliderCard(ed, "Out", m.outDur, .1, maxD, .05, .6, secText(m.outDur), { v -> setMotion(ed, id) { it.copy(outDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun MotionStrength(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Strength", origin) {
        SliderCard(ed, "Amount", m.amt, 0.0, 3.0, .05, 1.0, mulText(m.amt), { v -> setMotion(ed, id) { it.copy(amt = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth())
        SliderCard(ed, "Loop speed", m.speed, .1, 4.0, .05, 1.0, mulText(m.speed), { v -> setMotion(ed, id) { it.copy(speed = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth())
    }
}

@Composable
private fun MotionEasing(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cur = (c.mo ?: MotionSpec()).ease
    var restart by remember { mutableIntStateOf(0) }
    val clock = rememberClock()
    MotionPreview(ed, id, "all", restart)
    MotionPage(ed, id, "Easing", origin) {
        MOTION_EASES.chunked(2).forEachIndexed { r, pair ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { k, (key, name) ->
                    val cs = MaterialTheme.colorScheme
                    val on = key == cur
                    val radius by animateDpAsState(if (on) 40.dp else 22.dp, spring(.45f, 360f), label = "ea-r")
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(200), label = "ea-bg")
                    val fg = if (on) cs.onPrimary else cs.onSurface
                    Column(
                        Modifier.weight(1f).fillMaxHeight().melar().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(bg)
                            .clickable { ed.hap.click(); setMotion(ed, id) { it.copy(ease = key) }; ed.commit(); restart++ }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        EaseArt(key, if (on) cs.onPrimary else cs.primary, clock, Modifier.weight(1f).fillMaxWidth())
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
private fun MotionBlurPage(ed: EditorState, id: String, origin: Origin) {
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
    MotionPage(ed, id, "Blur", origin) {
        BlurArt(on, shutter, samples, Modifier.weight(1f).fillMaxWidth())
        val r by animateDpAsState(if (on) 34.dp else 24.dp, spring(.55f, 380f), label = "bl-r")
        Row(
            Modifier.fillMaxWidth().height(64.dp).melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp)))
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
            Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                PairItem(ed, "Shutter", "${shutter.roundToInt()}°", Sym.Speed, false, true, Modifier.weight(1f).fillMaxHeight()) { o ->
                    child(ed, 3) { MotionBlurParam(ed, id, "shutter", "Shutter", o) }
                }
                PairItem(ed, "Quality", "${samples.roundToInt()}", Sym.Tune, false, false, Modifier.weight(1f).fillMaxHeight()) { o ->
                    child(ed, 3) { MotionBlurParam(ed, id, "samples", "Quality", o) }
                }
            }
        }
    }
}

/** Satu parameter blur. Slider memakai [propItem], jadi keyframe dan kurva tetap jalan. */
@Composable
private fun MotionBlurParam(ed: EditorState, id: String, k: String, title: String, origin: Origin) {
    val c = ed.clipOf(id)
    val e = c?.efx?.firstOrNull { it.type == EFX_MOBLUR }
    val def = if (c != null && e != null) efxPropDef(c, efxKey(e.id, k)) else null
    if (c == null || def == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val item = propItem(ed, id, def, c)
    val s = item.slider ?: return
    val seg = item.curveSeg?.invoke() ?: -1
    if (!isArmed(c)) MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, title, origin) {
        BlurArt(true, blurParam(ed, id, "shutter", 180.0), blurParam(ed, id, "samples", 10.0), Modifier.weight(1f).fillMaxWidth())
        SliderCard(ed, title, s.value(), s.min, s.max, s.step, s.def ?: s.min, s.text(), s.onChange, s.onEnd,
            Modifier.fillMaxWidth().height(108.dp), if (seg >= 0) ({ item.onCurve?.invoke(seg); Unit }) else null)
    }
}
