package id.dinduy.splice

import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTransformGestures
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import kotlin.math.*

/** Video pengganti yang menunggu dipangkas. */
class TrimReq(val clipId: String, val asset: Asset, val own: Boolean = false)

/** Geser jendela sumber klip yang sudah ada tanpa mengganti medianya. */
private fun Project.retrim(id: String, start: Double): Project = mapAllClips { c ->
    if (c.id != id) c else {
        val d = start - min(c.inn, clipSrcEnd(c))
        c.copy(inn = c.inn + d, tm = c.tm?.let { t -> if (t.ramp.isEmpty()) t else t.copy(ramp = t.ramp.map { it.copy(s = it.s + d) }) })
    }
}

private fun sec(v: Double) = String.format(java.util.Locale.US, "%.2f", v)
private fun drop(a: Asset) { a.path?.let { File(it).delete() }; a.thumb?.let { File(it).delete() } }

/** Picker dan trimmer untuk "Replace" di dock. Selalu terpasang di layar editor. */
@Composable
fun ReplaceClipHost(ed: EditorState) {
    val scope = rememberCoroutineScope()
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    fun apply(id: String, a: Asset, inn: Double) {
        if (ed.clipOf(id) == null) return
        ed.live(ed.project.replaceClip(id, a, inn)); ed.commit(); ed.checkMissing()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = target; target = null
        if (uri != null && id != null) scope.launch {
            Toasts.show("Importing…")
            try {
                val a = importUri(ed.app.ctx, uri)
                val c = ed.clipOf(id) ?: return@launch
                if (a.kind == "image") apply(id, a, 0.0)
                else if (clipSrcSpan(c) > a.dur + .02) { drop(a); Toasts.show("Video too short, this clip needs ${sec(clipSrcSpan(c))} s") }
                else ed.trim = TrimReq(id, a)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toasts.show("Could not read that file") }
        }
    }
    val ask = ed.replaceAsk
    LaunchedEffect(ask) {
        if (ask != null) {
            target = ask
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            ed.replaceAsk = null
        }
    }
    val req = ed.trim ?: return
    val clip = ed.clipOf(req.clipId) ?: return
    DisposableEffect(req) { ed.pause(); ed.engine.hold(); onDispose { ed.engine.unhold() } }
    val cw = ed.project.canvas.w.toFloat(); val ch = ed.project.canvas.h.toFloat()
    val (bw, bh) = mediaBox(clip.m ?: return, cw, ch)
    val aspect = (bw * (1 - baseOf(clip, "cl") - baseOf(clip, "cr")) / (bh * (1 - baseOf(clip, "ct") - baseOf(clip, "cb")))).toFloat().takeIf { it.isFinite() && it > 0f } ?: 1f
    key(req) {
        PrecisionTrimmerScreen(req.asset, clip, aspect, req.own, { ed.trimSlide = it }, { ed.trim = null; if (!req.own) drop(req.asset) }) { inn, off ->
            ed.trim = null
            if (ed.clipOf(req.clipId) != null) {
                val next = if (req.own) ed.project.retrim(req.clipId, inn) else ed.project.replaceClip(req.clipId, req.asset, inn)
                ed.live(next.mapAllClips { if (it.id != req.clipId) it else it.copy(baseOffset = clampedOffset(it.copy(baseOffset = off))) })
                ed.commit(); ed.checkMissing()
            }
        }
    }
}

@Composable
fun PrecisionTrimmerScreen(asset: Asset, clip: Clip, aspect: Float, own: Boolean, onSlide: (Float) -> Unit, onCancel: () -> Unit, onConfirm: (Double, MediaOffset) -> Unit) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val span = clipSrcSpan(clip)                      // detik SUMBER yang dipakai klip (speed 1x = durasi klip)
    val maxInn = (asset.dur - span).coerceAtLeast(0.0)
    var inn by remember(asset.id) { mutableDoubleStateOf(if (own) min(clip.inn, clipSrcEnd(clip)).coerceIn(0.0, maxInn) else 0.0) }
    var dragging by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var head by remember { mutableDoubleStateOf(0.0) }
    var frac by remember { mutableFloatStateOf(.55f) }
    var o by remember { mutableStateOf(if (own) clip.baseOffset ?: MediaOffset() else MediaOffset()) }
    var flash by remember { mutableIntStateOf(0) }; var peek by remember { mutableStateOf(false) }
    LaunchedEffect(flash) { if (flash > 0) { peek = true; delay(650); peek = false } }
    val m = LocalMotion.current; val scope = rememberCoroutineScope()
    val hap = LocalHaptics.current
    LaunchedEffect((inn * 2).toInt()) { if (dragging) hap.tick() }
    val hk by animateFloatAsState(if (held) 1f else 0f, m.bounce(2), label = "hk")
    // geseran sama dengan halaman Settings (pegas, sudut, dan parallax halaman di bawahnya)
    val a = remember { Animatable(0f) }; val back = remember { Animatable(0f) }
    val slideSpec = remember { spring<Float>(.92f, 300f, .001f) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; a.animateTo(1f, slideSpec) }
    LaunchedEffect(Unit) { snapshotFlow { a.value.coerceIn(0f, 1f) * (1f - back.value * .9f) }.collect { onSlide(it) } }
    DisposableEffect(Unit) { onDispose { onSlide(0f) } }
    fun leave(then: () -> Unit) { if (!leaving) { leaving = true; scope.launch { a.animateTo(0f, slideSpec); then() } } }
    val player = remember(asset.id) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(Uri.fromFile(File(asset.path!!)))); prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    val owner = findComponentActivity(ctx)
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) resumed = false
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumed = true
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }
    // putar berulang hanya di dalam jendela
    LaunchedEffect(player) {
        if (clip.dur > 0 && span > 0) player.setPlaybackSpeed((span / clip.dur).toFloat().coerceIn(.1f, 8f))
        while (true) {
            val play = resumed && !dragging && !held && !clip.isFrozen
            val pos = player.currentPosition
            head = pos / 1000.0
            if (pos >= ((inn + span.coerceAtLeast(.1)) * 1000).toLong() || pos < (inn * 1000).toLong() - 100 || player.playbackState == Player.STATE_ENDED) player.seekTo((inn * 1000).toLong())
            player.playWhenReady = play
            delay(16)
        }
    }
    LaunchedEffect(inn, dragging) { player.setSeekParameters(if (dragging) androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC else androidx.media3.exoplayer.SeekParameters.EXACT); player.seekTo((inn * 1000).toLong()) }
    PredictiveBackHandler { flow ->
        try {
            flow.collect { back.snapTo(it.progress) }
            leave(onCancel)
            back.animateTo(0f, tween(160))
        } catch (e: CancellationException) { back.animateTo(0f); throw e }
    }

    Column(Modifier.fillMaxSize().graphicsLayer {
        val q = a.value.coerceIn(0f, 1f); val p = back.value
        translationX = (1f - q) * size.width + p * size.width * .05f
        val k = 1f - .1f * p; scaleX = k; scaleY = k
        val l = ((1f - q) * 44f).dp; val r = (p * 32f).dp
        this.clip = true; shape = RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r)
    }.background(c.surface).pointerInput(Unit) { detectTapGestures { } }) {
        Column(Modifier.fillMaxSize().graphicsLayer { translationX = (1f - a.value.coerceIn(0f, 1f)) * size.width * .16f }.padding(top = statusTop() + 8.dp)) {
            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IBtn(Sym.ArrowBack, { leave(onCancel) })
                Text(if (own) "Adjust trim" else "Trim replacement", Modifier.padding(start = 8.dp), fontSize = 22.sp, fontWeight = FontWeight(800))
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(12.dp), Alignment.Center) {
                val ratio = if (asset.w > 0 && asset.h > 0) asset.w.toFloat() / asset.h else 16f / 9f
                // video tampil utuh dengan rasio aslinya; kotak rasio klip bergerak di dalamnya
                val d = LocalDensity.current
                val vw = min(constraints.maxWidth.toFloat(), constraints.maxHeight * ratio); val vh = vw / ratio
                val fw = min(vw, vh * aspect); val fh = fw / aspect
                var moving by remember { mutableStateOf(false) }
                val g by animateFloatAsState(if (moving) 1f else 0f, tween(if (moving) 140 else 320, delayMillis = if (moving) 0 else 450), label = "crop")
                Box(with(d) { Modifier.size(vw.toDp(), vh.toDp()) }.clip(RoundedCornerShape(16.dp)), Alignment.Center) {
                    AndroidView({ TextureView(it).also { v -> player.setVideoTextureView(v) } }, Modifier.fillMaxSize())
                    Canvas(Modifier.fillMaxSize().pointerInput(vw, vh, fw, fh) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val s0 = o.s.toFloat(); val w0 = fw / s0; val h0 = fh / s0
                            val left = vw * (.5f - o.x.toFloat() / s0) - w0 / 2; val top = vh * (.5f - o.y.toFloat() / s0) - h0 / 2
                            // sudut yang dipegang (kalau ada); sudut seberangnya jadi jangkar
                            var corner = listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1)
                                .map { it to (down.position - Offset(left + it.first * w0, top + it.second * h0)).getDistance() }
                                .filter { it.second < 32.dp.toPx() }.minByOrNull { it.second }?.first
                            var pt = corner?.let { Offset(left + it.first * w0, top + it.second * h0) } ?: Offset.Zero
                            val ax = if (corner?.first == 0) left + w0 else left
                            val ay = if (corner?.second == 0) top + h0 else top
                            var moved = 0f
                            do {
                                val ev = awaitPointerEvent()
                                if (ev.changes.size > 1) corner = null
                                val pan = ev.calculatePan(); val k = ev.calculateZoom()
                                moved += pan.getDistance() + abs(k - 1f) * size.width
                                pt += pan
                                if (moved > viewConfiguration.touchSlop) {
                                    moving = true
                                    val held2 = corner
                                    if (held2 != null) {
                                        val dx = if (held2.first == 1) 1f else -1f; val dy = if (held2.second == 1) 1f else -1f
                                        val lim = minOf(fw, if (dx > 0) vw - ax else ax, (if (dy > 0) vh - ay else ay) * aspect)
                                        val w = max((pt.x - ax) * dx, (pt.y - ay) * dy * aspect).coerceIn(min(fw / 4, lim), lim)
                                        val s = (fw / w).coerceIn(1f, 4f)
                                        o = MediaOffset(((.5f - (ax + dx * w / 2) / vw) * s).toDouble(), ((.5f - (ay + dy * w / aspect / 2) / vh) * s).toDouble(), s.toDouble())
                                    } else {
                                        val s = (o.s / k).coerceIn(1.0, 4.0); val z = s / o.s.coerceAtLeast(1.0)
                                        val rx = ((s - fw / vw) / 2).coerceAtLeast(0.0); val ry = ((s - fh / vh) / 2).coerceAtLeast(0.0)
                                        o = MediaOffset((o.x * z - pan.x * s / vw).coerceIn(-rx, rx), (o.y * z - pan.y * s / vh).coerceIn(-ry, ry), s)
                                    }
                                    ev.changes.forEach { it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                            moving = false
                        }
                    }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { o = MediaOffset() }, onTap = { held = !held; flash++ }) }) {
                        val s = o.s.toFloat(); val w = fw / s; val h = fh / s
                        val x = (size.width * (.5f - o.x.toFloat() / s) - w / 2).coerceIn(0f, max(0f, size.width - w))
                        val y = (size.height * (.5f - o.y.toFloat() / s) - h / 2).coerceIn(0f, max(0f, size.height - h))
                        val dim = Color.Black.copy(alpha = .8f + .06f * g)
                        drawRect(dim, Offset.Zero, Size(size.width, y)); drawRect(dim, Offset(0f, y + h), Size(size.width, max(0f, size.height - y - h)))
                        drawRect(dim, Offset(0f, y), Size(x, h)); drawRect(dim, Offset(x + w, y), Size(max(0f, size.width - x - w), h))
                        thirds(x, y, w, h, g)
                        drawRect(Color.White, Offset(x, y), Size(w, h), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
                        // siku tebal di empat sudut, ditarik ke dalam supaya tidak terpotong tepi
                        val t = 5.dp.toPx(); val len = minOf(24.dp.toPx(), w / 3, h / 3)
                        for (cx in 0..1) for (cy in 0..1) {
                            val px = x + cx * (w - t); val py = y + cy * (h - t)
                            drawRoundRect(c.primary, Offset(if (cx == 0) px else px + t - len, py), Size(len, t), CornerRadius(t / 2))
                            drawRoundRect(c.primary, Offset(px, if (cy == 0) py else py + t - len), Size(t, len), CornerRadius(t / 2))
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(held || peek,
                        enter = androidx.compose.animation.scaleIn(spring(.45f, 380f), .4f) + androidx.compose.animation.fadeIn(),
                        exit = androidx.compose.animation.scaleOut(tween(220), 1.35f) + androidx.compose.animation.fadeOut(tween(220))) {
                        PlayButton(!held) { held = !held; flash++ }
                    }
                }
            }
            Column(Modifier.fillMaxWidth()
                .background(c.surfaceContainer, RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = navBottom() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    RollText("${sec(inn)} s", 15.sp, c.onSurface, Modifier.align(Alignment.CenterStart))
                    Box(Modifier.align(Alignment.Center).background(c.primaryContainer, RoundedCornerShape(50)).padding(horizontal = 18.dp, vertical = 6.dp)) {
                        Text("${sec(span)} s", color = c.onPrimaryContainer, fontSize = 18.sp, fontWeight = FontWeight(800))
                    }
                    RollText("${sec(inn + span)} s", 15.sp, c.onSurface, Modifier.align(Alignment.CenterEnd))
                }
                Box(Modifier.pointerInput(Unit) {
                    // cubit dua jari: perbesar timeline, mulus mengikuti jari
                    val pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                    awaitEachGesture {
                        awaitFirstDown(false, pass)
                        do {
                            val ev = awaitPointerEvent(pass)
                            if (ev.changes.size > 1) { frac = (frac * ev.calculateZoom()).coerceIn(.2f, .85f); ev.changes.forEach { it.consume() } }
                        } while (ev.changes.any { it.pressed })
                    }
                }) {
                    TrimStrip(asset, span, maxInn, { inn }, { inn = it }, frac, { head }) { dragging = it }
                }
                if (maxInn > .01) TrimOverview(asset.dur, span, maxInn, { inn }, { inn = it }) { dragging = it }
                Btn(if (own) "Apply" else "Replace", { leave { onConfirm(inn, o) } }, Modifier.width(200.dp).align(Alignment.CenterHorizontally), icon = Sym.Check)
            }
        }
    }
}

/** Jendela diam di tengah, frame strip digeser di bawahnya (presisi tetap walau videonya panjang). */
@Composable
private fun TrimStrip(asset: Asset, span: Double, maxInn: Double, inn: () -> Double, onInn: (Double) -> Unit, frac: Float, head: () -> Double, onDrag: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().height(96.dp)) {
        val width = constraints.maxWidth.toFloat()
        val window = width * frac; val left = (width - window) / 2
        val pps = window / span.coerceAtLeast(.1)
        val tile = with(LocalDensity.current) { 52.dp.toPx() }
        val tileSec = tile / pps
        val count = ceil(asset.dur / tileSec).toInt()
        fun visible(): IntRange = floor((inn() - left / pps) / tileSec).toInt().coerceAtLeast(0)..
            ceil((inn() + (width - left) / pps) / tileSec).toInt().coerceAtMost(count - 1)
        val frames = remember(asset.id) { java.util.concurrent.ConcurrentSkipListMap<Long, ImageBitmap>() }
        val exact = remember(asset.id) { java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Long, Boolean>()) }
        var ver by remember(asset.id) { mutableIntStateOf(0) }
        val stepSec by rememberUpdatedState(tileSec)
        LaunchedEffect(asset.id) {
            withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                fun load(ms: Long, mode: Int) { r.getScaledFrameAtTime(ms * 1000, mode, 160, 160)?.let { frames[ms] = it.asImageBitmap(); ver++ } }
                try {
                    r.setDataSource(asset.path)
                    // lintasan kasar seluruh video lebih dulu, jadi pita tidak pernah kosong
                    for (i in 0 until 32) { yield(); load((asset.dur * 1000 * i / 32).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }
                    snapshotFlow { visible() to stepSec }.collectLatest { (range, step) ->
                        for (i in range) { val ms = (i * step * 1000).toLong(); if (ms !in exact) { yield(); load(ms, MediaMetadataRetriever.OPTION_CLOSEST); exact.add(ms) } }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { /* strip tetap bisa digeser tanpa gambar */ }
                finally { r.release() }
            }
        }
        val scroll = rememberScrollableState { d ->
            val old = inn(); val next = (old - d / pps).coerceIn(0.0, maxInn)
            onInn(next); ((old - next) * pps).toFloat()
        }
        LaunchedEffect(scroll.isScrollInProgress) { onDrag(scroll.isScrollInProgress) }
        val grow by animateFloatAsState(if (scroll.isScrollInProgress) 1f else 0f, LocalMotion.current.bounce(2), label = "grip")
        val shapePath = remember { Path() }
        // Bahasa slider Material 3 Expressive: trek terbelah (sebelum | terpilih | sesudah) dengan celah, dipisahkan dua gagang kapsul yang lebih tinggi dari trek
        Canvas(Modifier.fillMaxSize().scrollable(scroll, Orientation.Horizontal)) {
            val top = 10.dp.toPx(); val stripH = size.height - top * 2
            val hw = (8f + 4f * grow).coerceAtLeast(4f).dp.toPx(); val gap = 5.dp.toPx()
            val inner = 6.dp.toPx(); val outer = 20.dp.toPx()
            val range = visible()
            ver.let { }
            val videoStart = left - (inn() * pps).toFloat(); val videoEnd = left + ((asset.dur - inn()) * pps).toFloat()
            fun segment(from: Float, to: Float, startR: Float, endR: Float, dim: Boolean) {
                val x0 = max(from, videoStart); val x1 = min(to, videoEnd)
                if (x1 - x0 < 1f) return
                shapePath.reset()
                shapePath.addRoundRect(RoundRect(x0, top, x1, top + stripH, CornerRadius(startR), CornerRadius(endR), CornerRadius(endR), CornerRadius(startR)))
                clipPath(shapePath) {
                    drawRect(c.surfaceContainerHighest, Offset(x0, top), Size(x1 - x0, stripH))
                    for (i in range) {
                        val x = left + ((i * tileSec - inn()) * pps).toFloat()
                        val w = min(tile, ((asset.dur - i * tileSec) * pps).toFloat())
                        if (w <= 0f || x + w < x0 || x > x1) continue
                        val ms = (i * tileSec * 1000).toLong()
                        val lo = frames.floorEntry(ms); val hi = frames.ceilingEntry(ms)
                        val im = (if (lo == null) hi else if (hi == null || ms - lo.key <= hi.key - ms) lo else hi)?.value ?: continue
                        clipRect(x, top, x + w, top + stripH) {
                            val k = max(tile / im.width, stripH / im.height)
                            drawImage(im, dstOffset = IntOffset((x + (tile - im.width * k) / 2).toInt(), (top + (stripH - im.height * k) / 2).toInt()),
                                dstSize = IntSize((im.width * k).toInt(), (im.height * k).toInt()))
                        }
                    }
                    if (dim) drawRect(Color.Black.copy(alpha = .8f), Offset(x0, top), Size(x1 - x0, stripH))
                }
            }
            val leftHandle = left - gap - hw; val rightHandle = left + window + gap
            segment(-outer, left, 0f, 0f, true)
            segment(left, left + window, inner, inner, false)
            segment(left + window, width + outer, 0f, 0f, true)
            // satu kotak pilihan utuh: bingkai tebal membulat + gagang di kiri kanan
            val bt = 6.dp.toPx()
            val box = Path().apply {
                fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
                addRoundRect(RoundRect(leftHandle, top - bt, rightHandle + hw, top + stripH + bt, CornerRadius(20.dp.toPx())))
                addRoundRect(RoundRect(left, top, left + window, top + stripH, CornerRadius(inner)))
            }
            drawPath(box, c.primary)
            for (x in floatArrayOf(leftHandle, rightHandle)) drawRoundRect(c.onPrimary, Offset(x + hw / 2 - 1.5.dp.toPx(), size.height / 2 - 12.dp.toPx()), Size(3.dp.toPx(), 24.dp.toPx()), CornerRadius(2.dp.toPx()))
            val px = (left + ((head() - inn()) * pps).toFloat()).coerceIn(left, left + window)
            // bagian yang sudah diputar diberi lapisan warna
            clipRect(left, top, px, top + stripH) { drawRoundRect(c.primary.copy(alpha = .42f), Offset(left, top), Size(window, stripH), CornerRadius(inner)) }
            val pw = 4.dp.toPx()
            drawRoundRect(Color.White, Offset(px - pw / 2, top - 2.dp.toPx()), Size(pw, stripH + 4.dp.toPx()), CornerRadius(pw / 2))
            drawCircle(Color.White, 6.dp.toPx(), Offset(px, top - 2.dp.toPx()))
        }
    }
}

/** Peta seluruh video: kapsul = bagian yang dipakai. Ketuk atau geser untuk loncat jauh tanpa menggulir strip. */
@Composable
private fun TrimOverview(dur: Double, span: Double, maxInn: Double, inn: () -> Double, onInn: (Double) -> Unit, onDrag: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    val put by rememberUpdatedState(onInn); val drag by rememberUpdatedState(onDrag)
    var down by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (down) 1f else 0f, LocalMotion.current.bounce(2), label = "ov")
    Canvas(Modifier.fillMaxWidth().height(28.dp).pointerInput(dur, maxInn) {
        awaitEachGesture {
            val first = awaitFirstDown(); first.consume(); down = true; drag(true)
            val pw = max(28.dp.toPx(), (size.width * span / dur).toFloat()).coerceAtMost(size.width.toFloat())
            val free = (size.width - pw).coerceAtLeast(1f)
            fun move(x: Float) = put(((x - pw / 2) / free).coerceIn(0f, 1f) * maxInn)
            move(first.position.x)
            try {
                do { val ev = awaitPointerEvent(); ev.changes.forEach { if (it.pressed) move(it.position.x); it.consume() } } while (ev.changes.any { it.pressed })
            } finally { down = false; drag(false) }
        }
    }) {
        val track = 8.dp.toPx(); val th = (14f + 6f * grow).coerceAtLeast(8f).dp.toPx()
        val pw = max(28.dp.toPx(), (size.width * span / dur).toFloat()).coerceAtMost(size.width)
        val x = ((inn() / maxInn).toFloat().coerceIn(0f, 1f)) * (size.width - pw)
        drawRoundRect(c.surfaceContainerHighest, Offset(0f, (size.height - track) / 2), Size(size.width, track), CornerRadius(track / 2))
        drawRoundRect(c.primary, Offset(x, (size.height - th) / 2), Size(pw, th), CornerRadius(th / 2))
    }
}
