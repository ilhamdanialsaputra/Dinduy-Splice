@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.rememberAsyncImagePainter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.*

/* =====================================================================================
 * Editor.kt — state editor, stage (preview), timeline, dock, layout halaman editor.
 * Inspector, curve, transition, canvas, export ada di Inspector.kt.
 * Semua mutasi project lewat EditorState (immutable Project + History snapshot).
 * ===================================================================================== */

val RT = 36.dp   // tinggi ruler + jarak ke baris pertama
val RH = 60.dp   // tinggi baris (52 clip + 8 jarak)
val CH = 52.dp   // tinggi clip

sealed interface Sel { val id: String }
data class ClipSel(override val id: String) : Sel
data class JoinSel(override val id: String) : Sel

class DragUi(val id: String, val ox: Float, val oy: Float, val slot: Place?)
class PanelSpec(val frac: Float = .46f, val onClose: () -> Unit = {}, val fromDock: Boolean = false, val content: @Composable () -> Unit)
class SubSpec(val onClose: () -> Unit, val bigBefore: Boolean, val content: @Composable () -> Unit)

enum class HitKind { None, Ruler, Join, Handle, Kd, Clip }
class Hit(val kind: HitKind, val clip: Clip? = null, val side: Char = 'r', val kfT: Double = 0.0)

class EditorState(val app: AppState, first: Project) {
    val hist = History(first)
    var project by mutableStateOf(first); private set
    var t by mutableDoubleStateOf(0.0); private set
    var playing by mutableStateOf(false); private set
    var sel by mutableStateOf<Sel?>(null)
    /** id klip yang sedang di-inspeksi. Selama non-null, stage & timeline hanya boleh menyentuh klip ini (fokus). */
    var lockId by mutableStateOf<String?>(null)
    var pps by mutableFloatStateOf(80f)
    var sy by mutableFloatStateOf(0f)
    var menu by mutableStateOf(false)
    var canUndo by mutableStateOf(false); var canRedo by mutableStateOf(false)
    var missing by mutableStateOf<Set<String>>(emptySet())
    var snapLine by mutableStateOf<Double?>(null)
    var drag by mutableStateOf<DragUi?>(null)
    var guideV by mutableStateOf(false); var guideH by mutableStateOf(false)
    var tlHpx by mutableIntStateOf(0)
    var hap: Haptics = Haptics(null)

    var panel by mutableStateOf<PanelSpec?>(null)
    val subs = mutableStateListOf<SubSpec>()
    var panelBig by mutableStateOf(false)
    var tlWpx by mutableIntStateOf(1080)
    var panelDragDp by mutableStateOf<Float?>(null)
    /** lebar (dp) capsule clip di dock; dipakai sheet supaya bisa mengembang (morph) tepat dari capsule itu */
    var dockW by mutableFloatStateOf(0f)

    val painter = Painter()
    val audio = AudioSync(app.ctx)
    val engine = PreviewEngine(app.ctx, audio)
    var glFailed by mutableStateOf(false)
    /** stage GL sudah menggambar frame pertamanya: preview terbang boleh memudar tanpa membuka lubang kosong */
    var stageLive by mutableStateOf(false)
    private val scope get() = app.scope
    private var playJob: Job? = null; private var animJob: Job? = null; private var flingJob: Job? = null

    init {
        engine.onFail = { android.os.Handler(android.os.Looper.getMainLooper()).post { glFailed = true } }
        engine.onFirstFrame = { stageLive = true }
        checkMissing()
    }

    fun dur() = project.dur()
    fun clipOf(id: String?): Clip? = id?.let { project.find(it)?.c }
    val selClip: Clip? get() = (sel as? ClipSel)?.let { clipOf(it.id) }
    private val st get() = app.settings

    fun checkMissing() {
        val bad = verifyMedia(project); missing = bad
        project.tracks.forEach { tr -> tr.clips.forEach { c -> val pth = c.m?.path; if (c.m != null && c.m.kind != "sample" && pth != null) { app.preview.mark(pth, c.id !in bad); engine.markMissing(pth, c.id !in bad) } } }
        engine.ensureProxies(project)
        if (bad.isNotEmpty()) Toasts.show(if (bad.size == 1) "1 clip lost its source file" else "${bad.size} clips lost their source files")
    }

    /* ---------- history ---------- */
    fun commit() {
        val p = sortNorm(project)
        if (p.copy(ts = hist.last.ts) == hist.last) { project = p; return }
        val q = p.copy(ts = System.currentTimeMillis())
        hist.push(q); project = q; canUndo = hist.canUndo; canRedo = hist.canRedo; persist()
        t = t.coerceIn(0.0, dur())
    }
    private var saveJob: Job? = null
    fun persist() { saveJob?.cancel(); saveJob = scope.launch { delay(350); val p = project; runCatching { app.repo.save(p) } } }
    private fun persistNow() { saveJob?.cancel(); val p = project; scope.launch { runCatching { app.repo.save(p) } } }
    private fun restored(p: Project) {
        project = p; canUndo = hist.canUndo; canRedo = hist.canRedo
        val s = sel; if (s != null && project.find(s.id) == null) sel = null
        t = t.coerceIn(0.0, dur()); persist()
    }
    fun undo() { hist.undo()?.let { restored(it); Toasts.show("Undone"); hap.tick() } }
    fun redo() { hist.redo()?.let { restored(it); Toasts.show("Redone"); hap.tick() } }
    fun live(p: Project) { project = p }

    /* ---------- time / playback ---------- */
    fun seekTo(v: Double) { t = v.coerceIn(0.0, dur()) }
    fun seekFrame(v: Double) { val f = project.fps.coerceAtLeast(1); t = (Math.round(v.coerceIn(0.0, dur()) * f) / f.toDouble()).coerceIn(0.0, dur()) }
    fun touchStart() { animJob?.cancel(); flingJob?.cancel(); if (playing) pause() }
    fun animT(target: Double) {
        animJob?.cancel(); if (playing) pause()
        val to = target.coerceIn(0.0, dur()).toFloat()
        animJob = scope.launch { Animatable(t.toFloat()).animateTo(to, spring(.876f, 220f)) { seekTo(value.toDouble()) } }
    }
    fun play() {
        if (dur() <= 0.0) return
        animJob?.cancel(); if (t >= dur() - .02) t = 0.0
        playing = true
        engine.play(project, t)
        playJob = scope.launch {
            while (playing) {
                // master clock: waktu dibaca dari clock engine (mulai setelah audio siap), bukan diakumulasi per frame
                val nt = androidx.compose.runtime.withFrameNanos { ns -> if (engine.clock.running) engine.clock.now(ns) else -1.0 }
                if (nt < 0.0) continue
                val d = dur()
                if (nt >= d) {
                    if (st.loop && d > 0) { t = 0.0; engine.play(project, 0.0); continue }
                    seekTo(d); pause(); break
                }
                seekTo(nt)
                if (glFailed) app.preview.warm(project, nt + .1)
            }
        }
    }
    fun pause() {
        val was = playing
        playing = false; playJob?.cancel()
        val c = engine.pause()
        if (was && c != null) seekTo(c)
    }
    fun onBackground() { if (playing) pause(); engine.hold() }
    fun onForeground() { engine.unhold() }
    fun toggle() { if (playing) pause() else play() }
    fun fling(v0: Double) {
        if (abs(v0) < .15) return
        flingJob?.cancel()
        flingJob = scope.launch {
            var v = v0; var last = androidx.compose.runtime.withFrameNanos { it }
            while (true) {
                val now = androidx.compose.runtime.withFrameNanos { it }; val dt = min(.05, (now - last) / 1e9); last = now
                seekTo(t + v * dt); v *= exp(-dt * 4.2)
                if (abs(v) < .05 || (t <= 0 && v < 0) || (t >= dur() && v > 0)) break
            }
        }
    }
    fun dispose() { pause(); animJob?.cancel(); flingJob?.cancel(); audio.release(); engine.release(); persistNow(); app.preview.releaseDecoders() }

    /* ---------- props / keyframes ---------- */
    fun setProp(id: String, k: String, v: Double) { project = project.mapClip(id) { setPropAt(it, k, v, t) } }
    fun modify(id: String, f: (Clip) -> Clip) { project = project.mapClip(id, f) }
    fun toggleKey(id: String, k: String) {
        val c = clipOf(id) ?: return; val tl2 = t - c.start
        if (tl2 < -.001 || tl2 > c.dur + .001) { Toasts.show("Move the playhead inside this clip"); return }
        project = project.mapClip(id) { toggleKeyProp(it, k, tl2) }; hap.click(); commit()
    }
    fun keyNow(id: String) { project = project.mapClip(id) { keyHere(it, t) }; hap.click(); commit() }
    fun allKf(c: Clip): List<Double> = kfTimes(c).map { r3(c.start + it) }.sorted()

    /* ---------- actions ---------- */
    fun addClip(c: Clip, mode: String) { project = placeNew(project, c, mode); commit(); sel = ClipSel(c.id); hap.confirm() }
    fun addText() { val c = cText("Your text", t, 3.0); addClip(c, "overlay"); openInspector(this, c.id, tab = 1, focus = true, fromDock = false) }
    fun addShape() { val c = cShape("cookie", t, 3.0).let { it.copy(sh = it.sh!!.copy(fill = PAL[(Math.random() * 8).toInt()])) }; addClip(c, "overlay") }
    fun addAssets(list: List<Asset>) {
        val (np, lastId) = insertAtPlayhead(project, list, t)
        project = np; commit(); lastId?.let { sel = ClipSel(it) }
        Toasts.show(if (list.size > 1) "${list.size} clips inserted" else "Inserted at playhead"); hap.confirm(); checkMissing()
    }
    fun split() {
        val r = splitClip(project, t, (sel as? ClipSel)?.id)
        if (r == null) { Toasts.show("Move the playhead over a clip to split"); return }
        project = r.first; commit(); sel = ClipSel(r.second); Toasts.show("Split"); hap.heavy()
    }
    fun duplicate() { val id = (sel as? ClipSel)?.id ?: return; val r = dupClip(project, id) ?: return; project = r.first; commit(); sel = ClipSel(r.second); Toasts.show("Duplicated"); hap.confirm() }
    fun deleteSel() {
        val id = (sel as? ClipSel)?.id ?: return
        project = project.copy(tracks = project.tracks.map { tr -> tr.copy(clips = tr.clips.filter { it.id != id }) }); sel = null; commit(); hap.heavy(); Toasts.show("Clip deleted")
    }
    fun removeTransition() { val id = sel?.id ?: return; project = project.mapClip(id) { it.copy(trans = null) }; commit(); Toasts.show("Transition removed") }
    fun rename(n: String) { project = project.copy(name = n.trim().ifBlank { "Untitled" }); commit() }

    /* ---------- panel ---------- */
    fun openPanel(spec: PanelSpec) { if (panel != null) closePanel(); if (playing) pause(); menu = false; panelBig = false; panelDragDp = null; panel = spec }
    fun closePanel() { val p = panel ?: return; while (subs.isNotEmpty()) subs.removeAt(subs.lastIndex).onClose(); panel = null; panelDragDp = null; p.onClose() }
    fun panelSub(onClose: () -> Unit = {}, content: @Composable () -> Unit) { subs.add(SubSpec(onClose, panelBig, content)); panelBig = true; panelDragDp = null }
    fun panelBack() { if (subs.isEmpty()) return; val r = subs.removeAt(subs.lastIndex); r.onClose(); panelBig = r.bigBefore; panelDragDp = null }
    fun back(): Boolean { if (menu) { menu = false; return true }; if (subs.isNotEmpty()) { panelBack(); return true }; if (panel != null) { closePanel(); return true }; return false }

    /* ---------- snapping ---------- */
    private fun snapPts(ex: String?): List<Double> {
        val a = arrayListOf(t, 0.0); project.tracks.forEach { tr -> tr.clips.forEach { c -> if (c.id != ex) { a.add(c.start); a.add(c.start + c.dur) } } }; return a
    }
    private fun snapTime(ts: Double, c: Clip): Pair<Double, Double?> {
        if (!st.snap) return ts to null
        val th = 10.0 / pps; var best: Pair<Double, Double?>? = null; var bd = th
        for (p in snapPts(c.id)) {
            var d = abs(ts - p); if (d < bd) { bd = d; best = p to p }
            d = abs(ts + c.dur - p); if (d < bd) { bd = d; best = (p - c.dur) to p }
        }
        return best ?: (ts to null)
    }
    private fun snapEdge(tt: Double, c: Clip): Pair<Double, Double?> {
        if (!st.snap) return tt to null
        val th = 10.0 / pps; var best: Pair<Double, Double?>? = null; var bd = th
        for (p in snapPts(c.id)) { val d = abs(tt - p); if (d < bd) { bd = d; best = p to p } }
        return best ?: (tt to null)
    }
    private fun showSnap(line: Double?) { if (line != null && line != snapLine) hap.tick(); snapLine = line }

    /* ---------- timeline hit-test ---------- */
    fun maxSyPx(d: Float): Float = max(0f, (project.tracks.size * RH.value + 16f - (tlHpx / d - RT.value)) * d)
    fun hit(x: Float, y: Float, w: Float, d: Float): Hit {
        if (y < 30f * d) return Hit(HitKind.Ruler)
        val ppsPx = pps * d; val phX = w / 2
        fun xOf(time: Double) = phX + ((time - t) * ppsPx).toFloat()
        project.tracks.forEachIndexed { ti, tr ->
            val top = (RT.value + ti * RH.value) * d - sy
            tr.clips.forEachIndexed { ci, c ->
                val p = tr.clips.getOrNull(ci - 1)
                if (p != null && adj(p, c)) { val jx = xOf(c.start); if (abs(x - jx) <= 14 * d && y >= top + 13 * d && y <= top + 39 * d) return Hit(HitKind.Join, c) }
            }
        }
        project.tracks.forEachIndexed { ti, tr ->
            val top = (RT.value + ti * RH.value) * d - sy
            if (y < top || y > top + CH.value * d) return@forEachIndexed
            tr.clips.forEach { c ->
                val x0 = xOf(c.start); val x1 = xOf(c.start + c.dur)
                if (x < x0 || x > x1) return@forEach
                val selected = (sel as? ClipSel)?.id == c.id
                if (selected) { if (x - x0 <= 22 * d) return Hit(HitKind.Handle, c, 'l'); if (x1 - x <= 22 * d) return Hit(HitKind.Handle, c, 'r') }
                if (y >= top + (CH.value - 28f) * d) for (kt in kfTimes(c)) { val kx = x0 + (x1 - x0) * (kt / c.dur).toFloat(); if (abs(x - kx) <= 16 * d) return Hit(HitKind.Kd, c, kfT = kt) }
                return Hit(HitKind.Clip, c)
            }
        }
        return Hit(HitKind.None)
    }
    fun tap(h: Hit, x: Float, w: Float, d: Float) {
        val lk = lockId; if (lk != null && h.kind != HitKind.Ruler && h.clip?.id != lk) return
        when (h.kind) {
            HitKind.Ruler -> animT(t + (x - w / 2) / (pps * d))
            HitKind.Kd -> { sel = ClipSel(h.clip!!.id); animT(h.clip.start + h.kfT) }
            HitKind.Join -> { sel = JoinSel(h.clip!!.id); hap.click() }
            HitKind.Clip, HitKind.Handle -> { sel = ClipSel(h.clip!!.id); hap.click() }
            HitKind.None -> sel = null
        }
    }

    /* ---------- clip drag (long press) ---------- */
    private var dClip: Clip? = null; private var dTi0 = 0; private var dStart0 = 0.0; private var dGrab = 0.0; private var dPy0 = 0f
    private var dPlace: Place? = null; private var curX = 0f; private var curY = 0f; private var curW = 1f; private var curD = 1f
    fun dragStart(id: String, px: Float, py: Float, w: Float, d: Float) {
        if (lockId != null && lockId != id) return
        val f = project.find(id) ?: return; sel = ClipSel(id); hap.heavy()
        dClip = f.c; dTi0 = f.ti; dStart0 = f.c.start; dGrab = t + (px - w / 2) / (pps * d) - f.c.start; dPy0 = py; dPlace = null
        dragMove(px, py, w, d)
    }
    fun dragMove(px: Float, py: Float, w: Float, d: Float) {
        val c = dClip ?: return; curX = px; curY = py; curW = w; curD = d
        val ts = max(0.0, t + (px - w / 2) / (pps * d) - dGrab); val sn = snapTime(ts, c); val tsn = max(0.0, sn.first); showSnap(sn.second)
        val n = project.tracks.size; val ry = py / d - RT.value + sy / d
        var newRow: String? = null; var ri = floor(ry / RH.value).toInt()
        if (ry < -12) newRow = "top" else if (ry > n * RH.value + 4) newRow = "bottom"
        ri = ri.coerceIn(0, max(0, n - 1))
        val pl = if (newRow == null && ri != dTi0) Place(ti = ri, start = tsn, swap = true) else resolvePlace(project, c, ri, tsn, newRow)
        dPlace = pl
        drag = DragUi(c.id, ((ts - dStart0) * pps * d).toFloat(), py - dPy0, pl)
    }
    fun dragAuto() {
        if (dClip == null) return
        val edge = 48f * curD; var dir = 0f
        if (curX < edge) dir = -(edge - curX) / edge else if (curX > curW - edge) dir = (curX - (curW - edge)) / edge
        if (dir != 0f) { seekTo(t + dir * (420.0 / pps) / 60); dragMove(curX, curY, curW, curD) }
    }
    fun dragAbort() { dClip = null; drag = null; snapLine = null }
    fun dragEnd() {
        val c = dClip ?: return; val pl = dPlace ?: Place(ti = dTi0, start = dStart0)
        dClip = null; drag = null; snapLine = null
        project = dropClip(project, c.id, dTi0, pl); commit(); hap.confirm()
    }

    /* ---------- trim ---------- */
    private var tId = ""; private var tSide = 'r'; private var tStart = 0.0; private var tDur = 0.0; private var tIn = 0.0
    private var tPrev: Clip? = null; private var tNext: Clip? = null
    fun trimInit(id: String, side: Char) {
        val f = project.find(id) ?: return; tId = id; tSide = side; tStart = f.c.start; tDur = f.c.dur; tIn = f.c.inn
        val tr = project.tracks[f.ti]; tPrev = tr.clips.getOrNull(f.ci - 1); tNext = tr.clips.getOrNull(f.ci + 1); hap.tick()
    }
    fun trimMove(dxPx: Float, d: Float) {
        val c = clipOf(tId) ?: return; val dt = dxPx / (pps * d)
        if (tSide == 'r') {
            val sn = snapEdge(tStart + tDur + dt, c); showSnap(sn.second); val nd = sn.first - tStart
            val mx = if (c.type == "media") (c.m!!.srcDur - c.inn) / c.speed else 3600.0
            val lim = tNext?.let { it.start - tStart } ?: Double.POSITIVE_INFINITY
            val hi = max(.2, min(mx, lim)); val nd2 = r3(min(max(nd, .2), hi))
            modify(tId) { it.copy(dur = nd2) }
        } else {
            val sn = snapEdge(tStart + dt, c); showSnap(sn.second)
            val endF = tStart + tDur; val minS = tPrev?.let { it.start + it.dur } ?: 0.0; val bk = if (c.type == "media") tIn / c.speed else Double.POSITIVE_INFINITY
            val lo = min(max(minS, tStart - bk), endF - .2); val hi = endF - .2
            val ns = min(max(sn.first, lo), hi)
            modify(tId) { it.copy(start = r3(ns), dur = r3(endF - ns), inn = if (it.type == "media") max(0.0, tIn + (ns - tStart) * it.speed) else it.inn) }
        }
    }
    fun trimEnd() { snapLine = null; commit() }

    /* ---------- stage ---------- */
    fun pick(px: Float, py: Float, g: StageGeo, only: String? = null): Layer? {
        val p = project; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        val lx0 = (px - g.cx) / g.k; val ly0 = (py - g.cy) / g.k
        for (l in renderFrame(p, t).sortedByDescending { it.z }) {
            if (only != null && l.c.id != only) continue
            val (bw, bh) = painter.boxOf(l, W, H)
            val x = lx0 - (l.x + l.dx).toFloat(); val y = ly0 - (l.y + l.dy).toFloat()
            val a = -Math.toRadians(l.r + l.dr); val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
            val rx = x * cs - y * sn; val ry = x * sn + y * cs; val sc = (l.s * l.sm).toFloat().coerceAtLeast(1e-4f)
            if (abs(rx / sc) <= bw / 2 && abs(ry / sc) <= bh / 2) return l
        }
        return null
    }
    fun layerOf(id: String): Layer? = renderFrame(project, t).firstOrNull { it.c.id == id }
}

class StageGeo(val k: Float, val cx: Float, val cy: Float)
fun stageGeo(p: Project, w: Float, h: Float, pad: Float) = StageGeo(min((w - pad * 2) / p.canvas.w, (h - pad * 2) / p.canvas.h).coerceAtLeast(1e-4f), w / 2, h / 2)

/* ================= stage ================= */

@Composable
fun StageView(ed: EditorState, modifier: Modifier) {
    val c = MaterialTheme.colorScheme; val app = ed.app; val painter = ed.painter
    val cv = ed.project.canvas
    val aw by animateFloatAsState(cv.w.toFloat(), tween(480, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "aw")
    val ah by animateFloatAsState(cv.h.toFloat(), tween(480, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "ah")
    val primary = c.primary; val tertiary = c.tertiary; val onPrimary = c.onPrimary
    val stageFrames = app.stageFrames
    val dn = LocalDensity.current.density
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // tinggi terbesar yang pernah dipakai stage: TextureView/GL SELALU diukur sebesar ini, jadi tidak di-resize tiap frame saat sheet beranimasi
    val fullH = remember { mutableIntStateOf(0) }
    // Geometri stage (tinggi yang dipakai untuk memusatkan & menskala kanvas). Saat sheet sedang ditarik jari, geometri DIBEKUKAN:
    // stage hanya terpotong halus dari bawah (tanpa re-layout / update GL tiap frame = tanpa getar). Begitu dilepas, ia menyusul dengan mulus.
    val geoH = remember { Animatable(0f) }; val catchUp = remember { mutableStateOf(false) }
    val dragging = ed.panelDragDp != null
    LaunchedEffect(box.height, dragging) {
        if (dragging) { catchUp.value = true; return@LaunchedEffect }
        val tg = box.height.toFloat()
        if (geoH.value <= 0f || !catchUp.value) geoH.snapTo(tg)
        else { geoH.animateTo(tg, tween(240, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))); if (abs(geoH.value - box.height) < 1f) catchUp.value = false }
    }
    val gh = { if (geoH.value > 0f) geoH.value else box.height.toFloat() }
    LaunchedEffect(ed) {
        launch { snapshotFlow { ed.project }.collect { ed.engine.setProject(it) } }
        launch { snapshotFlow { ed.t }.collect { ed.engine.setPausedT(it) } }
        launch {
            snapshotFlow { StageKey(box.width, gh().roundToInt(), ed.project.canvas.w, ed.project.canvas.h, aw, ah) }.collect { kk ->
                val gg = stageGeo(ed.project, kk.w.toFloat(), kk.h.toFloat(), 18f * dn)
                ed.engine.setStage(gg.k, gg.cx, gg.cy, kk.aw, kk.ah)
            }
        }
    }
    val hostCtx = androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(ed) {
        val lc = findComponentActivity(hostCtx)?.lifecycle
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> ed.onBackground()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> ed.onForeground()
                else -> {}
            }
        }
        lc?.addObserver(obs)
        onDispose { lc?.removeObserver(obs) }
    }
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(c.surfaceContainer).onSizeChanged { box = it; if (it.height > fullH.intValue) fullH.intValue = it.height }) {
        Box(Modifier.fillMaxWidth().layout { mea, cc ->
            val h = max(cc.maxHeight, fullH.intValue)
            val pl = mea.measure(androidx.compose.ui.unit.Constraints.fixed(cc.maxWidth, h))
            layout(cc.maxWidth, cc.maxHeight) { pl.place(0, 0) }
        }) {
        // GL stage; saat preview terbang dari/ke kartu, disembunyikan dan baru muncul begitu tiba
        if (!ed.glFailed) androidx.compose.ui.viewinterop.AndroidView(
            factory = { cx -> android.view.TextureView(cx).apply { isOpaque = false; surfaceTextureListener = ed.engine.listener } },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = MorphHub.stageAlpha() },
        )
        Canvas(Modifier.fillMaxSize().stageInput(ed) { androidx.compose.ui.unit.IntSize(box.width, gh().roundToInt()) }) {
            if (ed.glFailed) { app.preview.version.intValue; app.thumbs.version.intValue } // fallback CPU: frame baru siap -> gambar ulang
            // saat preview terbang dari/ke kartu, stage disembunyikan dan baru muncul begitu tiba (gambar yang sama => tanpa lompatan)
            val rv = MorphHub.stageAlpha()
            val p = ed.project; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
            val sid = (ed.sel as? ClipSel)?.id
            val needScene = ed.glFailed || sid != null
            val t = if (needScene) ed.t else 0.0
            val vw0 = if (box.width > 0) box.width.toFloat() else size.width; val vh0 = if (box.height > 0) gh() else size.height
            val g = stageGeo(p, vw0, vh0, 18.dp.toPx()); val k = g.k
            val layers: List<Layer> = if (needScene) renderFrame(p, t) else emptyList()
            if (ed.glFailed && rv > .01f) drawIntoCanvas { cvs ->
                val n = cvs.nativeCanvas; if (rv < .999f) n.saveLayerAlpha(0f, 0f, size.width, size.height, (rv * 255).toInt()) else n.save()
                n.save(); n.translate(g.cx, g.cy); n.scale(k, k)
                n.clipRect(-aw / 2, -ah / 2, aw / 2, ah / 2); n.translate(-W / 2, -H / 2)
                painter.draw(n, p, t, stageFrames, layers = layers); n.restore(); n.restore()
            }
            if (LocalSettingsGuides(app)) {
                val gw = 2.dp.toPx()
                if (ed.guideV) drawRect(tertiary, Offset(g.cx - gw / 2, g.cy - H * k / 2), Size(gw, H * k))
                if (ed.guideH) drawRect(tertiary, Offset(g.cx - W * k / 2, g.cy - gw / 2), Size(W * k, gw))
            }
            val l = if (sid != null) layers.firstOrNull { it.c.id == sid } else null
            if (l != null) {
                val (bw, bh) = painter.boxOf(l, W, H); val ww = bw * l.s.toFloat() * k; val hh = bh * l.s.toFloat() * k
                withTransform({ translate(g.cx + l.x.toFloat() * k, g.cy + l.y.toFloat() * k); rotate(l.r.toFloat(), Offset.Zero) }) {
                    drawRoundRect(primary, Offset(-ww / 2, -hh / 2), Size(ww, hh), CornerRadius(8.dp.toPx()), style = Stroke(2.5.dp.toPx()))
                    val hc = Offset(ww / 2, hh / 2); drawCircle(primary, 17.dp.toPx(), hc)
                    val a = 6.dp.toPx(); val sw = 2.dp.toPx()
                    drawLine(onPrimary, hc + Offset(-a, -a), hc + Offset(a, a), sw, StrokeCap.Round)
                    drawLine(onPrimary, hc + Offset(a, a), hc + Offset(a - 5.dp.toPx(), a), sw, StrokeCap.Round); drawLine(onPrimary, hc + Offset(a, a), hc + Offset(a, a - 5.dp.toPx()), sw, StrokeCap.Round)
                    drawLine(onPrimary, hc + Offset(-a, -a), hc + Offset(-a + 5.dp.toPx(), -a), sw, StrokeCap.Round); drawLine(onPrimary, hc + Offset(-a, -a), hc + Offset(-a, -a + 5.dp.toPx()), sw, StrokeCap.Round)
                }
            }
        }
        }
        val empty = ed.project.tracks.isEmpty(); val es by animateFloatAsState(if (empty) 1f else 0f, LocalMotion.current.bounce(2), label = "empty")
        Column(Modifier.align(Alignment.Center).graphicsLayer { scaleX = es; scaleY = es }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Ic(Icons.Rounded.Movie, tint = c.onSurfaceVariant, size = 40.dp); Text("Your canvas is empty", color = c.onSurfaceVariant, fontWeight = FontWeight(650), fontSize = 15.sp)
        }
    }
}

private fun LocalSettingsGuides(app: AppState) = app.settings.guides

private data class StageKey(val w: Int, val h: Int, val cw: Int, val ch: Int, val aw: Float, val ah: Float)

private fun findComponentActivity(c: android.content.Context): androidx.activity.ComponentActivity? {
    var cur: android.content.Context = c
    while (true) {
        if (cur is androidx.activity.ComponentActivity) return cur
        cur = (cur as? android.content.ContextWrapper)?.baseContext ?: return null
    }
}

fun Modifier.stageInput(ed: EditorState, vis: () -> androidx.compose.ui.unit.IntSize): Modifier = pointerInput(ed) {
    var lastTapId: String? = null; var lastTapMs = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dn = density; val vs = vis().let { if (it.width > 0 && it.height > 0) it else size }; val g = stageGeo(ed.project, vs.width.toFloat(), vs.height.toFloat(), 18f * dn); val k = g.k
        val x0 = down.position.x; val y0 = down.position.y; val slop = 4f * dn
        val st = ed.app.settings
        val lock = ed.lockId
        val sc0 = ed.selClip
        // handle?
        var mode = "bg"; var cid: String? = null
        var s0 = 0.0; var r0 = 0.0; var px0 = 0.0; var py0 = 0.0; var cx = 0f; var cy = 0f; var L0 = 1f; var A0 = 0f
        var pinchD0 = 1f; var pinchA0 = 0f; var pinchMx = 0f; var pinchMy = 0f
        var moved = false; var sx = false; var sy = false
        fun capture(c: Clip) { val tl = (ed.t - c.start).coerceIn(0.0, c.dur); s0 = evalProp(c, "s", tl); r0 = evalProp(c, "r", tl); px0 = evalProp(c, "x", tl); py0 = evalProp(c, "y", tl) }
        if (sc0 != null) {
            val l = ed.layerOf(sc0.id)
            if (l != null) {
                val W = ed.project.canvas.w.toFloat(); val H = ed.project.canvas.h.toFloat(); val (bw, bh) = ed.painter.boxOf(l, W, H)
                val a = Math.toRadians(l.r); val lx = bw / 2 * l.s.toFloat() * k; val ly = bh / 2 * l.s.toFloat() * k
                val hx = g.cx + l.x.toFloat() * k + (lx * cos(a) - ly * sin(a)).toFloat(); val hy = g.cy + l.y.toFloat() * k + (lx * sin(a) + ly * cos(a)).toFloat()
                if (hypot(x0 - hx, y0 - hy) <= 30f * dn) {
                    mode = "h"; cid = sc0.id; cx = g.cx + l.x.toFloat() * k; cy = g.cy + l.y.toFloat() * k
                    L0 = hypot(x0 - cx, y0 - cy).coerceAtLeast(1f); A0 = atan2(y0 - cy, x0 - cx); capture(sc0)
                }
            }
        }
        if (mode == "bg") {
            // mode fokus (inspektur terbuka): hanya klip yang sedang diinspeksi yang bisa disentuh; objek lain 'tembus'
            val l = ed.pick(x0, y0, g, lock)
            if (l != null) { cid = l.c.id; val sel = ed.sel; if (sel == null || sel !is ClipSel || sel.id != l.c.id) ed.sel = ClipSel(l.c.id); mode = "mv"; ed.clipOf(cid)?.let { capture(it) } }
        }
        while (true) {
            val ev = awaitPointerEvent(); val pressed = ev.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                val c = ed.selClip
                if (c != null) {
                    if (mode != "pinch") {
                        mode = "pinch"; cid = c.id; capture(c)
                        pinchD0 = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y).coerceAtLeast(1f)
                        pinchA0 = atan2(pressed[1].position.y - pressed[0].position.y, pressed[1].position.x - pressed[0].position.x)
                        pinchMx = (pressed[0].position.x + pressed[1].position.x) / 2; pinchMy = (pressed[0].position.y + pressed[1].position.y) / 2
                    }
                    val a = pressed[0].position; val b = pressed[1].position
                    val d = hypot(a.x - b.x, a.y - b.y).coerceAtLeast(1f); val an = atan2(b.y - a.y, b.x - a.x)
                    ed.setProp(c.id, "s", (s0 * d / pinchD0).coerceIn(.02, 30.0)); ed.setProp(c.id, "r", r0 + (an - pinchA0) * 180 / PI)
                    ed.setProp(c.id, "x", px0 + ((a.x + b.x) / 2 - pinchMx) / k); ed.setProp(c.id, "y", py0 + ((a.y + b.y) / 2 - pinchMy) / k)
                    ev.changes.forEach { it.consume() }
                }
                continue
            }
            if (mode == "pinch") { if (pressed.isEmpty()) { ed.commit(); break } else continue }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            val px = ch.position.x; val py = ch.position.y; val dx = px - x0; val dy = py - y0
            if (!ch.pressed) {
                ed.guideV = false; ed.guideH = false
                when (mode) {
                    "mv" -> if (moved) ed.commit() else if (lock == null) { val now = SystemClock.uptimeMillis(); if (lastTapId == cid && now - lastTapMs < 320 && cid != null) { openInspector(ed, cid); lastTapId = null } else { lastTapId = cid; lastTapMs = now } }
                    "h" -> ed.commit()
                    "bg" -> if (!moved && lock == null) ed.sel = null
                }
                break
            }
            when (mode) {
                "mv" -> {
                    if (!moved && hypot(dx, dy) < slop) { continue }
                    moved = true; var nx = px0 + dx / k; var ny = py0 + dy / k; var snx = false; var sny = false
                    if (st.snap) { val th = 9.0 / k; if (abs(nx) < th) { nx = 0.0; snx = true }; if (abs(ny) < th) { ny = 0.0; sny = true } }
                    if (st.guides) { ed.guideV = snx; ed.guideH = sny }
                    if ((snx && !sx) || (sny && !sy)) ed.hap.tick(); sx = snx; sy = sny
                    ed.setProp(cid!!, "x", nx); ed.setProp(cid, "y", ny); ch.consume()
                }
                "h" -> {
                    val L = hypot(px - cx, py - cy).coerceAtLeast(1f); val A = atan2(py - cy, px - cx); var r = r0 + (A - A0) * 180 / PI
                    if (st.snap) { val q = (r / 45).roundToInt() * 45; if (abs(r - q) < 4) r = q.toDouble() }
                    ed.setProp(cid!!, "s", (s0 * L / L0).coerceIn(.02, 30.0)); ed.setProp(cid, "r", r); moved = true; ch.consume()
                }
                "bg" -> if (hypot(dx, dy) > 6f * dn) moved = true
            }
        }
    }
}

/* ================= timeline ================= */

/** Waktu: satu pil kecil (sekarang di atas, total di bawah). Berubah bentuk + warna saat memutar. */
@Composable
fun TimeText(ed: EditorState, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val playing = ed.playing
    val bg by animateColorAsState(if (playing) c.tertiaryContainer else c.surfaceContainerHigh, tween(320), label = "tb")
    val fg by animateColorAsState(if (playing) c.onTertiaryContainer else c.onSurface, tween(320), label = "tf")
    val r by animateDpAsState(if (playing) 14.dp else 22.dp, androidx.compose.animation.core.spring(.5f, 380f), label = "tr")
    val fps = ed.project.fps
    fun short(v: Double) = fmtTc(v, fps).let { if (it.startsWith("00:")) it.substring(3) else it }
    val num = TextStyle(fontFeatureSettings = "tnum")
    Column(modifier.clip(RoundedCornerShape(r)).background(bg).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(short(ed.t), color = fg, style = num, fontSize = 16.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
        Text(short(ed.project.dur()), color = fg.copy(alpha = .62f), style = num, fontSize = 11.sp, fontWeight = FontWeight(650), maxLines = 1, softWrap = false)
    }
}

/** Tombol play/pause "karet": lebar, tinggi, dan radius memantul (spring rendah), menyempit saat ditekan, ikon morph play <-> pause. */
@Composable
fun PlayButton(on: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val w by animateDpAsState(if (pr) (if (on) 78.dp else 98.dp) else if (on) 62.dp else 86.dp, androidx.compose.animation.core.spring(.4f, 360f), label = "w")
    val h by animateDpAsState(if (pr) 48.dp else if (on) 58.dp else 56.dp, androidx.compose.animation.core.spring(.45f, 420f), label = "h")
    val r by animateDpAsState(if (pr) 14.dp else if (on) 22.dp else 30.dp, androidx.compose.animation.core.spring(.38f, 340f), label = "r")
    val bg by animateColorAsState(if (on) c.tertiary else c.primary, tween(320), label = "bg")
    val fg = if (on) c.surface else c.onPrimary
    val mp = remember { Animatable(if (on) 1f else 0f) }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(on) {
        launch { mp.animateTo(if (on) 1f else 0f, androidx.compose.animation.core.spring(.45f, 340f)) }
        pop.snapTo(.62f); pop.animateTo(1f, androidx.compose.animation.core.spring(.32f, 480f))
    }
    val pl = remember { arrayOf(arrayOf(floatArrayOf(8f, 5f), floatArrayOf(12.5f, 7.7f), floatArrayOf(12.5f, 16.3f), floatArrayOf(8f, 19f)), arrayOf(floatArrayOf(12.5f, 7.7f), floatArrayOf(19f, 12f), floatArrayOf(19f, 12f), floatArrayOf(12.5f, 16.3f))) }
    val pa = remember { arrayOf(arrayOf(floatArrayOf(7f, 5f), floatArrayOf(10.5f, 5f), floatArrayOf(10.5f, 19f), floatArrayOf(7f, 19f)), arrayOf(floatArrayOf(13.5f, 5f), floatArrayOf(17f, 5f), floatArrayOf(17f, 19f), floatArrayOf(13.5f, 19f))) }
    // wadah tetap supaya baris di sekitarnya tidak ikut bergeser saat tombol memantul
    Box(Modifier.size(100.dp, 60.dp), Alignment.Center) {
        Box(Modifier.size(w, h).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg).clickable(src, null) { onClick() }, Alignment.Center) {
            Canvas(Modifier.size(30.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = (1f - pop.value) * -25f }) {
                val k = size.width / 24f; val mm = mp.value.coerceIn(-.2f, 1.2f)
                for (i in 0..1) {
                    val path = Path()
                    for (j in 0..3) { val x = (pl[i][j][0] + (pa[i][j][0] - pl[i][j][0]) * mm) * k; val y = (pl[i][j][1] + (pa[i][j][1] - pl[i][j][1]) * mm) * k; if (j == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                    path.close(); drawPath(path, fg); drawPath(path, fg, style = Stroke(1.8f * k, join = StrokeJoin.Round))
                }
            }
        }
    }
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun fmtLabel(t: Double, fps: Int): String = fmtTc(t, fps).let { if (it.startsWith("00:")) it.substring(3) else it }

@Composable
fun Ruler(ed: EditorState, modifier: Modifier) {
    val c = MaterialTheme.colorScheme.onSurfaceVariant; val tm = rememberTextMeasurer()
    val style = remember(c) { TextStyle(color = c, fontSize = 10.sp, fontWeight = FontWeight(600)) }
    Canvas(modifier) {
        val w = size.width; val phX = w / 2; val ppsPx = ed.pps * density; val t = ed.t; val fps = ed.project.fps.coerceAtLeast(1); val fr = 1.0 / fps
        // (langkah mayor, jumlah subdivisi) -> semua tick selalu jatuh tepat di batas frame
        val steps = listOf(5 * fr to 5, 10 * fr to 5, 15 * fr to 3, 30 * fr to 6, 1.0 to 5, 2.0 to 4, 5.0 to 5, 10.0 to 5, 15.0 to 3, 30.0 to 6, 60.0 to 6, 120.0 to 4, 300.0 to 5)
        val (step, n) = steps.firstOrNull { it.first * ed.pps >= 72 } ?: steps.last(); val minor = step / n
        val t0 = t - phX / ppsPx; val t1 = t + (w - phX) / ppsPx
        var i = ceil(max(0.0, t0) / minor - 1e-6).toInt()
        val sw = 1.5.dp.toPx()
        while (i * minor <= t1) {
            val tt = i * minor; val x = (phX + (tt - t) * ppsPx).roundToInt() + .5f; val major = i % n == 0
            drawLine(c, Offset(x, (if (major) 15 else 21).dp.toPx()), Offset(x, 26.dp.toPx()), sw)
            if (major) drawTextSafe(tm, fmtLabel(tt, fps), Offset(x + 4.dp.toPx(), 4.dp.toPx()), style)
            i++
        }
    }
}

@Composable
fun ClipView(ed: EditorState, c: Clip, selected: Boolean, bad: Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val (bg, fg) = when (c.type) { "text" -> cs.tertiaryContainer to cs.onTertiaryContainer; "shape" -> cs.secondaryContainer to cs.onSecondaryContainer; else -> cs.primaryContainer to cs.onPrimaryContainer }
    val dn = LocalDensity.current.density
    val leftPx = (c.start * ed.pps * dn).roundToInt(); val fullPx = ((c.start + c.dur) * ed.pps * dn).roundToInt() - leftPx
    // Klip selalu memanjang linear sesuai zoom. Kalau lebarnya melewati batas layout Compose, hanya jendela di sekitar layar yang dibuat.
    val CHK = 50_000; val huge = fullPx > 200_000
    val win by remember(fullPx, leftPx, dn) { derivedStateOf { if (!huge) 0 else Math.floor((ed.t * ed.pps * dn - ed.tlWpx / 2.0 - leftPx) / CHK).toInt().coerceIn(0, fullPx / CHK) } }
    val winOff = if (!huge) 0 else max(0, (win - 1) * CHK)
    val wPx = (if (!huge) fullPx else min(fullPx, (win + 2) * CHK) - winOff).coerceAtLeast(2)
    val w = (wPx / dn).dp
    val ring by animateDpAsState(if (selected) 3.dp else 0.dp, m.bounce(1), label = "ring")
    val hw by animateDpAsState(if (selected) 22.dp else 0.dp, m.bounce(1), label = "hw")
    val kdS by animateDpAsState(if (selected) 13.dp else 9.dp, m.bounce(1), label = "kd")
    val shape = RoundedCornerShape(14.dp)
    val kfs = remember(c.kf) { kfTimes(c) }
    Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(winOff, 0) }.width(w).height(CH).graphicsLayer {
        val dg = ed.drag
        if (dg != null && dg.id == c.id) { translationX = dg.ox; translationY = dg.oy; scaleX = 1.05f; scaleY = 1.05f }
    }.clip(shape).background(bg)) {
        val mr = c.m
        if (mr != null && mr.kind == "sample") Box(Modifier.fillMaxSize().background(Color(oklch(.8, .09, mr.hue.toDouble()))))
        else if (mr != null && mr.thumb != null) {
            val painter = rememberAsyncImagePainter(File(mr.thumb))
            Canvas(Modifier.fillMaxSize()) {
                val ih = size.height; val isz = painter.intrinsicSize
                val tw = (if (isz.isSpecified && isz.height > 0f) ih * isz.width / isz.height else ih).coerceAtLeast(8f)
                // hanya gambar petak yang terlihat di layar (kunci supaya zoom-in tetap ringan)
                val viewL = ed.t * ed.pps * dn - ed.tlWpx / 2f - leftPx - winOff; val viewR = viewL + ed.tlWpx
                var i = max(0, (viewL / tw).toInt() - 1); val last = min(((size.width / tw).toInt() + 1), (viewR / tw).toInt() + 1)
                while (i <= last) { translate(i * tw, 0f) { with(painter) { draw(Size(tw, ih)) } }; i++ }
            }
        }
        if (bad) Box(Modifier.fillMaxSize().background(cs.errorContainer.copy(alpha = .75f)))
        val icon = when (c.type) { "text" -> Icons.Rounded.Title; "shape" -> Icons.Rounded.Category; else -> if (mr?.kind == "image") Icons.Rounded.Image else Icons.Rounded.Movie }
        val label = when (c.type) { "text" -> c.tx!!.text.replace("\n", " ").ifBlank { "Text" }; "shape" -> SHAPES[c.sh!!.shape]?.name ?: "Shape"; else -> c.name + (if (c.speed != 1.0) " · ${c.speed}x" else "") }
        if (w >= 60.dp) Row(Modifier.layout { mea, cs0 ->
                val pl = mea.measure(cs0.copy(maxWidth = (wPx - 12 * dn).roundToInt().coerceAtLeast(0)))
                val sticky = (ed.t * ed.pps * dn - ed.tlWpx / 2f - leftPx - winOff).toInt().coerceIn(0, max(0, (wPx - pl.width - 12 * dn).toInt()))
                layout(pl.width, pl.height) { pl.place(sticky + 6.dp.roundToPx(), 6.dp.roundToPx()) }
            }.height(20.dp).clip(RoundedCornerShape(10.dp)).background(cs.inverseSurface).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Ic(if (bad) Icons.Rounded.Warning else icon, tint = cs.inverseOnSurface, size = 13.dp)
            Text(if (bad) "Missing · $label" else label, Modifier.weight(1f, fill = false), color = cs.inverseOnSurface, fontSize = 11.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
        }
        val kc = if (selected) cs.tertiary else cs.primary
        Canvas(Modifier.fillMaxSize()) {
            val sz = kdS.toPx()
            for (kt in kfs) {
                if (kt < 0 || kt > c.dur) continue
                val x = (kt / c.dur).toFloat() * fullPx - winOff; if (x < -30f || x > size.width + 30f) continue; val y = size.height - (if (selected) 4 else 5).dp.toPx() - sz / 2
                withTransform({ translate(x, y); rotate(45f, Offset.Zero) }) { drawRoundRect(kc, Offset(-sz / 2, -sz / 2), Size(sz, sz), CornerRadius(2.5.dp.toPx())) }
            }
        }
        if (hw > 0.5.dp) {
            if (winOff == 0) Box(Modifier.align(Alignment.CenterStart).width(hw).fillMaxHeight().clip(RoundedCornerShape(14.dp, 0.dp, 0.dp, 14.dp)).background(cs.primary), Alignment.Center) { Box(Modifier.size(3.dp, 16.dp).clip(RoundedCornerShape(2.dp)).background(cs.onPrimary)) }
            if (winOff + wPx >= fullPx) Box(Modifier.align(Alignment.CenterEnd).width(hw).fillMaxHeight().clip(RoundedCornerShape(0.dp, 14.dp, 14.dp, 0.dp)).background(cs.primary), Alignment.Center) { Box(Modifier.size(3.dp, 16.dp).clip(RoundedCornerShape(2.dp)).background(cs.onPrimary)) }
        }
        if (ring > 0.dp) Box(Modifier.fillMaxSize().border(ring, cs.primary, shape))
    }
}

@Composable
fun Timeline(ed: EditorState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val d = LocalDensity.current.density
    val dragId by remember { derivedStateOf { ed.drag?.id } }
    LaunchedEffect(dragId) { if (dragId != null) while (true) { androidx.compose.runtime.withFrameNanos { it }; ed.dragAuto() } }
    val primary = cs.primary; val tertiary = cs.tertiary
    val playScale by animateFloatAsState(if (ed.playing) 1f else 0f, m.bounce(2), label = "pl")
    Box(modifier.clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainerLow).onSizeChanged { ed.tlHpx = it.height; ed.tlWpx = it.width }.timelineInput(ed)) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width / 2f - (ed.t * ed.pps * density).toFloat() }) {
            val p = ed.project; val sel = ed.sel
            p.tracks.forEachIndexed { ti, tr ->
                tr.clips.forEachIndexed { ci, c ->
                    if (c.id == dragId) return@forEachIndexed
                    key(c.id) {
                        Box(Modifier.offset { IntOffset((c.start * ed.pps * density).roundToInt(), ((RT.value + ti * RH.value) * density - ed.sy).roundToInt()) }) {
                            ClipView(ed, c, sel is ClipSel && sel.id == c.id, c.id in ed.missing)
                        }
                        val prev = tr.clips.getOrNull(ci - 1)
                        if (prev != null && adj(prev, c)) JoinChip(ed, c, ti, sel is JoinSel && sel.id == c.id)
                    }
                }
            }
            val dc = dragId?.let { id -> p.find(id) }
            if (dc != null) key(dc.c.id) {
                Box(Modifier.offset { IntOffset((dc.c.start * ed.pps * density).roundToInt(), ((RT.value + dc.ti * RH.value) * density - ed.sy).roundToInt()) }) { ClipView(ed, dc.c, true, dc.c.id in ed.missing) }
            }
            // slot indikator drop
            val dg = ed.drag
            if (dg?.slot != null) {
                val sl = dg.slot; val dur = p.find(dg.id)?.c?.dur ?: 1.0; val n = p.tracks.size
                val topDp = if (sl.newRow != null) (if (sl.newRow == "top") RT.value - 8 else RT.value + n * RH.value - 6) else RT.value + sl.ti * RH.value
                Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset((sl.start * ed.pps * density).roundToInt(), (topDp * density - ed.sy).roundToInt()) }.width((dur * ed.pps).coerceAtMost(240_000.0 / d).dp).height(if (sl.newRow != null) 6.dp else CH)
                    .drawBehind {
                        if (sl.newRow != null) drawRoundRect(tertiary, cornerRadius = CornerRadius(3.dp.toPx()))
                        else drawRoundRect(tertiary, cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14.dp.toPx(), 9.dp.toPx()))))
                    })
            }
            val sn = ed.snapLine
            if (sn != null) Box(Modifier.offset { IntOffset((sn * ed.pps * density).roundToInt() - 1.dp.roundToPx(), 0) }.width(2.dp).fillMaxHeight().background(tertiary))
        }
        if (ed.project.tracks.isEmpty()) Column(Modifier.align(Alignment.Center).padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Ic(Icons.Rounded.AddCircle, tint = cs.onSurfaceVariant); Text("Tap Add to place your first layer", color = cs.onSurfaceVariant, fontWeight = FontWeight(650), fontSize = 14.sp)
        }
        Ruler(ed, Modifier.fillMaxWidth().height(30.dp).background(cs.surfaceContainerLow))
        // playhead
        Box(Modifier.align(Alignment.TopCenter).width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(primary))
        Box(Modifier.align(Alignment.TopCenter).padding(top = 2.dp).graphicsLayer { scaleX = 1f - .3f * playScale; scaleY = 1f + .15f * playScale }.size(18.dp).clip(RoundedCornerShape((9 - 4 * playScale).dp)).background(primary))
    }
}

@Composable
private fun JoinChip(ed: EditorState, c: Clip, ti: Int, selected: Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val has = c.trans != null && c.trans.type != "none"
    val r by animateDpAsState(if (selected) 8.dp else 13.dp, m.bounce(1), label = "r"); val sc by animateFloatAsState(if (selected) 1.25f else 1f, m.bounce(1), label = "s")
    val bg = if (selected) cs.tertiary else if (has) cs.primary else cs.surfaceContainerHighest
    val fg = if (selected) cs.surface else if (has) cs.onPrimary else cs.onSurfaceVariant
    Box(Modifier.offset { IntOffset((c.start * ed.pps * density).roundToInt() - 13.dp.roundToPx(), ((RT.value + ti * RH.value + 13) * density - ed.sy).roundToInt()) }
        .graphicsLayer { scaleX = sc; scaleY = sc }.size(26.dp).clip(RoundedCornerShape(r)).background(bg), Alignment.Center) { Ic(if (has) Icons.Rounded.Animation else Icons.Rounded.Add, tint = fg, size = 16.dp) }
}

fun Modifier.timelineInput(ed: EditorState): Modifier = pointerInput(ed) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dn = density; val w = size.width.toFloat()
        ed.touchStart()
        val x0 = down.position.x; val y0 = down.position.y; val hit = ed.hit(x0, y0, w, dn); val slop = 8f * dn
        var mode = if (hit.kind == HitKind.Handle) "trim" else "down"
        if (mode == "trim") ed.trimInit(hit.clip!!.id, hit.side)
        val t0 = ed.t; val sy0 = ed.sy; val canLong = hit.kind == HitKind.Clip
        var lastX = x0; var lastMs = down.uptimeMillis; var vel = 0f; var pinchD0 = 1f; var pps0 = ed.pps
        while (true) {
            val rem = 280L - (SystemClock.uptimeMillis() - down.uptimeMillis)
            val ev = if (mode == "down" && canLong) { if (rem <= 0L) null else withTimeoutOrNull(rem) { awaitPointerEvent() } } else awaitPointerEvent()
            if (ev == null) { ed.dragStart(hit.clip!!.id, x0, y0, w, dn); mode = "drag"; continue }
            val pressed = ev.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                val dd = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y).coerceAtLeast(1f)
                if (mode != "pinch") { if (mode == "drag") ed.dragAbort(); if (mode == "trim") ed.trimEnd(); mode = "pinch"; pinchD0 = dd; pps0 = ed.pps }
                ed.pps = (pps0 * dd / pinchD0).coerceIn(14f, 2400f); ev.changes.forEach { it.consume() }; continue
            }
            if (mode == "pinch") { if (pressed.isEmpty()) break else continue }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            val px = ch.position.x; val py = ch.position.y; val dx = px - x0; val dy = py - y0
            if (!ch.pressed) {
                when (mode) {
                    "down" -> ed.tap(hit, x0, w, dn)
                    "scrub" -> ed.fling(-vel / (ed.pps * dn).toDouble())
                    "drag" -> ed.dragEnd()
                    "trim" -> ed.trimEnd()
                }
                break
            }
            if (mode == "down" && hypot(dx, dy) > slop) {
                val selClip = hit.kind == HitKind.Clip && (ed.sel as? ClipSel)?.id == hit.clip?.id
                mode = if (selClip) { ed.dragStart(hit.clip!!.id, x0, y0, w, dn); "drag" } else if (abs(dy) > abs(dx) * 1.3f && ed.maxSyPx(dn) > 0f) "vpan" else "scrub"
            }
            when (mode) {
                "scrub" -> { val now = ch.uptimeMillis; vel = .75f * vel + .25f * ((px - lastX) / max(1L, now - lastMs) * 1000f); lastX = px; lastMs = now; ed.seekFrame(t0 - dx / (ed.pps * dn)) }
                "vpan" -> ed.sy = (sy0 - dy).coerceIn(0f, ed.maxSyPx(dn))
                "drag" -> ed.dragMove(px, py, w, dn)
                "trim" -> ed.trimMove(dx, dn)
            }
            if (mode != "down") ch.consume()
        }
    }
}

/* ================= dock ================= */

@Composable
fun Dock(ed: EditorState, onMedia: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val sw = LocalConfiguration.current.screenWidthDp.dp
    val s = if (ed.menu) 1 else if (ed.sel is ClipSel) 2 else if (ed.sel is JoinSel) 3 else 0
    val tw = when (s) { 1 -> 244.dp; 2 -> minOf(sw - 32.dp, 392.dp); 3 -> minOf(sw - 32.dp, 300.dp); else -> 150.dp }
    val th = if (s == 1) 262.dp else 64.dp
    val rad = if (s == 1) 30.dp else 32.dp
    val w by animateDpAsState(tw, m.spatial(2), label = "w"); val h by animateDpAsState(th, m.spatial(2), label = "h")
    SideEffect { if (s >= 2) ed.dockW = tw.value }
    val bg by androidx.compose.animation.animateColorAsState(if (s >= 2) cs.surfaceContainerHigh else cs.primaryContainer, tween(300), label = "bg")
    val fg = if (s >= 2) cs.onSurface else cs.onPrimaryContainer
    Box(Modifier.fillMaxWidth().height(h.coerceAtLeast(64.dp) + 24.dp + navBottom()), Alignment.BottomCenter) {
        Box(Modifier.padding(bottom = 14.dp + navBottom()).size(w, h).onGloballyPositioned { MorphHub.nm?.dock = it.boundsInRoot() }.clip(RoundedCornerShape(rad)).background(bg), Alignment.BottomCenter) {
            CompositionLocalProvider(LocalContentColor provides fg) {
                AnimatedContent(if (s >= 2) s else 1, transitionSpec = { (slideInVertically(m.spatial(2)) { it / 2 } + fadeIn()) togetherWith (slideOutVertically(m.spatial(2)) { -it / 2 } + fadeOut()) }, label = "dk") { g ->
                    when (g) {
                        2 -> Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                            DockTool(Icons.Rounded.Tune, "Edit") { ed.selClip?.let { openInspector(ed, it.id) } }
                            DockTool(Icons.Rounded.ContentCut, "Split") { ed.split() }
                            DockTool(Icons.Rounded.ContentCopy, "Copy") { ed.duplicate() }
                            DockTool(Icons.Rounded.Delete, "Delete", danger = true) { ed.deleteSel() }
                            DockTool(Icons.Rounded.Check, "Done") { ed.sel = null }
                        }
                        3 -> Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 6.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                            DockTool(Icons.Rounded.Animation, "Transition") { ed.sel?.id?.let { openTransition(ed, it) } }
                            DockTool(Icons.Rounded.Block, "Remove") { ed.removeTransition() }
                            DockTool(Icons.Rounded.Check, "Done") { ed.sel = null }
                        }
                        else -> Column(Modifier.fillMaxWidth()) {
                            val on = ed.menu
                            DockItem(on, 0, Icons.Rounded.Movie, "Media") { ed.menu = false; onMedia() }
                            DockItem(on, 1, Icons.Rounded.Title, "Text") { ed.menu = false; ed.addText() }
                            DockItem(on, 2, Icons.Rounded.Category, "Shape") { ed.menu = false; ed.addShape() }
                            val rot by animateFloatAsState(if (on) 135f else 0f, m.bounce(2), label = "rot")
                            MorphSurface({ ed.menu = !ed.menu; hap.tick() }, Modifier.fillMaxWidth().height(64.dp), rest = 0.dp, pressed = 0.dp, scale = 1f) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Ic(Icons.Rounded.Add, Modifier.graphicsLayer { rotationZ = rot }, size = 28.dp); Text("Add", fontWeight = FontWeight(750), fontSize = 17.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockItem(on: Boolean, i: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val m = LocalMotion.current
    val a by animateFloatAsState(if (on) 1f else 0f, m.bounce(2), label = "mi$i")
    if (a > .01f || on) MorphSurface(onClick, Modifier.fillMaxWidth().height((62 * a.coerceIn(0f, 1f)).dp).graphicsLayer { alpha = a.coerceIn(0f, 1f); scaleX = .9f + .1f * a; scaleY = .9f + .1f * a }, rest = 0.dp, pressed = 0.dp, scale = 1f, align = Alignment.CenterStart) {
        Row(Modifier.padding(horizontal = 26.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon); Text(label, fontWeight = FontWeight(700), fontSize = 17.sp) }
    }
}

@Composable
private fun DockTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    MorphSurface(onClick, Modifier.size(60.dp, 56.dp), rest = 20.dp, pressed = 14.dp, scale = .92f) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Ic(icon, tint = if (danger) cs.error else cs.onSurface, size = 24.dp); Text(label, fontSize = 11.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

/* ================= halaman editor ================= */

@Composable
fun EditorScreen(ed: EditorState, onBack: () -> Unit, onStage: (androidx.compose.ui.geometry.Rect) -> Unit = {}, onPickMedia: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    SideEffect { ed.hap = hap }
    BackHandler(enabled = ed.panel != null || ed.menu) { ed.back() }
    val sh = LocalConfiguration.current.screenHeightDp; val dnS = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(cs.surface, alpha = MorphHub.surfaceAlpha()) }) {
        val H = maxHeight; val topH = statusTop() + 62.dp
        Column(Modifier.fillMaxSize()) {
            // transisi dari New project: top bar turun, wadah stage menunggu wadah morph tiba
            Box(Modifier.graphicsLayer { val e = MorphHub.barsIn(); alpha = sstep(.05f, .6f, e); translationY = -(1f - e) * 56.dp.toPx() }) { EditorTop(ed, onBack) }
            StageView(ed, Modifier.weight(1f).heightIn(min = 120.dp).fillMaxWidth().padding(horizontal = 8.dp).graphicsLayer { alpha = MorphHub.stageBoxAlpha() }.onGloballyPositioned { lc ->
                val b = lc.boundsInRoot(); val pr = ed.project; val g = stageGeo(pr, b.width, b.height, 18f * dnS)
                val cw = pr.canvas.w * g.k; val chh = pr.canvas.h * g.k
                val cvr = androidx.compose.ui.geometry.Rect(b.left + g.cx - cw / 2, b.top + g.cy - chh / 2, b.left + g.cx + cw / 2, b.top + g.cy + chh / 2)
                onStage(cvr); MorphHub.nm?.let { it.stageBox = b; it.canvasRect = cvr }
            })
            val reveal = remember { Animatable(0f).apply { updateBounds(0f, 1.4f) } }
            val ready = remember { BooleanArray(1) }
            var mounted by remember { mutableStateOf<PanelSpec?>(null) }
            LaunchedEffect(ed.panel) {
                val pn = ed.panel
                // dari capsule clip: ngembang membal (setara/lebih dari capsule +Add); sheet lain: lebih halus
                if (pn != null) { mounted = pn; reveal.animateTo(1f, androidx.compose.animation.core.spring(if (pn.fromDock) .86f else .92f, 420f, .0005f)) }
                else { reveal.animateTo(0f, androidx.compose.animation.core.spring(1f, 520f, .0005f)); mounted = null; ready[0] = false }
            }
            val spec = ed.panel ?: mounted
            val normal = if (spec != null) min(H.value * spec.frac, H.value - topH.value - 130f) else 0f
            val full = H.value - topH.value - 88f
            val live = ed.panelDragDp ?: if (ed.panelBig) full else normal
            val keep = remember { FloatArray(1) }
            if (ed.panel != null) keep[0] = live
            // tinggi sheet: saat PERTAMA terbuka langsung dipasang di tinggi tujuan (tanpa spring sendiri, karena `reveal` sudah membal);
            // spring tinggi hanya dipakai untuk pindah sheet / normal<->full saat sheet sudah terbuka
            val hA = remember { Animatable(0f) }
            val tgt = if (ed.panel != null) live else keep[0]
            LaunchedEffect(tgt, ed.panelDragDp != null, ed.panel != null) {
                if (ed.panel == null) return@LaunchedEffect
                if (!ready[0] || ed.panelDragDp != null) { hA.snapTo(tgt); ready[0] = true } else hA.animateTo(tgt, androidx.compose.animation.core.spring(1f, 450f, .05f))
            }
            val idleOn by remember { derivedStateOf { ed.panel == null || reveal.value < .5f } }
            SheetRegion(reveal, { ed.panelDragDp ?: hA.value }, idleOn, spec != null, spec?.fromDock == true,
                idle = {
                    Column {
                        Box(Modifier.fillMaxWidth().graphicsLayer { val e = MorphHub.barsIn(); alpha = sstep(.1f, .7f, e); translationY = (1f - e) * 140.dp.toPx() }.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp)) {
                            TimeText(ed, Modifier.align(Alignment.CenterStart))
                            Box(Modifier.align(Alignment.Center)) { PlayButton(ed.playing) { hap.click(); ed.toggle() } }
                            Row(Modifier.align(Alignment.CenterEnd)) { IBtn(Icons.AutoMirrored.Rounded.Undo, { ed.undo() }, enabled = ed.canUndo); IBtn(Icons.AutoMirrored.Rounded.Redo, { ed.redo() }, enabled = ed.canRedo) }
                        }
                        Timeline(ed, Modifier.graphicsLayer { val e = MorphHub.barsIn(); alpha = sstep(.1f, .7f, e); translationY = (1f - e) * 100.dp.toPx() }.padding(start = 8.dp, end = 8.dp, top = 8.dp).fillMaxWidth().height((sh * .27f).coerceIn(150f, 232f).dp))
                        Box(Modifier.graphicsLayer { alpha = MorphHub.dockAlpha() }) { Dock(ed, onPickMedia) }
                    }
                },
                sheet = { if (spec != null) PanelHost(ed, spec, reveal, { (ed.panelDragDp ?: hA.value).dp }, normal, full) })
        }
    }
}

/** Wadah bawah: tinggi morph dari kontrol idle (timeline + dock) ke sheet, dengan satu progress `reveal` (bouncy). Idle memudar, sheet muncul di atasnya. */
@Composable
private fun SheetRegion(
    reveal: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, sheetDp: () -> Float, idleOn: Boolean, sheetOn: Boolean, fromDock: Boolean,
    idle: @Composable () -> Unit, sheet: @Composable () -> Unit,
) {
    val held = remember { IntArray(1) }
    androidx.compose.ui.layout.Layout(content = {
        if (idleOn) Box(Modifier.graphicsLayer {
            val r = reveal.value.coerceIn(0f, 1f); val sc = 1f - .05f * r
            alpha = (1f - r * (if (fromDock) 5f else 2.2f)).coerceIn(0f, 1f); scaleX = if (fromDock) 1f else sc; scaleY = if (fromDock) 1f else sc
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
        }) { idle() }
        if (sheetOn) Box { sheet() }
    }, modifier = Modifier.clipToBounds()) { ms, c ->
        val w = c.maxWidth; var i = 0
        val ip = if (idleOn) ms[i++].measure(androidx.compose.ui.unit.Constraints(w, w, 0, c.maxHeight)) else null
        if (ip != null) held[0] = ip.height
        val r = reveal.value.coerceAtLeast(0f)
        val sheetPx = sheetDp() * density
        val h = (if (sheetOn) held[0] + (sheetPx - held[0]) * r else held[0].toFloat()).roundToInt().coerceIn(0, c.maxHeight)
        val sp = if (sheetOn) ms[i].measure(androidx.compose.ui.unit.Constraints.fixed(w, h)) else null
        layout(w, h) { ip?.place(0, 0); sp?.place(0, 0) }
    }
}

@Composable
private fun PanelHost(ed: EditorState, spec: PanelSpec, reveal: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, animH: () -> Dp, normal: Float, full: Float) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    var dragH by remember { mutableFloatStateOf(0f) }; var moved by remember { mutableStateOf(false) }
    val dragging = ed.panelDragDp != null
    val nav = navBottom(); val fromDock = spec.fromDock
    val capC = cs.surfaceContainerHigh; val sheetC = cs.surfaceContainerLow
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
      Box(Modifier
        .offset { if (fromDock) IntOffset(0, -lerpF((14.dp + nav).toPx(), 0f, reveal.value.coerceIn(0f, 1f)).roundToInt()) else IntOffset.Zero }
        .layout { mea, c ->
            // dari capsule: mulai selebar & setinggi capsule, lalu melebar/meninggi ke ukuran sheet. Isi tetap diukur penuh (tidak reflow) dan hanya terpotong.
            val fw = c.maxWidth; val fh = c.maxHeight; val r = reveal.value.coerceAtLeast(0f); val rc = r.coerceAtMost(1f)
            val bm = if (fromDock) lerpF((14.dp + nav).toPx(), 0f, rc) else 0f
            val w = if (fromDock) lerpF(ed.dockW.dp.toPx(), fw.toFloat(), rc).roundToInt().coerceIn(1, fw) else fw
            val h = if (fromDock) lerpF(64.dp.toPx(), fh.toFloat(), r).roundToInt().coerceIn(1, max(1, (fh - bm).roundToInt())) else fh
            val p = mea.measure(androidx.compose.ui.unit.Constraints.fixed(fw, fh))
            layout(w, h) { p.place((w - fw) / 2, 0) }
        }
        .graphicsLayer {
            val r = reveal.value; val rc = r.coerceIn(0f, 1f)
            val top = if (fromDock) lerpF(32f, 28f, rc) else 28f + 16f * (1f - rc)
            val bot = if (fromDock) lerpF(32f, 0f, rc) else 0f
            shape = RoundedCornerShape(top * density, top * density, bot * density, bot * density); clip = true
            alpha = if (fromDock) (rc * 5f).coerceIn(0f, 1f) else (r * 2.4f).coerceIn(0f, 1f)
        }
        .drawBehind { drawRect(if (fromDock) androidx.compose.ui.graphics.lerp(capC, sheetC, reveal.value.coerceIn(0f, 1f)) else sheetC) }) {
        Column(Modifier.fillMaxWidth().layout { mea, c ->
            val hp = (animH().value * density).roundToInt().coerceAtLeast(1)
            val pl = mea.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, hp))
            layout(c.maxWidth, c.maxHeight) { pl.place(0, 0) }
        }) {
            Box(Modifier.fillMaxWidth().height(22.dp).pointerInput(ed, normal, full) {
                awaitEachGesture {
                    val dn = awaitFirstDown(requireUnconsumed = false); val startH = if (ed.panelBig) full else normal; moved = false; dragH = startH; hap.tick()
                    // Posisi lokal handle ikut naik-turun bersama sheet, jadi (y0 - position.y) membentuk lingkaran umpan-balik -> getar.
                    // Yang dipakai: selisih posisi antar-event (positionChange), yang selalu sama dengan gerak jari sesungguhnya.
                    var accDp = 0f
                    while (true) {
                        val ev = awaitPointerEvent(); val ch = ev.changes.first()
                        if (!ch.pressed) {
                            if (!moved) { ed.panelBig = !ed.panelBig; ed.panelDragDp = null } else if (dragH < normal * .8f) ed.closePanel() else { ed.panelBig = dragH > (normal + full) / 2; ed.panelDragDp = null }
                            hap.tick(); break
                        }
                        accDp += -(ch.position.y - ch.previousPosition.y) / density
                        if (abs(accDp) > 6f) moved = true
                        dragH = (startH + accDp).coerceIn(normal * .5f, full); if (moved) ed.panelDragDp = dragH; ch.consume()
                    }
                }
            }, Alignment.Center) {
                val gw by animateDpAsState(if (dragging) 84.dp else 48.dp, m.bounce(1), label = "gw")
                val gh by animateDpAsState(if (dragging) 8.dp else 6.dp, m.bounce(1), label = "gh")
                Box(Modifier.size(gw, gh).clip(RoundedCornerShape(4.dp)).background(if (dragging) cs.primary else cs.outline))
            }
            Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                val r = reveal.value
                alpha = ((r - (if (fromDock) .38f else .28f)) / .45f).coerceIn(0f, 1f); translationY = (1f - r) * 22.dp.toPx()
                val sc = .96f + .04f * r; scaleX = sc; scaleY = sc
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
            }) {
                val tOrg = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
                val ease = CubicBezierEasing(.2f, 0f, 0f, 1f)
                AnimatedContent(spec to ed.subs.size, transitionSpec = {
                    if (targetState.first !== initialState.first) {
                        (fadeIn(tween(220, 90)) + androidx.compose.animation.scaleIn(tween(320, easing = ease), .95f, tOrg) + slideInVertically(tween(320, easing = ease)) { it / 16 }) togetherWith
                            (fadeOut(tween(110)) + androidx.compose.animation.scaleOut(tween(200, easing = ease), .98f, tOrg))
                    } else {
                        val fwd = targetState.second > initialState.second
                        (androidx.compose.animation.slideInHorizontally(tween(300, easing = ease)) { if (fwd) it / 6 else -it / 6 } + fadeIn(tween(240, 60))) togetherWith
                            (androidx.compose.animation.slideOutHorizontally(tween(260, easing = ease)) { if (fwd) -it / 6 else it / 6 } + fadeOut(tween(110)))
                    }
                }, label = "sub") { st -> if (st.second == 0) st.first.content() else ed.subs.getOrNull(st.second - 1)?.content?.invoke() }
            }
        }
      }
    }
}

@Composable
private fun EditorTop(ed: EditorState, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val focus = LocalFocusManager.current
    var name by remember(ed.project.name) { mutableStateOf(ed.project.name) }; var foc by remember { mutableStateOf(false) }
    val r by animateDpAsState(if (foc) 18.dp else 12.dp, m.bounce(1), label = "nr")
    val bg by androidx.compose.animation.animateColorAsState(if (foc) cs.surfaceContainerHighest else Color.Transparent, tween(200), label = "nb")
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = statusTop() + 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        IBtn(Icons.AutoMirrored.Rounded.ArrowBack, onBack)
        BasicTextField(name, { name = it.take(40) }, Modifier.weight(1f).clip(RoundedCornerShape(r)).background(bg).padding(horizontal = 10.dp, vertical = 9.dp).onFocusChanged { if (foc && !it.isFocused) ed.rename(name); foc = it.isFocused },
            textStyle = TextStyle(color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight(750)), singleLine = true, cursorBrush = androidx.compose.ui.graphics.SolidColor(cs.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }))
        Chip(ed.project.canvas.rid, { openCanvasPanel(ed) }, icon = Icons.Rounded.AspectRatio)
        Btn("Export", { openExportPanel(ed) }, size = BS.Sm)
    }
}


/** drawText bawaan menghitung maxWidth dari sisa kanvas -> negatif (crash) kalau teks di luar tepi kanan. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTextSafe(tm: androidx.compose.ui.text.TextMeasurer, text: String, topLeft: androidx.compose.ui.geometry.Offset, style: androidx.compose.ui.text.TextStyle) {
    val r = tm.measure(text, style, softWrap = false)
    drawText(r, topLeft = topLeft)
}
