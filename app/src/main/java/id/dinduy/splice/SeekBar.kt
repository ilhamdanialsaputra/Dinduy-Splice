package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.abs
import kotlinx.coroutines.launch
import kotlin.math.min

private const val PAD_DP = 10f

/** Batas babak (fraksi 0..1). Key yang lebih rapat dari [minF] dilewati, supaya rekaman gerak (ribuan key) tidak jadi sisir. */
private fun chapterBounds(times: List<Double>, dur: Double, minF: Float): FloatArray {
    val out = ArrayList<Float>()
    out.add(0f)
    for (k in times) {
        val f = (k / dur).toFloat()
        if (f - out.last() >= minF && 1f - f >= minF) out.add(f)
    }
    out.add(1f)
    return out.toFloatArray()
}

private fun chapterAt(b: FloatArray, f: Float): Int {
    var i = 0
    while (i < b.size - 2 && f >= b[i + 1] - 1e-4f) i++
    return i
}

/**
 * Seekbar sheet. Ada klip terpilih: seluruh panjang slider = SATU klip itu, dibagi babak di tiap keyframe.
 * Tanpa klip terpilih: seluruh proyek, satu babak.
 * Diam: garis tipis polos. Dipegang: celah antar babak membuka merambat dari jari, babak aktif menggemuk,
 * gagang bulat "menetes" ke atas jadi kapsul waktu (di atas jempol, jadi terbaca). Magnet + haptik di tiap keyframe.
 */
@Composable
internal fun SeekBar(ed: EditorState, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val density = LocalDensity.current
    val clip = (ed.sel as? ClipSel)?.let { ed.clipOf(it.id) }
    val start = clip?.start ?: 0.0
    val dur = (clip?.dur ?: ed.project.dur()).coerceAtLeast(1e-3)
    var box by remember { mutableStateOf(IntSize.Zero) }
    val track = (box.width - 2 * PAD_DP * density.density).coerceAtLeast(1f)
    val bounds = remember(clip?.kf, dur, track) {
        chapterBounds(if (clip != null) kfTimesVisible(clip) else emptyList(), dur, min(.5f, 8f * density.density / track))
    }
    fun frac() = (((if (clip != null) ed.tc - start else ed.t) / dur).toFloat()).coerceIn(0f, 1f)

    val curStart by rememberUpdatedState(start)
    val curDur by rememberUpdatedState(dur)
    val curBounds by rememberUpdatedState(bounds)
    val isClip by rememberUpdatedState(clip != null)

    var down by remember { mutableStateOf(false) }
    var snapped by remember { mutableStateOf(false) }
    val press = remember { Animatable(0f) }     // tebal trek + bentuk gagang (pegas, boleh membal)
    val reveal = remember { Animatable(0f) }    // rambatan celah dari posisi jari
    val winL = remember { Animatable(0f) }      // jendela "gemuk": dua tepi beda kekakuan = gerak cair antar babak
    val winR = remember { Animatable(0f) }
    val dia by animateFloatAsState(if (snapped) 1f else 0f, if (m.reduced) tween(60) else spring(.55f, 700f), label = "sk-dia")
    val seg by remember(bounds, start, dur) { derivedStateOf { chapterAt(bounds, frac()) } }

    LaunchedEffect(down) {
        press.animateTo(if (down) 1f else 0f, if (m.reduced) tween(100) else spring(if (down) .55f else .8f, if (down) 380f else 500f))
    }
    LaunchedEffect(down) { reveal.animateTo(if (down) 1f else 0f, tween(if (m.reduced) 80 else if (down) 520 else 240)) }
    var winLive by remember { mutableStateOf(false) }
    LaunchedEffect(down, seg, bounds) {
        if (!down) { winLive = false; return@LaunchedEffect }
        val l = bounds[seg.coerceAtMost(bounds.size - 2)]; val r = bounds[(seg + 1).coerceAtMost(bounds.size - 1)]
        if (!winLive) { val f = frac(); winL.snapTo(f); winR.snapTo(f); winLive = true }   // tumbuh dari jari
        val forward = l >= winL.value
        kotlinx.coroutines.coroutineScope {
            val sc = this
            sc.launchAnim(winL, l, if (m.reduced) 4000f else if (forward) 220f else 600f)
            sc.launchAnim(winR, r, if (m.reduced) 4000f else if (forward) 600f else 220f)
        }
    }

    val rest = cs.onSurface.copy(alpha = .2f); val fill = cs.onSurface.copy(alpha = .55f)
    val hot = cs.primary; val handle = cs.onSurface; val onHandle = cs.surface
    Box(modifier.fillMaxSize().onSizeChanged { box = it }) {
        Canvas(Modifier.fillMaxSize().pointerInput(ed) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false); d.consume()
                if (ed.playing) ed.pause()
                down = true; hap.click()
                val pad = PAD_DP.dp.toPx()
                var lastSeg = -1; var lastSnap = -1
                fun at(x: Float) {
                    val w = (size.width - 2 * pad).coerceAtLeast(1f)
                    var f = ((x - pad) / w).coerceIn(0f, 1f)
                    val b = curBounds
                    var hit = -1
                    for (i in b.indices) {
                        // jangkauan magnet tidak boleh lebih dari sepertiga babak tetangga
                        val room = min(if (i > 0) b[i] - b[i - 1] else 1f, if (i < b.size - 1) b[i + 1] - b[i] else 1f)
                        if (isClip && b.size > 2 && abs(f - b[i]) <= min(6.dp.toPx() / w, room / 3f)) { hit = i; break }
                    }
                    if (hit >= 0) f = b[hit]
                    val s = chapterAt(b, f)
                    if (hit >= 0 && hit != lastSnap) hap.snap() else if (hit < 0 && lastSeg >= 0 && s != lastSeg) hap.tick()
                    lastSnap = hit; lastSeg = s; snapped = hit >= 0
                    if (isClip) ed.seekC(curStart + min(f * curDur, curDur - .001)) else ed.seekTo(f * curDur)
                }
                try {
                    at(d.position.x)
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!ch.pressed) break
                        at(ch.position.x); ch.consume()
                    }
                } finally { down = false; snapped = false }
            }
        }) {
            val pad = PAD_DP.dp.toPx(); val cy = size.height / 2f; val w = size.width - 2 * pad
            val g = press.value; val gc = g.coerceIn(0f, 1f); val rv = reveal.value
            val f = frac(); val x = pad + f * w
            val last = bounds.size - 2
            for (i in 0..last) {
                val a = bounds[i]; val z = bounds[i + 1]
                // celah hanya di batas dalam; tiap batas membuka saat gelombang dari jari sampai di situ
                fun gap(at: Float): Float { val dl = abs(at - f) * .55f; return 1.75.dp.toPx() * sstep(dl, dl + .45f, rv) }
                val x0 = pad + a * w + if (i > 0) gap(a) else 0f
                val x1 = pad + z * w - if (i < last) gap(z) else 0f
                if (x1 - x0 < .5f) continue
                val lift = if (winLive && last > 0) ((min(z, winR.value) - maxOf(a, winL.value)) / (z - a)).coerceIn(0f, 1f) else 0f
                val h = (3.dp.toPx() + 4.dp.toPx() * g + 6.dp.toPx() * lift * g).coerceAtLeast(2.dp.toPx())
                val r = CornerRadius(min(h, x1 - x0) / 2f)
                drawRoundRect(rest, Offset(x0, cy - h / 2), Size(x1 - x0, h), r)
                val fx = min(x, x1)
                if (fx - x0 > .5f) {
                    val col = androidx.compose.ui.graphics.lerp(fill, hot, gc)
                    drawRoundRect(col, Offset(x0, cy - h / 2), Size(fx - x0, h), CornerRadius(min(h, fx - x0) / 2f))
                }
            }
            drawCircle(handle, (8f - 3f * gc).dp.toPx(), Offset(x, cy))
        }

        val popped by remember { derivedStateOf { down || press.value > .01f } }
        if (popped && box.width > 0) Popup(alignment = Alignment.BottomStart, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
            val tm = rememberTextMeasurer()
            val extra = 48.dp
            Canvas(Modifier.size(with(density) { box.width.toDp() }, with(density) { box.height.toDp() } + extra)) {
                val g = press.value; val gc = g.coerceIn(0f, 1f)
                val cy = size.height - box.height / 2f
                val x = PAD_DP.dp.toPx() + frac() * (size.width - 2 * PAD_DP.dp.toPx())
                val txt = tm.measure(fmt(if (clip != null) ed.tc - start else ed.t),
                    TextStyle(color = onHandle, fontSize = 13.sp, fontWeight = FontWeight(750), fontFeatureSettings = "tnum"))
                val slot = 12.dp.toPx() * dia.coerceAtLeast(0f)
                val d0 = 16.dp.toPx()
                val cw = (d0 + (txt.size.width + 22.dp.toPx() + slot - d0) * g).coerceAtLeast(d0)
                val ch = (d0 + (28.dp.toPx() - d0) * g).coerceAtLeast(d0)
                val capX = x.coerceIn(cw / 2, maxOf(cw / 2, size.width - cw / 2))
                val capY = cy - 34.dp.toPx() * g
                // leher cairan: menipis selagi kapsul naik, lalu putus
                val neck = 1f - sstep(.35f, .85f, gc)
                if (neck > .02f && gc > .02f) {
                    val rb = 5.dp.toPx() * neck; val rt = 8.dp.toPx() * neck; val my = (cy + capY) / 2f
                    drawPath(Path().apply {
                        moveTo(capX - rt, capY)
                        quadraticBezierTo(x - rb * .25f, my, x - rb, cy)
                        lineTo(x + rb, cy)
                        quadraticBezierTo(x + rb * .25f, my, capX + rt, capY)
                        close()
                    }, handle)
                }
                drawRoundRect(handle, Offset(capX - cw / 2, capY - ch / 2), Size(cw, ch), CornerRadius(ch / 2))
                val a = sstep(.45f, .95f, gc)
                if (a > .01f) {
                    val tx = capX - (txt.size.width + slot) / 2f
                    if (dia > .05f) {
                        val r = 4.dp.toPx() * dia; val dx = tx + slot / 2f - 1.dp.toPx()
                        drawPath(Path().apply { moveTo(dx, capY - r); lineTo(dx + r, capY); lineTo(dx, capY + r); lineTo(dx - r, capY); close() }, onHandle, alpha = a)
                    }
                    drawText(txt, topLeft = Offset(tx + slot, capY - txt.size.height / 2f + 6.dp.toPx() * (1f - a)), alpha = a)
                }
            }
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchAnim(a: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, to: Float, stiffness: Float) {
    launch { a.animateTo(to, spring(.78f, stiffness)) }
}
