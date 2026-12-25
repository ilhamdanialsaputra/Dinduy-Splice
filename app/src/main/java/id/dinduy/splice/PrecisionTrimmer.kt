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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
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
    PrecisionTrimmerScreen(req.asset, clip, ed.project.fps, { ed.trim = null; drop(req.asset) }) { inn -> ed.trim = null; apply(req.clipId, req.asset, inn) }
}

@Composable
fun PrecisionTrimmerScreen(asset: Asset, clip: Clip, fps: Int, onCancel: () -> Unit, onConfirm: (Double) -> Unit) {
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
    val hk by androidx.compose.animation.core.animateFloatAsState(if (held) 1f else 0f, m.bounce(2), label = "hk")
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { a.animateTo(1f, m.spatial(3)) }
    fun leave(then: () -> Unit) { if (!leaving) { leaving = true; scope.launch { a.animateTo(0f, m.eff(2)); then() } } }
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
    BackHandler { leave(onCancel) }

    Column(Modifier.fillMaxSize().graphicsLayer { alpha = (a.value * 2f).coerceIn(0f, 1f) }.background(c.surface)
        .pointerInput(Unit) { detectTapGestures { } }.padding(top = statusTop() + 8.dp)) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IBtn(Sym.Close, { leave(onCancel) }, tonal = true)
            Text("Trim replacement", Modifier.padding(start = 12.dp), fontSize = 22.sp, fontWeight = FontWeight(800))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(16.dp), Alignment.Center) {
            val ratio = if (asset.w > 0 && asset.h > 0) asset.w.toFloat() / asset.h else 16f / 9f
            val h = minOf(maxHeight, maxWidth / ratio)
            Box(Modifier.size(h * ratio, h).graphicsLayer {
                val q = a.value; scaleX = .8f + .2f * q; scaleY = .8f + .2f * q
                this.clip = true; shape = androidx.compose.foundation.shape.RoundedCornerShape((28f + 56f * (1f - q) + 28f * hk).coerceAtLeast(0f).dp)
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
        Column(Modifier.fillMaxWidth().graphicsLayer { translationY = (1f - a.value) * size.height }
            .background(c.surfaceContainer, androidx.compose.foundation.shape.RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
            .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = navBottom() + 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Start" to inn, "Length" to span, "End" to inn + span).forEachIndexed { i, (name, v) ->
                    val rr by androidx.compose.animation.core.animateDpAsState(if (dragging) 12.dp else if (i == 1) 32.dp else 20.dp, m.bounce(2), label = "rr")
                    Column(Modifier.weight(1f).jelly(!dragging).background(if (i == 1) c.primaryContainer else c.surfaceContainerHighest, androidx.compose.foundation.shape.RoundedCornerShape(rr.coerceAtLeast(0.dp))).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val fg = if (i == 1) c.onPrimaryContainer else c.onSurface
                        RollText("${sec(v)} s", 20.sp, fg)
                        Text(name, color = fg, fontSize = 12.sp)
                    }
                }
            }
            Box(Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).pointerInput(Unit) {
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
            Text("Drag to trim · pinch to zoom", color = c.onSurfaceVariant, fontSize = 12.sp)
            Btn("Use this part", { leave { onConfirm(inn) } }, Modifier.fillMaxWidth(), icon = Sym.Check)
        }
    }
}

/** Jendela diam di tengah, frame strip digeser di bawahnya (presisi tetap walau videonya panjang). */
@Composable
private fun TrimStrip(asset: Asset, span: Double, maxInn: Double, inn: () -> Double, onInn: (Double) -> Unit, frac: Float, head: () -> Double, onDrag: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().height(80.dp)) {
        val width = constraints.maxWidth.toFloat()
        val window = width * frac; val left = (width - window) / 2
        val pps = window / span.coerceAtLeast(.1)
        val tile = with(LocalDensity.current) { 48.dp.toPx() }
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
        val grow by androidx.compose.animation.core.animateFloatAsState(if (scroll.isScrollInProgress) 1f else 0f, LocalMotion.current.bounce(2), label = "grip")
        Canvas(Modifier.fillMaxSize().scrollable(scroll, Orientation.Horizontal)) {
            for (i in visible()) {
                val x = left + ((i * tileSec - inn()) * pps).toFloat()
                val w = min(tile, ((asset.dur - i * tileSec) * pps).toFloat())
                if (w <= 0f) continue
                clipRect(x, 0f, x + w, size.height) {
                    val im = frames[i]
                    if (im == null) drawRect(c.surfaceContainerHighest, Offset(x, 0f), Size(w, size.height))
                    else {
                        val k = max(tile / im.width, size.height / im.height)
                        drawImage(im, dstOffset = IntOffset((x + (tile - im.width * k) / 2).toInt(), ((size.height - im.height * k) / 2).toInt()),
                            dstSize = IntSize((im.width * k).toInt(), (im.height * k).toInt()))
                    }
                }
            }
            val dim = c.surface.copy(alpha = .65f)
            drawRect(dim, Offset.Zero, Size(left, size.height))
            drawRect(dim, Offset(left + window, 0f), Size(width - left - window, size.height))
            val bar = (12f + 6f * grow).dp.toPx(); val edge = (3f + 2f * grow).dp.toPx()
            val round = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx())
            drawRect(c.primary, Offset(left, 0f), Size(window, edge))
            drawRect(c.primary, Offset(left, size.height - edge), Size(window, edge))
            for (x in floatArrayOf(left - bar, left + window)) {
                drawRoundRect(c.primary, Offset(x, 0f), Size(bar, size.height), round)
                drawRoundRect(c.onPrimary, Offset(x + bar / 2 - 2.dp.toPx(), size.height * .32f), Size(4.dp.toPx(), size.height * .36f), round)
            }
            val hx = left + ((head() - inn()) * pps).toFloat().coerceIn(0f, window)
            drawRoundRect(c.tertiary, Offset(hx - 3.dp.toPx(), 0f), Size(6.dp.toPx(), size.height), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
        }
    }
}
