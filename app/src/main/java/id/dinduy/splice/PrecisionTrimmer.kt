package id.dinduy.splice

import androidx.compose.foundation.gestures.calculateZoom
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
class TrimReq(val clipId: String, val asset: Asset)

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
    PrecisionTrimmerScreen(req.asset, clip, { ed.trimSlide = it }, { ed.trim = null; drop(req.asset) }) { inn -> ed.trim = null; apply(req.clipId, req.asset, inn) }
}

@Composable
fun PrecisionTrimmerScreen(asset: Asset, clip: Clip, onSlide: (Float) -> Unit, onCancel: () -> Unit, onConfirm: (Double) -> Unit) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val span = clipSrcSpan(clip)                      // detik SUMBER yang dipakai klip (speed 1x = durasi klip)
    val maxInn = (asset.dur - span).coerceAtLeast(0.0)
    var inn by remember(asset.id) { mutableDoubleStateOf(0.0) }
    var dragging by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var head by remember { mutableDoubleStateOf(0.0) }
    var frac by remember { mutableFloatStateOf(.55f) }
    var z by remember { mutableFloatStateOf(1f) }; var shift by remember { mutableStateOf(Offset.Zero) }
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
    LaunchedEffect(inn) { player.seekTo((inn * 1000).toLong()) }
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
                Text("Trim", Modifier.padding(start = 8.dp), fontSize = 22.sp, fontWeight = FontWeight(800))
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
                val ratio = if (asset.w > 0 && asset.h > 0) asset.w.toFloat() / asset.h else 16f / 9f
                val h = minOf(maxHeight, maxWidth / ratio)
                Box(Modifier.size(h * ratio, h).graphicsLayer {
                    this.clip = true; shape = RoundedCornerShape((28f + 28f * hk).coerceAtLeast(0f).dp)
                }.pointerInput(Unit) {
                    detectTransformGestures { _, d, k, _ ->
                        z = (z * k).coerceIn(1f, 4f)
                        val mx = size.width * (z - 1) / 2; val my = size.height * (z - 1) / 2
                        shift = Offset((shift.x + d.x).coerceIn(-mx, mx), (shift.y + d.y).coerceIn(-my, my))
                    }
                }.pointerInput(Unit) { detectTapGestures(onDoubleTap = { z = 1f; shift = Offset.Zero }, onTap = { held = !held }) }, Alignment.Center) {
                    AndroidView({ TextureView(it).also { v -> player.setVideoTextureView(v) } }, Modifier.fillMaxSize().graphicsLayer { scaleX = z; scaleY = z; translationX = shift.x; translationY = shift.y })
                    if (held) IBtn(Sym.PlayArrow, { held = false }, size = 72.dp, bg = c.primaryContainer, tint = c.onPrimaryContainer)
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
                    // cubit dua jari: perbesar timeline bertingkat
                    val pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial
                    awaitEachGesture {
                        awaitFirstDown(false, pass); var k = 1f
                        do {
                            val ev = awaitPointerEvent(pass)
                            if (ev.changes.size > 1) { k *= ev.calculateZoom(); ev.changes.forEach { it.consume() } }
                            if (k > 1.25f || k < .8f) { val to = if (k > 1f) frac + .2f else frac - .2f; frac = to.coerceIn(.35f, .75f); k = 1f }
                        } while (ev.changes.any { it.pressed })
                    }
                }) {
                    TrimStrip(asset, span, maxInn, { inn }, { inn = it }, frac, { head }) { dragging = it }
                }
                if (maxInn > .01) TrimOverview(asset.dur, span, maxInn, { inn }, { inn = it }) { dragging = it }
                Btn("Replace", { leave { onConfirm(inn) } }, Modifier.fillMaxWidth(), icon = Sym.Check)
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
        val frames = remember(asset.id, width, frac) { mutableStateMapOf<Int, ImageBitmap>() }
        LaunchedEffect(asset.id, width, frac) {
            withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(asset.path)
                    snapshotFlow { visible() }.collectLatest { range ->
                        for (i in range) if (i !in frames) {
                            yield()
                            val b: Bitmap? = r.getScaledFrameAtTime((i * tileSec * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST, 160, 160)
                            if (b != null) frames[i] = b.asImageBitmap()
                        }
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
                        val im = frames[i] ?: continue
                        clipRect(x, top, x + w, top + stripH) {
                            val k = max(tile / im.width, stripH / im.height)
                            drawImage(im, dstOffset = IntOffset((x + (tile - im.width * k) / 2).toInt(), (top + (stripH - im.height * k) / 2).toInt()),
                                dstSize = IntSize((im.width * k).toInt(), (im.height * k).toInt()))
                        }
                    }
                    if (dim) drawRect(c.surfaceContainer.copy(alpha = .68f), Offset(x0, top), Size(x1 - x0, stripH))
                }
            }
            val leftHandle = left - gap - hw; val rightHandle = left + window + gap
            segment(-outer, leftHandle - gap, outer, inner, true)
            segment(left, left + window, inner, inner, false)
            segment(rightHandle + hw + gap, width + outer, inner, outer, true)
            for (x in floatArrayOf(leftHandle, rightHandle)) drawRoundRect(c.primary, Offset(x, 0f), Size(hw, size.height), CornerRadius(hw / 2))
            val px = (left + ((head() - inn()) * pps).toFloat()).coerceIn(left + 6.dp.toPx(), left + window - 6.dp.toPx())
            val pw = 4.dp.toPx(); val edge = 1.dp.toPx()
            drawRoundRect(Color.Black.copy(alpha = .35f), Offset(px - pw / 2 - edge, top + 7.dp.toPx()), Size(pw + edge * 2, stripH - 14.dp.toPx()), CornerRadius(pw))
            drawRoundRect(Color.White, Offset(px - pw / 2, top + 8.dp.toPx()), Size(pw, stripH - 16.dp.toPx()), CornerRadius(pw / 2))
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
