@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package id.dinduy.splice

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/* ---------------- logika slot ---------------- */

/** Pilihan user di preview. Selalu diterapkan ulang ke proyek ASLI, jadi ganti media berkali-kali tidak menumpuk. */
data class SlotEdits(
    val media: Map<String, Asset> = emptyMap(), val offsets: Map<String, MediaOffset> = emptyMap(),
    val texts: Map<String, String> = emptyMap(), val controls: Map<String, Double> = emptyMap(),
)

fun Project.applySlotEdits(e: SlotEdits): Project {
    var p = this
    for ((id, a) in e.media) p = p.replaceMediaSlot(id, a).project   // dulu: ganti media mereset baseOffset
    for ((id, o) in e.offsets) p = p.setSlotOffset(id, o)
    for ((id, t) in e.texts) p = p.replaceTextSlot(id, t)
    for ((id, v) in e.controls) p = p.setControl(id, v)
    return p
}

/** Slot foto / video saja (klip audio tidak ikut). */
fun Project.visualSlots(): List<TemplateSlot> = mediaSlots().mapNotNull { s ->
    val v = s.clips.filter { !it.isAudioOnly && it.m != null }
    if (v.isEmpty()) null else TemplateSlot(s.id, v, s.start)
}

/** Geser isi (dx, dy = pecahan bingkai) dan perbesar terhadap pusat bingkai; hasil dijepit supaya bingkai tetap terisi. */
fun panSlotOffset(c: Clip, o: MediaOffset, dx: Double, dy: Double, zoom: Double): MediaOffset {
    val l = baseOf(c, "cl"); val t = baseOf(c, "ct"); val r = baseOf(c, "cr"); val b = baseOf(c, "cb")
    val s = (o.s * zoom).coerceIn(1.0, 4.0); val k = s / o.s.coerceAtLeast(1.0)
    val fx = (l - r) / 2; val fy = (t - b) / 2
    val next = MediaOffset(fx - (fx - o.x) * k + dx * (1 - l - r), fy - (fy - o.y) * k + dy * (1 - t - b), s)
    return clampedOffset(c.copy(baseOffset = next)) ?: MediaOffset()
}

/** Tinggi isi panel bawah halaman template (sama untuk semua tab). */
private val PANEL_HEIGHT = 164.dp

/** Garis sepertiga di dalam bingkai. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.thirds(x: Float, y: Float, w: Float, h: Float, a: Float = 1f) {
    for (i in 1..2) {
        drawLine(Color.White.copy(alpha = .55f * a), androidx.compose.ui.geometry.Offset(x + w * i / 3, y), androidx.compose.ui.geometry.Offset(x + w * i / 3, y + h), 1.dp.toPx())
        drawLine(Color.White.copy(alpha = .55f * a), androidx.compose.ui.geometry.Offset(x, y + h * i / 3), androidx.compose.ui.geometry.Offset(x + w, y + h * i / 3), 1.dp.toPx())
    }
}

/** Peta kecil: seluruh media, bagian yang terpotong digelapkan. */
@Composable
private fun CropMap(c: Clip, p: Project, modifier: Modifier) {
    val m = c.m ?: return
    val img = produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, m.thumb) {
        value = withContext(Dispatchers.IO) { m.thumb?.let { BitmapFactory.decodeFile(it)?.asImageBitmap() } }
    }.value ?: return
    val accent = MaterialTheme.colorScheme.primary
    val ratio = img.width.toFloat() / img.height
    val l = baseOf(c, "cl"); val t = baseOf(c, "ct"); val r = baseOf(c, "cr"); val b = baseOf(c, "cb")
    val (bw, bh) = mediaBox(m, p.canvas.w.toFloat(), p.canvas.h.toFloat())
    val aspect = (bw * (1 - l - r) / (bh * (1 - t - b))).toFloat()
    val o = clampedOffset(c) ?: MediaOffset()
    Canvas(modifier.width(if (ratio > 1) 128.dp else (128 * ratio).dp).aspectRatio(ratio).clip(RoundedCornerShape(16.dp))) {
        fun u(e: Double, off: Double) = ((e - .5 - off) / o.s + .5).coerceIn(0.0, 1.0).toFloat()
        var x0 = u(l, o.x) * size.width; var y0 = u(t, o.y) * size.height
        var w = u(1 - r, o.x) * size.width - x0; var h = u(1 - b, o.y) * size.height - y0
        val nw = minOf(w, h * aspect); val nh = minOf(h, w / aspect)
        x0 += (w - nw) / 2; y0 += (h - nh) / 2; w = nw; h = nh
        drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        val dim = Color.Black.copy(alpha = .72f)
        fun box(x: Float, y: Float, bw2: Float, bh2: Float) = drawRect(dim, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(bw2.coerceAtLeast(0f), bh2.coerceAtLeast(0f)))
        box(0f, 0f, size.width, y0); box(0f, y0 + h, size.width, size.height - y0 - h); box(0f, y0, x0, h); box(x0 + w, y0, size.width - x0 - w, h)
        thirds(x0, y0, w, h)
        drawRect(accent, androidx.compose.ui.geometry.Offset(x0, y0), androidx.compose.ui.geometry.Size(w, h), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
    }
}

/* ---------------- kartu slot ---------------- */

/** Potongan media yang benar-benar terlihat di bingkai (WYSIWYG terhadap crop + baseOffset). */
@Composable
private fun SlotImage(c: Clip, p: Project, height: Dp, modifier: Modifier = Modifier, radius: Dp = 24.dp) {
    val m = c.m ?: return
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, m.thumb) {
        value = withContext(Dispatchers.IO) { m.thumb?.let { BitmapFactory.decodeFile(it)?.asImageBitmap() } }
    }
    val l = baseOf(c, "cl"); val t = baseOf(c, "ct"); val r = baseOf(c, "cr"); val b = baseOf(c, "cb")
    val (bw, bh) = mediaBox(m, p.canvas.w.toFloat(), p.canvas.h.toFloat())
    val aspect = (bw * (1 - l - r) / (bh * (1 - t - b))).toFloat().takeIf { it.isFinite() }?.coerceIn(.3f, 3f) ?: 1f
    val o = clampedOffset(c) ?: MediaOffset()
    Canvas(modifier.size(height).clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        val im = img ?: return@Canvas
        fun u(edge: Double, off: Double) = ((edge - .5 - off) / o.s + .5).coerceIn(0.0, 1.0)
        val x0 = (u(l, o.x) * im.width).toInt(); val x1 = (u(1 - r, o.x) * im.width).toInt()
        val y0 = (u(t, o.y) * im.height).toInt(); val y1 = (u(1 - b, o.y) * im.height).toInt()
        val sw = ((x1 - x0) * minOf(1f, 1f / aspect)).toInt().coerceAtLeast(1); val sh = ((y1 - y0) * minOf(1f, aspect)).toInt().coerceAtLeast(1)
        drawImage(im, IntOffset(x0 + (x1 - x0 - sw) / 2, y0 + (y1 - y0 - sh) / 2), IntSize(sw, sh), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

/**
 * Daftar kartu slot media. Kartu terpilih menjadi bulat (tanpa garis tepi) bertuliskan "Replace"; ketuk lagi untuk mengganti.
 * [scope] harus hidup lebih lama dari daftar ini: impor tidak boleh batal hanya karena tab diganti atau sheet ditutup.
 */
@Composable
fun SlotCards(p: Project, scope: CoroutineScope, onFocus: (TemplateSlot) -> Unit, onReplace: (String, Asset) -> Unit, frame: Dp = 96.dp, inset: Dp = 16.dp) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    // dipilih lewat id KLIP: id slot otomatis berubah mengikuti file, jadi pilihan dulu loncat ke kartu pertama setelah diganti
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf<String?>(null) }
    val replace by rememberUpdatedState(onReplace)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = picking; picking = null
        if (uri != null && id != null) scope.launch {
            loading = id
            try { replace(id, importUri(ctx.applicationContext, uri)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Toasts.show("Could not read that file") }
            finally { loading = null }
        }
    }
    val slots = p.visualSlots()
    if (slots.isEmpty()) { Text("No photos or videos to replace.", Modifier.padding(horizontal = inset), color = c.onSurfaceVariant); return }
    val slot = slots.firstOrNull { it.clips.first().id == open } ?: slots.first()
    val n = slots.indexOf(slot)
    val m = LocalMotion.current; val hap = LocalHaptics.current
    val sc = rememberScrollState()
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { (frame + 12.dp).toPx() }
    LaunchedEffect(n) { sc.animateScrollTo((stepPx * (n - 1)).toInt().coerceAtLeast(0), m.spatial(2)) }
    Row(Modifier.fillMaxWidth().horizontalScroll(sc).padding(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        slots.forEachIndexed { i, sl -> key(sl.clips.first().id) {
            val on = sl.id == slot.id
            val busy = loading == sl.id
            MorphSurface({
                hap.tick(); onFocus(sl)
                if (!on) open = sl.clips.first().id
                else if (loading == null) { picking = sl.id; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
            }, Modifier.popIn(i).size(frame).jelly(on), rest = if (on) frame / 2 else 24.dp, pressed = 32.dp, color = c.surfaceContainerHighest) {
                SlotImage(sl.clips.first(), p, frame, radius = 0.dp)
                androidx.compose.animation.AnimatedVisibility(on || busy, enter = fadeIn(m.eff(2)), exit = fadeOut(m.eff(1))) {
                    Column(Modifier.size(frame).background(c.scrim.copy(alpha = .42f)),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (busy) CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                        else {
                            Ic(Sym.SwapHoriz, tint = Color.White, size = 28.dp)
                            Text("Replace", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight(800))
                        }
                    }
                }
            }
        } }
    }
}

/* ---------------- halaman preview template ---------------- */

class TemplateSession(override val app: AppState, val install: TemplateInstall) : ExportHost {
    var edits by mutableStateOf(SlotEdits())
    override val project: Project by derivedStateOf { install.project.applySlotEdits(edits) }
    var saved = false
    override var exportReq by mutableStateOf<ExportReq?>(null)
    override var stageCanvas: Rect? = null
}

@Composable
fun TemplatePreviewScreen(s: TemplateSession, onClose: () -> Unit, onEdit: (Project) -> Unit) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current; val p = s.project
    val audio = remember { AudioSync(ctx.applicationContext) }
    val engine = remember { PreviewEngine(ctx.applicationContext, audio) }
    var playing by remember { mutableStateOf(false) }
    var t by remember { mutableDoubleStateOf(0.0) }
    var failed by remember { mutableStateOf(false) }
    fun pause() { if (playing) { playing = false; engine.pause()?.let { t = it } } }
    var audioReady by remember { mutableStateOf(false) }
    fun play() { if (audioReady && p.dur() > 0) { if (t >= s.project.dur() - .05) t = 0.0; playing = true; engine.play(s.project, t) } }
    fun seek(v: Double) { pause(); t = v.coerceIn(0.0, s.project.dur()); engine.setPausedT(t) }
    fun focus(slot: TemplateSlot) = seek(slot.start + slot.clips.first().dur / 2)

    var picked by remember { mutableStateOf<String?>(null) }
    var lastTap by remember { mutableLongStateOf(0L) }
    DisposableEffect(engine) {
        engine.onFail = { android.os.Handler(android.os.Looper.getMainLooper()).post { failed = true } }
        val lc = findComponentActivity(ctx)?.lifecycle
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { pause(); engine.hold() }
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) engine.unhold()
        }
        lc?.addObserver(obs)
        onDispose { lc?.removeObserver(obs); audio.release(); engine.release() }
    }
    LaunchedEffect(engine) { launch { ExportBus.state.collect { engine.setSuspended(it is ExportState.Run) } } }
    LaunchedEffect(p) { engine.setProject(p); engine.ensureProxies(p) }
    // Siapkan audio (PCM) dulu, baru putar: tanpa ini musik baru terdengar setelah proyek pernah dibuka di editor.
    LaunchedEffect(p) {
        withContext(Dispatchers.IO) {
            val cx = coroutineContext
            val paths = p.leafClips().mapNotNull { c -> c.m?.takeIf { c.type == "media" && (it.kind == "video" || it.kind == "audio") }?.path }.distinct()
            for (path in paths) try { ProxyStore.ensureAudioBlocking(ctx.applicationContext, path, { cx.ensureActive() }) { } }
                catch (e: Throwable) { if (e is kotlin.coroutines.cancellation.CancellationException) throw e; Diag.warn("audio template gagal", e) }
        }
        val first = !audioReady; audioReady = true
        if (first) play() else if (playing) engine.play(s.project, t)
    }
    LaunchedEffect(playing) {
        while (playing) {
            val now = withFrameNanos { if (engine.clock.running) engine.clock.now(it) else -1.0 }
            if (now >= s.project.dur()) { t = 0.0; engine.play(s.project, 0.0) } else if (now >= 0) t = now
        }
    }

    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }
    fun export() {
        pause()
        if (ExportBus.state.value is ExportState.Run) { s.exportReq = ExportReq(null); return }
        if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
        ExportBus.cancelFlag = false
        ExportBus.state.value = ExportState.Run(0f, ExportPhase.Queued, -1L, null, 0L)
        s.exportReq = ExportReq(null)
        TemplateImport.save(s, onFail = { ExportBus.state.value = ExportState.Idle; s.exportReq = null }) {
            ExportWorker.start(s.app.ctx, it.id, 1080, it.fps)
        }
    }

    var menu by remember { mutableStateOf(false) }
    var framing by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(0) }
    LaunchedEffect(flash) { if (flash > 0) { kotlinx.coroutines.delay(2500); flash = 0 } }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf("media") }
    var notes by remember { mutableStateOf(false) }
    val texts = p.textSlots(); val controls = p.controls.orEmpty()
    Box(Modifier.fillMaxSize().background(c.surface)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.popIn(0).padding(start = 8.dp, end = 16.dp, top = statusTop() + 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IBtn(Sym.ArrowBack, { if (s.saved) TemplateImport.save(s) {}; onClose() })
                Text(p.name, Modifier.weight(1f).padding(horizontal = 8.dp), fontSize = 20.sp, fontWeight = FontWeight(800), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IBtn(Sym.MoreVert, { menu = true })
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp), Alignment.Center) {
                val ratio = p.canvas.w.toFloat() / p.canvas.h.coerceAtLeast(1)
                val h = minOf(maxHeight, maxWidth / ratio)
                Box(Modifier.size(h * ratio, h).onGloballyPositioned { s.stageCanvas = it.boundsInRoot() }.clip(RoundedCornerShape(animateDpAsState(if (playing) 20.dp else 40.dp, LocalMotion.current.bounce(3), label = "stage").value.coerceAtLeast(0.dp))).pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(); down.consume()
                        val was = playing; pause()
                        fun on(x: Clip) = t >= x.start && t < x.start + x.dur
                        val here = s.project.visualSlots().filter { sl -> sl.clips.any { on(it) } }
                        val slot = here.firstOrNull { it.id == picked } ?: here.lastOrNull()
                        val clip = slot?.clips?.firstOrNull { on(it) }
                        var live = clip?.baseOffset ?: MediaOffset()
                        var moved = 0f
                        do {
                            val ev = awaitPointerEvent()
                            val pan = ev.calculatePan(); val z = ev.calculateZoom()
                            moved += pan.getDistance() + kotlin.math.abs(z - 1f) * size.width
                            if (moved > viewConfiguration.touchSlop && slot != null && clip != null) {
                                picked = slot.id; framing = true
                                live = panSlotOffset(clip.copy(baseOffset = live), live, (pan.x / size.width).toDouble(), (pan.y / size.height).toDouble(), z.toDouble())
                                s.edits = s.edits.copy(offsets = s.edits.offsets + (slot.id to live))
                            }
                            ev.changes.forEach { it.consume() }
                        } while (ev.changes.any { it.pressed })
                        framing = false
                        if (moved <= viewConfiguration.touchSlop) {
                            // ketuk: putar / jeda. ketuk dua kali: kembalikan posisi media
                            if (down.uptimeMillis - lastTap < 300 && slot != null) s.edits = s.edits.copy(offsets = s.edits.offsets - slot.id)
                            lastTap = down.uptimeMillis
                            if (!was) play()
                        }
                    }
                }) {
                    if (failed) ProjectThumb(s.app, p, Modifier.fillMaxSize())
                    else AndroidView({ TextureView(it).apply { isOpaque = false; surfaceTextureListener = engine.listener } }, Modifier.fillMaxSize().onGloballyPositioned {
                        val w = it.size.width.toFloat(); val hh = it.size.height.toFloat()
                        engine.setStage(w / p.canvas.w, w / 2, hh / 2, p.canvas.w.toFloat(), p.canvas.h.toFloat())
                    })
                    val cur = p.visualSlots().firstOrNull { it.id == picked }?.clips?.firstOrNull()
                    androidx.compose.animation.AnimatedVisibility((framing || flash > 0) && cur != null, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
                        Box(Modifier.fillMaxSize()) {
                            Canvas(Modifier.fillMaxSize()) { thirds(0f, 0f, size.width, size.height) }
                            cur?.let { CropMap(it, p, Modifier.align(Alignment.TopStart).padding(12.dp)) }
                        }
                    }
                }
            }
            Column(Modifier.popIn(2).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // lebar tetap: tombol yang morph tidak menggeser slider
                    Box(Modifier.width(60.dp), Alignment.Center) { PlayButton(playing, compact = true) { if (playing) pause() else play() } }
                    Box(Modifier.weight(1f)) {
                        CapsuleSlider(t, 0.0, p.dur().coerceAtLeast(.1), .01, null, { seek(it) }, {}, Modifier.fillMaxWidth(), compact = true, follow = playing)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 76.dp, end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(fmtS(t), color = c.onSurface, fontSize = 12.sp, fontWeight = FontWeight(700))
                    Text(fmtS(p.dur()), color = c.onSurfaceVariant, fontSize = 12.sp)
                }
            }
            val tabs = listOfNotNull(SegOpt("media", "Media"), SegOpt("text", "Text").takeIf { texts.isNotEmpty() }, SegOpt("fx", "Effects").takeIf { controls.isNotEmpty() })
            val order = tabs.map { it.v }
            val shown = if (tab in order) tab else "media"
            val holder = rememberSaveableStateHolder()
            Column(Modifier.fillMaxWidth().popIn(4).background(c.surfaceContainer, RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)).padding(top = 12.dp)) {
                if (tabs.size > 1) Seg(tabs, shown, { tab = it }, Modifier.padding(horizontal = 16.dp), height = 44.dp)
                // tinggi tetap: preview di atas tidak ikut naik-turun saat pindah tab
                AnimatedContent(shown, Modifier.fillMaxWidth().height(PANEL_HEIGHT + navBottom()), transitionSpec = {
                    // geser searah posisi tab: ke kanan masuk dari kanan, ke kiri masuk dari kiri
                    val dir = if (order.indexOf(targetState) > order.indexOf(initialState)) 1 else -1
                    val move = spring(.9f, 380f, IntOffset.VisibilityThreshold)
                    (slideInHorizontally(move) { it / 4 * dir } + fadeIn(tween(220, delayMillis = 60))) togetherWith
                        (slideOutHorizontally(move) { -it / 4 * dir } + fadeOut(tween(90)))
                }, label = "tab") { tb ->
                    holder.SaveableStateProvider(tb) {
                        val pad = Modifier.fillMaxSize().padding(top = 12.dp, bottom = 12.dp + navBottom())
                        when (tb) {
                            "text" -> Column(pad.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                texts.forEachIndexed { i, slot -> key(slot.id) {
                                    MorphSurface({ focus(slot); editing = slot.id }, Modifier.fillMaxWidth().height(60.dp), rest = 22.dp, pressed = 14.dp, color = c.surfaceContainerHighest, align = Alignment.CenterStart) {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(slot.clips.first().tx?.text.orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight(700))
                                            Ic(Sym.Edit, size = 20.dp)
                                        }
                                    }
                                } }
                            }
                            "fx" -> Column(pad.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                controls.forEachIndexed { i, ctl ->
                                    Column(Modifier.fillMaxWidth().background(c.surfaceContainerHigh, RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(ctl.name.ifBlank { "Effect ${i + 1}" }, Modifier.weight(1f), fontWeight = FontWeight(700), maxLines = 1)
                                            RollText(String.format(java.util.Locale.US, "%.2f×", ctl.multiplier()), 16.sp, c.primary)
                                        }
                                        CapsuleSlider(ctl.multiplier(), minOf(ctl.min, ctl.max).toDouble(), maxOf(ctl.min, ctl.max).toDouble(), .01, 1.0,
                                            { s.edits = s.edits.copy(controls = s.edits.controls + (ctl.id to it)) }, {}, compact = true)
                                    }
                                }
                            }
                            else -> Column(pad, verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                                SlotCards(p, s.app.scope, { picked = it.id; focus(it) },
                                    { id, a -> pause(); s.edits = s.edits.copy(media = s.edits.media + (id to a), offsets = s.edits.offsets - id); picked = id; flash++; play() })
                                val warns = s.install.warnings
                                if (warns.isNotEmpty()) MorphSurface({ notes = true }, Modifier.padding(start = 16.dp).height(32.dp), rest = 16.dp, pressed = 10.dp, color = c.surfaceContainerHighest) {
                                    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Ic(Sym.Info, size = 18.dp)
                                        Text(if (warns.size == 1) "1 note" else "${warns.size} notes", fontSize = 12.sp, fontWeight = FontWeight(700))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (notes) AlertDialog(onDismissRequest = { notes = false }, title = { Text("Template notes") },
            text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { Text(s.install.warnings.joinToString("\n\n")) } },
            confirmButton = { TextButton({ notes = false }) { Text("Close") } })
        texts.firstOrNull { it.id == editing }?.let { slot ->
            val fr = remember { androidx.compose.ui.focus.FocusRequester() }
            AlertDialog(onDismissRequest = { editing = null }, title = { Text("Edit text") },
                text = { OutlinedTextField(slot.clips.first().tx?.text.orEmpty(), { s.edits = s.edits.copy(texts = s.edits.texts + (slot.id to it)) },
                    Modifier.fillMaxWidth().focusRequester(fr), shape = RoundedCornerShape(20.dp), maxLines = 4) },
                confirmButton = { Btn("Done", { editing = null }, size = BS.Sm) })
            LaunchedEffect(Unit) { kotlinx.coroutines.delay(120); runCatching { fr.requestFocus() } }
        }
        androidx.activity.compose.BackHandler(menu) { menu = false }
        if (!audioReady) CircularProgressIndicator(Modifier.align(Alignment.Center))
        if (menu) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { menu = false } })
        val origin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
        androidx.compose.animation.AnimatedVisibility(menu, Modifier.align(Alignment.TopEnd).padding(top = statusTop() + 6.dp, end = 12.dp),
            enter = scaleIn(spring(.7f, 420f), .2f, origin) + fadeIn(), exit = scaleOut(tween(140), .4f, origin) + fadeOut(tween(140))) {
            Column(Modifier.width(220.dp).background(c.surfaceContainerHighest, RoundedCornerShape(26.dp)).padding(vertical = 6.dp)) {
                HeaderMenuItem(0, Sym.Edit, "Edit", null, !TemplateImport.saving, { 1f }) {
                    menu = false; pause(); engine.setSuspended(true); TemplateImport.save(s, onFail = { engine.setSuspended(false) }, onSaved = onEdit) }
                HeaderMenuItem(1, Sym.FileUpload, "Export", null, !TemplateImport.saving, { 1f }) { menu = false; export() }
            }
        }
        ExportPage(s)
    }
}

/* ---------------- "Quick Replace" di editor ---------------- */

@Composable
fun BatchReplaceSheet(ed: EditorState) {
    val st = rememberModalBottomSheetState(skipPartiallyExpanded = true); val scope = rememberCoroutineScope()
    ModalBottomSheet(sheetState = st, onDismissRequest = { ed.batchSheet = false }, tonalElevation = 0.dp, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("Quick Replace", Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp), fontSize = 22.sp, fontWeight = FontWeight(800))
            SlotCards(ed.project.withAutoSlots(), ed.app.scope, { ed.seekTo(it.start + it.clips.first().dur / 2) },
                { id, a -> ed.live(ed.project.withAutoSlots().replaceMediaSlot(id, a).project.dropAutoSlots()); ed.commit(); ed.checkMissing() }, frame = 132.dp, inset = 20.dp)
            Btn("Done", { scope.launch { st.hide() }.invokeOnCompletion { ed.batchSheet = false } }, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 20.dp), icon = Sym.Check)
        }
    }
}
