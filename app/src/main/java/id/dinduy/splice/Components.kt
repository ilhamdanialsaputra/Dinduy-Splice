@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.*

@Composable fun Ic(v: ImageVector, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 24.dp) =
    Icon(v, null, modifier.size(size), tint)

@Composable
fun MorphSurface(
    onClick: (() -> Unit)?, modifier: Modifier = Modifier, rest: Dp = 28.dp, pressed: Dp = 16.dp, scale: Float = .96f,
    color: Color = Color.Transparent, enabled: Boolean = true, onLongClick: (() -> Unit)? = null,
    align: Alignment = Alignment.Center, content: @Composable BoxScope.() -> Unit,
) {
    val m = LocalMotion.current; val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) pressed else rest, m.bounce(1), label = "r")
    val col by animateColorAsState(color, tween(250), label = "c")
    val click = if (onClick != null || onLongClick != null) Modifier.combinedClickable(src, null, enabled, onClick = onClick ?: {}, onLongClick = onLongClick) else Modifier
    Box(modifier.melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(col).then(click), align, content = content)
}

enum class BK { Primary, Tonal, Pc, Out, On, Danger }
enum class BS { Md, Sm, Xl }

@Composable
fun Btn(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, kind: BK = BK.Primary, size: BS = BS.Md, enabled: Boolean = true) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (kind) {
        BK.Primary -> c.primary to c.onPrimary; BK.Tonal -> c.secondaryContainer to c.onSecondaryContainer; BK.Pc -> c.primaryContainer to c.onPrimaryContainer
        BK.Out -> Color.Transparent to c.onSurface; BK.On -> c.tertiary to c.surface; BK.Danger -> c.error to c.onError
    }
    val (h, rr, fs, px) = when (size) { BS.Md -> listOf(56, 28, 16, 24); BS.Sm -> listOf(40, 20, 14, 18); BS.Xl -> listOf(88, 44, 22, 40) }
    val pressedR = if (size == BS.Xl) 28 else 16
    CompositionLocalProvider(LocalContentColor provides fg) {
        MorphSurface(onClick, modifier.height(h.dp).then(if (kind == BK.Out) Modifier.border(2.dp, c.outlineVariant, RoundedCornerShape(rr.dp)) else Modifier),
            rest = if (kind == BK.On) 14.dp else rr.dp, pressed = pressedR.dp, color = bg, enabled = enabled) {
            Row(Modifier.padding(horizontal = px.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Ic(icon, size = if (size == BS.Xl) 28.dp else 22.dp)
                Text(text, fontSize = fs.sp, fontWeight = FontWeight(if (size == BS.Xl) 750 else 650), maxLines = 1)
            }
        }
    }
}

@Composable
fun IBtn(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, tonal: Boolean = false, sel: Boolean = false, enabled: Boolean = true, size: Dp = 48.dp, tint: Color? = null, bg: Color? = null) {
    val c = MaterialTheme.colorScheme
    val back = bg ?: if (sel) c.primary else if (tonal) c.surfaceContainerHighest else Color.Transparent
    val fg = tint ?: if (!enabled) c.outline else if (sel) c.onPrimary else c.onSurface
    CompositionLocalProvider(LocalContentColor provides fg) {
        MorphSurface(onClick, modifier.size(size), rest = if (sel) 16.dp else (size / 2), pressed = 14.dp, scale = .9f, color = back, enabled = enabled) { Ic(icon.fillIf(sel)) }
    }
}

/**
 * Ketukan INSTAN: [onDown] dipanggil pada sentuhan pertama (jari menyentuh), TIDAK menunggu jari diangkat, jadi haptik dan aksi tanpa jeda.
 * [onPress] (true saat menyentuh, false saat lepas / dibatalkan) untuk umpan balik visual; keduanya dibaca dari nilai TERBARU tiap sentuhan.
 * Area sentuh = kotak layout modifier ini (tidak ikut mengecil bila isinya diskalakan lewat graphicsLayer), jadi ketukan beruntun cepat
 * tidak meleset ke tepi saat ikon sedang mengempis. Sentuhan yang sudah dikonsumsi (mis. deadTouch) diabaikan.
 */
@Composable
internal fun Modifier.tapDown(enabled: Boolean = true, onPress: (Boolean) -> Unit = {}, onDown: () -> Unit): Modifier {
    val down = rememberUpdatedState(onDown); val press = rememberUpdatedState(onPress)
    return pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val d = awaitFirstDown()
            d.consume()
            press.value(true)
            try {
                down.value()
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                    if (!ch.pressed) break
                }
            } finally { press.value(false) }
        }
    }
}

/**
 * Undo / redo di baris kontrol: hanya ikon (tanpa latar), digambar sendiri: panah melengkung bulat, ujung membulat (redo = cerminnya).
 * Ditekan: ikon mengempis lalu membal, panah berputar sedikit searah arahnya (undo ke kiri, redo ke kanan) dan kembali dengan pegas.
 * Aktif <-> nonaktif: ikon menyusut / mengembang dengan pegas dan warnanya berpindah halus (bukan hanya alpha).
 * Aksi jalan saat jari menyentuh; haptik ada di [onTap] (EditorState.undo / redo sudah memberi tick). Area sentuh 54dp.
 */
@Composable
internal fun HistBtn(redo: Boolean, enabled: Boolean, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(1f) }; val kick = remember { Animatable(0f) }
    val en by animateFloatAsState(if (enabled) 1f else 0f, if (m.reduced) tween(110) else spring<Float>(.5f, 420f), label = "hist-en")
    val on = c.onSurface; val off = androidx.compose.ui.graphics.lerp(c.surface, c.onSurface, .3f)
    val dir = if (redo) 1f else -1f
    Box(modifier.size(54.dp).tapDown(enabled, { p ->
        scope.launch(start = CoroutineStart.UNDISPATCHED) { press.animateTo(if (p) .72f else 1f, if (p) spring<Float>(.6f, 1100f) else spring<Float>(.3f, 480f)) }
        if (!m.reduced) scope.launch(start = CoroutineStart.UNDISPATCHED) { kick.animateTo(if (p) 1f else 0f, if (p) spring<Float>(.7f, 900f) else spring<Float>(.3f, 420f)) }
    }, { onTap() }), Alignment.Center) {
        Canvas(Modifier.size(28.dp).graphicsLayer {
            val k = press.value * (.84f + .16f * en); scaleX = k; scaleY = k; rotationZ = dir * 26f * kick.value
        }) {
            val u = size.width / 24f; val col = androidx.compose.ui.graphics.lerp(off, on, en.coerceIn(0f, 1f))
            fun px(v: Float) = (if (redo) 24f - v else v) * u
            fun py(v: Float) = v * u
            val sw = 2.4f * u
            val head = Path().apply { moveTo(px(9.5f), py(4.5f)); lineTo(px(4.5f), py(9.5f)); lineTo(px(9.5f), py(14.5f)) }
            val body = Path().apply {
                moveTo(px(4.5f), py(9.5f)); lineTo(px(15.5f), py(9.5f))
                arcTo(androidx.compose.ui.geometry.Rect(min(px(11f), px(20f)), py(9.5f), max(px(11f), px(20f)), py(18.5f)), -90f, if (redo) -180f else 180f, false)
                lineTo(px(8f), py(18.5f))
            }
            val st = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            body.addPath(head); drawPath(body, col, style = st)
        }
    }
}

@Composable
fun Chip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, on: Boolean = false, height: Dp = 40.dp) {
    val c = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalContentColor provides if (on) c.onPrimary else c.onSurface) {
        MorphSurface(onClick, modifier.height(height), rest = if (on) 20.dp else 12.dp, pressed = 12.dp, scale = .94f, color = if (on) c.primary else c.surfaceContainerHighest) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Ic(icon, size = 20.dp); Text(text, fontSize = 14.sp, fontWeight = FontWeight(600))
            }
        }
    }
}

/** [l] kosong = opsi ikon saja; [desc] = nama untuk pembaca layar. */
data class SegOpt<T>(val v: T, val l: String, val icon: ImageVector? = null, val desc: String? = null)

@Composable
fun <T> Seg(opts: List<SegOpt<T>>, value: T, onSel: (T) -> Unit, modifier: Modifier = Modifier, height: Dp = 48.dp, reselect: Boolean = false) {
    val m = LocalMotion.current; val c = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        opts.forEachIndexed { i, o ->
            val on = o.v == value
            val w by animateFloatAsState(if (on) 1.35f else 1f, m.spatial(2), label = "w")
            val f by animateFloatAsState(if (on) 1f else 0f, m.bounce(1), label = "f")
            val bg by animateColorAsState(if (on) c.primary else c.surfaceContainerHighest, tween(250), label = "bg")
            val fg by animateColorAsState(if (on) c.onPrimary else c.onSurface, tween(250), label = "fg")
            val outer = 24f * (1 - f) + 24f * f; val inner = 12f * (1 - f) + 24f * f
            val shape = RoundedCornerShape(
                topStart = (if (i == 0) outer else inner).dp, topEnd = (if (i == opts.lastIndex) outer else inner).dp,
                bottomEnd = (if (i == opts.lastIndex) outer else inner).dp, bottomStart = (if (i == 0) outer else inner).dp)
            val named = o.desc?.let { d -> Modifier.semantics { contentDescription = d; selected = on } } ?: Modifier
            Box(Modifier.weight(w).height(height).clip(shape).background(bg).combinedClickable(onClick = { if (!on || reselect) { hap.tick(); onSel(o.v) } }).then(named), Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (o.icon != null) Ic(o.icon, tint = fg, size = if (o.l.isEmpty()) 24.dp else 20.dp)
                    if (o.l.isNotEmpty()) Text(o.l, color = fg, fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun DSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val m = LocalMotion.current; val c = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val bg by animateColorAsState(if (on) c.primary else c.surfaceContainerHighest, tween(300), label = "bg")
    val bd by animateColorAsState(if (on) c.primary else c.outline, tween(300), label = "bd")
    val d by animateDpAsState(if (pr) 28.dp else if (on) 24.dp else 16.dp, m.bounce(1), label = "d")
    val x by animateDpAsState(if (on) (if (pr) 22.dp else 26.dp) - 2.dp else 6.dp - 2.dp, m.bounce(2), label = "x")
    val th by animateColorAsState(if (on) c.onPrimary else c.outline, tween(300), label = "th")
    Box(Modifier.size(56.dp, 34.dp).clip(RoundedCornerShape(17.dp)).background(bg).border(2.dp, bd, RoundedCornerShape(17.dp))
        .combinedClickable(src, null, onClick = { hap.click(); onChange(!on) }), Alignment.CenterStart) {
        Box(Modifier.offset(x = x).size(d).clip(RoundedCornerShape(50)).background(th), Alignment.Center) {
            if (on) Icon(Sym.Check, null, Modifier.size(16.dp), c.primary)
        }
    }
}

@Composable
fun DSlider(
    value: Double, min: Double, max: Double, onChange: (Double) -> Unit, modifier: Modifier = Modifier,
    step: Double = 0.0, tall: Boolean = false, enabled: Boolean = true, onEnd: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    var down by remember { mutableStateOf(false) }; var w by remember { mutableFloatStateOf(1f) }
    // nilai lokal selama jari menyentuh: knob langsung mengikuti jari, tidak menunggu model -> recompose
    var local by remember { mutableStateOf<Double?>(null) }
    val onC by rememberUpdatedState(onChange); val onE by rememberUpdatedState(onEnd)
    val hw by animateDpAsState(if (down) 3.dp else (if (tall) 5.dp else 6.dp), tween(140), label = "hw")
    val th by animateDpAsState(if (tall) (if (down) 36.dp else 28.dp) else 16.dp, tween(160), label = "th")
    val track = if (tall) c.surfaceContainerHighest else c.primaryContainer; val fill = c.primary
    val shown = local ?: value
    val p = ((shown - min) / (max - min).coerceAtLeast(1e-9)).toFloat().coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(44.dp).graphicsLayer { alpha = if (enabled) 1f else .5f }.onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(min, max, step, enabled) {
            if (!enabled) return@pointerInput
            fun at(x: Float): Double { var v = min + (x / w).coerceIn(0f, 1f) * (max - min); if (step > 0) v = (v / step).roundToInt() * step; return v.coerceIn(min, max) }
            awaitEachGesture {
                // Slider langsung "mengklaim" gestur begitu geserannya dominan horizontal (ambang setengah slop), jadi scroll vertikal sheet
                // tidak sempat merebut jari dan membuat slider terasa mati. Geseran jelas vertikal tetap dilepas ke sheet.
                val d = awaitFirstDown(requireUnconsumed = false); down = true
                val slop = viewConfiguration.touchSlop
                var claimed = false; var cancelled = false; var lastV = Double.NaN
                fun push(x: Float) { val v = at(x); local = v; if (v != lastV) { lastV = v; onC(v) } }
                while (true) {
                    val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                    if (!ch.pressed) { if (!claimed && !cancelled) push(ch.position.x); break } // tap biasa
                    val dx = ch.position.x - d.position.x; val dy = ch.position.y - d.position.y
                    if (!claimed && !cancelled) {
                        if (kotlin.math.abs(dx) > slop * .5f && kotlin.math.abs(dx) >= kotlin.math.abs(dy) * .8f) claimed = true
                        else if (kotlin.math.abs(dy) > slop * 1.5f && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.5f) cancelled = true
                    }
                    if (cancelled) break
                    if (claimed) { push(ch.position.x); ch.consume() }
                }
                local = null; down = false; if (!cancelled) onE()
            }
        }) {
        val thp = th.toPx(); val top = (size.height - thp) / 2; val r = (if (tall) 12.dp else 8.dp).toPx(); val x = p * size.width; val gap = 6.dp.toPx()
        drawRoundRect(track, Offset(0f, top), Size(size.width, thp), CornerRadius(r))
        val fr = (x - gap).coerceAtLeast(0f)
        if (fr > 0f) drawPath(Path().apply { addRoundRect(RoundRect(0f, top, fr, top + thp, CornerRadius(r), CornerRadius(3.dp.toPx()), CornerRadius(3.dp.toPx()), CornerRadius(r))) }, fill)
        val hwp = hw.toPx(); val ext = if (down) 4.dp.toPx() else 0f
        drawRoundRect(fill, Offset(x - hwp / 2, top - ext), Size(hwp, thp + ext * 2), CornerRadius(3.dp.toPx()))
    }
}

@Composable
fun Loader(modifier: Modifier = Modifier.size(48.dp), color: Color = MaterialTheme.colorScheme.primary) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { val t0 = withFrameNanosSafe(); while (true) { t = ((withFrameNanosSafe() - t0) / 1e9).toFloat() } }
    Canvas(modifier) {
        val n = LOADER_FNS.size; val ph = (t / 1.2f) % n; val i = ph.toInt(); val f = ((ph - i - .25f) / .75f).coerceIn(0f, 1f); val e = f * f * (3 - 2 * f)
        val a = LOADER_FNS[i]; val b = LOADER_FNS[(i + 1) % n]; val path = Path()
        for (k in 0 until 72) { val an = k / 72.0 * PI * 2; val r = a(an) + (b(an) - a(an)) * e; val px = (cos(an) * r).toFloat(); val py = (sin(an) * r).toFloat(); if (k == 0) path.moveTo(px, py) else path.lineTo(px, py) }
        path.close(); val k = size.minDimension / 100f
        translate(size.width / 2, size.height / 2) { rotate((t * 140) % 360, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(path, color) } } }
    }
}
suspend fun withFrameNanosSafe(): Long = androidx.compose.runtime.withFrameNanos { it }

@Composable
fun Wavy(progress: () -> Float, modifier: Modifier = Modifier.fillMaxWidth().height(20.dp), stroke: Dp = 5.dp, amplitude: Dp = 4.dp, wavelength: Dp = 20.dp) {
    val c = MaterialTheme.colorScheme; var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { val t0 = withFrameNanosSafe(); while (true) { t = ((withFrameNanosSafe() - t0) / 1e9).toFloat() } }
    Canvas(modifier) {
        val p = progress().coerceIn(0f, 1f); val w = size.width; val cy = size.height / 2; val sw = stroke.toPx(); val amp = amplitude.toPx(); val wl = wavelength.toPx()
        val endX = (p * w - sw).coerceAtLeast(0f)
        if (p < .995f) drawLine(c.primaryContainer, Offset(min(w - sw, p * w + sw * 1.4f), cy), Offset(w - sw / 2, cy), sw, StrokeCap.Round)
        if (endX > 0f) clipRect(0f, 0f, endX, size.height) {
            val path = Path(); val shift = (t * wl * 2f) % (wl * 2); var x = -wl * 2 + shift; path.moveTo(x, cy)
            while (x < endX + wl * 2) { path.quadraticBezierTo(x + wl / 2, cy - amp, x + wl, cy); path.quadraticBezierTo(x + wl * 1.5f, cy + amp, x + wl * 2, cy); x += wl * 2 }
            drawPath(path, c.primary, style = Stroke(sw, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun ShapeIcon(name: String, color: Color, modifier: Modifier = Modifier.size(24.dp), rotation: Float = 0f) {
    val path = remember(name) { android.graphics.Path().also { SHAPES[name]!!.build(it) }.asComposePath() }
    Canvas(modifier) { val k = size.minDimension / 100f; translate(size.width / 2, size.height / 2) { rotate(rotation, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(path, color) } } } }
}

@Composable fun Cap(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier.padding(start = 4.dp, end = 4.dp, top = 22.dp, bottom = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(700), letterSpacing = .52.sp)

/** List item dalam grup: radius sudut mengikuti posisi (28 / 8). */
@Composable
fun Li(icon: ImageVector, title: String, sub: String?, pos: Int, onTap: (() -> Unit)? = null, trail: @Composable (() -> Unit)? = null, below: @Composable (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    val top = if (pos == 0 || pos == 3) 28.dp else 8.dp; val bot = if (pos == 2 || pos == 3) 28.dp else 8.dp
    val shape = RoundedCornerShape(top, top, bot, bot)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surfaceContainer).then(if (onTap != null) Modifier.combinedClickable(onClick = onTap) else Modifier).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.heightIn(min = 36.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(c.primaryContainer), Alignment.Center) { Ic(icon, tint = c.onPrimaryContainer) }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight(650), fontSize = 16.sp)
                if (sub != null) Text(sub, color = c.onSurfaceVariant, fontSize = 13.sp)
            }
            trail?.invoke()
        }
        below?.invoke()
    }
}
