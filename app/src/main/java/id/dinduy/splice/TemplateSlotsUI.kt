@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package id.dinduy.splice

import android.Manifest
import android.graphics.BitmapFactory
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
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

/* ---------------- kartu slot ---------------- */

/** Potongan media yang benar-benar terlihat di bingkai (WYSIWYG terhadap crop + baseOffset). */
@Composable
private fun SlotImage(c: Clip, p: Project, height: Dp, modifier: Modifier = Modifier) {
    val m = c.m ?: return
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, m.thumb) {
        value = withContext(Dispatchers.IO) { m.thumb?.let { BitmapFactory.decodeFile(it)?.asImageBitmap() } }
    }
    val l = baseOf(c, "cl"); val t = baseOf(c, "ct"); val r = baseOf(c, "cr"); val b = baseOf(c, "cb")
    val (bw, bh) = mediaBox(m, p.canvas.w.toFloat(), p.canvas.h.toFloat())
    val aspect = (bw * (1 - l - r) / (bh * (1 - t - b))).toFloat().takeIf { it.isFinite() }?.coerceIn(.3f, 3f) ?: 1f
    val o = clampedOffset(c) ?: MediaOffset()
    Canvas(modifier.size(height * aspect, height).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        val im = img ?: return@Canvas
        fun u(edge: Double, off: Double) = ((edge - .5 - off) / o.s + .5).coerceIn(0.0, 1.0)
        val x0 = (u(l, o.x) * im.width).toInt(); val x1 = (u(1 - r, o.x) * im.width).toInt()
        val y0 = (u(t, o.y) * im.height).toInt(); val y1 = (u(1 - b, o.y) * im.height).toInt()
        drawImage(im, IntOffset(x0, y0), IntSize((x1 - x0).coerceAtLeast(1), (y1 - y0).coerceAtLeast(1)), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

/** Daftar kartu slot media. [onOffset] dipanggil selama digeser, [onOffsetDone] saat jari dilepas. */
@Composable
fun SlotCards(p: Project, onFocus: (TemplateSlot) -> Unit, onReplace: (String, Asset) -> Unit, onOffset: (String, MediaOffset) -> Unit, onOffsetDone: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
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
    if (slots.isEmpty()) Text("No photos or videos to replace.", color = c.onSurfaceVariant)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        slots.forEachIndexed { i, slot -> key(slot.id) {
            val clip = slot.clips.first()
            val cur by rememberUpdatedState(clip)
            val off = clip.baseOffset ?: MediaOffset()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).animateContentSize(LocalMotion.current.spatial(2)).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SlotImage(clip, p, 64.dp)
                    Column(Modifier.weight(1f)) {
                        Text("Media ${i + 1}", fontWeight = FontWeight(750))
                        Text(if (loading == slot.id) "Importing…" else "${if (slot.id.startsWith("auto:")) clip.name else slot.id} · ${slot.clips.size} clips", color = c.onSurfaceVariant, fontSize = 12.sp, maxLines = 1)
                    }
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Btn("Replace", { picking = slot.id; onFocus(slot); picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) },
                        Modifier.weight(1f), size = BS.Sm, enabled = loading == null)
                    Btn(if (open == slot.id) "Done" else "Adjust", { open = if (open == slot.id) null else slot.id; onFocus(slot) }, Modifier.weight(1f), size = BS.Sm, kind = BK.Tonal)
                }
                if (open == slot.id) {
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp), Alignment.Center) {
                        SlotImage(clip, p, 180.dp, Modifier.pointerInput(slot.id) {
                            awaitEachGesture {
                                awaitFirstDown().consume()
                                var live = cur.baseOffset ?: MediaOffset()
                                do {
                                    val ev = awaitPointerEvent()
                                    val pan = ev.calculatePan(); val z = ev.calculateZoom()
                                    live = panSlotOffset(cur, live, (pan.x / size.width).toDouble(), (pan.y / size.height).toDouble(), z.toDouble())
                                    onOffset(slot.id, live)
                                    ev.changes.forEach { if (it.positionChanged()) it.consume() }
                                } while (ev.changes.any { it.pressed })
                                onOffsetDone()
                            }
                        })
                    }
                    Slider(off.s.toFloat().coerceIn(1f, 4f), { onOffset(slot.id, panSlotOffset(cur, cur.baseOffset ?: MediaOffset(), 0.0, 0.0, it / (cur.baseOffset?.s ?: 1.0))) },
                        valueRange = 1f..4f, onValueChangeFinished = onOffsetDone)
                    Btn("Reset position", { onOffset(slot.id, MediaOffset()); onOffsetDone() }, Modifier.fillMaxWidth(), size = BS.Sm, kind = BK.Tonal)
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
    fun play() { if (p.dur() > 0) { if (t >= s.project.dur() - .05) t = 0.0; playing = true; engine.play(s.project, t) } }
    fun seek(v: Double) { pause(); t = v.coerceIn(0.0, s.project.dur()); engine.setPausedT(t) }
    fun focus(slot: TemplateSlot) = seek(slot.start + slot.clips.first().dur / 2)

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
    LaunchedEffect(Unit) { play() }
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

    var tab by rememberSaveable { mutableStateOf("media") }
    val texts = p.textSlots(); val controls = p.controls.orEmpty()
    val typing = WindowInsets.isImeVisible
    Box(Modifier.fillMaxSize().background(c.surface)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(Modifier.padding(start = 8.dp, end = 16.dp, top = statusTop() + 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IBtn(Sym.ArrowBack, { if (s.saved) TemplateImport.save(s) {}; onClose() })
                Text(p.name, Modifier.padding(start = 8.dp), fontSize = 20.sp, fontWeight = FontWeight(800), maxLines = 1)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp), Alignment.Center) {
                val ratio = p.canvas.w.toFloat() / p.canvas.h.coerceAtLeast(1)
                val h = minOf(maxHeight, maxWidth / ratio)
                Box(Modifier.size(h * ratio, h).onGloballyPositioned { s.stageCanvas = it.boundsInRoot() }) {
                    if (failed) ProjectThumb(s.app, p, Modifier.fillMaxSize())
                    else AndroidView({ TextureView(it).apply { isOpaque = false; surfaceTextureListener = engine.listener } }, Modifier.fillMaxSize().onGloballyPositioned {
                        val w = it.size.width.toFloat(); val hh = it.size.height.toFloat()
                        engine.setStage(w / p.canvas.w, w / 2, hh / 2, p.canvas.w.toFloat(), p.canvas.h.toFloat())
                    })
                }
            }
            if (!typing) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IBtn(if (playing) Sym.Pause else Sym.PlayArrow, { if (playing) pause() else play() }, tonal = true)
                Slider(t.toFloat(), { seek(it.toDouble()) }, Modifier.weight(1f), valueRange = 0f..p.dur().toFloat().coerceAtLeast(.1f))
                Text(fmtS(p.dur()), color = c.onSurfaceVariant, fontSize = 12.sp)
            }
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                val tabs = listOfNotNull(SegOpt("media", "Media"), SegOpt("text", "Text").takeIf { texts.isNotEmpty() }, SegOpt("fx", "Effects").takeIf { controls.isNotEmpty() })
                if (tabs.size > 1 && !typing) Seg(tabs, tab, { tab = it }, Modifier.padding(vertical = 6.dp), height = 40.dp)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (tab) {
                        "text" -> texts.forEach { slot -> key(slot.id) {
                            TextField(slot.clips.first().tx?.text.orEmpty(), { s.edits = s.edits.copy(texts = s.edits.texts + (slot.id to it)) },
                                Modifier.fillMaxWidth().pointerInput(slot.id) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); focus(slot) } },
                                label = { Text(slot.id) })
                        } }
                        "fx" -> controls.forEach { ctl ->
                            Text(ctl.name.ifBlank { ctl.id }, fontWeight = FontWeight(700))
                            Slider(ctl.multiplier().toFloat(), { s.edits = s.edits.copy(controls = s.edits.controls + (ctl.id to it.toDouble())) },
                                valueRange = minOf(ctl.min, ctl.max).toFloat()..maxOf(ctl.min, ctl.max).toFloat())
                        }
                        else -> {
                            SlotCards(p, ::focus,
                                { id, a -> pause(); s.edits = s.edits.copy(media = s.edits.media + (id to a), offsets = s.edits.offsets - id); play() },
                                { id, o -> s.edits = s.edits.copy(offsets = s.edits.offsets + (id to o)) })
                            if (s.install.warnings.isNotEmpty()) Text(s.install.warnings.joinToString("\n"), color = c.onSurfaceVariant, fontSize = 12.sp)
                        }
                    }
                }
            }
            if (!typing) Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + navBottom()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Edit", { pause(); engine.setSuspended(true); TemplateImport.save(s, onFail = { engine.setSuspended(false) }, onSaved = onEdit) }, Modifier.weight(1f), kind = BK.Tonal, enabled = !TemplateImport.saving)
                Btn("Export", { export() }, Modifier.weight(1f), enabled = !TemplateImport.saving)
            }
        }
        ExportPage(s)
    }
}

/* ---------------- "Ganti Media Sekaligus" di editor ---------------- */

@Composable
fun BatchReplaceSheet(ed: EditorState) {
    ModalBottomSheet(onDismissRequest = { ed.batchSheet = false }, tonalElevation = 0.dp, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text("Ganti Media Sekaligus", Modifier.padding(bottom = 12.dp), fontSize = 20.sp, fontWeight = FontWeight(800))
            SlotCards(ed.project.withAutoSlots(), { ed.seekTo(it.start + it.clips.first().dur / 2) },
                { id, a -> ed.live(ed.project.withAutoSlots().replaceMediaSlot(id, a).project.dropAutoSlots()); ed.commit(); ed.checkMissing() },
                { id, o -> ed.live(ed.project.withAutoSlots().setSlotOffset(id, o).dropAutoSlots()) },
                { ed.commit() })
        }
    }
}
