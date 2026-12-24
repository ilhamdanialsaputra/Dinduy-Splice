@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.*
import androidx.compose.foundation.shape.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.graphics.Brush
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/* =====================================================================================
 * Inspector.kt — inspector (Transform / Style), keyframe scrub + tombol, editor kurva,
 * panel Transition / Canvas / Export. Semua tampil di panel bawah EditorState.
 * ===================================================================================== */

private val SmoothEase = androidx.compose.animation.core.CubicBezierEasing(.2f, 0f, 0f, 1f)

class PropDef(val k: String, val l: String, val min: Double, val max: Double, val step: Double, val icon: ImageVector, val f: (Double) -> String)

val PROPS = listOf(
    PropDef("x", "Left – right", -700.0, 700.0, 1.0, Sym.ArrowRange) { it.roundToInt().toString() },
    PropDef("y", "Up – down", -1000.0, 1000.0, 1.0, Sym.ArrowsOutput) { it.roundToInt().toString() },
    PropDef("s", "Size", .05, 4.0, .01, Sym.OpenInFull) { (it * 100).roundToInt().toString() + "%" },
    PropDef("r", "Rotate", -360.0, 360.0, 1.0, Sym.RotateRight) { it.roundToInt().toString() + "°" },
    PropDef("o", "Opacity", 0.0, 1.0, .01, Sym.Opacity) { (it * 100).roundToInt().toString() + "%" },
)
val XPD: Map<String, PropDef> = listOf(
    PropDef("ar", "Height ratio", AR_MIN, AR_MAX, .01, Sym.AspectRatio) { String.format(java.util.Locale.US, "%.2f×", it) },
    PropDef("skx", "Skew X", -SKEW_MAX, SKEW_MAX, 1.0, Sym.FormatItalic) { it.roundToInt().toString() + "°" },
    PropDef("sky", "Skew Y", -SKEW_MAX, SKEW_MAX, 1.0, Sym.Transform) { it.roundToInt().toString() + "°" },
    PropDef("ts", "Text size", 24.0, 400.0, 2.0, Sym.FormatSize) { it.roundToInt().toString() + "px" },
    PropDef("tw", "Text weight", 100.0, 900.0, 50.0, Sym.FormatBold) { it.roundToInt().toString() },
    PropDef("ss", "Shape size", 40.0, 1400.0, 5.0, Sym.Resize) { it.roundToInt().toString() + "px" },
    PropDef("sw", "Outline width", 0.0, 14.0, .5, Sym.LineWeight) { String.format("%.1f", it) },
    PropDef("cl", "Crop left", 0.0, 1.0, .01, Sym.BorderLeft) { (it * 100).roundToInt().toString() + "%" },
    PropDef("ct", "Crop top", 0.0, 1.0, .01, Sym.BorderTop) { (it * 100).roundToInt().toString() + "%" },
    PropDef("cr", "Crop right", 0.0, 1.0, .01, Sym.BorderRight) { (it * 100).roundToInt().toString() + "%" },
    PropDef("cb", "Crop bottom", 0.0, 1.0, .01, Sym.BorderBottom) { (it * 100).roundToInt().toString() + "%" },
    PropDef("cq", "Corners", 0.0, 1.0, .01, Sym.RoundedCorner) { (it * 100).roundToInt().toString() + "%" },
    PropDef("v", "Volume", 0.0, 2.0, .01, AIcons.VolUp) { (it * 100).roundToInt().toString() + "%" },
) .plus(FX_PROPS).associateBy { it.k }
fun propDef(k: String): PropDef? = PROPS.firstOrNull { it.k == k } ?: XPD[k]

val TRANS_ICONS: Map<String, ImageVector> = mapOf(
    "none" to Sym.Block, "slide" to Sym.SwapHoriz, "push" to Sym.KeyboardDoubleArrowRight, "expand" to Sym.OpenInFull,
    "iris" to Sym.RadioButtonChecked, "wipe" to Sym.Compare, "spin" to Sym.Autorenew, "zoom" to Sym.ZoomIn,
)

/* ---------- potongan umum ---------- */

@Composable
fun MiniCap(text: String) = Text(text.uppercase(), Modifier.padding(start = 6.dp, top = 12.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight(700), letterSpacing = .44.sp)

/**
 * Baris status kecil di bawah judul: titik + teks. Teks berganti dengan "gulungan" vertikal pendek (masuk dari bawah, keluar ke atas);
 * titik berganti warna halus dan membesar bila playhead tepat di atas keyframe.
 */
@Composable
fun StatusLine(text: String, has: Boolean, at: Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val sc by animateFloatAsState(if (at) 1.5f else 1f, m.bounce(1), label = "dot")
    val dot by animateColorAsState(if (has) cs.tertiary else cs.outline, tween(240), label = "dot-c")
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(sdp(8f)).graphicsLayer { scaleX = sc; scaleY = sc }.clip(CircleShape).background(dot))
        AnimatedContent(
            text,
            transitionSpec = {
                (slideInVertically(m.spatial(1)) { it / 2 } + fadeIn(tween(150, 50))) togetherWith
                    (slideOutVertically(tween(140, easing = SmoothEase)) { -it / 2 } + fadeOut(tween(90)))
            },
            label = "status",
        ) { t -> Text(t, fontSize = ssp(12f), fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1) }
    }
}

@Composable
fun HeadBtn(icon: ImageVector, onClick: () -> Unit, enabled: Boolean = true, shape: RoundedCornerShape = RoundedCornerShape(12.dp), size: androidx.compose.ui.unit.DpSize = androidx.compose.ui.unit.DpSize(36.dp, 40.dp), done: Boolean = false) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val ss = LocalSheetScale.current
    Box(
        Modifier.size(size.width * ss, size.height * ss).melar().clip(shape)
            .background(if (done) cs.primary else cs.surfaceContainerHigh).clickable(remember { MutableInteractionSource() }, null, enabled = enabled) { hap.tick(); onClick() },
        Alignment.Center,
    ) {
        Ic(icon, tint = if (done) cs.onPrimary else if (enabled) cs.onSurface else cs.outline, size = sicon(if (done) 26f else 22f))
    }
}

@Composable
fun SizeBtn(ed: EditorState) = HeadBtn(if (ed.panelBig) Sym.UnfoldLess else Sym.UnfoldMore, { ed.panelBig = !ed.panelBig; ed.panelDragDp = null }, shape = RoundedCornerShape(8.dp, 20.dp, 20.dp, 8.dp))

@Composable
fun DoneBtn(ed: EditorState) = HeadBtn(Sym.Check, { ed.closePanel() }, shape = RoundedCornerShape(18.dp), size = androidx.compose.ui.unit.DpSize(48.dp, 44.dp), done = true)

/** Header halaman panel biasa (Transition / Canvas / Export): judul di tengah, batal (opsional) kiri, selesai kanan. */
@Composable
fun PanelPageHead(ed: EditorState, title: String, sub: String, onCancel: (() -> Unit)? = null) {
    Box(Modifier.fillMaxWidth().height(56.dp).padding(start = 8.dp, end = 10.dp, bottom = 4.dp)) {
        if (onCancel != null) Box(Modifier.align(Alignment.CenterStart)) { GhostBtn(Sym.Close, true, onCancel) }
        Column(Modifier.align(Alignment.Center).padding(horizontal = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 20.sp, fontWeight = FontWeight(850), letterSpacing = (-.4).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (sub.isNotEmpty()) StatusLine(sub, true, false)
        }
        Box(Modifier.align(Alignment.CenterEnd)) { DoneBtn(ed) }
    }
}

@Composable
fun SwatchRow(cur: Int?, onPick: (Int?) -> Unit, none: Boolean = false, list: List<Int> = PAL, border: Boolean = false) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val all: List<Int?> = if (none) listOf<Int?>(null) + list else list
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val per = max(1, ((maxWidth.value + 10) / 56).toInt())
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            all.chunked(per).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { col ->
                        val on = cur == col
                        val r by animateDpAsState(if (on) 15.dp else 23.dp, m.bounce(1), label = "sr")
                        val ic by animateFloatAsState(if (on) 1f else 0f, m.bounce(1), label = "si")
                        val bg = if (col == null) cs.surfaceContainerHighest else Color(col)
                        val fg = if (col == null) cs.onSurface else if (col == 0xFF141414.toInt()) Color.White else Color(0xFF111111)
                        Box(Modifier.size(46.dp).melar().clip(RoundedCornerShape(r)).background(bg).then(if (border) Modifier.border(2.dp, cs.outlineVariant, RoundedCornerShape(r)) else Modifier)
                            .clickable { hap.tick(); onPick(col) }, Alignment.Center) {
                            Ic(if (col == null) Sym.Block else Sym.Check, Modifier.graphicsLayer { scaleX = ic; scaleY = ic }, tint = fg, size = 22.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainer).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight(650), fontSize = 16.sp); DSwitch(on, onChange)
    }
}

/* ================= inspector ================= */

/** Shape yang sudah ada: halaman edit jadi sheet utama; pemilih bentuk hanya lewat tombol di header. */
fun openShape(ed: EditorState, id: String) = openInspector(ed, id, section = "shapeEdit")

/**
 * Buka satu BAGIAN inspektur untuk satu klip. Dulu "Edit" menumpuk semuanya di satu rel; sekarang tiap alat dock membuka bagiannya sendiri
 * (Transform, Text, Style, Animate, Shape, Audio, Time, Arrange), semuanya memakai rel + header + strip keyframe yang sama.
 * Selama inspektur terbuka, preview dikunci ke klip ini (`ed.lockId`): objek lain tidak bisa disentuh/dipilih di stage maupun timeline, sampai sheet ditutup.
 * [section] kosong = bagian bawaan (Audio untuk klip suara, Transform untuk lainnya; [tab] = 1 membuka bagian gaya: Text untuk teks, Style untuk shape).
 */
fun openInspector(ed: EditorState, id: String, tab: Int = 0, focus: Boolean = false, fromDock: Boolean = true, section: String = "") {
    if (ed.playing) ed.pause()
    val c0 = ed.clipOf(id)
    c0?.let { c -> if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2)) }
    if ((ed.sel as? ClipSel)?.id != id) ed.sel = ClipSel(id)
    val sec = section.ifEmpty { if (c0?.isAudioOnly == true) "audio" else if (tab == 1 && c0?.type == "text") "text" else if (tab == 1 && c0?.type == "shape") "style" else "xform" }
    ed.railOpen = focus && sec == "text"   // fokus ke teks: capsule teks langsung terbuka supaya keyboard bisa muncul
    ed.inspSel.remove("$id#insp#$sec")   // buka baru = mulai dari chip awal (kembali dari Motion curve TIDAK lewat sini)
    // tinggi pas isi: ruang atas 8 + header 52 + strip animasi 128 + rel (panggung 64 + alat 82) + napas bawah 22 (+ nav bar otomatis)
    ed.openPanel(PanelSpec(.40f, onClose = { ed.lockId = null }, fromDock = fromDock, dp = SHEET_TOOL_DP, flat = true, morph = true) { InspectorPanel(ed, id, sec, focus) }
        .also { if (sec == "arrange") it.middle = { VisCapsule(ed, listOf(id)) } })
    ed.lockId = id
}

/** Judul sheet = label tombol dock yang membukanya (pasangan morph "title"). */
internal fun inspLabel(secFull: String): String = inspLabelBase(secFull.substringBefore('#'))
private fun inspLabelBase(sec: String) = when (sec) {
    "xform" -> "Transform"; "text" -> "Text"; "style" -> "Style"; "anim" -> "Animate"; "shape" -> "Shape"; "shapeEdit" -> "Shape"; "animEdit" -> "Animate"; "styleEdit" -> "Style"; "fillType" -> "Type"
    "audio" -> "Audio"; "time" -> "Time"; "arrange" -> "Arrange"; else -> "Edit"
}

internal fun segAt(c: Clip, k: String, tl: Double): Int {
    val a = c.kf[k] ?: return -1; val eps = KfTol.eps
    for (i in a.size - 2 downTo 0) if (tl >= a[i].t - eps) {
        // setelah key TERAKHIR tidak ada segmen lagi (tidak ada key tujuan), jadi tidak ada kurva: playhead di luar ujung kanan segmen terakhir = -1
        if (i == a.size - 2 && tl > a[i + 1].t + eps) return -1
        return if (abs(a[i + 1].v - a[i].v) > 1e-6) i else -1
    }
    return -1
}

@Composable
fun InspectorPanel(ed: EditorState, id: String, section: String, focus: Boolean, titleOverride: String? = null) {
    // hanya baca type & nama (derived): geseran slider/dial tidak me-recompose seluruh sheet
    val ctype by remember(id) { derivedStateOf { ed.clipOf(id)?.type } }
    val cname by remember(id) { derivedStateOf { ed.clipOf(id)?.name ?: "" } }
    val caud by remember(id) { derivedStateOf { ed.clipOf(id)?.isAudioOnly == true } }
    val type = ctype
    if (type == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, type, titleOverride ?: inspLabel(section), if (caud) AIcons.Wave else null)
        InspBody(ed, id, type, section, focus)
    }
}

/**
 * Bagian atas sheet (gaya YouTube Create), tinggi tepat SheetDims.HEAD: seekbar tipis + tombol play/pause, lalu judul di tengah (di atas ikon).
 * Judul media dan penanda jumlah keyframe sengaja tidak ada ([status] dipertahankan hanya demi kompatibilitas pemanggil).
 * Pasangan morph: play <- tombol play idle ("tile"), judul <- label tombol dock yang dipencet ("title").
 */
@Composable
internal fun SheetHeader(ed: EditorState, title: String, status: @Composable () -> Unit) {
    val sch = LocalSheetMorph.current
    val pvF = LocalSheetPv.current
    // Tiga bagian ditata satu Layout supaya bentuknya berubah MULUS mengikuti pegangan (sv): normal = seekbar / play / judul bertumpuk;
    // menggepeng (sv > 0) = satu baris [play][seekbar] tanpa judul; memanjang (sv < 0) = sheet lebih tinggi, isi lebih lega.
    androidx.compose.ui.layout.Layout(content = {
        Box { MorphPart(sch, "seek", true, Modifier.fillMaxSize().pageShared()) { SeekBar(ed) } }
        Box(Modifier.pageShared(), Alignment.Center) { MorphPart(sch, "tile", true) { SheetPlay(ed) } }
        // judul = area kosong tanpa tombol: geser horizontal di sini ikut menggeser rel di bawahnya (zona sentuh lebar untuk jempol)
        Box(Modifier.railSwipeZone(), Alignment.Center) {
            // sheet anak dari kartu wizard: judulnya TERBANG dari judul kartu (pasangan "wt"); sheet lain: judul bertukar di tempat
            val wt = LocalWizTitle.current
            val tt: @Composable () -> Unit = { Text(title, fontSize = 20.sp, fontWeight = FontWeight(750), letterSpacing = (-.2).sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface) }
            MorphPart(sch, "title", true, if (wt == null) Modifier.pageTitle() else Modifier) { if (wt != null) PagePart("wt$wt") { tt() } else tt() }
        }
    }, modifier = Modifier.fillMaxWidth()) { ms, c ->
        val d = density; val w = c.maxWidth
        val v = pvF(); val cp = v.coerceIn(0f, 1f); val ex = (-v).coerceIn(0f, 1f)
        fun px(x: Float) = (x * d).roundToInt()
        val top = px(SheetDims.TOP_PAD)
        val seekH = px(SheetDims.SEEK_H + SheetDims.EXT_HEAD * ex)
        val playS = px(SheetDims.PLAY_H)
        val titleH = px(SheetDims.TITLE_H * (1f - cp))
        val headFull = px(SheetDims.HEAD + SheetDims.EXT_HEAD * ex); val headC = px(SheetDims.HEAD_C)
        val hdr = (headFull + (headC - headFull) * cp).roundToInt()
        // seek: lebar penuh (24dp tepi) -> sisa baris di kanan play
        val sx0 = px(24f); val sx1 = px(12f + SheetDims.PLAY_H + 6f)
        // dua fase supaya seekbar & play tidak pernah bertumpuk: (1) seek menyempit & play bergeser ke kiri, play tetap di bawah seek; (2) play naik, seek turun ke tengah baris
        val p1 = sstep(0f, 1f, (cp * 2f).coerceIn(0f, 1f)); val p2 = sstep(0f, 1f, (cp * 2f - 1f).coerceIn(0f, 1f))
        val seekX = (sx0 + (sx1 - sx0) * p1).roundToInt(); val seekW = (w - seekX - px(24f)).coerceAtLeast(0)
        val seekYn = top; val seekYc = (headC - px(SheetDims.SEEK_H)) / 2
        val seekY = (seekYn + (seekYc - seekYn) * p2).roundToInt()
        val ps = ms[1].measure(Constraints.fixed(playS, playS))
        val playXn = (w - playS) / 2; val playXc = px(12f)
        val playX = (playXn + (playXc - playXn) * p1).roundToInt()
        val playYn = top + seekH; val playYc = (headC - playS) / 2
        val playY = (playYn + (playYc - playYn) * p2).roundToInt()
        val sk = ms[0].measure(Constraints.fixed(seekW, seekH + ((px(SheetDims.SEEK_H) - seekH) * cp).roundToInt()))
        val tt = ms[2].measure(Constraints.fixed(w, titleH.coerceAtLeast(0)))
        val titleY = top + seekH + playS
        layout(w, hdr) {
            sk.place(seekX, seekY)
            ps.place(playX, playY)
            tt.placeWithLayer(0, titleY) { alpha = 1f - sstep(0f, .45f, cp) }
        }
    }
}

/** Seekbar tipis: trek 3dp, gagang bulat; geser / ketuk untuk memindahkan playhead (memutar otomatis berhenti). */
@Composable
internal fun SeekBar(ed: EditorState, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    var down by remember { mutableStateOf(false) }
    val g by animateFloatAsState(if (down) 1f else 0f, if (m.reduced) tween(100) else spring(.5f, 600f), label = "sk")
    val track = cs.onSurface.copy(alpha = .2f); val fill = cs.onSurface.copy(alpha = .55f); val handle = cs.onSurface
    Canvas(modifier.fillMaxSize().pointerInput(ed) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false); down = true
            if (ed.playing) ed.pause()
            val pad = 10.dp.toPx()
            fun at(x: Float) { val f = ((x - pad) / (size.width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f); ed.seekTo(f * ed.project.dur()) }
            at(d.position.x)
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) break
                at(ch.position.x); ch.consume()
            }
            down = false
        }
    }) {
        val pad = 10.dp.toPx(); val cy = size.height / 2f; val trk = 3.dp.toPx()
        val dur = ed.project.dur().coerceAtLeast(1e-6); val f = (ed.t / dur).toFloat().coerceIn(0f, 1f)
        val x = pad + f * (size.width - 2 * pad)
        drawRoundRect(track, Offset(pad, cy - trk / 2), Size(size.width - 2 * pad, trk), CornerRadius(trk / 2))
        if (x - pad > 1f) drawRoundRect(fill, Offset(pad, cy - trk / 2), Size(x - pad, trk), CornerRadius(trk / 2))
        drawCircle(handle, (8f + 2f * g).dp.toPx(), Offset(x, cy))
    }
}

/** Play / pause polos (segitiga putih seperti YouTube Create); ikon bertukar dengan pegas. */
@Composable
internal fun SheetPlay(ed: EditorState) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    val on = ed.playing
    Box(Modifier.size(44.dp).melar().clip(CircleShape).clickable(remember { MutableInteractionSource() }, null) { hap.click(); ed.toggle() }, Alignment.Center) {
        androidx.compose.animation.Crossfade(on, animationSpec = tween(if (m.reduced) 60 else 140), label = "sp-i") { pl ->
            Ic(if (pl) Sym.Pause else Sym.PlayArrow, tint = cs.onSurface, size = 34.dp)
        }
    }
}

/** Tombol ikon tanpa latar (undo / redo): sedikit elemen, tetap mudah dijangkau jempol. */
@Composable
internal fun GhostBtn(icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    Box(Modifier.size(sdp(42f)).melar().clip(CircleShape).background(if (pr) cs.surfaceContainerHighest else Color.Transparent)
        .clickable(src, null, enabled = enabled) { hap.tick(); onClick() }, Alignment.Center) {
        Ic(icon, tint = if (enabled) cs.onSurface else cs.outline.copy(alpha = .6f), size = sicon(22f))
    }
}

/** Header inspektur / crop / efek / mask: nama klip di tengah + status keyframe. [iconOverride] dipertahankan untuk kompatibilitas pemanggil. */
@Composable
internal fun InspHeader(ed: EditorState, id: String, type: String, name: String, iconOverride: ImageVector? = null) {
    SheetHeader(ed, name) { KfStatus(ed, id) }
}

/** Kurva yang benar-benar berubah di segmen playhead: (kunci properti, indeks segmen). */
internal fun changedCurves(ed: EditorState, id: String): List<Pair<String, Int>> {
    val c = ed.clipOf(id) ?: return emptyList()
    return c.kf.keys.mapNotNull { k -> segAt(c, k, ed.tc - c.start).takeIf { it >= 0 }?.let { k to it } }
}

/** true bila semua kurva di segmen playhead sudah kurva bawaan (tidak ada yang perlu direset). */
internal fun curvesAreDefault(ed: EditorState, id: String): Boolean {
    val c = ed.clipOf(id) ?: return true
    return changedCurves(ed, id).all { (k, i) -> c.kf[k]?.getOrNull(i)?.ease == Ease() }
}

/** Kurva tiap baris yang berubah di segmen playhead (urut sama dengan daftar): dipakai kartu "Semua" untuk menunjukkan seragam atau campuran. */
internal fun allEases(ed: EditorState, id: String): List<Ease> {
    val c = ed.clipOf(id) ?: return emptyList()
    return changedCurves(ed, id).mapNotNull { (k, i) -> c.kf[k]?.getOrNull(i)?.ease }
}

/** Kembalikan semua kurva di segmen playhead ke kurva bawaan (satu langkah undo). */
internal fun resetCurves(ed: EditorState, id: String) {
    val list = changedCurves(ed, id).toSet(); if (list.isEmpty()) return
    ed.modify(id) { cl -> cl.copy(kf = cl.kf.mapValues { (k, arr) -> arr.mapIndexed { j, q -> if ((k to j) in list) q.copy(ease = Ease()) else q } }) }
    ed.commit()
}

private fun kfLerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun <T> xSpring(m: Motion, z: Float, k: Float): androidx.compose.animation.core.FiniteAnimationSpec<T> = if (m.reduced) tween(110) else spring(z, k)

/**
 * Tombol keyframe + kurva di sebelah kanan Play (tanpa latar, hanya ikon). Keyframe: belah ketupat + "+" (tambah di playhead) yang saat playhead
 * tepat di sebuah key berputar jadi belah ketupat terisi + "-" (hapus). Tiap ketukan: ikon mengempis lalu membal, belah ketupat berputar.
 * Tombol kurva (hanya bila ada variabel yang berubah dari keyframe A ke B) tumbuh dari sisi keyframe dengan pegas; kurvanya menggambar dirinya
 * sendiri, dan saat daftar kurva terbuka ia berputar jadi "x". Keyframe hanya tampil bila ada klip terpilih (tetap tampil saat Play; menekannya menjeda lalu memberi key; tumbuh / menyusut
 * dengan pegas). Klip grup memakai keyframe objek (keyObj).
 *
 * Responsif: aksi + haptik jalan saat jari MENYENTUH ([tapDown]), bukan saat diangkat; pengempisan, putaran, dan perubahan + <-> - dijalankan LANGSUNG
 * dari handler sentuh (Animatable) tanpa menunggu recomposition dari project; area sentuh tetap 54dp (tidak ikut mengecil bersama ikon).
 */
@Composable
internal fun KfControls(ed: EditorState, id: String?, menu: MutableState<Boolean>, sch: MorphChannel?, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    val scope = rememberCoroutineScope()
    val c = id?.let { ed.clipOf(it) }
    // playhead tepat di sebuah key: diturunkan (derivedStateOf) supaya merekomposisi hanya saat nilainya berganti, bukan tiap frame scrub / play
    val atNow by remember(ed, id) {
        derivedStateOf {
            val cl = id?.let { ed.clipOf(it) }
            if (cl == null || ed.playing) false
            else (if (cl.isGroup) ed.allKfObj(cl.id) else ed.allKf(cl)).any { abs(it - ed.tc) < KfTol.eps }
        }
    }
    // tombol keyframe tampil hanya bila ada klip terpilih (saat Play pun tetap tampil)
    val kfOn by remember(ed, id) { derivedStateOf { id != null && ed.clipOf(id) != null } }
    val en by animateFloatAsState(if (kfOn) 1f else 0f, xSpring(m, .62f, 420f), label = "kfen")
    // derivedStateOf: changedCurves membaca playhead; tanpa ini seluruh komponen direkomposisi tiap frame saat play
    val has by remember(ed, id) { derivedStateOf { id != null && changedCurves(ed, id).isNotEmpty() } }
    // daftar kurva tidak boleh menutup sendiri selama Play (playhead menyentuh ujung segmen sesaat): hanya saat berhenti
    LaunchedEffect(has, ed.playing) { if (!has && !ed.playing) menu.value = false }
    val cvs by animateFloatAsState(if (has) 1f else 0f, xSpring(m, .55f, 420f), label = "cvs")
    val open by animateFloatAsState(if (menu.value) 1f else 0f, xSpring(m, .55f, 420f), label = "cvo")

    // ---- keyframe ----
    val kPress = remember { Animatable(1f) }
    val atP = remember { Animatable(if (atNow) 1f else 0f) }   // 0 = "+", 1 = terisi + "-"; digerakkan langsung saat sentuh (optimistis)
    val spin = remember { Animatable(1f) }
    val vis = remember { booleanArrayOf(atNow) }               // keadaan yang SEDANG ditampilkan / dituju ikon
    // perubahan dari luar (scrub, undo / redo, ketuk di timeline): ikut dianimasikan. Perubahan dari ketukan sendiri sudah dianimasikan saat sentuh.
    LaunchedEffect(atNow) {
        if (vis[0] == atNow) return@LaunchedEffect
        vis[0] = atNow
        if (!m.reduced) launch { spin.snapTo(0f); spin.animateTo(1f, spring(.46f, 240f)) }
        atP.animateTo(if (atNow) 1f else 0f, xSpring<Float>(m, .42f, 420f))
    }
    fun tapKf() {
        val cc = id?.let { ed.clipOf(it) } ?: return
        hap.confirm(); if (ed.playing) ed.pause()   // saat Play: jeda dulu supaya key jatuh tepat di posisi playhead
        val want = !vis[0]; vis[0] = want
        scope.launch(start = CoroutineStart.UNDISPATCHED) { atP.animateTo(if (want) 1f else 0f, xSpring<Float>(m, .42f, 420f)) }
        if (!m.reduced) scope.launch(start = CoroutineStart.UNDISPATCHED) { spin.snapTo(0f); spin.animateTo(1f, spring(.46f, 240f)) }
        if (cc.isGroup) ed.keyObj(cc.id, true) else ed.keyNow(cc.id, true)
        val real = atNow
        // aksi ditolak (mis. klip terkunci) atau hasilnya lain dari dugaan: kembalikan ikon ke keadaan sebenarnya
        if (real != want) { vis[0] = real; scope.launch(start = CoroutineStart.UNDISPATCHED) { atP.animateTo(if (real) 1f else 0f, xSpring<Float>(m, .42f, 420f)) } }
    }
    val ink = cs.onSurface; val acc = cs.tertiary; val onAcc = cs.onTertiary

    // ---- kurva ----
    val cPress = remember { Animatable(1f) }
    val drawP = remember { Animatable(1f) }
    LaunchedEffect(has, menu.value) { if (has && !menu.value && !m.reduced) { drawP.snapTo(0f); drawP.animateTo(1f, spring(.75f, 120f)) } else drawP.snapTo(1f) }
    val primary = cs.primary
    fun pressAnim(a: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, p: Boolean) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { a.animateTo(if (p) .74f else 1f, if (p) xSpring<Float>(m, .55f, 1000f) else xSpring<Float>(m, .32f, 520f)) }
    }

    Row(modifier.morphOut(sch), verticalAlignment = Alignment.CenterVertically) {
        // keyframe: kotak sentuh 54dp TETAP (lebar tumbuh bersama pegas tampil), ikon 30dp diskalakan di dalamnya
        Box(Modifier.width(54.dp * en.coerceIn(0f, 1f)).height(54.dp).tapDown(kfOn && en > .5f, { pressAnim(kPress, it) }, { tapKf() }), Alignment.CenterStart) {
            Box(Modifier.requiredSize(54.dp).graphicsLayer {
                val q = en.coerceIn(0f, 1.2f); val sc = (.4f + .6f * q) * kPress.value; scaleX = sc; scaleY = sc
                translationX = -(1f - q.coerceAtMost(1f)) * 14.dp.toPx(); alpha = sstep(0f, .5f, en)
            }, Alignment.Center) {
                Canvas(Modifier.size(30.dp).graphicsLayer { val q = (.74f + .26f * spin.value).coerceAtLeast(0f); scaleX = q; scaleY = q }) {
                    val u = size.width / 26f; val cx = size.width / 2f; val cy = size.height / 2f; val ap = atP.value.coerceIn(0f, 1f)
                    val edge = androidx.compose.ui.graphics.lerp(ink, acc, ap); val glyph = androidx.compose.ui.graphics.lerp(ink, onAcc, ap)
                    val side = 14.5f * u; val tl = Offset(cx - side / 2f, cy - side / 2f)
                    rotate(45f + 90f * spin.value, Offset(cx, cy)) {
                        if (ap > .01f) drawRoundRect(acc.copy(alpha = ap), tl, Size(side, side), CornerRadius(3.6f * u))
                        drawRoundRect(edge, tl, Size(side, side), CornerRadius(3.6f * u), style = Stroke(2.2f * u))
                    }
                    // + berputar 180 derajat jadi -, batang tegak menyusut
                    val h = 4.4f * u; val t = 2.2f * u; val a2 = atP.value.coerceIn(-.2f, 1.2f)
                    rotate(180f * a2, Offset(cx, cy)) {
                        drawLine(glyph, Offset(cx - h, cy), Offset(cx + h, cy), t, StrokeCap.Round)
                        val v = h * (1f - a2).coerceIn(0f, 1.2f)
                        if (v > .4f) drawLine(glyph, Offset(cx, cy - v), Offset(cx, cy + v), t, StrokeCap.Round)
                    }
                }
            }
        }
        // kurva: tumbuh dari sisi keyframe (lebar, skala, alpha ikut pegas); kotak sentuh 54dp tetap, hanya isinya yang diskalakan
        Box(Modifier.width(54.dp * cvs.coerceIn(0f, 1f)).height(54.dp).tapDown(has && cvs > .5f, { pressAnim(cPress, it) }, { hap.tick(); menu.value = !menu.value }), Alignment.CenterStart) {
            Box(Modifier.requiredSize(54.dp).graphicsLayer {
                val q = cvs.coerceIn(0f, 1.2f); val sc = (.4f + .6f * q) * cPress.value; scaleX = sc; scaleY = sc
                translationX = -(1f - q.coerceAtMost(1f)) * 14.dp.toPx(); alpha = sstep(0f, .5f, cvs)
            }, Alignment.Center) {
                Canvas(Modifier.size(30.dp)) {
                    val u = size.width / 26f; val o = open.coerceIn(-.2f, 1.2f); val col = androidx.compose.ui.graphics.lerp(ink, primary, o.coerceIn(0f, 1f))
                    val sw = 2.4f * u
                    val ca = (1f - o).coerceIn(0f, 1f)
                    if (ca > .01f) {
                        val dpg = drawP.value.coerceIn(0f, 1f)
                        scale(1f - .3f * o.coerceIn(0f, 1f), Offset(size.width / 2f, size.height / 2f)) {
                            val path = Path().apply { moveTo(4f * u, 20f * u); cubicTo(13f * u, 20f * u, 13f * u, 6f * u, 22f * u, 6f * u) }
                            val seg = Path(); val pm = androidx.compose.ui.graphics.PathMeasure(); pm.setPath(path, false)
                            if (dpg > .001f) { pm.getSegment(0f, pm.length * dpg, seg, true); drawPath(seg, col.copy(alpha = ca), style = Stroke(sw, cap = StrokeCap.Round)) }
                            drawCircle(col.copy(alpha = ca), 2.4f * u, Offset(4f * u, 20f * u))
                            drawCircle(col.copy(alpha = ca * dpg), 2.4f * u * dpg, Offset(22f * u, 6f * u))
                        }
                    }
                    if (o > .01f) rotate(-90f * (1f - o), Offset(size.width / 2f, size.height / 2f)) {
                        val a = o.coerceIn(0f, 1f); val k = (.5f + .5f * a)
                        scale(k, Offset(size.width / 2f, size.height / 2f)) {
                            drawLine(col.copy(alpha = a), Offset(7f * u, 7f * u), Offset(19f * u, 19f * u), sw, StrokeCap.Round)
                            drawLine(col.copy(alpha = a), Offset(19f * u, 7f * u), Offset(7f * u, 19f * u), sw, StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }
}

private class CRow(val k: String, val i: Int, val all: Boolean, val ease: Ease, val label: String, val icon: ImageVector, val eases: List<Ease> = listOf(ease))

private val CURVE_ID = mapOf("x" to "Kanan-kiri", "y" to "Atas-bawah", "s" to "Ukuran", "r" to "Rotasi", "o" to "Opasitas")

/**
 * WADAH timeline. Normal: menampilkan timeline. Tombol kurva ditekan: SELURUH wadah ini berubah (warna, sudut) jadi daftar kurva.
 * Isi timeline mengecil ke tengah dan memudar cepat; tiap baris kurva TUMBUH dari jalur tipis (seperti klip di timeline) jadi kartu penuh
 * (tinggi, lebar, warna berubah dari warna klip ke warna baris), isinya baru muncul setelah bentuknya hampir jadi. Baris bergiliran tipis
 * tapi SEMUANYA selesai bersamaan dengan wadah. Pilih baris -> baris itu menjadi pasangan morph ("crow") panel kurva, yang dibuka sebagai satu sheet.
 * Wadah ini juga pasangan wadah sheet ("tl"), jadi membuka alat apa pun memorphkan wadah yang sama.
 *
 * Selama daftar terbuka: tombol Play memutar HANYA segmen antara dua keyframe (diulang), lewat [EditorState.playLoopRange].
 */
@Composable
internal fun TimelineHost(ed: EditorState, id: String?, open: MutableState<Boolean>, sch: MorphChannel?, tlBg: Color, modifier: Modifier, timeline: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    // buka: pegas sedikit membal (mekar); tutup: hampir kritis supaya kembali bersih
    val p by animateFloatAsState(if (open.value) 1f else 0f, if (open.value) xSpring(m, .78f, 500f) else xSpring(m, .94f, 560f), label = "cl")
    var pick by remember { mutableIntStateOf(-1) }
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(open.value) {
        if (!open.value) { pick = -1; if (wasOpen && ed.playing) ed.pause() }   // daftar ditutup saat Play segmen: berhenti, jangan lanjut memutar rentang lama
        wasOpen = open.value
    }
    // sheet kurva sudah ditutup: tunggu morph balik selesai, lalu lepas pilihan supaya baris bisa ditekan lagi
    LaunchedEffect(ed.panel == null, pick) {
        if (ed.panel == null && pick >= 0) { snapshotFlow { sch?.p() ?: 0f }.first { it <= .01f }; pick = -1 }
    }
    BackHandler(enabled = open.value && ed.panel == null) { open.value = false }
    val c = id?.let { ed.clipOf(it) }
    val segs by remember(ed, id) { derivedStateOf { if (id == null) emptyList() else changedCurves(ed, id) } }
    val live: List<CRow> = if (c == null || id == null) emptyList() else {
        val list = segs
        val base = list.mapNotNull { (k, i) ->
            val ease = c.kf[k]?.getOrNull(i)?.ease ?: return@mapNotNull null
            val def = propDef(k) ?: efxPropDef(c, k) ?: stylePropDef(k)
            CRow(k, i, false, ease, CURVE_ID[k] ?: def?.l ?: k, def?.icon ?: Sym.Tune)
        }
        // "Semua" = satu kendali untuk semua kurva di segmen ini; [eases] memuat kurva tiap baris supaya kartunya bisa menunjukkan seragam / campuran
        if (base.size > 1) listOf(CRow(base[0].k, base[0].i, true, base[0].ease, "Semua", Sym.AllInclusive, base.map { it.ease })) + base else base
    }
    // selama Play daftar dibekukan: baris tidak berganti saat playhead menyentuh ujung segmen
    val frozen = remember(ed.playing) { live }
    val rows = if (ed.playing && open.value) frozen else live
    val hold = remember { arrayOf<List<CRow>>(emptyList()) }; if (rows.isNotEmpty()) hold[0] = rows
    val shown = if (rows.isNotEmpty()) rows else hold[0]
    // rentang putar: irisan semua segmen yang tampil = keyframe sebelum playhead -> keyframe sesudahnya (waktu GLOBAL)
    val range: Pair<Double, Double>? = if (!open.value || c == null || rows.isEmpty()) null else {
        var lo = Double.NEGATIVE_INFINITY; var hi = Double.POSITIVE_INFINITY
        for (r in rows) {
            val arr = c.kf[r.k] ?: continue; val x = arr.getOrNull(r.i) ?: continue; val y = arr.getOrNull(r.i + 1) ?: continue
            lo = max(lo, x.t); hi = min(hi, y.t)
        }
        if (lo.isFinite() && hi.isFinite() && hi - lo > .05) ed.toGlobal(c.start + lo) to ed.toGlobal(c.start + hi) else null
    }
    SideEffect { ed.playLoopRange = range }
    DisposableEffect(Unit) { onDispose { ed.playLoopRange = null } }
    // wadah timeline TANPA bingkai: warna & sudutnya tidak berubah (sama dengan latar halaman), hanya isinya yang bermorph
    MorphFrame(sch, "tl", false, modifier, bg = { tlBg }, radius = 0.dp) {
        Box(Modifier.fillMaxSize()) {
            // timeline memadat jadi jalur tipis ke tengah (baris kurva TUMBUH dari jalur itu), memudar cepat
            Box(Modifier.fillMaxSize().morphOut(sch).graphicsLayer {
                val e = p.coerceIn(0f, 1f)
                alpha = 1f - sstep(0f, .42f, e); val k = 1f - .12f * e; scaleX = 1f - .04f * e; scaleY = k
            }) { timeline() }
            if (p > .01f || open.value) {
                val ctrl = ed.panel == null
                val stride = with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.toPx() }
                Column(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEachIndexed { n, r ->
                        val d0 = n.coerceAtMost(6) * .05f
                        // progres baris: tiap baris mulai bergiliran, tapi semuanya selesai bersamaan (0..1, boleh sedikit > 1 karena pegas)
                        val rp: () -> Float = { ((p - .04f - d0) / (.96f - d0)).coerceIn(0f, 1.12f) }
                        val selected = pick == n
                        val card: @Composable () -> Unit = {
                            CurveCard(r.label, r.icon, r.eases, r.all, Modifier.fillMaxWidth(), contentAlpha = { sstep(.4f, .9f, rp()) }, draw = { sstep(.45f, 1f, rp()) },
                                onClick = if (selected) null else if (ctrl && pick < 0) ({ hap.click(); pick = n; if (id != null) openCurve(ed, id, r.k, r.i, r.all) }) else null)
                        }
                        // baris yang diketuk = elemen bersama: DIBAWA utuh naik jadi kepala sheet kurva; baris lain diserap ke arahnya
                        Box(Modifier.graphicsLayer {
                            val q = rp(); val e = if (q <= 1f) sstep(0f, 1f, q) else q
                            // baris tumbuh dari jalur tipis (seperti klip di timeline) jadi kartu penuh
                            alpha = sstep(0f, .3f, q); scaleY = .3f + .7f * e; scaleX = .92f + .08f * e; translationY = (1f - e.coerceAtMost(1f)) * 10.dp.toPx()
                            if (pick >= 0 && !selected) {
                                val g = sstep(0f, .40f, sch?.p() ?: 0f)
                                alpha *= 1f - g; val k = 1f - .12f * g; scaleX *= k; scaleY *= k
                                translationY += (pick - n) * stride * .34f * g
                            }
                        }) {
                            if (selected) MorphPart(sch, "crow", false, Modifier.fillMaxWidth()) { card() } else card()
                        }
                        if (r.all && shown.size > 1) Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun KfStatus(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    val times = ed.allKf(c); val at = times.any { abs(it - ed.tc) < KfTol.eps }; val idx = times.count { it <= ed.tc + KfTol.eps }
    val auto = isArmed(c)   // klip sudah punya key -> perubahan berikutnya auto-keyframe di playhead
    val base = if (times.isEmpty()) (if (auto) "Keys outside this clip" else "No keyframes yet") else if (at) "On keyframe $idx of ${times.size}" else if (times.size == 1) "1 keyframe" else "${times.size} keyframes"
    StatusLine(if (auto) "$base · Auto" else base, times.isNotEmpty(), at)
}

@Composable
internal fun PaneCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp), content = content)
}

/**
 * Slider kapsul gaya Material 3 Expressive.
 * - trek tebal berbentuk pil: bagian aktif (primary) dan sisa (tonal) dipisah celah di sekitar gagang
 * - gagang berupa kapsul vertikal yang MEMUAI (lebih lebar + lebih tinggi + trek ikut menebal) begitu disentuh
 * - titik kecil menandai nilai default; gagang "menempel" (magnet + haptik) saat melewatinya
 * - gestur ikut aturan sheet: dominan horizontal langsung diklaim, dominan vertikal dilepas ke scroll
 * `follow` = true mematikan peredam pegas (dipakai bila nilai digerakkan dari luar tiap frame, mis. playback).
 */
@Composable
internal fun CapsuleSlider(
    value: Double, min: Double, max: Double, step: Double, def: Double?, onChange: (Double) -> Unit, onEnd: () -> Unit,
    modifier: Modifier = Modifier, compact: Boolean = false, follow: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    var down by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<Double?>(null) }
    val onC by rememberUpdatedState(onChange); val onE by rememberUpdatedState(onEnd); val vNow by rememberUpdatedState(value)
    val range = (max - min).coerceAtLeast(1e-9)
    val target = (((local ?: value) - min) / range).toFloat().coerceIn(0f, 1f)
    val fr by animateFloatAsState(target, if (follow) tween(0) else if (down) spring(1f, 1500f) else spring(.78f, 420f), label = "csf")
    val grow by animateFloatAsState(if (down) 1f else 0f, m.bounce(2), label = "csg")
    val defFr = def?.let { ((it - min) / range).toFloat().coerceIn(0f, 1f) }
    val trackC = cs.surfaceContainerHighest; val fill = cs.primary; val dotOn = cs.onPrimary; val dotOff = cs.onSurfaceVariant
    // ukuran (dp): [diam, memuai]
    val boxH = if (compact) 56f else 76f
    val trk0 = if (compact) 32f else 44f; val trk1 = if (compact) 42f else 58f
    val thW0 = if (compact) 8f else 10f; val thW1 = if (compact) 15f else 22f
    val thH0 = if (compact) 44f else 60f; val thH1 = if (compact) 54f else 72f
    val padDp = if (compact) 14f else 18f
    Canvas(modifier.fillMaxWidth().height(boxH.dp).pointerInput(min, max, step, def) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false); down = true
            val slop = viewConfiguration.touchSlop; val padPx = padDp * density
            val usable = (size.width - 2 * padPx).coerceAtLeast(1f)
            val f0 = (((local ?: vNow) - min) / range).toFloat().coerceIn(0f, 1f)
            val thumbX = padPx + f0 * usable
            // menyentuh dekat gagang = gagang tidak melompat ke jari; menyentuh trek = gagang menyusul jari
            var offX = if (abs(d.position.x - thumbX) <= 44f * density) thumbX - d.position.x else 0f
            var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = (f0 * 48).toInt(); var inDef = false
            fun push(x: Float) {
                val f = ((x + offX - padPx) / usable).coerceIn(0f, 1f)
                var v = min + f * range
                if (def != null) {
                    val df = (def - min) / range
                    if (abs(f - df) < .02) { v = def; if (!inDef) { inDef = true; hap.click() } } else inDef = false
                }
                if (step > 0) v = (v / step).roundToInt() * step
                v = (Math.round(v * 1e6) / 1e6).coerceIn(min, max)
                val tk = (f * 48).toInt(); if (tk != lastTick) { lastTick = tk; if (!inDef) hap.tick() }
                local = v; if (v != lastV) { lastV = v; onC(v) }
            }
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) { if (!claimed && !cancelled) { offX = 0f; push(ch.position.x) }; break }   // tap = lompat ke titik itu
                val dx = ch.position.x - d.position.x; val dy = ch.position.y - d.position.y
                if (!claimed && !cancelled) {
                    if (abs(dx) > slop * .5f && abs(dx) >= abs(dy) * .8f) claimed = true
                    else if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) cancelled = true
                }
                if (cancelled) break
                if (claimed) { push(ch.position.x); ch.consume() }
            }
            local = null; down = false; if (!cancelled) onE()
        }
    }) {
        val cy = size.height / 2f
        val trk = (trk0 + (trk1 - trk0) * grow).dp.toPx(); val thW = (thW0 + (thW1 - thW0) * grow).dp.toPx(); val thH = (thH0 + (thH1 - thH0) * grow).dp.toPx()
        val pad = padDp.dp.toPx(); val x = pad + fr * (size.width - 2 * pad)
        val gap = (5f + 3f * grow).dp.toPx(); val top = cy - trk / 2f; val rOut = trk / 2f; val rIn = 5.dp.toPx()
        val rx0 = x + thW / 2f + gap; val ax1 = x - thW / 2f - gap
        if (rx0 < size.width - 1f) drawPath(Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(rx0, top, size.width, top + trk, CornerRadius(rIn), CornerRadius(rOut), CornerRadius(rOut), CornerRadius(rIn))) }, trackC)
        if (ax1 > 1f) drawPath(Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, top, ax1, top + trk, CornerRadius(rOut), CornerRadius(rIn), CornerRadius(rIn), CornerRadius(rOut))) }, fill)
        if (defFr != null) {
            val dx = pad + defFr * (size.width - 2 * pad)
            if (abs(dx - x) > thW / 2f + gap + 6.dp.toPx()) drawCircle(if (dx < ax1) dotOn.copy(alpha = .8f) else dotOff.copy(alpha = .7f), 3.dp.toPx(), Offset(dx, cy))
        }
        drawRoundRect(fill, Offset(x - thW / 2f, cy - thH / 2f), Size(thW, thH), CornerRadius(thW / 2f))
    }
}

/** Panel nilai: angka besar + slider kapsul. Tombol ± untuk presisi, reset ke default. */
@Composable
fun DialPanel(title: String, icon: ImageVector, text: String, value: Double, min: Double, max: Double, step: Double, def: Double?, onChange: (Double) -> Unit, onEnd: () -> Unit, extra: @Composable () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    fun snap(v: Double): Double { val r = Math.round(v / step) * step; return (Math.round(r * 1e6) / 1e6).coerceIn(min, max) }
    PaneCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(title, fontSize = 12.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1)
                Text(text, fontSize = 28.sp, fontWeight = FontWeight(800), letterSpacing = (-.5).sp, maxLines = 1)
            }
            extra()
            IBtn(Sym.Refresh, { if (def != null) { onChange(def); onEnd() } }, tonal = true, enabled = def != null && abs(value - def) > 1e-9, size = 40.dp)
        }
        Row(Modifier.padding(top = 4.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IBtn(Sym.Remove, { onChange(snap(value - step)); onEnd() }, tonal = true, enabled = value > min + 1e-9, size = 44.dp)
            CapsuleSlider(value, min, max, step, def, onChange, onEnd, Modifier.weight(1f))
            IBtn(Sym.Add, { onChange(snap(value + step)); onEnd() }, tonal = true, enabled = value < max - 1e-9, size = 44.dp)
        }
    }
}

private val PDEF = FX_DEFAULTS + mapOf("v" to 1.0, "x" to 0.0, "y" to 0.0, "s" to 1.0, "r" to 0.0, "o" to 1.0, "cl" to 0.0, "ct" to 0.0, "cr" to 0.0, "cb" to 0.0, "cq" to 0.0)
private val SHORT = mapOf("v" to "Volume", "x" to "Left–right", "y" to "Up–down", "s" to "Size", "r" to "Rotate", "o" to "Opacity")

@Composable
private fun PropDial(ed: EditorState, id: String, def: PropDef) {
    val c = ed.clipOf(id) ?: return
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur); val v = valOf(c, def.k, tl); val seg = segAt(c, def.k, ed.tc - c.start)
    DialPanel(def.l, def.icon, def.f(v), v, def.min, def.max, def.step, PDEF[def.k], { ed.setProp(id, def.k, it) }, { ed.commit() }) {
        // tombol kurva muncul / hilang dengan melebar halus, bukan loncat
        AnimatedVisibility(seg >= 0, enter = fadeIn(tween(160)) + expandHorizontally(tween(240, easing = SmoothEase)), exit = fadeOut(tween(100)) + shrinkHorizontally(tween(200, easing = SmoothEase))) {
            Box(Modifier.padding(end = 6.dp)) { HeadBtn(Sym.ShowChart, { openCurve(ed, id, def.k, seg) }, shape = RoundedCornerShape(16.dp), size = androidx.compose.ui.unit.DpSize(40.dp, 40.dp)) }
        }
    }
}

internal fun propItem(ed: EditorState, id: String, d: PropDef, c: Clip?): RailItem {
    val a = c?.kf?.get(d.k) ?: emptyList(); val moving = a.any { abs(it.v - a[0].v) > 1e-6 }
    fun cur(): Double { val cc = ed.clipOf(id) ?: return d.min; return valOf(cc, d.k, (ed.tc - cc.start).coerceIn(0.0, cc.dur)) }
    val sl = RailSlider({ cur() }, d.min, d.max, d.step, PDEF[d.k] ?: c?.let { efxParam(it, d.k)?.def }, { ed.setProp(id, d.k, it) }, { ed.commit() }, { d.f(cur()) })
    // tombol kurva muncul di dalam capsule (kanan) bila posisi sekarang ada di antara dua keyframe
    return RailItem(d.k, SHORT[d.k] ?: d.l, d.icon, moving, sl,
        curveSeg = { val cc = ed.clipOf(id); if (cc == null) -1 else segAt(cc, d.k, ed.tc - cc.start) },
        onCurve = { seg -> openCurve(ed, id, d.k, seg) })
}

/** Gabungkan grup item jadi satu daftar + indeks item pertama tiap grup baru (titik pemisah di rel). Grup kosong dilewati. */
internal fun grouped(vararg g: List<RailItem>): Pair<List<RailItem>, List<Int>> {
    val items = ArrayList<RailItem>(); val cuts = ArrayList<Int>()
    g.filter { it.isNotEmpty() }.forEachIndexed { i, l -> if (i > 0) cuts += items.size; items += l }
    return items to cuts
}

private val NO_ITEMS: Pair<List<RailItem>, List<Int>> = emptyList<RailItem>() to emptyList()

private fun speedItem(ed: EditorState, id: String): RailItem =
    RailItem("speed", "Speed", Sym.Speed, slider = RailSlider({ ed.clipOf(id)?.speed ?: 1.0 }, .25, 4.0, .05, 1.0, { v ->
        val c = ed.clipOf(id) ?: return@RailSlider
        val f = ed.project.find(id); val next = f?.let { ed.project.rowsAt(it.path).getOrNull(it.ti)?.clips?.getOrNull(it.ci + 1) }
        val lim = next?.let { it.start - c.start } ?: Double.POSITIVE_INFINITY
        val sp = (v * 100).roundToInt() / 100.0
        // jendela sumber tetap, dur dihitung ulang dari profil waktu (kurva kecepatan ikut berskala)
        ed.modify(id) { retime(it, sp, it.tm, lim) }; ed.seekTo(ed.t)
    }, { ed.commit() }, { "${ed.clipOf(id)?.speed ?: 1.0}x" })) {}

private fun autoPitchItem(ed: EditorState, id: String, c: Clip): RailItem =
    RailItem("keep", "Auto pitch", AIcons.Keep, !c.au.keep) {
        RailToggle(ed.clipOf(id)?.au?.keep != false) { v -> ed.setAudio(id) { it.copy(keep = v) }; ed.commit() }
    }

private fun framingItem(ed: EditorState, id: String, c: Clip): RailItem? {
    if (c.type != "media" || c.isAudioOnly) return null
    return if (c.m != null && isNative(c.m)) RailItem("fit", "Framing", Sym.FitScreen) {
        Chip("Fit", { ed.fitMedia(id, false) }, Modifier.weight(1f))
        Chip("Fill", { ed.fitMedia(id, true) }, Modifier.weight(1f))
    } else RailItem("fit", "Framing", Sym.FitScreen) {
        RailSeg(listOf("cover" to "Fill", "contain" to "Fit"), c.m?.fit ?: "cover", { v -> ed.modify(id) { it.copy(m = it.m!!.copy(fit = v)) }; ed.commit() }, Modifier.weight(1f))
    }
}

private fun toneItem(ed: EditorState, id: String, c: Clip): RailItem? {
    if (c.m?.kind != "sample") return null
    return RailItem("tone", "Tone", Sym.Palette) {
        val hues = listOf(55, 205, 140, 335, 285, 28, 100, 235); val cols = hues.map { oklch(.7, .14, it.toDouble()) }
        RailSwatches(oklch(.7, .14, c.m!!.hue.toDouble()), { col -> val i = cols.indexOf(col); if (i >= 0) { ed.modify(id) { it.copy(m = it.m!!.copy(hue = hues[i])) }; ed.commit() } }, Modifier.weight(1f), list = cols)
    }
}

/**
 * Isi rel untuk satu bagian inspektur + titik pemisah grup. Tiap bagian hanya memuat satu urusan:
 *  xform  = posisi & ukuran | putar & miring | opacity | anchor (+ framing / tone untuk media)
 *  text   = isi, ukuran, berat, font | rata, spasi, baris | kurva
 *  style  = fill / outline / shadow (teks, + pill) atau fill / stroke (shape)
 *  anim   = animasi teks (gaya, unit, durasi, easing, urutan, keluar)
 *  shape  = bentuk, titik | ukuran, stretch
 *  audio  = volume | pitch, kunci pitch | fade | mute
 *  time   = speed | durasi
 *  arrange= urutan layer, visible, lock
 */
private fun inspItems(ed: EditorState, id: String, c: Clip, type: String, section: String, tf: MutableState<TextFieldValue>, fr: FocusRequester): Pair<List<RailItem>, List<Int>> {
    val manage = manageItems(ed, id, c)
    fun mg(vararg k: String) = manage.filter { it.key in k }
    val ts: List<RailItem> = if (type == "text") textStyleItems(ed, id, c) else emptyList()
    val iPaint = ts.indexOfFirst { it.key == "tpaint" }
    val iAnim = ts.indexOfFirst { it.key == "anim" }
    val iCurve = ts.indexOfFirst { it.key == "curve" }
    return when (section) {
        "xform" -> {
            if (c.isAudioOnly) return NO_ITEMS
            val xf = transformItems(ed, listOf(id), id) { k ->
                val seg: () -> Int = { val cc = ed.clipOf(id); if (cc == null) -1 else segAt(cc, k, ed.tc - cc.start) }
                val open: (Int) -> Unit = { sg -> openCurve(ed, id, k, sg) }
                Pair(seg, open)
            }
            grouped(xf.take(5) + listOfNotNull(framingItem(ed, id, c)), xf.drop(5).take(4), xf.drop(9) + listOfNotNull(toneItem(ed, id, c)), mg("ax", "ay"))
        }
        "text" -> {
            val t = c.tx ?: return NO_ITEMS
            val head = listOf(
                propItem(ed, id, XPD["ts"]!!, c), propItem(ed, id, XPD["tw"]!!, c),
                RailItem("font", "Font", Sym.CustomTypography) {
                    RailSeg(listOf("sans" to "Sans", "serif" to "Serif", "mono" to "Mono"), t.font, { v -> ed.modify(id) { it.copy(tx = it.tx!!.copy(font = v)) }; ed.commit() }, Modifier.weight(1f))
                },
            )
            grouped(head, if (iPaint > 0) ts.take(iPaint) else emptyList(), if (iCurve >= 0) ts.drop(iCurve) else emptyList())
        }
        "style" -> when (type) {
            "text" -> {
                val t = c.tx ?: return NO_ITEMS
                val paint = if (iPaint < 0) emptyList() else ts.subList(iPaint, if (iAnim < iPaint) ts.size else iAnim)
                val pill = RailItem("bg", "Pill", Sym.Pill) {
                    Text("Pill background", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
                    RailToggle(t.bg) { v -> ed.modify(id) { it.copy(tx = it.tx!!.copy(bg = v)) }; ed.commit() }
                }
                grouped(paint, listOf(pill))
            }
            "shape" -> grouped(shapeStyleItems(ed, id, c))
            else -> NO_ITEMS
        }
        "styleEdit" -> when (type) {
            "text" -> {
                val t = c.tx ?: return NO_ITEMS
                val paint = if (iPaint < 0) emptyList() else ts.subList(iPaint, if (iAnim < iPaint) ts.size else iAnim).filter { it.key != "tpaint" }
                val pill = RailItem("bg", "Pill", Sym.Pill) {
                    Text("Pill background", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
                    RailToggle(t.bg) { v -> ed.modify(id) { it.copy(tx = it.tx!!.copy(bg = v)) }; ed.commit() }
                }
                grouped(paint, if ((paintSel["$id#t"] ?: "fill") == "fill") listOf(pill) else emptyList())
            }
            "shape" -> grouped(shapeStyleItems(ed, id, c).filter { it.key != "paints" })
            else -> NO_ITEMS
        }
        "anim" -> if (iAnim < 0) NO_ITEMS else grouped(ts.subList(iAnim, if (iCurve < iAnim) ts.size else iCurve))
        "shape" -> {
            val sh = c.sh ?: return NO_ITEMS
            grouped(
                listOf(
                    RailItem("shape", "Shape", Sym.Category) {
                        RailShapes(PRESET_SHAPES, sh.shape, { k -> ed.modify(id) { pruneStyle(it.copy(name = SHAPES[k]!!.name, sh = it.sh!!.copy(shape = k))) }; ed.commit() }, Modifier.weight(1f))
                    },
                    RailItem("points", "Points", Sym.ConversionPath, sh.shape == "path") {
                        Text(if (sh.shape == "path") "Custom path" else "Edit the outline", Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
                        Chip("Edit points", { openVec(ed, id, false) }, icon = Sym.ConversionPath, height = 36.dp)
                    },
                ),
                listOf(
                    propItem(ed, id, XPD["ss"]!!, c),
                    RailItem("asp", "Stretch", Sym.ExpandContent, slider = RailSlider({ ed.clipOf(id)?.sh?.asp ?: 1.0 }, .2, 3.0, .05, 1.0, { v -> ed.modify(id) { it.copy(sh = it.sh!!.copy(asp = v)) } }, { ed.commit() }, { String.format("%.2f", ed.clipOf(id)?.sh?.asp ?: 1.0) })) {},
                ),
            )
        }
        "audio" -> {
            if (!(c.isAudioOnly || (c.type == "media" && c.m?.kind == "video"))) return NO_ITEMS
            val a = audioItems(ed, id, c, true)   // volume, pitch, kunci pitch, fade in, fade out, mute
            grouped(a.take(1), a.drop(1).take(2), a.drop(3).take(2), a.drop(5))
        }
        "time" -> when {
            type == "text" || type == "shape" -> grouped(emptyList(), mg("time"))
            c.isFrozen -> grouped(listOf(unfreezeItem(ed, id)))   // klip beku: hanya durasi + kembali jadi video
            type == "media" -> grouped(listOf(speedItem(ed, id), autoPitchItem(ed, id, c)),
                listOf(reverseItem(ed, id)) + (if (c.m?.kind == "video") listOf(freezeItem(ed, id)) else emptyList()), listOf(rampItem(ed, id)))
            else -> grouped(listOf(speedItem(ed, id)))
        }
        "arrange" -> grouped(mg("layer", "vis", "lock"))
        else -> NO_ITEMS
    }
}

/** Badan inspektur: SATU rel tombol untuk bagian yang dibuka dari dock. Isi kontrol selalu di dalam capsule tombolnya. */
@Composable
private fun ColumnScope.InspBody(ed: EditorState, id: String, type: String, section: String, focus: Boolean) {
    val c = ed.clipOf(id) ?: return
    if (section == "arrange") { ArrangeGrid(ed); return }
    // teks: state editor diangkat ke sini supaya tidak hilang saat pindah chip
    val tf = remember(id) { mutableStateOf(c.tx?.text.orEmpty().let { s -> TextFieldValue(s, if (focus) TextRange(0, s.length) else TextRange(s.length)) }) }
    val fr = remember { FocusRequester() }
    if (type == "text") {
        LaunchedEffect(tf.value.text) { if (tf.value.text != ed.clipOf(id)?.tx?.text) { ed.modify(id) { it.copy(tx = it.tx!!.copy(text = tf.value.text)) }; delay(600); ed.commit() } }
        LaunchedEffect(Unit) { if (focus && section == "text") { delay(500); ed.textEditId = id } }
    }
    // Shape = wizard dua halaman: pilih bentuk lewat foto, lalu halaman edit (tanpa deretan bentuk lagi)
    if (section == "shape") {
        val cur = c.sh?.shape ?: return
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
        ShapePicker(cur, Modifier.fillMaxSize()) { k ->
            if (k != cur) { ed.modify(id) { pruneStyle(it.copy(name = SHAPES[k]!!.name, sh = it.sh!!.copy(shape = k))) }; ed.commit() }
            if (ed.panel?.parent != null) ed.sheetBack() else openShape(ed, id)
        }
        }
        return
    }
    // Animate teks = wizard: pilih jenis (contoh bergerak), lalu halaman edit
    val animNow = c.tx?.ext?.anim?.style ?: "none"
    if (section == "anim" && type == "text") {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            AnimPicker(animNow, Modifier.fillMaxSize()) { k ->
                if (k != animNow) pickAnim(ed, id, k)   // yang sudah aktif: langsung edit, nilainya tidak diulang
                if (k != "none" && ed.clipOf(id)?.tx?.ext?.anim != null) ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { InspectorPanel(ed, id, "animEdit", false) })
            }
        }
        return
    }
    // Style (teks & shape) = wizard: halaman induk memilih paint (Fill / Outline / Shadow, atau daftar fill + stroke), halaman anak = pengaturannya
    if (section == "style" && (type == "text" || type == "shape")) {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                StylePicker(ed, id) { new ->
                    ed.inspSel.remove("$id#insp#styleEdit")
                    ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) {
                        if (new == null) InspectorPanel(ed, id, "styleEdit", false) else InspectorPanel(ed, id, "newPaint#$new", false, if (new == "fill") "New fill" else "New stroke")
                    })
                }
            }
        }
        return
    }
    if (section.startsWith("newPaint#")) {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            PaintKindPicker(ed, id, section.endsWith("stroke")) {
                ed.sheetBack()   // pemilih jenis diganti halaman parameter: Back dari sana langsung ke daftar paint
                ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { InspectorPanel(ed, id, "styleEdit", false) })
            }
        }
        return
    }
    if (section.substringBefore('#') == "styleEdit" || section == "fillType") {
        // paint yang sedang diedit hilang (Remove / outline dihapus / undo) = otomatis kembali ke daftar paint
        val v = viewOf(c)
        val opened = remember(id) { paintSel["$id#s"] }
        val gone = if (type == "text") {
            val w = paintSel["$id#t"] ?: "fill"; val e = v.tx?.ext
            (w == "stroke" && e?.stroke == null) || (w == "shadow" && e?.shadow == null)
        } else {
            val x = v.sh?.ext
            opened != null && x != null && x.fills.none { it.id == opened } && x.strokes.none { it.id == opened }
        }
        if (gone) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    }
    // Wizard: Transform / Text / Audio / Time = sheet induk berisi kartu tema, tiap kartu membuka sheet anak (section "base#indeksGrup").
    // Mengedit teks langsung dari stage (focus) tetap membuka rel penuh supaya keyboard cepat muncul.
    val wizBase = section.substringBefore('#'); val wizIdx = section.substringAfter('#', "").toIntOrNull()
    if (wizBase in WIZ_SECTIONS && wizIdx == null && !(focus && wizBase == "text")) {
        val (wi, wc) = inspItems(ed, id, c, type, wizBase, tf, fr)
        val wg = wizGroups(wi, wc)
        if (wg.size >= 2) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
                WizardHub(wg) { g ->
                    // kartu Speed curve membuka grafiknya langsung (bukan rel berisi satu tombol)
                    if (wizBase == "time" && g.items.firstOrNull()?.key == "ramp") { openSpeedCurve(ed, id, g.index); return@WizardHub }
                    ed.inspSel.remove("$id#insp#$wizBase#${g.index}")
                    ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { InspectorPanel(ed, id, "$wizBase#${g.index}", false, g.title) }.also { it.wizIdx = g.index })
                }
            }
            return
        }
    }
    val animEdit = section == "animEdit"
    if (animEdit && animNow == "none") { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val edit = section.substringBefore('#') == "shapeEdit"
    val (raw, rawCuts) = inspItems(ed, id, c, type, if (edit) "shape" else if (animEdit) "anim" else if (section == "fillType") "styleEdit" else wizBase, tf, fr)
    val typeItem = if (section == "fillType" || wizBase == "styleEdit") raw.firstOrNull { it.key.startsWith("ftype") } else null
    // fill punya jenis: pilih dulu di sini, parameternya di sheet anak. Paint tanpa jenis langsung tampil parameternya.
    if (section == "fillType" && typeItem != null) {
        fillTypeDone = { ed.sheetBack() }
        val (kind, cols) = editingPaint(ed, id) ?: return
        val first = cols.first()
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            KindCards(first, cols.getOrNull(1) ?: Color(partnerColor(first.toArgb())), kind) { k ->
                val x = viewOf(c).sh?.ext; val sel = paintSel["$id#s"]
                val fid = if (x != null) x.strokes.firstOrNull { it.id == sel }?.fill?.id ?: x.fills.firstOrNull { it.id == sel }?.id ?: x.fills.firstOrNull()?.id
                    else viewOf(c).tx?.ext?.let { if (paintSel["$id#t"] == "stroke") it.stroke?.fill?.id else it.fill?.id }
                if (k != kind && fid != null) { ed.modify(id) { setFillKind(viewOf(it), fid, k) }; ed.commit() }
                ed.sheetBack()
            }
        }
        return
    }
    val wGroup = if (wizIdx != null && wizBase in WIZ_SECTIONS) wizGroups(raw, rawCuts).getOrNull(wizIdx) else null
    val full = wGroup?.items ?: if (edit) raw.filter { it.key != "shape" } else if (animEdit) raw.filter { it.key != "anim" } else if (typeItem != null) raw.filter { it !== typeItem } else raw
    val typeAt = if (typeItem == null) -1 else raw.indexOf(typeItem)
    val cuts = if (wGroup != null || section.contains('#')) emptyList() else if (edit) rawCuts.map { it - 1 } else if (typeAt >= 0) rawCuts.map { if (it > typeAt) it - 1 else it } else rawCuts
    // Shape dan fill: wizard kartu, Type jadi salah satu kartunya
    val group = section.substringAfter('#', "")
    val cards: List<HubCard> = if (edit) {
        val name = SHAPES[c.sh?.shape]?.name ?: "Custom"
        listOf(typeCard(name, true), HubCard("size", "Size", full.filter { it.key != "points" }), HubCard("points", "Points", full.filter { it.key == "points" }))
    } else if (wizBase == "styleEdit" && typeItem != null) {
        val color = full.filter { it.key.startsWith("fcol") || it.key.startsWith("fgrad") || it.key.startsWith("fstop") }
        val grad = full.filter { it.key.startsWith("s:f:") && !it.key.endsWith(":o") }
        val rest = full - color.toSet() - grad.toSet()
        listOf(editingPaint(ed, id).let { p -> typeCard(typeItem.label, false, p?.let { paintBrush(it.first, it.second) }) }, HubCard("color", "Color", color), HubCard("grad", if (typeItem.label == "Linear") "Direction" else "Center & radius", grad),
            HubCard("more", if (rest.any { it.key.startsWith("s:k:") }) "Line" else "Opacity", rest.sortedBy { !it.key.endsWith(":w") }))
    } else emptyList()
    val shown = cards.filter { it.items.isNotEmpty() }
    if (group.isEmpty() && shown.isNotEmpty()) {
        CardHub(shown, columns = true) { card, i ->
            fun child(to: String, title: String) = ed.openChild(PanelSpec(.40f, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { InspectorPanel(ed, id, to, false, title) }.also { it.wizIdx = i })
            when {
                card.key == "type" -> child(if (edit) "shape" else "fillType", "Type")
                card.key == "points" -> openVec(ed, id, false)
                else -> child("$wizBase#${card.key}", card.title)
            }
        }
        return
    }
    val all = shown.firstOrNull { it.key == group }?.items ?: full
    // pilihan chip diingat per bagian: kembali dari halaman Motion curve (sub-halaman) tetap di chip yang sama, bukan reset ke yang pertama
    val ik = "$id#insp#$section"
    var selKey by remember(id, section) { mutableStateOf(ed.inspSel[ik] ?: if (section == "text" && focus) "text" else all.firstOrNull()?.key ?: "") }
    val idx = all.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    // semua kontrol (termasuk tombol kurva) tinggal DI DALAM capsule rel; tidak ada apa-apa di bawahnya.
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
        val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
        MorphPart(sch, "rail", true, Modifier.fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
            PageRailFrame("card${wizIdx ?: ed.panel?.wizIdx ?: -1}", Modifier.fillMaxWidth()) { PropRail(all, idx, 0, ed.railOpen, { ed.railOpen = it }, cuts) { selKey = all[it].key; ed.inspSel[ik] = selKey } }
        } }
    }
}

/* ---------- item rel untuk suara: volume (keyframe + kurva), nada, kunci nada, fade, mute ---------- */

/** Dipakai klip audio (volume sudah ada di rel "arrange", withVolume = false) dan klip video (withVolume = true: volume ikut di sini). */
internal fun audioItems(ed: EditorState, id: String, c: Clip, withVolume: Boolean): List<RailItem> {
    val out = ArrayList<RailItem>(); val au = c.au
    if (withVolume) out += propItem(ed, id, XPD["v"]!!, c)
    out += RailItem("pitch", "Pitch", AIcons.Pitch, au.pit != 0.0, slider = RailSlider({ ed.clipOf(id)?.au?.pit ?: 0.0 }, -12.0, 12.0, 1.0, 0.0,
        { v -> ed.setAudio(id) { it.copy(pit = v) } }, { ed.commit() }, { fmtSt(ed.clipOf(id)?.au?.pit ?: 0.0) })) {}
    out += RailItem("keep", "Pitch lock", AIcons.Keep, !au.keep) {
        Text(if (ed.clipOf(id)?.au?.keep != false) "Keep pitch when speed changes" else "Pitch follows speed", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        RailToggle(ed.clipOf(id)?.au?.keep != false) { v -> ed.setAudio(id) { it.copy(keep = v) }; ed.commit() }
    }
    val mf = min(10.0, max(.5, c.dur / 2))
    out += RailItem("fin", "Fade in", AIcons.FadeIn, au.fi > .04, slider = RailSlider({ ed.clipOf(id)?.au?.fi ?: 0.0 }, 0.0, mf, .1, 0.0,
        { v -> ed.setAudio(id) { it.copy(fi = v) } }, { ed.commit() }, { fmtFade(ed.clipOf(id)?.au?.fi ?: 0.0) })) {}
    out += RailItem("fout", "Fade out", AIcons.FadeOut, au.fo > .04, slider = RailSlider({ ed.clipOf(id)?.au?.fo ?: 0.0 }, 0.0, mf, .1, 0.0,
        { v -> ed.setAudio(id) { it.copy(fo = v) } }, { ed.commit() }, { fmtFade(ed.clipOf(id)?.au?.fo ?: 0.0) })) {}
    out += RailItem("mute", "Mute", AIcons.VolOff, au.mute) {
        Text(if (ed.clipOf(id)?.au?.mute == true) "Muted" else "Sound on", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        RailToggle(ed.clipOf(id)?.au?.mute == true) { v -> ed.setAudio(id) { it.copy(mute = v) }; ed.commit() }
    }
    return out
}

/* ---------- keyframe scrub ---------- */

private class KGroup(var x: Float, val ts: MutableList<Double>)
private fun kGroups(c: Clip, cur: Double, w: Float, span: Float, dn: Float): List<KGroup> {
    val p = w / span; val half = w / 2; val gs = ArrayList<KGroup>()
    // hanya key di jendela yang terlihat (pencarian biner), bukan semua key klip
    val lo = if (p > 0f) cur + (-24 * dn - half) / p else -1e9; val hi = if (p > 0f) cur + (w + 24 * dn - half) / p else 1e9
    for (t in kfTimesBetween(c, max(lo, -.0015), min(hi, c.dur + .0015))) {
        val x = half + ((t - cur) * p).toFloat(); if (x < -24 * dn || x > w + 24 * dn) continue
        val g = gs.lastOrNull()
        if (g != null && x - g.x < 26 * dn) { g.ts.add(t); g.x = (g.x * (g.ts.size - 1) + x) / g.ts.size } else gs.add(KGroup(x, mutableListOf(t)))
    }
    return gs
}

@Composable
internal fun BarBtn(icon: ImageVector, shape: RoundedCornerShape, w: Dp = 36.dp, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val ss = LocalSheetScale.current
    val ww by animateDpAsState(w * ss, m.bounce(2), label = "bw")
    Box(Modifier.size(ww, (50f * ss).dp).clip(shape).background(if (primary) cs.primary else cs.surface).clickable(enabled = enabled) { hap.tick(); onClick() }, Alignment.Center) {
        Ic(icon, tint = if (primary) cs.onPrimary else if (enabled) cs.onSurface else cs.outline, size = sicon(if (primary) 26f else 22f))
    }
}

private fun gemR(a: Double): Double = 40 / (Math.pow(Math.pow(abs(cos(a)), 2.6) + Math.pow(abs(sin(a)), 2.6), 1 / 2.6))
private fun cookieR(a: Double): Double = 45 + 4 * cos(9 * a)

@Composable
fun KeyButton(want: Boolean, modifier: Modifier, onTap: () -> Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(want) { if (want != on) { delay(140); on = want } }
    val prog = remember { Animatable(0f) }
    LaunchedEffect(on) { prog.animateTo(if (on) 1f else 0f, spring(.53f, 260f)) }
    val r by animateDpAsState(if (on) 15.dp else 25.dp, m.bounce(2), label = "kr")
    val burst = remember { Animatable(1f) }; var burstOn by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    val pop = remember { Animatable(1f) }
    Box(modifier.height(sdp(50f)).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(cs.primary).clickable {
        hap.confirm(); val v = onTap(); on = v
        if (!m.reduced) scope.launch {
            burstOn = v; burst.snapTo(0f); launch { burst.animateTo(1f, tween(m.d3)) }
            pop.snapTo(1f); pop.animateTo(.6f, tween(m.d3 / 4)); pop.animateTo(1.12f, tween(m.d3 / 3)); pop.animateTo(1f, tween(m.d3 / 3))
        }
    }) {
        Canvas(Modifier.matchParentSize()) {
            val rr = prog.value.coerceIn(0f, 1f) * size.width * 1.5f
            if (rr > 0f) drawCircle(cs.tertiary, rr, Offset(25.dp.toPx(), size.height / 2))
        }
        Box(Modifier.align(Alignment.CenterStart).padding(horizontal = 9.dp).size(32.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val k = size.minDimension / 100f; val x = prog.value
                val path = Path()
                for (i in 0 until 90) {
                    val a = i / 90.0 * PI * 2; val rd = cookieR(a) + (gemR(a - PI / 4) - cookieR(a)) * x
                    val px = (cos(a) * rd).toFloat(); val py = (sin(a) * rd).toFloat(); if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                translate(size.width / 2, size.height / 2) { rotate(x * 180f, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(path, cs.surface) } } }
                val bc = androidx.compose.ui.graphics.lerp(cs.primary, cs.tertiary, x.coerceIn(0f, 1f))
                val bw = 16.dp.toPx(); val bt = 3.dp.toPx()
                drawRoundRect(bc, Offset(size.width / 2 - bw / 2, size.height / 2 - bt / 2), Size(bw, bt), CornerRadius(bt / 2))
                rotate(90f + (x * 270f), Offset(size.width / 2, size.height / 2)) { drawRoundRect(bc, Offset(size.width / 2 - bw / 2, size.height / 2 - bt / 2), Size(bw, bt), CornerRadius(bt / 2)) }
            }
        }
        Box(Modifier.matchParentSize().padding(start = 50.dp, end = 8.dp), Alignment.Center) {
            AnimatedContent(on, transitionSpec = { (slideInVertically(m.bounce(2)) { it } + fadeIn()) togetherWith (slideOutVertically(m.bounce(2)) { -it } + fadeOut()) }, label = "kt") { o ->
                Text(if (o) "Remove" else "Keyframe", color = if (o) cs.surface else cs.onPrimary, fontWeight = FontWeight(850), fontSize = ssp(14f), maxLines = 1)
            }
        }
        Canvas(Modifier.matchParentSize()) {
            val b = burst.value; if (b < 1f) {
                val q = if (burstOn) b else 1f - b
                for (i in 0 until 8) {
                    val a = i / 8f * (PI * 2).toFloat(); val dst = 34.dp.toPx() * q
                    val bx = 25.dp.toPx()
                    withTransform({ translate(bx + cos(a) * dst, size.height / 2 + sin(a) * dst); rotate(180f * q, Offset.Zero) }) {
                        val sz = 10.dp.toPx() * (1.2f * (1f - q)); drawRoundRect(cs.tertiary.copy(alpha = (1f - q * .4f)), Offset(-sz / 2, -sz / 2), Size(sz, sz), CornerRadius(3.dp.toPx()))
                    }
                }
            }
        }
    }
}

/* ================= curve editor ================= */

internal fun sameE(p: Ease, q: Ease) = p.t == q.t && (p.t != "bezier" || p.p.zip(q.p).all { (a, b) -> abs(a - b) < .005 })

/** Garis panduan magnet saat menyeret handle (nilai 0..1). */
private val SNAPS = doubleArrayOf(0.0, .25, .5, .75, 1.0)

/** true bila kurva melewati nilai akhir / awal (nilai > 1 atau < 0 di suatu titik waktu). */
private fun overshoots(e: Ease): Boolean {
    if (e.t == "hold") return false
    for (q in 0..60) { val v = evalEase(e, q / 60.0); if (v > 1.004 || v < -.004) return true }
    return false
}

/** Geometri kanvas grafik: waktu 0..1 di sumbu x, nilai -0.6..1.6 di sumbu y (ruang untuk overshoot). Semua dalam px. */
private class CGeo(w: Float, h: Float, dn: Float) {
    val x0 = 24f * dn; val x1 = w - 24f * dn
    val top = 14f * dn; val bot = h - 14f * dn
    private val yMin = -.6; private val yMax = 1.6
    fun gx(v: Double): Float = (x0 + v * (x1 - x0)).toFloat()
    fun gy(v: Double): Float = (bot - (v - yMin) / (yMax - yMin) * (bot - top)).toFloat()
    fun ix(px: Float): Double = ((px - x0) / (x1 - x0)).toDouble()
    fun iy(py: Float): Double = yMin + ((bot - py) / (bot - top)).toDouble() * (yMax - yMin)
}

/** Gambar mini sebuah kurva (untuk kartu preset) di seluruh DrawScope. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMiniEase(e: Ease, color: Color, sw: Float, reveal: Float = 1f) {
    val lo = -.3; val hi = 1.4; val n = 48; val path = Path()
    val upto = (n * reveal.coerceIn(0f, 1f)).toInt()
    if (upto < 1) return
    for (q in 0..upto) {
        val u = q.toDouble() / n; val v = evalEase(e, u).coerceIn(lo, hi)
        val x = (u * size.width).toFloat(); val y = ((1 - (v - lo) / (hi - lo)) * size.height).toFloat()
        if (q == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * Motion curve = 3 tingkat nested sheet:
 *   timeline -> [1] daftar kurva (TimelineHost) -> [2] template (CurveTemplatesPage) -> [3] editor (CurvePage)
 * openCurve membuka tingkat 2 untuk satu kurva yang dipilih; tingkat 3 ditumpuk di atasnya lewat [openCurveEditor].
 * Back selalu naik SATU tingkat (ed.back()). [CurveSession] (undo / redo / easing awal) dibagi ke tingkat 2 dan 3,
 * jadi konteks edit tidak hilang saat pindah tingkat.
 */
fun openCurve(ed: EditorState, id: String, k: String, i: Int, all: Boolean = false, toTimeline: Boolean = false) {
    if (ed.playing) ed.pause(); val t0 = ed.t
    val sess = CurveSession(ed.clipOf(id)?.kf?.get(k)?.getOrNull(i)?.ease ?: Ease())
    // dari timeline (belum ada sheet): SATU panel (bukan inspektur + sub-halaman); barisnya naik jadi kepala panel ini
    if (ed.panel == null) {
        ed.openPanel(PanelSpec(.62f, onClose = { ed.commit(); ed.seekTo(t0) }, fromDock = false, flat = true, morph = true, page = true) { CurveSheetPage(ed, id, k, i, all, sess, 0) })
        return
    }
    val base = ed.subs.size + 1   // kedalaman tumpukan saat halaman ini paling atas
    ed.panelSub(onClose = { ed.commit(); ed.seekTo(t0); if (toTimeline) ed.closePanel() }, frac = .62f) { CurveSheetPage(ed, id, k, i, all, sess, base) }
}

/** Ikon & judul kurva: dipakai kartu daftar dan kepala sheet kurva. */
internal fun curveIcon(c: Clip, k: String, all: Boolean): ImageVector =
    if (all) Sym.AllInclusive else (propDef(k) ?: efxPropDef(c, k) ?: stylePropDef(k))?.icon ?: Sym.Tune

internal fun curveTitle(c: Clip, k: String, all: Boolean): String =
    if (all) "Semua" else CURVE_ID[k] ?: (propDef(k) ?: efxPropDef(c, k) ?: stylePropDef(k))?.l ?: k

/** Tulis easing ke segmen i properti k; properti yang berbagi kurva (crop, warp, kanal warna, titik vektor) / [all] ikut di waktu key yang sama. */
internal fun writeCurveEase(ed: EditorState, id: String, k: String, i: Int, all: Boolean, e: Ease) {
    val c0 = ed.clipOf(id) ?: return; val a = c0.kf[k]?.getOrNull(i) ?: return
    val linked = if (all) c0.kf.keys.toList() else if (k in CK) CK else if (isWarpKey(k)) WKEYS.toList() else curveSiblings(c0, k) ?: styleSiblings(c0, k) ?: listOf(k)
    ed.modify(id) { cl -> cl.copy(kf = cl.kf.mapValues { (kk, list) ->
        if (kk == k) list.mapIndexed { j, q -> if (j == i) q.copy(ease = e) else q }
        else if (kk in linked) list.map { q -> if (abs(q.t - a.t) < .0015) q.copy(ease = e) else q }
        else list
    }) }
}

@Composable
private fun HandleReadout(label: String, x: Double, y: Double, modifier: Modifier, active: Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val r by animateDpAsState(if (active) 14.dp else 24.dp, m.bounce(1), label = "hr")
    val bg by animateColorAsState(if (active) cs.tertiaryContainer else cs.surfaceContainer, tween(200), label = "hb")
    Column(modifier.clip(RoundedCornerShape(r)).background(bg).padding(horizontal = 16.dp, vertical = 9.dp)) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1)
        Text(String.format(java.util.Locale.US, "%.2f · %.2f", x, y), fontSize = 18.sp, fontWeight = FontWeight(800), maxLines = 1)
    }
}

/** Persen progres kurva; dibaca di scope-nya sendiri supaya hanya teks ini yang recompose tiap frame. */
@Composable
private fun CurvePct(u: () -> Float, ease: () -> Ease) {
    Text((evalEase(ease(), u().toDouble()) * 100).roundToInt().toString() + "%", Modifier.padding(end = 2.dp), fontSize = 16.sp, fontWeight = FontWeight(850), maxLines = 1)
}

/**
 * Badan editor kurva (grafik + slider Bounce untuk Spring). Dipakai [CurveSheetPage] sebagai mode "edit": kartu grafik adalah pasangan wadah
 * \"gcard\" dari ubin template yang aktif (ubin MEMBESAR jadi grafik), jadi tidak ada panel yang tiba-tiba muncul.
 * [live] = halaman ini paling atas & mode edit aktif (loop pratinjau berjalan); [appear] = progres masuk 0..1.
 */
@Composable
internal fun CurveEditorBody(ed: EditorState, id: String, k: String, i: Int, all: Boolean, sess: CurveSession, ch: MorphChannel?, live: Boolean, appear: () -> Float) {
    val c0 = ed.clipOf(id)
    val arr0 = c0?.kf?.get(k)
    if (c0 == null || arr0 == null || i + 1 >= arr0.size) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val a = arr0[i]; val b = arr0[i + 1]
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    var ease by remember { mutableStateOf(a.ease) }
    // undo / redo / reset dari bilah bawah menulis langsung ke proyek: ikuti nilainya supaya grafik ikut berubah
    LaunchedEffect(a.ease) { if (a.ease != ease) ease = a.ease }
    val orig = sess.orig; val hist = sess.hist; val fut = sess.fut   // dibagi dengan tingkat 2: undo / redo / reset tidak hilang saat pindah tingkat
    var dragIdx by remember { mutableIntStateOf(-1) }
    var snapX by remember { mutableStateOf<Double?>(null) }; var snapY by remember { mutableStateOf<Double?>(null) }
    var playing by remember { mutableStateOf(true) }
    var u by remember { mutableFloatStateOf(0f) }
    val jobRef = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    var touching by remember { mutableStateOf(false) }
    val liftA by animateFloatAsState(if (dragIdx == 0) 1f else 0f, m.bounce(2), label = "la")
    val liftB by animateFloatAsState(if (dragIdx == 2) 1f else 0f, m.bounce(2), label = "lb")
    // kurva crop / warp / kanal warna dipakai bersama: ditangani writeCurveEase
    fun write(e: Ease) = writeCurveEase(ed, id, k, i, all, e)
    fun set(e: Ease) { ease = e; write(e) }
    fun mark() { sess.push(ed, ease) }
    fun jump(e: Ease) { sess.saved = e; set(e); ed.commit() }
    /** u = 0..1 progres segmen; playhead editor ikut (stage menampilkan gerak dengan kurva ini). */
    fun seekU(x: Float, push: Boolean = true) { u = x.coerceIn(0f, 1f); if (!push) return; val cl = ed.clipOf(id) ?: return; ed.seekC(cl.start + a.t + u * (b.t - a.t)) }
    // loop preview (berhenti saat pause / scrub, lanjut dari posisi terakhir)
    val seg = (b.t - a.t).coerceIn(.8, 3.0)
    // `alive` false begitu halaman ini ditutup (selama animasi keluar isinya masih terpasang): loop berhenti supaya tidak menimpa seekTo(t0) saat tutup
    val alive = live
    LaunchedEffect(playing, alive) {
        if (!playing || !alive) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameNanos { it }; var ph = u * seg; var lastPush = 0L
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            // jari menyentuh halaman (geser halaman / tap) -> pratinjau berhenti sejenak supaya gestur tetap ringan.
            // Menyeret handle kurva dikecualikan: stage tetap menampilkan gerak dengan kurva yang sedang diedit.
            if (touching && dragIdx < 0) { last = now; continue }
            ph += (now - last) / 1e9; last = now
            val cyc = seg + .5; if (ph >= cyc) ph -= cyc
            // marker grafik halus tiap frame; render stage (mahal) dibatasi ~30 fps
            val push = now - lastPush >= 30_000_000L; if (push) lastPush = now
            seekU((ph / seg).toFloat(), push)
        }
    }
    val tm = rememberTextMeasurer(cacheSize = 48)
    val ts = remember(cs.onSurfaceVariant) { TextStyle(fontFamily = UiFont, color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight(650)) }
    val zs = remember(cs.onTertiaryContainer) { TextStyle(fontFamily = UiFont, color = cs.onTertiaryContainer, fontSize = 10.sp, fontWeight = FontWeight(700)) }
    // grafik "menggambar" dirinya saat halaman dibuka
    val intro = remember { Animatable(if (m.reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!m.reduced) intro.animateTo(1f, tween(520, easing = SmoothEase)) }

    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        // hanya mengamati (pass Initial, tidak mengonsumsi): tahu kapan jari ada di halaman
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
            touching = false
        }
    }) {
        // ---- grafik interaktif: mengisi sisa tinggi, jadi tidak ada scroll vertikal ----
        Box(Modifier.weight(1f).fillMaxWidth().heightIn(min = 200.dp).padding(horizontal = 16.dp)) {
        MorphFrame(ch, "gcard", true, Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).graphicsLayer {
            // tanpa ubin asal (kurva Custom): kartu tumbuh dari tengah; dengan ubin asal: wadahnya digambar kanal, kartu ini hanya membawa isi
            if (ch == null || !ch.paired("gcard")) { val e = sstep(0f, .45f, appear()); alpha = e; val kk = .94f + .06f * e; scaleX = kk; scaleY = kk }
        }, bg = { cs.surfaceContainerHigh }, radius = 22.dp) {
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = sstep(.34f, .82f, appear()) }) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CurvePct({ u }, { ease })
                Spacer(Modifier.weight(1f))
                IBtn(if (playing) Sym.Pause else Sym.PlayArrow, { hap.click(); playing = !playing }, sel = playing, size = 44.dp)
            }
            Canvas(Modifier.fillMaxWidth().weight(1f).pointerInput(id, i) {
                awaitEachGesture {
                    val dn = awaitFirstDown(requireUnconsumed = false)
                    val g = CGeo(size.width.toFloat(), size.height.toFloat(), density)
                    var h1 = Offset.Zero; var h2 = Offset.Zero; var d1 = 0f; var d2 = 0f; var near = false
                    if (ease.t == "bezier") {
                        val p0 = ease.p
                        h1 = Offset(g.gx(p0[0]), g.gy(p0[1])); h2 = Offset(g.gx(p0[2]), g.gy(p0[3]))
                        d1 = (dn.position - h1).getDistance(); d2 = (dn.position - h2).getDistance()
                        near = min(d1, d2) <= 52f * density
                    }
                    if (!near) {
                        // jauh dari handle = scrub pratinjau (geser horizontal / tap): loop berhenti, marker ikut jari
                        val slop = viewConfiguration.touchSlop; var claimed = false; var cancelled = false
                        while (true) {
                            val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == dn.id } ?: break
                            if (!ch.pressed) { if (!claimed && !cancelled) { playing = false; jobRef[0]?.cancel(); seekU(g.ix(ch.position.x).toFloat()) }; break }
                            val mx = ch.position.x - dn.position.x; val my = ch.position.y - dn.position.y
                            if (!claimed && !cancelled) {
                                if (abs(mx) > slop * .5f && abs(mx) >= abs(my) * .8f) { claimed = true; playing = false; jobRef[0]?.cancel() }
                                else if (abs(my) > slop * 1.5f && abs(my) > abs(mx) * 1.5f) cancelled = true
                            }
                            if (cancelled) break
                            if (claimed) { seekU(g.ix(ch.position.x).toFloat()); ch.consume() }
                        }
                        return@awaitEachGesture
                    }
                    val which = if (d1 <= d2) 0 else 2
                    val off = (if (which == 0) h1 else h2) - dn.position   // handle tidak melompat ke jari
                    jobRef[0]?.cancel(); dragIdx = which; hap.tick(); dn.consume()
                    var lastX = -1.0; var lastY = -1.0
                    while (true) {
                        val ev = awaitPointerEvent(); val ch = ev.changes.first()
                        if (!ch.pressed) break
                        val pos = ch.position + off
                        var nx = g.ix(pos.x).coerceIn(0.0, 1.0); var ny = g.iy(pos.y).coerceIn(-.5, 1.5)
                        var sx = -1.0; var sy = -1.0
                        for (sn in SNAPS) { if (abs(nx - sn) < .025) { nx = sn; sx = sn }; if (abs(ny - sn) < .03) { ny = sn; sy = sn } }
                        if ((sx >= 0 && sx != lastX) || (sy >= 0 && sy != lastY)) hap.tick()
                        lastX = sx; lastY = sy
                        snapX = if (sx >= 0) sx else null; snapY = if (sy >= 0) sy else null
                        val np = ease.p.toMutableList(); np[which] = r3(nx); np[which + 1] = r3(ny)
                        set(ease.copy(p = np)); ch.consume()
                    }
                    dragIdx = -1; snapX = null; snapY = null; mark()
                }
            }) {
                val dn = density; val g = CGeo(size.width, size.height, dn); val e = ease; val pw = g.x1 - g.x0; val ip = intro.value
                val y1 = g.gy(1.0); val y0 = g.gy(0.0)
                // zona overshoot (tonal) + area 0..1
                drawRoundRect(cs.tertiaryContainer.copy(alpha = .4f), Offset(g.x0, g.top), Size(pw, g.bot - g.top), CornerRadius(14f * dn))
                drawRect(cs.surface, Offset(g.x0, y1), Size(pw, y0 - y1))
                val dash = PathEffect.dashPathEffect(floatArrayOf(9f * dn, 7f * dn), 0f)
                drawLine(cs.outline, Offset(g.x0, y1), Offset(g.x1, y1), 1.5f * dn, pathEffect = dash)
                drawLine(cs.outline, Offset(g.x0, y0), Offset(g.x1, y0), 1.5f * dn, pathEffect = dash)
                snapX?.let { drawLine(cs.primary, Offset(g.gx(it), y1), Offset(g.gx(it), y0), 2.5f * dn) }
                snapY?.let { drawLine(cs.primary, Offset(g.x0, g.gy(it)), Offset(g.x1, g.gy(it)), 2.5f * dn) }
                // kurva (jalur penuh, tergambar bertahap saat intro) + bagian yang sudah "dimainkan"
                val full = Path()
                if (e.t == "bezier") { val p = e.p; full.moveTo(g.gx(0.0), g.gy(0.0)); full.cubicTo(g.gx(p[0]), g.gy(p[1]), g.gx(p[2]), g.gy(p[3]), g.gx(1.0), g.gy(1.0)) }
                else for (q in 0..120) { val t = q / 120.0; val px = g.gx(t); val py = g.gy(evalEase(e, t)); if (q == 0) full.moveTo(px, py) else full.lineTo(px, py) }
                val shownPath = if (ip < .999f) Path().also { dst -> val pmz = androidx.compose.ui.graphics.PathMeasure(); pmz.setPath(full, false); pmz.getSegment(0f, pmz.length * ip, dst, true) } else full
                drawPath(shownPath, cs.primaryContainer, style = Stroke(12f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round))
                val uu = u.toDouble(); val steps = max(2, (uu * 90).toInt()); val done = Path()
                for (q in 0..steps) { val t = uu * q / steps; val px = g.gx(t); val py = g.gy(evalEase(e, t)); if (q == 0) done.moveTo(px, py) else done.lineTo(px, py) }
                if (ip > .999f) drawPath(done, cs.primary, style = Stroke(7f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round))
                // handle
                if (e.t == "bezier") {
                    val p = e.p
                    val o = Offset(g.gx(0.0), g.gy(0.0)); val z = Offset(g.gx(1.0), g.gy(1.0))
                    val hs = listOf(Offset(g.gx(p[0]), g.gy(p[1])), Offset(g.gx(p[2]), g.gy(p[3]))); val ls = listOf(liftA, liftB)
                    drawLine(cs.tertiary.copy(alpha = ip), o, hs[0], 3f * dn, StrokeCap.Round); drawLine(cs.tertiary.copy(alpha = ip), z, hs[1], 3f * dn, StrokeCap.Round)
                    for (pt in listOf(o, z)) { drawCircle(cs.surface, 8f * dn, pt); drawCircle(cs.primary, 8f * dn, pt, style = Stroke(3f * dn)) }
                    for (nn in 0..1) {
                        val l = ls[nn]; val sIn = ip * ip
                        drawCircle(cs.tertiary.copy(alpha = .18f + .1f * l), (24f + 12f * l) * dn * sIn, hs[nn])
                        drawCircle(cs.tertiary, (15f + 4f * l) * dn * sIn, hs[nn]); drawCircle(cs.onTertiary, 5f * dn * sIn, hs[nn])
                    }
                }
                // bola penanda (cookie, bahasa visual yang sama dengan keyframe)
                if (ip > .6f) {
                    val bp = Offset(g.gx(uu), g.gy(evalEase(e, uu)))
                    drawLine(cs.primary.copy(alpha = .45f), Offset(g.x0, bp.y), bp, 1.5f * dn, pathEffect = dash)
                    drawLine(cs.primary.copy(alpha = .45f), Offset(bp.x, g.bot), bp, 1.5f * dn, pathEffect = dash)
                    drawKfMarker(bp, 9f * dn * ((ip - .6f) / .4f).coerceIn(0f, 1f), 1f, 0f, cs.primary, cs.surface, cs.surface)
                }
            }
        }
        }
        }
        // ---- slider bounce hanya muncul untuk preset Spring ----
        AnimatedVisibility(ease.t == "spring", enter = androidx.compose.animation.expandVertically(spring(.85f, 420f)) + fadeIn(tween(160)), exit = androidx.compose.animation.shrinkVertically(tween(180, easing = SmoothEase)) + fadeOut(tween(90))) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHigh).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Bounce", fontWeight = FontWeight(750), fontSize = 13.sp, color = cs.onSurfaceVariant)
                Text(String.format(java.util.Locale.US, "%.2f", ease.z), Modifier.padding(start = 8.dp), fontWeight = FontWeight(850), fontSize = 14.sp, color = cs.primary)
                CapsuleSlider(ease.z, .15, .9, .01, .45, { v -> set(ease.copy(z = v)) }, { mark() }, Modifier.weight(1f), compact = true)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/* ================= transition panel ================= */

fun openTransition(ed: EditorState, id: String) {
    val f = ed.project.find(id) ?: return; val prev = ed.project.rowsAt(f.path).getOrNull(f.ti)?.clips?.getOrNull(f.ci - 1) ?: return
    if (ed.playing) ed.pause(); val t0 = ed.t
    val maxD = (max(.3, min(2.0, min(prev.dur, f.c.dur))) * 100).roundToInt() / 100.0
    if (f.c.trans == null) ed.modify(id) { it.copy(trans = Trans("slide", min(.8, maxD))) }
    // langsung sheet (gaya sheet alat: header + rel ubin + slider), tanpa kapsul dock di antaranya
    ed.openPanel(PanelSpec(.40f, onClose = { ed.clipOf(id)?.let { if (it.trans?.type == "none") ed.modify(id) { c -> c.copy(trans = null) } }; ed.commit(); ed.seekTo(t0) }, fromDock = false, dp = SHEET_TOOL_DP, flat = true, morph = true) { TransitionPanel(ed, id, prev.name, maxD) })
}

/** Satu ubin transisi: ikon dalam bentuk yang membulat penuh bila terpilih (sama dengan ubin Filters). */
@Composable
private fun TransTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, mod: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val round = sdp(35f)
    val r by animateDpAsState(if (pr && !selected) 12.dp else if (selected) round else 18.dp, spring(.7f, 520f), label = "tt-r")
    val bg by animateColorAsState(if (selected) cs.primary else cs.surfaceContainerHigh, tween(220), label = "tt-b")
    val fg = if (selected) cs.onPrimary else cs.onSurface
    Column(mod.width(sdp(78f)).melar().clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(sdp(70f)).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg), Alignment.Center) { Ic(icon, tint = fg, size = sicon(28f)) }
        Text(label, Modifier.padding(top = 6.dp).fillMaxWidth(), fontSize = ssp(12f), fontWeight = FontWeight(if (selected) 800 else 600),
            color = if (selected) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun TransitionPanel(ed: EditorState, id: String, prevName: String, maxD: Double) {
    val c = ed.clipOf(id) ?: return; val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val cur = c.trans?.type ?: "none"
    var restart by remember { mutableIntStateOf(0) }
    LaunchedEffect(restart) {
        var ph = 0.0; var last = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }; ph += (now - last) / 1e9; last = now
            val cl = ed.clipOf(id) ?: break; val d = cl.trans?.dur ?: .6
            val s0 = max(0.0, cl.start - d / 2 - .6); val s1 = cl.start + d / 2 + .6; val len = s1 - s0 + .4
            ed.seekC(min(s1, s0 + ph % len))
        }
    }
    val items = remember { listOf("none" to "None") + TRANS }
    val dur = c.trans?.dur ?: .8
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Transition") {
            val nm = TRANS.firstOrNull { it.first == cur }?.second
            StatusLine(if (nm == null) "$prevName → ${c.name}" else "$nm · ${String.format(java.util.Locale.US, "%.2f", dur)}s", nm != null, false)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    val sc = rememberScrollState(); val first = remember { BooleanArray(1) { true } }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val dn = LocalDensity.current.density; val vw = constraints.maxWidth.toFloat()
                        val cellW = 78f * LocalSheetScale.current * dn; val gap = 6f * dn; val lead = 12f * dn
                        val idx = items.indexOfFirst { it.first == cur }.coerceAtLeast(0)
                        RegisterRailSwipe(sc)
                        LaunchedEffect(idx, vw) {
                            val t = (lead + idx * (cellW + gap) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
                            if (first[0]) { first[0] = false; sc.scrollTo(t) } else sc.animateScrollTo(t, spring(1f, 320f))
                        }
                        Row(Modifier.horizontalScroll(sc).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items.forEach { (v, l) ->
                                key(v) {
                                    val pick: () -> Unit = {
                                        hap.click()
                                        if (v == "none") ed.modify(id) { it.copy(trans = null) } else ed.modify(id) { it.copy(trans = Trans(v, it.trans?.dur ?: min(.8, maxD))) }
                                        restart++; Unit
                                    }
                                    TransTile(TRANS_ICONS[v] ?: Sym.Block, l, v == cur, Modifier.tapWhileScrolling(sc) { pick() }, pick)
                                }
                            }
                        }
                    }
                    // durasi: slider ekspresif selebar sheet (sama dengan slider kekuatan di Filters)
                    Box(Modifier.fillMaxWidth().height(sdp(54f)), Alignment.Center) {
                        val sl = RailSlider({ ed.clipOf(id)?.trans?.dur ?: .8 }, .2, max(.25, maxD), .05, min(.8, maxD),
                            { v -> if (ed.clipOf(id)?.trans != null) ed.modify(id) { it.copy(trans = it.trans!!.copy(dur = v)) } },
                            { restart++; ed.commit() }, { String.format(java.util.Locale.US, "%.2fs", ed.clipOf(id)?.trans?.dur ?: .8) })
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (cur == "none") .38f else 1f }) {
                            ExpressiveSlider(sl, Modifier.fillMaxSize(), inset = 44.dp)
                            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Ic(Sym.Timer, tint = cs.onSurfaceVariant, size = sicon(22f))
                                Text(sl.text(), Modifier.widthIn(min = sdp(44f)), fontSize = ssp(15f), fontWeight = FontWeight(800), maxLines = 1, textAlign = TextAlign.End)
                            }
                            if (cur == "none") Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {})
                        }
                    }
                }
            }
        }
    }
}

/* ================= canvas sheets: ratio / background ================= */

/**
 * Menu titik tiga dulu punya satu sheet "Canvas" yang memuat rasio + latar. Sekarang dipecah jadi dua sheet bergaya sama dengan sheet alat lain
 * (header seekbar + judul, satu rel ubin yang menggulir, bilah Batal / Selesai): [openRatioPanel] dan [openBackgroundPanel].
 */
fun openRatioPanel(ed: EditorState) {
    ed.openPanel(PanelSpec(.40f, onClose = { ed.commit() }, fromDock = false, dp = SHEET_TOOL_DP, flat = true, morph = true) { RatioPanel(ed) })
}

fun openBackgroundPanel(ed: EditorState) {
    ed.openPanel(PanelSpec(.40f, onClose = { ed.commit() }, fromDock = false, dp = SHEET_TOOL_DP, flat = true, morph = true) { BackgroundPanel(ed) })
}

/** Rel ubin yang menggulir; ubin terpilih digeser ke tengah (pertama kali langsung, berikutnya dengan pegas). Isi menerima ScrollState untuk ketukan saat rel masih meluncur. */
@Composable
private fun SheetTileRail(selected: Int, cellDp: Float, content: @Composable RowScope.(ScrollState) -> Unit) {
    val sc = rememberScrollState(); val first = remember { BooleanArray(1) { true } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dn = LocalDensity.current.density; val vw = constraints.maxWidth.toFloat()
        val cellW = cellDp * LocalSheetScale.current * dn; val gap = 6f * dn; val lead = 12f * dn
        RegisterRailSwipe(sc)
        LaunchedEffect(selected, vw) {
            val t = (lead + selected * (cellW + gap) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t) } else sc.animateScrollTo(t, spring(1f, 320f))
        }
        Row(Modifier.horizontalScroll(sc).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content(sc) }
    }
}

/** Satu ubin rasio: bingkai rasio digambar di dalam ubin; terpilih = membulat penuh + warna utama (sama dengan ubin transisi / filter). */
@Composable
private fun RatioTile(r: Ratio?, selected: Boolean, mod: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val round = sdp(35f)
    val rad by animateDpAsState(if (pr && !selected) 12.dp else if (selected) round else 18.dp, spring(.7f, 520f), label = "rt-r")
    val bg by animateColorAsState(if (selected) cs.primary else cs.surfaceContainerHigh, tween(220), label = "rt-b")
    val fg = if (selected) cs.onPrimary else cs.onSurface
    val side = sdp(34f).value
    Column(mod.width(sdp(78f)).melar().clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(sdp(70f)).clip(RoundedCornerShape(rad.coerceAtLeast(0.dp))).background(bg), Alignment.Center) {
            if (r != null) {
                val k = side / max(r.w, r.h)
                Box(Modifier.size((r.w * k).dp, (r.h * k).dp).border(2.5.dp, fg, RoundedCornerShape(if (selected) 8.dp else 4.dp)))
            } else Ic(Sym.Tune, tint = fg, size = sicon(28f))
        }
        Text(r?.id ?: "Custom", Modifier.padding(top = 6.dp).fillMaxWidth(), fontSize = ssp(12f), fontWeight = FontWeight(if (selected) 800 else 600),
            color = if (selected) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun RatioPanel(ed: EditorState) {
    val cv = ed.project.canvas; val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    // "Custom" hanya mode tampilan: rasio proyek tetap sampai angka diubah
    var custom by remember { mutableStateOf(RATIOS.none { it.id == cv.rid }) }
    fun upd(rid: String, rw: Int, rh: Int) { val (w, h) = canvasSize(rw, rh); ed.live(ed.project.copy(canvas = CanvasSpec(w, h, rid, rw, rh, ed.project.canvas.bg))) }
    fun pick(r: Ratio) { hap.click(); custom = false; upd(r.id, r.w, r.h) }
    val idx = if (custom) RATIOS.size else RATIOS.indexOfFirst { it.id == cv.rid }.coerceAtLeast(0)
    val d = pxDims(cv.rw, cv.rh)
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Ratio") {}
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    SheetTileRail(idx, 78f) { sc ->
                        RATIOS.forEach { r -> key(r.id) { RatioTile(r, !custom && cv.rid == r.id, Modifier.tapWhileScrolling(sc) { pick(r) }) { pick(r) } } }
                        key("custom") { RatioTile(null, custom, Modifier.tapWhileScrolling(sc) { hap.click(); custom = true }) { hap.click(); custom = true } }
                    }
                    Box(Modifier.fillMaxWidth().height(sdp(54f)).padding(top = 6.dp, start = 16.dp, end = 16.dp), Alignment.Center) {
                        AnimatedContent(custom, transitionSpec = { (fadeIn(tween(160, 60)) + scaleIn(spring(.8f, 520f), .94f)) togetherWith fadeOut(tween(90)) }, label = "rt-info") { c ->
                            if (c) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Stepper(cv.rw, Modifier.weight(1f)) { upd("$it:${cv.rh}", it, cv.rh) }
                                Ic(Sym.Close, tint = cs.onSurfaceVariant, size = 18.dp)
                                Stepper(cv.rh, Modifier.weight(1f)) { upd("${cv.rw}:$it", cv.rw, it) }
                            } else Text("${cv.rw}:${cv.rh}  ·  ${d.first} × ${d.second}", fontSize = ssp(14f), fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1,
                                style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"))
                        }
                    }
                }
            }
        }
    }
}

private val BG_COLORS: List<Int> = listOf(0xFF000000.toInt(), 0xFF101010.toInt(), 0xFFFFFFFF.toInt()) + PAL.take(8)
private val BG_NAMES = listOf("Black", "Charcoal", "White", "Red", "Amber", "Lime", "Green", "Cyan", "Blue", "Violet", "Pink")

/** Satu ubin warna latar: kotak warna (membulat penuh + centang bila terpilih) dengan nama di bawahnya. */
@Composable
private fun BgTile(col: Int, name: String, selected: Boolean, mod: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }; val pr by src.collectIsPressedAsState()
    val round = sdp(35f)
    val rad by animateDpAsState(if (pr && !selected) 12.dp else if (selected) round else 18.dp, spring(.7f, 520f), label = "bt-r")
    val ck by animateFloatAsState(if (selected) 1f else 0f, spring(.6f, 520f), label = "bt-c")
    val c = Color(col)
    val lum = c.red * .299f + c.green * .587f + c.blue * .114f
    Column(mod.width(sdp(78f)).melar().clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(sdp(70f)).clip(RoundedCornerShape(rad.coerceAtLeast(0.dp))).background(c).border(2.dp, cs.outlineVariant, RoundedCornerShape(rad.coerceAtLeast(0.dp))), Alignment.Center) {
            Ic(Sym.Check, Modifier.graphicsLayer { scaleX = ck; scaleY = ck }, tint = if (lum > .55f) Color(0xFF111111) else Color.White, size = sicon(28f))
        }
        Text(name, Modifier.padding(top = 6.dp).fillMaxWidth(), fontSize = ssp(12f), fontWeight = FontWeight(if (selected) 800 else 600),
            color = if (selected) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun BackgroundPanel(ed: EditorState) {
    val cv = ed.project.canvas; val hap = LocalHaptics.current
    fun pick(col: Int) { hap.click(); ed.live(ed.project.copy(canvas = ed.project.canvas.copy(bg = col))) }
    val idx = BG_COLORS.indexOf(cv.bg).coerceAtLeast(0)
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Background") {}
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxWidth()) {
                SheetTileRail(idx, 78f) { sc ->
                    BG_COLORS.forEachIndexed { i, col -> key(col) { BgTile(col, BG_NAMES.getOrElse(i) { "Color" }, cv.bg == col, Modifier.tapWhileScrolling(sc) { pick(col) }) { pick(col) } } }
                }
            }
        }
    }
}

/* ================= export sheet ================= */

/**
 * Sheet Export sengaja minimal (gaya Google Foto): dua pilihan (Resolution, Frame rate) + tombol "Export" di bilah bawah sheet.
 * Menekan Export memulai worker, menutup sheet, dan membuka halaman penuh ([ExportPage]) yang tumbuh dari tombol itu.
 */
fun openExportPanel(ed: EditorState) {
    // export masih berjalan / baru selesai (mis. editor dibuka ulang): langsung ke halaman, bukan sheet pilihan
    if (ExportBus.state.value is ExportState.Run || ExportBus.state.value is ExportState.Done) { ed.exportReq = ExportReq(null); return }
    ExportBus.state.value = ExportState.Idle
    ed.openPanel(PanelSpec(.40f, fromDock = false, dp = SHEET_TOOL_DP, flat = true, morph = true) { ExportPanel(ed) }.also {
        it.action = SheetAction({ "Export" }, { ed.project.dur() > 0.0 }, { ed.exportTrigger?.invoke() })
    })
}

@Composable
private fun ExportCap(label: String, info: String) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label.uppercase(), color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight(700), letterSpacing = .44.sp, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(info, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(700), maxLines = 1, style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"))
    }
}

@Composable
fun ExportPanel(ed: EditorState) {
    val ctx = LocalContext.current; val hap = LocalHaptics.current
    val p = ed.project
    val res = ed.exportRes; val fps = if (ed.exportFps > 0) ed.exportFps else p.fps
    val dims = pxDims(p.canvas.rw, p.canvas.rh, res); val mb = max(.3, p.dur() * (res / 1080.0).pow(2) * (fps / 30.0) * .9 * 1.1)
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }
    DisposableEffect(ed) {
        ed.exportTrigger = trigger@{
            val pr = ed.project
            if (pr.dur() <= 0.0) { Toasts.show("Add something to the timeline first"); return@trigger }
            if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
            hap.heavy()
            ed.beforeExport()
            val rs = ed.exportRes; val fp = if (ed.exportFps > 0) ed.exportFps else pr.fps
            val app = ctx.applicationContext
            // status langsung "Run" supaya halaman export tidak melihat Idle di antara tekan tombol dan worker mulai
            ExportBus.cancelFlag = false
            ExportBus.state.value = ExportState.Run(0f, ExportPhase.Queued, -1L, null, 0L)
            ed.app.scope.launch { ed.app.repo.save(pr); ExportWorker.start(app, pr.id, rs, fp) }
            ed.exportReq = ExportReq(ed.actBounds)
            ed.closePanel()
        }
        onDispose { ed.exportTrigger = null }
    }
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Export") {}
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    ExportCap("Resolution", "${dims.first} × ${dims.second}")
                    Seg(listOf(SegOpt(720, "720p"), SegOpt(1080, "1080p"), SegOpt(1440, "2K"), SegOpt(2160, "4K")), res, { ed.exportRes = it }, height = 44.dp)
                    ExportCap("Frame rate", "About ${String.format(java.util.Locale.US, "%.1f", mb)} MB")
                    Seg(listOf(SegOpt(24, "24"), SegOpt(30, "30"), SegOpt(60, "60")), fps, { ed.exportFps = it }, height = 44.dp)
                }
            }
        }
    }
}
