package id.dinduy.splice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
 * gagang jadi batang tegak dan "meneteskan" gelembung waktu ke atas jempol. Magnet + haptik di tiap keyframe;
 * dilepas tepat di keyframe, gagang mekar jadi kapsul berlian.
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
    val press = remember { Animatable(0f) }     // tebal trek + bentuk gagang (pegas, boleh membal)
    val reveal = remember { Animatable(0f) }    // rambatan celah dari posisi jari
    val winL = remember { Animatable(0f) }      // jendela "gemuk": dua tepi beda kekakuan = gerak cair antar babak
    val winR = remember { Animatable(0f) }
    // playhead benar-benar di keyframe (bukan sekadar ujung klip)
    val atKey by remember(clip?.kf, start, dur) { derivedStateOf {
        val c = clip ?: return@derivedStateOf false
        val local = ed.tc - start; val tol = maxOf(.5 / KfTol.fps.coerceAtLeast(1), .005)
        kfTimesBetween(c, maxOf(local - tol, -.0015), min(local + tol, dur + .0015)).isNotEmpty()
    } }
    val dia by animateFloatAsState(if (atKey) 1f else 0f, if (m.reduced) tween(60) else spring(.5f, 700f), label = "sk-dia")
    // kapsul keyframe di gagang: baru muncul SETELAH dilepas (menunggu gelembung waktu menyatu dulu)
    val kcap = remember { Animatable(0f) }
    val ring = remember { Animatable(1f) }
    val showKey = atKey && !down && !ed.playing
    LaunchedEffect(showKey) {
        if (!showKey) { kcap.animateTo(0f, spring(.8f, 800f)); return@LaunchedEffect }
        kotlinx.coroutines.delay(if (m.reduced) 0L else 220L)
        launch { kcap.animateTo(1f, if (m.reduced) tween(100) else spring(.42f, 420f)) }
        if (!m.reduced) { ring.snapTo(0f); ring.animateTo(1f, tween(520)) }
    }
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
    val hot = cs.primary; val handle = cs.onSurface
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
                    lastSnap = hit; lastSeg = s
                    if (isClip) ed.seekC(curStart + min(f * curDur, curDur - .001)) else ed.seekTo(f * curDur)
                }
                try {
                    at(d.position.x)
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!ch.pressed) break
                        at(ch.position.x); ch.consume()
                    }
                } finally { down = false }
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
                val hg = 7.dp.toPx() * gc   // ruang di kiri-kanan gagang
                val rs = if (gc > .01f) maxOf(x0, x + hg) else x0
                if (x1 - rs > .5f) drawRoundRect(rest, Offset(rs, cy - h / 2), Size(x1 - rs, h), CornerRadius(min(h, x1 - rs) / 2f))
                val fx = min(x - hg, x1)
                if (fx - x0 > .5f) drawRoundRect(androidx.compose.ui.graphics.lerp(fill, hot, gc), Offset(x0, cy - h / 2), Size(fx - x0, h), CornerRadius(min(h, fx - x0) / 2f))
            }
            // gagang: bulat (diam) -> batang tegak (dipegang) -> kapsul berlian (berhenti di keyframe)
            val k = kcap.value.coerceAtLeast(0f); val kc = k.coerceAtMost(1f)
            fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
            val tw = mix(mix(16f, 36f, k), 5f, gc).dp.toPx(); val th = mix(mix(16f, 22f, k), 30f, g.coerceAtLeast(0f)).dp.toPx()
            val col = androidx.compose.ui.graphics.lerp(handle, hot, maxOf(gc, kc))
            val rg = ring.value
            if (rg < 1f && kc > 0f) {
                val e = 9.dp.toPx() * rg
                drawRoundRect(hot, Offset(x - tw / 2 - e, cy - th / 2 - e), Size(tw + 2 * e, th + 2 * e), CornerRadius(th / 2 + e),
                    alpha = (1f - rg) * .7f, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx() * (1f - rg) + 1f))
            }
            drawRoundRect(col, Offset(x - tw / 2, cy - th / 2), Size(tw, th), CornerRadius(min(tw, th) / 2))
            val dr = 5.dp.toPx() * k * (1f - gc)
            if (dr > .5f) drawPath(diamond(x, cy, dr), cs.onPrimary)
        }

        val popped by remember { derivedStateOf { down || press.value > .01f } }
        if (popped && box.width > 0) Popup(alignment = Alignment.BottomStart, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
            val tm = rememberTextMeasurer()
            val style = TextStyle(color = cs.onPrimary, fontFamily = UiFont, fontSize = 21.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum")
            val label by remember(start, clip != null) { derivedStateOf {
                val sec = (if (clip != null) ed.tc - start else ed.t).coerceAtLeast(0.0).toInt()
                "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
            } }
            // bayangan posisi yang tertinggal (pegas): selisihnya = kecepatan jari -> gelembung miring & melar
            val follow = remember { Animatable(frac()) }
            LaunchedEffect(Unit) { snapshotFlow { frac() }.collectLatest { follow.animateTo(it, spring(.45f, 320f)) } }
            val g = press.value; val gc = g.coerceIn(0f, 1f)
            val textW = with(density) { tm.measure(label, style).size.width.toDp() }
            val wide by animateFloatAsState(maxOf(66f, textW.value + 34f) + 16f * dia.coerceIn(0f, 1f), spring(.55f, 600f), label = "sk-w")
            val cw = (16f + (wide - 16f) * g).coerceAtLeast(16f).dp
            val ch = (16f + 28f * g).coerceAtLeast(16f).dp
            val boxW = with(density) { box.width.toDp() }; val boxH = with(density) { box.height.toDp() }
            val colr = androidx.compose.ui.graphics.lerp(handle, hot, gc)
            val lag = if (m.reduced) 0f else (frac() - follow.value) * track / density.density   // dp
            val trackX = PAD_DP * density.density + frac() * track
            val cwPx = with(density) { cw.toPx() }; val chPx = with(density) { ch.toPx() }
            val capX = trackX.coerceIn(cwPx / 2, maxOf(cwPx / 2, box.width - cwPx / 2))
            Box(Modifier.size(boxW, boxH + 84.dp)) {
                val cyIn = with(density) { 84.dp.toPx() } + box.height / 2f
                val capY = cyIn - with(density) { 52.dp.toPx() } * g
                Canvas(Modifier.fillMaxSize()) {
                    // leher cairan antara batang dan gelembung: menipis lalu putus
                    val neck = 1f - sstep(.3f, .8f, gc)
                    if (neck > .02f && gc > .02f) {
                        val rb = 4.dp.toPx() * neck; val rt = 11.dp.toPx() * neck; val my = (cyIn + capY) / 2f
                        drawPath(Path().apply {
                            moveTo(capX - rt, capY); quadraticBezierTo(trackX - rb * .2f, my, trackX - rb, cyIn)
                            lineTo(trackX + rb, cyIn); quadraticBezierTo(trackX + rb * .2f, my, capX + rt, capY); close()
                        }, colr)
                    }
                }
                val stretch = 1f + min(.22f, abs(lag) / 130f)
                Box(Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((capX - cwPx / 2).toInt(), (capY - chPx / 2).toInt()) }
                    .size(cw, ch)
                    .graphicsLayer {
                        rotationZ = (-lag * .55f).coerceIn(-16f, 16f); scaleX = stretch; scaleY = 1f / stretch
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
                        alpha = sstep(0f, .12f, gc)
                    }
                    .background(colr, androidx.compose.foundation.shape.CircleShape), Alignment.Center) {
                    Row(Modifier.wrapContentSize(unbounded = true).graphicsLayer {
                        val a = sstep(.4f, .95f, gc); alpha = a; scaleX = .6f + .4f * a; scaleY = scaleX
                    }, verticalAlignment = Alignment.CenterVertically) {
                        val d = dia.coerceAtLeast(0f)
                        if (d > .05f) Canvas(Modifier.width((16f * d).dp).height(12.dp)) {
                            drawPath(diamond(size.width / 2 - 2.dp.toPx(), size.height / 2, 5.dp.toPx() * d), cs.onPrimary)
                        }
                        // tiap digit menggulir sendiri, searah gerak jari
                        label.forEachIndexed { i, c ->
                            key(label.length - i) {
                                AnimatedContent(c, transitionSpec = {
                                    val dir = if (lag >= 0f) 1 else -1
                                    (slideInVertically(spring(.6f, 700f)) { it * dir } + fadeIn(tween(90))) togetherWith
                                        (slideOutVertically(spring(.9f, 700f)) { -it * dir } + fadeOut(tween(90)))
                                }, label = "sk-d") { v -> BasicText(v.toString(), style = style) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun diamond(x: Float, y: Float, r: Float) = Path().apply { moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close() }

private fun kotlinx.coroutines.CoroutineScope.launchAnim(a: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, to: Float, stiffness: Float) {
    launch { a.animateTo(to, spring(.78f, stiffness)) }
}
