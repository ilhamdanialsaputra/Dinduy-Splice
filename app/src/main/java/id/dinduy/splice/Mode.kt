package id.dinduy.splice

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/* =====================================================================================
 * Mode.kt — kerangka "mode layar" (gaya YouTube Create) untuk SEMUA sheet editor.
 *
 *   dock  ->  mode layar  ->  satu kontrol
 *
 * Susunan (atas ke bawah), tinggi total KONSTAN per mode supaya stage tidak bergerak:
 *   1. baris waktu tipis: Play + scrubber (+ prev/next key) + waktu. Scrubber = pengganti strip keyframe lama.
 *   2. judul mode (di tengah; digabung ke baris waktu bila kanvas lebar)
 *   3. baris ikon properti: lingkaran 52dp + satu kata, terpilih dilingkari, bisa digeser
 *   4. slot kontrol: SATU kontrol (slider / pilihan / warna / saklar / teks / aksi), tinggi tetap
 *   5. footer: Cancel (kiri, mengembalikan semua perubahan sejak mode dibuka) dan Done (kanan)
 *
 * Item properti memakai RailItem / RailSlider lama, jadi semua pembangun item yang sudah ada dipakai ulang.
 * ===================================================================================== */

internal const val MODE_DP = 368f           // mode biasa dengan scrubber (dp, belum termasuk bilah navigasi)
private const val MODE_TITLE_DP = 28f       // baris judul
private const val MODE_SCRUB_DP = 48f       // baris waktu + jarak
internal const val MODE_DP_STAGE = 176f     // bilah kecil saat stage sedang dikerjakan
private const val MODE_BOTTOM = 12f         // jarak footer ke dasar (belum termasuk bilah navigasi)
private const val SLOT_H = 128f             // tinggi slot kontrol (tetap)
private const val ICON_D = 52f              // diameter ikon properti
private const val CELL_W = 74f              // lebar satu sel ikon
private const val CELL_LEAD = 12f           // jarak awal baris ikon
private const val SCRUB_H = 44f             // tinggi baris waktu
private const val SCRUB_PAD = 12f           // jarak kiri-kanan di dalam scrubber

/** Snapshot untuk Cancel: riwayat terakhir saat mode dibuka. [compact] = stage sedang dikerjakan (sheet menyusut jadi bilah kecil). */
class ModeSession(val base: Project) {
    var compact by mutableStateOf(false)
}

/** Kanvas lebar (mis. 16:9): stage pendek, jadi judul digabung ke baris waktu dan sheet lebih rendah. */
internal fun modeWide(ed: EditorState): Boolean { val c = ed.project.canvas; return c.w.toFloat() / c.h.coerceAtLeast(1) > 1.45f }

/** Tinggi mode (dp) menurut apakah ada baris waktu dan kanvas lebar. */
internal fun modeDp(ed: EditorState, withScrub: Boolean, compact: Boolean): Float {
    if (compact) return MODE_DP_STAGE
    var h = MODE_DP
    if (!withScrub) h -= MODE_SCRUB_DP
    else if (modeWide(ed)) h -= MODE_TITLE_DP
    return h
}

/** Bilah kecil untuk mode stage (pen, pick warna, edit titik): petunjuk satu baris + aksi opsional + Cancel / Done. */
internal class StageBar(val hint: String, val onCancel: () -> Unit, val onDone: () -> Unit, val actions: (@Composable RowScope.() -> Unit)? = null)

/** Nama ikon yang ramah awam (data / kunci tidak berubah). */
internal fun iconLabel(l: String): String = when (l) {
    "Skew X" -> "Slant X"; "Skew Y" -> "Slant Y"
    "Anchor X" -> "Pivot X"; "Anchor Y" -> "Pivot Y"
    "Easing" -> "Motion feel"; "Unit" -> "Split by"; "Stagger" -> "Delay"
    "Feather" -> "Soft edge"; "Spill removal" -> "Color spill"
    "Mask left–right" -> "Move X"; "Mask up–down" -> "Move Y"
    "Mask width" -> "Width"; "Mask height" -> "Height"; "Mask rotate" -> "Rotate"; "Mask corners" -> "Corners"; "Mask size" -> "Size"
    "Hue range" -> "Color range"; "Luma softness" -> "Softness"
    else -> l
}

/** Judul di atas slider: boleh lebih panjang dari label ikon. */
internal fun slotTitle(l: String): String = when (l) {
    "Stagger" -> "Delay between letters"
    "Hue range" -> "Color range"
    "Dark point", "Bright point" -> "Brightness range · $l"
    else -> iconLabel(l)
}

/* ---------------------------------------------------------------------------------------------- */

/**
 * Mode layar. [id] = klip / group yang diedit (null: tanpa baris waktu, mis. Canvas, Export, multi-select).
 * [store] = kunci untuk mengingat ikon terpilih (bertahan selama halaman Motion curve dibuka lalu ditutup).
 * [stage] != null: sheet menyusut jadi bilah kecil (lihat [StageBar]).
 */
@Composable
internal fun ModeScreen(
    ed: EditorState, id: String?, title: String, items: List<RailItem>, store: String, session: ModeSession,
    stage: StageBar? = null, onDone: (() -> Unit)? = null,
) {
    val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
    val wide = modeWide(ed)
    var selKey by remember(store) { mutableStateOf(ed.inspSel[store] ?: items.firstOrNull()?.key) }
    val idx = items.indexOfFirst { it.key == selKey }.let { if (it < 0) 0 else it }
    val cur = items.getOrNull(idx)
    SideEffect { session.compact = stage != null }
    val cancel: () -> Unit = {
        if (!ed.rollbackTo(session.base)) Toasts.show("Some changes could not be undone")
        ed.closePanel()
    }
    val done: () -> Unit = { if (onDone != null) onDone() else ed.closePanel() }

    Column(Modifier.fillMaxSize().padding(bottom = MODE_BOTTOM.dp + navBottom())) {
        if (stage != null) {
            StageBarUi(stage, sch, bch)
        } else {
            if (id != null) ScrubBlock(ed, id, cur, if (wide) title else null)
            if (id == null || !wide) {
                Box(Modifier.fillMaxWidth().height(MODE_TITLE_DP.dp).padding(top = 4.dp), Alignment.Center) {
                    MorphPart(sch, "title", true) { MorphPart(bch, "title", false) {
                        Text(title, fontSize = 17.sp, fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    } }
                }
            }
            MorphPart(sch, "rail", true, Modifier.fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    ModeIcons(items, idx) { i -> selKey = items[i].key; ed.inspSel[store] = items[i].key }
                    Box(Modifier.fillMaxWidth().height(SLOT_H.dp).clipToBoundsCompat()) {
                        if (cur != null) {
                            AnimatedContent(
                                idx,
                                transitionSpec = {
                                    val d = if (targetState > initialState) 1 else -1
                                    val sp = spring(.85f, 520f, IntOffset.VisibilityThreshold)
                                    (slideInVertically(sp) { h -> d * h / 6 } + fadeIn(tween(200, 60))) togetherWith
                                        (slideOutVertically(sp) { h -> -d * h / 6 } + fadeOut(tween(90)))
                                },
                                label = "mode-slot",
                            ) { i ->
                                // item terbaru dengan kunci yang sama (item dibangun ulang tiap komposisi)
                                val it0 = items.getOrNull(i) ?: cur
                                ModeSlot(ed, id, it0)
                            }
                        }
                    }
                }
            } }
            Spacer(Modifier.weight(1f))
            ModeFooter(sch, bch, cancel, done)
        }
    }
}

private fun Modifier.clipToBoundsCompat(): Modifier = this.then(Modifier.clip(androidx.compose.ui.graphics.RectangleShape))

@Composable
private fun ModeFooter(sch: MorphChannel?, bch: MorphChannel?, onCancel: () -> Unit, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.morphIn(sch)) { Btn("Cancel", onCancel, kind = BK.Tonal) }
        MorphPart(sch, "done", true) { MorphPart(bch, "done", false) { Btn("Done", onDone, kind = BK.Primary) } }
    }
}

@Composable
private fun ColumnScope.StageBarUi(bar: StageBar, sch: MorphChannel?, bch: MorphChannel?) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 6.dp)) {
        Box(Modifier.fillMaxWidth().height(40.dp), Alignment.CenterStart) {
            Text(bar.hint, color = cs.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val acts = bar.actions
        if (acts != null) Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { acts() }
    }
    Spacer(Modifier.weight(1f))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.morphIn(sch)) { Btn("Cancel", bar.onCancel, kind = BK.Tonal) }
        MorphPart(sch, "done", true) { MorphPart(bch, "done", false) { Btn("Done", bar.onDone, kind = BK.Primary) } }
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* baris ikon properti                                                                              */
/* ---------------------------------------------------------------------------------------------- */

@Composable
private fun ModeIcons(items: List<RailItem>, si: Int, onPick: (Int) -> Unit) {
    val growCh = LocalSheetMorph.current
    val hap = LocalHaptics.current
    val cs = MaterialTheme.colorScheme
    val sc = rememberScrollState()
    val n = items.size
    val first = remember { BooleanArray(1) { true } }
    val prim = cs.primary
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 2.dp), contentAlignment = Alignment.TopCenter) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = CELL_W * dn; val lead = CELL_LEAD * dn
        fun cx(i: Int) = lead + i * cellW + cellW / 2f
        val ring = remember { Animatable(cx(si)) }
        LaunchedEffect(si, vw, n) {
            val tx = cx(si)
            val t = (tx - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t); ring.snapTo(tx) }
            else {
                launch { ring.animateTo(tx, spring(.55f, 420f)) }
                sc.animateScrollTo(t, spring(1f, 320f))
            }
        }
        Box(Modifier.horizontalScroll(sc)) {
            Canvas(Modifier.matchParentSize()) {
                val gm = growCh?.grow("rail") ?: 1f
                val q = growQ(gm, si)
                if (q > .01f) {
                    val r = (ICON_D / 2f + 4f).dp.toPx() * (.6f + .4f * q)
                    drawCircle(prim.copy(alpha = q), r, Offset(ring.value, (6f + ICON_D / 2f).dp.toPx()), style = Stroke(2.5.dp.toPx()))
                }
            }
            Row(Modifier.padding(horizontal = CELL_LEAD.dp).padding(top = 6.dp), verticalAlignment = Alignment.Top) {
                items.forEachIndexed { i, item ->
                    key(item.key) {
                        ModeIconCell(item, i == si, Modifier.width(CELL_W.dp).graphicsLayer {
                            val gm = growCh?.grow("rail") ?: 1f
                            if (gm < 1f) { val q = growQ(gm, i); val k = .55f + .45f * q; scaleX = k; scaleY = k; alpha = q }
                        }) { if (i != si) { hap.tick(); onPick(i) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeIconCell(item: RailItem, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sl = item.slider
    val modified = if (sl != null) (sl.def != null && abs(sl.value() - sl.def) > 1e-9) else item.mark
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .88f else 1f, spring(.5f, 700f), label = "mi-p")
    val bg by animateColorAsState(if (selected) cs.primaryContainer else cs.surfaceContainerHigh, tween(180), label = "mi-bg")
    val fg by animateColorAsState(if (selected) cs.onPrimaryContainer else cs.onSurface, tween(160), label = "mi-fg")
    val lab by animateColorAsState(if (selected) cs.onSurface else cs.onSurfaceVariant, tween(200), label = "mi-l")
    Column(modifier.clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(ICON_D.dp).graphicsLayer { scaleX = press; scaleY = press }.clip(CircleShape).background(bg), Alignment.Center) {
            Ic(item.icon, tint = fg, size = 24.dp)
            if (modified) Box(Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp).size(8.dp).clip(CircleShape).background(cs.tertiary))
        }
        Text(
            iconLabel(item.label), Modifier.padding(top = 5.dp).fillMaxWidth(), color = lab, fontSize = 11.5.sp, fontWeight = FontWeight(if (selected) 800 else 600),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* slot kontrol                                                                                     */
/* ---------------------------------------------------------------------------------------------- */

@Composable
private fun ModeSlot(ed: EditorState, id: String?, item: RailItem) {
    val sl = item.slider
    if (sl != null) SliderSlot(ed, id, item, sl)
    else Row(
        Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { item.control?.invoke(this) }
}

@Composable
private fun SliderSlot(ed: EditorState, id: String?, item: RailItem, sl: RailSlider) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val v = sl.value()
    val modified = sl.def != null && abs(v - sl.def) > 1e-9
    var active by remember { mutableStateOf(false) }
    val numBg by animateColorAsState(if (modified) cs.primaryContainer else androidx.compose.ui.graphics.Color.Transparent, tween(220), label = "ss-bg")
    val numCol by animateColorAsState(if (modified) cs.onPrimaryContainer else cs.onSurface, tween(220), label = "ss-c")
    val numScale by animateFloatAsState(if (active) 1.12f else 1f, spring(.55f, 520f), label = "ss-s")
    val kk = item.kfKey?.invoke()
    val clip = id?.let { ed.clipOf(it) }
    val keyable = kk != null && clip != null && isKeyable(clip, kk)
    val seg = item.curveSeg?.invoke() ?: -1
    val lastSeg = remember { IntArray(1) }
    if (seg >= 0) lastSeg[0] = seg
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.Center) {
        Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(slotTitle(item.label), Modifier.weight(1f), color = cs.onSurfaceVariant, fontSize = 15.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(
                Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(numBg).clickable(enabled = modified) { hap.click(); sl.def?.let { sl.onChange(it); sl.onEnd() } }.padding(horizontal = 12.dp),
                Alignment.Center,
            ) {
                Text(
                    sl.text(), Modifier.graphicsLayer { scaleX = numScale; scaleY = numScale }, color = numCol, fontSize = 16.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        ExpressiveSlider(sl, Modifier.fillMaxWidth().height(44.dp), onActive = { active = it })
        Row(Modifier.fillMaxWidth().height(44.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (keyable && id != null && kk != null) {
                val c = clip!!
                val at = !ed.playing && kfNear(c, kk, ed.tc - c.start) >= 0
                KeyButton(at, Modifier.width(138.dp).height(40.dp)) {
                    if (ed.playing) ed.pause(); ed.toggleKey(id, kk)
                    val cc = ed.clipOf(id); cc != null && kfNear(cc, kk, ed.tc - cc.start) >= 0
                }
                AnimatedVisibility(seg >= 0, enter = fadeIn(tween(160)) + expandHorizontally(tween(240)), exit = fadeOut(tween(100)) + shrinkHorizontally(tween(200))) {
                    Chip("Motion feel", { item.onCurve?.invoke(lastSeg[0]) }, icon = Icons.Rounded.ShowChart, height = 40.dp)
                }
            }
        }
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* baris waktu + scrubber                                                                           */
/* ---------------------------------------------------------------------------------------------- */

@Composable
private fun ScrubBlock(ed: EditorState, id: String, item: RailItem?, title: String?) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
    val bgc = { cs.surfaceContainerHigh }
    val c = ed.clipOf(id) ?: return
    val kk = item?.kfKey?.invoke()
    // titik keyframe: HANYA milik properti yang sedang dipilih
    val ts = if (kk != null) (c.kf[kk] ?: emptyList()).map { r3(it.t) }.filter { it >= -.0015 && it <= c.dur + .0015 }.distinct().sorted() else emptyList()
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    val prevT = ts.lastOrNull { it < tl - .03 }; val nextT = ts.firstOrNull { it > tl + .03 }
    MorphPart(sch, "strip", true, Modifier.padding(horizontal = 12.dp, vertical = 2.dp).fillMaxWidth(), bg = bgc, hasBg = true, radius = 22.dp) {
        MorphPart(bch, "strip", false, bg = bgc, radius = 22.dp) {
            Row(
                Modifier.fillMaxWidth().height(SCRUB_H.dp).clip(RoundedCornerShape(22.dp)).morphBg(bgc, 22.dp, MorphRole(sch, "strip", true), MorphRole(bch, "strip", false)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val playR by animateDpAsState(if (ed.playing) 12.dp else 19.dp, spring(.6f, 420f), label = "ms-pr")
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(playR)).background(cs.primary).clickable { hap.click(); ed.toggle() },
                    Alignment.Center,
                ) { Ic(if (ed.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, tint = cs.onPrimary, size = 24.dp) }
                if (title != null) Text(title, Modifier.padding(start = 10.dp), fontSize = 15.sp, fontWeight = FontWeight(800), maxLines = 1, overflow = TextOverflow.Ellipsis)
                AnimatedVisibility(prevT != null, enter = fadeIn(tween(140)) + expandHorizontally(tween(220)), exit = fadeOut(tween(90)) + shrinkHorizontally(tween(180))) {
                    GhostBtn(Icons.Rounded.ChevronLeft, true) { prevT?.let { ed.animC(c.start + it) } }
                }
                ModeScrub(ed, id, ts, Modifier.weight(1f).fillMaxHeight())
                AnimatedVisibility(nextT != null, enter = fadeIn(tween(140)) + expandHorizontally(tween(220)), exit = fadeOut(tween(90)) + shrinkHorizontally(tween(180))) {
                    GhostBtn(Icons.Rounded.ChevronRight, true) { nextT?.let { ed.animC(c.start + it) } }
                }
                Text(
                    fmtKfTime(tl), Modifier.width(54.dp).padding(end = 6.dp), color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(700),
                    textAlign = TextAlign.End, maxLines = 1, softWrap = false, style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

/**
 * Scrubber tipis: sumbu = rentang klip terpilih. Sentuh / geser = pindah playhead. Titik keyframe (permata -> cookie) milik properti terpilih;
 * tahan lalu geser = pindahkan key (magnet ke playhead / awal / akhir klip, sama dengan sebelumnya). Klip video: frame demi frame.
 */
@Composable
private fun ModeScrub(ed: EditorState, id: String, ts: List<Double>, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val tsS by rememberUpdatedState(ts)
    val kLift by animateFloatAsState(if (ed.kd?.id == id) 1f else 0f, m.bounce(2), label = "ms-lift")
    val peaks = rememberPeaks(ed.clipOf(id)?.takeIf { it.isAudioOnly }?.m?.path)
    val tert = cs.tertiary; val prim = cs.primary; val surf = cs.surface; val trackC = cs.surfaceContainerHighest; val onV = cs.onSurfaceVariant
    Canvas(modifier.pointerInput(id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            ed.touchStart()
            val c0 = ed.clipOf(id) ?: return@awaitEachGesture
            val dn = density; val pad = SCRUB_PAD * dn; val usable = (size.width - 2 * pad).coerceAtLeast(1f)
            val dur = c0.dur.coerceAtLeast(.001)
            fun timeAt(x: Float): Double = ((x - pad) / usable * dur).coerceIn(0.0, dur)
            fun xOf(t: Double): Float = pad + (t / dur).toFloat() * usable
            val x0 = down.position.x
            val grp = tsS.firstOrNull { abs(xOf(it) - x0) <= 22 * dn }
            var armed = grp != null; var kmode = false
            // bukan di titik key: playhead langsung melompat ke jari
            if (grp == null) ed.seekFrame(ed.toGlobal(c0.start + timeAt(x0)))
            try {
                while (true) {
                    val holdLeft = KF_HOLD_MS - (SystemClock.uptimeMillis() - down.uptimeMillis)
                    val ev = if (armed && !kmode) { if (holdLeft <= 0L) null else withTimeoutOrNull(holdLeft) { awaitPointerEvent() } } else awaitPointerEvent()
                    if (ev == null) { ed.kfBegin(id, listOf(grp!!)); kmode = ed.kd != null; armed = false; continue }
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) {
                        if (kmode) ed.kfEnd() else if (armed && grp != null) ed.animC(c0.start + grp)
                        break
                    }
                    val dx = ch.position.x - x0
                    if (kmode) { ed.kfDrag((dx / usable * dur), (10f * dn / usable * dur)); ch.consume(); continue }
                    if (armed) { if (abs(dx) > 8 * dn) armed = false else continue }   // geser sebelum tahan-lama = scrub, bukan drag key
                    ed.seekFrame(ed.toGlobal(c0.start + timeAt(ch.position.x))); ch.consume()
                }
            } finally { if (ed.kd != null) ed.kfEnd() }
        }
    }) {
        val c = ed.clipOf(id) ?: return@Canvas
        val w = size.width; val h = size.height; val pad = SCRUB_PAD.dp.toPx(); val usable = (w - 2 * pad).coerceAtLeast(1f)
        val dur = c.dur.coerceAtLeast(.001)
        val tl = (ed.tc - c.start).coerceIn(0.0, dur)
        val px = pad + (tl / dur).toFloat() * usable
        val cy = h / 2f
        val vm = c.m; val isVid = c.type == "media" && vm != null && vm.kind == "video" && vm.path != null
        val rich = isVid || c.isAudioOnly
        val dotY = if (rich) h - 7.dp.toPx() else cy
        if (isVid && vm != null) {
            val th = 26.dp.toPx(); val top = 4.dp.toPx(); val pps = usable / dur.toFloat()
            drawRoundRect(onV.copy(alpha = .12f), Offset(pad, top), Size(usable, th), CornerRadius(6.dp.toPx()))
            translate(0f, top) { drawFilmStrip("ms:$id", vm, c.inn, c.speed, pad, th, pps, pad, pad + usable, 0f, w) }
        } else if (c.isAudioOnly) {
            val pps = usable / dur.toFloat(); val top = 4.dp.toPx(); val th = 26.dp.toPx()
            if (peaks != null) drawWaveform(peaks, c, pps, pad, top, th, 0f, w, px, onV.copy(alpha = .5f), onV, tert, live = true)
            else drawWaveSkeleton(c, pps, pad, top, th, 0f, w, onV.copy(alpha = .38f))
        } else {
            val tk = 4.dp.toPx()
            drawRoundRect(trackC, Offset(pad, cy - tk / 2f), Size(usable, tk), CornerRadius(tk / 2f))
            drawRoundRect(prim, Offset(pad, cy - tk / 2f), Size((px - pad).coerceAtLeast(0f), tk), CornerRadius(tk / 2f))
        }
        // garis sambung antar key + titik key (permata -> cookie saat playhead mendekat)
        val u = ed.kd
        val xs = tsS.map { pad + (it / dur).toFloat() * usable }
        for (k in 0 until xs.size - 1) drawLine(tert.copy(alpha = .6f), Offset(xs[k], dotY), Offset(xs[k + 1], dotY), 2.dp.toPx())
        tsS.forEachIndexed { i, t ->
            val isDrag = u != null && u.id == id && u.ts.any { abs(it + u.delta - t) < .0015 }
            val morph = if (isDrag) 1f else kfProximity(xs[i], px, 30.dp.toPx())
            drawKfMarker(Offset(xs[i], dotY), 7.dp.toPx(), morph, if (isDrag) kLift else 0f, tert, surf, surf)
        }
        // gagang playhead: batang tipis + kepala
        val bw = 4.dp.toPx()
        drawRoundRect(prim, Offset(px - bw / 2f, 3.dp.toPx()), Size(bw, h - 6.dp.toPx()), CornerRadius(bw / 2f))
        drawCircle(prim, 5.dp.toPx(), Offset(px, 5.dp.toPx()))
    }
}
