package app.dinduy.splice

import android.graphics.Paint as APaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private val LaneH = 56.dp
private val RulerH = 26.dp

@Composable
fun Timeline(st: EditorState) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rows = maxOf(3, st.project.lanes)
    val laneHpx = with(density) { LaneH.toPx() }
    val rulerPx = with(density) { RulerH.toPx() }
    var width by remember { mutableIntStateOf(0) }
    fun ppm() = with(density) { st.pxPerSec.dp.toPx() } / 1000f

    Box(
        Modifier.fillMaxWidth().height(RulerH + LaneH * rows).onSizeChanged { width = it.width }
            .pointerInput(Unit) { detectTapGestures { st.selected = null } }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    st.playing = false
                    st.playhead = (st.playhead - (pan.x / ppm()).toLong()).coerceIn(0L, st.project.dur)
                    if (zoom != 1f) st.pxPerSec = (st.pxPerSec * zoom).coerceIn(24f, 480f)
                }
            }
    ) {
        // jalur (lane), bawah = track 0
        for (r in 0 until rows) {
            Box(
                Modifier.offset { IntOffset(0, (rulerPx + r * laneHpx).roundToInt()) }
                    .fillMaxWidth().height(LaneH).padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (r % 2 == 0) cs.surfaceContainerLow else cs.surfaceContainer)
            )
        }
        Ruler(st, width, ::ppm)
        st.project.clips.forEach { c ->
            key(c.id) {
                val w = with(density) { (c.dur * ppm()).toDp() }
                ClipBlock(
                    c, st, laneHpx, ::ppm,
                    Modifier.offset {
                        IntOffset((width / 2f + (c.start - st.playhead) * ppm()).roundToInt(),
                            (rulerPx + (rows - 1 - c.track) * laneHpx).roundToInt())
                    }.width(w).height(LaneH).padding(vertical = 3.dp)
                )
            }
        }
        // playhead
        Box(
            Modifier.align(Alignment.TopCenter).width(4.dp).fillMaxHeight()
                .clip(RoundedCornerShape(2.dp)).background(cs.primary)
        )
    }
}

@Composable
private fun Ruler(st: EditorState, width: Int, ppm: () -> Float) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val paint = remember { APaint(APaint.ANTI_ALIAS_FLAG) }
    val density = LocalDensity.current
    Canvas(Modifier.fillMaxWidth().height(RulerH)) {
        val k = ppm(); paint.color = color.toArgb(); paint.textSize = 10.dp.toPx()
        val step = listOf(100L, 250L, 500L, 1000L, 2000L, 5000L, 10000L, 30000L).firstOrNull { it * k >= 64.dp.toPx() } ?: 60000L
        val left = st.playhead - (width / 2f / k).toLong(); val right = st.playhead + (width / 2f / k).toLong()
        var t = (left / step) * step
        while (t <= right) {
            if (t >= 0) {
                val x = width / 2f + (t - st.playhead) * k
                drawLine(color.copy(alpha = 0.5f), Offset(x, size.height - 8.dp.toPx()), Offset(x, size.height - 2.dp.toPx()), 2.dp.toPx())
                drawIntoCanvas { it.nativeCanvas.drawText(fmt(t), x + 4.dp.toPx(), size.height - 8.dp.toPx(), paint) }
            }
            t += step
        }
    }
}

@Composable
private fun ClipBlock(c: Clip, st: EditorState, laneHpx: Float, ppm: () -> Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val cur by rememberUpdatedState(c)
    val sel = st.selected == c.id

    var drag by remember { mutableStateOf(Offset.Zero) }
    var lifted by remember { mutableStateOf(false) }
    val settle = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val pop = remember { Animatable(0.6f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(0.45f, 380f)) }
    val lift by animateFloatAsState(if (lifted) 1.06f else 1f, spring(0.5f, 500f), label = "lift")
    val corner by animateDpAsState(if (sel) 8.dp else 16.dp, spring(0.55f, 500f), label = "corner")

    val (bg, fg) = when (c.kind) {
        Kind.VIDEO, Kind.IMAGE -> cs.secondaryContainer to cs.onSecondaryContainer
        Kind.TEXT -> cs.tertiaryContainer to cs.onTertiaryContainer
        Kind.SHAPE -> cs.primaryContainer to cs.onPrimaryContainer
    }
    val shape = RoundedCornerShape(corner)

    fun finish() {
        val k = ppm(); val d = drag
        val newTrack = (cur.track - (d.y / laneHpx).roundToInt()).coerceIn(0, st.project.lanes - 1)
        val snapped = st.snap(cur, cur.start + (d.x / k).toLong(), (14 * density.density / k).toLong())
        val ok = st.move(cur.id, snapped, newTrack)
        val residual = if (ok) Offset(d.x - (snapped - cur.start) * k, d.y + (newTrack - cur.track) * laneHpx) else d
        lifted = false; drag = Offset.Zero
        scope.launch { settle.snapTo(residual); settle.animateTo(Offset.Zero, spring(0.5f, 380f)) }
    }

    Box(
        modifier.zIndex(if (lifted || settle.value != Offset.Zero) 2f else if (sel) 1f else 0f)
            .graphicsLayer {
                translationX = drag.x + settle.value.x; translationY = drag.y + settle.value.y
                scaleX = pop.value * lift; scaleY = pop.value * lift
            }
            .clip(shape).background(bg)
            .then(if (sel) Modifier.border(3.dp, cs.primary, shape) else Modifier)
            .pointerInput(c.id) {
                detectTapGestures { o ->
                    val hit = cur.keys.firstOrNull { abs(o.x - it.t * ppm()) < 18.dp.toPx() }
                    if (hit != null && st.selected == cur.id) { st.playing = false; st.playhead = cur.start + hit.t }
                    else st.selected = cur.id
                }
            }
            .pointerInput(c.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { lifted = true; st.selected = cur.id; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDrag = { ch, d -> ch.consume(); drag += d },
                    onDragEnd = { finish() }, onDragCancel = { finish() }
                )
            }
    ) {
        if (c.kind == Kind.VIDEO || c.kind == Kind.IMAGE) FilmStrip(c, ppm) else {
            Text(
                if (c.kind == Kind.TEXT) c.text.replace("\n", " ") else listOf("Kotak", "Lingkaran", "Segitiga")[c.shape],
                color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 26.dp)
            )
        }
        if (c.keys.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
            val k = ppm(); val r = 6.dp.toPx()
            c.keys.forEach { key ->
                val x = key.t * k; val y = size.height / 2
                drawPath(Path().apply { moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close() }, cs.tertiary)
            }
        }
        if (c.intro != Intro.NONE) Text(c.intro.label, color = fg, style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 3.dp))
        if (sel) {
            Handle(Alignment.CenterStart, st, c.id, true, ppm)
            Handle(Alignment.CenterEnd, st, c.id, false, ppm)
        }
    }
}

@Composable
private fun BoxScope.Handle(a: Alignment, st: EditorState, id: String, left: Boolean, ppm: () -> Float) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.align(a).width(22.dp).fillMaxHeight().background(cs.primary)
            .pointerInput(id, left) {
                detectHorizontalDragGestures(onDragStart = { st.checkpoint() }) { ch, dx ->
                    ch.consume(); st.trim(id, left, (dx / ppm()).toLong())
                }
            },
        contentAlignment = Alignment.Center
    ) { Box(Modifier.width(4.dp).height(20.dp).clip(RoundedCornerShape(2.dp)).background(cs.onPrimary)) }
}

@Composable
private fun FilmStrip(c: Clip, ppm: () -> Float) {
    val step = 1500L
    var thumbs by remember(c.src, c.inMs, c.dur) { mutableStateOf<List<android.graphics.Bitmap>>(emptyList()) }
    LaunchedEffect(c.src, c.inMs, c.dur) { thumbs = withContext(Dispatchers.IO) { Media.strip(c, step) } }
    Canvas(Modifier.fillMaxSize()) {
        val w = if (c.kind == Kind.IMAGE) 90.dp.toPx() else step * ppm()
        thumbs.forEachIndexed { i, b ->
            val x = i * w
            if (x < size.width) {
                val aspect = w / size.height; val sh = b.height; val sw = (sh * aspect).toInt().coerceAtMost(b.width)
                drawImage(b.asImageBitmap(),
                    srcOffset = androidx.compose.ui.unit.IntOffset((b.width - sw) / 2, 0), srcSize = IntSize(sw, sh),
                    dstOffset = IntOffset(x.toInt(), 0), dstSize = IntSize(w.toInt() + 1, size.height.toInt()))
            }
        }
        if (c.kind == Kind.IMAGE && thumbs.isNotEmpty()) {
            val b = thumbs[0]; var x = w
            while (x < size.width) {
                val sw = (b.height * (w / size.height)).toInt().coerceAtMost(b.width)
                drawImage(b.asImageBitmap(), srcOffset = IntOffset((b.width - sw) / 2, 0), srcSize = IntSize(sw, b.height),
                    dstOffset = IntOffset(x.toInt(), 0), dstSize = IntSize(w.toInt() + 1, size.height.toInt())); x += w
            }
        }
    }
}
