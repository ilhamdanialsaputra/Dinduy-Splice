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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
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

private const val ZMAX = 8f      // zoom terdalam
/** Keadaan geser yang tidak perlu memicu gambar ulang. x = posisi jempol, raw = waktu di bawahnya (keduanya fraksi 0..1). */
private class Scrub {
    var x = 0f; var px = 0f; var raw = 0f; var dy = 0f; var deep = 0f
    var zoomX = -1f; var armed = false; var hit = -1; var seg = -1
    var sent = -1f; var prevRaw = 0f; var zoomed = false; var level = 0
    var reach = 180f; var deepest = 320f   // dp di bawah trek: mulai zoom, zoom penuh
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
 * gagang jadi batang tegak dan "meneteskan" gelembung waktu ke atas jempol.
 * Di area mepet muncul tombol kaca pembesar: tarik ke bawah = zoom berporos di gagang, tahan di pinggir = trek jalan terus. Magnet + haptik di tiap keyframe;
 * dilepas tepat di keyframe, gagang mekar jadi kapsul berlian.
 */
@Composable
internal fun SeekBar(ed: EditorState, modifier: Modifier = Modifier, sheet: String = "") {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val density = LocalDensity.current
    val clip = (ed.sel as? ClipSel)?.let { ed.clipOf(it.id) }
    val start = clip?.start ?: 0.0
    val dur = (clip?.dur ?: ed.project.dur()).coerceAtLeast(1e-3)
    var box by remember { mutableStateOf(IntSize.Zero) }
    val track = (box.width - 2 * PAD_DP * density.density).coerceAtLeast(1f)
    val bounds = remember(clip?.kf, dur) {
        chapterBounds(if (clip != null) kfTimesVisible(clip) else emptyList(), dur, .0005f)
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
    // zoom: posisi layar (0..1) sebuah waktu g = zoomO + g * zoomZ
    var zoomZ by remember { mutableFloatStateOf(1f) }
    var zoomO by remember { mutableFloatStateOf(0f) }
    var want by remember { mutableStateOf(false) }
    var trackY by remember { mutableFloatStateOf(0f) }
    var below by remember { mutableFloatStateOf(376f) }
    val screenH = LocalConfiguration.current.screenHeightDp * density.density
    // properti yang pernah diubah dari sheet ini pada klip ini (tersimpan antar sesi)
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("sheet_kf", 0) }
    val ownKey = "${clip?.id}|$sheet"
    var owned by remember(ownKey) { mutableStateOf(prefs.getStringSet(ownKey, null)?.toSet() ?: emptySet()) }
    val before = remember(ownKey) { arrayOf(clip?.kf) }
    LaunchedEffect(ownKey, clip?.kf) {
        val old = before[0]; val now = clip?.kf; before[0] = now
        if (old == null || now == null || old === now) return@LaunchedEffect
        // diubah = ada key baru, atau nilai key di waktu yang sama berganti (geser waktu saja tidak dihitung)
        val edited = now.filter { (k, list) ->
            val o = old[k].orEmpty()
            list.size > o.size || list.any { n -> o.any { abs(it.t - n.t) < 1e-4 && it.v != n.v } }
        }.keys
        if (!owned.containsAll(edited)) { owned = owned + edited; prefs.edit().putStringSet(ownKey, owned).apply() }
    }
    val mine = remember(clip?.kf, owned, dur) {
        if (clip == null || owned.isEmpty()) emptyList() else kfTimesVisible(clip.copy(kf = clip.kf.filterKeys { it in owned })).map { (it / dur).toFloat() }
    }
    val mineNow by remember(mine, start, dur) { derivedStateOf { val f = frac(); mine.any { abs(it - f) * dur < .03 } } }
    var flow by remember { mutableFloatStateOf(0f) }    // laju waktu lewat di bawah gagang, dp/detik (+ = maju)
    var phase by remember { mutableFloatStateOf(0f) }   // fase animasi panah
    val sc = remember { Scrub() }
    // area mepet: pasangan keyframe yang jaraknya kurang dari 16dp
    val dense = remember(bounds, track) { (1 until bounds.size).filter { bounds.size > 2 && (bounds[it] - bounds[it - 1]) * track < 16f * density.density } }
    fun seek(f: Float) { if (clip != null) ed.seekC(start + min(f * dur, dur - .001)) else ed.seekTo(f * dur) }
    val step: (Float) -> Unit = { dt ->
        val dp = density.density
        val near = 30f * dp / track
        val canZoom = clip != null && (zoomZ > 1.01f || (want && sc.deep > 40f) || dense.any { sc.x > bounds[it - 1] - near && sc.x < bounds[it] + near })
        want = canZoom
        // zoom mulai dari 1x tepat saat menyentuh kaca, lalu naik eksponensial: tiap cm tarikan terasa sama
        val pulled = if (canZoom) ((sc.deep - sc.reach) / (sc.deepest - sc.reach)).coerceIn(0f, 1f) else 0f
        val goal = kotlin.math.exp(kotlin.math.ln(ZMAX) * pulled)
        if (pulled > 0f && !sc.zoomed) hap.snap()
        sc.zoomed = pulled > 0f
        val level = if (goal >= 7.6f) 3 else if (goal >= 4f) 2 else if (goal >= 2f) 1 else 0
        if (level > sc.level) hap.click() else if (level < sc.level) hap.tick()
        sc.level = level
        zoomZ += (goal - zoomZ) * min(1f, dt * 9f)
        if (abs(goal - zoomZ) < .004f) zoomZ = goal
        val z = zoomZ
        sc.raw += (sc.x - sc.px) / z; sc.px = sc.x
        if (z > 1.05f) {
            if (sc.zoomX < 0f) sc.zoomX = sc.x
            if (abs(sc.x - sc.zoomX) * track > 10f * dp) sc.armed = true
            // jempol di pinggir: trek jalan terus, makin mepet makin cepat
            val edge = 32f * dp / track
            val push = if (sc.x < edge) -(1f - sc.x / edge) else if (sc.x > 1f - edge) (sc.x - (1f - edge)) / edge else 0f
            if (sc.armed) sc.raw += push * abs(push) * 460f * dp / (track * z) * dt
        } else { sc.zoomX = -1f; sc.armed = false }
        sc.raw = sc.raw.coerceIn(sc.x / z, maxOf(sc.x / z, 1f - (1f - sc.x) / z))
        zoomO = sc.x - sc.raw * z
        // magnet lunak, diukur dalam jarak layar
        var f = sc.raw; var hit = -1
        val i = chapterAt(bounds, f)
        val j = if (f - bounds[i] < bounds[i + 1] - f) i else i + 1
        if (clip != null && bounds.size > 2) {
            val left = if (j > 0) bounds[j] - bounds[j - 1] else 1f
            val right = if (j < bounds.size - 1) bounds[j + 1] - bounds[j] else 1f
            val r = min(13f * dp, min(left, right) * z * track / 2f)
            val off = (f - bounds[j]) * z * track
            // magnet hanya terasa saat pelan; geser cepat lewat bebas tanpa seret
            val grip = 1f - sstep(160f, 460f, abs(flow))
            if (r > 0f && abs(off) < r) {
                val core = r * .65f   // zona kunci: gagang menempel penuh di sini, lalu "lepas" di sisa radius
                val out = kotlin.math.sign(off) * maxOf(0f, abs(off) - core) / (r - core) * r
                f += grip * (bounds[j] + out / (z * track) - f)
                if (abs(off) <= core && grip > .5f) hit = j
            }
        }
        val segNow = chapterAt(bounds, f)
        if (hit >= 0 && hit != sc.hit) hap.snap() else if (hit < 0 && sc.seg >= 0 && segNow != sc.seg) hap.tick()
        sc.hit = hit; sc.seg = segNow
        // kirim seek hanya kalau berubah: membanjiri pemutar tiap frame membuat geseran seret
        if (abs(f - sc.sent) > 1e-6f) { sc.sent = f; seek(f) }
        if (dt > 0f) {
            val inst = (sc.raw - sc.prevRaw) * z * track / dp / dt
            sc.prevRaw = sc.raw
            flow += (inst - flow) * min(1f, dt * 12f)
            if (abs(flow) < 3f) flow = 0f
            phase = (phase + dt * (1.2f + abs(flow) / 260f)) % 1f
        }
    }
    val stepNow by rememberUpdatedState(step)
    LaunchedEffect(down) {
        if (down) {
            var last = 0L
            while (true) withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.032f)
                last = now
                if (dt > 0f) stepNow(dt)
            }
        } else {
            val z0 = zoomZ; val o0 = zoomO
            androidx.compose.animation.core.animate(0f, 1f, animationSpec = spring(1f, 300f)) { p, _ ->
                zoomZ = z0 + (1f - z0) * p; zoomO = o0 * (1f - p)
            }
        }
    }
    val btn by animateFloatAsState(if (down && want) 1f else 0f, if (m.reduced) tween(80) else spring(.6f, 600f), label = "sk-btn")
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
    Box(modifier.fillMaxSize().onSizeChanged { box = it }.onGloballyPositioned { trackY = it.positionInWindow().y + it.size.height / 2f }) {
        Canvas(Modifier.fillMaxSize().pointerInput(ed) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false); d.consume()
                if (ed.playing) ed.pause()
                val pad = PAD_DP.dp.toPx()
                fun norm(px: Float) = ((px - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
                sc.x = norm(d.position.x); sc.px = sc.x; sc.raw = sc.x
                sc.dy = 0f; sc.deep = 0f; sc.zoomX = -1f; sc.armed = false; sc.hit = -1; sc.seg = -1
                zoomZ = 1f; zoomO = 0f; flow = 0f
                sc.sent = -1f; sc.prevRaw = sc.raw; sc.zoomed = false; sc.level = 0
                // sesuaikan dengan sisa ruang di bawah slider supaya tarikan penuh selalu terjangkau
                val room = (screenH - trackY) / 1.dp.toPx() - 28f
                sc.deepest = room.coerceIn(200f, 320f); sc.reach = (sc.deepest * .56f); below = sc.deepest + 56f
                down = true; hap.click()
                try {
                    stepNow(0f)
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        sc.x = norm(ch.position.x)
                        sc.dy = (ch.position.y - d.position.y) / 1.dp.toPx()
                        // zoom dikunci: gerak naik kecil saat mengangkat jempol tidak mengubah apa-apa
                        sc.deep = maxOf(sc.deep, sc.dy)
                        if (sc.dy < sc.deep - 28f) sc.deep = sc.dy + 28f
                        stepNow(0f)
                    }
                    if (sc.hit >= 0) { val b = curBounds; if (sc.hit < b.size) { val f = b[sc.hit]; if (isClip) ed.seekC(curStart + min(f * curDur, curDur - .001)) else ed.seekTo(f * curDur) } }
                } finally { down = false; want = false }
            }
        }) {
            val pad = PAD_DP.dp.toPx(); val cy = size.height / 2f; val w = size.width - 2 * pad
            val g = press.value; val gc = g.coerceIn(0f, 1f); val rv = reveal.value
            val f = frac(); val z = zoomZ; val o = zoomO
            fun sx(t: Float) = pad + (o + t * z) * w
            val x = sx(f)
            val last = bounds.size - 1
            clipRect(left = pad - 2.dp.toPx(), top = -60.dp.toPx(), right = pad + w + 2.dp.toPx(), bottom = size.height + 60.dp.toPx()) {
                var a = 0f
                for (i in 1..last) {
                    val e = bounds[i]
                    val xa = sx(a); val xe = sx(e)
                    if (i < last && xe - xa < 3.dp.toPx()) continue   // terlalu rapat di layar: gabung sampai di-zoom
                    fun gap(at: Float): Float { val dl = abs(at - x) / w * .55f; return min(1.75.dp.toPx(), (xe - xa) * .25f) * sstep(dl, dl + .45f, rv) }
                    val x0 = xa + if (a > 0f) gap(xa) else 0f
                    val x1 = xe - if (i < last) gap(xe) else 0f
                    val t0 = a; a = e
                    if (x1 - x0 < .5f || x1 < 0f || x0 > size.width) continue
                    val lift = if (winLive && last > 1 && e > t0) ((min(e, winR.value) - maxOf(t0, winL.value)) / (e - t0)).coerceIn(0f, 1f) else 0f
                    val h = (3.dp.toPx() + 4.dp.toPx() * g + 6.dp.toPx() * lift * g).coerceAtLeast(2.dp.toPx())
                    val hg = 7.dp.toPx() * gc
                    val rs = if (gc > .01f) maxOf(x0, x + hg) else x0
                    if (x1 - rs > .5f) drawRoundRect(rest, Offset(rs, cy - h / 2), Size(x1 - rs, h), CornerRadius(min(h, x1 - rs) / 2f))
                    val fx = min(x - hg, x1)
                    if (fx - x0 > .5f) drawRoundRect(androidx.compose.ui.graphics.lerp(fill, hot, gc), Offset(x0, cy - h / 2), Size(fx - x0, h), CornerRadius(min(h, fx - x0) / 2f))
                }
                // penanda keyframe: berwarna = pernah diubah dari sheet ini (selalu tampil);
                // yang lain hanya samar saat di-zoom
                val za = sstep(1.1f, 2.5f, z) * gc
                if (za > .01f) for (i in 1 until last) {
                    val q = sx(bounds[i])
                    if (q > pad && q < pad + w) drawPath(diamond(q, cy + 13.dp.toPx(), 3.dp.toPx() * za), handle, alpha = za * .45f)
                }
            }
            var prevQ = -100f
            for (t in mine) {
                val q = sx(t)
                if (q < pad - 1f || q > pad + w + 1f || q - prevQ < 6.dp.toPx()) continue
                prevQ = q
                drawPath(diamond(q, cy + 9.dp.toPx() + 4.dp.toPx() * gc, (3.5f + 1f * gc).dp.toPx()), cs.tertiary)
            }
            // jejak komet di belakang gagang: makin kencang makin panjang dan tebal
            val speed = if (m.reduced) 0f else sstep(40f, 800f, abs(flow)) * gc
            if (speed > .02f) {
                val dir = if (flow >= 0f) 1f else -1f
                val tail = x - dir * (14.dp.toPx() + 96.dp.toPx() * speed); val half = 4.dp.toPx() + 8.dp.toPx() * speed
                drawPath(Path().apply { moveTo(x, cy - half); quadraticBezierTo(x - dir * half, cy, tail, cy); quadraticBezierTo(x - dir * half, cy, x, cy + half); close() },
                    androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(hot.copy(alpha = 0f), hot.copy(alpha = .85f)), startX = tail, endX = x))
            }
            // gagang: bulat (diam) -> batang tegak (dipegang) -> kapsul berlian (berhenti di keyframe)
            val k = kcap.value.coerceAtLeast(0f); val kc = k.coerceAtMost(1f)
            fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
            val tw = mix(mix(16f, 36f, k), 5f, gc).dp.toPx(); val th = mix(mix(16f, 22f, k), 30f, g.coerceAtLeast(0f)).dp.toPx()
            val col = androidx.compose.ui.graphics.lerp(handle, if (mineNow && gc < .5f) cs.tertiary else hot, maxOf(gc, kc))
            val rg = ring.value
            if (rg < 1f && kc > 0f) {
                val e = 9.dp.toPx() * rg
                drawRoundRect(hot, Offset(x - tw / 2 - e, cy - th / 2 - e), Size(tw + 2 * e, th + 2 * e), CornerRadius(th / 2 + e),
                    alpha = (1f - rg) * .7f, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx() * (1f - rg) + 1f))
            }
            drawRoundRect(col, Offset(x - tw / 2, cy - th / 2), Size(tw, th), CornerRadius(min(tw, th) / 2))
            val dr = 5.dp.toPx() * k * (1f - gc)
            if (dr > .5f) drawPath(diamond(x, cy, dr), if (mineNow) cs.onTertiary else cs.onPrimary)
        }

        val popped by remember { derivedStateOf { down || press.value > .01f } }
        if (popped && box.width > 0) Popup(alignment = Alignment.BottomStart, offset = androidx.compose.ui.unit.IntOffset(0, with(density) { below.dp.roundToPx() }), properties = PopupProperties(focusable = false, clippingEnabled = false)) {
            val tm = rememberTextMeasurer()
            val style = TextStyle(color = cs.onPrimary, fontFamily = UiFont, fontSize = 21.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum")
            val label by remember(start, clip != null) { derivedStateOf {
                val t = (if (clip != null) ed.tc - start else ed.t).coerceAtLeast(0.0)
                val sec = t.toInt()
                "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}" + if (zoomZ > 1.05f) ",${(t * 10).toInt() % 10}" else ""
            } }
            // bandul: disimulasikan tiap frame, jadi momentumnya tidak pernah direset saat jari bergerak
            var tilt by remember { mutableFloatStateOf(0f) }    // derajat, negatif = puncak tertinggal ke kiri
            var jelly by remember { mutableFloatStateOf(0f) }   // melar (+) / gepeng (-)
            LaunchedEffect(Unit) {
                if (m.reduced) return@LaunchedEffect
                fun anchor() = (zoomO + frac() * zoomZ) * track / density.density   // dp
                var last = 0L; var px = anchor(); var v = 0f; var spin = 0f; var wob = 0f
                while (true) withFrameNanos { now ->
                    val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(.032f)
                    last = now
                    if (dt > 0f) {
                        val x = anchor()
                        v += ((x - px) / dt - v) * min(1f, dt * 18f); px = x   // kecepatan jari, dihaluskan
                        // tanh = batas lunak: makin kencang makin miring, tanpa mentok mendadak
                        val lean = -27f * kotlin.math.tanh(v / 400f)
                        spin += (170f * (lean - tilt) - 7.5f * spin) * dt; tilt += spin * dt      // kurang teredam: berayun lalu tenang
                        val squash = .25f * kotlin.math.tanh(abs(v) / 700f)
                        wob += (430f * (squash - jelly) - 11f * wob) * dt; jelly += wob * dt   // jeli saat berhenti mendadak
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
            val trackX = PAD_DP * density.density + (zoomO + frac() * zoomZ) * track
            val cwPx = with(density) { cw.toPx() }; val chPx = with(density) { ch.toPx() }
            // berayun dalam busur dengan poros di gagang, bukan cuma berputar di tempat
            val arm = with(density) { 52.dp.toPx() } * g
            val rad = tilt * (Math.PI.toFloat() / 180f)
            val capX = (trackX + kotlin.math.sin(rad) * arm).coerceIn(cwPx / 2, maxOf(cwPx / 2, box.width - cwPx / 2))
            Box(Modifier.size(boxW, boxH + 84.dp + below.dp)) {
                val cyIn = with(density) { 84.dp.toPx() } + box.height / 2f
                val capY = cyIn - kotlin.math.cos(rad) * arm
                Canvas(Modifier.fillMaxSize()) {
                    // leher cairan antara batang dan gelembung: menipis lalu putus
                    // kaca pembesar menunggu jauh di bawah: karet meregang mengikuti jempol sampai menyentuhnya
                    if (btn > .02f) {
                        val dy = sc.dy.coerceIn(0f, sc.deepest); val on = zoomZ > 1.15f
                        val pull = sstep(8f, sc.reach, dy); val depth = (kotlin.math.ln(zoomZ) / kotlin.math.ln(ZMAX)).coerceIn(0f, 1f)
                        val tx = trackX; val by = cyIn + maxOf(sc.reach, dy).dp.toPx(); val k = btn.coerceAtLeast(0f)
                        val r = (17f + 7f * pull + 7f * depth).dp.toPx() * k
                        val top = cyIn + 17.dp.toPx()
                        val end = (cyIn + dy.dp.toPx()).coerceIn(top, maxOf(top, by - r))
                        drawLine(cs.primary, Offset(tx, top), Offset(tx, end), (4f - 2f * pull).dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                        if (!on) for (n in 0..2) {   // panah bawah mengalir: "tarik ke sini"
                            val t = (phase + n / 3f) % 1f
                            val ay = end + (by - r - end) * t; val a = (1f - abs(2f * t - 1f)) * k
                            if (by - r - end > 14.dp.toPx()) drawPath(Path().apply { moveTo(tx - 6.dp.toPx(), ay - 3.dp.toPx()); lineTo(tx, ay + 3.dp.toPx()); lineTo(tx + 6.dp.toPx(), ay - 3.dp.toPx()) },
                                cs.primary, alpha = a, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                        }
                        drawCircle(if (on) cs.primary else cs.surfaceContainerHighest, r, Offset(tx, by))
                        if (on) {
                            // cincin = seberapa dalam zoom; di tengah angkanya
                            val rr = r + 5.dp.toPx()
                            drawArc(cs.primary, -90f, 360f * depth, false, Offset(tx - rr, by - rr), Size(rr * 2, rr * 2),
                                style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                            val lv = tm.measure("${(zoomZ * 10).toInt() / 10},${(zoomZ * 10).toInt() % 10}×", style.copy(fontSize = 13.sp))
                            drawText(lv, topLeft = Offset(tx - lv.size.width / 2f, by - lv.size.height / 2f))
                        } else {
                            drawCircle(cs.primary, 6.dp.toPx() * k, Offset(tx - 2.dp.toPx(), by - 2.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                            drawLine(cs.primary, Offset(tx + 2.5f.dp.toPx(), by + 2.5f.dp.toPx()), Offset(tx + 8.dp.toPx() * k, by + 8.dp.toPx() * k), 2.dp.toPx())
                        }
                    }
                    val neck = 1f - sstep(.3f, .8f, gc)
                    if (neck > .02f && gc > .02f) {
                        val rb = 4.dp.toPx() * neck; val rt = 11.dp.toPx() * neck; val my = (cyIn + capY) / 2f
                        drawPath(Path().apply {
                            moveTo(capX - rt, capY); quadraticBezierTo(trackX - rb * .2f, my, trackX - rb, cyIn)
                            lineTo(trackX + rb, cyIn); quadraticBezierTo(trackX + rb * .2f, my, capX + rt, capY); close()
                        }, colr)
                    }
                }
                val stretch = (1f + jelly).coerceIn(.78f, 1.4f)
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
    launch { a.animateTo(to, spring(1f, stiffness)) }
}
