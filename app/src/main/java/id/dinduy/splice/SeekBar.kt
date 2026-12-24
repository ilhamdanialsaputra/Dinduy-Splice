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

/** Peta linier per babak: posisi [v] pada titik-titik [a] dipindah ke titik-titik [b]. Waktu -> layar, atau sebaliknya. */
private fun warp(v: Float, a: FloatArray, b: FloatArray): Float {
    var i = 0
    while (i < a.size - 2 && v >= a[i + 1]) i++
    val d = a[i + 1] - a[i]
    return if (d <= 1e-6f) b[i] else b[i] + (v - a[i]) / d * (b[i + 1] - b[i])
}

private const val ZOOM_W = .55f      // lebar babak saat mekar
private const val ZOOM_BELOW = .35f  // babak yang sudah selebar ini tidak perlu di-zoom

/** Posisi layar tiap batas saat babak [c] mekar mulai dari [left]; babak lain memadat di kiri-kanannya. */
private fun zoomLayout(b: FloatArray, c: Int, left: Float): FloatArray {
    val a = b[c]; val z = b[c + 1]
    return FloatArray(b.size) { i ->
        if (i <= c) (if (a > 0f) b[i] / a * left else 0f)
        else left + ZOOM_W + (if (z < 1f) (b[i] - z) / (1f - z) * (1f - left - ZOOM_W) else 0f)
    }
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
 * melambat / ditahan di babak sempit, babak itu mekar (zoom) berporos di jari;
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
        chapterBounds(if (clip != null) kfTimesVisible(clip) else emptyList(), dur, min(.5f, 3f * density.density / track))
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
    // zoom babak: zoomTo = tata letak tujuan (null = normal), morph menganimasikan dari -> ke
    var zoomSeg by remember { mutableStateOf(-1) }
    var zoomTo by remember { mutableStateOf<FloatArray?>(null) }
    var from by remember { mutableStateOf(bounds) }
    var to by remember { mutableStateOf(bounds) }
    val morph = remember { Animatable(1f) }
    fun layoutNow(): FloatArray {
        val a = from; val z = to
        if (a.size != bounds.size || z.size != bounds.size) return bounds
        val p = morph.value
        return FloatArray(bounds.size) { a[it] + (z[it] - a[it]) * p }
    }
    LaunchedEffect(zoomTo, bounds) {
        val dest = zoomTo?.takeIf { it.size == bounds.size } ?: bounds
        val cur = layoutNow()
        from = if (cur.size == dest.size) cur else dest; to = dest
        morph.snapTo(0f); morph.animateTo(1f, if (m.reduced) tween(100) else spring(.82f, 340f))
    }
    val seg by remember(bounds, start, dur) { derivedStateOf {
        val f = frac(); val zs = zoomSeg
        if (zs >= 0 && zs < bounds.size - 1 && f >= bounds[zs] - 1e-4f && f <= bounds[zs + 1] + 1e-4f) zs else chapterAt(bounds, f)
    } }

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
                val w = (size.width - 2 * pad).coerceAtLeast(1f)
                fun norm(px: Float) = ((px - pad) / w).coerceIn(0f, 1f)
                var goal = curBounds; var zc = -1
                // jangkar jari -> layar: tiap tata letak berubah dipasang ulang, jadi waktu tidak pernah loncat
                var x0 = norm(d.position.x); var t0 = x0
                var cur = x0; var lastSeg = -1; var lastSnap = -1
                var lastPx = d.position.x; var lastT = android.os.SystemClock.uptimeMillis(); var speed = 0f
                var dwellPx = lastPx; var dwellT = lastT; var switchT = 0L
                fun toScreen(x: Float) =
                    if (x <= x0) (if (x0 <= 1e-4f) t0 else t0 * x / x0)
                    else (if (x0 >= .9999f) t0 else t0 + (1f - t0) * (x - x0) / (1f - x0))
                fun emit(v: Float) {
                    val b = curBounds
                    if (goal.size != b.size) { goal = b; zc = -1 }
                    var f = warp(v, goal, b)
                    var hit = -1
                    for (i in b.indices) {
                        // magnet diukur di layar, maksimal sepertiga babak tetangga
                        val room = min(if (i > 0) goal[i] - goal[i - 1] else 1f, if (i < b.size - 1) goal[i + 1] - goal[i] else 1f)
                        if (isClip && b.size > 2 && abs(v - goal[i]) <= min(6.dp.toPx() / w, room / 3f)) { hit = i; break }
                    }
                    if (hit >= 0) f = b[hit]
                    val s = chapterAt(b, f)
                    if (hit >= 0 && hit != lastSnap) hap.snap() else if (hit < 0 && lastSeg >= 0 && s != lastSeg) hap.tick()
                    lastSnap = hit; lastSeg = s; cur = f
                    if (isClip) ed.seekC(curStart + min(f * curDur, curDur - .001)) else ed.seekTo(f * curDur)
                }
                fun zoom(c: Int, x: Float) {
                    val b = curBounds
                    if (c >= 0) {
                        val a = b[c]; val z = b[c + 1]
                        val p = ((cur - a) / (z - a)).coerceIn(0f, 1f)
                        // berporos di jari; hanya di tepi slider gagang terpaksa bergeser sedikit
                        val lo = if (a > 0f) min(a, .06f) else 0f
                        val hi = 1f - ZOOM_W - (if (z < 1f) min(1f - z, .06f) else 0f)
                        val left = if (a <= 0f) 0f else if (z >= 1f) 1f - ZOOM_W else (warp(cur, b, goal) - p * ZOOM_W).coerceIn(lo, maxOf(lo, hi))
                        goal = zoomLayout(b, c, left); t0 = left + p * ZOOM_W; zoomTo = goal
                    } else { goal = b; t0 = cur; zoomTo = null }
                    x0 = x; zc = c; zoomSeg = c
                }
                fun narrow(c: Int) = if (curBounds[c + 1] - curBounds[c] < ZOOM_BELOW) c else -1
                try {
                    emit(x0)
                    var px = d.position.x
                    while (true) {
                        // batas waktu: jari yang diam tidak mengirim event, tetapi "nahan" tetap harus terdeteksi
                        val ev = withTimeoutOrNull(50L) { awaitPointerEvent() }
                        val now = android.os.SystemClock.uptimeMillis()
                        if (ev != null) {
                            val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                            if (!ch.pressed) break
                            px = ch.position.x; ch.consume()
                            val moved = abs(px - lastPx)
                            speed = speed * .6f + (moved / 1.dp.toPx()) / (now - lastT).coerceAtLeast(8L) * 1000f * .4f
                            lastPx = px; lastT = now
                            val x = norm(px); val v = toScreen(x)
                            emit(v)
                            val margin = 10.dp.toPx() / w
                            if (zc >= 0 && (v < goal[zc] - margin || v > goal[zc + 1] + margin)) {
                                // keluar babak: cepat = kembali normal, pelan = zoom pindah ke babak sebelah
                                if (speed > 220f) zoom(-1, x)
                                else if (now - switchT > 180L) { zoom(narrow(chapterAt(curBounds, cur)), x); switchT = now }
                            } else if (zc < 0 && speed > 220f) {
                                // geser cepat: selisih gagang vs jari dikikis halus
                                t0 = x + (v - x) * kotlin.math.exp(-moved / 40.dp.toPx()); x0 = x
                            }
                        }
                        val b = curBounds
                        if (abs(px - dwellPx) > 8.dp.toPx()) { dwellPx = px; dwellT = now }
                        else if (now - dwellT >= 250L && isClip && b.size > 2 && goal.size == b.size &&
                            (zc < 0 || cur < b[zc] - 1e-4f || cur > b[zc + 1] + 1e-4f)) {
                            var c = chapterAt(b, cur)
                            // tepat di keyframe: pilih tetangga yang paling sempit
                            if (c > 0 && abs(cur - b[c]) < 1e-4f && b[c] - b[c - 1] < b[c + 1] - b[c]) c--
                            if (narrow(c) >= 0) { zoom(c, norm(px)); hap.click() }
                        }
                    }
                } finally { down = false; zoomTo = null; zoomSeg = -1 }
            }
        }) {
            val pad = PAD_DP.dp.toPx(); val cy = size.height / 2f; val w = size.width - 2 * pad
            val g = press.value; val gc = g.coerceIn(0f, 1f); val rv = reveal.value
            val f = frac(); val pos = layoutNow(); val uf = warp(f, bounds, pos); val x = pad + uf * w
            val last = bounds.size - 2
            for (i in 0..last) {
                val a = bounds[i]; val z = bounds[i + 1]
                // celah hanya di batas dalam; tiap batas membuka saat gelombang dari jari sampai di situ
                fun gap(j: Int): Float {
                    val dl = abs(pos[j] - uf) * .55f
                    val room = min(pos[j] - pos[j - 1], pos[j + 1] - pos[j]) * w
                    return min(1.75.dp.toPx(), room.coerceAtLeast(0f) * .25f) * sstep(dl, dl + .45f, rv)
                }
                val x0 = pad + pos[i] * w + if (i > 0) gap(i) else 0f
                val x1 = pad + pos[i + 1] * w - if (i < last) gap(i + 1) else 0f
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
                val t = (if (clip != null) ed.tc - start else ed.t).coerceAtLeast(0.0)
                val sec = t.toInt()
                "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}" + if (zoomSeg >= 0) ",${(t * 10).toInt() % 10}" else ""
            } }
            // bandul: disimulasikan tiap frame, jadi momentumnya tidak pernah direset saat jari bergerak
            var tilt by remember { mutableFloatStateOf(0f) }    // derajat, negatif = puncak tertinggal ke kiri
            var jelly by remember { mutableFloatStateOf(0f) }   // melar (+) / gepeng (-)
            LaunchedEffect(Unit) {
                if (m.reduced) return@LaunchedEffect
                fun anchor() = warp(frac(), bounds, layoutNow()) * track / density.density   // dp
                var last = 0L; var px = anchor(); var v = 0f; var spin = 0f; var wob = 0f
                while (true) withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.032f)
                    last = now
                    if (dt > 0f) {
                        val x = anchor()
                        v += ((x - px) / dt - v) * min(1f, dt * 18f); px = x   // kecepatan jari, dihaluskan
                        // tanh = batas lunak: makin kencang makin miring, tanpa mentok mendadak
                        val lean = -26f * kotlin.math.tanh(v / 420f)
                        spin += (170f * (lean - tilt) - 8.5f * spin) * dt; tilt += spin * dt      // kurang teredam: berayun lalu tenang
                        val squash = .2f * kotlin.math.tanh(abs(v) / 800f)
                        wob += (480f * (squash - jelly) - 14f * wob) * dt; jelly += wob * dt   // jeli saat berhenti mendadak
                    }
                }
            }
            val g = press.value; val gc = g.coerceIn(0f, 1f)
            val textW = with(density) { tm.measure(label, style).size.width.toDp() }
            val wide by animateFloatAsState(maxOf(66f, textW.value + 34f) + 16f * dia.coerceIn(0f, 1f), spring(.55f, 600f), label = "sk-w")
            val cw = (16f + (wide - 16f) * g).coerceAtLeast(16f).dp
            val ch = (16f + 28f * g).coerceAtLeast(16f).dp
            val boxW = with(density) { box.width.toDp() }; val boxH = with(density) { box.height.toDp() }
            val colr = androidx.compose.ui.graphics.lerp(handle, hot, gc)
            val trackX = PAD_DP * density.density + warp(frac(), bounds, layoutNow()) * track
            val cwPx = with(density) { cw.toPx() }; val chPx = with(density) { ch.toPx() }
            // berayun dalam busur dengan poros di gagang, bukan cuma berputar di tempat
            val arm = with(density) { 52.dp.toPx() } * g
            val rad = tilt * (Math.PI.toFloat() / 180f)
            val capX = (trackX + kotlin.math.sin(rad) * arm).coerceIn(cwPx / 2, maxOf(cwPx / 2, box.width - cwPx / 2))
            Box(Modifier.size(boxW, boxH + 84.dp)) {
                val cyIn = with(density) { 84.dp.toPx() } + box.height / 2f
                val capY = cyIn - kotlin.math.cos(rad) * arm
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
                val stretch = (1f + jelly).coerceIn(.85f, 1.3f)
                Box(Modifier
                    .offset { androidx.compose.ui.unit.IntOffset((capX - cwPx / 2).toInt(), (capY - chPx / 2).toInt()) }
                    .size(cw, ch)
                    .graphicsLayer {
                        rotationZ = tilt * .8f; scaleX = stretch; scaleY = 1f / stretch
                        alpha = sstep(0f, .12f, gc)
                    }
                    .background(colr, androidx.compose.foundation.shape.CircleShape), Alignment.Center) {
                    Row(Modifier.wrapContentSize(unbounded = true).graphicsLayer {
                        val a = sstep(.4f, .95f, gc); alpha = a; scaleX = .6f + .4f * a; scaleY = scaleX
                        rotationZ = -tilt * .35f   // angka sedikit melawan miring supaya tetap enak dibaca
                    }, verticalAlignment = Alignment.CenterVertically) {
                        val d = dia.coerceAtLeast(0f)
                        if (d > .05f) Canvas(Modifier.width((16f * d).dp).height(12.dp)) {
                            drawPath(diamond(size.width / 2 - 2.dp.toPx(), size.height / 2, 5.dp.toPx() * d), cs.onPrimary)
                        }
                        // tiap digit menggulir sendiri, searah gerak jari
                        label.forEachIndexed { i, c ->
                            key(i) {
                                AnimatedContent(c, transitionSpec = {
                                    val dir = if (tilt <= 0f) 1 else -1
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
