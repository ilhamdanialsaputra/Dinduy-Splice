package id.dinduy.splice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.using
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


/* =====================================================================================
 * Rail.kt — rel properti untuk SEMUA sheet (inspektur, efek, crop, mask/key/warp, objek, adjust).
 * Pola "panggung + deretan alat" (lihat PropRail). Kontrol mini seragam di bagian bawah file.
 * ===================================================================================== */

internal class RailSlider(val value: () -> Double, val min: Double, val max: Double, val step: Double, val def: Double?, val onChange: (Double) -> Unit, val onEnd: () -> Unit, val text: () -> String)

/**
 * Satu tombol rel. Salah satu: [slider] (penggaris) atau [control] (kontrol mini di dalam capsule, di dalam Row).
 * [curveSeg] / [onCurve]: bila curveSeg() >= 0, tombol kurva muncul di dalam capsule tombol ini.
 */
internal class RailItem(
    val key: String, val label: String, val icon: ImageVector, val mark: Boolean = false,
    val slider: RailSlider? = null,
    val curveSeg: (() -> Int)? = null, val onCurve: ((Int) -> Unit)? = null,
    val control: (@Composable RowScope.() -> Unit)? = null,
)

private val RAIL_EASE = CubicBezierEasing(.2f, 0f, 0f, 1f)
private const val CTRL_H = 64f      // dp: panggung kontrol (slider / kontrol mini)
private const val TOOL_W = 72f      // dp: lebar satu sel alat
private const val TOOL_D = 54f      // dp: diameter tombol alat
private const val DIV_W = 18f       // dp: titik pemisah grup
private const val LEAD = 10f        // dp

/**
 * Rel properti gaya "alat + panggung" (seperti YouTube Create), satu bahasa untuk SEMUA sheet.
 *  - Bawah: deretan tombol bulat berlabel. Yang terpilih MORPH dari lingkaran jadi squircle berwarna primer (pegas memantul halus).
 *    Nilai yang sudah diubah tampil sebagai angka kecil di dalam tombolnya, jadi status terbaca tanpa membuka satu per satu.
 *  - Atas: panggung kontrol untuk alat terpilih. Ganti alat = panggung bergeser seperti halaman (arah mengikuti urutan).
 *    Slider: angka di kiri (ketuk = reset), slider M3 Expressive di tengah, tombol kurva muncul di kanan bila ada di antara 2 keyframe.
 *  - [open] / [onOpen] dipertahankan supaya pemanggil lama tetap jalan; panggung selalu terlihat.
 */
@Composable
internal fun PropRail(items: List<RailItem>, sel: Int, split: Int, open: Boolean, onOpen: (Boolean) -> Unit, onSel: (Int) -> Unit) {
    val n = items.size
    if (n == 0) return
    val growCh = LocalSheetMorph.current
    val ss = LocalSheetScale.current
    val hap = LocalHaptics.current
    val si = sel.coerceIn(0, n - 1)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height((CTRL_H * ss).dp).clipToBounds().graphicsLayer {
            val gm = growCh?.grow("rail") ?: 1f
            if (gm < 1f) { val q = sstep(.2f, 1f, gm); alpha = q; translationY = (1f - q) * 18f * density }
        }) {
            AnimatedContent(
                si,
                transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    val sp = spring(.86f, 520f, IntOffset.VisibilityThreshold)
                    (slideInHorizontally(sp) { w -> d * w } + scaleIn(spring(.7f, 420f), .9f)) togetherWith
                        (slideOutHorizontally(sp) { w -> -d * w } + scaleOut(spring(1f, 520f), .9f)) using SizeTransform(clip = true)
                },
                label = "rail-stage",
            ) { i -> items.getOrNull(i)?.let { ControlStage(it) } }
        }
        ToolDial(items, si, split) { i -> if (i != si) { hap.tick(); onSel(i) } }
    }
}

@Composable
private fun ControlStage(item: RailItem) {
    val sl = item.slider
    Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sl != null) SliderStage(item, sl) else item.control?.invoke(this)
    }
}

@Composable
private fun RowScope.SliderStage(item: RailItem, sl: RailSlider) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val v = sl.value()
    val modified = sl.def != null && abs(v - sl.def) > 1e-9
    val seg = item.curveSeg?.invoke() ?: -1
    val lastSeg = remember { IntArray(1) }
    if (seg >= 0) lastSeg[0] = seg
    val curveCb by rememberUpdatedState(item.onCurve)
    val cw by animateDpAsState(if (seg >= 0) sdp(44f) else 0.dp, spring(.62f, 420f), label = "curve-w")
    // angka: ketuk saat sudah berubah = kembali ke default
    val numCol by animateColorAsState(if (modified) cs.primary else cs.onSurface, tween(200), label = "num")
    Box(
        Modifier.widthIn(min = sdp(52f)).height(sdp(40f)).clip(RoundedCornerShape(20.dp))
            .clickable(enabled = modified) { hap.click(); sl.def?.let { sl.onChange(it); sl.onEnd() } }
            .padding(horizontal = 6.dp),
        Alignment.Center,
    ) { Text(sl.text(), color = numCol, fontSize = ssp(16f), fontWeight = FontWeight(800), maxLines = 1, softWrap = false) }
    ExpressiveSlider(sl, Modifier.weight(1f))
    if (cw.value > .5f) Box(Modifier.width(cw).fillMaxHeight(), Alignment.Center) {
        val fa = (cw / sdp(44f)).coerceIn(0f, 1.2f)
        Box(
            Modifier.requiredSize(sdp(40f)).graphicsLayer { scaleX = .5f + .5f * fa; scaleY = .5f + .5f * fa }
                .clip(RoundedCornerShape(14.dp)).background(cs.primaryContainer).clickable { hap.tick(); curveCb?.invoke(lastSeg[0]) },
            Alignment.Center,
        ) { Ic(Icons.Rounded.ShowChart, tint = cs.onPrimaryContainer, size = sicon(22f)) }
    }
}

/**
 * Slider gaya Material 3 Expressive: trek tebal berbentuk pil, gagang batang tegak dengan celah di kiri-kanannya.
 *  - Bila default ada di tengah rentang (mis. Brightness), isian tumbuh DARI titik default (slider terpusat), bukan dari kiri.
 *  - Geser RELATIF dari mana saja (gagang tidak pernah melompat ke jari) -> presisi di layar kecil.
 *  - Saat disentuh: trek menebal, gagang memanjang (pegas memantul). Magnet + haptik di titik default.
 *  - Ketuk dua kali = kembali ke default. Gestur vertikal dilepas ke scroll.
 */
@Composable
internal fun ExpressiveSlider(sl: RailSlider, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val slS by rememberUpdatedState(sl)
    val value = sl.value()
    val vS by rememberUpdatedState(value)
    var down by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<Float?>(null) }
    val range = (sl.max - sl.min).coerceAtLeast(1e-9)
    val target = local ?: ((value - sl.min) / range).toFloat().coerceIn(0f, 1f)
    val fr by animateFloatAsState(target, if (local != null) spring(1f, 2400f) else spring(.8f, 520f), label = "xs-f")
    val grow by animateFloatAsState(if (down) 1f else 0f, spring(.5f, 600f), label = "xs-g")
    val defFr = sl.def?.let { ((it - sl.min) / range).toFloat().coerceIn(0f, 1f) }
    val centered = defFr != null && defFr > .02f && defFr < .98f
    val lastTap = remember { LongArray(1) }
    val track = cs.surfaceContainerHighest; val fill = cs.primary; val handle = cs.primary; val dotOn = cs.onPrimary; val dotOff = cs.onSurfaceVariant
    Canvas(modifier.fillMaxHeight().pointerInput(sl.min, sl.max, sl.step, sl.def) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val s = slS
            val slop = viewConfiguration.touchSlop
            val pad = 12f * density; val usable = (size.width - 2 * pad).coerceAtLeast(1f)
            val f0 = ((vS - s.min) / range).toFloat().coerceIn(0f, 1f)
            var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = (f0 * 40).toInt(); var inDef = false
            down = true
            fun push(x: Float) {
                var f = (f0 + (x - d.position.x) / usable).coerceIn(0f, 1f)
                var v = s.min + f * range
                if (s.def != null) {
                    val df = ((s.def - s.min) / range).toFloat()
                    if (abs(f - df) < .018f) { f = df; v = s.def; if (!inDef) { inDef = true; hap.click() } } else inDef = false
                }
                if (s.step > 0) v = (v / s.step).roundToInt() * s.step
                v = (Math.round(v * 1e6) / 1e6).coerceIn(s.min, s.max)
                val tk = (f * 40).toInt(); if (tk != lastTick) { lastTick = tk; if (!inDef) hap.tick() }
                local = f
                if (v != lastV) { lastV = v; s.onChange(v) }
            }
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) {
                    if (!claimed && !cancelled) {
                        // ketuk ganda = reset ke default
                        val now = ch.uptimeMillis
                        if (now - lastTap[0] < 320L && s.def != null) { hap.click(); s.onChange(s.def); s.onEnd(); lastTap[0] = 0L } else lastTap[0] = now
                    }
                    break
                }
                val dx = ch.position.x - d.position.x; val dy = ch.position.y - d.position.y
                if (!claimed && !cancelled) {
                    if (abs(dx) > slop * .5f && abs(dx) >= abs(dy) * .8f) claimed = true
                    else if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) cancelled = true
                }
                if (cancelled) break
                if (claimed) { push(ch.position.x); ch.consume() }
            }
            local = null; down = false
            if (claimed && !cancelled) s.onEnd()
        }
    }) {
        val cy = size.height / 2f
        val g = grow.coerceAtLeast(0f)
        val trk = (16f + 8f * g).dp.toPx(); val thW = (4f + 1.5f * g).dp.toPx(); val thH = (40f + 10f * g).dp.toPx()
        val pad = 12.dp.toPx(); val x = pad + fr * (size.width - 2 * pad)
        val gap = 6.dp.toPx(); val top = cy - trk / 2f; val rOut = trk / 2f; val rIn = 3.dp.toPx()
        val lx = x - thW / 2f - gap; val rx = x + thW / 2f + gap
        fun seg(l: Float, r: Float, c: Color, roundL: Boolean, roundR: Boolean) {
            if (r - l < 1f) return
            val rl = if (roundL) rOut else rIn; val rr = if (roundR) rOut else rIn
            drawPath(Path().apply { addRoundRect(RoundRect(l, top, r, top + trk, CornerRadius(rl), CornerRadius(rr), CornerRadius(rr), CornerRadius(rl))) }, c)
        }
        if (centered && defFr != null) {
            val dxp = pad + defFr * (size.width - 2 * pad)
            if (x >= dxp) {
                // kiri: trek sampai default, isian default -> gagang, trek sisa
                seg(0f, min(dxp, lx), track, true, false)
                if (lx > dxp) seg(dxp, lx, fill, false, false)
                seg(rx, size.width, track, false, true)
            } else {
                seg(0f, lx, track, true, false)
                if (rx < dxp) seg(rx, dxp, fill, false, false)
                seg(max(dxp, rx), size.width, track, false, true)
            }
            if (abs(dxp - x) > thW / 2f + gap + 4.dp.toPx()) drawCircle(if (abs(dxp - x) < 1f) dotOn else dotOff.copy(alpha = .8f), 2.5.dp.toPx(), Offset(dxp, cy))
        } else {
            seg(0f, lx, fill, true, false)
            seg(rx, size.width, track, false, true)
            if (defFr != null) {
                val dxp = pad + defFr * (size.width - 2 * pad)
                if (abs(dxp - x) > thW / 2f + gap + 4.dp.toPx()) drawCircle(if (dxp < lx) dotOn.copy(alpha = .85f) else dotOff.copy(alpha = .8f), 2.5.dp.toPx(), Offset(dxp, cy))
            }
            // titik henti di ujung kanan (penanda M3 Expressive)
            if (size.width - rOut > rx + 4.dp.toPx()) drawCircle(dotOff.copy(alpha = .7f), 2.dp.toPx(), Offset(size.width - rOut, cy))
        }
        drawRoundRect(handle, Offset(x - thW / 2f, cy - thH / 2f), Size(thW, thH), CornerRadius(thW / 2f))
    }
}

/** Deretan tombol alat. Terpilih selalu digeser ke tengah. Titik kecil memisahkan grup (mis. Arrange | Style). */
@Composable
private fun ToolDial(items: List<RailItem>, si: Int, split: Int, onPick: (Int) -> Unit) {
    val growCh = LocalSheetMorph.current
    val ss = LocalSheetScale.current
    val sc = rememberScrollState()
    val n = items.size
    val first = remember { BooleanArray(1) { true } }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), contentAlignment = Alignment.TopCenter) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = TOOL_W * ss * dn; val divW = DIV_W * dn; val lead = LEAD * dn
        fun cx(i: Int) = lead + i * cellW + (if (split in 1..i && split < n) divW else 0f)
        LaunchedEffect(si, vw, n) {
            val t = (cx(si) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t) } else sc.animateScrollTo(t, spring(1f, 320f))
        }
        Row(Modifier.horizontalScroll(sc).padding(horizontal = LEAD.dp), verticalAlignment = Alignment.Top) {
            items.forEachIndexed { i, item ->
                if (i == split && split in 1 until n) Box(Modifier.width(DIV_W.dp).height((TOOL_D * ss).dp), Alignment.Center) {
                    Box(Modifier.size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                }
                key(item.key) {
                    ToolCell(item, i == si, Modifier.width((TOOL_W * ss).dp).graphicsLayer {
                        val gm = growCh?.grow("rail") ?: 1f
                        if (gm < 1f) { val dly = minOf(i, 7) * .05f; val q = sstep(0f, 1f, ((gm - dly) / (1f - dly)).coerceIn(0f, 1f)); val k = .55f + .45f * q; scaleX = k; scaleY = k; alpha = q }
                    }) { onPick(i) }
                }
            }
        }
    }
}

@Composable
private fun ToolCell(item: RailItem, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sl = item.slider
    val v = sl?.value?.invoke() ?: 0.0
    val modified = if (sl != null) (sl.def != null && abs(v - sl.def) > 1e-9) else item.mark
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    // lingkaran -> squircle saat terpilih, sedikit mengecil saat ditekan (pegas memantul)
    val r by animateDpAsState(if (pressed) 14.dp else if (selected) 18.dp else 27.dp, spring(.55f, 520f), label = "tc-r")
    val k by animateFloatAsState(if (selected) 1f else 0f, spring(.6f, 380f), label = "tc-k")
    val press by animateFloatAsState(if (pressed) .9f else 1f, spring(.5f, 700f), label = "tc-p")
    val kc = k.coerceIn(0f, 1f)
    val bg = lerp(cs.surfaceContainerHigh, cs.primary, kc)
    val fg = lerp(if (modified) cs.primary else cs.onSurface, cs.onPrimary, kc)
    val lab by animateColorAsState(if (selected) cs.onSurface else cs.onSurfaceVariant, tween(200), label = "tc-l")
    Column(modifier.clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(sdp(TOOL_D)).graphicsLayer { val s = press * (1f + .04f * k); scaleX = s; scaleY = s }
                .clip(RoundedCornerShape(r)).background(bg),
            Alignment.Center,
        ) {
            if (sl != null && modified) Text(sl.text(), color = fg, fontSize = ssp(12.5f), fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
            else Box(Modifier.size(sicon(24f)), Alignment.Center) {
                Ic(item.icon, tint = fg, size = sicon(24f))
                if (item.mark && sl == null) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(8.dp).clip(CircleShape).background(if (selected) cs.onPrimary else cs.tertiary))
            }
        }
        Text(
            item.label, Modifier.padding(top = 6.dp).fillMaxWidth(), color = lab, fontSize = ssp(11.5f), fontWeight = FontWeight(if (selected) 800 else 600),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/* ---------- kontrol mini di dalam capsule (seragam untuk semua jenis klip) ---------- */

/** Saklar kecil tanpa ikon centang. */
@Composable
internal fun RailToggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "tg-bg")
    val th by animateColorAsState(if (on) cs.onPrimary else cs.outline, tween(220), label = "tg-th")
    val x by animateDpAsState(if (on) 24.dp else 4.dp, tween(240, easing = RAIL_EASE), label = "tg-x")
    val d by animateDpAsState(if (on) 24.dp else 18.dp, tween(240, easing = RAIL_EASE), label = "tg-d")
    Box(Modifier.size(54.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(bg).clickable { hap.click(); onChange(!on) }, Alignment.CenterStart) {
        Box(Modifier.offset(x = x + (24.dp - d) / 2).size(d).clip(CircleShape).background(th))
    }
}

/** Pilihan 2-3 opsi, satu baris pil kecil. */
@Composable
internal fun <T> RailSeg(opts: List<Pair<T, String>>, value: T, onSel: (T) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        opts.forEach { (v, label) ->
            val on = v == value
            val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "sg-bg")
            val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "sg-fg")
            Box(Modifier.weight(1f).height(sdp(38f)).clip(RoundedCornerShape(19.dp)).background(bg).clickable { if (!on) { hap.tick(); onSel(v) } }, Alignment.Center) {
                Text(label, color = fg, fontSize = ssp(13f), fontWeight = FontWeight(650), maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Deretan bulatan warna yang bisa digeser. Yang terpilih: cincin + bentuknya menyempit (tanpa centang). */
@Composable
internal fun RailSwatches(cur: Int?, onPick: (Int?) -> Unit, modifier: Modifier = Modifier, none: Boolean = false, list: List<Int> = PAL) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val all: List<Int?> = if (none) listOf<Int?>(null) + list else list
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        all.forEach { col ->
            val on = cur == col
            val r by animateDpAsState(if (on) 10.dp else 15.dp, tween(220, easing = RAIL_EASE), label = "sw-r")
            val ringC by animateColorAsState(if (on) cs.primary else Color.Transparent, tween(200), label = "sw-ring")
            Box(Modifier.size(sicon(42f)).clip(CircleShape).border(2.dp, ringC, CircleShape).clickable { hap.tick(); onPick(col) }, Alignment.Center) {
                Box(Modifier.size(sicon(30f)).clip(RoundedCornerShape(r)).background(if (col == null) cs.surfaceContainerHighest else Color(col)), Alignment.Center) {
                    if (col == null) Ic(Icons.Rounded.Block, tint = cs.onSurface, size = 18.dp)
                }
            }
        }
    }
}

/** Deretan tombol bentuk (shape) yang bisa digeser. */
@Composable
internal fun RailShapes(keys: List<String>, cur: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        keys.forEach { k ->
            val on = cur == k
            val r by animateDpAsState(if (on) 20.dp else 12.dp, tween(220, easing = RAIL_EASE), label = "sh-r")
            Box(Modifier.size(sicon(42f)).clip(RoundedCornerShape(r)).background(if (on) cs.primary else cs.surfaceContainerHighest).clickable { hap.click(); onPick(k) }, Alignment.Center) {
                ShapeIcon(k, if (on) cs.onPrimary else cs.onSurfaceVariant, Modifier.size(sicon(26f)))
            }
        }
    }
}
