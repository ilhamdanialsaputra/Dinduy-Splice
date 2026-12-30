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
import androidx.compose.ui.draw.drawBehind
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
 * Transisi:  induk <-> anak        = geser horizontal ([motionNav], [slideLag])
 *            Adjust <-> cucunya    = kartu membelah keluar dari kartu yang diketuk ([splitFrom])
 *            Blur <-> Shutter/Quality = ilustrasi diam, hanya dok di bawahnya yang melebur jadi satu bar ([BlurDock])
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

private enum class Nav { SPLIT, DOCK }

/** Keterbukaan transisi (0 = halaman dangkal, 1 = halaman dalam), sama nilainya di kedua halaman. */
private fun openness(page: PageRole, deeper: Boolean) = if (page.isB == deeper) page.ch.p() else 1f - page.ch.p()

/** Badan halaman. Induk <-> anak: geser penuh. Anak <-> cucu: halaman diam, komponennya sendiri yang morph. */
@Composable
private fun Modifier.motionNav(third: Nav): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    return graphicsLayer {
        val q = openness(page, deeper)
        if (peak <= 2) translationX = (size.width + 24.dp.toPx()) * (if (deeper) 1f - q else -q)
        else if (!deeper) {
            if (third == Nav.SPLIT) { alpha = 1f - sstep(0f, .35f, q); val k = 1f - .06f * q.coerceIn(0f, 1f); scaleX = k; scaleY = k }
            // dok digambar halaman dalam; halaman ini kembali terlihat tepat sebelum ia dilepas
            else alpha = if (q < .04f) 1f else 0f
        }
    }
}

/** Saat geser, baris bawah sedikit tertinggal: gerak terasa lentur, bukan satu papan kaku. */
@Composable
private fun Modifier.slideLag(row: Int): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    return graphicsLayer {
        if (peak <= 2) { val q = openness(page, deeper); translationX = (if (deeper) 1f - q else q) * 26.dp.toPx() * row.coerceAtMost(2) }
    }
}

/** Kartu yang membelah keluar dari kartu asal: bidangnya morph (posisi, ukuran, sudut, warna), isinya menyusul. */
@Composable
private fun Modifier.splitFrom(origin: Origin, color: Color, radius: Dp, delay: Float = 0f): Modifier {
    val page = LocalPage.current
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    val at = remember { arrayOf(Offset.Zero) }
    fun progress(): Float =
        if (page == null || !deeper || peak < 3) 1f else ((openness(page, true) - delay) / (1f - delay)).coerceAtLeast(0f)
    return onGloballyPositioned { at[0] = it.positionInRoot() }
        .drawBehind {
            val k = progress()
            val box = lerp(origin.rect.translate(-at[0].x, -at[0].y), Rect(Offset.Zero, size), k)
            val c = k.coerceIn(0f, 1f)
            val r = (24.dp.toPx() * (1f - c) + radius.toPx() * c).coerceAtLeast(0f)
            drawRoundRect(lerp(origin.color, color, sstep(0f, .7f, c)).copy(alpha = sstep(0f, .12f, c)), box.topLeft, box.size, CornerRadius(r))
        }
        .graphicsLayer {
            val k = progress().coerceIn(0f, 1f)
            alpha = sstep(.5f, .95f, k); translationY = (1f - k) * 16.dp.toPx()
        }
}

/** Header + badan setinggi sheet. */
@Composable
private fun MotionPage(ed: EditorState, id: String, title: String, third: Nav, body: @Composable ColumnScope.() -> Unit) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, title, Sym.Moving)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize().motionNav(third).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = body)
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
        PairBody(title, sub, icon, on)
    }
}

@Composable
private fun PairBody(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TileIcon(icon, on)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
            SwapText(sub, if (on) cs.primary else cs.onSurfaceVariant)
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
    MotionPage(ed, id, "Motion", Nav.SPLIT) {
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val rows = listOf(Triple("in", "In", Sym.ArrowForward), Triple("out", "Out", Sym.ArrowUpward), Triple("loop", "Loop", Sym.Repeat))
            rows.forEachIndexed { i, (kind, title, icon) ->
                val cur = when (kind) { "in" -> m.enter; "out" -> m.exit; else -> m.loop }
                val on = cur != "none"
                val top = if (i == 0) 24.dp else 6.dp; val bottom = if (i == rows.lastIndex) 24.dp else 6.dp
                NavSurface(ed, cs.surfaceContainerHigh, Modifier.weight(1f).fillMaxWidth().slideLag(i), top, top, bottom, bottom,
                    onOpen = { child(ed, 2) { MotionPresets(ed, id, kind) } }) {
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
        Row(Modifier.height(64.dp).fillMaxWidth().slideLag(2), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            PairItem(ed, "Adjust", "Fine-tune", Sym.Tune, false, true, Modifier.weight(1f).fillMaxHeight()) { child(ed, 2) { MotionAdjust(ed, id) } }
            PairItem(ed, "Blur", if (blurOn) "On" else "Off", Sym.Moving, blurOn, false, Modifier.weight(1f).fillMaxHeight()) { child(ed, 2) { MotionBlurPage(ed, id) } }
        }
    }
}

/** Putar ulang bagian yang sedang diatur (awal klip / akhir klip / beberapa detik pertama). */
@Composable
private fun MotionPreview(ed: EditorState, id: String, kind: String, restart: Int) {
    val covered = ed.subs.isNotEmpty()   // sheet kurva di atas punya pratinjau sendiri: jangan berebut playhead
    LaunchedEffect(kind, restart, covered) {
        if (covered) return@LaunchedEffect
        // seek video + decode di tengah transisi membuat morph patah: tunggu dulu
        if (restart == 0) delay(420)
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
            Box(Modifier.fillMaxSize().onGloballyPositioned { area[0] = it }.motionNav(Nav.SPLIT).clipToBounds()) {
                val keys = remember { list.map { it.first } }
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                    SlideGrid(keys, keys, PRESET_H) { i, k ->
                        PresetCard(kind, k, list[i].second, cur == k, clock, Modifier.slideLag(i / 2)) { pick(k) }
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
private fun MotionAdjust(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    val m = c.mo ?: MotionSpec()
    val clock = rememberClock()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Adjust", Nav.SPLIT) {
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            HubTile(ed, "Timing", secText(m.inDur), m.inDur != .6 || m.outDur != .6, cell,
                onOpen = { o -> child(ed, 3) { MotionTiming(ed, id, o) } }) { TimingArt(cs.primary, clock, Modifier.fillMaxSize()) }
            HubTile(ed, "Strength", mulText(m.amt), m.amt != 1.0 || m.speed != 1.0, cell,
                onOpen = { o -> child(ed, 3) { MotionStrength(ed, id, o) } }) { StrengthArt(cs.primary, m.amt.toFloat(), clock, Modifier.fillMaxSize()) }
            HubTile(ed, "Easing", if (m.ease.startsWith("c:")) templateName(decEase(m.ease)) else motionName(MOTION_EASES, m.ease), m.ease != "smooth", cell,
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

/** Isi bar slider: judul + angka besar (ketuk angka = kembali ke bawaan) + trek tebal. */
@Composable
private fun SliderBody(
    ed: EditorState, title: String, value: Double, min: Double, max: Double, step: Double, def: Double,
    text: String, set: (Double) -> Unit, end: () -> Unit, curve: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val changed = abs(value - def) > 1e-6
    Column(Modifier.fillMaxSize().padding(horizontal = 18.dp), Arrangement.Center) {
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
private fun SliderCard(
    ed: EditorState, title: String, value: Double, min: Double, max: Double, step: Double, def: Double,
    text: String, set: (Double) -> Unit, end: () -> Unit, modifier: Modifier, origin: Origin, delay: Float,
) {
    val cs = MaterialTheme.colorScheme
    val radius by animateDpAsState(if (abs(value - def) > 1e-6) 34.dp else 24.dp, spring(.55f, 380f), label = "sc-r")
    Box(modifier.splitFrom(origin, cs.surfaceContainerHigh, radius, delay).clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))) {
        SliderBody(ed, title, value, min, max, step, def, text, set, end)
    }
}

@Composable
private fun MotionTiming(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    val maxD = max(.2, min(5.0, c.dur))
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Timing", Nav.SPLIT) {
        SliderCard(ed, "In", m.inDur, .1, maxD, .05, .6, secText(m.inDur), { v -> setMotion(ed, id) { it.copy(inDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth(), origin, 0f)
        SliderCard(ed, "Out", m.outDur, .1, maxD, .05, .6, secText(m.outDur), { v -> setMotion(ed, id) { it.copy(outDur = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth(), origin, .08f)
    }
}

@Composable
private fun MotionStrength(ed: EditorState, id: String, origin: Origin) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val m = c.mo ?: MotionSpec()
    MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, "Strength", Nav.SPLIT) {
        SliderCard(ed, "Amount", m.amt, 0.0, 3.0, .05, 1.0, mulText(m.amt), { v -> setMotion(ed, id) { it.copy(amt = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth(), origin, 0f)
        SliderCard(ed, "Loop speed", m.speed, .1, 4.0, .05, 1.0, mulText(m.speed), { v -> setMotion(ed, id) { it.copy(speed = v) } }, { ed.commit() },
            Modifier.weight(1f).fillMaxWidth(), origin, .08f)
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
    MotionPage(ed, id, "Easing", Nav.SPLIT) {
        MOTION_EASES.chunked(2).forEachIndexed { r, pair ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { k, (key, name) ->
                    val on = key == baseEaseId(cur)
                    val custom = if (on && cur.startsWith("c:")) decEase(cur) else null
                    EaseTile(
                        ed, custom?.let { templateName(it) } ?: name, on, Modifier.weight(1f).fillMaxHeight().melar(),
                        split = { bg, radius -> Modifier.splitFrom(origin, bg, radius, (r * 2 + k) * .04f) },
                        onPick = { setMotion(ed, id) { it.copy(ease = key) }; ed.commit(); restart++ },
                        onEdit = { from -> openMotionEase(ed, id, key, cur, from) },
                    ) { color, m -> EaseArt(if (on) cur else key, color, clock, m) }
                }
            }
        }
    }
}

private fun openMotionEase(ed: EditorState, id: String, key: String, cur: String, from: TrOrigin) {
    val init = if (cur.startsWith("c:")) decEase(cur) else motionSeed(key)
    val c = ed.clipOf(id) ?: return
    val m = c.mo ?: MotionSpec()
    val useOut = m.enter == "none" && m.exit != "none"
    val len = min(c.dur, if (useOut) m.outDur else m.inDur)
    val from0 = if (useOut) c.start + c.dur - len else c.start
    if (m.enter == "none" && m.exit == "none") Toasts.show("Add an In or Out animation to see this curve")
    openFreeEase(
        ed, init, from, span = { len }, loop = ed.toGlobal(from0) to ed.toGlobal(from0 + len),
        seek = { u -> ed.seekC(from0 + u * max(0.0, len - .001)) },
    ) { e -> setMotion(ed, id) { it.copy(ease = if (e == init && !cur.startsWith("c:")) cur else encEase(key, e)) } }
}

/* ================= Motion blur ================= */

private fun blurParam(ed: EditorState, id: String, k: String, def: Double): Double {
    val c = ed.clipOf(id) ?: return def
    val e = c.efx.firstOrNull { it.type == EFX_MOBLUR } ?: return def
    return evalProp(c, efxKey(e.id, k), (ed.tc - c.start).coerceIn(0.0, c.dur))
}

private val BLUR_DOCK_H = 136.dp   // sakelar 64 + jarak 8 + pasangan 64 = tinggi bar parameter

/** Induk blur: ilustrasi + dok (sakelar, lalu Shutter | Quality). */
@Composable
private fun MotionBlurPage(ed: EditorState, id: String) = BlurLayout(ed, id, null, "Blur")

@Composable
private fun MotionBlurParam(ed: EditorState, id: String, k: String, title: String) = BlurLayout(ed, id, k, title)

/** Tata letak bersama induk dan parameter, jadi ilustrasinya tidak bergeser sepiksel pun saat pindah. */
@Composable
private fun BlurLayout(ed: EditorState, id: String, param: String?, title: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val on = c.efx.any { it.type == EFX_MOBLUR && it.on }
    if (!isArmed(c)) MotionPreview(ed, id, "all", 0)
    MotionPage(ed, id, title, Nav.DOCK) {
        BlurArt(on || param != null, blurParam(ed, id, "shutter", 180.0), blurParam(ed, id, "samples", 10.0), Modifier.weight(1f).fillMaxWidth())
        BlurDock(ed, id, param, title)
    }
}

/**
 * Dok bawah. [param] null = sakelar + dua tombol; selain itu ketiga bidang sudah MELEBUR jadi satu bar parameter.
 * Halaman parameter menggambar seluruh morph-nya (isi lama memudar, slider muncul), maju maupun mundur.
 */
@Composable
private fun BlurDock(ed: EditorState, id: String, param: String?, title: String) {
    val c = ed.clipOf(id) ?: return
    val cs = MaterialTheme.colorScheme
    val e = c.efx.firstOrNull { it.type == EFX_MOBLUR }
    val on = e?.on == true
    val page = LocalPage.current
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    fun open(): Float = if (param == null) 0f else if (page == null || !deeper || peak < 3) 1f else openness(page, true).coerceIn(0f, 1f)
    val settled by remember(page, deeper, peak) { derivedStateOf { param != null && open() >= .999f } }
    val h by animateDpAsState(if (on || param != null) BLUR_DOCK_H else 64.dp, spring(.75f, 380f), label = "dock-h")
    val round by animateDpAsState(if (on || param != null) 32.dp else 24.dp, spring(.55f, 380f), label = "dock-r")
    val path = remember { Path() }
    fun toggle() {
        if (e != null) efxEdit(ed, id) { toggleEfx(it, e.id) }
        else if (c.efx.size >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects")
        else { val nid = uid("e"); efxEdit(ed, id) { addEfx(it, EFX_MOBLUR, nid) } }
    }

    Box(
        Modifier.fillMaxWidth().height(h.coerceAtLeast(64.dp)).drawBehind {
            val q = open()
            fun mix(a: Float, b: Float) = a + (b - a) * q
            fun piece(l: Float, t: Float, r: Float, b: Float, tl: Float, tr: Float, br: Float, bl: Float) =
                path.addRoundRect(RoundRect(l, t, r, b, CornerRadius(tl), CornerRadius(tr), CornerRadius(br), CornerRadius(bl)))
            val w = size.width; val outer = 28.dp.toPx(); val card = 24.dp.toPx(); val inner = 6.dp.toPx(); val gap = 1.dp.toPx()
            val top = round.toPx()
            path.reset()
            // bidang sakelar turun, dua tombol naik; sudut di sambungan menjadi nol sehingga menyatu
            piece(0f, 0f, w, mix(64.dp.toPx(), 68.dp.toPx()) + q, mix(top, outer), mix(top, outer), mix(top, 0f), mix(top, 0f))
            val y = mix(72.dp.toPx(), 68.dp.toPx()) - q
            if (size.height > y + 2.dp.toPx()) {
                val mid = w / 2
                piece(0f, y, mix(mid - gap, mid + gap), size.height, mix(card, 0f), mix(inner, 0f), mix(inner, 0f), mix(card, outer))
                piece(mix(mid + gap, mid - gap), y, w, size.height, mix(inner, 0f), mix(card, 0f), mix(card, outer), mix(inner, 0f))
            }
            drawPath(path, cs.surfaceContainerHigh)
        }.clipToBounds(),
    ) {
        if (!settled) Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { alpha = 1f - sstep(0f, .35f, open()) }) {
            Row(
                Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(round.coerceAtLeast(0.dp)))
                    .clickable(enabled = param == null) { toggle() }.padding(start = 20.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Motion blur", Modifier.weight(1f), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(750))
                DSwitch(on || param != null) { toggle() }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((k, name) in listOf("shutter" to "Shutter", "samples" to "Quality")) {
                    val v = blurParam(ed, id, k, if (k == "shutter") 180.0 else 10.0).roundToInt()
                    Box(Modifier.weight(1f).fillMaxHeight().melar().clip(RoundedCornerShape(24.dp)).clickable(enabled = param == null && on) {
                        ed.hap.tick(); child(ed, 3) { MotionBlurParam(ed, id, k, name) }
                    }) { PairBody(name, if (k == "shutter") "$v°" else "$v", if (k == "shutter") Sym.Speed else Sym.Tune, false) }
                }
            }
        }
        if (param != null) BlurSlider(ed, id, param, title, Modifier.fillMaxSize().graphicsLayer {
            val q = open(); alpha = sstep(.45f, .95f, q); translationY = (1f - q) * 16.dp.toPx()
        })
    }
}

/** Slider memakai [propItem], jadi keyframe dan kurva tetap jalan. */
@Composable
private fun BlurSlider(ed: EditorState, id: String, k: String, title: String, modifier: Modifier) {
    val c = ed.clipOf(id)
    val e = c?.efx?.firstOrNull { it.type == EFX_MOBLUR }
    val def = if (c != null && e != null) efxPropDef(c, efxKey(e.id, k)) else null
    if (c == null || def == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val item = propItem(ed, id, def, c)
    val s = item.slider ?: return
    val seg = item.curveSeg?.invoke() ?: -1
    Box(modifier) {
        HeroSlider(title, s, Modifier.fillMaxSize(),
            if (seg >= 0) ({ item.onCurve?.invoke(seg); Unit }) else null)
    }
}
