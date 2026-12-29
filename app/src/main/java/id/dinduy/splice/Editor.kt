@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.distinctUntilChanged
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
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ContentTransform
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.rememberAsyncImagePainter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.math.*

/* =====================================================================================
 * Editor.kt — state editor, stage (preview), timeline, dock, layout halaman editor.
 * Inspector, curve, transition, canvas, export ada di Inspector.kt.
 * Semua mutasi project lewat EditorState (immutable Project + History snapshot).
 * ===================================================================================== */

val RT = 36.dp   // tinggi ruler + jarak ke baris pertama
/** Tinggi klip & baris mengikuti ukuran preview (lihat [TlMetrics]): 40 normal, 52 saat preview kecil (lega), 28 saat preview besar (rapat). */
val CH: androidx.compose.ui.unit.Dp get() = (40f + 12f * TlMetrics.tall - 12f * TlMetrics.compact).dp
val RH: androidx.compose.ui.unit.Dp get() = CH + (6f + 2f * TlMetrics.tall - 1f * TlMetrics.compact).dp
/** radius sudut klip saat diam; dipakai juga oleh jalur, slot drop, dan morph group */
val CLIP_R = 10.dp

sealed interface Sel { val id: String }
data class ClipSel(override val id: String) : Sel
data class JoinSel(override val id: String) : Sel
/** beberapa objek (klip / group) terpilih sekaligus; ids berurutan menurut urutan dipilih */
data class MultiSel(val ids: List<String>) : Sel { override val id: String get() = ids.firstOrNull() ?: "" }

/** animasi container-transform masuk/keluar group: `rect` = kapsul group (px, koordinat timeline) */
/** `oldScope`/`tc0`/`sy0` = level yang ditinggalkan (waktu & scroll-nya), supaya bisa digambar sebagai lapisan yang menyingkir / menyusut selama morph */
class ScopeAnim(val enter: Boolean, val rect: androidx.compose.ui.geometry.Rect?, val oldScope: List<String> = emptyList(), val tc0: Double = 0.0, val sy0: Float = 0f, val gid: String = "")
class DragUi(val id: String, val ox: Float, val oy: Float, val slot: Drop?)
/** sisa jarak (px) klip yang baru dilepas ke posisi akhirnya: ClipView meluncur menutup selisih ini dengan spring */
class SettleUi(val id: String, val dx: Float, val dy: Float)
/** drag titik keyframe yang sedang berlangsung: `ts` = waktu-waktu awal (lokal klip), `delta` = geseran sekarang (dtk) */
class KdUi(val id: String, val ts: List<Double>, val delta: Double)
/** animasi potong: `a` = belahan kiri (id lama), `b` = belahan kanan (klip baru). ClipView menggambar "morph putus" di titik potong. */
class SplitFx(val a: String, val b: String)
/** [flat]: latar sama dengan latar editor (bukan kartu bottom sheet) dan tanpa pegangan sheet. [dp] != null: tinggi sheet normal PERSIS sebesar itu (tanpa nav bar; ditambahkan otomatis), bukan pecahan layar. */
/** [doneBack] true (sheet anak) = tombol Selesai kembali ke sheet induk, bukan menutup seluruh sheet. */
/** [morph] true = inspektur / panel objek: tidak ada "bingkai sheet"; tiap komponen idle bermorph ke komponen sheet (lihat SheetMorph.kt). false = bottom sheet biasa yang naik dari bawah. */
class PanelSpec(val frac: Float = .46f, val onClose: () -> Unit = {}, val fromDock: Boolean = false, val dp: Float? = null, val flat: Boolean = false, val morph: Boolean = false, val page: Boolean = false, val doneBack: Boolean = false, val content: @Composable () -> Unit) {
    /** sheet induk (null = bukan sheet anak) + kunci preview milik induk, dipulihkan saat kembali */
    var parent: PanelSpec? = null
    var parentLock: String? = null
    /** indeks tema wizard bila sheet ini dibuka dari kartu wizard induknya (untuk pasangan judul yang terbang) */
    var wizIdx: Int? = null
    /** > 0 = halaman ikut container transform (kedalaman: induk 1, anak 2, cucu 3); halaman sendiri yang menggambar morph-nya */
    var layer: Int = 0
    var fast: Boolean = false   // pegas halaman yang lebih sigap (sheet Transition)
    /** true = halaman ini membelah keluar dari kartu di sheet induknya (lihat LocalPageSplit) */
    var split = false
    /** tombol hapus di kanan bilah bawah (sebaris Back / undo / redo); null = tidak ada */
    var trash: (() -> Unit)? = null
    /** sheet titik (PointEdit.kt): header SELALU satu baris (seperti sheet menggepeng), tinggi tetap, pegangan sv diabaikan */
    var compact = false
    /** rantai undo: sheet dengan [undoKey] sama berbagi satu "awal sesi" (undo muncul bila ada perubahan sejak sheet pertama rantai itu dibuka). Anak mewarisi dari induk. null = sheet sendiri. */
    var undoKey: Any? = null
    /** true = undo / redo tampil juga di sheet induk (bukan hanya sheet anak) */
    var undoAlways = false
    /** tombol utama bilah bawah: menggantikan "Selesai" selama sheet ini tampil (mis. "Paste"). null = "Selesai" biasa. */
    var action: SheetAction? = null
    /** kapsul di TENGAH bilah bawah, di antara Batal dan Selesai (mis. Visible di sheet Arrange) */
    var middle: (@Composable () -> Unit)? = null
    /** true = bilah bawah tanpa tombol kanan sama sekali (sheet yang hanya pintu ke sheet anak) */
    var bare = false
}

/** Tombol utama di bilah bawah sheet. [label] / [enabled] dibaca saat komposisi, jadi ikut berubah bersama state yang dibacanya. */
class SheetAction(val label: () -> String, val enabled: () -> Boolean, val onClick: () -> Unit)

/** Tombol dock yang baru dipencet (labelnya): ikon + labelnya menjadi PASANGAN morph cincin ikon + judul sheet. Dibersihkan saat sheet selesai menutup. */
object DockPress { var key by mutableStateOf<String?>(null); var panelOpen: () -> Boolean = { false } }
/** `frac` != null: halaman sub memakai tinggi sheet sendiri (pecahan tinggi layar, bukan layar penuh) dan transisinya morph vertikal */
class SubSpec(val onClose: () -> Unit, val bigBefore: Boolean, val frac: Float?, val content: @Composable () -> Unit)

enum class HitKind { None, Ruler, Head, Join, Handle, Kd, Clip, Open, Nav }
/** `nav` = indeks tombol navigasi di ruler (0 = Far kiri, 1 = Near kiri, 2 = Near kanan, 3 = Far kanan); hanya bermakna untuk HitKind.Nav */
class Hit(val kind: HitKind, val clip: Clip? = null, val side: Char = 'r', val kfT: Double = 0.0, val nav: Int = -1)

class EditorState(override val app: AppState, first: Project) : ExportHost {
    /** sheet "Quick Replace" */
    var batchSheet by mutableStateOf(false)
    /** Replace klip satuan: id yang meminta picker, lalu video yang menunggu dipangkas */
    var replaceAsk by mutableStateOf<String?>(null)
    var trim by mutableStateOf<TrimReq?>(null)
    /** posisi geser halaman trim (0..1): editor di bawahnya ikut terdorong */
    var trimSlide by mutableFloatStateOf(0f)
    val hist = History(first)
    override var project by mutableStateOf(first); private set
    var t by mutableDoubleStateOf(0.0); private set
    private var playingState by mutableStateOf(false)
    /** Selama playback, mengubah properti klip armed = merekam gerak (lihat KfTol.live): key di grid frame, segmen linear. */
    var playing: Boolean
        get() = playingState
        private set(v) { playingState = v; KfTol.live = v; KfTol.samples.clear() }
    /** Preview diperbesar (hampir selayar penuh): kontrol idle & header menyingkir, stage tumbuh, transport mini muncul. */
    var stageBig: Boolean
        get() = pvLvl == 2
        set(v) { pvLvl = if (v) 2 else 0 }
    /** Pegangan preview (PreviewHandle.kt). Tingkat = target akhir (-1 kecil, 0 normal, 1 besar, 2 penuh); pv = posisi hidup (-1..1) saat tanpa sheet. */
    var pvLvl by mutableIntStateOf(0)
    var pv by mutableFloatStateOf(0f)
    /** padanan untuk sheet: tingkat -1 memanjang, 0 normal, 1 menggepeng; sv = posisi hidup */
    var svLvl by mutableIntStateOf(0)
    var sv by mutableFloatStateOf(0f)
    var pvDrag by mutableStateOf(false)
    /** geser baris lewat gagang hamburger: from = baris asal, to = baris tujuan saat ini, dy = jarak geser jari (px) */
    class RowDrag(val from: Int, val to: Int, val dy: Float)
    var rowDrag by mutableStateOf<RowDrag?>(null)
    /** gestur preview yang sedang berlangsung SETELAH melewati touch slop (diisi dari stageInput): 0 = tidak ada, 1 = geser, 2 = cubit / gagang (skala + rotasi) */
    var stageGest by mutableIntStateOf(0)
    /** ada jari yang sedang menyentuh stage (sejak sentuh pertama, sebelum touch slop): timeline mengabaikan sentuhan baru selama ini */
    var stageDown = false
    /** halaman editor sedang menutup (animasi jalan): preview terkunci. Membaca state halaman, jadi komposisi ikut bereaksi. */
    var closing: () -> Boolean = { false }
    var pvTick by mutableIntStateOf(0)
    var pvVel = 0f
    val pvGeo = PvGeo()
    var pvCtx: PvCtx = PvCtx.NONE
    /** mode Keys (Fase 5): id klip yang titik keyframe-nya sedang dipilih + waktu LOKAL titik terpilih. Mode hanya hidup selama klip itu tetap terpilih. */
    var kfModeId by mutableStateOf<String?>(null)
    var kfSel by mutableStateOf<List<Double>>(emptyList())
    private var selRaw by mutableStateOf<Sel?>(null)
    var sel: Sel?
        get() = selRaw
        set(v) { selRaw = v; if (kfModeId != null && (v as? ClipSel)?.id != kfModeId) { kfModeId = null; kfSel = emptyList() } }
    /** id klip yang sedang di-inspeksi. Selama non-null, stage & timeline hanya boleh menyentuh klip ini (fokus). */
    var lockId by mutableStateOf<String?>(null)
    /** mode pilih-banyak: ketukan di stage / timeline menambah / mengurangi objek dari pilihan */
    var multiMode by mutableStateOf(false)
    val multiActive: Boolean get() = multiMode && sel is MultiSel
    var pps by mutableFloatStateOf(80f)
    var sy by mutableFloatStateOf(0f)
    /** gulir vertikal sedang berlangsung: menampilkan indikator posisi di tepi kanan timeline */
    var yScrolling by mutableStateOf(false)
    private var yJob: Job? = null; private var yVel = 0f; private var yCarry = 0f
    /** klip yang baru disorot lewat sentuhan di preview (timeline bergulir ke sana, klipnya berdenyut) */
    var revealId by mutableStateOf<String?>(null)
    var revealTick by mutableIntStateOf(0)
    var menu by mutableStateOf(false)
    /** perekam suara aktif (null = tidak merekam). recAt = waktu container saat rekaman mulai; recExtent = ujung rekaman (waktu GLOBAL) agar timeline ikut memanjang. */
    var rec by mutableStateOf<VoiceRec?>(null); private set
    var recAt by mutableStateOf(0.0)
    var recExtent by mutableStateOf(0.0)
    var canUndo by mutableStateOf(false); var canRedo by mutableStateOf(false)
    var missing by mutableStateOf<Set<String>>(emptySet())
    var snapLine by mutableStateOf<Double?>(null)
    /** penanda (waktu global) yang sedang menahan playhead lewat magnet scrub; null = tidak ada */
    var snapMark by mutableStateOf<Double?>(null)
    /** naik tiap penanda dijatuhkan / dihapus: kepala playhead "berdenyut" */
    var markTick by mutableIntStateOf(0)
    var drag by mutableStateOf<DragUi?>(null)
    var settle by mutableStateOf<SettleUi?>(null)
    /** kecepatan horizontal drag klip (px/event, diperhalus) -> klip miring sedikit mengikuti arah gerak */
    var dragVel by mutableFloatStateOf(0f)
    var scrubbing by mutableStateOf(false)
    /** id klip yang sedang di-trim (untuk gagang + label durasi) */
    var trimming by mutableStateOf<String?>(null)
    var kd by mutableStateOf<KdUi?>(null)
    var splitFx by mutableStateOf<SplitFx?>(null)
    var guideV by mutableStateOf(false); var guideH by mutableStateOf(false)
    var tlHpx by mutableIntStateOf(0)
    /** scope = id group dari akar ke group yang sedang dibuka (kosong = proyek). Hanya state tampilan, TIDAK disimpan ke disk. */
    var scope by mutableStateOf<List<String>>(emptyList()); private set
    var isolate by mutableStateOf(false)
    var scopeAnim by mutableStateOf<ScopeAnim?>(null)
    var dens = 1f
    private var lastTapId: String? = null; private var lastTapMs = 0L
    var hap: Haptics = Haptics(null)

    var panel by mutableStateOf<PanelSpec?>(null)
    val subs = mutableStateListOf<SubSpec>()
    var panelBig: Boolean
        get() = svLvl < 0
        set(v) { svLvl = if (v) -1 else 0 }
    var tlWpx by mutableIntStateOf(1080)
    var panelDragDp by mutableStateOf<Float?>(null)
    /** lebar (dp) capsule clip di dock; dipakai sheet supaya bisa mengembang (morph) tepat dari capsule itu */
    var dockW by mutableFloatStateOf(0f)
    /** chip terpilih di inspektur per klip (id -> key); bertahan selama sub-halaman (Motion curve) dibuka lalu ditutup */
    val inspSel = HashMap<String, String>()
    /** rel properti inspektur sedang memuai jadi capsule? (bertahan selama sub-halaman Motion curve dibuka lalu ditutup) */
    var railOpen by mutableStateOf(false)
    /** mode crop: id klip media yang bingkainya sedang diedit. Non-null = stage hanya mengurus gestur bingkai (lihat Crop.kt). */
    var cropId by mutableStateOf<String?>(null)
    /** rasio kunci bingkai (lebar/tinggi piksel); null = bebas */
    var cropAspect by mutableStateOf<Double?>(null)
    var cropAspectKey by mutableStateOf("free")
    /** jari sedang menyeret bingkai (grid aturan sepertiga muncul) */
    var cropActive by mutableStateOf(false)
    var cropHot by mutableIntStateOf(0)
    var fxTouch by mutableStateOf(false)
    /** sisi bingkai yang sedang menempel (magnet): bit 1 kiri, 2 atas, 4 kanan, 8 bawah, 32 tengah-X, 64 tengah-Y */
    var cropSnap by mutableIntStateOf(0)
    /** buffer bingkai terlihat [kiri, atas, kanan, bawah, radius] untuk hit-test & gambar seleksi (hanya thread utama) */
    val fr5 = FloatArray(5)
    /** mode efek gambar (Mask / Key / Warp, lihat FxUI.kt): id klip yang diedit + mode. Non-null = stage hanya mengurus gestur efek. */
    var fxId by mutableStateOf<String?>(null)
    var fxMode by mutableStateOf("")
    /** jari sedang bekerja di stage (overlay menonjolkan yang aktif) + bit magnet: 1 tengah-X, 2 tengah-Y, 4 sudut 0/45/90 */
    var fxActive by mutableStateOf(false)
    var fxSnap by mutableIntStateOf(0)
    /** pen: indeks titik terpilih (-1 = tidak ada) */
    var penSel by mutableIntStateOf(-1)
    /** key: eyedropper menunggu ketukan; latar kotak-kotak untuk melihat transparansi */
    var pickMode by mutableStateOf(false)
    var fxChecker by mutableStateOf(true)
    /** warp: tarik tetangga ikut (lembut), titik terpilih, tampilkan jaring */
    var warpSoft by mutableStateOf(true)
    /** gembok proporsi ukuran (lebar/tinggi): terkunci = keduanya diskala bersama */
    var sizeLock by mutableStateOf(true)
    var warpSel by mutableIntStateOf(-1)
    var warpNet by mutableStateOf(true)

    val painter = Painter()
    val audio = AudioSync(app.ctx)
    val engine = PreviewEngine(app.ctx, audio)
    var glFailed by mutableStateOf(false)
    /** stage GL sudah menggambar frame pertamanya: preview terbang boleh memudar tanpa membuka lubang kosong */
    var stageLive by mutableStateOf(false)
    /** "Preparing": menunggu audio siap + frame awal semua layer sebelum jam mulai */
    var preparing by mutableStateOf(false)
    /** gerbang "Optimizing media": media berat yang belum punya proxy */
    var gate by mutableStateOf<ProxyNeed?>(null)
    var gateShow by mutableStateOf(false)
    /** halaman export penuh ([ExportPage]): non-null = tampil. [ExportReq.from] = kotak tombol Export di bilah sheet, asal morph */
    override var exportReq by mutableStateOf<ExportReq?>(null)
    /** kotak kanvas di stage editor (koordinat root), selalu yang terbaru; halaman export mendarat ke sini saat ditutup */
    override var stageCanvas: androidx.compose.ui.geometry.Rect? = null
    /** kotak (koordinat root) tombol aksi bilah sheet terakhir yang tampil; dibaca saat Export ditekan */
    var actBounds: androidx.compose.ui.geometry.Rect? = null
    /** diisi ExportPanel selama sheet Export terbuka; dipanggil tombol aksi bilah sheet */
    var exportTrigger: (() -> Unit)? = null
    /** pilihan sheet Export diingat selama editor terbuka. exportFps 0 = ikut fps proyek */
    var exportRes by mutableIntStateOf(1080)
    var exportFps by mutableIntStateOf(0)
    var gateForPlay by mutableStateOf(false)
    private val anyway = HashSet<String>()
    private var stackJob: Job? = null
    private var exportWatch: Job? = null
    private val cscope get() = app.scope
    private var playJob: Job? = null; private var animJob: Job? = null; private var flingJob: Job? = null

    init {
        KfTol.setFps(max(first.fps, KEY_GRID_MIN_FPS))   // grid keyframe >= 60 fps: proyek 30 fps tetap menganimasikan gerak dengan resolusi 60 Hz
        KfTol.live = false; KfTol.touched.clear()
        engine.onFail = { android.os.Handler(android.os.Looper.getMainLooper()).post { glFailed = true; warnBasicPreview() } }
        engine.onFirstFrame = { stageLive = true }
        engine.onPreparing = { b -> preparing = b }
        exportWatch = cscope.launch { ExportBus.state.collect { engine.setSuspended(it is ExportState.Run) } }
        checkMissing()
    }

    fun dur() = max(project.dur(), recExtent)
    /** waktu container (timeline dalam scope) di playhead; scope kosong = waktu global */
    val tc: Double get() = if (scope.isEmpty()) t else scopeTime(project, scope, t)
    /** baris timeline container scope aktif */
    val rows: List<Track> get() = if (scope.isEmpty()) project.tracks else project.rowsAt(scope)
    fun toGlobal(x: Double): Double = if (scope.isEmpty()) x else scopeToGlobal(project, scope, x)
    fun seekC(x: Double) = seekTo(toGlobal(x))
    fun animC(x: Double) = animT(toGlobal(x))
    /** proyek yang dikirim ke mesin render: sama dengan project, kecuali mode Isolate (hanya isi group aktif) */
    val renderProject: Project get() {
        // penanda tidak memengaruhi render: dibuang di sini supaya menjatuhkan penanda saat play TIDAK membangun ulang mesin preview
        val p = if (project.markers.isEmpty()) project else project.copy(markers = emptyList())
        return if (isolate && scope.isNotEmpty()) isolatedProject(p, scope) else p
    }
    fun clipOf(id: String?): Clip? = id?.let { project.find(it)?.c }
    val selClip: Clip? get() = (sel as? ClipSel)?.let { clipOf(it.id) }
    private val st get() = app.settings

    fun checkMissing() {
        val bad = verifyMedia(project); missing = bad
        project.leafClips().forEach { c -> val pth = c.m?.path; if (c.m != null && c.m.kind != "sample" && pth != null) { app.preview.mark(pth, c.id !in bad); engine.markMissing(pth, c.id !in bad) } }
        engine.ensureProxies(project)
        if (bad.isNotEmpty()) Toasts.show(if (bad.size == 1) "1 clip lost its source file" else "${bad.size} clips lost their source files")
    }

    /* ---------- seleksi objek (klip / group), satu sumber kebenaran untuk stage, timeline & hierarki ---------- */
    val selIds: List<String> get() = when (val s = sel) { is ClipSel -> listOf(s.id); is MultiSel -> s.ids; else -> emptyList() }
    private fun exists(id: String) = rows.any { r -> r.clips.any { it.id == id } }
    /** objek ini terpilih langsung (seleksi tidak pernah bocor antar level: hanya objek di container scope aktif) */
    fun isPicked(clipId: String): Boolean = clipId in selIds
    fun isPickedViaGroup(clipId: String) = false
    fun fixSel() {
        val s = sel
        when (s) {
            is ClipSel -> if (!exists(s.id)) sel = null
            is MultiSel -> { val keep = s.ids.filter { exists(it) }; if (keep.size != s.ids.size) sel = if (multiMode) MultiSel(keep) else selFor(keep) }
            else -> {}
        }
    }
    private fun selFor(ids: List<String>): Sel? = when {
        ids.isEmpty() -> null
        ids.size == 1 && !multiMode -> ClipSel(ids[0])
        else -> MultiSel(ids)
    }
    fun selectIds(ids: List<String>) { sel = if (multiMode && ids.isEmpty()) MultiSel(emptyList()) else selFor(ids.filter { exists(it) }) }
    fun toggleSel(id: String) {
        val cur = selIds; val next = if (id in cur) cur - id else cur + id
        if (!multiMode) { multiMode = true }
        sel = MultiSel(next); hap.click()
    }
    fun enterMulti() { val cur = selIds; multiMode = true; sel = MultiSel(cur); hap.heavy() }
    fun exitMulti() { multiMode = false; sel = null }
    /** item di level scope aktif yang memuat klip ini (klip itu sendiri bila sudah di level scope) */
    fun itemFor(clipId: String): String {
        val f = project.find(clipId) ?: return clipId
        return if (f.path.size > scope.size && f.path.take(scope.size) == scope) f.path[scope.size] else clipId
    }
    /** layer ini milik container scope aktif (atau di bawahnya)? Objek lain non-interaktif. */
    fun inScope(l: Layer): Boolean = l.path.size >= scope.size && l.path.take(scope.size) == scope
    fun itemOf(l: Layer): String = if (l.path.size > scope.size) l.path[scope.size] else l.c.id
    fun resolveTap(itemId: String): Sel = ClipSel(itemId)

    /* ---------- scope: masuk / keluar group ---------- */
    /** kapsul group di timeline (px, koordinat timeline) pada container-nya SAAT INI */
    private fun capsuleRect(id: String): androidx.compose.ui.geometry.Rect? {
        val f = project.find(id) ?: return null; val ppsPx = pps * dens; val ctc = tc
        val x0 = tlWpx / 2f + ((f.c.start - ctc) * ppsPx).toFloat(); val x1 = tlWpx / 2f + ((f.c.start + f.c.dur - ctc) * ppsPx).toFloat()
        val top = (RT.value + f.ti * RH.value) * dens - sy
        return androidx.compose.ui.geometry.Rect(x0, top, x1, top + CH.value * dens)
    }
    fun enter(id: String) {
        val f = project.find(id) ?: return; if (!f.c.isGroup || f.path != scope || scope.size >= MAX_DEPTH) return
        if (playing) pause()
        scopeAnim = ScopeAnim(true, capsuleRect(id), scope, tc, sy, id); scope = scope + id
        sel = null; multiMode = false; lockId = null; drag = null; hap.heavy()
    }
    /** keluar ke level `level` (= panjang scope baru); group yang barusan dibuka jadi terpilih */
    fun exitTo(level: Int) {
        if (level < 0 || level >= scope.size) return
        val target = scope[level]; val oldScope = scope; val tc0 = tc; val sy0 = sy
        scope = scope.take(level); if (scope.isEmpty()) isolate = false
        scopeAnim = ScopeAnim(false, capsuleRect(target), oldScope, tc0, sy0, target); multiMode = false; lockId = null
        sel = if (exists(target)) ClipSel(target) else null; hap.click()
    }
    fun exit() { if (scope.isNotEmpty()) exitTo(scope.size - 1) }
    /** ketuk item di sheet hierarki: group -> masuk scope-nya; klip -> scope container-nya + pilih */
    fun goTo(id: String) {
        val f = project.find(id) ?: return
        val to = if (f.c.isGroup) f.path + id else f.path
        if (to != scope) { scopeAnim = null; scope = to; if (scope.isEmpty()) isolate = false }
        sel = if (f.c.isGroup) null else ClipSel(id)
        if (!f.c.isGroup) { val c = f.c; val x = tc; if (x < c.start || x > c.start + c.dur) animC(c.start + min(.2, c.dur / 2)) }
    }
    /** scope sudah tidak ada (undo / hapus): naik ke leluhur terdekat. true bila berubah. */
    private fun fixScope(): Boolean {
        var rs = project.tracks; var n = 0
        for (id in scope) { val g = rs.flatMap { it.clips }.firstOrNull { it.id == id && it.isGroup } ?: break; rs = g.children; n++ }
        if (n >= scope.size) return false
        scope = scope.take(n); if (scope.isEmpty()) isolate = false
        scopeAnim = null; fixSel(); return true
    }

    /* ---------- history ---------- */
    /** selisih langkah riwayat bersih (+1 tiap commit / redo, -1 tiap undo; tidak ikut terpangkas batas 80): dipakai bilah sheet anak untuk memunculkan undo / redo hanya saat berguna */
    var histNet by mutableIntStateOf(0)
    fun commit() {
        val p = sortNorm(project)
        if (p.copy(ts = hist.last.ts) == hist.last) { project = p; return }
        val q = p.copy(ts = System.currentTimeMillis())
        hist.push(q); histNet++; project = q; canUndo = hist.canUndo; canRedo = hist.canRedo; persist(); maybeStackGate()
        t = t.coerceIn(0.0, dur())
        if (fixScope()) Toasts.show("Group closed — moved up")
    }
    private var saveJob: Job? = null
    fun persist() { saveJob?.cancel(); saveJob = cscope.launch { delay(350); val p = project; runCatching { app.repo.save(p) } } }
    private fun persistNow() { saveJob?.cancel(); val p = project; cscope.launch { runCatching { app.repo.save(p) } } }
    /** simpan SEKARANG (tanpa menunggu debounce): dipanggil saat menutup supaya urutan kartu di home sudah final sebelum morph menutup */
    fun flush() = persistNow()
    private fun restored(p: Project) {
        project = p; canUndo = hist.canUndo; canRedo = hist.canRedo
        if (fixScope()) Toasts.show("That group is gone — moved up")
        fixSel()
        t = t.coerceIn(0.0, dur()); persist()
    }
    fun undo() { hist.undo()?.let { histNet--; restored(it); hap.tick() } }
    fun redo() { hist.redo()?.let { histNet++; restored(it); hap.tick() } }
    fun live(p: Project) { project = p }
    /** Dorong proyek ke mesin GL SEKARANG (dari thread gestur): shape / mask mengikuti titik di frame yang sama dengan overlay, bukan 1+ frame kemudian lewat snapshotFlow. */
    fun pushRender() { engine.setProject(renderProject) }

    /* ---------- time / playback ---------- */
    fun seekTo(v: Double) { t = v.coerceIn(0.0, dur()) }
    fun seekFrame(v: Double) { val f = project.fps.coerceAtLeast(1); t = (Math.round(v.coerceIn(0.0, dur()) * f) / f.toDouble()).coerceIn(0.0, dur()) }
    fun touchStart() {
        yCarry = if (yJob?.isActive == true) yVel else 0f
        animJob?.cancel(); flingJob?.cancel(); revealJob?.cancel(); yJob?.cancel(); yVel = 0f; yScrolling = false
        if (playing) pause()
    }
    fun isFlinging() = flingJob?.isActive == true || (yJob?.isActive == true && abs(yVel) > 60f * dens)

    /* ---------- gulir vertikal: karet di ujung, luncuran berinersia, jentikan beruntun menumpuk ---------- */
    private fun rubberDim(d: Float) = max(120f * d, tlHpx * .45f)
    private fun rubber(over: Float, dim: Float) = (1f - 1f / (over * .55f / dim + 1f)) * dim
    private fun unrubber(v: Float, dim: Float) = (1f / (1f - (v / dim).coerceIn(0f, .9f)) - 1f) * dim / .55f
    /** posisi "jari" untuk posisi tampil sekarang (kebalikan karet): menangkap timeline yang sedang memantul tidak meloncat */
    fun panYBegin(d: Float): Float {
        yScrolling = true
        val mx = maxSyPx(d); val dim = rubberDim(d)
        return if (sy < 0f) -unrubber(-sy, dim) else if (sy > mx) mx + unrubber(sy - mx, dim) else sy
    }
    fun panY(raw: Float, d: Float) {
        val mx = maxSyPx(d); val dim = rubberDim(d)
        sy = if (raw < 0f) -rubber(-raw, dim) else if (raw > mx) mx + rubber(raw - mx, dim) else raw
    }
    /** lepas jari: meluncur (px/detik, positif = ke baris bawah) lalu memantul halus di ujung. v0 = 0 hanya merapikan posisi. */
    fun flingY(v0: Float, d: Float) {
        yJob?.cancel()
        var v = v0
        if (abs(v) > 200f * d && v * yCarry > 0f) v += yCarry * .8f          // jentikan beruntun: momentum menumpuk
        v *= 1f + .7f * ((abs(v) / d - 1400f) / 2600f).coerceIn(0f, 1f)      // jentikan keras: jangkauan lebih jauh
        yCarry = 0f
        val mx0 = maxSyPx(d)
        if (abs(v) <= 60f * d && sy >= 0f && sy <= mx0) { yScrolling = false; return }
        yScrolling = true; yVel = v
        yJob = cscope.launch {
            if (sy >= 0f && sy <= maxSyPx(d)) {
                var last = androidx.compose.runtime.withFrameNanos { it }
                while (abs(v) > 24f * d) {
                    val now = androidx.compose.runtime.withFrameNanos { it }; val dt = min(.05f, (now - last) / 1e9f); last = now
                    val decay = exp(-dt * 3f)
                    sy += v * (1f - decay) / 3f; v *= decay; yVel = v
                    if (sy < 0f || sy > maxSyPx(d)) break
                }
            }
            val bound = sy.coerceIn(0f, maxSyPx(d))
            if (abs(bound - sy) > .5f) Animatable(sy).animateTo(bound, spring(1f, 260f), v.coerceIn(-1600f * d, 1600f * d)) { sy = value }
            yVel = 0f; yScrolling = false
        }
    }

    fun settleY(d: Float) { if (yJob?.isActive != true) { if (sy < 0f || sy > maxSyPx(d)) flingY(0f, d) else yScrolling = false } }

    /**
     * Objek disentuh di preview: timeline meluncur ke baris klipnya (hanya bila belum terlihat utuh, lalu ditaruh di tengah),
     * playhead ditarik bila berada di luar klip, dan klipnya berdenyut sebentar supaya langsung ketemu.
     */
    fun revealClip(id: String) {
        revealJob?.cancel(); yJob?.cancel(); yScrolling = false
        revealId = id; revealTick++
        revealJob = cscope.launch {
            repeat(2) { androidx.compose.runtime.withFrameNanos { it } }   // tunggu dock / tinggi timeline menyesuaikan seleksi baru
            val f = project.find(id) ?: return@launch
            if (f.path != scope) return@launch
            val x = tc
            if (x < f.c.start - .001 || x > f.c.start + f.c.dur + .001) animC(if (x < f.c.start) f.c.start else f.c.start + f.c.dur)
            val d = dens; val hPx = tlHpx
            if (hPx <= 0 || d <= 0f) return@launch
            val top = (RT.value + f.ti * RH.value) * d - sy
            val viewTop = 30f * d; val viewBot = hPx - 8f * d
            if (top >= viewTop && top + CH.value * d <= viewBot) return@launch
            val target = ((RT.value + f.ti * RH.value + CH.value / 2f) * d - (viewTop + hPx) / 2f).coerceIn(0f, maxSyPx(d))
            if (abs(target - sy) > 1f) Animatable(sy).animateTo(target, spring(.9f, 170f)) { sy = value }
        }
    }
    fun animT(target: Double) {
        animJob?.cancel(); if (playing) pause()
        val to = target.coerceIn(0.0, dur()).toFloat()
        animJob = cscope.launch { Animatable(t.toFloat()).animateTo(to, spring(.876f, 220f)) { seekTo(value.toDouble()) } }
    }
    /**
     * Rentang putar (waktu global) klip yang sedang dipilih / diinspeksi. Selama ada, Play hanya memutar di dalam
     * klip itu (berhenti, atau mengulang bila "Loop playback" menyala, di ujung klip). null = putar seluruh proyek.
     */
    /** Rentang putar sementara (waktu GLOBAL) dari daftar kurva: Play hanya memutar (dan mengulang) antara dua keyframe, bukan seluruh klip / proyek. */
    var playLoopRange: Pair<Double, Double>? = null
    var curveLoop: Pair<Double, Double>? = null
    var curvePt by mutableStateOf<Pair<String, String>?>(null)
    private var slowLoop = false
    private fun playRange(): Pair<Double, Double>? {
        (curveLoop ?: playLoopRange)?.let { return it }
        val id = lockId ?: (sel as? ClipSel)?.id ?: return null
        if (!exists(id)) return null
        val c = clipOf(id) ?: return null
        val a = toGlobal(c.start); val b = min(toGlobal(c.start + c.dur), dur())
        return if (b - a > .001) a to b else null
    }

    /** Magnet klip: ketuk klip saat playhead di luarnya -> timeline meluncur ke tepi terdekat (awal bila playhead sebelum klip, akhir bila sesudah). Playhead di dalam klip = tidak ada tarikan. */
    private fun magnet(c: Clip) {
        val a = c.start; val b = c.start + c.dur; val x = tc
        when { x < a - .005 -> animC(a); x > b + .005 -> animC(b) }
    }

    fun play() {
        if (dur() <= 0.0) return
        animJob?.cancel()
        val rg = playRange()
        val seg = curveLoop ?: playLoopRange
        if (seg != null && seg.second - seg.first < .6) {
            // segmen sangat pendek: putar lambat lewat jam UI (tanpa engine), tidak mungkin lolos keluar segmen
            slowLoop = true; playing = true; playJob?.cancel()
            playJob = cscope.launch {
                var n0 = 0L
                while (playing) androidx.compose.runtime.withFrameNanos { n -> if (n0 == 0L) n0 = n; seekTo(seg.first + (seg.second - seg.first) * ((n - n0) / 1e9 % 1.2).coerceAtMost(1.0)) }
            }
            return
        }
        // klip terpilih: kalau playhead di luar klip atau sudah di ujungnya, timeline ditarik ke awal klip dulu (spring), lalu main
        val pullTo: Double? = if (rg != null) { if (t < rg.first - .02 || t >= rg.second - .02) rg.first else null } else { if (t >= dur() - .02) t = 0.0; null }
        if (project.id == BENCH_ID && t < .5) BenchLog.reset()   // sesi benchmark baru
        playing = true
        playJob?.cancel()
        playJob = cscope.launch {
            if (pullTo != null) {
                val from = t.toFloat()
                if (abs(from - pullTo) > .03) Animatable(from).animateTo(pullTo.toFloat(), spring(.876f, 220f)) { seekTo(value.toDouble()) }
                seekTo(pullTo)
            }
            if (!awaitReady()) { playing = false; return@launch }
            if (!playing) return@launch
            engine.play(project, t)
            val end = rg?.second ?: dur()
            val begin = rg?.first ?: 0.0
            var lastUiNs = 0L; var prevFns = 0L
            while (playing) {
                // master clock: waktu dibaca dari clock engine (jam audio), bukan diakumulasi per frame
                var fns = 0L
                val nt = androidx.compose.runtime.withFrameNanos { ns -> fns = ns; if (engine.clock.running) engine.clock.now(ns) else -1.0 }
                if (prevFns > 0L) Diag.uiFrame(fns - prevFns, panel == null && pv <= .55f)
                prevFns = fns
                if (nt < 0.0) continue
                if (nt >= end) {
                    val benchMore = project.id == BENCH_ID && !BenchLog.done   // benchmark mengulang sendiri: pemanasan + 3 putaran
                    if ((st.loop || playLoopRange != null || curveLoop != null || benchMore) && end > begin) { seekTo(begin); engine.play(project, begin); continue }
                    pause(); seekTo(end); break
                }
                // HP panas: playhead / timeline diperbarui paling sering ~33 fps (tiap pembaruan merekomposisi UI di layar 90-120 Hz, ikut memanaskan HP). Jam & audio tetap utuh.
                val uiMin = max(Perf.uiMinNs, if (Perf.thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE) 30_000_000L else 0L)
                if (uiMin > 0L && fns - lastUiNs < uiMin) continue
                lastUiNs = fns
                seekTo(nt)
                if (glFailed) app.preview.warm(project, nt + .1)
            }
        }
    }

    /** Gerbang ala CapCut: tunggu proxy media berat (progres nyata). false = dibatalkan. */
    private suspend fun awaitReady(): Boolean {
        val ctx = app.ctx
        var need = withContext(Dispatchers.Default) { ProxyStore.pendingFor(ctx, project) }
        if (need.all.none { it !in anyway }) return true
        val t0 = SystemClock.uptimeMillis()
        gateForPlay = true
        try {
            while (playing) {
                val left = need.all.filter { it !in anyway }
                if (left.isEmpty()) return true
                gate = need
                gateShow = need.videoPaths.any { it !in anyway } || SystemClock.uptimeMillis() - t0 > 900L
                delay(250)
                need = withContext(Dispatchers.Default) { ProxyStore.pendingFor(ctx, project) }
            }
            return false
        } finally { gate = null; gateShow = false }
    }

    private fun hasStack(p: Project): Boolean {
        val v = ArrayList<Clip>()
        for (c in p.leafClips()) { val mm = c.m; if (c.type == "media" && mm != null && mm.kind == "video" && mm.path != null) v.add(c) }
        for (i in v.indices) for (j in i + 1 until v.size) {
            val a = v[i]; val b = v[j]
            if (a.start < b.start + b.dur - .05 && b.start < a.start + a.dur - .05) return true
        }
        return false
    }

    /** Mulai menumpuk klip video berat: tampilkan gerbang yang sama (otomatis tutup saat selesai). */
    fun maybeStackGate() {
        if (playing) return
        stackJob?.cancel()
        stackJob = cscope.launch {
            delay(450)
            val p = project
            if (!hasStack(p)) return@launch
            var need = withContext(Dispatchers.Default) { ProxyStore.pendingFor(app.ctx, p) }
            if (need.videoPaths.none { it !in anyway }) return@launch
            gateForPlay = false
            try {
                while (!playing) {
                    if (need.videoPaths.none { it !in anyway }) break
                    gate = need; gateShow = true
                    delay(300)
                    need = withContext(Dispatchers.Default) { ProxyStore.pendingFor(app.ctx, project) }
                }
            } finally { gate = null; gateShow = false }
        }
    }

    /** "Preview anyway": jangan tunggu proxy untuk media ini (sesi ini). */
    fun previewAnyway() { gate?.let { anyway.addAll(it.all) } }
    fun cancelGate() { if (gateForPlay) pause() else previewAnyway() }

    /** Dipanggil sebelum export: lepas semua decoder/audio preview. */
    fun beforeExport() { if (playing) pause(); engine.hold(); audio.stop() }

    fun pause() {
        val was = playing
        playing = false; playJob?.cancel()
        val c = engine.pause()
        if (was && c != null && !slowLoop) seekTo(c)
        slowLoop = false
        if (was) settleRecorded()
    }
    /** Rapikan key rapat berkurva bawaan pada klip terpilih (aksi "Tidy keys"): gerak sama, key jauh lebih sedikit, satu langkah undo. */
    fun tidyKeys() {
        val id = selClip?.id ?: return
        var changed = false
        project = project.mapClip(id) { c0 -> val n = tidyClipKeys(c0); if (n != c0) changed = true; n }
        if (changed) commit()
    }
    /** Selesai merekam gerak (playback berhenti): rangkaian key rapat dirapikan, satu langkah undo. */
    private fun settleRecorded() {
        val ids = KfTol.touched.toList(); KfTol.touched.clear()
        if (ids.isEmpty()) return
        var changed = false
        for (id in ids) project = project.mapClip(id) { c0 -> val n = simplifyLive(c0); if (n != c0) changed = true; n }
        if (changed) commit()
        // selesai rekam: playhead duduk tepat di key terdekat (key hasil rapikan)
        ids.mapNotNull { clipOf(it) }.flatMap { allKf(it) }.map { toGlobal(it) }.minByOrNull { abs(it - t) }?.let { if (abs(it - t) <= .15) seekTo(it) }
    }
    fun onBackground() { if (rec != null) stopRec(); if (playing) pause(); engine.hold() }
    fun onForeground() { engine.unhold() }
    fun toggle() { if (playing) pause() else play() }
    fun fling(v0: Double, markers: Boolean = true) {
        if (abs(v0) < .15) return
        flingJob?.cancel()
        // fling yang titik berhentinya jatuh dekat penanda "dibelokkan" ke penanda itu dengan pegas (membawa kecepatan awal): mendarat, bukan melewati
        val land = t + v0 / 4.2
        val mk = if (st.snap && markers) project.markers.minByOrNull { abs(it - land) }?.takeIf { abs(it - land) <= 22.0 / pps.coerceAtLeast(1f) && abs(it - t) > .02 && it >= 0.0 && it <= dur() } else null
        if (mk != null) {
            flingJob = cscope.launch { Animatable(t.toFloat()).animateTo(mk.toFloat(), spring(1f, 150f), v0.toFloat()) { seekTo(value.toDouble()) }; seekTo(mk); hap.click() }
            return
        }
        flingJob = cscope.launch {
            var v = v0; var last = androidx.compose.runtime.withFrameNanos { it }
            while (true) {
                val now = androidx.compose.runtime.withFrameNanos { it }; val dt = min(.05, (now - last) / 1e9); last = now
                seekTo(t + v * dt); v *= exp(-dt * 4.2)
                if (abs(v) < .05 || (t <= 0 && v < 0) || (t >= dur() && v > 0)) break
            }
        }
    }
    fun dispose() { cancelRec(); pause(); animJob?.cancel(); flingJob?.cancel(); stackJob?.cancel(); exportWatch?.cancel(); engine.onPreparing = null; audio.release(); engine.release(); persistNow(); app.preview.releaseDecoders(); FilmStrip.release() }

    /* ---------- props / keyframes ---------- */
    fun setProp(id: String, k: String, v: Double) {
        if (project.isLockedId(id)) { lockedToast(); return }
        if (autoGuard(id, k)) return
        project = setObjProp(project, id, k, v, tc)
    }
    /**
     * Tulis bingkai crop (inset kiri/atas/kanan/bawah, pecahan kotak media) dalam SATU mutasi: lewat setPropAt, jadi klip armed otomatis
     * ter-keyframe di playhead (satu gestur = satu key = satu langkah undo), klip biasa mengubah nilai dasar.
     */
    fun setCrop(id: String, l: Double, t: Double, r: Double, b: Double) {
        if (project.isLockedId(id)) { lockedToast(); return }
        if (autoGuard(id, "cl")) return
        val v = normCrop(l, t, r, b, 0.0); val now = tc
        project = project.mapClip(id) { c0 ->
            var c = setPropAt(c0, "cl", v[0], now); c = setPropAt(c, "ct", v[1], now); c = setPropAt(c, "cr", v[2], now); setPropAt(c, "cb", v[3], now)
        }
    }
    /** Kembalikan crop (termasuk sudut) ke penuh; klip armed: jadi key di playhead. */
    fun resetCrop(id: String) {
        if (project.isLockedId(id)) { lockedToast(); return }
        if (autoGuard(id, "cl")) return
        val now = tc
        project = project.mapClip(id) { c0 -> var c = c0; for (k in CK) c = setPropAt(c, k, 0.0, now); c }
        hap.click(); commit()
    }
    /** Bingkai terbesar berasio `aspect` (lebar/tinggi piksel) di dalam kotak media, berpusat di pusat bingkai sekarang. */
    fun fitCropAspect(id: String, aspect: Double) {
        val c = clipOf(id) ?: return; val m = c.m ?: return
        val (bw, bh) = mediaBox(m, project.canvas.w.toFloat(), project.canvas.h.toFloat())
        val tl = (tc - c.start).coerceIn(0.0, c.dur)
        val cp = normCrop(valOf(c, "cl", tl), valOf(c, "ct", tl), valOf(c, "cr", tl), valOf(c, "cb", tl), 0.0)
        val cx = (cp[0] + 1 - cp[2]) / 2; val cy = (cp[1] + 1 - cp[3]) / 2
        val af = aspect * bh / bw                       // lebar/tinggi dalam pecahan kotak
        val fw = min(1.0, af); val fh = fw / af
        val x = cx.coerceIn(fw / 2, 1 - fw / 2); val y = cy.coerceIn(fh / 2, 1 - fh / 2)
        setCrop(id, x - fw / 2, y - fh / 2, 1 - (x + fw / 2), 1 - (y + fh / 2)); commit()
    }
    /** Fit / Fill: skala + posisi supaya BINGKAI TERLIHAT muat (fit) atau menutup (fill) kanvas, berpusat. */
    fun fitMedia(id: String, fill: Boolean) {
        val c = clipOf(id) ?: return; val m = c.m ?: return
        if (project.isLockedId(id)) { lockedToast(); return }
        val W = project.canvas.w.toFloat(); val H = project.canvas.h.toFloat(); val (bw, bh) = mediaBox(m, W, H)
        val tl = (tc - c.start).coerceIn(0.0, c.dur); val cp = cropAt(c, tl)
        val cl = cp?.get(0) ?: 0.0; val ct = cp?.get(1) ?: 0.0; val cr = cp?.get(2) ?: 0.0; val cb = cp?.get(3) ?: 0.0
        val fw = bw * (1 - cl - cr); val fh = bh * (1 - ct - cb)
        val s = (if (fill) max(W / fw, H / fh) else min(W / fw, H / fh)).coerceIn(.02, 30.0)
        val ox = (cl - cr) / 2 * bw; val oy = (ct - cb) / 2 * bh; val r = Math.toRadians(valOf(c, "r", tl))
        // Fit / Fill menghitung dari skala proporsional: regangan & skew dinetralkan dulu
        setProps(id, listOf("ar" to 1.0, "skx" to 0.0, "sky" to 0.0))
        setProp(id, "s", s); setProp(id, "x", -(ox * cos(r) - oy * sin(r)) * s); setProp(id, "y", -(ox * sin(r) + oy * cos(r)) * s)
        hap.click(); commit()
    }
    /* ---------- auto-keyframe: umpan balik ---------- */
    private val autoNoted = HashSet<String>(); private var outToastAt = 0L
    /** klip / group sedang "auto" (armed): ada key di properti keyable mana pun */
    fun isAuto(id: String): Boolean { val c = project.find(id)?.c ?: return false; return isArmed(c) }
    /**
     * true = perubahan DITOLAK (klip armed tapi playhead di luar rentangnya; toast, tidak mengubah apa pun).
     * Selain itu, toast satu kali per klip per sesi saat auto-keyframe pertama kali bekerja.
     */
    private fun autoGuard(id: String, k: String): Boolean {
        val c = project.find(id)?.c ?: return false
        if (autoKeyBlocked(c, k, tc)) {
            val n = SystemClock.uptimeMillis()
            if (n - outToastAt > 1500) { outToastAt = n; Toasts.show("Move the playhead inside this clip"); hap.tick() }
            return true
        }
        if (isArmed(c) && isKeyable(c, k) && autoNoted.add(id)) Toasts.show("Auto-keyframe on for this clip")
        return false
    }
    /** Titik kurva warna: satu gestur mengubah satu kanal sekaligus (lihat setCurveChannel). */
    fun editCurve(id: String, effectId: String, ch: String, f: (Clip, Double) -> Clip) {
        if (project.isLockedId(id)) { lockedToast(); return }
        if (autoGuard(id, efxKey(effectId, "${ch}0"))) return
        val now = tc
        project = project.mapClip(id) { f(it, now) }
    }
    private var basicWarnAt = 0L
    /** Preview jatuh ke jalur Canvas (GL gagal): mask, key warna, dan warp tidak digambar. Beri tahu user (throttle 4 dtk). */
    /** id klip teks yang sedang diketik dari preview */
    var textEditId by mutableStateOf<String?>(null)
    /** pipet warna aktif di atas preview; null = tidak */
    internal var eyedrop by mutableStateOf<Eyedrop?>(null)
    /** halaman cari (tumbuh dari sheet Font / Add effect); null = tertutup */
    internal var search by mutableStateOf<SearchReq?>(null)
    /** halaman cari transisi (tumbuh dari sheet Transition); null = tertutup */
    internal var trSearch by mutableStateOf<TrSearchReq?>(null)
    /** tombol Search bilah bawah yang didaftarkan isi sheet */
    internal val barSearch = mutableStateListOf<BarSearch>()

    fun warnBasicPreview(always: Boolean = false) {
        if (!glFailed) return
        if (!always && !project.usesGlOnlyFx()) return
        val n = SystemClock.uptimeMillis()
        if (n - basicWarnAt > 4000) { basicWarnAt = n; Toasts.show("Basic preview: masks, keying, warp and effects are not shown on this device") }
    }
    private var lockToastAt = 0L
    fun lockedToast() { val n = SystemClock.uptimeMillis(); if (n - lockToastAt > 1500) { lockToastAt = n; Toasts.show("Locked — unlock to edit"); hap.tick() } }
    /** nilai properti klip ATAU group di playhead */
    fun objVal(id: String, k: String) = objValue(project, id, k, tc)
    /** Ubah properti beberapa objek sekaligus secara relatif (nilai baru = rata-rata + selisih); skala dikalikan. */
    fun setMulti(ids: List<String>, k: String, v: Double) {
        val tops = ids.distinct().filter { !project.isLockedId(it) }; if (tops.isEmpty()) { lockedToast(); return }
        val avg = tops.map { objVal(it, k) }.average()
        for (id in tops) {
            val cur = objVal(id, k)
            val nv = if (k == "s" || k == "ar") cur * (v / avg.coerceAtLeast(1e-6)) else cur + (v - avg)
            if (autoGuard(id, k)) continue
            project = setObjProp(project, id, k, nv, tc)
        }
    }
    fun keyObj(id: String, quiet: Boolean = false) { if (project.isLockedId(id)) { lockedToast(); return }; project = keyObject(project, id, tc); if (!quiet) hap.click(); commit() }
    fun allKfObj(id: String): List<Double> = objKfTimes(project, id).sorted()
    fun modify(id: String, f: (Clip) -> Clip) { project = project.mapClip(id, f) }
    /** Tulis banyak properti keyable sekaligus (satu mutasi): klip armed -> auto-keyframe di playhead, sama seperti setProp. Dipakai gestur mask / warp. */
    fun setProps(id: String, kv: List<Pair<String, Double>>) {
        if (kv.isEmpty()) return
        if (project.isLockedId(id)) { lockedToast(); return }
        if (autoGuard(id, kv[0].first)) return
        val now = tc
        project = project.mapClip(id) { c0 -> var c = c0; for ((k, v) in kv) c = setPropAt(c, k, v, now); c }
    }
    fun toggleKey(id: String, k: String) {
        val c = clipOf(id) ?: return; val tl2 = tc - c.start
        if (tl2 < -.001 || tl2 > c.dur + .001) { Toasts.show("Move the playhead inside this clip"); return }
        project = project.mapClip(id) { toggleKeyProp(it, k, tl2) }; hap.click(); commit()
    }
    fun keyNow(id: String, quiet: Boolean = false) { project = project.mapClip(id) { keyHere(it, tc) }; if (!quiet) hap.click(); commit() }
    fun allKf(c: Clip): List<Double> = kfTimesVisible(c).map { r3(c.start + it) }.sorted()

    /* ---------- actions ---------- */
    fun addClip(c: Clip, mode: String) {
        project = placeNew(project, c, mode, scope); commit(); sel = ClipSel(c.id); hap.confirm()
    }
    /** Buat null object (layer kosong) sepanjang klip [childId] dan jadikan induknya. Pose awal netral, jadi anak tidak melompat. */
    fun parentToNull(childId: String) {
        val c = clipOf(childId) ?: return
        if (project.isLockedId(childId)) { lockedToast(); return }
        val n = cShape(NULL_SHAPE, c.start, c.dur)
        project = placeNew(project, n, "overlay", scope).mapClip(childId) { it.copy(par = ParentLink(n.id, 0.0, 0.0, 1.0, 0.0)) }
        commit(); sel = ClipSel(n.id); hap.confirm()
    }
    /** Seperti CapCut: potong sisa footage yang kurang di sambungan transisi, klip sesudahnya merapat (lihat TransTime.kt). */
    fun overlapTransition(id: String) {
        if (project.isLockedId(id)) { lockedToast(); return }
        val next = project.overlapTransition(id, scope)
        if (next == null) { Toasts.show("Clips are too short to overlap"); return }
        project = next; commit(); hap.confirm()
    }
    fun addText() { val c = cText("Your text", tc, 3.0); addClip(c, "overlay"); openInspector(this, c.id, tab = 1, focus = true, fromDock = false) }
    fun addShape() { val c = cShape("cookie", tc, 3.0).let { it.copy(sh = it.sh!!.copy(fill = PAL[(Math.random() * 8).toInt()])) }; addClip(c, "overlay"); openInspector(this, c.id, section = "shape", fromDock = false) }
    fun addAssets(list0: List<Asset>) {
        val aud = list0.filter { it.kind == "audio" }; val list = list0.filter { it.kind != "audio" }
        if (list.isNotEmpty()) {
            // klip media yang dipilih user (dan playhead ada di / menempel pada klip itu) = target sisip; selain itu: baris baru paling atas, tanpa memotong apa pun
            val sc = selClip?.takeIf { it.type == "media" && !it.isAudioOnly && rows.any { r -> r.clips.any { c -> c.id == it.id } } && tc >= it.start - .06 && tc <= it.start + it.dur + .06 }
            val (np, lastId) = insertAtPlayhead(project, list, tc, scope, sc?.id)
            project = np; commit(); lastId?.let { sel = ClipSel(it) }
            val what = if (list.size > 1) "${list.size} clips" else "Clip"
            hap.confirm(); checkMissing()
        }
        if (aud.isNotEmpty()) addAudioAssets(aud)
    }

    /* ---------- audio: tambah, impor, ekstrak, rekam ---------- */

    /** Klip audio berurutan mulai dari playhead, di baris audio (baris baru paling bawah bila tidak muat). */
    fun addAudioAssets(list: List<Asset>) {
        if (list.isEmpty()) return
        var p = project; var cur = tc; var lastId: String? = null
        for (a in list) { val c = cAudio(a, r3(cur)); p = placeAudio(p, c, scope); cur += c.dur; lastId = c.id }
        project = p; commit(); lastId?.let { sel = ClipSel(it) }
        hap.confirm(); checkMissing()
    }

    /** Impor file audio dari pemilih dokumen: disalin ke penyimpanan app, masuk pustaka media, lalu jadi klip di playhead. */
    fun importAudio(uris: List<Uri>) {
        if (uris.isEmpty()) return
        Toasts.show(if (uris.size > 1) "Importing ${uris.size} audio files…" else "Importing audio…")
        cscope.launch {
            val got = ArrayList<Asset>()
            for (u in uris) {
                try {
                    var a = importUri(app.ctx, u)
                    if (a.kind == "image") { a.path?.let { f -> runCatching { File(f).delete() } }; Toasts.show("That file is not audio"); continue }
                    runCatching { app.repo.saveAsset(a) }
                    if (a.kind == "video") a = a.copy(kind = "audio", thumb = null, w = 0, h = 0)   // file video yang dipilih lewat pemilih audio: ambil suaranya saja
                    got += a
                } catch (e: Throwable) { Toasts.show("Could not read that audio file") }
            }
            if (got.isNotEmpty()) addAudioAssets(got)
        }
    }

    /** Ekstrak suara dari klip video terpilih: klip audio baru di baris audio, video dibisukan. */
    fun extractSelAudio() {
        val id = (sel as? ClipSel)?.id ?: return
        if (project.isLockedId(id)) { lockedToast(); return }
        val r = extractAudio(project, id)
        if (r == null) { Toasts.show("Select a video clip to extract its audio"); hap.tick(); return }
        project = r.first; commit(); sel = ClipSel(r.second); hap.confirm(); checkMissing()
    }

    /** Ubah pengaturan suara klip (volume dasar, fade, nada, mute). Pemanggil memanggil commit() di akhir gestur. */
    fun setAudio(id: String, f: (AudioSpec) -> AudioSpec) {
        if (project.isLockedId(id)) { lockedToast(); return }
        project = project.mapClip(id) { it.copy(au = f(it.au)) }
    }
    fun toggleMute(id: String? = null) {
        val i = id ?: (sel as? ClipSel)?.id ?: return; val c = clipOf(i) ?: return
        setAudio(i) { it.copy(mute = !c.au.mute) }; commit(); hap.click();
    }

    fun startRec(): Boolean {
        if (rec != null) return true
        if (playing) pause()
        menu = false; sel = null; multiMode = false
        val r = VoiceRec(app.ctx)
        if (!r.start()) { Toasts.show("Could not start the microphone"); hap.tick(); return false }
        recAt = tc; recExtent = t; rec = r; hap.heavy()
        return true
    }
    /** Berhenti merekam: hasilnya langsung jadi klip audio di tempat rekaman dimulai; playhead kembali ke awal rekaman supaya bisa langsung diputar. */
    fun stopRec() {
        val r = rec ?: return; rec = null; recExtent = 0.0
        val res = r.stop()
        if (res == null) { Toasts.show("Recording too short"); hap.tick(); return }
        val (f, d) = res
        ProxyStore.request(app.ctx.applicationContext, f.path)
        val n = project.leafClips().count { it.isAudioOnly && it.name.startsWith("Voice") } + 1
        val a = Asset(uid("a"), "Voice $n", "audio", f.path, null, d.coerceAtLeast(.3))
        val c = cAudio(a, r3(recAt))
        project = placeAudio(project, c, scope); commit(); sel = ClipSel(c.id); seekC(recAt)
        hap.confirm();
    }
    fun cancelRec() { val r = rec ?: return; rec = null; recExtent = 0.0; r.cancel() }

    /** Split hanya sah bila ada klip terpilih DI scope ini dan playhead berada di dalam rentang klip itu. */
    val canSplit: Boolean get() {
        val id = (sel as? ClipSel)?.id ?: return false; val x = tc
        return rows.any { r -> r.clips.any { it.id == id && x > it.start + .1 && x < it.start + it.dur - .1 } }
    }
    fun split() {
        val id = (sel as? ClipSel)?.id
        if (id == null || !canSplit) { Toasts.show("Move the playhead inside the selected clip to split"); hap.tick(); return }
        val r = splitClip(project, tc, id, scope)
        if (r == null) { Toasts.show("Move the playhead inside the selected clip to split"); return }
        project = r.first
        val nf = project.find(r.second); val lid = nf?.let { project.rowsAt(it.path).getOrNull(it.ti)?.clips?.getOrNull(it.ci - 1)?.id }
        splitFx = if (lid != null) SplitFx(lid, r.second) else null
        commit(); sel = ClipSel(r.second); hap.heavy()
    }
    /** Freeze frame: tahan frame di playhead jadi klip beku (lihat freezeClipAt). */
    val canFreeze: Boolean get() {
        val c = selClip ?: return false
        return c.type == "media" && c.m?.kind == "video" && !c.isFrozen && tc >= c.start - 1e-6 && tc <= c.start + c.dur + 1e-6
    }
    fun freeze() {
        val id = (sel as? ClipSel)?.id
        if (id == null || !canFreeze) { Toasts.show("Select a video clip and put the playhead on the frame to freeze"); hap.tick(); return }
        if (project.isLockedId(id)) { lockedToast(); return }
        val r = freezeClipAt(project, tc, id, scope)
        if (r == null) { Toasts.show("This frame can't be frozen"); return }
        project = r.first; commit(); sel = ClipSel(r.second); hap.heavy()
        project.find(r.second)?.let { seekC(it.c.start + .05) }
    }
    /** Reverse: putar klip mundur. Jendela sumber sama, hanya arahnya berbalik. */
    fun toggleReverse(id: String) {
        val c = clipOf(id) ?: return
        if (c.type != "media" || c.isFrozen || (c.m?.kind != "video" && c.m?.kind != "audio")) return
        if (project.isLockedId(id)) { lockedToast(); return }
        val on = !c.isReversed
        project = reTimeClip(project, id) { setReverse(it, on) }
        if (on && c.m?.kind == "video") c.m?.path?.let { ProxyStore.needSeekable(app.ctx.applicationContext, it) }
        commit(); hap.click(); seekTo(t)
    }
    /** Pasang kurva kecepatan baru (titik kosong = hapus kurva). Panjang klip menyesuaikan; klip sesudahnya terdorong. */
    fun setRamp(id: String, pts: List<RampPt>) {
        if (project.isLockedId(id)) { lockedToast(); return }
        project = reTimeClip(project, id) { withRamp(it, pts) }
        seekTo(t)
    }
    fun enableRamp(id: String) {
        if (project.isLockedId(id)) { lockedToast(); return }
        project = reTimeClip(project, id) { if (it.hasRamp) it else rampFromConstant(it) }
        commit()
    }
    fun duplicate() {
        val s = sel
        if (s is ClipSel) { val r = dupClip(project, s.id, scope) ?: return; project = r.first; commit(); sel = ClipSel(r.second); hap.confirm(); revealObjects(listOf(r.second)); return }
        val r = duplicateObjects(project, selIds, scope = scope) ?: return
        project = r.first; commit(); selectIds(r.second); hap.confirm(); revealObjects(r.second)
    }
    private var revealJob: Job? = null
    /**
     * Timeline + playhead meluncur mulus ke salinan hasil duplikat ([ids], level container aktif).
     * Horizontal: playhead pindah ke awal salinan (pegas yang sama dengan lompat di ruler), kecuali playhead sudah ada di dalam salinan.
     * Vertikal: gulir hanya sejauh yang perlu supaya baris salinan terlihat penuh (salinan massal naik ke baris paling atas, jadi gulir ke atas).
     */
    fun revealObjects(ids: List<String>) {
        val fs = ids.mapNotNull { project.find(it) }.filter { it.path == scope }
        if (fs.isEmpty()) return
        val x = tc
        if (fs.none { x >= it.c.start - .001 && x < it.c.start + it.c.dur - .001 }) animC(fs.minOf { it.c.start })
        val d = dens; val hPx = tlHpx
        if (hPx <= 0 || d <= 0f) return
        val top = fs.minOf { it.ti }; val bot = fs.maxOf { it.ti }
        val hi = top * RH.value * d                                              // baris teratas tepat di bawah ruler
        val lo = (RT.value + bot * RH.value + CH.value) * d + 8f * d - hPx       // baris terbawah masih terlihat
        val target = (if (lo > hi) hi else sy.coerceIn(lo, hi)).coerceIn(0f, maxSyPx(d))
        revealJob?.cancel()
        if (abs(target - sy) > 1f) revealJob = cscope.launch { Animatable(sy).animateTo(target, spring(.876f, 220f)) { sy = value } }
    }
    fun groupSel() {
        val ids = selIds.filter { exists(it) }
        val r = groupObjects(project, ids, tc, scope)
        if (r == null) { Toasts.show("Select at least 2 objects"); hap.tick(); return }
        project = r.first; commit(); multiMode = false; sel = ClipSel(r.second); hap.confirm()
    }
    fun ungroupSel() {
        val gs = selIds.filter { clipOf(it)?.isGroup == true }; if (gs.isEmpty()) { Toasts.show("Select a group to ungroup"); return }
        var p = project; val out = ArrayList<String>()
        for (g in gs) { val r = ungroup(p, g, scope) ?: continue; p = r.first; out += r.second }
        project = p; commit(); multiMode = false; selectIds(out); hap.confirm()
    }
    fun layer(mode: String) {
        val before = project.rowsAt(scope); project = moveLayer(project, selIds, mode, scope)
        if (project.rowsAt(scope).map { r -> r.clips.map { it.id } } == before.map { r -> r.clips.map { it.id } }) { Toasts.show(if (mode == "front" || mode == "forward") "Already in front" else "Already at the back"); hap.tick(); return }
        commit(); hap.confirm()
    }
    /** mata di kepala baris: sembunyikan semua klip baris itu (bila masih ada yang tampil), atau tampilkan semuanya */
    fun toggleRowHidden(ti: Int) {
        val r = rows.getOrNull(ti) ?: return; val ids = r.clips.map { it.id }; if (ids.isEmpty()) return
        project = setHidden(project, ids, r.clips.any { !it.hidden }); commit(); hap.click()
    }
    /** speaker di kepala baris audio: bisukan semua klip baris itu (bila masih ada yang bersuara), atau bunyikan semuanya */
    fun toggleRowMute(ti: Int) {
        val r = rows.getOrNull(ti) ?: return; val ids = r.clips.filter { it.isAudioOnly }.map { it.id }; if (ids.isEmpty()) return
        val mute = r.clips.any { it.isAudioOnly && !it.au.mute }
        for (id in ids) project = project.mapClip(id) { it.copy(au = it.au.copy(mute = mute)) }
        commit(); hap.click()
    }
    /** pindahkan satu baris ke posisi lain (atas = depan) */
    fun moveRow(from: Int, to: Int) {
        val rs = rows; if (from == to || from !in rs.indices || to !in rs.indices) return
        val l = rs.toMutableList(); l.add(to, l.removeAt(from))
        project = sortNorm(project.withRowsAt(scope, l)); commit(); hap.confirm()
    }
    fun setHiddenSel(ids: List<String>, v: Boolean) { project = setHidden(project, ids, v); commit(); hap.click() }
    fun setLockedSel(ids: List<String>, v: Boolean) { project = setLocked(project, ids, v); commit(); hap.click(); }
    fun setAnchorOf(id: String, ax: Double, ay: Double) { if (project.isLockedId(id)) { lockedToast(); return }; project = project.mapClip(id) { setAnchor(it, ax, ay, (tc - it.start).coerceIn(0.0, it.dur)) } }
    fun setDuration(id: String, d: Double) { if (project.isLockedId(id)) { lockedToast(); return }; project = setClipDuration(project, id, d) }
    fun renameObj(id: String, n: String) { val nm = n.trim().ifBlank { return }; project = project.mapClip(id) { it.copy(name = nm) }; commit() }
    fun deleteSel() {
        val ids = selIds.distinct(); if (ids.isEmpty()) return
        val locked = ids.filter { project.isLockedId(it) }; if (locked.isNotEmpty()) { lockedToast(); return }
        project = deleteObjects(project, ids); sel = if (multiMode) MultiSel(emptyList()) else null; commit(); hap.heavy()
    }
    /* ---------- copy / paste klip, paste atribut (Clipboard.kt) ---------- */
    val canPaste: Boolean get() = Pasteboard.clips.isNotEmpty()
    /** klip sumber atribut = yang dipilih user di clipboard (bila yang disalin lebih dari satu), kalau tidak klip pertama */
    val attrSource: Clip? get() = Pasteboard.clips.getOrNull(Pasteboard.src)?.clip
    /** Salin klip terpilih (satu atau banyak, group ikut isinya). Klip terkunci pun boleh disalin. */
    fun copySel() {
        val items = captureClips(project, selIds.filter { exists(it) }, tc, scope); if (items.isEmpty()) return
        Pasteboard.clips = items; Pasteboard.src = 0; Pasteboard.attrPick = emptySet()
        hap.confirm()
        Flash.show(Sym.ContentCopy, if (items.size == 1) "Copied" else "Copied ${items.size} clips")
    }
    /**
     * Tempel di playhead. Ada klip terpilih = masuk ke barisnya (tidak muat = baris baru tepat di depannya); tanpa seleksi = baris depan pertama yang muat.
     * Hasilnya terpilih dan timeline meluncur menampilkannya (seperti duplikat).
     */
    fun paste() {
        val items = Pasteboard.clips
        if (items.isEmpty()) { Toasts.show("Nothing copied yet"); hap.tick(); return }
        if (pasteTooDeep(items, scope)) { Toasts.show("Too many groups inside each other"); hap.tick(); return }
        if (playing) pause()
        val prefer = selIds.firstNotNullOfOrNull { id -> rows.indexOfFirst { r -> r.clips.any { it.id == id } }.takeIf { it >= 0 } }
        val r = insertClips(project, items, tc, scope, prefer) ?: return
        project = r.project; commit(); selectIds(r.ids); hap.confirm(); revealObjects(r.ids)
        Flash.show(Sym.ContentPaste, if (r.ids.size == 1) "Pasted" else "Pasted ${r.ids.size} clips")
    }
    /**
     * Tempel atribut [ids] dari klip sumber yang dipilih di clipboard ke semua klip terpilih (SATU langkah undo). [anim] true = keyframe ikut
     * (atribut jadi sama dengan sumber), false = hanya nilainya. true bila ada yang berubah.
     */
    fun pasteAttrSel(ids: Set<String>, anim: Boolean): Boolean {
        val item = Pasteboard.clips.getOrNull(Pasteboard.src) ?: return false
        if (ids.isEmpty()) { Toasts.show("Pick something to paste"); hap.tick(); return false }
        val targets = selIds.filter { exists(it) }; if (targets.isEmpty()) return false
        val free = targets.filter { !project.isLockedId(it) }
        if (free.isEmpty()) { lockedToast(); return false }
        var p = project; var clips = 0; var blocked = 0; var dropped = 0; val used = LinkedHashSet<String>()
        for (id in free) {
            val c = p.find(id)?.c ?: continue
            val r = pasteAttrs(c, item.clip, item.tl, tc, ids, anim) ?: continue
            if (r.blocked.isNotEmpty()) blocked++
            if (r.done.isEmpty()) continue
            p = p.mapClip(id) { r.clip }; clips++; used += r.done; dropped += r.skipped
        }
        if (clips == 0) { Toasts.show(if (blocked > 0) "Move the playhead inside this clip" else "Nothing here can take that"); hap.tick(); return false }
        project = p; commit(); hap.confirm()
        val what = if (used.size == 1) attrTitle(used.first()) else "${used.size} attributes"
        Flash.show(Sym.Tune, "Pasted $what" + (if (free.size > 1) " on $clips clips" else ""))
        if (dropped > 0) Toasts.show(if (dropped == 1) "1 keyframe past the end was skipped" else "$dropped keyframes past the end were skipped")
        else if (blocked > 0) Toasts.show("Some values need the playhead inside the clip")
        return true
    }

    /* ---------- mode Keys: pilih titik keyframe, salin, tempel ---------- */
    val keysActive: Boolean get() = kfModeId != null && (sel as? ClipSel)?.id == kfModeId
    /** titik terpilih di klip mode Keys yang ada di waktu lokal t */
    fun isKeyPicked(id: String, t: Double): Boolean = kfModeId == id && kfSel.any { abs(it - t) < .0015 }
    fun enterKeys() {
        val id = (sel as? ClipSel)?.id ?: return; val c = clipOf(id) ?: return
        if (kfTimesVisible(c).isEmpty()) { Toasts.show("This clip has no keyframes yet"); hap.tick(); return }
        if (playing) pause()
        kfModeId = id; kfSel = keyNear(c, tc - c.start)?.let { listOf(it) } ?: emptyList(); hap.heavy()
    }
    fun exitKeys() { kfModeId = null; kfSel = emptyList(); hap.click() }
    /** ketuk titik: tambah / kurangi dari pilihan */
    fun toggleKey(t: Double) {
        if (!keysActive) return
        val cur = kfSel; val i = cur.indexOfFirst { abs(it - t) < .0015 }
        kfSel = if (i >= 0) cur.filterIndexed { j, _ -> j != i } else (cur + t).sorted(); hap.click()
    }
    fun selectAllKeys() {
        val c = clipOf(kfModeId) ?: return
        val all = kfTimesVisible(c); kfSel = if (kfSel.size >= all.size) emptyList() else all; hap.click()
    }
    /** Salin titik terpilih; belum ada pilihan = titik di bawah playhead (satu titik). */
    fun copyKeySel() {
        val c = clipOf(kfModeId) ?: return
        val ts = kfSel.ifEmpty { listOfNotNull(keyNear(c, tc - c.start)) }
        val kc = captureKeys(c, ts)
        if (kc == null) { Toasts.show("Tap keyframes to select them first"); hap.tick(); return }
        Pasteboard.keys = kc; Pasteboard.keyPick = null; kfSel = ts; hap.confirm()
        Flash.show(Sym.ContentCopy, if (kc.count == 1) "Copied 1 keyframe" else "Copied ${kc.count} keyframes")
    }
    /**
     * Tempel titik key di playhead (key pertama tepat di playhead, jarak antar key terjaga). Salinan yang memuat lebih dari satu atribut
     * (mis. Position + Opacity) membuka sheet pilihan: user menentukan atribut mana yang ikut. Hasilnya terpilih supaya bisa langsung digeser.
     */
    fun pasteKeySel() {
        val kc = Pasteboard.keys
        if (kc == null) { Toasts.show("Copy keyframes first"); hap.tick(); return }
        if (!keyPasteReady()) return
        if (kc.groups.size > 1) { openKeyPaste(this); return }
        pasteKeysOnly(null)
    }
    /** Syarat tempel titik key terpenuhi? (klip ada, tidak terkunci, playhead di dalam klip). Bila tidak, user diberi tahu. */
    private fun keyPasteReady(): Boolean {
        val id = kfModeId ?: return false; val c = clipOf(id) ?: return false
        if (project.isLockedId(id)) { lockedToast(); return false }
        val tl = tc - c.start
        if (tl < -.001 || tl > c.dur + .001) { Toasts.show("Move the playhead inside this clip"); hap.tick(); return false }
        return true
    }
    /** Tempel titik key yang tersalin; [only] != null = hanya atribut itu. true bila ada yang masuk. */
    fun pasteKeysOnly(only: Set<String>?): Boolean {
        val id = kfModeId ?: return false; val c = clipOf(id) ?: return false
        val kc = Pasteboard.keys ?: return false
        if (!keyPasteReady()) return false
        if (playing) pause()
        val r = insertKeys(c, kc, tc - c.start, only)
        if (r == null) { Toasts.show("These keyframes don't fit this clip"); hap.tick(); return false }
        project = project.mapClip(id) { r.clip }; commit(); kfSel = r.times; hap.confirm()
        Flash.show(Sym.ContentPaste, if (r.times.size == 1) "Pasted 1 keyframe" else "Pasted ${r.times.size} keyframes")
        if (r.skipped > 0) Toasts.show(if (r.skipped == 1) "1 keyframe past the end was skipped" else "${r.skipped} keyframes past the end were skipped")
        return true
    }
    /** titik yang ikut bergeser saat satu titik ditahan: bila titik itu terpilih di mode Keys, semua titik terpilih ikut (yang ditahan di depan) */
    fun kfDragSet(id: String, t: Double): List<Double> =
        if (isKeyPicked(id, t)) listOf(t) + kfSel.filter { abs(it - t) >= .0015 } else listOf(t)

    fun removeTransition() { val id = sel?.id ?: return; project = project.mapClip(id) { it.copy(trans = null) }; commit() }
    fun rename(n: String) { project = project.copy(name = n.trim().ifBlank { "Untitled" }); commit() }

    /* ---------- panel ---------- */
    fun openPanel(spec: PanelSpec) { stageBig = false; if (panel != null) closePanel(); if (playing) pause(); menu = false; svLvl = 0; sv = 0f; panelDragDp = null; panel = spec }
    /** tutup seluruh rantai sheet (anak lalu induk) */
    fun closePanel() { var p: PanelSpec? = panel ?: return; while (subs.isNotEmpty()) subs.removeAt(subs.lastIndex).onClose(); panel = null; panelDragDp = null; while (p != null) { p.onClose(); p = p.parent } }
    /** buka sheet anak di atas sheet sekarang; induk tidak ditutup */
    fun openChild(spec: PanelSpec) {
        val p = panel ?: return openPanel(spec)
        while (subs.isNotEmpty()) panelBack()
        stageBig = false; if (playing) pause(); menu = false; panelDragDp = null
        spec.parent = p; spec.parentLock = lockId
        if (spec.undoKey == null) spec.undoKey = p.undoKey ?: p   // induk + semua anaknya = satu rantai undo (pindah halaman tidak menyembunyikan / mengulang)
        if (p.undoAlways) spec.undoAlways = true
        panel = spec
    }
    private fun popChild() { val c = panel ?: return; val p = c.parent ?: return; if (playing) pause(); panel = p; panelDragDp = null; c.onClose(); lockId = c.parentLock }
    fun panelSub(onClose: () -> Unit = {}, frac: Float? = null, content: @Composable () -> Unit) { subs.add(SubSpec(onClose, panelBig, frac, content)); panelBig = frac == null; panelDragDp = null }
    fun panelBack() { if (subs.isEmpty()) return; val r = subs.removeAt(subs.lastIndex); r.onClose(); panelBig = r.bigBefore; panelDragDp = null }
    /** Pengaman isi sheet yang tiba-tiba kosong (klip / efek hilang): naik satu tingkat HANYA bila sheet masih terbuka.
     *  Saat sheet sudah menutup (isinya masih tampil selama animasi), [back] biasa jatuh ke cabang "batal pilih" dan klip malah kehilangan seleksinya. */
    fun sheetBack() { if (panel != null) back() }
    fun back(): Boolean { if (rec != null) { stopRec(); return true }; if (menu) { menu = false; return true }; if (panel == null && multiActive) { exitMulti(); return true }; if (panel == null && keysActive) { exitKeys(); return true }; if (subs.isNotEmpty()) { panelBack(); return true }; if (panel?.parent != null) { popChild(); return true }; if (panel != null) { closePanel(); return true }; if (sel != null) { sel = null; return true }; if (scope.isNotEmpty()) { exit(); return true }; return false }

    /* ---------- penanda (marker) ---------- */
    /** penanda dalam waktu container (scope aktif); di scope kosong sama dengan waktu global. Selisih container-global itu konstan. */
    val markersLocal: List<Double> get() { val o = tc - t; return if (o == 0.0) project.markers else project.markers.map { it + o } }
    /** titik navigasi tombol kiri/kanan inspektur: keyframe klip + penanda yang jatuh di dalam klip (waktu container) */
    fun navPoints(c: Clip): List<Double> =
        (allKf(c) + markersLocal.filter { it >= c.start - 1e-4 && it <= c.start + c.dur + 1e-4 }.map { r3(it) }).sorted()
    private fun markTol() = .5 / project.fps.coerceAtLeast(1)
    private fun markFrame(): Double { val f = project.fps.coerceAtLeast(1).toDouble(); return Math.round(t * f) / f }
    /** Jatuhkan penanda di playhead TANPA commit (dipakai saat play: ketukan beat). null bila sudah ada penanda di frame itu. */
    fun markLive(): Double? {
        val g = markFrame()
        if (project.markers.any { abs(it - g) <= markTol() + 1e-6 }) { hap.click(); return null }
        project = project.copy(markers = (project.markers + g).sorted()); markTick++; hap.confirm(); return g
    }
    fun markLiveUndo(g: Double) { project = project.copy(markers = project.markers.filter { it != g }) }
    fun markLiveCommit() { commit() }
    /** Ketuk kepala playhead saat diam: ada penanda di playhead -> hapus, tidak ada -> tambah. */
    fun markToggle() {
        val g = markFrame(); val has = project.markers.firstOrNull { abs(it - g) <= markTol() + 1e-6 }
        project = if (has != null) project.copy(markers = project.markers - has) else project.copy(markers = (project.markers + g).sorted())
        commit(); markTick++; if (has != null) hap.click() else hap.confirm()
    }

    /* ---------- navigasi cerdas playhead (tombol Near / Far di ruler; logika murni ada di TimelineNav.kt) ---------- */
    /** tombol navigasi yang sedang ditekan (0..3, lihat Hit.nav), -1 = tidak ada */
    var navPress by mutableIntStateOf(-1)
    private var navJob: Job? = null; private var navPend = 0.0; private var navPendScope: List<String> = emptyList()

    /** Snapshot titik navigasi container aktif. Hanya membaca model (tidak membaca waktu playhead), aman dipanggil dari remember(project, scope). */
    fun navData(): NavData {
        val off = scopeTime(project, scope, 0.0)   // waktu container = waktu global + off (konstan selama scope sama)
        val g = if (scope.isEmpty()) null else project.groupAt(scope)
        val lo = g?.inn ?: 0.0; val hi = if (g != null) g.inn + g.dur else dur()
        val cl = ArrayList<NavClip>()
        for (tr in rows) for (c in tr.clips) cl.add(NavClip(c.id, c.start, c.start + c.dur, kfTimesVisible(c).map { r3(c.start + it) }.sorted().toDoubleArray()))
        val mk = project.markers
        return NavData(cl, DoubleArray(mk.size) { mk[it] + off }, lo, hi)
    }
    /** klip terpilih (atau yang sedang diinspeksi) di container ini */
    fun navSel(nd: NavData): List<NavClip> {
        val ids = selIds.ifEmpty { listOfNotNull(lockId) }
        return if (ids.isEmpty()) emptyList() else nd.clips.filter { it.id in ids }
    }
    /** Titik awal pencarian: bila meluncur dari tekan sebelumnya, pakai TUJUAN-nya (bukan posisi di tengah jalan), supaya tekan cepat beruntun selalu maju ke titik berikutnya. */
    private fun navBase(): Double {
        val j = navJob
        return if (j != null && j.isActive && animJob === j && navPendScope == scope) navPend else tc
    }
    private fun navTo(to: Double) {
        navPend = to; navPendScope = scope
        animJob?.cancel(); flingJob?.cancel(); if (playing) pause()
        val g = toGlobal(to).coerceIn(0.0, dur())
        val job = cscope.launch { Animatable(t.toFloat()).animateTo(g.toFloat(), spring(.876f, 220f)) { seekTo(value.toDouble()) }; seekTo(g) }
        animJob = job; navJob = job
    }
    /** Pindahkan playhead ke titik navigasi berikutnya ke arah [dir] (+1 kanan, -1 kiri). Tidak ada tujuan valid = diam (haptic tick). */
    fun navGo(dir: Int, far: Boolean): Boolean {
        val nd = navData()
        val to = TimelineNav.find(nd, navSel(nd), navBase(), dir, far)
        if (to.isNaN()) { hap.tick(); return false }
        navTo(to); hap.click(); return true
    }
    /** Tahan Far: awal / akhir keseluruhan timeline container. */
    fun navEdge(dir: Int) {
        val to = TimelineNav.edge(navData(), dir)
        if (abs(to - navBase()) <= TimelineNav.EPS) { hap.tick(); return }
        navTo(to); hap.confirm()
    }

    /* ---------- magnet penanda saat scrub: niat dibaca dari KECEPATAN jari ----------
     *  - geser cepat = hanya menggeser: tidak ada tarikan sama sekali
     *  - melambat / berhenti dekat penanda = membidik: playhead ditarik halus (peredam eksponensial, bukan loncat) + haptic
     *  - histeresis: sekali tertahan, jari harus menjauh (> radius lepas) atau menyentik cepat untuk melepas
     *  - penanda yang sudah dekat playhead sejak awal geseran (atau baru dilepas) DIABAIKAN sampai jari menjauh: geser sedikit tidak pernah "nyangkut"
     *  - lepas jari saat tertahan = playhead mendarat tepat di penanda; fling yang berhenti dekat penanda dibelokkan ke sana (lihat fling) */
    private var mgJob: Job? = null
    private var mgRaw = 0.0; private var mgOff = 0.0; private var mgLock: Double? = null; private var mgIgnore: Double? = null
    /** magnet (penanda + keyframe) aktif untuk geseran ini? Hanya geseran yang dimulai di penggaris / kepala playhead; area klip bebas tarikan. */
    private var mgOn = false
    private var mgKeys: List<Double> = emptyList()
    private var mgSpeed = 0f; private var mgEvt = 0L; private var mgPps = 80f; private var mgNs = 0L
    private fun ss(a: Double, b: Double, x: Double): Double { val q = ((x - a) / (b - a)).coerceIn(0.0, 1.0); return q * q * (3 - 2 * q) }

    /** ppsPx = piksel per detik pada permukaan scrub (timeline utama: pps*density; strip inspektur: lebar/span) */
    fun magnetBegin(ppsPx: Float, on: Boolean) {
        mgOn = on; mgKeys = keyPts(); mgJob?.cancel(); mgPps = ppsPx; mgRaw = t; mgOff = 0.0; mgLock = null; mgSpeed = 0f; mgEvt = SystemClock.uptimeMillis(); mgNs = 0L; snapMark = null
        // hanya titik yang benar-benar sedang DIDUDUKI playhead yang diabaikan: koreksi kecil ke key di dekatnya tetap menempel
        val rel = 3.0 * dens / ppsPx.coerceAtLeast(1f)
        mgIgnore = magnetPts().minByOrNull { abs(it - t) }?.takeIf { abs(it - t) <= rel }
        mgJob = cscope.launch {
            while (true) {
                val ns = androidx.compose.runtime.withFrameNanos { it }
                val dt = if (mgNs == 0L) 0.0 else min(.05, (ns - mgNs) / 1e9); mgNs = ns
                magnetStep(dt)
            }
        }
    }
    /** raw = waktu GLOBAL yang diminta jari (belum ditarik); speedPxS = laju jari (piksel/dtk, boleh bertanda) */
    fun magnetMove(raw: Double, ppsPx: Float, speedPxS: Float) {
        mgRaw = raw; mgPps = ppsPx; mgSpeed = abs(speedPxS); mgEvt = SystemClock.uptimeMillis(); magnetStep(0.0)
    }
    /** titik tarik magnet (waktu GLOBAL): penanda + semua keyframe klip terpilih, supaya playhead bisa menempel tepat di key pada zoom apa pun */
    private fun keyPts(): List<Double> {
        val c = (sel as? ClipSel)?.id?.let { clipOf(it) }
        // tanpa klip terpilih: semua key yang terlihat di timeline
        val ks = if (c != null) (if (c.isGroup) allKfObj(c.id) else allKf(c)) else rows.flatMap { r -> r.clips.flatMap { allKf(it) } }
        return ks.map { toGlobal(it) }
    }
    private fun magnetPts(): List<Double> = project.markers + mgKeys
    private fun magnetStep(dt: Double) {
        val pps = mgPps.toDouble().coerceAtLeast(1.0); val d = dens.toDouble().coerceAtLeast(.5)
        val vDp = if (SystemClock.uptimeMillis() - mgEvt > 90L) 0.0 else mgSpeed / d     // dp/dtk; jari diam = 0
        val capR = 14.0 * d / pps; val relR = 26.0 * d / pps                              // detik
        val mk = magnetPts()
        mgIgnore?.let { if (abs(it - mgRaw) > relR) mgIgnore = null }
        var lock = mgLock
        if (!st.snap || !mgOn || mk.isEmpty()) lock = null
        else if (lock != null) {
            val other = mk.minByOrNull { abs(it - mgRaw) }
            if (other != null && other != lock && vDp < 500.0 && abs(other - mgRaw) <= capR * .6 && abs(other - mgRaw) < abs(lock - mgRaw)) { lock = other; hap.snap() }   // key berikutnya yang rapat tetap bisa dipilih
            else if (abs(lock - mgRaw) > relR || vDp > 900.0 || lock !in mk) { mgIgnore = lock; lock = null }
        } else {
            val aim = 1.0 - ss(180.0, 620.0, vDp)
            val near = mk.minByOrNull { abs(it - mgRaw) }
            if (near != null && near != mgIgnore && aim > .35 && abs(near - mgRaw) <= capR * aim.coerceAtLeast(.6)) { lock = near; hap.snap() }
        }
        if (lock != mgLock) { mgLock = lock; snapMark = lock }
        val target = if (lock != null) lock - mgRaw else 0.0
        mgOff = when {
            abs(target - mgOff) < 1e-4 -> target
            dt <= 0.0 -> mgOff
            else -> mgOff + (target - mgOff) * (1 - exp(-dt / (if (lock != null) .045 else .08)))
        }
        // tertahan di key: duduk PERSIS di waktunya (grid key lebih halus dari fps proyek, pembulatan frame bisa meleset)
        if (lock != null && abs(mgRaw + mgOff - lock) <= max(.5 / project.fps.coerceAtLeast(1), 1.5 / pps)) seekTo(lock) else {
            // key rekaman ada di grid 60 fps / waktu bebas: pembulatan frame proyek tidak boleh melompatinya
            val x = mgRaw + mgOff; val r = max(4 * d / pps, .5 / project.fps.coerceAtLeast(1))
            val k = if (st.snap && vDp < 600) mgKeys.minByOrNull { abs(it - x) }?.takeIf { abs(it - x) <= r } else null
            if (k != null) seekTo(k) else seekFrame(x)
        }
    }
    /** jari diangkat: tertahan di penanda -> mendarat tepat di sana; selain itu fling biasa (yang juga bisa dibelokkan ke penanda) */
    fun magnetEnd(flingV: Double) {
        mgJob?.cancel(); mgJob = null
        val lock = mgLock; mgLock = null; snapMark = null
        if (lock != null) { if (abs(t - lock) > 1e-6) animT(lock); return }
        if (!mgOn) { fling(flingV, false); return }
        val p = mgPps.toDouble().coerceAtLeast(1.0); val d = dens.toDouble().coerceAtLeast(.5)
        // lepas pelan = sedang membidik: tidak meluncur (jari sering tergelincir saat diangkat), mendarat di titik terdekat
        val slow = abs(flingV) * p < 120.0 * d
        if (slow && mgKeys.any { abs(it - t) < 1e-3 }) return
        if (st.snap) {
            val land = if (slow) t else t + flingV / 4.2
            val reach = (if (slow) 14.0 else 22.0) * d / p
            val hit = magnetPts().filter { it != mgIgnore && it >= 0.0 && it <= dur() && (slow || (it - t) * flingV > 0) }
                .minByOrNull { abs(it - land) }?.takeIf { abs(it - land) <= reach }
            if (hit != null) {
                if (slow) animT(hit) else {
                    flingJob?.cancel()
                    flingJob = cscope.launch { Animatable(t.toFloat()).animateTo(hit.toFloat(), spring(1f, 150f), flingV.toFloat()) { seekTo(value.toDouble()) }; seekTo(hit); hap.click() }
                }
                return
            }
        }
        if (!slow) fling(flingV)
    }
    fun magnetCancel() { mgJob?.cancel(); mgJob = null; mgLock = null; if (snapMark != null) snapMark = null }

    /* ---------- snapping ---------- */
    private fun snapPts(ex: String?): List<Double> {
        val a = arrayListOf(tc, 0.0); a.addAll(markersLocal); rows.forEach { tr -> tr.clips.forEach { c -> if (c.id != ex) { a.add(c.start); a.add(c.start + c.dur) } } }; return a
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
    private fun snapEdge(tt: Double, c: Clip, moving: List<Clip> = emptyList()): Pair<Double, Double?> {
        if (!st.snap) return tt to null
        val th = 10.0 / pps; var best: Pair<Double, Double?>? = null; var bd = th
        val skip = moving.flatMap { m -> clipOf(m.id)?.let { listOf(it.start, it.start + it.dur) } ?: emptyList() }
        for (p in snapPts(c.id).filter { p -> skip.none { abs(it - p) < .002 } }) { val d = abs(tt - p); if (d < bd) { bd = d; best = p to p } }
        return best ?: (tt to null)
    }
    private fun showSnap(line: Double?) { if (line != null && line != snapLine) hap.snap(); snapLine = line }

    /* ---------- timeline hit-test ---------- */
    fun nudgeY(dy: Float, d: Float) {
        revealJob?.cancel()
        val to = (sy + dy).coerceIn(0f, maxSyPx(d))
        revealJob = cscope.launch { Animatable(sy).animateTo(to, spring(.9f, 220f)) { sy = value } }
    }
    fun maxSyPx(d: Float): Float { val extra = if (dClip != null) 1 else 0; return max(0f, ((rows.size + extra) * RH.value + 16f - (tlHpx / d - RT.value)) * d) }
    /** pergeseran baris (0 / 1) akibat celah yang terbuka untuk pratinjau NewRow; klip yang sedang diseret tidak ikut bergeser */
    fun rowShift(ti: Int): Float { val s = drag?.slot as? NewRow ?: return 0f; return if (ti >= s.at) 1f else 0f }
    fun hit(x: Float, y: Float, w: Float, d: Float, handles: Boolean = true): Hit {
        if (y < 30f * d) {
            val nb = TimelineNav.btnAt(x, w, d)   // tombol navigasi cerdas mengapit kepala playhead (di luar zona kepala ±40dp)
            if (nb >= 0) return Hit(HitKind.Nav, nav = nb)
            return Hit(if (abs(x - w / 2) <= 40f * d) HitKind.Head else HitKind.Ruler)   // kepala playhead: ketuk = penanda
        }
        val ppsPx = pps * d; val phX = w / 2
        fun xOf(time: Double) = phX + ((time - tc) * ppsPx).toFloat()
        val rs = rows
        // Gagang trim: 20dp ke LUAR tepi + maksimal sepertiga lebar ke dalam, jadi bagian tengah klip pendek tetap bisa ditahan / diketuk.
        val selId = (sel as? ClipSel)?.id
        if (handles && selId != null) rs.forEachIndexed { ti, tr ->
            val top = (RT.value + ti * RH.value) * d - sy
            val c = tr.clips.firstOrNull { it.id == selId }
            if (c != null && y >= top - 4 * d && y <= top + (CH.value + 4) * d) {
                val x0 = xOf(c.start); val x1 = xOf(c.start + c.dur); val inside = min(22 * d, (x1 - x0) / 3)
                if (x >= x0 - 20 * d && x <= x0 + inside) return Hit(HitKind.Handle, c, 'l')
                if (x >= x1 - inside && x <= x1 + 20 * d) return Hit(HitKind.Handle, c, 'r')
            }
        }
        rs.forEachIndexed { ti, tr ->
            val top = (RT.value + ti * RH.value) * d - sy
            tr.clips.forEachIndexed { ci, c ->
                val p = tr.clips.getOrNull(ci - 1)
                if (p != null && adj(p, c)) { val jx = xOf(c.start); if (abs(x - jx) <= 14 * d && y >= top + (CH.value / 2f - 13f) * d && y <= top + (CH.value / 2f + 13f) * d) return Hit(HitKind.Join, c) }
            }
        }
        val sc0 = (sel as? ClipSel)?.id
        if (sc0 != null) rs.forEachIndexed { ti, tr -> tr.clips.forEach { c ->
            if (c.id == sc0 && c.type == GROUP) {
                val gx0 = xOf(c.start); val gx1 = xOf(c.start + c.dur)
                if (gx1 - gx0 > 120 * d) {
                    val top = (RT.value + ti * RH.value) * d - sy; val pr = min(gx1, w) - 8 * d; val pl = pr - 60 * d
                    if (x >= pl && x <= pr && y >= top + (CH.value / 2f - 14f) * d && y <= top + (CH.value / 2f + 14f) * d) return Hit(HitKind.Open, c)
                }
            }
        } }
        rs.forEachIndexed { ti, tr ->
            val top = (RT.value + ti * RH.value) * d - sy
            if (y < top || y > top + CH.value * d) return@forEachIndexed
            tr.clips.forEach { c ->
                val x0 = xOf(c.start); val x1 = xOf(c.start + c.dur)
                if (x < x0 || x > x1) return@forEach
                if (y >= top + max(CH.value - 28f, CH.value * .46f) * d) {
                    // key TERDEKAT ke jari yang menang, dengan jangkauan kecil (12dp): zoom-in / pinch di dekat key tidak lagi "tertelan" hitbox-nya
                    var bestKt = Double.NaN; var bestD = 12f * d
                    for (kt in kfTimesVisible(c)) { val kx = x0 + (x1 - x0) * (kt / c.dur).toFloat(); val dd = abs(x - kx); if (dd <= bestD) { bestD = dd; bestKt = kt } }
                    if (!bestKt.isNaN()) return Hit(HitKind.Kd, c, kfT = bestKt)
                }
                return Hit(HitKind.Clip, c)
            }
        }
        return Hit(HitKind.None)
    }
    fun tap(h: Hit, x: Float, w: Float, d: Float) {
        val lk = lockId; if (lk != null && h.kind != HitKind.Ruler && h.kind != HitKind.Head && h.clip?.id != lk) return
        when (h.kind) {
            HitKind.Head -> markToggle()
            HitKind.Ruler -> {
                // ketuk dekat sebuah penanda = playhead meluncur tepat ke penanda itu
                val tx = t + (x - w / 2) / (pps * d)
                val mk = (project.markers.filter { abs(it - tx) * pps <= 22.0 } + keyPts().filter { abs(it - tx) * pps <= 14.0 }).minByOrNull { abs(it - tx) }
                if (mk != null) hap.click()
                animT(mk ?: tx)
            }
            HitKind.Kd -> {
                // mode Keys: ketuk titik = pilih / batal pilih (playhead diam, dipakai sebagai tujuan Paste); selain itu: pilih klip + meluncur ke titik
                if (keysActive && h.clip!!.id == kfModeId) toggleKey(h.kfT)
                else { if (!multiActive) sel = ClipSel(h.clip!!.id); animC(h.clip!!.start + h.kfT) }
            }
            HitKind.Open -> enter(h.clip!!.id)
            HitKind.Join -> { hap.click(); openTransition(this, h.clip!!.id) }   // langsung sheet transisi (tanpa kapsul dock)
            HitKind.Clip, HitKind.Handle -> {
                if (multiActive) toggleSel(itemFor(h.clip!!.id)) else {
                    val hc = h.clip!!; val now = SystemClock.uptimeMillis()
                    if (hc.type == GROUP && lastTapId == hc.id && now - lastTapMs < 350L) { lastTapId = null; enter(hc.id) }
                    else { sel = ClipSel(hc.id); hap.click(); lastTapId = hc.id; lastTapMs = now; magnet(hc) }
                }
            }
            HitKind.None -> if (multiActive) { exitMulti(); hap.click() } else sel = null   // ketuk di luar klip: batal multiselect (sama seperti batal pilih biasa)
            HitKind.Nav -> {}   // ditangani langsung oleh gestur (timelineInput): ketuk / tahan
        }
    }

    /* ---------- clip drag (long press) ---------- */
    private var dClip: Clip? = null; private var dTi0 = 0; private var dStart0 = 0.0; private var dGrab = 0.0; private var dPy0 = 0f; private var dSy0 = 0f
    private var dPx0 = 0f; private var dArmed = false; private var dLastX = 0f; private var dDrop: Drop? = null; private var dZone: DZone? = null; private var curX = 0f; private var curY = 0f; private var curW = 1f; private var curD = 1f
    private var dFx = 0f; private var dHome = true; private var dHold: Pair<Double, Double?>? = null
    private var dSlip = 0f; private var dTarget = 0f; private var dEdgeT = 0f
    fun dragStart(id: String, px: Float, py: Float, w: Float, d: Float) {
        if (lockId != null && lockId != id) return
        if (multiActive) return
        if (project.isLockedId(id)) { lockedToast(); return }
        val f = project.find(id) ?: return; sel = ClipSel(id); hap.heavy()
        dClip = f.c; dTi0 = f.ti; dStart0 = f.c.start; dGrab = tc + (px - w / 2) / (pps * d) - f.c.start; dPy0 = py; dSy0 = sy; dDrop = null; dZone = null
        dLastX = px; dPx0 = px; dArmed = false; dragVel = 0f; settle = null
        dFx = px; dHome = true; dHold = null; dSlip = 0f; dTarget = 0f; dEdgeT = 0f
        dragMove(px, py, w, d)
    }
    fun dragMove(px: Float, py: Float, w: Float, d: Float) {
        val c = dClip ?: return; curX = px; curY = py; curW = w; curD = d
        if (hypot(px - dPx0, py - dPy0) > 12f * d) dArmed = true
        dragVel = .6f * dragVel + .4f * (px - dLastX); dLastX = px
        // peredam getar: geseran < 2dp (jari diam / sedang diangkat) tidak menggeser klip
        dFx = dFx.coerceIn(px - 2f * d, px + 2f * d)
        val ts = max(0.0, tc + (dFx - w / 2) / (pps * d) - dGrab)
        // lekuk di posisi asal: pindah baris naik / turun tidak ikut menggeser waktu
        val away = abs(ts - dStart0) * pps
        val wasHome = dHome
        dHome = if (dHome) away <= 16.0 else away <= 7.0
        if (dHome && !wasHome) hap.tick()
        // magnet tepi dengan histeresis: gampang menempel, tidak bergetar lepas-pasang di ambang
        val held = dHold
        val sn: Pair<Double, Double?> = if (dHome) dStart0 to null else if (held != null && abs(ts - held.first) <= 15.0 / pps) held else snapTime(ts, c)
        val jumped = dHome != wasHome || sn.second != held?.second
        dHold = if (sn.second != null) sn else null
        val tsn = max(0.0, sn.first); showSnap(sn.second)
        // jari (dp, 0 = tepi atas baris pertama) -> zona (dengan histeresis) -> keputusan. Keputusan yang SAMA dipakai pratinjau dan dragEnd.
        val ry = py / d - RT.value + sy / d
        val zone = dropZone(ry, rows.size, RH.value, dZone, CH.value / 2f)
        val dec = resolveDrop(rows, c, dTi0, zone, tsn)
        val prev = dDrop
        if (prev != null && prev.slotKey() != dec.slotKey()) hap.tick()
        dZone = zone; dDrop = dec
        val target = (((if (dHome || sn.second != null) tsn else ts) - dStart0) * pps * d).toFloat()
        if (jumped) dSlip += dTarget - target   // loncatan magnet diluncurkan halus (diredam tiap frame di dragAuto)
        dTarget = target
        drag = DragUi(c.id, target + dSlip, py - dPy0 + (sy - dSy0), dec)
    }
    /** dipanggil tiap frame selama drag: auto-scroll horizontal (waktu) di tepi kiri/kanan, vertikal (baris) di tepi atas/bawah, kecepatan proporsional */
    fun dragAuto(dt: Float) {
        if (dClip == null) return
        dragVel *= exp(-dt * 9f)
        if (dSlip != 0f) {
            dSlip *= exp(-dt * 24f); if (abs(dSlip) < .5f) dSlip = 0f
            drag?.let { drag = DragUi(it.id, dTarget + dSlip, it.oy, it.slot) }
        }
        if (!dArmed) return
        var changed = false
        // zona tepi sempit, hanya aktif bila jari memang digerakkan MENUJU tepi itu
        val edge = 44f * curD; var dir = 0f
        if (curX < edge && dPx0 - curX >= min(16f * curD, dPx0 * .5f)) dir = -((edge - curX) / edge).coerceAtMost(1f)
        else if (curX > curW - edge && curX - dPx0 >= min(16f * curD, (curW - dPx0) * .5f)) dir = ((curX - (curW - edge)) / edge).coerceAtMost(1f)
        // pelan di awal tepi, makin dalam / makin lama makin cepat; berbasis waktu (sama di layar 60 dan 120 Hz)
        dEdgeT = if (dir == 0f) 0f else dEdgeT + dt
        if (dEdgeT > .16f) {
            val dpPerSec = dir * abs(dir) * 420f * (1f + ((dEdgeT - .8f) * .8f).coerceIn(0f, 1.2f))
            seekTo(t + dpPerSec * dt / pps); changed = true
        }
        val maxS = maxSyPx(curD)
        if (maxS > 0f && tlHpx > 0) {
            val top = (RT.value + 20f) * curD; val bot = 56f * curD; var dy = 0f
            if (curY < top) dy = -((top - curY) / top).coerceAtMost(1.3f) else if (curY > tlHpx - bot) dy = ((curY - (tlHpx - bot)) / bot).coerceAtMost(1.3f)
            if (dy != 0f) { val ns = (sy + dy * abs(dy) * 420f * curD * dt).coerceIn(0f, maxS); if (ns != sy) { sy = ns; changed = true } }
        }
        if (changed) dragMove(curX, curY, curW, curD)
    }
    fun dragAbort() { dClip = null; drag = null; snapLine = null; dDrop = null; dZone = null; easeScroll() }
    fun dragEnd() {
        val c = dClip ?: return; val dec = dDrop ?: Free(dTi0, dStart0); val dg = drag
        dClip = null; drag = null; snapLine = null; dDrop = null; dZone = null
        project = dropClip(project, c.id, dec, scope); commit(); hap.confirm()
        // klip tidak "lompat" ke slot: ia meluncur dari posisi jari ke posisi akhir dengan spring (lihat ClipView)
        val nf = project.find(c.id)
        if (dg != null && nf != null) {
            val d = curD
            settle = SettleUi(c.id, (dStart0 * pps * d + dg.ox - nf.c.start * pps * d).toFloat(), (dTi0 - nf.ti) * RH.value * d + dg.oy)
        }
        easeScroll()
    }
    /** setelah drag, batas scroll kembali normal (tanpa baris ekstra): luncurkan sy ke batas baru dengan spring, bukan loncat */
    private fun easeScroll() {
        val to = sy.coerceIn(0f, maxSyPx(curD)); val from = sy
        if (abs(to - from) > .5f) cscope.launch { Animatable(from).animateTo(to, spring<Float>(.82f, 420f)) { sy = value } }
    }

    /* ---------- drag titik keyframe (dari timeline utama maupun strip keyframe di inspektur) ---------- */
    private var kdBase: Clip? = null; private var kdGrab = 0.0; private var kdFromTl = false
    private var kdX = 0f; private var kdW = 1f; private var kdD = 1f
    /** Mulai drag. Dari timeline: isi px/w/d (posisi jari, lebar timeline, density). Dari inspektur: biarkan default. */
    fun kfBegin(id: String, ts: List<Double>, px: Float = 0f, w: Float = 0f, d: Float = 1f) {
        if (lockId != null && lockId != id) return
        if (project.isLockedId(id)) { lockedToast(); return }
        val c = clipOf(id) ?: return; if (ts.isEmpty()) return
        sel = ClipSel(id); kdBase = c; kd = KdUi(id, ts, 0.0); hap.heavy()
        kdFromTl = w > 1f; kdX = px; kdW = w.coerceAtLeast(1f); kdD = d
        kdGrab = if (kdFromTl) tc + (px - w / 2) / (pps * d) - c.start - ts.first() else 0.0
    }
    /** drag dari timeline: posisi absolut jari -> waktu key (ikut auto-scroll di tepi) */
    fun kfMoveTo(px: Float, w: Float, d: Float) {
        val b = kdBase ?: return; val u = kd ?: return; kdX = px; kdW = w; kdD = d
        val local = tc + (px - w / 2) / (pps * d) - b.start - kdGrab
        kfDrag(local - u.ts.first(), 10.0 / pps)
    }
    fun kfAuto() {
        if (kd == null || !kdFromTl) return
        val edge = 48f * kdD; var dir = 0f
        if (kdX < edge) dir = -(edge - kdX) / edge else if (kdX > kdW - edge) dir = (kdX - (kdW - edge)) / edge
        if (dir != 0f) { seekTo(t + dir * (420.0 / pps) / 60); kfMoveTo(kdX, kdW, kdD) }
    }
    /** `raw` = geseran yang diminta (dtk), `th` = ambang magnet (dtk). Magnet ke playhead / awal / akhir klip, lalu ke grid frame. */
    fun kfDrag(raw: Double, th: Double) {
        val b = kdBase ?: return; val u = kd ?: return; val ts = u.ts
        var delta = clampKfDelta(b, ts, raw); var line: Double? = null
        if (st.snap) {
            val pts = (listOf(tc - b.start, 0.0, b.dur) + markersLocal.map { it - b.start }).toDoubleArray(); var bd = th
            for (k in ts) for (p in pts) { val dd = abs(k + delta - p); if (dd < bd) { bd = dd; delta = p - k; line = b.start + p } }
        }
        // grid frame DI DALAM batas aman (satu langkah: tidak ada clamp susulan yang memindahkan key dari grid)
        if (line == null) delta = snapKfDeltaToFrame(b, ts, delta, KfTol.fps) else delta = clampKfDelta(b, ts, delta)
        project = project.mapClip(b.id) { moveKfGroup(b, ts, delta) }
        kd = KdUi(b.id, ts, delta); showSnap(line)
    }
    fun kfEnd() {
        val u = kd ?: return
        // titik terpilih ikut pindah bersama yang digeser
        if (kfModeId == u.id && kfSel.isNotEmpty() && abs(u.delta) > 1e-9) kfSel = kfSel.map { s -> if (u.ts.any { abs(it - s) < .0015 }) r3(s + u.delta) else s }
        kd = null; kdBase = null; snapLine = null; commit(); hap.confirm()
    }
    fun kfAbort() { val b = kdBase; kd = null; kdBase = null; snapLine = null; if (b != null) project = project.mapClip(b.id) { b } }

    /* ---------- trim ---------- */
    var trimSide = 'r'; private set
    private var tId = ""; private var tSide = 'r'; private var tStart = 0.0; private var tDur = 0.0; private var tIn = 0.0
    private var tPrev: Clip? = null
    /** klip-klip sesudahnya di baris yang sama (posisi awal): yang menempel ikut maju / mundur saat klip ini di-trim */
    private var tFollow: List<Clip> = emptyList()
    /** key klip saat trim dimulai: trim kiri selalu menghitung ulang dari sini (tanpa akumulasi pembulatan) */
    private var tKf0: Map<String, List<Kf>> = emptyMap()
    /** klip saat trim dimulai: batas sisa sumber dan jendela baru selalu dihitung dari sini (sadar reverse / kurva kecepatan, lihat TimeMap.kt) */
    private var tC0: Clip? = null
    /** auto-scroll saat trim: waktu playhead saat mulai, posisi jari terakhir, dan apakah tepi sudah mentok (-1 bawah, +1 atas, 0 bebas) */
    private var tTc0 = 0.0; private var trDx = 0f; private var trPx = 0f; private var trW = 0f; private var trD = 1f
    private var trArmed = false; private var trOver = 0
    /** klip belakang yang menempel klip depan (trim KEPALA): kepala benar-benar bergerak, rantai di depannya ikut terdorong / tertarik */
    private var tJoined = false
    /** semua klip di depan klip ini (posisi awal, urut) */
    private var tBefore: List<Clip> = emptyList()
    /** dorongan tambahan (detik, negatif = ke kiri) saat jari menahan tepi kiri dan timeline sudah di 00:00: klip depan terus terdorong lewat 0 */
    private var trVirt = 0.0
    fun trimInit(id: String, side: Char) {
        if (project.isLockedId(id)) { lockedToast(); tId = ""; return }
        val f = project.find(id) ?: return; trimming = id; tId = id; tSide = side; trimSide = side; tStart = f.c.start; tDur = f.c.dur; tIn = f.c.inn; tKf0 = f.c.kf; tC0 = f.c
        tTc0 = tc; trDx = 0f; trPx = 0f; trW = 0f; trArmed = false; trOver = 0
        val tr = rows[f.ti]; tPrev = tr.clips.getOrNull(f.ci - 1); tFollow = tr.clips.drop(f.ci + 1); hap.tick()
        tBefore = tr.clips.take(f.ci); trVirt = 0.0
        tJoined = side == 'l' && tPrev?.let { abs(it.start + it.dur - tStart) < .02 } == true
    }
    fun trimMove(dxPx: Float, d: Float, px: Float = trPx, w: Float = trW) {
        val c = clipOf(tId) ?: return
        trDx = dxPx; trD = d; trPx = px; trW = w
        val wasOver = trOver
        // auto-scroll baru aktif setelah jari benar-benar menggeser gagang (menyentuh gagang di dekat tepi layar tidak langsung menggulung)
        if (abs(dxPx) > 8f * d) trArmed = true
        // jari diam di layar sementara timeline bergeser (auto-scroll): waktu di bawah jari = geseran jari + pergeseran playhead
        val dt = dxPx / (pps * d) + (tc - tTc0) + trVirt
        if (tSide == 'r') {
            val sn = snapEdge(tStart + tDur + dt, c, tFollow); showSnap(sn.second); val nd = sn.first - tStart
            val c0 = tC0
            val mx = if (c.type == "media" && c0 != null) tDur + slackTail(c0) else if (c.type == "media") maxDurOf(c) else 3600.0
            // memanjang ke kanan TIDAK lagi berhenti di klip sebelah (mis. yang tersambung transisi): klip sesudahnya ikut terdorong.
            // Batas hanya sisa media (klip media); teks / shape bebas.
            val hi = max(.2, mx); val nd2 = r3(min(max(nd, .2), hi))
            trOver = if (nd > hi + 1e-6) 1 else if (nd < .2 - 1e-6) -1 else 0
            modify(tId) { if (c0 != null) it.copy(dur = nd2, inn = tailInn(c0, nd2)) else it.copy(dur = nd2) }
            pushFollow(tStart + nd2)
        } else if (tJoined) {
            // KLIP BELAKANG yang menempel klip depan. Kepala benar-benar bergerak, ekor tetap.
            //  - dipanjangkan (ke kiri): klip depan (dan rantai di depannya) terdorong ke kiri, boleh lewat 00:00 selama jari menahan (dirapikan saat dilepas, lihat trimEnd)
            //  - dipendekkan (ke kanan): klip depan yang menempel ikut mundur supaya tetap menempel
            val endF = tStart + tDur
            val sn = snapEdge(tStart + dt, c, tBefore); showSnap(sn.second)
            val media = c.type == "media" || c.type == GROUP
            val h0 = tC0
            val lo = if (media) min(tStart - (if (h0 != null) slackHead(h0) else tIn / c.speed), endF - .2) else Double.NEGATIVE_INFINITY; val hi = endF - .2
            val want = r3(min(max(sn.first, lo), hi))
            trOver = if (sn.first > hi + 1e-6) 1 else if (sn.first < lo - 1e-6) -1 else 0
            modify(tId) { it.copy(start = want, dur = r3(endF - want), inn = if (media) (if (h0 != null && h0.type == "media") headInn(h0, want - tStart) else max(0.0, tIn + (want - tStart) * it.speed)) else it.inn, kf = shiftKf(tKf0, tStart - want)) }
            // rantai di depan: tarik (attached) bila memendek, dorong (cascade) bila memanjang; dihitung dari posisi awal supaya bisa bolak-balik
            val starts = DoubleArray(tBefore.size) { tBefore[it].start }
            if (want >= tStart) {
                var attached = true; var was = tStart
                for (i in tBefore.indices.reversed()) {
                    val o = tBefore[i]; attached = attached && abs(o.start + o.dur - was) < .02; was = o.start
                    if (attached) starts[i] = r3(o.start + (want - tStart)) else break
                }
            } else {
                var limit = want
                for (i in tBefore.indices.reversed()) { val o = tBefore[i]; starts[i] = r3(min(o.start, limit - o.dur)); limit = starts[i] }
            }
            tBefore.forEachIndexed { i, o -> val cur = clipOf(o.id); if (cur != null && abs(cur.start - starts[i]) > 1e-9) modify(o.id) { it.copy(start = starts[i]) } }
        } else {
            val endF = tStart + tDur; val minS = tPrev?.let { it.start + it.dur } ?: 0.0
            // Menempel ke klip depan: awal klip TETAP di sambungan, yang berubah panjangnya (klip belakang ikut). Magnet bekerja di ujung kanan.
            val joined = tPrev?.let { abs(it.start + it.dur - tStart) < .02 } == true
            val sn = if (joined) snapEdge(endF - dt, c, tFollow).let { (tStart + endF - it.first) to it.second } else snapEdge(tStart + dt, c, tFollow)
            showSnap(sn.second)
            val media = c.type == "media" || c.type == GROUP
            // batas kiri yang sebenarnya = sisa media di depan in-point (bukan tepi klip sebelumnya / 00:00)
            val h0 = tC0
            val lo = if (media) min(tStart - (if (h0 != null) slackHead(h0) else tIn / c.speed), endF - .2) else Double.NEGATIVE_INFINITY; val hi = endF - .2
            val want = r3(min(max(sn.first, lo), hi))
            trOver = if (sn.first > hi + 1e-6) 1 else if (sn.first < lo - 1e-6) -1 else 0
            // Seperti CapCut: bila tepi kiri sudah mentok (00:00 atau klip sebelumnya) tapi media masih ada di depan (teks / shape: tanpa batas),
            // klip TETAP memanjang: awalnya diam di tepi itu dan sisa panjangnya mendorong klip ke belakang (ke kanan).
            // Key tersimpan dalam waktu LOKAL: digeser (startLama - want) supaya tetap menempel pada isi media yang sama.
            val ns2 = r3(if (joined) tStart else max(want, minS)); val nd2 = r3(endF - want)
            modify(tId) { it.copy(start = ns2, dur = nd2, inn = if (media) (if (h0 != null && h0.type == "media") headInn(h0, want - tStart) else max(0.0, tIn + (want - tStart) * it.speed)) else it.inn, kf = shiftKf(tKf0, tStart - want)) }
            pushFollow(ns2 + nd2)
        }
        if (trOver != 0 && trOver != wasOver) hap.tick()
    }
    /** klip menempel ikut maju / mundur; dihitung dari posisi awal supaya bisa bolak-balik dalam satu gestur */
    private fun pushFollow(end0: Double) {
        val starts = rippleStarts(tFollow, tStart + tDur, end0)
        tFollow.forEachIndexed { i, o ->
            val cur = clipOf(o.id) ?: return@forEachIndexed
            if (abs(cur.start - starts[i]) > 1e-9) modify(o.id) { it.copy(start = starts[i]) }
        }
    }
    /** dipanggil tiap frame selama trim: jari di dekat tepi kiri/kanan = timeline ikut bergulir (kecepatan proporsional), berhenti bila tepi klip sudah mentok */
    fun trimAuto() {
        if (trimming == null || !trArmed || trW <= 0f) return
        val edge = 48f * trD; var dir = 0f
        if (trPx < edge) dir = -(edge - trPx) / edge else if (trPx > trW - edge) dir = (trPx - (trW - edge)) / edge
        // klip depan terdorong melewati 00:00: jari terus menahan tepi kiri meski timeline sudah di awal -> dorongan virtual; jari menjauh -> kembali pelan
        if (tJoined && dir >= 0f && trVirt != 0.0) { trVirt = if (abs(trVirt) < 1e-3) 0.0 else trVirt * .8; trimMove(trDx, trD); return }
        if (dir == 0f || (dir > 0f && trOver > 0) || (dir < 0f && trOver < 0)) return
        val before = t
        seekTo(t + dir.coerceIn(-1.5f, 1.5f) * (420.0 / pps) / 60)
        if (t != before) trimMove(trDx, trD)
        else if (tJoined && dir < 0f) { trVirt += dir.coerceIn(-1.5f, 1.5f) * (420.0 / pps) / 60; trimMove(trDx, trD) }
    }
    fun trimEnd() {
        // klip depan sempat terdorong lewat 00:00: seluruh baris digeser kembali (satu langkah undo); ClipSlot menganimasikannya dengan pegas = snap halus ke detik 0
        if (tId.isNotEmpty()) project.find(tId)?.let { f ->
            val row = rows.getOrNull(f.ti)
            val minS = row?.clips?.minOfOrNull { it.start } ?: 0.0
            if (row != null && minS < -1e-6) { val dd = r3(-minS); row.clips.forEach { o -> modify(o.id) { it.copy(start = r3(it.start + dd)) } } }
        }
        trVirt = 0.0; tJoined = false; tBefore = emptyList()
        snapLine = null; trimming = null; tFollow = emptyList(); commit()
    }

    /* ---------- stage ---------- */
    fun pick(px: Float, py: Float, g: StageGeo, only: String? = null): Layer? {
        val p = project; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        val lx0 = (px - g.cx) / g.k; val ly0 = (py - g.cy) / g.k
        for (l in renderFrame(p, t).sortedByDescending { it.z }) {
            if (!inScope(l)) continue
            if (only != null && itemOf(l) != only) continue
            if (project.isLockedId(l.c.id) && only == null) { /* tetap bisa dipilih: aksi edit yang menolak */ }
            painter.frameOf(l, W, H, fr5)   // bingkai terlihat (crop) — area yang terpotong tembus
            val x = lx0 - (l.x + l.dx).toFloat(); val y = ly0 - (l.y + l.dy).toFloat()
            val inv = linInv(l.drawLin()) ?: continue
            val ux = (inv[0] * x + inv[2] * y).toFloat(); val uy = (inv[1] * x + inv[3] * y).toFloat()
            if (ux >= fr5[0] && ux <= fr5[2] && uy >= fr5[1] && uy <= fr5[3]) return l
        }
        return null
    }
    fun layerOf(id: String): Layer? = renderFrame(project, t).firstOrNull { it.c.id == id }
    /** kotak pembatas (koordinat kanvas berpusat di tengah) dari semua klip di bawah `ids`: [minX, minY, maxX, maxY] */
    fun boundsOf(ids: List<String>): FloatArray? {
        val want = ids.toSet(); if (want.isEmpty()) return null
        val W = project.canvas.w.toFloat(); val H = project.canvas.h.toFloat()
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var any = false
        for (l in renderFrame(project, t)) {
            if (!inScope(l) || itemOf(l) !in want) continue
            painter.frameOf(l, W, H, fr5); val lm = l.drawLin()
            val cx = (l.x + l.dx).toFloat(); val cy = (l.y + l.dy).toFloat()
            for (i in 0..3) {
                val px = (if (i % 2 == 0) fr5[0] else fr5[2]).toDouble(); val py = (if (i < 2) fr5[1] else fr5[3]).toDouble()
                val (ox, oy) = linApply(lm, px, py); val wx = cx + ox.toFloat(); val wy = cy + oy.toFloat()
                x0 = min(x0, wx); y0 = min(y0, wy); x1 = max(x1, wx); y1 = max(y1, wy); any = true
            }
        }
        return if (any) floatArrayOf(x0, y0, x1, y1) else null
    }
    /** pusat putar objek di dunia: pivot group, atau pusat klip */
    fun pivotWorld(id: String): Pair<Double, Double>? =
        groupPivotWorld(project, scope, id, t) ?: layerOf(id)?.let { (it.x + it.dx) to (it.y + it.dy) }
}

class StageGeo(val k: Float, val cx: Float, val cy: Float)
/** jarak vertikal minimum kanvas dari tepi atas/bawah slot stage (px). Kiri-kanan TIDAK ada jarak: kanvas selebar slot, tanpa bingkai. */
fun stagePad(dn: Float) = 4f * dn

/**
 * Kanvas (aw x ah satuan kanvas) dimuat sebesar mungkin di slot stage. pad = jarak vertikal saja.
 * Lebar kanvas dan posisi tepinya dibulatkan ke piksel utuh, jadi sisi dan sudut kanvas tajam (tidak setengah piksel).
 * aw/ah boleh berbeda dari ukuran proyek: dipakai animasi ganti rasio (kanvas melar mengikuti pegas).
 */
fun stageGeo(p: Project, w: Float, h: Float, pad: Float, aw: Float = p.canvas.w.toFloat(), ah: Float = p.canvas.h.toFloat()): StageGeo {
    val a = aw.coerceAtLeast(1f); val b = ah.coerceAtLeast(1f)
    val k0 = min(w / a, (h - pad * 2) / b).coerceAtLeast(1e-4f)
    // selama ukuran preview sedang bergerak (drag pegangan / pegas / sheet) JANGAN dibulatkan ke piksel utuh: pembulatan membuat tepi & pusat kanvas
    // melompat 1 px tidak seragam tiap frame (terlihat sebagai getar). Setelah diam, kembali dibulatkan supaya tepi tajam.
    val snap = !StageSnap.probe() && StageFit.t == 0f
    val cwPx = if (snap) (a * k0).roundToInt().coerceAtLeast(1).toFloat() else (a * k0).coerceAtLeast(1f)
    val k = cwPx / a
    val chPx = b * k
    val left = if (snap) ((w - cwPx) / 2f).roundToInt().toFloat() else (w - cwPx) / 2f
    val top = if (snap) ((h - chPx) / 2f).roundToInt().toFloat() else (h - chPx) / 2f
    return StageFit.apply(k, left + cwPx / 2f, top + chPx / 2f, w, h)
}

/** true selama stage sedang berubah ukuran. Diisi EditorScreen dengan lambda yang membaca state hidup (jadi pembaca di fase layout / gambar ikut ter-invalidate). */
object StageSnap { @Volatile var probe: () -> Boolean = { false } }

/** Mode crop: preview mengecil (dan bergeser seperlunya) supaya seluruh media + 4 pegangannya ada di dalam layar. */
object StageFit {
    var t by mutableFloatStateOf(0f)          // 0 = normal, 1 = pas untuk crop (dianimasikan pegas)
    var box: FloatArray? = null               // kotak media penuh (x0, y0, x1, y1) dalam satuan kanvas dari pusat
    var margin = 0f                           // ruang untuk pegangan, px

    fun apply(k: Float, cx: Float, cy: Float, w: Float, h: Float): StageGeo {
        val f = t; val b = box
        val rw = w - margin * 2; val rh = h - margin * 2
        if (f == 0f || b == null || rw <= 0f || rh <= 0f) return StageGeo(k, cx, cy)
        val k1 = minOf(k, rw / (b[2] - b[0]).coerceAtLeast(1f), rh / (b[3] - b[1]).coerceAtLeast(1f))
        val loX = margin - b[0] * k1; val loY = margin - b[1] * k1
        val cx1 = cx.coerceIn(loX, maxOf(loX, w - margin - b[2] * k1))
        val cy1 = cy.coerceIn(loY, maxOf(loY, h - margin - b[3] * k1))
        return StageGeo(k + (k1 - k) * f, cx + (cx1 - cx) * f, cy + (cy1 - cy) * f)
    }
}

/** gagang skala/putar tidak boleh terpotong tepi layar: titiknya ditahan m px di dalam stage (dipakai sama oleh gambar dan sentuhan) */
private fun clampHandle(x: Float, y: Float, w: Float, h: Float, m: Float): Offset {
    val px = x.coerceIn(m, (w - m).coerceAtLeast(m)); var py = y.coerceIn(m, (h - m).coerceAtLeast(m))
    // m = 20dp dalam px -> satuan dp. Tombol perbesar preview (StageZoomButton) = kotak sentuh 48dp, jarak 6dp dari pojok kanan bawah stage.
    // Bila gagang (jari-jari 17dp) mengenai kotak itu, gagang DINAIKKAN tepat di atasnya (tetap di tepi kanan objek, tidak ikut bentrok).
    val d = m / 20f; val zone = 54f * d + 19f * d
    if (px > w - zone && py > h - zone) py = (h - zone).coerceAtLeast(m)
    return Offset(px, py)
}

/* ================= stage ================= */

/* Stage: kanvas tampil langsung di atas permukaan halaman, selebar layar, tanpa bingkai/wadah. */

@Composable
fun StageView(ed: EditorState, modifier: Modifier) {
    val c = MaterialTheme.colorScheme; val app = ed.app; val painter = ed.painter
    val cv = ed.project.canvas
    val mo = LocalMotion.current
    // ganti rasio: ukuran kanvas melar dengan pegas yang sama dengan sheet (inspektur / kurva), isi ikut membesar-mengecil mulus
    val aw by animateFloatAsState(cv.w.toFloat(), mo.bounce(3), label = "aw")
    val ah by animateFloatAsState(cv.h.toFloat(), mo.bounce(3), label = "ah")
    val primary = c.primary; val tertiary = c.tertiary; val onPrimary = c.onPrimary
    // outline preview: putih / hitam mengikuti terang-gelap GAMBAR di bawahnya (bukan tema), baru berwarna saat dimanipulasi
    val idle = c.onSurface
    val probe = remember { StageProbe() }
    var underDark by remember { mutableStateOf<Boolean?>(null) }
    var caretDark by remember { mutableStateOf<Boolean?>(null) }
    val inkDark = Color(0xFF111114)
    val line by androidx.compose.animation.animateColorAsState(when (underDark) { null -> idle; true -> Color.White; false -> inkDark }, tween(220), label = "line")
    val caretColor by androidx.compose.animation.animateColorAsState(when (caretDark ?: underDark) { null -> idle; true -> Color.White; false -> inkDark }, tween(160), label = "caret-c")
    val halo = if (line.luminance() > .4f) Color.Black.copy(alpha = .3f) else Color.White.copy(alpha = .4f)
    val probing by remember { derivedStateOf { ed.sel != null && ed.fxId == null && ed.cropId == null } }
    val pageLuma = .2126f * c.surface.red + .7152f * c.surface.green + .0722f * c.surface.blue
    LaunchedEffect(probing, pageLuma) {
        while (probing) {
            probe.read(pageLuma)?.let { (a, b) ->
                a?.let { underDark = StageProbe.dark(underDark, it) }
                caretDark = b?.let { StageProbe.dark(caretDark, it) }
            }
            delay(if (ed.playing) 500L else 160L)
        }
    }
    val manip by animateFloatAsState(if (ed.stageGest != 0) 1f else 0f, mo.bounce(1), label = "manip")
    val fxManip by animateFloatAsState(if (ed.fxTouch) 1f else 0f, mo.bounce(1), label = "fx-manip")
    val cropIn by animateFloatAsState(if (ed.cropId != null) 1f else 0f, mo.bounce(2), label = "crop-in")
    val cropGrid by animateFloatAsState(if (ed.cropActive) 1f else 0f, mo.eff(1), label = "crop-grid")
    val corners = cropCorners(ed)
    val selIn = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(ed.sel) { selIn.snapTo(0f); selIn.animateTo(1f, mo.bounce(2)) }
    val stageFrames = app.stageFrames
    TextEditOverlay(ed)
    val dn = LocalDensity.current.density
    var box by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    // tinggi terbesar yang pernah dipakai stage: TextureView/GL SELALU diukur sebesar ini, jadi tidak di-resize tiap frame saat sheet beranimasi
    val screenHpx = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * dn).toInt()
    val fullH = remember { mutableIntStateOf(screenHpx) }
    LaunchedEffect(ed) {
        launch { snapshotFlow { ed.renderProject }.distinctUntilChanged().collect { ed.engine.setProject(it) } }
        launch { snapshotFlow { ed.t }.collect { ed.engine.setPausedT(it) } }
        launch { snapshotFlow { ed.fxId to ed.fxMode }.collect { PointView.newSession(if (ed.fxMode == "warp") PtTool.Move else PtTool.Idle) } }
        launch { snapshotFlow { ed.cropId }.collect { ed.engine.setCropEdit(it) } }
        launch { snapshotFlow { Triple(ed.fxId, ed.fxMode, ed.fxChecker) }.collect { ed.engine.setFxEdit(it.first, it.second, it.third) } }
        launch {
            snapshotFlow { Triple(StageKey(box.width, box.height, ed.project.canvas.w, ed.project.canvas.h, aw, ah), PointView.zoom to PointView.pan, StageSnap.probe()) }.collect { (kk, _, _) ->
                val gg = PointView.geo(stageGeo(ed.project, kk.w.toFloat(), kk.h.toFloat(), stagePad(dn), kk.aw, kk.ah), kk.w.toFloat(), kk.h.toFloat())
                ed.engine.setStage(gg.k, gg.cx, gg.cy, kk.aw, kk.ah)
            }
        }
    }
    // zoom / geser editor titik: geometri GL didorong LANGSUNG dari gestur (lihat PointView.onView), bukan lewat snapshotFlow yang baru jalan 1+ frame kemudian
    val stagePush = rememberUpdatedState<() -> Unit>({
        val bw = box.width.toFloat(); val bh = box.height.toFloat()
        if (bw > 0f && bh > 0f) {
            val gg = PointView.geo(stageGeo(ed.project, bw, bh, stagePad(dn), aw, ah), bw, bh)
            ed.engine.setStageNow(gg.k, gg.cx, gg.cy, aw, ah)
        }
    })
    DisposableEffect(ed) {
        PointView.onView = { stagePush.value() }
        PointView.onBusy = { b -> ed.engine.setViewBusy(b) }
        onDispose { PointView.onView = null; PointView.onBusy = null }
    }
    // masuk / keluar crop: GL didorong di frame yang sama dengan overlay, jadi video dan pegangan bergerak serempak
    val cropping = ed.cropId != null
    LaunchedEffect(cropping) {
        val lay = ed.cropId?.let { ed.layerOf(it) }
        if (lay != null) {
            val (mw, mh) = ed.painter.boxOf(lay, ed.project.canvas.w.toFloat(), ed.project.canvas.h.toFloat())
            val m = lay.drawLin()
            val hx = ((kotlin.math.abs(m[0]) * mw + kotlin.math.abs(m[2]) * mh) / 2).toFloat()
            val hy = ((kotlin.math.abs(m[1]) * mw + kotlin.math.abs(m[3]) * mh) / 2).toFloat()
            val x = (lay.x + lay.dx).toFloat(); val y = (lay.y + lay.dy).toFloat()
            StageFit.box = floatArrayOf(x - hx, y - hy, x + hx, y + hy)
            StageFit.margin = 28f * dn
        }
        androidx.compose.animation.core.animate(StageFit.t, if (cropping) 1f else 0f, animationSpec = mo.spatial(2)) { v, _ ->
            StageFit.t = v; stagePush.value()
        }
    }
    DisposableEffect(ed) { onDispose { StageFit.t = 0f; StageFit.box = null } }
    // overlay titik muncul dengan fade (bukan tiba-tiba) saat masuk mode edit titik / mask / warp
    val fxIn = remember { Animatable(0f) }
    val fxOn = ed.fxId != null
    LaunchedEffect(fxOn) { if (fxOn) fxIn.animateTo(1f, tween(300, easing = CubicBezierEasing(.2f, 0f, 0f, 1f))) else fxIn.snapTo(0f) }
    // label zoom hanya berubah tiap 0,1x: StageView tidak direkomposisi tiap frame cubitan
    val zoomedIn by remember { derivedStateOf { PointView.zoom > 1.01f } }
    val zoomTxt by remember { derivedStateOf { "${(PointView.zoom * 10).roundToInt() / 10f}x · Fit" } }
    // kursor berkedip di ujung teks terpilih: tanda bahwa teks bisa diketuk untuk diketik
    val caretOn by remember { derivedStateOf {
        val cid = (ed.sel as? ClipSel)?.id
        cid != null && ed.clipOf(cid)?.type == "text" && !ed.playing && ed.textEditId == null && ed.fxId == null && ed.cropId == null && !ed.stageBig
    } }
    // saat memipet warna, garis seleksi dan kursor disembunyikan: yang terlihat murni gambarnya
    val overlayA by androidx.compose.animation.core.animateFloatAsState(if (ed.eyedrop != null) 0f else 1f, tween(160), label = "stage-ov")
    val caretA = remember { Animatable(1f) }
    LaunchedEffect(caretOn, mo.reduced) {
        caretA.snapTo(1f)
        if (caretOn && !mo.reduced) while (true) {
            delay(530); caretA.animateTo(0f, tween(120)); delay(300); caretA.animateTo(1f, tween(120))
        }
    }
    // cache layer hasil renderFrame: selama proyek + waktu sama (zoom / geser / animasi tinggi sheet) tidak dihitung ulang tiap frame gambar
    val layerCache = remember { arrayOfNulls<Any>(3) }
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
    Box(modifier.clipToBounds().onSizeChanged {
        box = it; if (it.height > fullH.intValue) fullH.intValue = it.height
        // sinkron dengan layout frame ini: GL & overlay memakai geometri yang sama persis, tidak tertinggal 1 frame
        val gg = PointView.geo(stageGeo(ed.project, it.width.toFloat(), it.height.toFloat(), stagePad(dn), aw, ah), it.width.toFloat(), it.height.toFloat()); ed.engine.setStage(gg.k, gg.cx, gg.cy, aw, ah)
    }) {
        Box(Modifier.fillMaxWidth().pointLoupe { PointView.loupe }.layout { mea, cc ->
            val h = max(cc.maxHeight, fullH.intValue)
            val pl = mea.measure(androidx.compose.ui.unit.Constraints.fixed(cc.maxWidth, h))
            layout(cc.maxWidth, cc.maxHeight) { pl.place(0, 0) }
        }) {
        // GL stage; saat preview terbang dari/ke kartu, disembunyikan dan baru muncul begitu tiba
        if (!ed.glFailed) androidx.compose.ui.viewinterop.AndroidView(
            factory = { cx -> android.view.TextureView(cx).apply { isOpaque = false; surfaceTextureListener = ed.engine.listener; probe.tv = this } },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = MorphHub.stageAlpha() },
        )
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = overlayA }.stageInput(ed) { box }) {
            if (ed.glFailed) { app.preview.version.intValue; app.thumbs.version.intValue } // fallback CPU: frame baru siap -> gambar ulang
            // saat preview terbang dari/ke kartu, stage disembunyikan dan baru muncul begitu tiba (gambar yang sama => tanpa lompatan)
            val rv = MorphHub.stageAlpha()
            val p = ed.project; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
            val sid = (ed.sel as? ClipSel)?.id?.takeIf { !ed.stageBig }
            val needScene = ed.glFailed || ed.selIds.isNotEmpty() || ed.scope.isNotEmpty() || ed.cropId != null || ed.fxId != null
            val t = if (needScene) ed.t else 0.0
            val vw0 = if (box.width > 0) box.width.toFloat() else size.width; val vh0 = if (box.height > 0) box.height.toFloat() else size.height
            val g = PointView.geo(stageGeo(p, vw0, vh0, stagePad(density), aw, ah), vw0, vh0); val k = g.k
            probe.begin(g.cx - W * k / 2, g.cy - H * k / 2, g.cx + W * k / 2, g.cy + H * k / 2)
            val layers: List<Layer> = if (!needScene) emptyList()
            else if (!ed.glFailed && ed.cropId == null && layerCache[0] === p && layerCache[1] == t) (layerCache[2] as List<Layer>)
            else renderFrame(p, t).also { layerCache[0] = p; layerCache[1] = t; layerCache[2] = it }
            val cropLayer = ed.cropId?.let { cid -> layers.firstOrNull { it.c.id == cid } }
            val cropCp = cropLayer?.cp
            // mode crop: media yang di-crop digambar UTUH (fallback CPU); overlay menggelapkan bagian di luar bingkai
            if (cropLayer != null) cropLayer.cp = null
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
            ed.curvePt?.let { (cid, key) -> layers.firstOrNull { it.c.id == cid }?.let { lp ->
                val (pw, ph) = painter.boxOf(lp, W, H); drawCurvePoint(ed, lp, pw, ph, g, key, primary) } }
            val fxLayer = ed.fxId?.let { fid -> layers.firstOrNull { it.c.id == fid } }
            if (fxLayer != null) {
                val (fbw, fbh) = painter.boxOf(fxLayer, W, H)
                val fa = fxIn.value.coerceIn(0f, 1f)
                if (fa < .995f) drawIntoCanvas { it.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), androidx.compose.ui.graphics.Paint().apply { alpha = fa }) }
                drawFxOverlay(ed, fxLayer, fbw, fbh, g, androidx.compose.ui.graphics.lerp(idle, primary, fxManip.coerceIn(0f, 1f)), tertiary)
                if (fa < .995f) drawIntoCanvas { it.restore() }
            } else if (cropLayer != null) {
                val (cbw, cbh) = painter.boxOf(cropLayer, W, H)
                drawCropOverlay(cropLayer, cbw, cbh, g, cropCp, ed.cropSnap, idle, primary, tertiary, FloatArray(4) { corners[it].value }, cropGrid, cropIn)
            } else if (l != null) {
                painter.frameOf(l, W, H, ed.fr5); val lm = l.lin()
                // kolom matriks dinormalkan: kotak digambar dalam px layar, bentuk (regang / skew / putar) mengikuti matriks layer
                val n1 = hypot(lm[0], lm[1]).coerceAtLeast(1e-6); val n2 = hypot(lm[2], lm[3]).coerceAtLeast(1e-6)
                val nm = androidx.compose.ui.graphics.Matrix().apply { values[0] = (lm[0] / n1).toFloat(); values[1] = (lm[1] / n1).toFloat(); values[4] = (lm[2] / n2).toFloat(); values[5] = (lm[3] / n2).toFloat() }
                val skx = n1.toFloat() * k; val sky = n2.toFloat() * k
                // teks diberi napas: kursor di ujung baris jatuh DI DALAM kotak, bukan menempel / di luar garis
                val isText = l.c.type == "text"
                val inX = if (isText) TEXT_BOX_X.dp.toPx() else 0f; val inY = if (isText) TEXT_BOX_Y.dp.toPx() else 0f
                val fx0 = ed.fr5[0] * skx - inX; val fy0 = ed.fr5[1] * sky - inY; val fx1 = ed.fr5[2] * skx + inX; val fy1 = ed.fr5[3] * sky + inY; val ww = fx1 - fx0; val hh = fy1 - fy0
                val ox = g.cx + l.x.toFloat() * k; val oy = g.cy + l.y.toFloat() * k
                // ruang kotak (px) -> px stage, untuk titik sampel warna
                val va = nm.values[0]; val vb = nm.values[1]; val vc = nm.values[4]; val vd = nm.values[5]
                fun sx(x: Float, y: Float) = ox + va * x + vc * y
                fun sy(x: Float, y: Float) = oy + vb * x + vd * y
                probe.edge(sx(fx0, fy0), sy(fx0, fy0), sx(fx1, fy0), sy(fx1, fy0)); probe.edge(sx(fx1, fy0), sy(fx1, fy0), sx(fx1, fy1), sy(fx1, fy1))
                probe.edge(sx(fx1, fy1), sy(fx1, fy1), sx(fx0, fy1), sy(fx0, fy1)); probe.edge(sx(fx0, fy1), sy(fx0, fy1), sx(fx0, fy0), sy(fx0, fy0))
                clipRect(g.cx - W * k / 2 - 1.5.dp.toPx(), g.cy - H * k / 2 - 1.5.dp.toPx(), g.cx + W * k / 2 + 1.5.dp.toPx(), g.cy + H * k / 2 + 1.5.dp.toPx()) {
                withTransform({ translate(ox, oy); transform(nm) }) {
                    stageBox(Offset(fx0, fy0), Size(ww, hh), stageTint(line, primary, manip), halo, manip, selIn.value)
                    if (caretOn) painter.caretOf(l)?.let { cr ->
                        val ang = Math.toRadians(cr[3].toDouble())
                        val cos = kotlin.math.cos(ang).toFloat(); val sin = kotlin.math.sin(ang).toFloat()
                        var x = cr[0] * skx + 3.dp.toPx() * cos; val y = cr[1] * sky + 3.dp.toPx() * sin
                        x = x.coerceIn(fx0 + 3.dp.toPx(), (fx1 - 3.dp.toPx()).coerceAtLeast(fx0 + 3.dp.toPx()))
                        var top = Offset(x + sin * cr[2] * skx, y - cos * cr[2] * sky); var bot = Offset(x - sin * cr[2] * skx, y + cos * cr[2] * sky)
                        if (cr[3] == 0f) {
                            top = Offset(top.x, top.y.coerceAtLeast(fy0 + 4.dp.toPx())); bot = Offset(bot.x, bot.y.coerceAtMost(fy1 - 4.dp.toPx()))
                        }
                        probe.caret(sx(x, y), sy(x, y))
                        if (bot.y > top.y || cr[3] != 0f) drawLine(caretColor.copy(alpha = caretA.value), top, bot, 2.5.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
                }
                val (hox, hoy) = linApply(lm, (ed.fr5[2] + inX / skx).toDouble(), (ed.fr5[3] + inY / sky).toDouble())
                val hw0 = clampHandle(ox + (hox * k).toFloat(), oy + (hoy * k).toFloat(), vw0, vh0, 20.dp.toPx())
                withTransform({ translate(hw0.x, hw0.y); rotate(l.r.toFloat(), Offset.Zero) }) {
                    stageHandle(Offset.Zero, stageTint(line, primary, manip), stageTint(if (line.luminance() > .4f) inkDark else Color.White, onPrimary, manip), halo, manip, selIn.value)
                }
            }
            // scope aktif: garis putus halus mengelilingi isi group (objek di luar tetap tampil sebagai konteks, tetapi tidak bisa disentuh)
            if (ed.scope.isNotEmpty()) {
                val ob = ed.boundsOf(ed.rows.flatMap { r -> r.clips.map { it.id } })
                if (ob != null) {
                    val pd = 8.dp.toPx(); val x0 = g.cx + ob[0] * k - pd; val y0 = g.cy + ob[1] * k - pd; val x1 = g.cx + ob[2] * k + pd; val y1 = g.cy + ob[3] * k + pd
                    drawRoundRect(stageTint(line, primary, manip).copy(alpha = .55f), Offset(x0, y0), Size(x1 - x0, y1 - y0), CornerRadius(14.dp.toPx()), style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))))
                }
            }
            // group / pilihan banyak: kotak pembatas dunia per item, pivot + gagang untuk group
            val ssel = ed.sel
            val selIsGroup = ssel is ClipSel && ed.clipOf(ssel.id)?.isGroup == true
            if (ssel != null && (selIsGroup || ssel is MultiSel)) {
                val items: List<String> = if (ssel is MultiSel) ssel.ids else listOf(ssel.id)
                val dash = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))
                val pad = 4.dp.toPx(); val sw2 = 2.5.dp.toPx()
                for (id in items) {
                    val b = ed.boundsOf(listOf(id)) ?: continue
                    val col = stageTint(line, if (ssel is MultiSel) tertiary else primary, manip)
                    val x0 = g.cx + b[0] * k - pad; val y0 = g.cy + b[1] * k - pad; val x1 = g.cx + b[2] * k + pad; val y1 = g.cy + b[3] * k + pad
                    probe.edge(x0, y0, x1, y0); probe.edge(x1, y0, x1, y1); probe.edge(x1, y1, x0, y1); probe.edge(x0, y1, x0, y0)
                    clipRect(g.cx - W * k / 2 - 1.5.dp.toPx(), g.cy - H * k / 2 - 1.5.dp.toPx(), g.cx + W * k / 2 + 1.5.dp.toPx(), g.cy + H * k / 2 + 1.5.dp.toPx()) { stageBox(Offset(x0, y0), Size(x1 - x0, y1 - y0), col, halo, manip, selIn.value, if (ed.clipOf(id)?.isGroup == true) dash else null) }
                    if (ed.project.isLockedId(id)) drawCircle(col, 9.dp.toPx(), Offset(x1, y0))
                    if (selIsGroup) {
                        val pv = ed.pivotWorld(id)
                        if (pv != null) { val pc = Offset(g.cx + pv.first.toFloat() * k, g.cy + pv.second.toFloat() * k); drawCircle(col, 6.dp.toPx(), pc); drawCircle(stageTint(if (line.luminance() > .4f) inkDark else Color.White, onPrimary, manip), 2.5.dp.toPx(), pc) }
                        stageHandle(clampHandle(x1, y1, vw0, vh0, 20.dp.toPx()), col, stageTint(if (line.luminance() > .4f) inkDark else Color.White, onPrimary, manip), halo, manip, selIn.value)
                    }
                }
            }
        }
        }
        if (ed.stageBig) Box(Modifier.matchParentSize()
            .pointerInput(ed) { detectTapGestures { o ->
                if (kotlin.math.abs(o.x - size.width / 2f) < size.width * .3f && kotlin.math.abs(o.y - size.height / 2f) < size.height * .3f) { ed.hap.click(); if (ed.playing) ed.pause() else ed.play() }
            } }
            .pointerInput(ed) {
                var sum = 0f
                detectVerticalDragGestures(onDragStart = { sum = 0f }, onDragEnd = { if (sum < -60.dp.toPx()) { ed.hap.click(); ed.stageBig = false } }) { _, d -> sum += d }
            })
        if (ed.fxId != null && zoomedIn) {
            Box(Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(20.dp)).background(c.surfaceContainerHigh)
                .pointerInput(ed) { detectTapGestures { PointView.reset(); ed.hap.click() } }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(zoomTxt, fontSize = 13.sp, fontWeight = FontWeight(750), color = c.onSurface)
            }
        }
        val isoA by animateFloatAsState(if (ed.scope.isNotEmpty()) 1f else 0f, LocalMotion.current.bounce(2), label = "isoA")
        if (isoA > .01f) {
            val on = ed.isolate
            val isoBg by androidx.compose.animation.animateColorAsState(if (on) c.primary else c.surfaceContainerHigh, spring(), label = "isoBg")
            val isoFg = if (on) c.onPrimary else c.onSurface
            Box(Modifier.align(Alignment.TopEnd).padding(10.dp).graphicsLayer {
                scaleX = isoA; scaleY = isoA
            }.height(34.dp).clip(RoundedCornerShape(17.dp)).background(isoBg)
                .pointerInput(ed) { detectTapGestures { ed.isolate = !ed.isolate; ed.hap.click() } }.padding(horizontal = 12.dp), Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Ic(Sym.Layers, tint = isoFg, size = 16.dp); Text("Isolate", fontSize = 12.sp, fontWeight = FontWeight(750), color = isoFg)
                }
            }
        }
        val empty = ed.project.tracks.isEmpty(); val es by animateFloatAsState(if (empty) 1f else 0f, LocalMotion.current.bounce(2), label = "empty")
        Column(Modifier.align(Alignment.Center).graphicsLayer { scaleX = es; scaleY = es }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Ic(Sym.Movie, tint = c.onSurfaceVariant, size = 40.dp); Text("Your canvas is empty", color = c.onSurfaceVariant, fontWeight = FontWeight(650), fontSize = 15.sp)
        }
        ed.eyedrop?.let { EyedropOverlay(ed, it, probe.tv) }
    }
}

private fun LocalSettingsGuides(app: AppState) = app.settings.guides

private data class StageKey(val w: Int, val h: Int, val cw: Int, val ch: Int, val aw: Float, val ah: Float)

internal fun findComponentActivity(c: android.content.Context): androidx.activity.ComponentActivity? {
    var cur: android.content.Context = c
    while (true) {
        if (cur is androidx.activity.ComponentActivity) return cur
        cur = (cur as? android.content.ContextWrapper)?.baseContext ?: return null
    }
}

fun Modifier.stageInput(ed: EditorState, vis: () -> androidx.compose.ui.unit.IntSize): Modifier = pointerInput(ed, ed.closing()) {
    // kunci berganti begitu menutup mulai: gestur yang sedang berjalan (geser, cubit, crop, mask) langsung dibatalkan, dan tidak ada gestur baru
    if (ed.closing()) return@pointerInput
    var lastTapId: String? = null; var lastTapMs = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val dn = density; val vs = vis().let { if (it.width > 0 && it.height > 0) it else size }; val g = PointView.geo(stageGeo(ed.project, vs.width.toFloat(), vs.height.toFloat(), stagePad(dn)), vs.width.toFloat(), vs.height.toFloat()); val k = g.k
        if (ed.cropId != null) { cropGesture(ed, down, g, dn); return@awaitEachGesture }
        if (ed.fxId != null) { ed.fxTouch = true; try { fxGesture(ed, down, g, dn) } finally { ed.fxTouch = false }; return@awaitEachGesture }   // mode Mask / Key / Warp   // mode crop: semua gestur stage = bingkai
        val x0 = down.position.x; val y0 = down.position.y; val slop = 4f * dn
        val st = ed.app.settings
        val lock = ed.lockId
        // objek tunggal (klip ATAU group) yang punya gagang skala/putar
        val single: String? = (ed.sel as? ClipSel)?.id
        var mode = "bg"; var cid: String? = null
        var tgt: List<String> = emptyList(); val startPos = HashMap<String, Pair<Double, Double>>()
        var toggleId: String? = null
        /** klip teratas di bawah jari saat sentuh awal: HANYA kandidat ketukan, tidak mengubah seleksi sebelum jari lepas */
        var tapId: String? = null
        /** seleksi baru dibuat oleh sentuhan ini (tanpa seleksi sebelumnya): lepas tanpa geser = ketukan pada objek itu */
        var fresh = false
        /** ketukan jatuh di titik yang juga kena seleksi, sementara objek teratas di titik itu BUKAN bagian seleksi: seleksi dipertahankan (prioritas) */
        var keepSel = false
        var s0 = 0.0; var r0 = 0.0; var cx = 0f; var cy = 0f; var L0 = 1f; var A0 = 0f
        var pinchD0 = 1f; var pinchA0 = 0f; var pinchMx = 0f; var pinchMy = 0f
        var moved = false; var sx = false; var sy = false
        // panel bacaan langsung: baru aktif setelah melewati touch slop (ketukan biasa tidak membuatnya berkedip)
        var gestOn = false; var magBits = 0; var magInit = false; var pivWx = 0.0; var pivWy = 0.0
        val fx0c = (x0 - g.cx) / k; val fy0c = (y0 - g.cy) / k      // posisi jari di satuan kanvas: tetap benar walau preview meluas di tengah gestur
        fun gestStart(kind: Int) { if (!gestOn) { gestOn = true; ed.hap.tick() }; if (ed.stageGest != kind) ed.stageGest = kind }
        fun magnet(bits: Int) { if (!magInit) { magInit = true; magBits = bits; return }; if ((bits and magBits.inv()) != 0) ed.hap.tick(); magBits = bits }
        val pinchS = HashMap<String, Double>(); val pinchR = HashMap<String, Double>()
        fun capture() {
            startPos.clear()
            for (id in tgt) startPos[id] = ed.objVal(id, "x") to ed.objVal(id, "y")
        }
        if (single != null && !ed.project.isLockedId(single) && lock == null || (single != null && single == lock && !ed.project.isLockedId(single))) {
            val bnd = ed.boundsOf(listOf(single!!)); val isG = ed.clipOf(single)?.isGroup == true
            val piv = ed.pivotWorld(single)
            if (bnd != null && piv != null) {
                val hx: Float; val hy: Float
                if (isG) { hx = g.cx + bnd[2] * k; hy = g.cy + bnd[3] * k }
                else {
                    val l = ed.layerOf(single)
                    if (l != null) { val W = ed.project.canvas.w.toFloat(); val H = ed.project.canvas.h.toFloat(); ed.painter.frameOf(l, W, H, ed.fr5)
                        // gagang teks ikut kotak yang diberi napas (sama dengan yang digambar)
                        val lm = l.lin(); val isText = l.c.type == "text"
                        val ex = if (isText) TEXT_BOX_X * dn / (hypot(lm[0], lm[1]).coerceAtLeast(1e-6) * k) else 0.0
                        val ey = if (isText) TEXT_BOX_Y * dn / (hypot(lm[2], lm[3]).coerceAtLeast(1e-6) * k) else 0.0
                        val (hox, hoy) = linApply(lm, ed.fr5[2] + ex, ed.fr5[3] + ey)
                        hx = g.cx + l.x.toFloat() * k + (hox * k).toFloat(); hy = g.cy + l.y.toFloat() * k + (hoy * k).toFloat()
                    } else { hx = -1e6f; hy = -1e6f }
                }
                val hcl = clampHandle(hx, hy, vs.width.toFloat(), vs.height.toFloat(), 20f * dn)
                if (hypot(x0 - hcl.x, y0 - hcl.y) <= 30f * dn) {
                    mode = "h"; cid = single; cx = g.cx + piv.first.toFloat() * k; cy = g.cy + piv.second.toFloat() * k
                    L0 = hypot(x0 - cx, y0 - cy).coerceAtLeast(1f); A0 = atan2(y0 - cy, x0 - cx); s0 = ed.objVal(single, "s"); r0 = ed.objVal(single, "r")
                    pivWx = piv.first.toDouble(); pivWy = piv.second.toDouble(); L0 /= k
                }
            }
        }
        fun tapped(id: String) {
            val now = SystemClock.uptimeMillis()
            val again = lastTapId == id && now - lastTapMs < 320
            if (ed.clipOf(id)?.type == "text" && (single == id || again)) { ed.textEditId = id; lastTapId = null }
            else if (lastTapId == id && now - lastTapMs < 320) { if (ed.clipOf(id)?.isGroup == true) ed.enter(id) else openEdit(ed, id); lastTapId = null } else { lastTapId = id; lastTapMs = now }
        }
        if (mode == "bg") {
            // mode fokus (inspektur terbuka): hanya klip yang sedang diinspeksi yang bisa disentuh; objek lain 'tembus'
            val l = ed.pick(x0, y0, g, lock)
            val cl = l?.let { ed.itemOf(it) }
            val curSel = ed.selIds
            if (ed.multiActive) {
                // mode multi: ketuk = toggle objek di bawah jari; geser di mana pun = pindahkan SEMUA terpilih
                if (cl != null) toggleId = ed.itemFor(cl)
                tgt = if (curSel.isNotEmpty()) curSel.distinct() else listOfNotNull(toggleId)
                cid = toggleId
                if (tgt.isNotEmpty()) { mode = "mv"; capture() }
            } else if (lock != null) {
                if (cl != null) {
                    cid = cl; tgt = listOf(cl); val sel0 = ed.sel; if (sel0 !is ClipSel || sel0.id != cl) ed.sel = ClipSel(cl)
                    mode = "mv"; capture()
                    ed.revealClip(cl)
                }
            } else if (curSel.isNotEmpty()) {
                // ada seleksi: geser/cubit di mana pun HANYA memengaruhi seleksi itu (berapa pun urutan z di bawah jari).
                // Sentuhan awal tidak mengubah seleksi; seleksi berganti hanya lewat ketukan (lepas tanpa geser).
                tgt = curSel.distinct()
                tapId = cl; cid = curSel.first(); mode = "mv"; capture()
                if (cl != null) {
                    keepSel = cl !in curSel && curSel.any { ed.pick(x0, y0, g, it) != null }
                }
            } else if (cl != null) {
                // tanpa seleksi: sentuh-lalu-geser memilih objek teratas (aturan sentuh bertingkat group) dan menggesernya
                val rs = ed.resolveTap(cl); ed.sel = rs; fresh = true
                cid = rs.id; tgt = listOf(rs.id); mode = "mv"; capture()
                ed.revealClip(rs.id)
            }
        }
        ed.stageDown = true
        try {
        while (true) {
            val ev = awaitPointerEvent(); val pressed = ev.changes.filter { it.pressed }
            // geometri stage TERKINI (preview meluas ke bawah saat panel bacaan aktif)
            val vsN = vis().let { if (it.width > 0 && it.height > 0) it else size }
            val gN = stageGeo(ed.project, vsN.width.toFloat(), vsN.height.toFloat(), stagePad(dn)); val kN = gN.k
            if (pressed.size >= 2) {
                val live: List<String> = ed.selIds.distinct()
                val ids = live.filter { !ed.project.isLockedId(it) }
                if (ids.isNotEmpty()) {
                    if (mode != "pinch") {
                        mode = "pinch"; tgt = ids; capture(); pinchS.clear(); pinchR.clear()
                        for (id in ids) { pinchS[id] = ed.objVal(id, "s"); pinchR[id] = ed.objVal(id, "r") }
                        pinchD0 = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y).coerceAtLeast(1f)
                        pinchA0 = atan2(pressed[1].position.y - pressed[0].position.y, pressed[1].position.x - pressed[0].position.x)
                        pinchMx = ((pressed[0].position.x + pressed[1].position.x) / 2 - gN.cx) / kN; pinchMy = ((pressed[0].position.y + pressed[1].position.y) / 2 - gN.cy) / kN
                    }
                    val a = pressed[0].position; val b = pressed[1].position
                    val d = hypot(a.x - b.x, a.y - b.y).coerceAtLeast(1f); val an = atan2(b.y - a.y, b.x - a.x)
                    val midX = (a.x + b.x) / 2; val midY = (a.y + b.y) / 2
                    val ddx = ((midX - gN.cx) / kN - pinchMx).toDouble(); val ddy = ((midY - gN.cy) / kN - pinchMy).toDouble()
                    for (id in ids) {
                        ed.setProp(id, "s", (pinchS[id]!! * d / pinchD0).coerceIn(.02, 30.0)); ed.setProp(id, "r", pinchR[id]!! + (an - pinchA0) * 180 / PI)
                        val (lx, ly) = worldDeltaToLocal(ed.project, ed.scope, ed.t, ddx, ddy).let { parentDelta(ed.project, id, ed.t, it) }; val sp = startPos[id]!!
                        ed.setProp(id, "x", sp.first + lx); ed.setProp(id, "y", sp.second + ly)
                    }
                    // panel bacaan: aktif setelah cubitan / geseran tengah melewati slop; getar hanya di titik magnet (skala 100%, rotasi kelipatan 45)
                    val da = atan2(sin(an - pinchA0), cos(an - pinchA0))
                    if (max(abs(d - pinchD0), abs(da) * d / 2f) > slop || hypot(midX - (gN.cx + pinchMx * kN), midY - (gN.cy + pinchMy * kN)) > slop) gestStart(2)
                    if (gestOn && st.snap && ids.size == 1) {
                        val sv = ed.objVal(ids[0], "s"); val rv = ed.objVal(ids[0], "r"); val rm = ((rv % 45.0) + 45.0) % 45.0
                        magnet((if (abs(sv - 1.0) < .015) 1 else 0) or (if (min(rm, 45.0 - rm) < 1.5) 2 else 0))
                    }
                    ev.changes.forEach { it.consume() }
                }
                continue
            }
            if (mode == "pinch") { if (pressed.isEmpty()) { if (gestOn) ed.hap.confirm(); ed.commit(); break } else continue }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            val px = ch.position.x; val py = ch.position.y; val dx = px - x0; val dy = py - y0
            if (!ch.pressed) {
                ed.guideV = false; ed.guideH = false
                if (gestOn) ed.hap.confirm()
                when (mode) {
                    "mv" -> if (moved) ed.commit()
                            else if (ed.multiActive) { if (toggleId != null) { ed.toggleSel(toggleId!!); ed.revealClip(toggleId!!) } else { ed.exitMulti(); ed.hap.click() } }   // ketuk area kosong = batal multiselect
                            else if (lock != null && ed.clipOf(cid ?: "")?.type == "text") ed.textEditId = cid
                            else if (lock == null) {
                                val tc = tapId
                                if (fresh || keepSel) { val id = ed.sel?.id; if (id != null) { if (!fresh) ed.revealClip(id); tapped(id) } }
                                else if (tc == null) ed.sel = null                                   // ketuk area kosong = batal pilih
                                else {
                                    val rs = ed.resolveTap(tc)
                                    if (rs != ed.sel) { ed.sel = rs; ed.hap.click() }
                                    ed.revealClip(rs.id)
                                    tapped(rs.id)
                                }
                            }
                    "h" -> ed.commit()
                    "bg" -> if (!moved && lock == null && !ed.multiActive) ed.sel = null
                }
                break
            }
            when (mode) {
                "mv" -> {
                    if (!moved && hypot(dx, dy) < slop) { continue }
                    if (tgt.any { ed.project.isLockedId(it) }) { ed.lockedToast(); continue }
                    moved = true; gestStart(1)
                    val ddx = ((px - gN.cx) / kN - fx0c).toDouble(); val ddy = ((py - gN.cy) / kN - fy0c).toDouble()
                    val one = tgt.size == 1 && ed.scope.isEmpty()
                    var snx = false; var sny = false
                    for (id in tgt) {
                        val sp = startPos[id] ?: continue
                        var (lx, ly) = worldDeltaToLocal(ed.project, ed.scope, ed.t, ddx, ddy).let { parentDelta(ed.project, id, ed.t, it) }
                        var nx = sp.first + lx; var ny = sp.second + ly
                        if (one && st.snap && ed.clipOf(id)?.isGroup != true) { val th = 9.0 / kN; if (abs(nx) < th) { nx = 0.0; snx = true }; if (abs(ny) < th) { ny = 0.0; sny = true } }
                        ed.setProp(id, "x", nx); ed.setProp(id, "y", ny)
                    }
                    if (st.guides) { ed.guideV = snx; ed.guideH = sny }
                    if ((snx && !sx) || (sny && !sy)) ed.hap.tick(); sx = snx; sy = sny
                    if (st.snap) {
                        // tepi komponen menyentuh tepi kanvas: getar saja (tengah kanvas sudah punya tick-nya sendiri di atas)
                        val bb = ed.boundsOf(tgt)
                        if (bb != null) {
                            val hw = ed.project.canvas.w / 2f; val hh = ed.project.canvas.h / 2f; val eth = 6f / kN
                            var bits = 0
                            if (abs(bb[0] + hw) < eth) bits = bits or 1; if (abs(bb[2] - hw) < eth) bits = bits or 2
                            if (abs(bb[1] + hh) < eth) bits = bits or 4; if (abs(bb[3] - hh) < eth) bits = bits or 8
                            magnet(bits)
                        }
                    }
                    ch.consume()
                }
                "h" -> {
                    // pivot dihitung ulang dari geometri terkini; panjang dalam satuan kanvas (preview bisa meluas saat panel bacaan aktif)
                    val cxn = gN.cx + pivWx.toFloat() * kN; val cyn = gN.cy + pivWy.toFloat() * kN
                    val L = (hypot(px - cxn, py - cyn) / kN).coerceAtLeast(1e-3f); val A = atan2(py - cyn, px - cxn); var r = r0 + (A - A0) * 180 / PI
                    if (st.snap) { val q = (r / 45).roundToInt() * 45; if (abs(r - q) < 4) r = q.toDouble() }
                    val sNew = (s0 * L / L0).coerceIn(.02, 30.0)
                    ed.setProp(cid!!, "s", sNew); ed.setProp(cid, "r", r); moved = true
                    if (hypot(dx, dy) > slop) {
                        gestStart(2)
                        if (st.snap) { val rm = ((r % 45.0) + 45.0) % 45.0; magnet((if (abs(sNew - 1.0) < .015) 1 else 0) or (if (min(rm, 45.0 - rm) < 1.0) 2 else 0)) }
                    }
                    ch.consume()
                }
                "bg" -> if (hypot(dx, dy) > 6f * dn) moved = true
            }
        }
        } finally {
            // dibatalkan karena menutup di tengah geseran: posisi terakhir disimpan (sebelum daftar beranda dirapikan), bukan hilang
            if (ed.closing() && (moved || gestOn)) { ed.guideV = false; ed.guideH = false; ed.commit() }
            ed.stageGest = 0; ed.stageDown = false
        }
    }
}

/* ================= timeline ================= */

/** Waktu: satu pil kecil (sekarang di atas, total di bawah). Berubah bentuk + warna saat memutar. */
@Composable
fun TimeText(ed: EditorState, modifier: Modifier = Modifier, bare: Boolean = false) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current; val playing = ed.playing
    val bg by animateColorAsState(if (playing) c.tertiaryContainer else c.surfaceContainerHigh, tween(320), label = "tb")
    val fg by animateColorAsState(if (playing) c.onTertiaryContainer else c.onSurface, tween(320), label = "tf")
    val r by animateDpAsState(if (playing) 14.dp else 22.dp, androidx.compose.animation.core.spring(.5f, 380f), label = "tr")
    val fps = ed.project.fps
    fun short(v: Double) = fmtTc(v, fps).let { if (it.startsWith("00:")) it.substring(3) else it }
    val num = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum")
    Column((if (bare) modifier else modifier.clip(RoundedCornerShape(r)).background(bg)).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text(short(ed.t), color = fg, style = num, fontSize = 16.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
        Text(short(ed.project.dur()), color = fg.copy(alpha = .62f), style = num, fontSize = 11.sp, fontWeight = FontWeight(650), maxLines = 1, softWrap = false)
    }
}

/** Tombol play/pause "karet": lebar, tinggi, dan radius memantul (spring rendah), menyempit saat ditekan, ikon morph play <-> pause. */
@Composable
fun PlayButton(on: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    var pr by remember { mutableStateOf(false) }   // diisi langsung dari sentuhan (tapDown), tanpa lewat aliran interaksi
    // compact (baris kontrol, paling kiri): play = kapsul 60x44, pause = kotak membulat 48x44; ditekan = melebar pendek. Bentuknya morph dengan pegas membal.
    val w by animateDpAsState(if (compact) (if (pr) (if (on) 56.dp else 68.dp) else if (on) 48.dp else 60.dp) else if (pr) (if (on) 78.dp else 98.dp) else if (on) 62.dp else 86.dp, androidx.compose.animation.core.spring(.4f, 360f), label = "w")
    val h by animateDpAsState(if (compact) (if (pr) 40.dp else 44.dp) else if (pr) 48.dp else if (on) 58.dp else 56.dp, androidx.compose.animation.core.spring(.45f, 420f), label = "h")
    val r by animateDpAsState(if (compact) (if (pr) 12.dp else if (on) 14.dp else 22.dp) else if (pr) 14.dp else if (on) 22.dp else 30.dp, androidx.compose.animation.core.spring(.38f, 340f), label = "r")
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
    // wadah = area sentuh TETAP (bentuk di dalamnya mengempis / membal tanpa mengecilkan area sentuh); aksi jalan saat jari menyentuh
    Box((if (compact) Modifier.size(76.dp, 48.dp) else Modifier.size(100.dp, 60.dp)).tapDown(true, { pr = it }, { onClick() }), Alignment.Center) {
        Box(Modifier.size(w, h).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg), Alignment.Center) {
            Canvas(Modifier.size(if (compact) 26.dp else 30.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = (1f - pop.value) * -25f }) {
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

/** Waktu untuk ruler & kapsul playhead: m:ss; [frames] menambah "+ff" (hanya saat zoom sangat dekat). */
internal fun fmtClock(t0: Double, fps: Int, frames: Boolean): String {
    val f = fps.coerceAtLeast(1); val n = Math.round(max(0.0, t0) * f).toInt(); val s = n / f
    val base = (s / 60).toString() + ":" + pad2(s % 60)
    return if (frames) base + "+" + pad2(n % f) else base
}

/**
 * Glyph penanda: SATU bulatan kecil di atas ruler dengan ekor pendek (tanpa garis ke bawah). Membesar sedikit saat playhead dekat;
 * saat menahan playhead (magnet): warna tertiary + halo lembut. [h] = tinggi ruler.
 */
internal fun DrawScope.drawMarkerGlyph(x: Float, h: Float, near: Float, locked: Boolean, c: Color, cLock: Color) {
    val u = 1.dp.toPx(); val col = if (locked) cLock else c; val lk = if (locked) 1f else 0f
    val r = (4.2f + 1.3f * near + 1.2f * lk) * u; val cy = 5f * u + r
    if (lk > 0f) drawCircle(col.copy(alpha = .24f), r * 1.9f, Offset(x, cy))
    val tw = 2.2f * u; val tail = (cy + r * .6f)
    drawRoundRect(col, Offset(x - tw / 2f, tail), Size(tw, (h - tail - 2f * u).coerceAtLeast(1f)), CornerRadius(tw / 2f))
    drawCircle(col, r, Offset(x, cy))
}

/** Beberapa penanda yang terlalu rapat (zoom out) diringkas jadi SATU pil berisi jumlah: tumpukan kecil di belakang pil + batang tipis. */
internal fun DrawScope.drawMarkerCluster(
    x: Float, h: Float, count: Int, near: Float, locked: Boolean, c: Color, cLock: Color, onC: Color,
    tm: androidx.compose.ui.text.TextMeasurer, style: androidx.compose.ui.text.TextStyle,
) {
    val u = 1.dp.toPx(); val col = if (locked) cLock else c
    val txt = if (count > 99) "99+" else count.toString(); val r = tm.measure(txt, style)
    val ph = (17f + 2f * near) * u; val pw = max(ph, r.size.width + 14f * u); val top = 2f * u
    drawRoundRect(col.copy(alpha = .7f), Offset(x - 1f * u, top + ph), Size(2f * u, (h - top - ph - u).coerceAtLeast(1f)), CornerRadius(u))
    drawRoundRect(col.copy(alpha = .32f), Offset(x - pw / 2f + 3.5f * u, top + 2.5f * u), Size(pw, ph), CornerRadius(ph / 2f))
    drawRoundRect(col, Offset(x - pw / 2f, top), Size(pw, ph), CornerRadius(ph / 2f))
    drawTextSafe(tm, txt, Offset(x - r.size.width / 2f, top + ph / 2f - r.size.height / 2f), style.copy(color = onC))
}

/** Pengelompokan penanda menurut jarak layar (dp): beda < MK_GAP_DP berantai jadi satu grup. Di-cache: dihitung ulang hanya bila daftar / zoom berubah. */
internal const val MK_GAP_DP = 20f
internal class MkGroups {
    private var src: List<Double>? = null; private var pps = -1f
    var starts = IntArray(0); var n = 0
    fun get(mk: List<Double>, ppsDp: Float): MkGroups {
        if (src === mk && pps == ppsDp) return this
        src = mk; pps = ppsDp
        if (starts.size < mk.size + 1) starts = IntArray(mk.size + 1)
        n = 0
        for (i in mk.indices) if (i == 0 || (mk[i] - mk[i - 1]) * ppsDp >= MK_GAP_DP) starts[n++] = i
        return this
    }
    fun end(i: Int, size: Int) = if (i + 1 < n) starts[i + 1] else size
}

@Composable
fun Ruler(ed: EditorState, modifier: Modifier) {
    val mkC = MaterialTheme.colorScheme.secondary; val mkLock = MaterialTheme.colorScheme.tertiary; val mkOn = MaterialTheme.colorScheme.onSecondary
    val c = MaterialTheme.colorScheme.onSurfaceVariant; val tm = rememberTextMeasurer()
    val mkStyle = remember { TextStyle(fontFamily = UiFont, fontSize = 10.sp, fontWeight = FontWeight(800)) }
    val groups = remember { MkGroups() }
    val style = remember(c) { TextStyle(fontFamily = UiFont, color = c.copy(alpha = .62f), fontSize = 11.sp, fontWeight = FontWeight(600), fontFeatureSettings = "tnum") }
    val dotC = remember(c) { c.copy(alpha = .32f) }
    // Ruler polos seperti app native: hanya angka waktu + titik kecil di antaranya (tanpa garis tick), sewarna latar.
    Canvas(modifier) {
        val w = size.width; val phX = w / 2; val ppsPx = ed.pps * density; val t = ed.tc; val fps = ed.project.fps.coerceAtLeast(1); val fr = 1.0 / fps
        // (langkah mayor, jumlah subdivisi) -> semua titik selalu jatuh tepat di batas frame
        val steps = listOf(1 * fr to 1, 2 * fr to 2, 5 * fr to 5, 10 * fr to 5, 15 * fr to 3, 30 * fr to 6, 1.0 to 5, 2.0 to 4, 5.0 to 5, 10.0 to 5, 15.0 to 3, 30.0 to 6, 60.0 to 6, 120.0 to 4, 300.0 to 5)
        val (step, n) = steps.firstOrNull { it.first * ed.pps >= 110 } ?: steps.last(); val minor = step / n
        val subSec = step < 1.0 - 1e-6
        val t0 = t - phX / ppsPx; val t1 = t + (w - phX) / ppsPx
        var i = ceil(max(0.0, t0) / minor - 1e-6).toInt()
        val cy = size.height / 2f; val dr = 1.4.dp.toPx()
        while (i * minor <= t1) {
            val tt = i * minor; val x = (phX + (tt - t) * ppsPx).roundToInt().toFloat()
            if (i % n == 0) {
                val r = tm.measure(fmtClock(tt, fps, subSec), style)
                drawTextSafe(tm, fmtClock(tt, fps, subSec), Offset(x - r.size.width / 2f, cy - r.size.height / 2f), style)
            } else drawCircle(dotC, dr, Offset(x, cy))
            i++
        }
        // penanda: x = (waktu global marker - waktu global playhead); selisih container-global saling meniadakan
        val lockM = ed.snapMark; val tg = ed.t; val mks = ed.project.markers
        val gr = groups.get(mks, ed.pps)
        for (gi in 0 until gr.n) {
            val a = gr.starts[gi]; val b = gr.end(gi, mks.size)
            val gMid = (mks[a] + mks[b - 1]) / 2
            val x = phX + ((gMid - tg) * ppsPx).toFloat()
            if (x < -24.dp.toPx() || x > w + 24.dp.toPx()) continue
            val near = 1f - sstep(0f, 44.dp.toPx(), abs(x - phX))
            val lk = lockM != null && lockM >= mks[a] && lockM <= mks[b - 1]
            if (b - a == 1) drawMarkerGlyph(x, size.height, near, lk, mkC, mkLock)
            else drawMarkerCluster(x, size.height, b - a, near, lk, mkC, mkLock, mkOn, tm, mkStyle)
        }
    }
}

/** Pita transisi di dalam kotak klip: pekat di titik sambung, memudar ke ujung, bergaris miring, ditutup "kait" di ujung jendela transisi. */
private fun DrawScope.drawTransBand(x0: Float, x1: Float, joinLeft: Boolean, tint: Color, on: Color) {
    val h = size.height
    clipRect(x0, 0f, x1, h) {
        val a = Offset(if (joinLeft) x0 else x1, 0f); val b = Offset(if (joinLeft) x1 else x0, 0f)
        drawRect(Brush.linearGradient(listOf(tint.copy(alpha = .70f), tint.copy(alpha = .16f)), start = a, end = b))
        val gap = 9.dp.toPx(); val sw = 2.dp.toPx(); var x = x0 - h
        while (x < x1) { drawLine(on.copy(alpha = .20f), Offset(x, h), Offset(x + h, 0f), sw); x += gap }
        val capW = 3.dp.toPx(); val capX = if (joinLeft) x1 - capW - 1.dp.toPx() else x0 + 1.dp.toPx()
        drawRoundRect(tint, Offset(capX, h * .18f), Size(capW, h * .64f), CornerRadius(capW / 2))
    }
}

@Composable
fun ClipView(ed: EditorState, c: Clip, selected: Boolean, bad: Boolean, inD: Double = 0.0, outD: Double = 0.0, member: Boolean = false) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val bg = when (c.type) { "text" -> cs.tertiaryContainer; "shape" -> cs.secondaryContainer; GROUP -> cs.outlineVariant; else -> if (c.isAudioOnly) cs.secondaryContainer else cs.primaryContainer }
    val dn = LocalDensity.current.density
    val leftPx = (c.start * ed.pps * dn).roundToInt(); val fullPx = ((c.start + c.dur) * ed.pps * dn).roundToInt() - leftPx
    // Klip selalu memanjang linear sesuai zoom. Kalau lebarnya melewati batas layout Compose, hanya jendela di sekitar layar yang dibuat.
    val CHK = 50_000; val huge = fullPx > 200_000
    val win by remember(fullPx, leftPx, dn) { derivedStateOf { if (!huge) 0 else Math.floor((ed.tc * ed.pps * dn - ed.tlWpx / 2.0 - leftPx) / CHK).toInt().coerceIn(0, fullPx / CHK) } }
    val winOff = if (!huge) 0 else max(0, (win - 1) * CHK)
    val wPx = (if (!huge) fullPx else min(fullPx, (win + 2) * CHK) - winOff).coerceAtLeast(2)
    val w = (wPx / dn).dp

    // ---- status interaksi (derivedStateOf: hanya recompose saat nilainya berubah, bukan tiap gerakan jari) ----
    val dragging by remember(c.id) { derivedStateOf { ed.drag?.id == c.id } }
    val trimmingMe by remember(c.id) { derivedStateOf { ed.trimming == c.id } }
    val kdMine by remember(c.id) { derivedStateOf { ed.kd?.id == c.id } }

    // ---- gerak: semuanya pegas, tidak ada yang patah ----
    // mode multiselect: klip terpilih = cincin tebal + tint + badge centang; yang belum = diredupkan + lingkaran kosong (jelas bahwa ketukan memilih / membatalkan)
    val multiOn = ed.multiActive
    val multiPicked = multiOn && (selected || member)
    // Outline: tebalnya TIDAK pernah di bawah tebal aslinya (dulu pegas tebal mantul lewat 0 -> muncul garis rambut di sisi atas / bawah).
    // Kenyalnya pindah ke: tebal yang hanya "menggemuk" saat memantul + badan klip yang membal (jelly).
    val ringOn = selected || multiPicked || member
    val ringLook = remember { arrayOfNulls<Pair<Dp, Color>>(1) }   // tebal & warna terakhir, dipakai selama memudar
    if (ringOn) ringLook[0] = (if (multiPicked) 4.dp else if (selected) 3.dp else 2.dp) to (if (selected) cs.primary else cs.tertiary)
    val ringT = remember { Animatable(if (ringOn) 1f else 0f) }
    val jelly = remember { Animatable(0f) }
    var ringWas by remember { mutableStateOf(ringOn) }
    LaunchedEffect(ringOn) {
        if (ringOn != ringWas) { ringWas = ringOn; launch { jelly.snapTo(if (ringOn) -.08f else .07f); jelly.animateTo(0f, spring(.34f, 460f)) } }
        if (ringOn) ringT.animateTo(1f, spring(.42f, 520f)) else ringT.animateTo(0f, tween(200))
    }
    // disorot dari preview: satu denyut kenyal
    val myReveal by remember(c.id) { derivedStateOf { if (ed.revealId == c.id) ed.revealTick else 0 } }
    LaunchedEffect(myReveal) { if (myReveal > 0) { jelly.animateTo(.14f, tween(150)); jelly.animateTo(0f, spring(.34f, 380f)) } }
    val dimA by animateFloatAsState(if (multiOn && !multiPicked) .55f else 1f, m.bounce(2), label = "mdim")
    val tintA by animateFloatAsState(if (multiPicked) .22f else 0f, m.bounce(2), label = "mtint")
    val badgeA by animateFloatAsState(if (multiOn) 1f else 0f, m.bounce(2), label = "mbadge")
    val hw by animateDpAsState(if (trimmingMe) 30.dp else if (selected) 22.dp else 0.dp, if (trimmingMe || selected) m.bounce<Dp>(1) else spring<Dp>(1f, 700f), label = "hw")
    val gripH by animateDpAsState(if (trimmingMe) 26.dp else 16.dp, m.bounce(1), label = "gh")
    val gripW by animateDpAsState(if (trimmingMe) 5.dp else 3.dp, m.bounce(1), label = "gw")
    val kdS by animateDpAsState(if (selected) 7.5.dp else 5.5.dp, m.bounce(1), label = "kd")
    // radius ikut "morph": diam 10, terpilih 8 (lebih tegas), diangkat 16 (membulat)
    val rad by animateDpAsState(if (dragging) 16.dp else if (selected) 8.dp else CLIP_R, m.bounce(1), label = "rad")
    val multiPop = remember { Animatable(1f) }
    LaunchedEffect(multiPicked) { if (multiPicked) { multiPop.snapTo(.94f); multiPop.animateTo(1f, spring(.32f, 480f)) } else multiPop.snapTo(1f) }
    val lift by animateFloatAsState(if (dragging) 1f else 0f, m.bounce(2), label = "lift")
    val kLift by animateFloatAsState(if (kdMine) 1f else 0f, m.bounce(2), label = "klift")
    val tInA by animateFloatAsState(inD.toFloat() / 2f, m.bounce(1), label = "tin")
    val tOutA by animateFloatAsState(outD.toFloat() / 2f, m.bounce(1), label = "tout")
    // belahan kanan hasil potong tidak "muncul" (pop): ia lahir dari klip yang sama lewat morph putus di bawah
    val pop = remember { Animatable(if (ed.splitFx?.b == c.id) 1f else .88f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, m.bounce<Float>(2)) }
    // ---- morph putus saat dipotong: sudut di titik potong 0 (masih menyatu) -> membulat seperti ujung kapsul sambil merenggang -> mengendap rapat ----
    val fx = ed.splitFx
    val fxSide = if (fx == null) 0 else if (fx.a == c.id) 1 else if (fx.b == c.id) 2 else 0
    val cutP = remember(if (fxSide != 0) fx else null) { Animatable(if (fxSide != 0) 0f else 1f) }
    LaunchedEffect(cutP) {
        if (cutP.value < 1f) { cutP.animateTo(1f, tween(560, easing = CubicBezierEasing(.25f, 0f, 0f, 1f))); if (ed.splitFx === fx) ed.splitFx = null }
    }
    val cutSide = if (fxSide == 1 && winOff + wPx >= fullPx) 1 else if (fxSide == 2 && winOff == 0) 2 else 0
    val cp = if (cutSide == 0) 1f else cutP.value
    val clipShape: androidx.compose.ui.graphics.Shape = if (cp >= 1f) RoundedCornerShape(rad.coerceAtLeast(0.dp)) else CutShape(rad.coerceAtLeast(0.dp), cp, cutSide == 1)

    // meluncur ke posisi akhir setelah dilepas (lihat EditorState.dragEnd): klip tidak lompat, ia "mendarat"
    val ox = remember { Animatable(0f) }; val oy = remember { Animatable(0f) }
    var applied by remember { mutableStateOf<SettleUi?>(null) }
    LaunchedEffect(ed.settle) {
        val s = ed.settle
        if (s != null && s.id == c.id) {
            ox.snapTo(s.dx); oy.snapTo(s.dy); applied = s
            launch { ox.animateTo(0f, spring<Float>(.86f, 340f)) }
            oy.animateTo(0f, spring<Float>(.86f, 340f))
            if (ed.settle === s) ed.settle = null
        }
    }
    // miring sesuai arah geser saat diangkat, lalu goyang kembali tegak saat dilepas
    val tilt = remember { Animatable(0f) }; var wasDragging by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) {
        if (dragging) wasDragging = true
        else if (wasDragging) { wasDragging = false; tilt.snapTo((ed.dragVel * .13f).coerceIn(-3f, 3f)); ed.dragVel = 0f; tilt.animateTo(0f, spring<Float>(.7f, 320f)) }
    }
    val kfs = remember(c.kf, c.dur) { kfTimesVisible(c).toDoubleArray().also { it.sort() } }
    // ---- hemat gambar saat play / scrub: isi klip digeser oleh wadahnya, jadi TIDAK perlu digambar ulang tiap frame ----
    // viewQ = tepi kiri layar di koordinat klip, dibulatkan per 256 px (klip di luar layar nilainya tetap = tidak digambar ulang sama sekali)
    val viewQ by remember(leftPx, wPx, winOff, dn) { derivedStateOf {
        val l = ed.tc * ed.pps * dn - ed.tlWpx / 2.0 - leftPx - winOff
        (Math.floor(l / VIEW_STEP) * VIEW_STEP).coerceIn(-(ed.tlWpx + 2.0 * VIEW_STEP), wPx + VIEW_STEP.toDouble()).toFloat()
    } }
    // playhead untuk gelombang: di luar klip nilainya tetap
    val wavePhx by remember(leftPx, wPx, winOff, dn) { derivedStateOf {
        (ed.tc * ed.pps * dn - leftPx - winOff).toFloat().coerceIn(-30f * dn, wPx + 30f * dn)
    } }
    // playhead untuk titik keyframe: hanya berubah bila ada titik di dekatnya
    val kfPhx by remember(kfs, leftPx, winOff, dn, c.start) { derivedStateOf {
        val k = ed.pps * dn; val p = (ed.tc * k - leftPx - winOff).toFloat()
        val i = nearestIdx(kfs, (p + leftPx + winOff).toDouble() / k - c.start)
        if (i >= 0 && abs(((c.start + kfs[i]) * k - leftPx - winOff).toFloat() - p) < 22f * dn) p else -1e9f
    } }
    Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(winOff, 0) }.width(w).rowH().graphicsLayer {
        val dg = ed.drag; val s = ed.settle; val mine = dg != null && dg.id == c.id
        var tx = 0f; var ty = 0f
        if (mine) { tx = dg!!.ox; ty = dg.oy }
        else if (s != null && s.id == c.id) { if (applied === s) { tx = ox.value; ty = oy.value } else { tx = s.dx; ty = s.dy } }
        translationX = tx; translationY = ty
        // Pembesaran & miring dibatasi dalam dp, bukan persen: klip panjang tidak ikut "memanjang" atau mengayun jauh.
        scaleX = (1f + min(.06f, 8.dp.toPx() / max(1f, size.width)) * lift) * pop.value * multiPop.value
        scaleY = (1f + .06f * lift) * pop.value * multiPop.value * (1f + jelly.value)
        val damp = min(1f, 120.dp.toPx() / max(1f, size.width))
        rotationZ = (if (mine) (ed.dragVel * .13f).coerceIn(-3f, 3f) else tilt.value) * damp
        // tanpa bayangan saat diangkat (cukup membesar sedikit + miring)
        shadowElevation = 0f
        this.shape = clipShape; clip = false
        alpha = ((pop.value - .88f) / .06f).coerceIn(0f, 1f) * (if (c.hidden) .42f else 1f) * dimA
    }.clip(clipShape).background(bg)) {
        val mr = c.m
        if (mr != null && mr.kind == "sample") Box(Modifier.fillMaxSize().background(Color(oklch(.8, .09, mr.hue.toDouble()))))
        else if (mr != null && mr.thumb != null) {
            val painter = rememberAsyncImagePainter(File(mr.thumb))
            Canvas(Modifier.fillMaxSize()) {
                val ih = size.height; val isz = painter.intrinsicSize
                val tw = (if (isz.isSpecified && isz.height > 0f) ih * isz.width / isz.height else ih).coerceAtLeast(8f)
                // hanya gambar petak yang terlihat di layar (kunci supaya zoom-in tetap ringan)
                val viewL = viewQ; val viewR = viewL + ed.tlWpx + VIEW_STEP
                var i = max(0, (viewL / tw).toInt() - 1); val last = min(((size.width / tw).toInt() + 1), (viewR / tw).toInt() + 1)
                while (i <= last) { translate(i * tw, 0f) { with(painter) { draw(Size(tw, ih)) } }; i++ }
            }
        }
        // video: frame demi frame (tile = frame asli di waktu sumbernya; ikut zoom). Thumbnail tunggal di atas jadi alas selama frame belum siap.
        if (mr != null && mr.kind == "video" && mr.path != null) Canvas(Modifier.fillMaxSize()) {
            val viewL = viewQ; val viewR = viewL + ed.tlWpx + VIEW_STEP
            ed.playing   // dibaca supaya digambar ulang sesudah jeda (tile yang belum ada baru diminta saat itu)
            drawFilmStrip(c.id, mr, c.inn, if (c.tmOn) clipAvgSpeed(c) else c.speed, -winOff.toFloat(), size.height, ed.pps * dn, 0f, size.width, viewL.toFloat(), viewR.toFloat(),
                if (c.tmOn) ({ t0: Double -> clipSrcAt(c, t0.coerceIn(0.0, c.dur)) }) else null)
        }
        // klip audio: gelombang M3 Expressive (bar kapsul, hening = garis bergelombang, mengembung dekat playhead). Tinggi bar = gain nyata (volume + keyframe + fade + mute).
        val wavePath = if (c.isAudioOnly) mr?.path else null
        if (wavePath != null) {
            val pk = rememberPeaks(wavePath)
            val wIdle = cs.onSecondaryContainer.copy(alpha = .5f); val wPlayed = cs.onSecondaryContainer.copy(alpha = .92f); val wAccent = cs.primary
            Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                val k = ed.pps * dn; val phx = wavePhx
                val viewL = viewQ; val viewR = viewL + ed.tlWpx + VIEW_STEP
                val top = size.height * .25f; val hh = size.height * .69f
                if (pk != null) drawWaveform(pk, c, k, -winOff.toFloat(), top, hh, viewL, viewR, phx, wIdle, wPlayed, wAccent, live = true)
                else drawWaveSkeleton(c, k, -winOff.toFloat(), top, hh, viewL, viewR, wIdle)
            }
        }
        if (bad) Box(Modifier.fillMaxSize().background(cs.errorContainer.copy(alpha = .75f)))

        // ---- kapsul group: mini-bar anak di dalam kapsul (baris relatif, posisi relatif ke jendela group) ----
        if (c.type == GROUP) {
            val barC = cs.onSurface
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(.1f, .5f, TlMetrics.compact) }) {
                val k = ed.pps * dn; val nR = c.children.size.coerceAtMost(4)
                val step = min(8.dp.toPx(), (size.height - 29.dp.toPx()).coerceAtLeast(0f) / max(1, nR)); val bh = step * .62f
                val y0 = size.height - 3.dp.toPx() - nR * step + (step - bh)
                if (bh >= 1f) for (ri in 0 until nR) for (ch in c.children[ri].clips) {
                    val bx0 = ((ch.start - c.inn) * k).toFloat() - winOff; val bx1 = bx0 + (ch.dur * k).toFloat()
                    val a = max(0f, bx0); val b = min(size.width, bx1); if (b - a < 1f) continue
                    drawRoundRect(barC.copy(alpha = .38f), Offset(a, y0 + ri * step), Size(b - a, bh), CornerRadius(bh / 2))
                }
            }
        }

        // ---- indikator transisi: dari mana sampai mana efeknya berlaku (pita di awal klip ini + pita di akhir klip sebelumnya) ----
        if (tInA > .004f || tOutA > .004f) {
            val tTint = cs.tertiary; val tOn = cs.onTertiary
            Canvas(Modifier.fillMaxSize()) {
                val pp = ed.pps * dn
                val bl = (tInA * pp).coerceIn(0f, fullPx / 2f); val br = (tOutA * pp).coerceIn(0f, fullPx / 2f)
                if (bl > 1f && winOff == 0) drawTransBand(0f, bl, true, tTint, tOn)
                if (br > 1f && winOff + wPx >= fullPx) drawTransBand(size.width - br, size.width, false, tTint, tOn)
            }
        }

        val icon = when (c.type) { "text" -> Sym.Title; "shape" -> Sym.Category; GROUP -> Sym.Layers; else -> if (mr?.kind == "image") Sym.Image else if (c.isAudioOnly) AIcons.Wave else Sym.Movie }
        val label0 = when (c.type) { "text" -> c.tx!!.text.replace("\n", " ").ifBlank { "Text" }; "shape" -> SHAPES[c.sh!!.shape]?.name ?: "Shape"; GROUP -> c.name + " · " + c.leafCount(); else -> c.name + timeTag(c) + (if (c.speed != 1.0 && !c.hasRamp) " · ${c.speed}x" else "") + (if (c.hasSound && c.au.pit != 0.0) " · ${fmtSt(c.au.pit)}" else "") }
        // saat di-trim label hanya menampilkan durasi (waktu tepinya ada di kapsul ruler, lihat TrimGuide)
        val label = if (trimmingMe) fmtKfTime(c.dur) else label0
        // label klip: DIAM di awal klip (tidak ikut playhead). Teks / shape: ikon + nama langsung di badan klip; lainnya: pil kecil di atas thumbnail / gelombang.
        if (winOff == 0 && (w >= 60.dp || trimmingMe)) ClipLabel(c, bad, if (bad) "Missing · $label" else label, icon, wPx, { hw })

        // ---- pill "Open" pada group terpilih: tombol sekaligus petunjuk (muncul dengan pegas). Hit-test-nya ada di EditorState.hit ----
        val openA by animateFloatAsState(if (selected && c.type == GROUP) 1f else 0f, m.bounce(2), label = "open")
        if (c.type == GROUP && openA > .01f && wPx > 120 * dn) Box(Modifier.layout { mea, _ ->
                val pl = mea.measure(androidx.compose.ui.unit.Constraints.fixed((60 * dn).roundToInt(), (26 * dn).roundToInt()))
                val viewR = (ed.tc * ed.pps * dn + ed.tlWpx / 2.0 - leftPx - winOff).toFloat()
                val px = (min(wPx.toFloat(), viewR) - 8 * dn - pl.width).roundToInt().coerceAtLeast(0)
                layout(pl.width, pl.height) { pl.place(px, ((CH.toPx() - pl.height) / 2f).roundToInt().coerceAtLeast(0)) }
            }.graphicsLayer { scaleX = openA; scaleY = openA }.clip(RoundedCornerShape(13.dp)).background(cs.primary), Alignment.Center) {
            Text("Open", color = cs.onPrimary, fontSize = 12.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
        }

        // ---- titik keyframe: permata yang morph jadi cookie saat playhead lewat, terangkat + berhalo saat di-drag ----
        val kc = if (selected) cs.tertiary else cs.primary; val kRing = cs.surface; val kCore = cs.surface
        // lapisan DIAM: tidak membaca playhead, jadi saat play hanya digambar ulang ketika bergeser satu petak. Titik = bitmap cache.
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(.3f, .8f, TlMetrics.compact) }) {
            val ks = (size.height / 52.dp.toPx()).coerceIn(.6f, 1.2f)
            val r = kdS.toPx() * ks; val cy = size.height - 13.dp.toPx() * ks; val u = ed.kd
            val visL = max(-30f, viewQ - 30f); val visR = min(size.width + 30f, viewQ + ed.tlWpx + VIEW_STEP + 30f)
            val k = ed.pps * dn
            fun xOf(kt: Double) = ((c.start + kt) * k - leftPx - winOff).toFloat()
            var i0 = 0; while (i0 < kfs.size && kfs[i0] < 0) i0++
            var i1 = kfs.size - 1; while (i1 >= 0 && kfs[i1] > c.dur) i1--
            if (i1 < i0) return@Canvas
            // garis penghubung antar-key: satu garis dari key pertama ke terakhir
            val a = max(visL, xOf(kfs[i0])); val b = min(visR, xOf(kfs[i1]))
            if (b > a) drawLine(kc.copy(alpha = .45f), Offset(a, cy), Offset(b, cy), 2.5.dp.toPx(), StrokeCap.Round)
            // key yang rapat saling menutupi: cukup satu per [gap] px (yang dipilih / digeser selalu digambar)
            val gap = r * .9f; var lastX = -1e9f
            for (i in i0..i1) {
                val kt = kfs[i]; val x = xOf(kt); if (x < visL || x > visR) continue
                val isDrag = u != null && u.id == c.id && u.ts.any { abs(it + u.delta - kt) < .0015 }
                // mode Keys: titik terpilih = cookie penuh, terangkat dengan halo, warna tertiary (bahasa yang sama dengan titik yang sedang digeser)
                val picked = !isDrag && ed.isKeyPicked(c.id, kt)
                if (isDrag || picked) drawKfMarker(Offset(x, cy), r, 1f, if (isDrag) kLift else .6f, cs.tertiary, kRing, kCore)
                else if (x - lastX >= gap) drawKfGem(Offset(x, cy), r, kc, kRing) else continue
                lastX = x
            }
        }
        // lapisan PLAYHEAD: hanya SATU titik (yang terdekat) yang morph
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(.3f, .8f, TlMetrics.compact) }) {
            val phx = kfPhx; if (phx <= -1e8f) return@Canvas
            val ks = (size.height / 52.dp.toPx()).coerceIn(.6f, 1.2f)
            val k = ed.pps * dn
            val i = nearestIdx(kfs, (phx + leftPx + winOff).toDouble() / k - c.start); if (i < 0) return@Canvas
            val kt = kfs[i]; if (kt < 0 || kt > c.dur) return@Canvas
            val u = ed.kd
            if ((u != null && u.id == c.id && u.ts.any { abs(it + u.delta - kt) < .0015 }) || ed.isKeyPicked(c.id, kt)) return@Canvas
            val x = ((c.start + kt) * k - leftPx - winOff).toFloat()
            drawKfMarker(Offset(x, size.height - 13.dp.toPx() * ks), kdS.toPx() * ks, if (abs(ed.tc - c.start - kt) < KfTol.eps) 1f else 0f, 0f, kc, kRing, kCore)
        }
        if (hw > 0.5.dp) {
            val gripC = cs.primary; val gripOn = cs.onPrimary   // warna tetap saat ditarik; yang beranimasi hanya lebar dan garis pegangan
            if (winOff == 0) Box(Modifier.align(Alignment.CenterStart).width(hw).fillMaxHeight().clip(RoundedCornerShape(rad, 0.dp, 0.dp, rad)).background(gripC), Alignment.Center) { Box(Modifier.size(gripW, gripH).clip(RoundedCornerShape(3.dp)).background(gripOn)) }
            if (winOff + wPx >= fullPx) Box(Modifier.align(Alignment.CenterEnd).width(hw).fillMaxHeight().clip(RoundedCornerShape(0.dp, rad, rad, 0.dp)).background(gripC), Alignment.Center) { Box(Modifier.size(gripW, gripH).clip(RoundedCornerShape(3.dp)).background(gripOn)) }
        }
        if (tintA > .004f) Box(Modifier.fillMaxSize().background(cs.tertiary.copy(alpha = tintA)))
        // badge pilihan: menempel di tepi kanan bagian klip yang terlihat (tidak hilang di klip panjang); centang = terpilih, lingkaran kosong = belum
        if (badgeA > .01f && wPx > 40 * dn) Box(Modifier.layout { mea, _ ->
                val pl = mea.measure(androidx.compose.ui.unit.Constraints.fixed((24 * dn).roundToInt(), (24 * dn).roundToInt()))
                val viewR = (ed.tc * ed.pps * dn + ed.tlWpx / 2.0 - leftPx - winOff).toFloat()
                val px = (min(wPx.toFloat(), viewR) - 6 * dn - pl.width).roundToInt().coerceAtLeast(0)
                layout(pl.width, pl.height) { pl.place(px, min((6 * dn).roundToInt(), ((CH.toPx() - pl.height) / 2f).roundToInt()).coerceAtLeast(0)) }
            }.graphicsLayer { scaleX = badgeA; scaleY = badgeA }.clip(CircleShape)
            .then(if (multiPicked) Modifier.background(cs.tertiary) else Modifier.background(cs.surface.copy(alpha = .6f)).border(2.dp, cs.onSurface.copy(alpha = .75f), CircleShape)), Alignment.Center) {
            if (multiPicked) Ic(Sym.Check, tint = cs.onTertiary, size = 16.dp)
        }
        val look = ringLook[0]
        if (look != null) Box(Modifier.fillMaxSize().drawBehind {
            val q = ringT.value; if (q <= .01f) return@drawBehind
            val swell = if (ringOn) .5f * abs(q - 1f) else .45f * sin(PI.toFloat() * (1f - q.coerceIn(0f, 1f)))
            // garis digambar dua kali tebal tepat di tepi; separuh luarnya terpotong clip klip, jadi yang terlihat = w
            drawOutline(clipShape.createOutline(size, layoutDirection, this), look.second.copy(alpha = (q * 1.5f).coerceIn(0f, 1f)), style = Stroke(look.first.toPx() * (1f + swell) * 2f))
        })
    }
}

/**
 * Label klip yang diam di awal klip. [inset] = lebar gagang trim saat ini (label bergeser ke kanan mengikuti gagang yang tumbuh, tidak tertimpa).
 * Teks / shape: tanpa pil. Cakram ikon tonal + nama berwarna wadah klip, jadi nama terbaca tanpa badge.
 * Media / audio / group: pil penuh (kapsul) berisi cakram ikon + nama, supaya terbaca di atas thumbnail dan gelombang.
 */
@Composable
private fun ClipLabel(c: Clip, bad: Boolean, text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, wPx: Int, inset: () -> Dp) {
    val cs = MaterialTheme.colorScheme
    val direct = c.type == "text" || c.type == "shape"
    val disc = if (bad) cs.error else when (c.type) { "text" -> cs.tertiary; "shape" -> cs.secondary; else -> cs.primary }
    val onDisc = if (bad) cs.onError else when (c.type) { "text" -> cs.onTertiary; "shape" -> cs.onSecondary; else -> cs.onPrimary }
    val ink = if (!direct) cs.onSurface else if (c.type == "text") cs.onTertiaryContainer else cs.onSecondaryContainer
    val frame = if (direct) Modifier else Modifier.clip(CircleShape).background(cs.surfaceContainerHighest.copy(alpha = .94f))
    Row(Modifier.layout { mea, cs0 ->
            val x = inset().roundToPx() + 6.dp.roundToPx()
            val pl = mea.measure(cs0.copy(maxWidth = (wPx - x - 6.dp.roundToPx()).coerceAtLeast(0)))
            layout(pl.width, pl.height) { pl.place(x, 4.dp.roundToPx()) }
        }.graphicsLayer { val k = 1f - .2f * TlMetrics.compact; scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }
        .then(frame).height(20.dp).padding(start = 2.5.dp, end = if (direct) 2.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(15.dp).clip(CircleShape).background(disc), Alignment.Center) { Ic(if (bad) Sym.Warning else icon, tint = onDisc, size = 10.dp) }
        Text(text, Modifier.weight(1f, fill = false), color = ink, fontSize = 11.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
        if (c.locked) Ic(Sym.Lock, tint = ink, size = 12.dp)
        if (c.hidden) Ic(Sym.VisibilityOff, tint = ink, size = 12.dp)
        if (c.hasSound && c.au.mute) Ic(AIcons.VolOff, tint = ink, size = 12.dp)
    }
}

/**
 * Bentuk klip selama morph putus (setelah dipotong). [p] 0..1, [cutRight] = titik potong di sisi kanan (belahan kiri).
 * Sudut di sisi potong: 0 (menyatu) -> setengah tinggi (ujung kapsul, saat "putus") -> radius normal. Tepi potong tertarik masuk
 * beberapa dp lalu kembali rapat, jadi kedua belahan terlihat merenggang sesaat. Tanpa pantulan.
 */
private class CutShape(val r: Dp, val p: Float, val cutRight: Boolean) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Outline {
        val rp = with(density) { r.toPx() }; val half = size.height / 2f
        val rin = (half * sstep(0f, .45f, p) + (rp - half) * sstep(.4f, 1f, p)).coerceIn(0f, half)
        val gap = with(density) { 5.dp.toPx() } * sin(PI.toFloat() * p.coerceIn(0f, 1f)).coerceAtLeast(0f)
        val l = if (cutRight) 0f else gap; val rr = max(l + 1f, size.width - if (cutRight) gap else 0f)
        val ro = CornerRadius(rp); val ri = CornerRadius(rin)
        return androidx.compose.ui.graphics.Outline.Rounded(androidx.compose.ui.geometry.RoundRect(l, 0f, rr, size.height,
            topLeftCornerRadius = if (cutRight) ro else ri, topRightCornerRadius = if (cutRight) ri else ro,
            bottomRightCornerRadius = if (cutRight) ri else ro, bottomLeftCornerRadius = if (cutRight) ro else ri))
    }
}

/** lebar petak (px) untuk menggambar ulang isi klip saat timeline bergeser */
private const val VIEW_STEP = 256f

/** indeks nilai terdekat di array terurut; -1 bila kosong */
private fun nearestIdx(a: DoubleArray, t: Double): Int {
    if (a.isEmpty()) return -1
    var i = java.util.Arrays.binarySearch(a, t); if (i >= 0) return i
    i = -i - 1
    return when { i <= 0 -> 0; i >= a.size -> a.size - 1; t - a[i - 1] <= a[i] - t -> i - 1; else -> i }
}

private class CRef(val ti: Int, val ci: Int, val tr: Track, val c: Clip)

/** Tinggi klip dibaca di fase layout (bukan komposisi): pegangan preview mengubah [CH] tiap frame tanpa merekomposisi klip. */
private fun Modifier.rowH(): Modifier = this.layout { m, c ->
    val h = CH.roundToPx()
    val p = m.measure(c.copy(minHeight = h, maxHeight = h))
    layout(p.width, h) { p.place(0, 0) }
}

internal fun rowDragShift(from: Int, to: Int, ti: Int): Float = if (from < to && ti > from && ti <= to) -1f else if (from > to && ti >= to && ti < from) 1f else 0f

@Composable
private fun ClipSlot(ed: EditorState, r: CRef, selected: Boolean, selJoin: Boolean, member: Boolean) {
    val c = r.c; val ti = r.ti
    // celah pratinjau NewRow: baris di bawah titik sisip bergeser satu baris (pegas); klip yang sedang diseret tidak ikut bergeser
    val shift by remember(c.id, ti) { derivedStateOf { if (ed.drag?.id == c.id) 0f else ed.rowShift(ti) } }
    // drag baris lewat gagang: baris yang dipegang mengikuti jari (tanpa pegas), baris lain bergeser satu slot dengan pegas
    val rd = ed.rowDrag; val rhPx = with(LocalDensity.current) { RH.toPx() }
    val myRow = rd != null && rd.from == ti
    val rowT = ti + shift + (if (rd == null) 0f else if (myRow) rd.dy / rhPx else rowDragShift(rd.from, rd.to, ti))
    val xs = remember { Animatable(c.start.toFloat()) }; val rs = remember { Animatable(rowT) }
    val snapNow = ed.trimming != null || ed.settle?.id == c.id || myRow
    LaunchedEffect(c.start, rowT) {
        if (snapNow) { xs.snapTo(c.start.toFloat()); rs.snapTo(rowT) }
        else {
            launch { xs.animateTo(c.start.toFloat(), spring<Float>(.82f, 420f)) }
            rs.animateTo(rowT, spring<Float>(.82f, 420f))
        }
    }
    val raisedD by remember(c.id) { derivedStateOf { ed.drag?.id == c.id || ed.settle?.id == c.id } }; val raised = raisedD || myRow
    val prev = r.tr.clips.getOrNull(r.ci - 1); val next = r.tr.clips.getOrNull(r.ci + 1)
    val ct = c.trans; val nt = next?.trans
    val inD = if (prev != null && ct != null && ct.type != "none" && adj(prev, c)) ct.dur else 0.0
    val outD = if (next != null && nt != null && nt.type != "none" && adj(c, next)) nt.dur else 0.0
    val rowLift by animateFloatAsState(if (myRow) 1f else 0f, spring(.55f, 520f), label = "rlift")
    // Posisi tampil. Saat snap (drop, trim, drag baris) pakai TARGET langsung di frame yang sama. Dulu xs / rs baru di-snap oleh LaunchedEffect SETELAH frame pertama,
    // jadi satu frame klip tergambar di baris LAMA (rs belum berpindah) ditambah offset settle yang dihitung untuk baris baru: kedip "ghost" di baris sebelumnya.
    val xNow: () -> Float = { if (snapNow) c.start.toFloat() else xs.value }
    val rNow: () -> Float = { if (snapNow) rowT else rs.value }
    Box(Modifier.zIndex(if (raised || rowLift > .02f) 1f else 0f).offset { IntOffset((xNow() * ed.pps * density).roundToInt(), ((RT.value + rNow() * RH.value) * density - ed.sy).roundToInt()) }
        .graphicsLayer { scaleY = 1f + .12f * rowLift }) {
        ClipView(ed, c, selected, c.id in ed.missing, inD, outD, member)
    }
    if (prev != null && adj(prev, c)) JoinChip(ed, c, selJoin, xNow, rNow)
    // -1 = klip yang digeser akan menempel di tepi kiri klip ini, 1 = di tepi kanan
    val joinSide by remember(c.id, c.start, c.dur, ti) { derivedStateOf {
        val d = ed.drag; val s = d?.slot as? Free
        if (d == null || s == null || s.ti != ti || d.id == c.id) 0 else {
            val dur = ed.clipOf(d.id)?.dur ?: 0.0
            if (abs(s.start + dur - c.start) < .002) -1 else if (abs(c.start + c.dur - s.start) < .002) 1 else 0
        }
    } }
    if (joinSide != 0) JoinHint(ed, if (joinSide < 0) c.start else c.start + c.dur, rNow)
}

/** Sambungan akan terjadi: dua kurung merapat berulang di garis temu, dengan inti yang menyala. */
@Composable
private fun JoinHint(ed: EditorState, at: Double, row: () -> Float) {
    val cs = MaterialTheme.colorScheme
    val p by androidx.compose.animation.core.rememberInfiniteTransition(label = "join").animateFloat(
        0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(620)), label = "p")
    val grow = remember { Animatable(.3f) }
    LaunchedEffect(at) { grow.snapTo(.3f); grow.animateTo(1f, spring(.45f, 600f)) }
    androidx.compose.foundation.Canvas(Modifier.zIndex(3f).offset { IntOffset((at * ed.pps * density - 24.dp.toPx()).roundToInt(), ((RT.value + row() * RH.value) * density - ed.sy).roundToInt()) }
        .size(48.dp, CH).graphicsLayer { scaleY = grow.value }) {
        val mid = size.width / 2f; val h = size.height; val gap = 16.dp.toPx() * (1f - p) + 3.dp.toPx()
        val cap = androidx.compose.ui.graphics.StrokeCap.Round; val w = 3.dp.toPx()
        drawLine(cs.tertiary.copy(alpha = .35f * (.4f + .6f * p)), Offset(mid, 0f), Offset(mid, h), 12.dp.toPx(), cap)
        drawLine(cs.tertiary, Offset(mid, 2.dp.toPx()), Offset(mid, h - 2.dp.toPx()), w, cap)
        for (dir in intArrayOf(-1, 1)) {
            val x = mid + dir * gap
            drawLine(cs.onSurface.copy(alpha = p), Offset(x + dir * 5.dp.toPx(), h * .3f), Offset(x, h * .5f), w, cap)
            drawLine(cs.onSurface.copy(alpha = p), Offset(x, h * .5f), Offset(x + dir * 5.dp.toPx(), h * .7f), w, cap)
        }
    }
}

/** Warna bingkai timeline: sengaja beberapa tingkat dari latar halaman; jalurnya "cekung" memakai warna surface. */
private fun androidx.compose.material3.ColorScheme.timelinePanel(inGroup: Boolean) = androidx.compose.ui.graphics.lerp(if (inGroup) surfaceContainerHighest else surfaceContainerHigh, surface, .08f)

/** Satu jalur. `f` 0..1: jalur yang baru muncul / sedang menutup mengecil-membesar dengan pegas (skala vertikal, tanpa fade). */
@Composable
private fun Lane(ed: EditorState, ti: Int, hot: Boolean, wDp: Dp, f: Float) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val a by animateFloatAsState(if (hot) 1f else 0f, m.bounce(1), label = "lane")
    val col = androidx.compose.ui.graphics.lerp(cs.tertiaryContainer.copy(alpha = 0f), cs.tertiaryContainer.copy(alpha = .75f), a.coerceIn(0f, 1f))   // jalur tak terlihat kecuali jadi tujuan drop
    Box(Modifier.offset { IntOffset(8.dp.roundToPx(), ((RT.value + ti * RH.value) * density - ed.sy).roundToInt()) }
        .size((wDp - 16.dp).coerceAtLeast(0.dp), CH).graphicsLayer { scaleY = f.coerceIn(0f, 1f) }.clip(RoundedCornerShape(CLIP_R)).background(col))
}

/**
 * Semua jalur. Jumlah jalur beranimasi (pegas): baris baru tumbuh, baris kosong menutup tanpa meloncat.
 * Jalur seragam, jadi yang tumbuh / menutup selalu yang paling bawah sementara klip bergeser ke posisinya masing-masing.
 */
@Composable
private fun Lanes(ed: EditorState, hotTi: Int, wDp: Dp, gap: Boolean) {
    val m = LocalMotion.current
    val target = ed.rows.size + if (gap) 1 else 0
    val count by animateFloatAsState(target.toFloat(), m.bounce(1), label = "lanes")
    val upto = ceil(max(count, target.toFloat()) - .001f).toInt()
    for (i in 0 until upto) key(i) { Lane(ed, i, hotTi == i, wDp, min(count, target.toFloat()) - i) }
}

/** Pratinjau drop: slot putus-putus (Free), dua slot (Swap: tujuan klip + posisi baru klip yang tertimpa), bar tebal di celah (NewRow). */
@Composable
private fun DropSlot(ed: EditorState, row: Float, start: Double, dur: Double, bar: Boolean, color: Color) {
    val m = LocalMotion.current; val d = LocalDensity.current.density
    val topDp = if (bar) RT.value + row * RH.value + CH.value / 2f - 3f else RT.value + row * RH.value
    val x by animateFloatAsState(start.toFloat(), spring(.8f, 700f), label = "sx")
    val y by animateFloatAsState(topDp, spring(.75f, 600f), label = "sy")
    val hA by animateDpAsState(if (bar) 6.dp else CH, m.bounce(1), label = "sh")
    Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset((x * ed.pps * density).roundToInt(), (y * density - ed.sy).roundToInt()) }
        .width((dur * ed.pps).coerceAtMost(240_000.0 / d).dp).height(hA)
        .drawBehind {
            if (bar) drawRoundRect(color, cornerRadius = CornerRadius(3.dp.toPx()))
            else {
                drawRoundRect(color.copy(alpha = .16f), cornerRadius = CornerRadius(CLIP_R.toPx()))
                drawRoundRect(color, cornerRadius = CornerRadius(CLIP_R.toPx()), style = Stroke(2.dp.toPx()))
            }
        })
}

@Composable
private fun DropPreview(ed: EditorState, dg: DragUi, slot: Drop, c: Clip, tertiary: Color, secondary: Color) {
    when (slot) {
        is Free -> DropSlot(ed, slot.ti.toFloat(), slot.start, c.dur, false, tertiary)
        is Swap -> {
            DropSlot(ed, slot.ti.toFloat(), slot.start, c.dur, false, tertiary)
            val src = ed.project.find(dg.id)?.ti ?: -1
            if (src >= 0) dropHits(ed.rows, c, slot.ti, slot.start).forEach { h -> key(h.id) { DropSlot(ed, src.toFloat(), h.start, h.dur, false, secondary) } }
        }
        is NewRow -> DropSlot(ed, slot.at.toFloat(), slot.start, c.dur, true, tertiary)
    }
}

private val RULER_H = 30.dp
/** lebar kepala baris (hamburger + mata) di ujung kiri timeline */
internal val GUT_W = 104.dp
/** warna wilayah klip, tanpa outline: mode gelap / AMOLED hanya satu tingkat di atas latar halaman, mode terang sedikit lebih abu */
private fun clipAreaBg(cs: androidx.compose.material3.ColorScheme): Color =
    if (cs.surface.luminance() < .5f) cs.surfaceContainer else androidx.compose.ui.graphics.lerp(cs.surfaceContainerHighest, cs.onSurface, .035f)

/**
 * Kepala baris di ujung kiri wilayah klip: gagang hamburger (dua garis; geser naik / turun = pindahkan baris) dan mata (sembunyikan / tampilkan baris).
 * Duduk di ruang kosong sebelum waktu 0, jadi ikut tergulir bersama timeline (tidak menempel / tidak menutupi klip).
 */
@Composable
private fun RowGutter(ed: EditorState) {
    val rows = ed.rows
    if (rows.isEmpty()) return
    Box(Modifier.offset { IntOffset((-(ed.tc * ed.pps * density)).roundToInt(), 0) }.padding(top = RULER_H).width(GUT_W).fillMaxHeight()) {
        rows.forEachIndexed { ti, tr -> key(tr.id) { GutterRow(ed, ti, tr) } }
    }
}

@Composable
private fun GutterRow(ed: EditorState, ti: Int, tr: Track) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val tiNow by rememberUpdatedState(ti)
    val isAudio = tr.clips.isNotEmpty() && tr.clips.all { it.isAudioOnly }
    val allHidden = if (isAudio) tr.clips.all { it.au.mute } else tr.clips.isNotEmpty() && tr.clips.all { it.hidden }
    val rd = ed.rowDrag; val rhPx = with(LocalDensity.current) { RH.toPx() }
    val dragging = rd != null && rd.from == ti
    val rowT = ti + (if (rd == null) 0f else if (dragging) rd.dy / rhPx else rowDragShift(rd.from, rd.to, ti))
    // baris yang dipegang menempel ke jari; baris lain & baris yang baru dilepas meluncur dengan pegas
    val rs = remember { Animatable(rowT) }
    LaunchedEffect(rowT, dragging) { if (dragging) rs.snapTo(rowT) else rs.animateTo(rowT, spring<Float>(.82f, 420f)) }
    val lift by animateFloatAsState(if (dragging) 1f else 0f, spring(.55f, 520f), label = "glift")
    val ink = cs.onSurfaceVariant
    Row(Modifier.zIndex(if (dragging || lift > .02f) 2f else 0f)
        .offset { IntOffset(0, ((RT.value - RULER_H.value + rs.value * RH.value) * density - ed.sy).roundToInt()) }
        .layout { mea, c -> val h = CH.roundToPx(); val p = mea.measure(androidx.compose.ui.unit.Constraints.fixed(c.maxWidth, h)); layout(c.maxWidth, h) { p.place(0, 0) } }
        .graphicsLayer { val k = 1f + .12f * lift; scaleY = k },   // sama dengan pelat baris (RowLift): satu kesatuan
        verticalAlignment = Alignment.CenterVertically) {
        // gagang: sentuh = baris langsung terangkat, geser vertikal = pindahkan baris (tanpa ambang geser, jadi terasa langsung)
        Box(Modifier.padding(start = 4.dp).width(56.dp).fillMaxHeight().pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false); down.consume()
                val from = tiNow; val n = ed.rows.size; val rh = RH.toPx()
                ed.rowDrag = EditorState.RowDrag(from, from, 0f); hap.tick()
                var dy = 0f
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) { ch.consume(); break }
                    val d = ch.positionChange().y; ch.consume()
                    if (d != 0f) {
                        dy = (dy + d).coerceIn(-from * rh, (n - 1 - from).coerceAtLeast(0) * rh)
                        val to = (from + (dy / rh).roundToInt()).coerceIn(0, (n - 1).coerceAtLeast(0))
                        if (to != (ed.rowDrag?.to ?: from)) hap.tick()
                        ed.rowDrag = EditorState.RowDrag(from, to, dy)
                    }
                }
                val r = ed.rowDrag; ed.rowDrag = null; if (r != null) ed.moveRow(r.from, r.to)
            }
        }, Alignment.Center) { Ic(Sym.DragHandle, tint = androidx.compose.ui.graphics.lerp(ink.copy(alpha = .75f), cs.onSurface, lift.coerceIn(0f, 1f)), size = 24.dp) }
        // mata: menekan = menciut pegas, ganti ikon = mekar pegas
        val eyeSrc = remember { MutableInteractionSource() }; val eyePr by eyeSrc.collectIsPressedAsState()
        val es by animateFloatAsState(if (eyePr) .78f else 1f, spring(.5f, 700f), label = "eye")
        Box(Modifier.size(48.dp).graphicsLayer { scaleX = es; scaleY = es }.clip(RoundedCornerShape(24.dp)).clickable(eyeSrc, null) { hap.click(); if (isAudio) ed.toggleRowMute(tiNow) else ed.toggleRowHidden(tiNow) }, Alignment.Center) {
            AnimatedContent(allHidden, transitionSpec = {
                androidx.compose.animation.scaleIn(spring(.5f, 520f), .3f) togetherWith androidx.compose.animation.scaleOut(tween(100), .3f)
            }, label = "eyeIc") { hid ->
                Ic(if (isAudio) (if (hid) AIcons.VolOff else AIcons.VolUp) else if (hid) Sym.VisibilityOff else Sym.Visibility, tint = if (hid) ink.copy(alpha = .45f) else ink.copy(alpha = .75f), size = 24.dp)
            }
        }
    }
}

/** Pelat baris yang terangkat saat gagang diseret: satu kesatuan dengan klip & kepala baris (latar baris ikut naik, sedikit lebih tinggi, berelevasi). */
@Composable
private fun RowLift(ed: EditorState, wDp: Dp) {
    val cs = MaterialTheme.colorScheme
    val rd = ed.rowDrag; val rhPx = with(LocalDensity.current) { RH.toPx() }
    val lift = remember { Animatable(0f) }; val pos = remember { Animatable(0f) }; val lastTo = remember { IntArray(1) }
    if (rd != null) lastTo[0] = rd.to
    LaunchedEffect(rd != null) { lift.animateTo(if (rd != null) 1f else 0f, spring(.55f, 520f)) }
    LaunchedEffect(rd?.from, rd?.dy) { if (rd != null) pos.snapTo(rd.from + rd.dy / rhPx) else pos.animateTo(lastTo[0].toFloat(), spring(.82f, 420f)) }
    val lv = lift.value
    if (lv > .005f || rd != null) {
        val plate = androidx.compose.ui.graphics.lerp(clipAreaBg(cs), cs.onSurface, .09f * lv.coerceIn(0f, 1f))
        Box(Modifier.offset { IntOffset(0, ((RT.value + pos.value * RH.value) * density - ed.sy).roundToInt()) }
            .size(wDp, CH)
            .graphicsLayer { val k = lv.coerceIn(0f, 1.25f); scaleY = 1f + .12f * k; shadowElevation = 10.dp.toPx() * k; shape = RoundedCornerShape(CLIP_R); clip = false }
            .background(plate, RoundedCornerShape(CLIP_R)))
    }
}

/** Waktu di dalam kepala playhead: hanya komposisi ini yang berulang tiap frame saat scrub. */
private class TipHold { var text = ""; var abs = 0.0; var row = 0 }

@Composable
fun Timeline(ed: EditorState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val d = LocalDensity.current.density
    val dragId by remember { derivedStateOf { ed.drag?.id } }
    LaunchedEffect(dragId) {
        if (dragId != null) {
            var last = androidx.compose.runtime.withFrameNanos { it }
            while (true) { val now = androidx.compose.runtime.withFrameNanos { it }; ed.dragAuto(min(.05f, (now - last) / 1e9f)); last = now }
        }
    }
    val trimOn by remember { derivedStateOf { ed.trimming != null } }
    LaunchedEffect(trimOn) { if (trimOn) while (true) { androidx.compose.runtime.withFrameNanos { it }; ed.trimAuto() } }
    val kdOn by remember { derivedStateOf { ed.kd != null } }
    LaunchedEffect(kdOn) { if (kdOn) while (true) { androidx.compose.runtime.withFrameNanos { it }; ed.kfAuto() } }
    val primary = cs.primary; val tertiary = cs.tertiary
    val playScale by animateFloatAsState(if (ed.playing) 1f else 0f, m.bounce(2), label = "pl")
    val scrubA by animateFloatAsState(if (ed.scrubbing) 1f else 0f, m.bounce(2), label = "scrub")
    val pop = remember { Animatable(0f) }
    LaunchedEffect(ed.markTick) { if (ed.markTick > 0) { pop.snapTo(1f); pop.animateTo(0f, spring<Float>(.45f, 300f)) } }
    val hotTi by remember { derivedStateOf { ed.rowDrag?.to ?: when (val sl = ed.drag?.slot) { is Free -> sl.ti; is Swap -> sl.ti; else -> -1 } } }
    val gapOpen by remember { derivedStateOf { ed.drag?.slot is NewRow } }
    val secondary = cs.secondary
    val hold = remember { TipHold() }
    val trimA = animateFloatAsState(if (ed.trimming != null) 1f else 0f, if (ed.trimming != null) m.bounce<Float>(2) else tween<Float>(160), label = "trimg")
    val kdv = ed.kd
    if (kdv != null) ed.project.find(kdv.id)?.let { f -> hold.text = fmtKfTime(kdv.ts.first() + kdv.delta); hold.abs = f.c.start + kdv.ts.first() + kdv.delta; hold.row = f.ti }
    val trimId = ed.trimming; val dgv = ed.drag
    // gelembung durasi saat trim hanya bila label klip tidak terbaca (klip terlalu sempit, atau awalnya di luar layar);
    // ditaruh di BAWAH baris karena ruler dipakai TrimGuide
    var trimTip = false
    if (trimId != null) ed.project.find(trimId)?.let { f -> trimTip = f.c.dur * ed.pps < 140 || (f.c.start - ed.tc) * ed.pps + ed.tlWpx / d / 2 < 0; hold.text = fmtKfTime(f.c.dur); hold.abs = if (ed.trimSide == 'l') f.c.start else f.c.start + f.c.dur; hold.row = f.ti }
    else if (dgv?.slot != null) {
        val sl = dgv.slot
        hold.text = fmtLabel(sl.start, ed.project.fps); hold.abs = sl.start; hold.row = when (sl) { is Free -> sl.ti; is Swap -> sl.ti; is NewRow -> sl.at }
    }
    SideEffect { ed.dens = d }
    // ukuran baris berubah (pegangan preview): baris yang sama tetap di atas (skala sy), dan gulir vertikal tidak pernah melewati ujung
    LaunchedEffect(ed) {
        var prev = RH.value
        snapshotFlow { RH.value }.collect { n -> if (prev > 0f && n > 0f) ed.sy = ed.sy * (n / prev); prev = n }
    }
    LaunchedEffect(ed, d) { snapshotFlow { ed.maxSyPx(d) }.collect { mx -> if (ed.sy > mx) ed.sy = mx } }
    // morph masuk/keluar group: SATU progres pegas (0 -> 1), dibuat ulang tiap animasi baru supaya tidak ada frame basi
    val sa = ed.scopeAnim
    val prog = remember(sa) { Animatable(0f) }
    LaunchedEffect(sa) { if (sa != null) { prog.animateTo(1f, spring<Float>(.78f, 175f, .0005f)); if (ed.scopeAnim === sa) ed.scopeAnim = null } }
    val tlBg by animateColorAsState(cs.surface, tween(380), label = "tlbg")   // sama dengan latar: ruler & klip tembus sampai tepi layar
    val sheetMorph = LocalSheetMorph.current
    Box(modifier.clipToBounds().onSizeChanged { ed.tlHpx = it.height; ed.tlWpx = it.width }.timelineInput(ed)) {
        // masuk group: level induk tetap tampak di luar jendela, lalu menyingkir (didorong menjauh) memberi ruang group yang tumbuh
        if (sa != null && sa.enter) ScopeGhost(ed, sa, prog, above = false)
        // SEMUA isi level ini (jalur, klip, hatch) satu wadah. Masuk group: isi TIDAK diskalakan (tidak ada peregangan); ia hanya dibuka oleh
        // jendela bertepi tumbuh (rect + radius) yang mekar dari kapsul group, lalu memudar masuk menggantikan blok-blok bayangan.
        // Keluar: level induk ditarik kembali dari sedikit lebih besar.
        Box(Modifier.fillMaxSize().graphicsLayer {
            val a = sa
            if (a != null) {
                val W = size.width; val H = size.height
                val f = (if (a.enter) prog.value else 1f - prog.value).coerceIn(0f, 1.05f)
                val cap = a.rect ?: androidx.compose.ui.geometry.Rect(W / 2f - 40f, H / 2f - 20f, W / 2f + 40f, H / 2f + 20f)
                if (a.enter) {
                    val fc = f.coerceIn(0f, 1f)
                    val l = blend(cap.left, 0f, f).coerceIn(0f, W); val t = blend(cap.top, 0f, f).coerceIn(0f, H)
                    val r = blend(cap.right, W, f).coerceIn(0f, W); val b = blend(cap.bottom, H, f).coerceIn(0f, H)
                    // radius kapsul -> 0: tepat saat jendela penuh sudutnya sudah tajam (tidak ada lompatan bulat -> kotak)
                    val rad = blend(CLIP_R.toPx(), 0f, fc)
                    shape = WindowShape(l, t, r, b, rad, rad, rad, rad); clip = true
                    alpha = sstep(.66f, .97f, fc)
                } else {
                    val pf = f.coerceIn(0f, 1f); val k = 1f + .05f * pf
                    scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(cap.center.x / W, cap.center.y / H)
                    alpha = 1f - sstep(.1f, .75f, pf)
                }
            }
        }) {
        // jalur (lane) tiap baris: struktur terbaca jelas, dan jalur tujuan menyala saat klip diseret ke atasnya
        val wDp = (ed.tlWpx / d).dp
        // wilayah klip (di bawah ruler) sedikit lebih kontras dari latar halaman; ruler tetap warna latar
        val gapC = cs.surface; val areaC = clipAreaBg(cs)
        Canvas(Modifier.padding(top = RULER_H).fillMaxSize()) {
            drawRect(areaC)
            // celah tipis warna latar di antara baris (tepat di tengah jarak antar klip), ikut gulir & ukuran baris
            val rh = RH.toPx(); val chp = CH.toPx(); val gh = 2.dp.toPx(); val y0 = RT.toPx() - RULER_H.toPx()
            for (i in 0 until ed.rows.size) {
                val y = y0 + i * rh + chp + (rh - chp) / 2f - ed.sy - gh / 2f
                drawRect(gapC, Offset(0f, y), Size(size.width, gh))
            }
        }
        Lanes(ed, hotTi, wDp, gapOpen)
        RowLift(ed, wDp)
        // di dalam group: jendela group (inn..inn+dur) bertepi tegas; area di luarnya berpola garis (tanpa fade)
        val scopeG = if (ed.scope.isNotEmpty()) ed.project.groupAt(ed.scope) else null
        if (scopeG != null) {
            val hatchC = cs.onSurface; val edgeC = cs.primary
            Canvas(Modifier.fillMaxSize()) {
                val ppsPx = ed.pps * density; val W = size.width; val H = size.height; val tcv = ed.tc
                val xIn = W / 2 + ((scopeG.inn - tcv) * ppsPx).toFloat(); val xOut = W / 2 + ((scopeG.inn + scopeG.dur - tcv) * ppsPx).toFloat()
                fun hatch(x0: Float, x1: Float) {
                    val a = max(0f, x0); val b = min(W, x1); if (b <= a) return
                    clipRect(a, 0f, b, H) {
                        drawRect(hatchC.copy(alpha = .07f)); val gap = 12.dp.toPx(); var x = a - H
                        while (x < b) { drawLine(hatchC.copy(alpha = .18f), Offset(x, H), Offset(x + H, 0f), 1.5.dp.toPx()); x += gap }
                    }
                }
                hatch(-1e6f, xIn); hatch(xOut, 1e6f)
                for (x in floatArrayOf(xIn, xOut)) if (x > -4f && x < W + 4f) drawLine(edgeC, Offset(x, 30.dp.toPx()), Offset(x, H), 2.dp.toPx())
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = size.width / 2f - (ed.tc * ed.pps * density).toFloat() }) {
            val p = ed.project; val sel = ed.sel
            // satu daftar datar + key(id): klip yang pindah baris tetap membawa state animasinya (tidak "lahir ulang")
            val refs = ArrayList<CRef>(); ed.rows.forEachIndexed { ti, tr -> tr.clips.forEachIndexed { ci, c -> refs.add(CRef(ti, ci, tr, c)) } }
            refs.forEach { r -> key(r.c.id) { ClipSlot(ed, r, sel is ClipSel && sel.id == r.c.id, sel is JoinSel && sel.id == r.c.id, !(sel is ClipSel && sel.id == r.c.id) && ed.isPicked(r.c.id)) } }
            // slot drop: meluncur pegas antar-baris/antar-posisi
            val dg = ed.drag
            val dc = if (dg?.slot != null) p.find(dg.id)?.c else null
            if (dg != null && dg.slot != null && dc != null) DropPreview(ed, dg, dg.slot, dc, tertiary, secondary)
            val sn = ed.snapLine
            if (sn != null) Box(Modifier.offset { IntOffset((sn * ed.pps * density).roundToInt() - 1.dp.roundToPx(), 0) }.width(2.dp).fillMaxHeight().clip(RoundedCornerShape(1.dp)).background(tertiary))
        }
        if (ed.rows.isEmpty()) Column(Modifier.align(Alignment.Center).padding(top = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Ic(Sym.AddCircle, tint = cs.onSurfaceVariant); Text("Tap Add to place your first layer", color = cs.onSurfaceVariant, fontWeight = FontWeight(650), fontSize = 14.sp)
        }
        }
        // keluar group: isi group menyusut ke dalam kapsulnya (kapsul = wadah yang sama, mengecil), level induk kembali di bawahnya
        if (sa != null && !sa.enter) ScopeGhost(ed, sa, prog, above = true)
        RowGutter(ed)
        val barA by animateFloatAsState(if (ed.yScrolling) 1f else 0f, if (ed.yScrolling) tween(100) else tween(420, 300), label = "ybar")
        Canvas(Modifier.fillMaxSize()) {
            if (barA <= .01f) return@Canvas
            val mx = ed.maxSyPx(density); if (mx <= 1f) return@Canvas
            val top = RULER_H.toPx() + 6.dp.toPx(); val track = size.height - top - 6.dp.toPx(); if (track <= 40.dp.toPx()) return@Canvas
            val th = (track * track / (track + mx)).coerceAtLeast(32.dp.toPx()).coerceAtMost(track)
            val y = top + (track - th) * (ed.sy / mx).coerceIn(0f, 1f)
            drawRoundRect(cs.onSurface.copy(alpha = .45f * barA), Offset(size.width - 7.dp.toPx(), y), Size(4.dp.toPx(), th), CornerRadius(2.dp.toPx()))
        }
        Ruler(ed, Modifier.fillMaxWidth().height(RULER_H).background(tlBg))
        val navData = remember(ed.project, ed.scope) { ed.navData() }
        NavPad(ed, navData, tlBg)
        // playhead: batang tipis + kapsul waktu yang SELALU tampil ("0:12 / 1:01"). Normal (diam, scrub, play) = abu-abu samar; tepat di penanda / melewati penanda = primary + mengembang sebentar.
        val beat = rememberBeat(ed)
        val tmHead = rememberTextMeasurer()
        val headStyle = remember { TextStyle(fontFamily = UiFont, fontSize = 12.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum") }
        val cBase = androidx.compose.ui.graphics.lerp(cs.surface, cs.surfaceContainerHigh, .6f); val cOnBase = cs.onSurfaceVariant   // pekat 100%, warna mendekati latar (agak nyaru)
        Canvas(Modifier.align(Alignment.TopCenter).width(200.dp).fillMaxHeight()) {
            val b = beat().coerceIn(0f, 1f)   // pegas: 1 saat tepat di penanda / tepat melewatinya, lalu mengendap ke 0
            fun mix(x: Color, y: Color, f: Float) = androidx.compose.ui.graphics.lerp(x, y, f)
            val bg = mix(cBase, primary, b)
            val fg = mix(cOnBase, cs.onPrimary, b)
            val line = mix(cOnBase.copy(alpha = .7f), primary, b)
            val fps = ed.project.fps
            val cur = fmtClock(ed.tc, fps, ed.pps >= 150f)
            val txt = if (ed.scope.isEmpty()) cur + " / " + fmtClock(ed.dur(), fps, false) else cur
            val r = tmHead.measure(txt, headStyle)
            val cx = size.width / 2f; val capH = 24.dp.toPx(); val capW = r.size.width + 24.dp.toPx(); val top = 3.dp.toPx()
            val lw = (2.5f + 1f * b).dp.toPx()
            drawRoundRect(line, Offset(cx - lw / 2f, top + capH / 2f), Size(lw, size.height - top - capH / 2f), CornerRadius(lw / 2f))
            val sc = (1f + .10f * scrubA.coerceIn(0f, 1f)) * (1f + .35f * pop.value) * (1f + .12f * b)
            // selama trim kapsul playhead menyingkir (garisnya tetap): kapsul waktu pindah ke tepi yang ditarik
            val show = 1f - trimA.value.coerceIn(0f, 1f)
            if (show > .01f) scale(sc, Offset(cx, top + capH / 2f)) {
                drawRoundRect(bg.copy(alpha = show), Offset(cx - capW / 2f, top), Size(capW, capH), CornerRadius(capH / 2f))
                drawTextSafe(tmHead, txt, Offset(cx - r.size.width / 2f, top + capH / 2f - r.size.height / 2f), headStyle.copy(color = fg.copy(alpha = show)))
            }
        }
        TrimGuide(ed, trimA)
        // gelembung waktu: titik keyframe di-drag, trim (durasi, bila label klip tak terbaca), pindah klip (waktu mulai). Dijepit agar tetap di layar.
        val tipBelow = trimId != null
        Box(Modifier.offset { IntOffset((ed.tlWpx / 2f + ((hold.abs - ed.tc) * ed.pps * density).toFloat() - 36.dp.toPx()).coerceIn(4.dp.toPx(), max(4.dp.toPx(), ed.tlWpx - 76.dp.toPx())).roundToInt(), max(2.dp.toPx(), (RT.value + hold.row * RH.value + (if (tipBelow) CH.value + 2f else -30f)) * density - ed.sy).roundToInt()) }.width(72.dp), Alignment.TopCenter) {
            KfTip(hold.text, kdv != null || trimTip || dgv?.slot != null)
        }
    }
}

/**
 * Panduan saat klip dipanjangkan / dipendekkan: garis putus-putus melintang semua baris tepat di tepi yang ditarik,
 * dengan kapsul waktu di ruler. Warna tertiary saat tepi itu menempel (snap). Semua dibaca di fase gambar.
 */
@Composable
private fun TrimGuide(ed: EditorState, a: State<Float>) {
    val cs = MaterialTheme.colorScheme
    val tm = rememberTextMeasurer()
    val style = remember { TextStyle(fontFamily = UiFont, fontSize = 12.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum") }
    val last = remember { DoubleArray(1) }   // tepi terakhir: dipakai selama memudar sesudah dilepas
    Canvas(Modifier.fillMaxSize()) {
        ed.trimming?.let { id -> ed.clipOf(id)?.let { c -> last[0] = if (ed.trimSide == 'l') c.start else c.start + c.dur } }
        val k = a.value; if (k <= .01f) return@Canvas
        val al = k.coerceIn(0f, 1f); val edge = last[0]
        val x = size.width / 2f + ((edge - ed.tc) * ed.pps * density).toFloat()
        val sn = ed.snapLine; val hot = sn != null && abs(sn - edge) < .002
        val r = tm.measure(fmtClock(edge, ed.project.fps, ed.pps >= 150f), style)
        val capH = 24.dp.toPx(); val capW = r.size.width + 24.dp.toPx(); val top = 3.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
        // alas gelap / terang tipis supaya garis tetap terbaca di atas thumbnail
        drawLine(cs.surface.copy(alpha = .55f * al), Offset(x, top + capH), Offset(x, size.height), 4.dp.toPx(), pathEffect = dash)
        drawLine((if (hot) cs.tertiary else cs.onSurface).copy(alpha = al), Offset(x, top + capH), Offset(x, size.height), 2.dp.toPx(), pathEffect = dash)
        val cx = x.coerceIn(capW / 2f + 4.dp.toPx(), max(capW / 2f + 4.dp.toPx(), size.width - capW / 2f - 4.dp.toPx()))
        scale(.7f + .3f * k, Offset(cx, top + capH / 2f)) {
            drawRoundRect((if (hot) cs.tertiary else cs.inverseSurface).copy(alpha = al), Offset(cx - capW / 2f, top), Size(capW, capH), CornerRadius(capH / 2f))
            drawTextSafe(tm, fmtClock(edge, ed.project.fps, ed.pps >= 150f), Offset(cx - r.size.width / 2f, top + capH / 2f - r.size.height / 2f), style.copy(color = (if (hot) cs.onTertiary else cs.inverseOnSurface).copy(alpha = al)))
        }
    }
}

/**
 * Lapisan "bayangan" selama morph masuk/keluar group, digambar di koordinat yang SAMA dengan timeline asli.
 *
 * Satu progres `f` = seberapa terbuka group (0 = kapsul di level induk, 1 = group terbuka penuh):
 *  - JENDELA: persegi bertepi tumbuh (rect, radius, warna) yang mekar dari kapsul group ke seluruh timeline (masuk) atau mengerut kembali ke kapsulnya (keluar).
 *  - BARIS ANAK: blok-blok klip anak lahir DI DALAM kapsul sebagai pita tipis bertumpuk, lalu tiap baris (berurutan, sedikit tertunda) membuka
 *    ke tinggi & posisi aslinya; posisi horizontalnya SAMA dengan di dalam group (peta waktu lokal = posisi kapsul), jadi tidak ada yang meluncur ke samping.
 *    Keluar = kebalikan persis: baris melipat jadi pita lalu masuk ke kapsul.
 *  - LABEL kapsul (ikon + nama · jumlah) memudar saat jendela membesar & muncul saat mengerut.
 *  - SAUDARA di level induk (hanya masuk): didorong menjauh dari kapsul sambil memuai & memudar, memberi ruang bagi jendela.
 */
@Composable
private fun ScopeGhost(ed: EditorState, sa: ScopeAnim, prog: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, above: Boolean) {
    val cs = MaterialTheme.colorScheme
    val capC = cs.outlineVariant; val innerC = clipAreaBg(cs)
    val cPrim = cs.primaryContainer; val cText = cs.tertiaryContainer; val cShape = cs.secondaryContainer
    val chipBg = cs.inverseSurface; val chipFg = cs.inverseOnSurface
    val outRows = remember(sa) { ed.project.rowsAt(sa.oldScope) }
    val inRows = remember(sa) { if (sa.enter) ed.project.rowsAt(sa.oldScope + sa.gid) else outRows }
    val group = remember(sa) { ed.clipOf(sa.gid) }
    val tm = rememberTextMeasurer(cacheSize = 32)
    val layers = androidx.compose.ui.graphics.vector.rememberVectorPainter(Sym.Layers)
    val chipStyle = remember(chipFg) { TextStyle(fontFamily = UiFont, color = chipFg, fontSize = 11.sp, fontWeight = FontWeight(700)) }
    val nameStyle = remember(cs.onSurface) { TextStyle(fontFamily = UiFont, color = cs.onSurface.copy(alpha = .78f), fontSize = 11.sp, fontWeight = FontWeight(700)) }
    fun colorOf(c: Clip) = when (c.type) { "text" -> cText; "shape" -> cShape; GROUP -> capC; else -> cPrim }
    fun nameOf(c: Clip): String = c.name.ifBlank { "Clip" }
    Canvas(Modifier.fillMaxSize()) {
        val W = size.width; val H = size.height; val d = density; val ppsPx = ed.pps * d
        val f = (if (sa.enter) prog.value else 1f - prog.value).coerceIn(0f, 1.06f); val fc = f.coerceIn(0f, 1f)
        val cap = sa.rect ?: androidx.compose.ui.geometry.Rect(W / 2f - 40f, H / 2f - 20f, W / 2f + 40f, H / 2f + 20f)
        val ch = CH.value * d

        // ---- saudara di level induk: didorong menjauh dari kapsul (hanya saat masuk) ----
        if (sa.enter) {
            val a = 1f - sstep(0f, .5f, fc)
            if (a > .01f) outRows.forEachIndexed { ti, tr -> tr.clips.forEach { c ->
                if (c.id == sa.gid) return@forEach
                val x0 = W / 2f + ((c.start - sa.tc0) * ppsPx).toFloat(); val x1 = W / 2f + ((c.start + c.dur - sa.tc0) * ppsPx).toFloat()
                val top = (RT.value + ti * RH.value) * d - sa.sy0
                if (x1 < -40f || x0 > W + 40f || top + ch < 0f || top > H) return@forEach
                val cx = (x0 + x1) / 2f; val cy = top + ch / 2f
                val k = 1f + .08f * fc
                val nx = cx + (cx - cap.center.x) * .22f * fc; val ny = cy + (cy - cap.center.y) * .5f * fc
                val w = (x1 - x0) * k; val h = ch * k
                drawRoundRect(colorOf(c).copy(alpha = a), Offset(nx - w / 2f, ny - h / 2f), Size(max(w, 2f), h), CornerRadius(CLIP_R.toPx()))
            } }
        }

        // ---- jendela: kapsul -> seluruh timeline (atau kebalikannya) ----
        val wl = blend(cap.left, 0f, f).coerceIn(0f, W); val wt = blend(cap.top, 0f, f).coerceIn(0f, H)
        val wr = blend(cap.right, W, f).coerceIn(0f, W); val wb = blend(cap.bottom, H, f).coerceIn(0f, H)
        val ww = (wr - wl).coerceAtLeast(2f); val wh = (wb - wt).coerceAtLeast(2f)
        val rad = blend(CLIP_R.toPx(), 0f, fc)
        // keluar: jendela memudar tepat saat mendarat, menyerahkan tempat pada kapsul asli di bawahnya (tampilannya sama persis)
        val wa = if (sa.enter) 1f else sstep(0f, .14f, fc)
        drawRoundRect(androidx.compose.ui.graphics.lerp(capC, innerC, sstep(0f, .55f, fc)).copy(alpha = wa), Offset(wl, wt), Size(ww, wh), CornerRadius(rad))

        // ---- baris anak: lahir di dalam kapsul, membuka satu per satu ----
        val clipP = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(wl, wt, wl + ww, wt + wh, CornerRadius(rad))) }
        clipPath(clipP) {
            val n = max(inRows.size, 1)
            val bandTop = cap.top + cap.height * .2f; val bandH = cap.height * .6f
            val rhC = bandH / n; val chC = rhC * .66f
            val tcI = if (sa.enter) ed.tc else sa.tc0; val syI = if (sa.enter) ed.sy else sa.sy0
            // masuk: bayangan menyerahkan tempat pada klip asli di akhir; keluar: bayangan penuh sampai jendela habis
            val blockA = (if (sa.enter) 1f - sstep(.8f, 1f, fc) else 1f) * wa
            if (blockA > .01f) inRows.forEachIndexed { ti, tr ->
                val st = ti * .05f
                val g = ((f - st) / (1f - st)).coerceIn(0f, 1.06f); val gc = g.coerceIn(0f, 1f)
                val topF = (RT.value + ti * RH.value) * d - syI
                val top = blend(bandTop + ti * rhC, topF, g); val hh = max(blend(chC, ch, gc), 1f)
                val cr = blend(3.dp.toPx(), CLIP_R.toPx(), gc)
                tr.clips.forEach { c ->
                    val x0 = W / 2f + ((c.start - tcI) * ppsPx).toFloat(); val x1 = W / 2f + ((c.start + c.dur - tcI) * ppsPx).toFloat()
                    if (x1 < -40f || x0 > W + 40f) return@forEach
                    val bw = max(x1 - x0, 2f)
                    drawRoundRect(colorOf(c).copy(alpha = blockA), Offset(x0, top), Size(bw, hh), CornerRadius(min(cr, hh / 2f)))
                    if (gc > .72f && hh > 24f && bw > 60.dp.toPx()) clipRect(x0, top, x0 + bw, top + hh) {
                        drawTextSafe(tm, nameOf(c), Offset(max(x0, 0f) + 10.dp.toPx(), top + hh / 2f - 8.dp.toPx()), nameStyle)
                    }
                }
            }
        }

        // ---- label kapsul (ikon + nama · jumlah): memudar saat jendela membesar, muncul saat mengerut ----
        val la = (1f - sstep(0f, .35f, fc)) * wa
        if (group != null && la > .01f) {
            val tl = tm.measure(group.name + " · " + group.leafCount(), chipStyle, softWrap = false, maxLines = 1)
            val iconPx = 12.dp.toPx(); val gap = 4.dp.toPx(); val padX = 6.dp.toPx(); val chipH = 20.dp.toPx()
            val cw = padX * 2 + iconPx + gap + tl.size.width
            val cxL = max(cap.left, 0f) + 6.dp.toPx(); val cyT = cap.top + 4.dp.toPx()
            drawRoundRect(chipBg.copy(alpha = la), Offset(cxL, cyT), Size(cw, chipH), CornerRadius(10.dp.toPx()))
            translate(cxL + padX, cyT + (chipH - iconPx) / 2f) { with(layers) { draw(Size(iconPx, iconPx), alpha = la, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(chipFg)) } }
            drawText(tl, color = chipFg.copy(alpha = la), topLeft = Offset(cxL + padX + iconPx + gap, cyT + (chipH - tl.size.height) / 2f))
        }
    }
}

@Composable
private fun JoinChip(ed: EditorState, c: Clip, selected: Boolean, x: () -> Float, row: () -> Float) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val tr = c.trans; val has = tr != null && tr.type != "none"
    // tanpa transisi: kotak "+" kecil. Ada transisi: lingkaran. Terpilih: melebar jadi pil berisi nama + durasi.
    val wdt by animateDpAsState(if (selected && has) 104.dp else 26.dp, m.bounce(2), label = "jw")
    val r by animateDpAsState(if (selected) 13.dp else if (has) 13.dp else 9.dp, m.bounce(1), label = "r")
    val sc by animateFloatAsState(if (selected) 1.12f else 1f, m.bounce(1), label = "s")
    val bg by animateColorAsState(if (selected) cs.tertiary else if (has) cs.primary else cs.surface, tween(220), label = "jbg")
    val fg = if (selected) cs.onTertiary else if (has) cs.onPrimary else cs.onSurfaceVariant
    val name = transName(tr?.type)
    Box(Modifier.zIndex(.5f).offset { IntOffset((x() * ed.pps * density).roundToInt() - (wdt.toPx() / 2f).roundToInt(), ((RT.value + row() * RH.value + (CH.value - 26f) / 2f) * density - ed.sy).roundToInt()) }
        .graphicsLayer { scaleX = sc; scaleY = sc }.size(wdt, 26.dp).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg), Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Ic(if (has) Sym.Animation else Sym.Add, tint = fg, size = 16.dp)
            if (wdt > 60.dp && tr != null) Text("$name · ${String.format(java.util.Locale.US, "%.1f", tr.dur)}s", color = fg, fontSize = 11.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
        }
    }
}

/** Durasi tahan (ms) sebelum klip "terangkat" dan bisa dipindah. */
private const val LONG_PRESS_MS = 340L
/** titik keyframe harus ditahan selama ini sebelum "terangkat" dan bisa di-drag (geser sebelum itu = scrub timeline) */
internal const val KF_HOLD_MS = 420L

fun Modifier.timelineInput(ed: EditorState): Modifier = pointerInput(ed) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // geser / cubit / putar komponen di preview sedang berlangsung: timeline sama sekali tidak boleh ikut tergeser (deadTouch saja tidak cukup:
        // gestur ini tidak membaca status "consumed"), jadi sentuhan yang jatuh di timeline selama itu diabaikan sampai jari diangkat
        if (ed.stageGest != 0 || ed.stageDown) { down.consume(); return@awaitEachGesture }
        val dn = density; val w = size.width.toFloat()
        // kolom kepala baris (hamburger / mata) mengurus sentuhannya sendiri: bukan scrub / seleksi klip
        val gx0 = (-(ed.tc * ed.pps * dn)).toFloat()
        if (ed.rows.isNotEmpty() && down.position.x >= gx0 && down.position.x < gx0 + GUT_W.toPx() && down.position.y > RULER_H.toPx()) return@awaitEachGesture
        val x0 = down.position.x; val y0 = down.position.y; val hit = ed.hit(x0, y0, w, dn); val slop = 8f * dn
        // PAD ketuk: saat play, menyentuh ruler / kepala playhead menjatuhkan penanda di waktu sentuhan (tanpa menunggu lepas) dan play TIDAK putus
        // (cocok menandai ketukan lagu). Digeser melebihi slop = ternyata mau scrub: penanda tadi dibatalkan, play dijeda.
        val padMode = ed.playing && (hit.kind == HitKind.Ruler || hit.kind == HitKind.Head)
        val wasFlinging = ed.isFlinging()
        // tombol navigasi (Near / Far): ketuk = loncat; tahan Far = ke ujung timeline; geser melewati slop = jadi scrub biasa. TIDAK memanggil touchStart (tidak memutus luncuran tekan sebelumnya).
        val navBtn = if (hit.kind == HitKind.Nav) hit.nav else -1
        val navDir = if (navBtn <= 1) -1 else 1; val navFar = navBtn == 0 || navBtn == 3; var navLong = false
        if (navBtn >= 0) ed.navPress = navBtn
        var live: Double? = null
        if (padMode) live = ed.markLive() else if (navBtn < 0) ed.touchStart()
        // magnet (penanda + keyframe) hanya bila geseran dimulai di penggaris (ruler / kepala playhead); geser di area klip = bebas tanpa tarikan
        val magnetOk = hit.kind == HitKind.Ruler || hit.kind == HitKind.Head || hit.kind == HitKind.Nav
        // "edge" = menyentuh gagang tapi belum diputuskan: geser datar = trim, tahan = angkat klip, lepas = ketuk biasa
        var mode = if (padMode) "pad" else if (navBtn >= 0) "nav" else if (hit.kind == HitKind.Handle) "edge" else "down"
        var trimX0 = 0f
        var t0 = ed.t; var vy0 = y0; var vStart = 0f; val tracker = VelocityTracker().apply { addPointerInputChange(down) }; val canLong = hit.kind == HitKind.Clip || hit.kind == HitKind.Kd || hit.kind == HitKind.Handle
        val holdMs = if (hit.kind == HitKind.Kd) KF_HOLD_MS else LONG_PRESS_MS
        var lastX = x0; var lastMs = down.uptimeMillis; var vel = 0f; var pinchD0 = 1f; var pps0 = ed.pps
        var far = false
        try {
            while (true) {
                // gestur preview mulai di tengah sentuhan timeline: batalkan sentuhan ini (bersihkan drag / trim / penanda yang sedang berjalan)
                if (ed.stageGest != 0) {
                    if (mode == "drag") ed.dragAbort(); if (mode == "trim") ed.trimEnd()
                    if (mode == "pad") live?.let { ed.markLiveUndo(it) }
                    break
                }
                val rem = (if (mode == "nav") NAV_LONG_MS else holdMs) - (SystemClock.uptimeMillis() - down.uptimeMillis)
                val waiting = ((mode == "down" || mode == "edge") && canLong) || (mode == "nav" && navFar && !navLong)
                val ev = if (waiting) { if (rem <= 0L) null else withTimeoutOrNull(rem) { awaitPointerEvent() } } else awaitPointerEvent()
                if (ev == null) {
                    if (mode == "nav") { navLong = true; ed.navEdge(navDir); continue }
                    if (hit.kind == HitKind.Kd) { ed.kfBegin(hit.clip!!.id, ed.kfDragSet(hit.clip!!.id, hit.kfT), x0, w, dn); mode = if (ed.kd != null) "kd" else "none" }
                    else {
                        // tahan di area luar gagang yang menimpa klip tetangga = angkat tetangganya
                        val under = if (hit.kind == HitKind.Handle) ed.hit(x0, y0, w, dn, handles = false) else hit
                        val target = under.clip?.takeIf { under.kind == HitKind.Clip || under.kind == HitKind.Kd } ?: hit.clip!!
                        ed.dragStart(target.id, x0, y0, w, dn); mode = if (ed.drag != null) "drag" else "none"
                    }
                    continue
                }
                val pressed = ev.changes.filter { it.pressed }
                ev.changes.firstOrNull { it.id == down.id }?.let { tracker.addPointerInputChange(it) }
                if (mode == "pad") {
                    val pc = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                    if (!pc.pressed) { ed.markLiveCommit(); break }
                    if (pressed.size >= 2 || hypot(pc.position.x - x0, pc.position.y - y0) > slop * 1.5f) {
                        live?.let { ed.markLiveUndo(it) }; ed.touchStart(); t0 = ed.t
                        if (pressed.size >= 2) { mode = "down" } else { mode = "scrub"; ed.scrubbing = true; ed.magnetBegin(ed.pps * dn, magnetOk) }
                    } else continue
                }
                if (pressed.size >= 2) {
                    val dd = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y).coerceAtLeast(1f)
                    if (mode != "pinch") { if (mode == "nav") ed.navPress = -1; if (mode == "scrub") ed.magnetCancel(); if (mode == "drag") ed.dragAbort(); if (mode == "trim") ed.trimEnd(); if (mode == "kd") ed.kfEnd(); if (mode == "vpan") ed.flingY(0f, dn); mode = "pinch"; pinchD0 = dd; pps0 = ed.pps }
                    ed.pps = (pps0 * dd / pinchD0).coerceIn(14f, 6000f); KfTol.forPps(ed.pps); ev.changes.forEach { it.consume() }; continue
                }
                if (mode == "pinch") { if (pressed.isEmpty()) break else continue }
                val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                val px = ch.position.x; val py = ch.position.y; val dx = px - x0; val dy = py - y0
                if (hypot(dx, dy) > slop) far = true
                if (!ch.pressed) {
                    when (mode) {
                        "down" -> if (!wasFlinging || hit.kind == HitKind.Ruler || hit.kind == HitKind.Head) {
                            ed.tap(hit, x0, w, dn)
                            val edge = 88f * dn
                            if (hit.clip != null && y0 > size.height - edge) ed.nudgeY(y0 - (size.height - edge), dn)
                            else if (hit.clip != null && y0 < edge) ed.nudgeY(y0 - edge, dn)
                        }
                        "nav" -> if (!navLong) ed.navGo(navDir, navFar)
                        "edge" -> ed.hit(x0, y0, w, dn, handles = false).let { u -> if (u.clip?.id != hit.clip?.id || u.kind == HitKind.Join) ed.tap(u, x0, w, dn) }
                        "scrub" -> ed.magnetEnd(-vel / (ed.pps * dn).toDouble())
                        "drag" -> if (!far && hit.kind == HitKind.Clip && !ed.multiActive) {
                            ed.dragAbort(); ed.sel = ClipSel(hit.clip!!.id); ed.enterMulti()
                        } else ed.dragEnd()
                        "trim" -> ed.trimEnd()
                        "kd" -> ed.kfEnd()
                        "vpan" -> ed.flingY(-tracker.calculateVelocity().y, dn)
                    }
                    break
                }
                if (mode == "nav" && !navLong && hypot(dx, dy) > slop) {
                    // ternyata mau menggeser: perlakukan seperti geseran di ruler (scrub / pan vertikal)
                    ed.navPress = -1; ed.touchStart(); t0 = ed.t
                    mode = if (abs(dy) > abs(dx) * .9f && ed.maxSyPx(dn) > 0f) "vpan" else "scrub"
                    if (mode == "vpan") { vy0 = py; vStart = ed.panYBegin(dn) }
                    if (mode == "scrub") { ed.scrubbing = true; ed.magnetBegin(ed.pps * dn, magnetOk) }
                }
                if (mode == "edge" && hypot(dx, dy) > slop * .6f) {
                    if (abs(dx) >= abs(dy)) { ed.trimInit(hit.clip!!.id, hit.side); trimX0 = dx; mode = "trim" }
                    else mode = "down"
                }
                if (mode == "down" && hypot(dx, dy) > slop) {
                    // titik keyframe, seperti klip, TIDAK ikut jari sebelum ditahan lama (KF_HOLD_MS): geseran dini = scrub / pan
                    if (mode == "down") {
                        // klip (terpilih atau tidak) TIDAK langsung ikut jari: geseran sebelum tahan-lama = scrub / pan timeline.
                        // Drag klip hanya lahir dari tahan-lama (timeout di atas) supaya klip terpilih tidak tergeser tanpa sengaja.
                        mode = if (abs(dy) > abs(dx) * .9f && ed.maxSyPx(dn) > 0f) "vpan" else "scrub"
                        if (mode == "vpan") { vy0 = py; vStart = ed.panYBegin(dn) }
                    }
                    if (mode == "scrub") { ed.scrubbing = true; ed.magnetBegin(ed.pps * dn, magnetOk) }
                }
                when (mode) {
                    "scrub" -> { val now = ch.uptimeMillis; vel = .75f * vel + .25f * ((px - lastX) / max(1L, now - lastMs) * 1000f); lastX = px; lastMs = now; ed.magnetMove(t0 - dx / (ed.pps * dn), ed.pps * dn, vel) }
                    "vpan" -> ed.panY(vStart + (vy0 - py), dn)
                    "drag" -> ed.dragMove(px, py, w, dn)
                    "trim" -> ed.trimMove(dx - trimX0, dn, px, w)
                    "kd" -> ed.kfMoveTo(px, w, dn)
                }
                if (mode != "down" && mode != "edge" && mode != "nav") ch.consume()
            }
        } finally {
            ed.scrubbing = false; ed.magnetCancel(); ed.navPress = -1
            ed.settleY(dn)   // sentuhan putus / ketukan saat memantul: posisi dirapikan kembali ke dalam batas
            if (ed.kd != null) ed.kfEnd()
        }
    }
}

/* ================= dock ================= */

/** Breadcrumb "Project > Group 1 > Group 2": muncul/hilang dengan morph tinggi; chip terakhir aktif; ketuk chip = lompat ke level itu; tahan = rename. */
@Composable
fun Breadcrumb(ed: EditorState) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val open = ed.scope.isNotEmpty()
    val h by animateDpAsState(if (open) 46.dp else 0.dp, m.spatial(2), label = "bch")
    if (!open && h < 1.dp) return
    val names = ed.scope.map { ed.clipOf(it)?.name ?: "Group" }
    val sc = androidx.compose.foundation.rememberScrollState()
    LaunchedEffect(ed.scope.size) { sc.animateScrollTo(sc.maxValue) }
    Row(Modifier.fillMaxWidth().height(h).clipToBounds().padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IBtn(Sym.ArrowBack, { ed.exit() }, size = 40.dp)
        Row(Modifier.weight(1f).androidx_hscroll(sc), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Crumb("Project", false, null) { ed.exitTo(0) }
            names.forEachIndexed { i, n ->
                Ic(Sym.ChevronRight, tint = cs.onSurfaceVariant, size = 18.dp)
                val gid = ed.scope[i]
                Crumb(n, i == names.lastIndex, { openRename(ed, gid) }) { ed.exitTo(i + 1) }
            }
        }
    }
}

private fun Modifier.androidx_hscroll(sc: androidx.compose.foundation.ScrollState): Modifier = this.then(Modifier.horizontalScroll(sc))

@Composable
private fun Crumb(label: String, active: Boolean, onLong: (() -> Unit)?, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by androidx.compose.animation.animateColorAsState(if (active) cs.primaryContainer else cs.surfaceContainerHigh, spring(), label = "crb")
    val up = rememberUpdatedState(onClick); val upL = rememberUpdatedState(onLong)
    Box(Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(bg)
        .pointerInput(Unit) { detectTapGestures(onLongPress = { upL.value?.invoke() }, onTap = { up.value() }) }.padding(horizontal = 14.dp), Alignment.Center) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight(if (active) 800 else 650), color = if (active) cs.onPrimaryContainer else cs.onSurface, maxLines = 1, softWrap = false)
    }
}

/** Aksi dock saat daftar kurva aktif: capsule berubah jadi tombol Back + Reset (kurva segmen ini kembali ke bawaan). */
class DockCurve(val onBack: () -> Unit, val onReset: () -> Unit, val canReset: Boolean)

/** Tinggi isi bilah alat (di luar inset navigasi) dan kapsul Add. */
private val DOCK_H = 64.dp

@Composable
fun Dock(ed: EditorState, onMedia: () -> Unit, onAudio: () -> Unit, onRecord: () -> Unit, curve: DockCurve? = null) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    val sw = LocalConfiguration.current.screenWidthDp.dp
    val selIsGroup = (ed.sel as? ClipSel)?.let { ed.clipOf(it.id)?.isGroup == true } == true
    val s = if (ed.rec != null) 6 else if (curve != null) 7 else if (ed.keysActive) 8 else if (selIsGroup) 4 else if (ed.sel is ClipSel) 2 else if (ed.sel is JoinSel) 3 else if (ed.sel is MultiSel) 5 else 0
    val tool = true   // tidak ada lagi pil / menu Add: bilah selalu berisi alat (idle = alat tambah: Media, Audio, Text, Shape, Record)
    // Alat klip / grup / multi = BILAH penuh selebar layar yang menempel ke dasar layar (sampai ke bawah inset navigasi), tanpa sudut;
    // pil Add tetap kapsul dan melebar / merata jadi bilah ini (morph). 4 alat terlihat dengan jarak sama, sisanya digeser.
    val bar = s == 0 || s == 2 || s == 4 || s == 5 || s == 8
    val nav = navBottom()
    val tw = when (s) { 1 -> minOf(sw - 32.dp, 292.dp); 0, 2, 4, 5, 8 -> sw; 6 -> minOf(sw - 24.dp, 480.dp); 7 -> sw; 3 -> minOf(sw - 32.dp, 300.dp); else -> sw }
    val th = if (s == 1) 262.dp else if (bar) DOCK_H + nav else DOCK_H
    val radT = if (bar) 0.dp else if (s == 1) 30.dp else 32.dp
    val bpT = if (bar) 0.dp else 14.dp + nav
    val w by animateDpAsState(tw, m.spatial(2), label = "w"); val h by animateDpAsState(th, m.spatial(2), label = "h")
    // pegas boleh sedikit melewati target: sudut dan padding tidak boleh negatif
    val radA by animateDpAsState(radT, m.spatial(2), label = "rad"); val bpA by animateDpAsState(bpT, m.spatial(2), label = "bp")
    val rad = radA.coerceAtLeast(0.dp); val bp = bpA.coerceAtLeast(0.dp)
    SideEffect { if (s >= 2) ed.dockW = tw.value }
    // SATU permukaan yang benar-benar tumbuh: pil "Add" melebar jadi capsule alat (warna ikut berganti), lalu tombol centang
    // TUMBUH keluar dari ujung kanan capsule (capsule menyusut memberi ruang). Tidak ada slide / ganti wadah.
    val grow by animateFloatAsState(if (tool) 1f else 0f, m.spatial(2), label = "dkg")
    val blob by animateFloatAsState(if (tool) 1f else 0f, spring(.62f, 330f), label = "dkb")
    val lastTool = remember { IntArray(1) { 2 } }; if (tool) lastTool[0] = s
    // aksi kurva terakhir: tetap tersedia selama animasi keluar (saat curve sudah null)
    val lastCurve = remember { arrayOfNulls<DockCurve>(1) }; if (curve != null) lastCurve[0] = curve
    val gs = if (tool) s else lastTool[0]
    val g01 = grow.coerceIn(0f, 1f); val bl = blob.coerceIn(0f, 1.12f)
    // daftar kurva: kapsul MELEBUR jadi bilah polos (warna permukaan), bahasa yang sama dengan bilah bawah sheet
    val cvK by animateFloatAsState(if (curve != null) 1f else 0f, spring(.9f, 520f), label = "dkcv")
    // bilah (idle & alat) = warna latar halaman; hanya kartu menu Add yang berwarna (primaryContainer). Kartu <-> bilah = morph (lebar, tinggi, sudut, warna)
    val cardK by animateFloatAsState(if (s == 1) 1f else 0f, spring(.9f, 520f), label = "dkc")
    val capBg = androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.lerp(dockToolBg(cs), cs.primaryContainer, cardK.coerceIn(0f, 1f)), cs.surface, cvK.coerceIn(0f, 1f))
    val fg = cs.onSurface
    // isi bilah idle duduk di atas inset navigasi; di kartu menu inset itu sudah ada di bawah kartu (bp)
    val idleNav by animateDpAsState(if (s == 0) nav else 0.dp, m.spatial(2), label = "inav")
    val nSel = (ed.sel as? MultiSel)?.ids?.size ?: 0
    // Tinggi slot dock TETAP setinggi kapsul Add (+ tambahan hanya saat menu Add terbuka). Bilah alat tidak lagi memendekkan slot,
    // jadi preview tidak ikut membesar / bergetar saat kapsul berubah jadi bilah.
    val menuExtra by animateDpAsState(if (s == 1) th - DOCK_H else 0.dp, m.spatial(2), label = "mx")
    val slotH = DOCK_H + 14.dp + nav + 10.dp + menuExtra.coerceAtLeast(0.dp)
    Box(Modifier.fillMaxWidth().height(slotH), Alignment.BottomCenter) {
        Row(Modifier.padding(bottom = bp).size(w, h).onGloballyPositioned { MorphHub.nm?.dock = it.boundsInRoot() }, verticalAlignment = Alignment.Bottom) {
            val sch = LocalSheetMorph.current
            MorphPart(sch, "dock", false, Modifier.weight(1f).fillMaxHeight(), bg = { capBg }, radius = rad) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(rad)).morphBg({ capBg }, rad, MorphRole(sch, "dock", false)), Alignment.BottomCenter) {
                CompositionLocalProvider(LocalContentColor provides fg) {
                    // isi 2: alat klip (muncul saat capsule sudah hampir selesai melebar)
                    if (g01 > .05f) Box(Modifier.fillMaxSize().graphicsLayer {
                        val q = sstep(.3f, .85f, grow.coerceIn(0f, 1f)); alpha = q; scaleX = .9f + .1f * q; scaleY = .9f + .1f * q
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                    }) {
                        AnimatedContent(gs, transitionSpec = {
                            // ke / dari mode kurva: isi lama menciut & memudar, isi baru mekar dari tengah (capsule ikut menyempit / melebar)
                            if (initialState == 7 || targetState == 7) (fadeIn(tween(240, 90)) + androidx.compose.animation.scaleIn(tween(300, 90), .86f)) togetherWith (fadeOut(tween(110)) + androidx.compose.animation.scaleOut(tween(180), .9f))
                            // bilah lama jatuh ke bawah & menciut cepat; alat bilah baru TUMBUH satu per satu dari bawah (lihat DockTool: pegas bertingkat)
                            else androidx.compose.animation.EnterTransition.None togetherWith (slideOutVertically(tween(180, easing = CubicBezierEasing(.4f, 0f, 1f, 1f))) { it / 2 } + androidx.compose.animation.scaleOut(tween(180), .94f) + fadeOut(tween(120)))
                        }, label = "dk") { k ->
                            when (k) {
                                7 -> lastCurve[0]?.let { CurveDockBar(it) }
                                2 -> ToolRow {
                                    val sc = ed.selClip; val isAud = sc?.isAudioOnly == true; val isVid = sc?.type == "media" && sc.m?.kind == "video"
                                    // "Edit" dipecah per urusan: tiap tombol membuka satu sheet kecil yang fokus (urutan = alur kerja ngedit)
                                    val isTxt = sc?.type == "text"; val isShp = sc?.type == "shape"
                                    // urutan terawal: Transform, Split, Copy, Paste (satu tombol: Paste membuka pilihan Clip / Attributes), lalu Delete, Duplicate. Freeze dan Reverse paling akhir.
                                    if (!isAud) DockTool(Sym.OpenInFull, "Transform") { ed.selClip?.let { openInspector(ed, it.id, section = "xform") } }
                                    DockTool(Sym.ContentCut, "Split", enabled = ed.canSplit) { ed.split() }
                                    if (sc?.type == "media" && !isAud) DockTool(Sym.SwapHoriz, "Replace") {
                                        if (ed.project.isLockedId(sc.id)) Toasts.show("This clip is locked") else ed.replaceAsk = sc.id
                                    }
                                    if (sc?.m?.kind == "video" && !sc.isFrozen) DockTool(Sym.AspectRatio, "Trim") {
                                        val mr = sc.m!!
                                        if (ed.project.isLockedId(sc.id)) Toasts.show("This clip is locked")
                                        else if (mr.path != null) ed.trim = TrimReq(sc.id, Asset(sc.id, sc.name, mr.kind, mr.path, mr.thumb, mr.srcDur, mr.w, mr.h), true)
                                    }
                                    DockTool(Sym.ContentCopy, "Copy") { ed.copySel() }
                                    DockTool(Sym.ContentPaste, "Paste", enabled = ed.canPaste) { openPaste(ed) }
                                    DockTool(Sym.Delete, "Delete", danger = true) { ed.deleteSel() }
                                    DockTool(Sym.LibraryAdd, "Duplicate") { ed.duplicate() }
                                    if (isTxt) {
                                        DockTool(Sym.Title, "Text") { ed.selClip?.let { openInspector(ed, it.id, section = "text") } }
                                        DockTool(Sym.Palette, "Style") { ed.selClip?.let { openInspector(ed, it.id, section = "style") } }
                                        DockTool(Sym.Animation, "Animate") { ed.selClip?.let { openInspector(ed, it.id, section = "anim") } }
                                        DockTool(Sym.Style, "Presets") { ed.selClip?.let { openTextPresets(ed, it.id) } }
                                    }
                                    if (isShp) {
                                        DockTool(Sym.Category, "Shape") { ed.selClip?.let { openShape(ed, it.id) } }
                                        DockTool(Sym.Palette, "Style") { ed.selClip?.let { openInspector(ed, it.id, section = "style") } }
                                    }
                                    if (isAud || isVid) DockTool(AIcons.VolUp, "Audio") { ed.selClip?.let { openInspector(ed, it.id, section = "audio") } }
                                    DockTool(Sym.Timer, "Time") { ed.selClip?.let { openInspector(ed, it.id, section = "time") } }
                                    DockTool(Sym.Layers, "Arrange") { ed.selClip?.let { openInspector(ed, it.id, section = "arrange") } }
                                    if (isAud) DockTool(if (sc?.au?.mute == true) AIcons.VolOff else AIcons.VolUp, if (sc?.au?.mute == true) "Unmute" else "Mute") { ed.toggleMute() }
                                    else DockTool(Sym.Crop, "Crop", enabled = sc?.let { it.type == "media" && it.m?.kind != "audio" } == true) { ed.selClip?.let { openCrop(ed, it.id) } }
                                    if (!isAud) {
                                        // dipecah seperti YouTube Create: Filters & Adjust satu ketuk, Effects = tumpukan lengkap
                                        DockTool(Sym.FilterVintage, "Filters") { ed.selClip?.let { openFilters(ed, it.id) } }
                                        DockTool(Sym.Exposure, "Adjust") { ed.selClip?.let { openAdjust(ed, it.id) } }
                                        DockTool(Sym.AutoAwesome, "Effects") { ed.selClip?.let { openEffects(ed, it.id) } }
                                        DockTool(Sym.Moving, "Motion") { ed.selClip?.let { openMotion(ed, it.id) } }
                                        DockTool(Sym.Tonality, "Blend") { ed.selClip?.let { openBlend(ed, it.id) } }
                                    }
                                    if (!isAud) {
                                        val fxOk = sc?.let { it.type == "media" && it.m?.kind != "audio" } == true
                                        sc?.takeUnless { it.isGroup }?.let { ParentTool(ed, it) }
                                        DockTool(Sym.Gesture, "Mask", enabled = fxOk) { ed.selClip?.let { openFx(ed, it.id, "mask") } }
                                        DockTool(Sym.Colorize, "Key", enabled = fxOk) { ed.selClip?.let { openFx(ed, it.id, "key") } }
                                        DockTool(Sym.GridOn, "Warp", enabled = fxOk) { ed.selClip?.let { openFx(ed, it.id, "warp") } }
                                    }
                                    if (isVid) DockTool(AIcons.Wave, "Extract") { ed.extractSelAudio() }
                                    DockTool(Sym.Keyframe, "Keys", enabled = sc?.let { kfTimesVisible(it).isNotEmpty() } == true) { ed.enterKeys() }
                                    DockTool(Sym.SelectAll, "Multi") { ed.enterMulti() }
                                    if (isVid) DockTool(Sym.AcUnit, "Freeze", enabled = ed.canFreeze) { ed.freeze() }
                                    if (isVid || isAud) DockTool(Sym.FastRewind, if (sc?.isReversed == true) "Forward" else "Reverse") { ed.selClip?.let { ed.toggleReverse(it.id) } }
                                }
                                0 -> ToolRow {
                                    // setelah Copy, Paste muncul paling depan (tanpa seleksi: baris depan pertama yang muat di playhead)
                                    if (ed.canPaste) DockTool(Sym.ContentPaste, "Paste") { ed.menu = false; ed.paste() }
                                    DockTool(Sym.Movie, "Media") { ed.menu = false; onMedia() }
                                    DockTool(AIcons.Library, "Audio") { ed.menu = false; onAudio() }
                                    DockTool(Sym.Title, "Text") { ed.menu = false; ed.addText() }
                                    DockTool(Sym.Category, "Shape") { ed.menu = false; ed.addShape() }
                                    DockTool(Sym.Mood, "Sticker") { ed.menu = false; openStickers(ed) }
                                    DockTool(AIcons.Mic, "Record") { ed.menu = false; onRecord() }
                                }
                                6 -> RecBar(ed)
                                4 -> ToolRow {
                                    DockTool(Sym.Layers, "Open") { (ed.sel as? ClipSel)?.let { ed.enter(it.id) } }
                                    DockTool(Sym.OpenInFull, "Transform") { openObjectPanel(ed, "xform") }
                                    DockTool(Sym.Layers, "Arrange") { openObjectPanel(ed, "arrange") }
                                    DockTool(Sym.FilterVintage, "Filters") { ed.selIds.singleOrNull()?.let { openFilters(ed, it) } }
                                    DockTool(Sym.Exposure, "Adjust") { ed.selIds.singleOrNull()?.let { openAdjust(ed, it) } }
                                    DockTool(Sym.AutoAwesome, "Effects") { ed.selIds.singleOrNull()?.let { openEffects(ed, it) } }
                                    DockTool(Sym.Moving, "Motion") { ed.selIds.singleOrNull()?.let { openMotion(ed, it) } }
                                    DockTool(Sym.Tonality, "Blend") { ed.selIds.singleOrNull()?.let { openBlend(ed, it) } }
                                    DockTool(Sym.LayersClear, "Ungroup") { ed.ungroupSel() }
                                    DockTool(Sym.ContentCopy, "Copy") { ed.copySel() }
                                    DockTool(Sym.ContentPaste, "Paste", enabled = ed.canPaste) { openPaste(ed) }
                                    DockTool(Sym.LibraryAdd, "Duplicate") { ed.duplicate() }
                                    DockTool(Sym.FlipToFront, "Layer") { ed.layer("forward") }
                                    DockTool(Sym.Keyframe, "Keys", enabled = ed.selClip?.let { kfTimesVisible(it).isNotEmpty() } == true) { ed.enterKeys() }
                                    DockTool(Sym.SelectAll, "Multi") { ed.enterMulti() }
                                    DockTool(Sym.Delete, "Delete", danger = true) { ed.deleteSel() }
                                }
                                5 -> ToolRow {
                                    DockTool(Sym.Close, "Cancel") { ed.exitMulti() }
                                    DockTool(Sym.Layers, "Group", enabled = nSel > 1) { ed.groupSel() }
                                    DockTool(Sym.OpenInFull, "Transform", enabled = nSel > 0) { openObjectPanel(ed, "xform") }
                                    DockTool(Sym.Layers, "Arrange", enabled = nSel > 0) { openObjectPanel(ed, "arrange") }
                                    DockTool(Sym.ContentCopy, "Copy", enabled = nSel > 0) { ed.copySel() }
                                    DockTool(Sym.ContentPaste, "Paste", enabled = ed.canPaste) { openPaste(ed) }
                                    DockTool(Sym.LibraryAdd, "Duplicate", enabled = nSel > 0) { ed.duplicate() }
                                    DockTool(Sym.Delete, "Delete", danger = true, enabled = nSel > 0) { ed.deleteSel() }
                                }
                                // mode Keys: bilah mode seperti Multi. Ketuk titik di timeline = pilih; Copy menyalin pilihan (atau titik di playhead), Paste menempel di playhead
                                8 -> ToolRow {
                                    DockTool(Sym.Check, "Done") { ed.exitKeys() }
                                    DockTool(Sym.SelectAll, "All") { ed.selectAllKeys() }
                                    DockTool(Sym.ContentCopy, "Copy", enabled = ed.kfSel.isNotEmpty() || ed.selClip?.let { keyNear(it, ed.tc - it.start) } != null) { ed.copyKeySel() }
                                    DockTool(Sym.ContentPaste, "Paste", enabled = Pasteboard.keys != null) { ed.pasteKeySel() }
                                }
                                else -> ToolRow(even = false) {
                                    DockTool(Sym.Animation, "Transition") { ed.sel?.id?.let { openTransition(ed, it) } }
                                    DockTool(Sym.Block, "Remove") { ed.removeTransition() }
                                }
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
private fun DockItem(on: Boolean, i: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier.fillMaxWidth(), padH: Dp = 26.dp, accent: Boolean = false, onClick: () -> Unit) {
    val m = LocalMotion.current; val cs = MaterialTheme.colorScheme
    val a by animateFloatAsState(if (on) 1f else 0f, m.bounce(2), label = "mi$i")
    val h = modifier.height((62 * a.coerceIn(0f, 1f)).dp)
    if (a > .01f || on) CompositionLocalProvider(LocalContentColor provides if (accent) cs.onErrorContainer else LocalContentColor.current) {
        MorphSurface(onClick, (if (accent) h.padding(horizontal = 10.dp, vertical = 5.dp) else h).graphicsLayer { alpha = a.coerceIn(0f, 1f); scaleX = .9f + .1f * a; scaleY = .9f + .1f * a },
            rest = if (accent) 24.dp else 0.dp, pressed = if (accent) 12.dp else 0.dp, scale = if (accent) .96f else 1f, align = if (accent) Alignment.Center else Alignment.CenterStart,
            color = if (accent) cs.errorContainer else Color.Transparent) {
            Row(Modifier.padding(horizontal = padH), horizontalArrangement = Arrangement.spacedBy(if (padH < 22.dp) 12.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) { Ic(icon); Text(label, fontWeight = FontWeight(700), fontSize = 17.sp, maxLines = 1, softWrap = false) }
        }
    }
}

/** Warna bilah / kapsul alat dock: SAMA dengan latar halaman edit (cs.surface). Tepi pudar ToolRow memakai warna yang sama. */
private fun dockToolBg(cs: androidx.compose.material3.ColorScheme): Color = cs.surface

/** Jarak kiri-kanan bilah alat penuh (Transform tidak menempel tepi layar). */
private val DOCK_SIDE = 14.dp

/** Tinggi tombol alat di dock dan jarak atasnya. Tombol dirapatkan ke ATAS bilah (bukan di tengah), jadi ikon + label naik ~5dp; tinggi bilah (DOCK_H) tidak berubah. */
private val DOCK_TOOL_H = 50.dp
private val DOCK_TOOL_TOP = 2.dp

/** Lebar satu alat di bilah: bilah penuh = lebar layar / 4 supaya 4 alat tampil dengan jarak sama. */
private val LocalDockToolW = androidx.compose.runtime.compositionLocalOf { 62.dp }

/** penghitung urutan alat dalam satu bilah (untuk animasi masuk bertingkat); dibuat baru tiap ToolRow */
private val LocalDockIdx = androidx.compose.runtime.compositionLocalOf<IntArray?> { null }

/** Satu alat di dalam capsule: pil tonal yang memuai (morph) saat ditekan. */
@Composable
internal fun DockTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val sch = LocalSheetMorph.current
    val me = DockPress.key == label
    // masuk: tiap alat TUMBUH dari bawah (naik + membesar, pegas yang sedikit melewati target), bertingkat dari kiri ke kanan
    val ctr = LocalDockIdx.current; val idx = remember { ctr?.let { val i = it[0]; it[0] = i + 1; i } ?: 0 }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(30L + minOf(idx, 9) * 32L); enter.animateTo(1f, spring(.52f, 360f)) }
    MorphSurface({ DockPress.key = label; onClick(); if (!DockPress.panelOpen()) DockPress.key = null }, Modifier.size(LocalDockToolW.current, DOCK_TOOL_H).graphicsLayer { alpha = if (enabled) 1f else .38f }
        .graphicsLayer { val e = enter.value; translationY = (1f - e) * 26.dp.toPx(); val k = .5f + .5f * e; scaleX = k; scaleY = k; alpha = (e * 3f).coerceIn(0f, 1f) }, rest = 27.dp, pressed = 14.dp, scale = .9f, enabled = enabled,
        color = Color.Transparent) {   // `danger` tidak lagi mengubah tampilan: Delete tampil seperti alat lain (tanpa latar / warna merah)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
            // yang dipencet: ikon -> cincin ikon terpilih, label -> judul sheet (pasangan morph)
            if (me) MorphPart(sch, "ico", false) { Ic(icon, tint = cs.onSurface, size = 24.dp) }
            else Ic(icon, tint = cs.onSurface, size = 24.dp)
            if (me) MorphPart(sch, "title", false) { Text(label, fontSize = 11.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1) }
            else Text(label, fontSize = 11.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Isi bilah dock saat daftar kurva aktif: SAMA dengan bilah bawah sheet anak. Back (tutup daftar, kembali ke timeline) di kiri tanpa latar; Reset (semua kurva segmen ini ke bawaan) tumbuh di kanan hanya bila ada yang berubah. */
@Composable
private fun CurveDockBar(cv: DockCurve) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Box(Modifier.height(48.dp).melar().clip(RoundedCornerShape(24.dp)).clickable(remember { MutableInteractionSource() }, null) { hap.click(); cv.onBack() }.padding(horizontal = 16.dp), Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Ic(Sym.ArrowBack, tint = cs.onSurface, size = 20.dp); Spacer(Modifier.width(8.dp))
                Text("Back", color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
        }
        UndoSlot(cv.canReset, Sym.Refresh) { hap.confirm(); cv.onReset() }
    }
}

/** Baris alat di dalam capsule: bisa digeser kanan-kiri; tepi memudar bila masih ada isi di luar layar. */
@Composable
private fun ToolRow(even: Boolean = true, tools: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sc = rememberScrollState()
    val fadeL by animateFloatAsState(if (sc.canScrollBackward) 1f else 0f, tween(160), label = "fl")
    val fadeR by animateFloatAsState(if (sc.canScrollForward) 1f else 0f, tween(160), label = "fr")
    Box(Modifier.fillMaxSize()) {
        // even = bilah penuh: tanpa padding / jarak tambahan, tiap alat selebar layar / 4, isi di atas inset navigasi
        val idxCtr = remember { IntArray(1) }
        CompositionLocalProvider(LocalDockToolW provides (if (even) (LocalConfiguration.current.screenWidthDp.dp - DOCK_SIDE * 2) / 4 else 62.dp), LocalDockIdx provides idxCtr) {
            Row(Modifier.fillMaxSize().horizontalScroll(sc).padding(horizontal = if (even) DOCK_SIDE else 6.dp).padding(top = if (even) DOCK_TOOL_TOP else 0.dp, bottom = if (even) navBottom() else 0.dp), Arrangement.spacedBy(if (even) 0.dp else 2.dp), if (even) Alignment.Top else Alignment.CenterVertically, content = tools)
        }
        val bgc = dockToolBg(cs)
        Box(Modifier.align(Alignment.CenterStart).width(22.dp).fillMaxHeight().graphicsLayer { alpha = fadeL }.background(Brush.horizontalGradient(listOf(bgc, Color.Transparent))))
        Box(Modifier.align(Alignment.CenterEnd).width(22.dp).fillMaxHeight().graphicsLayer { alpha = fadeR }.background(Brush.horizontalGradient(listOf(Color.Transparent, bgc))))
    }
}

/* ================= halaman editor ================= */

@Composable
fun EditorScreen(ed: EditorState, onBack: () -> Unit, onStage: (androidx.compose.ui.geometry.Rect) -> Unit = {}, onPickMedia: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    SideEffect { ed.hap = hap; DockPress.panelOpen = { ed.panel != null } }
    // Add media: langsung photo picker Android (seperti di beranda), tanpa halaman Add media
    val pickMedia = rememberNewPicker { uris ->
        ed.app.scope.launch {
            Toasts.show("Importing…")
            val got = ArrayList<Asset>()
            for (u in uris) try { got += importUri(ed.app.ctx, u) } catch (e: Exception) { Toasts.show("Could not read that file") }
            if (got.isNotEmpty()) ed.addAssets(got)
        }
    }
    BackHandler(enabled = ed.panel != null || ed.menu || ed.multiActive || ed.sel != null || ed.scope.isNotEmpty() || ed.rec != null) { ed.back() }
    // audio: pemilih file audio (salin ke app lalu jadi klip di playhead) + izin mikrofon untuk Record voice
    val ctx = LocalContext.current
    val audioPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> ed.importAudio(uris) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) ed.startRec() else { Toasts.show("Allow the microphone to record your voice"); hap.tick() } }
    val onAudio: () -> Unit = { audioPick.launch(arrayOf("audio/*")) }
    val onRecord: () -> Unit = { if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ed.startRec() else micPerm.launch(Manifest.permission.RECORD_AUDIO) }
    BackHandler(enabled = ed.gateShow) { ed.cancelGate() }
    BackHandler(enabled = ed.pvLvl != 0 && ed.panel == null) { ed.stageBig = false }
    val view = androidx.compose.ui.platform.LocalView.current
    val sh = LocalConfiguration.current.screenHeightDp; val dnS = LocalDensity.current.density
    BoxWithConstraints(Modifier.fillMaxSize().drawBehind { drawRect(cs.surface, alpha = MorphHub.surfaceAlpha()) }) {
        val H = maxHeight; val topH = statusTop() + 52.dp
        // progres perbesar preview: 0 = editor normal, 1 = preview besar (satu pegas berbobot menggerakkan header, stage, kontrol bawah, dan transport mini)
        // pv (preview: -1 kecil .. 1 penuh) dan sv (sheet: -1 memanjang .. 1 menggepeng) = posisi hidup pegangan. Jari menulis langsung; saat dilepas
        // pegas membawanya ke tingkat tujuan dengan kecepatan lempar jari. Semua layout membaca nilai ini di fase layout / gambar.
        val pvA = remember { Animatable(0f) }; val svA = remember { Animatable(0f) }
        LaunchedEffect(ed.pvLvl, ed.pvTick, ed.pvDrag) {
            if (ed.pvDrag) return@LaunchedEffect
            pvA.snapTo(ed.pv)
            val tg = pvOfLevel(ed.pvLvl)
            pvA.animateTo(tg, if (m.reduced) tween(180) else spring<Float>(.84f, 380f, .0005f), if (ed.panel == null) ed.pvVel else 0f) { ed.pv = value }
            ed.pv = tg
        }
        LaunchedEffect(ed.svLvl, ed.pvTick, ed.pvDrag) {
            if (ed.pvDrag) return@LaunchedEffect
            svA.snapTo(ed.sv)
            val tg = ed.svLvl.toFloat()
            svA.animateTo(tg, if (m.reduced) tween(180) else spring<Float>(.86f, 400f, .0005f), if (ed.panel != null) ed.pvVel else 0f) { ed.sv = value }
            ed.sv = tg
        }
        SideEffect { TlMetrics.src = ed }
        val zoom: () -> Float = { ed.pv.coerceIn(0f, 1f) }
        // panel bacaan gestur preview: gOn = jari sedang menggeser / mencubit komponen (sudah lewat touch slop), tanpa sheet dan bukan preview besar
        val gOn by remember { derivedStateOf { ed.stageGest != 0 && ed.panel == null && ed.pv < .05f } }
        val gA = remember { Animatable(0f) }
        LaunchedEffect(gOn) { gA.animateTo(if (gOn) 1f else 0f, if (m.reduced) tween<Float>(160) else spring<Float>(.8f, 400f, .0005f)) }
        val showRd by remember { derivedStateOf { gA.value > .002f } }
        // rasio vertikal: preview nembus ke atas, header melayang. Progresnya pegas yang sama dengan perubahan ukuran kanvas (tanpa loncat)
        val bleeds by remember { derivedStateOf { ratioBleeds(ed.project.canvas.w, ed.project.canvas.h) } }
        val bleedT by animateFloatAsState(if (bleeds) 1f else 0f, m.bounce(3), label = "bleed")
        // rasio 1:1: slot preview diusahakan setinggi lebarnya (timeline menyusut mulus, min 150dp) supaya kanvas penuh selebar layar tanpa celah kiri-kanan
        val isSquare by remember { derivedStateOf { ed.project.canvas.w == ed.project.canvas.h } }
        val sqT by animateFloatAsState(if (isSquare) 1f else 0f, m.bounce(3), label = "square")
        var stageB by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }   // kotak stage di koordinat root (untuk siluet gestur)
        val reveal = remember { Animatable(0f).apply { updateBounds(0f, 1.4f) } }
        SideEffect {
            StageSnap.probe = {
                fun off(v: Float, stops: FloatArray) = stops.none { abs(v - it) < .003f }
                ed.pvDrag || off(ed.pv, PV_STOPS) || off(ed.sv, floatArrayOf(-1f, 0f, 1f)) || reveal.value > .002f && reveal.value < .998f
            }
        }
        val stTop = statusTop()
        // halaman trim mendorong editor di bawahnya, persis seperti Settings mendorong beranda
        Box(Modifier.fillMaxSize()
            .drawBehind { if (ed.trimSlide > 0f) drawRect(androidx.compose.ui.graphics.Color.Black) }
            .parallaxUnder { ed.trimSlide }
            .drawBehind { if (ed.trimSlide > 0f) drawRect(cs.surface) }) {
        Column(Modifier.fillMaxSize()) {
            // transisi dari New project: top bar turun, wadah stage menunggu wadah morph tiba
            // ruang header (isinya digambar di lapisan atas, lihat EditorTop): normal = tinggi penuh; preview besar ATAU rasio vertikal = tinggal celah status bar
            Box(Modifier.layout { _, c ->
                val full = (stTop + 52.dp).roundToPx(); val keep = stTop.roundToPx().coerceAtMost(full)
                val qh = max(zoom(), bleedT.coerceIn(0f, 1f))
                val h = (full + (keep - full) * qh).roundToInt()
                layout(c.maxWidth, h) { }
            })
            Box(Modifier.weight(1f).heightIn(min = 72.dp).fillMaxWidth()) {
                StageView(ed, Modifier.fillMaxSize().graphicsLayer { alpha = MorphHub.stageBoxAlpha() }.onGloballyPositioned { lc ->
                    val b = lc.boundsInRoot(); stageB = b; val pr = ed.project; val g = stageGeo(pr, b.width, b.height, stagePad(dnS))
                    val cw = pr.canvas.w * g.k; val chh = pr.canvas.h * g.k
                    val cvr = androidx.compose.ui.geometry.Rect(b.left + g.cx - cw / 2, b.top + g.cy - chh / 2, b.left + g.cx + cw / 2, b.top + g.cy + chh / 2)
                    ed.stageCanvas = cvr
                    onStage(cvr)
                    MorphHub.nm?.let {
                        it.stageBox = androidx.compose.ui.geometry.Rect(b.left, b.top, b.right, b.bottom); it.canvasRect = cvr
                    }
                })
                // mode besar = hanya menonton: sentuhan di stage tidak mengubah seleksi / objek
                if (ed.stageBig) Box(Modifier.matchParentSize().deadTouch(true))
                if (ed.panel == null) StageZoomButton(ed, zoom, Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 6.dp).graphicsLayer { alpha = MorphHub.stageBoxAlpha() * (1f - sstep(0f, .6f, reveal.value)) * (1f - sstep(0f, .5f, -ed.pv)) * (1f - sstep(0f, .5f, gA.value)) })
            }
            // pegangan kecil di batas preview / kontrol bawah: tarik = ubah ukuran preview, atau (bila sheet terbuka) panjang sheet
            PreviewHandle(ed, { (reveal.value <= .01f || reveal.value >= .98f) && !gOn }, Modifier.graphicsLayer { alpha = MorphHub.stageBoxAlpha() * (1f - sstep(0f, .5f, gA.value)) })
            // progres pindah halaman di dalam sheet morph (inspektur -> Motion curve): 0 = halaman utama, 1 = sub-halaman
            val sub = remember { Animatable(0f).apply { updateBounds(0f, 1.2f) } }
            val sheetCh = remember { MorphChannel().also { it.p = { reveal.value } } }
            val ready = remember { BooleanArray(1) }
            var mounted by remember { mutableStateOf<PanelSpec?>(null) }
            // kontrol idle TETAP dikomposisi (posisi scroll dock & isi timeline tidak hilang -> tidak berkedip saat tutup);
            // setelah sheet selesai terbuka hanya tidak ditempatkan (tidak digambar, tidak bisa disentuh)
            var idleGone by remember { mutableStateOf(false) }
            LaunchedEffect(ed.panel) {
                val pn = ed.panel
                if (pn != null) {
                    mounted = pn; ed.stageBig = false
                    // inspektur / panel objek: pegas membal halus (komponen tumbuh, sedikit melewati ukuran akhir lalu mengendap);
                    // sheet lain: naik dari bawah, hampir kritis (tanpa membal) supaya mulus
                    // sheet titik (compact, mis. Warp / Mask dari dock): hampir kritis, karena melewati ukuran akhir membuat stage + overlay titik ikut berayun dan terasa tidak mulus
                    reveal.animateTo(1f, if (m.reduced) tween(180) else if (pn.morph && pn.compact) spring<Float>(.95f, 380f, .0005f) else if (pn.morph) spring<Float>(.82f, 340f, .0005f) else spring<Float>(.92f, 430f, .0005f))
                    idleGone = true
                } else {
                    idleGone = false
                    reveal.animateTo(0f, if (m.reduced) tween(160) else spring<Float>(.96f, if (mounted?.morph == true) 520f else 640f, .002f)); mounted = null; ready[0] = false; DockPress.key = null
                    sub.snapTo(0f)
                }
            }
            val subOn = ed.subs.isNotEmpty()
            LaunchedEffect(subOn) { sub.animateTo(if (subOn) 1f else 0f, if (m.reduced) tween(160) else spring<Float>(.86f, 400f, .0005f)) }
            val spec = ed.panel ?: mounted
            val subFrac = ed.subs.lastOrNull()?.frac
            val navDp = navBottom().value
            val limDp = H.value - topH.value - 130f
            val isMorph = spec?.morph == true
            // ---- tinggi untuk bottom sheet biasa ----
            val normal = if (spec != null) {
                val want = if (subFrac != null) H.value * subFrac else if (spec.dp != null) spec.dp + navDp else H.value * spec.frac
                min(want, limDp)
            } else 0f
            val full = H.value - topH.value - 88f
            val live = normal
            val keep = remember { FloatArray(1) }
            if (ed.panel != null) keep[0] = live
            // tinggi sheet: saat PERTAMA terbuka langsung dipasang di tinggi tujuan (sheet naik utuh, tidak memuai);
            // spring tinggi hanya dipakai untuk pindah sheet / normal<->full saat sheet sudah terbuka
            val hA = remember { Animatable(0f) }
            val tgt = if (ed.panel != null) live else keep[0]
            LaunchedEffect(tgt, ed.panel != null) {
                if (ed.panel == null) return@LaunchedEffect
                if (!ready[0]) { hA.snapTo(tgt); ready[0] = true } else hA.animateTo(tgt, androidx.compose.animation.core.spring(.9f, 520f, .05f))
            }
            // tinggi dasar (meluncur saat pindah sheet) lalu dibentuk oleh sv: menggepeng ke ~60% (min 160dp) / memanjang sampai `full`
            val nmCmp = (live * .6f).coerceAtLeast(160f).coerceAtMost(live)
            val sheetH: () -> Float = {
                val b = if (ready[0]) hA.value else tgt; val v = ed.sv
                if (v >= 0f) b + (min(nmCmp, b) - b) * v else b + (max(full, b) - b) * (-v)
            }
            // ---- tinggi untuk sheet morph: halaman utama & sub-halaman (curva) punya tinggi tetap sendiri ----
            // sheet bertinggi tetap (spec.dp) tidak boleh terpotong: kanvas yang mengecil, boleh sampai 72dp di layar pendek
            val mainDpT = if (spec != null) spec.dp?.let { min(it + navDp, H.value - topH.value - 72f) } ?: min(H.value * spec.frac, limDp) else 0f
            // induk <-> anak yang tingginya beda: tinggi sheet MELUNCUR dengan pegas (bukan loncat). Selama sheet masih membuka / menutup nilainya langsung dipasang.
            val settled by remember { derivedStateOf { reveal.value >= .98f } }
            val mainA = remember { Animatable(mainDpT) }
            LaunchedEffect(mainDpT, settled) { if (settled && ed.panel != null && mainDpT > 0f) mainA.animateTo(mainDpT, if (spec?.compact == true) spring<Float>(1f, 380f, .005f) else spring<Float>(.9f, 460f, .01f)) else mainA.snapTo(mainDpT) }
            val mainBase = if (!settled || spec == null) mainDpT else mainA.value
            // pegangan: sheet alat (spec.dp) bisa menggepeng (header memadat, lihat SheetDims.COMPACT_SAVE) dan memanjang; sheet lain hanya memanjang
            val fullLim = H.value - topH.value - 88f
            // sheet titik (spec.compact) sudah dibuat pendek dan tetap: pegangan sv tidak mengubah tingginya
            val cmpct = spec?.compact == true
            val saveDp = if (spec?.dp != null && !cmpct) SheetDims.COMPACT_SAVE else 0f
            val extDp = if (spec == null || cmpct) 0f else if (spec.dp != null) min(130f, fullLim - mainBase).coerceAtLeast(0f) else (fullLim - mainBase).coerceIn(0f, 200f)
            val mainDp: () -> Float = { val v = ed.sv.coerceIn(-1.2f, 1.2f); mainBase + if (v >= 0f) -saveDp * v else -extDp * v }
            val subHold = remember { FloatArray(1) { .62f } }
            if (subFrac != null) subHold[0] = subFrac
            val subDp = min(H.value * subHold[0], limDp)
            val idleGeo = remember(ed) { PvCtx(ed.pvGeo::disp, ed.pvGeo::inv, PV_STOPS, PV_LVLS) }
            SideEffect {
                ed.pvCtx = if (ed.panel == null) idleGeo
                else if (isMorph) sheetCtx(if (ed.subs.isEmpty()) saveDp * dnS else 0f, if (ed.subs.isEmpty()) extDp * dnS else 0f, false)
                else sheetCtx((normal - nmCmp).coerceAtLeast(0f) * dnS, (full - normal).coerceAtLeast(0f) * dnS, true)
            }
            SideEffect { view.keepScreenOn = ed.playing || ExportBus.state.value is ExportState.Run }
            val tlIdle: () -> Color = { cs.timelinePanel(ed.scope.isNotEmpty()) }
            // pipet aktif: sheet meluncur turun dan memudar, preview mengambil seluruh ruangnya
            val dropK = remember { Animatable(0f) }
            LaunchedEffect(ed.eyedrop != null) {
                dropK.animateTo(if (ed.eyedrop != null) 1f else 0f, if (m.reduced) tween(140) else spring<Float>(.86f, 300f, .001f))
            }
            // bawah: IdleStack menyusun baris kontrol, breadcrumb, timeline, dock, dan transport mini dari ukuran preview (pv); lihat PreviewHandle.kt
            val tl0Dp = (sh * .29f).coerceIn(170f, 256f) + 8f   // timeline lapang: 4-5 baris terlihat
            val tlCDp = 122f
            val tlExtraDp = ((H.value - 560f) * .5f - 32f).coerceIn(40f, 120f)
            Box {
            CompositionLocalProvider(LocalSheetMorph provides sheetCh) {
                SheetRegion(reveal, sheetCh, isMorph, !idleGone, spec != null, ed.panel == null,
                    targetDp = { if (isMorph) mainDp() + (subDp - mainDp()) * sub.value.coerceIn(0f, 1.2f) else sheetH() },
                    panelDp = { if (isMorph) max(mainDp(), subDp) else sheetH() },
                    away = { dropK.value },
                    idle = {
                        val curveOpen = remember { mutableStateOf(false) }
                        val kfId = (ed.sel as? ClipSel)?.id?.takeIf { ed.clipOf(it) != null }
                        val tlBgA by animateColorAsState(cs.surface, tween(380), label = "tlbg2")   // timeline tanpa bingkai: warna latar halaman
                        IdleStack(ed, tl0Dp, tlCDp, tlExtraDp, square = { sqT.coerceIn(0f, 1f) },
                            gest = { gA.value }, readout = { if (showRd) GestureReadout(ed) },
                            controls = {
                                // kiri -> kanan: Play/Pause (morph), Keyframe, Kurva (muncul bila ada yang berubah antar keyframe) ... Undo, Redo
                                Row(Modifier.fillMaxWidth().deadTouch(gOn).graphicsLayer { val e = MorphHub.barsIn(); alpha = sstep(.1f, .7f, e) * (1f - sstep(0f, .5f, gA.value)); translationY = (1f - e) * 140.dp.toPx() }.padding(start = 8.dp, end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    MorphPart(sheetCh, "tile", false) { PlayButton(ed.playing, compact = true) { hap.click(); ed.toggle() } }
                                    KfControls(ed, kfId, curveOpen, sheetCh, Modifier)
                                    Spacer(Modifier.weight(1f))
                                    Row(Modifier.morphAside(sheetCh, 1f, 0f)) {
                                        HistBtn(false, ed.canUndo, { ed.undo() }, Modifier.size(48.dp))
                                        HistBtn(true, ed.canRedo, { ed.redo() }, Modifier.size(48.dp))
                                    }
                                }
                            },
                            crumb = { Box(Modifier.deadTouch(gOn).morphAside(sheetCh, 0f, -1f)) { Breadcrumb(ed) } },
                            timeline = {
                                // timeline = WADAH yang berubah bentuk jadi wadah sheet (MorphFrame "tl"), atau jadi daftar kurva.
                                // Tingginya dari IdleStack; saat preview besar (pv > .55) tidak menerima sentuhan lagi.
                                val tlDead by remember { derivedStateOf { ed.pv > .55f || ed.stageGest != 0 } }
                                TimelineHost(ed, kfId, curveOpen, sheetCh, tlBgA, Modifier.padding(top = 2.dp).fillMaxSize().deadTouch(tlDead)) {
                                    Timeline(ed, Modifier.graphicsLayer { val e = MorphHub.barsIn(); alpha = sstep(.1f, .7f, e); translationY = (1f - e) * 100.dp.toPx() }.fillMaxSize())
                                }
                            },
                            dock = {
                                Box(Modifier.deadTouch(gOn).graphicsLayer { alpha = MorphHub.dockAlpha() }) {
                                    // daftar kurva aktif: dock berubah jadi Back + Reset curves
                                    val dockCurve = if (curveOpen.value && kfId != null) {
                                        DockCurve({ curveOpen.value = false }, { hap.confirm(); resetCurves(ed, kfId) }, !ed.playing && !curvesAreDefault(ed, kfId))
                                    } else null
                                    Dock(ed, pickMedia, onAudio, onRecord, dockCurve)
                                }
                            },
                            transport = { BigTransport(ed) })
                    },
                    sheet = {
                        if (spec != null) {
                            if (spec.morph) MorphPanel(ed, spec, sub, mainDp, subDp)
                            else SheetPanel(ed, spec, normal, full)
                        }
                    })
            }
            }
        }
        GestureSilhouette(ed) { stageB }
        EditorTop(ed, { bleedT.coerceIn(0f, 1f) }, zoom, { MorphHub.barsIn() }, onBack)
        PreparingPill(ed, Modifier.align(Alignment.TopCenter).padding(top = statusTop() + 62.dp))
        OptimizingOverlay(ed)
        }
        if (ed.batchSheet) BatchReplaceSheet(ed)
        SearchPageHost(ed)
        TransSearchHost(ed)
        ReplaceClipHost(ed)
        ExportPage(ed)
    }
}

/**
 * Wadah bawah editor. Satu progres `reveal` (0 = kontrol idle, 1 = sheet terbuka) menggerakkan semuanya.
 *  - [morph] (inspektur / panel objek): TIDAK ada permukaan sheet yang membesar. Idle & panel duduk di dasar wadah, tinggi wadah memuai
 *    mengikuti `reveal` (stage ikut menyesuaikan), dan tiap komponen bermorph ke pasangannya (MorphPart). Wadah kartu digambar di belakang keduanya.
 *  - bukan morph: bottom sheet murni. Sheet berukuran tetap, hanya TERGESER dari bawah layar ke atas (dan sebaliknya saat ditutup).
 */
@Composable
private fun SheetRegion(
    reveal: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, ch: MorphChannel, morph: Boolean, idleOn: Boolean, sheetOn: Boolean, closing: Boolean,
    targetDp: () -> Float, panelDp: () -> Float, away: () -> Float,
    idle: @Composable () -> Unit, sheet: @Composable () -> Unit,
) {
    val held = remember { IntArray(1) }
    // sheet tidak pernah menutupi kanvas: apa pun yang berada di atas batas wilayah ini (selama animasi) dipotong
    val regionMod = (if (morph) Modifier.drawWithContent {
        if (sheetOn) clipRect(top = 0f, bottom = size.height + 200.dp.toPx()) { this@drawWithContent.drawContent() } else drawContent()
    }.drawBehind { ch.drawContainers(this) } else Modifier.clipToBounds()).onGloballyPositioned { ch.region = it }
    androidx.compose.ui.layout.Layout(content = {
        Box(if (morph) Modifier else Modifier.graphicsLayer {
            val r = reveal.value.coerceIn(0f, 1f); val sc = 1f - .05f * r
            alpha = (1f - r * 1.6f).coerceIn(0f, 1f); scaleX = sc; scaleY = sc
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 0f)
        }) { idle() }
        if (sheetOn) Box { sheet(); if (closing) Box(Modifier.matchParentSize().deadTouch(true)) }
    }, modifier = regionMod) { ms, c ->
        val w = c.maxWidth; var i = 0
        val ip = ms[i++].measure(androidx.compose.ui.unit.Constraints(w, w, 0, c.maxHeight))
        held[0] = ip.height
        val r = reveal.value.coerceAtLeast(0f)
        val rr = if (morph) r else r.coerceAtMost(1f)
        val tgt = targetDp() * density
        val k = if (sheetOn) away().coerceIn(0f, 1f) else 0f
        val h = ((if (sheetOn) held[0] + (tgt - held[0]) * rr else held[0].toFloat()) * (1f - k)).roundToInt().coerceIn(0, c.maxHeight)
        val spx = (panelDp() * density).roundToInt().coerceAtLeast(1)
        val sp = if (sheetOn) ms[i].measure(androidx.compose.ui.unit.Constraints.fixed(w, spx)) else null
        layout(w, h) {
            if (morph) {
                // dasar wadah = dasar layar: kedua sisi menempel ke bawah, jadi posisi layar asli & tujuan tiap komponen tetap (hanya morph yang bergerak)
                if (idleOn) ip.place(0, h - ip.height)
                // menyingkir: tepi atas panel ikut turun bersama wadah, sambil mengecil dan memudar
                sp?.placeWithLayer(0, h - (sp.height * (1f - k)).roundToInt()) {
                    val a = away().coerceIn(0f, 1f); alpha = 1f - sstep(.25f, .95f, a); scaleX = 1f - .1f * a
                }
            } else {
                // bottom sheet: sisi atas sheet naik tepat sebesar tinggi sheet x progres (geser murni, tanpa mengubah bentuk)
                if (idleOn) ip.place(0, 0)
                sp?.placeWithLayer(0, (h - spx * r.coerceIn(0f, 1f) * (1f - k)).roundToInt()) { alpha = 1f - sstep(.25f, .95f, away().coerceIn(0f, 1f)) }
            }
        }
    }
}

/**
 * Sheet morph (semua sheet alat: inspektur, crop, efek, adjust, FX, vektor, objek, kurva dari timeline).
 *  - Kartu sheet = MorphFrame "tl": pasangan wadah timeline (posisi, tinggi, sudut, warna ikut berubah). Sudut bawahnya "bleed" ke luar layar.
 *  - Bilah bawah: Batal <- capsule dock ("dock"), Selesai <- tombol centang dock ("done").
 *  - Halaman utama dan sub-halaman (Motion curve) berukuran tetap & menempel di dasar; perpindahan di antaranya memakai kanal `sub`.
 */
@Composable
private fun MorphPanel(ed: EditorState, spec: PanelSpec, sub: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>, mainDp: () -> Float, subDp: Float) {
    val cs = MaterialTheme.colorScheme
    val sch = LocalSheetMorph.current; val mo = LocalMotion.current
    // sheet titik: header / rel / panggung selalu dalam bentuk padat (pv = 1), tidak ikut pegangan sv
    val pvLocal: () -> Float = remember(ed, spec.compact) { if (spec.compact) ({ 1f }) else ({ ed.sv }) }
    val subCh = remember { MorphChannel().also { it.p = { sub.value } } }
    val holder = remember { arrayOfNulls<SubSpec>(1) }
    val cur = ed.subs.lastOrNull(); if (cur != null) holder[0] = cur
    val subSpec = cur ?: holder[0]
    val orig = remember(spec.parent ?: spec) { ed.project }   // untuk tombol Batal; sheet anak berbagi asal yang sama dengan induknya, jadi Batal di induk juga membatalkan isi sheet anak
    val showMain by remember { derivedStateOf { ed.subs.isEmpty() || sub.value < .999f || spec.page } }
    val showSub by remember { derivedStateOf { ed.subs.isNotEmpty() || sub.value > .001f } }
    MorphFrame(sch, "tl", true, Modifier.fillMaxSize(), bg = { cs.surface }, radius = 32.dp, bleed = 40.dp) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { subCh.region = it }.drawBehind { subCh.drawContainers(this) }) {
            CompositionLocalProvider(LocalSubMorph provides (if (spec.page) null else subCh), LocalSheetPv provides pvLocal) {
                if (showMain) Box(Modifier.fillMaxWidth().fixedH(mainDp).align(Alignment.BottomStart)) {
                    // induk <-> anak = MORPH, bukan geser. Dua lapis ditumpuk di tempat yang sama dan satu progres `pc` (0 = induk, 1 = anak, atau sebaliknya saat kembali):
                    //  - seekbar & tombol play ada di kedua halaman pada posisi sama: tidak bergerak (salinan sisi asal disembunyikan, `pageShared`)
                    //  - judul bertukar di tempat; bilah bawah memudar bergantian
                    //  - kartu tema yang diketuk MEMBESAR dan berubah bentuk jadi rel alatnya (wadah, sudut, warna melebur); kartu lain menyingkir. Kembali = kebalikannya.
                    val pc = remember { Animatable(1f).apply { updateBounds(0f, 1.2f) } }
                    val pcCh = remember { MorphChannel().also { it.p = { pc.value } } }
                    var shownSp by remember { mutableStateOf(spec) }
                    var prevSp by remember { mutableStateOf<PanelSpec?>(null) }
                    // pv (tinggi header: normal / padat) halaman ASAL saat perpindahan dimulai. Header halaman tujuan meluncur dari nilai ini ke nilainya sendiri mengikuti pc,
                    // jadi seekbar / play / judul bergeser mulus ke bentuk padat (sheet titik) atau sebaliknya. Dulu pv semua halaman langsung ikut sheet tujuan: header MELOMPAT.
                    val pvFrom = remember { FloatArray(1) }
                    LaunchedEffect(spec) {
                        if (spec !== shownSp) {
                            // sheet titik (compact): pegas lebih lembut & selaras dengan tinggi sheet (lihat mainA) supaya induk <-> anak mulus
                            val soft = spec.compact || shownSp.compact
                            val boxed = spec.layer > 0 && shownSp.layer > 0
                            pvFrom[0] = if (shownSp.compact) 1f else ed.sv
                            prevSp = shownSp; shownSp = spec; pc.snapTo(0f)
                            // halaman tujuan langsung bisa disentuh begitu morph hampir sampai (97%); ekor pegas jalan sendiri tanpa menahan apa pun
                            kotlinx.coroutines.coroutineScope {
                                launch { pc.animateTo(1f, if (mo.reduced) tween(160) else if (spec.fast && prevSp?.fast == true) spring<Float>(.78f, 700f, .001f) else if (boxed) (if (maxOf(spec.layer, prevSp?.layer ?: 0) <= 2) spring<Float>(.86f, 460f, .001f) else spring<Float>(.8f, 480f, .001f)) else if (soft) spring<Float>(1f, 380f, .005f) else spring<Float>(.88f, 430f, .01f)) }
                                snapshotFlow { pc.value }.first { it >= .97f }
                                prevSp = null
                            }
                        }
                    }
                    Box(Modifier.fillMaxSize().morphOut(if (spec.page) null else subCh, 0f, .3f).onGloballyPositioned { pcCh.region = it }.drawBehind { pcCh.drawContainers(this) }) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                for (sp in listOfNotNull(prevSp, shownSp)) androidx.compose.runtime.key(sp) {
                                    val isB = sp === shownSp
                                    val role = remember(isB) { PageRole(pcCh, isB) }
                                    val other = if (isB) prevSp else shownSp
                                    val deeper = remember { BooleanArray(1) }
                                    val peak = remember { IntArray(1) }
                                    val split = remember { BooleanArray(1) }
                                    if (other != null && other !== sp) {
                                        deeper[0] = sp.layer > other.layer; peak[0] = maxOf(sp.layer, other.layer)
                                        split[0] = (sp.split && sp.parent === other) || (other.split && other.parent === sp)
                                    }
                                    // pv milik halaman ini sendiri (halaman titik selalu padat = 1, lainnya ikut pegangan sv); halaman tujuan meluncur dari pv asal (pvFrom)
                                    val pagePv: () -> Float = remember(sp, isB) {
                                        {
                                            val own = if (sp.compact) 1f else ed.sv
                                            if (isB) { val q = pc.value.coerceIn(0f, 1f); pvFrom[0] + (own - pvFrom[0]) * q } else own
                                        }
                                    }
                                    CompositionLocalProvider(LocalPage provides role, LocalPageDeeper provides deeper[0], LocalPagePeak provides peak[0], LocalPageSplit provides split[0], LocalWizTitle provides sp.wizIdx, LocalSheetPv provides pagePv) {
                                        // ada elemen yang terbang ke halaman tujuan: halaman asal memudar sedikit lebih lambat supaya elemen itu tetap terlihat selama terbang
                                        Box(Modifier.fillMaxSize().zIndex(if (deeper[0] && sp.layer > 0) 1f else 0f).graphicsLayer { if (!isB && !(sp.layer > 0 && shownSp.layer > 0)) alpha = 1f - (if (pcCh.anyPaired()) sstep(.14f, .42f, pc.value) else sstep(0f, .26f, pc.value)) }.deadTouch(!isB)) { sp.content() }
                                    }
                                }
                            }
                            // SATU bilah bawah untuk seluruh rantai sheet: Batal -> Back, Selesai menyusut, undo / redo tumbuh (tidak diganti, tidak diulang animasinya)
                            if (!spec.page) {
                                val cur = shownSp
                                SheetBar(ed, sch, cur.parent != null, { ed.live(orig); ed.commit(); ed.closePanel() }, { ed.back() }, { ed.closePanel() }, cur.undoKey ?: cur, cur.undoAlways, cur.action, cur.bare, cur.middle, ed.barSearch.lastOrNull { it.owner === cur }, trash = cur.trash)
                            }
                        }
                    }
                }
                if (showSub && subSpec != null) Box(Modifier.fillMaxWidth().height(subDp.dp).align(Alignment.BottomStart).padding(top = 8.dp)) { subSpec.content() }
            }
        }
    }
}

/** Tinggi tetap (dp) yang dibaca di fase layout: sheet memanjang / menggepeng tiap frame tanpa merekomposisi isinya. */
private fun Modifier.fixedH(dp: () -> Float): Modifier = this.layout { m, c ->
    val h = (dp() * density).roundToInt().coerceAtLeast(0)
    val p = m.measure(c.copy(minHeight = h, maxHeight = h))
    layout(p.width, h) { p.place(0, 0) }
}

/* ================= preview besar ================= */

/**
 * Tombol perbesar / perkecil preview: hanya ikon (tanpa latar). Dua panah diagonal digambar sendiri; menurut progres [zoom] kepalanya bergeser ke tengah
 * dan berbalik arah (panah keluar -> panah masuk). Ditekan: mengempis lalu membal; aksi jalan saat jari menyentuh. Area sentuh 48dp.
 */
@Composable
private fun StageZoomButton(ed: EditorState, zoom: () -> Float, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val sc = remember { Animatable(1f) }
    val ink = cs.onSurface
    Box(modifier.size(48.dp).tapDown(true, { p ->
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { sc.animateTo(if (p) .78f else 1f, if (p) spring<Float>(.6f, 1000f) else spring<Float>(.34f, 520f)) }
    }, { hap.click(); ed.stageBig = !ed.stageBig }), Alignment.Center) {
        Canvas(Modifier.size(24.dp).graphicsLayer { scaleX = sc.value; scaleY = sc.value }) {
            val u = size.width / 24f; val q = zoom().coerceIn(0f, 1f); val s = 1f - 2f * q   // s: +1 panah keluar, -1 panah masuk
            // jarak antar panah dilonggarkan: ujung batang (keluar) / kepala panah (masuk) tidak lagi saling menempel di tengah
            val sw = 2.3f * u; val leg = 5f * u * s
            val tip = (5.5f + 3.6f * q) * u; val far = (9.2f - 5.7f * q) * u
            fun arrow(tx: Float, ty: Float, fx: Float, fy: Float, d: Float) {
                drawLine(ink, Offset(tx, ty), Offset(fx, fy), sw, StrokeCap.Round)
                drawLine(ink, Offset(tx, ty), Offset(tx + d * leg, ty), sw, StrokeCap.Round)
                drawLine(ink, Offset(tx, ty), Offset(tx, ty + d * leg), sw, StrokeCap.Round)
            }
            arrow(tip, tip, far, far, 1f)
            arrow(size.width - tip, size.height - tip, size.width - far, size.height - far, -1f)
        }
    }
}

/**
 * Transport mini di mode preview penuh: Play/Pause + slider timeline + penunjuk waktu. Transisi dari preview besar (pv .5 -> 1) = TIGA komponen
 * yang meluncur dari asalnya, bukan muncul dari bawah: play dari tombol play baris kontrol (posisi + ukuran), slider dari jalur ruler timeline,
 * waktu dari kapsul waktu playhead (menyusuri slider ke kanan). Semuanya satu progres (pv) yang sama, jadi menempel ke pegangan.
 */
@Composable
private fun BigTransport(ed: EditorState, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val live by remember { derivedStateOf { ed.pv > .7f } }
    val screenW = LocalConfiguration.current.screenWidthDp
    Row(modifier.fillMaxWidth().deadTouch(!live).padding(start = 8.dp, end = 18.dp, top = 10.dp, bottom = 10.dp + navBottom()), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.graphicsLayer {
            val k = (ed.pv * 2f - 1f).coerceIn(0f, 1f); val e = 1f - k
            val ctrlCy = ed.pvGeo.ctrl / 2f   // pusat play di baris kontrol
            translationX = -12.dp.toPx() * e; translationY = (ctrlCy - 40.dp.toPx()) * e
            val sc = .8f + .2f * k; scaleX = sc; scaleY = sc
            alpha = sstep(0f, .4f, k)
        }) { PlayButton(ed.playing) { hap.click(); ed.toggle() } }
        Spacer(Modifier.width(6.dp))
        MiniSeek(ed, Modifier.weight(1f).graphicsLayer {
            val k = (ed.pv * 2f - 1f).coerceIn(0f, 1f); val e = 1f - k
            translationY = (ed.pvGeo.ctrl + 17.dp.toPx() - 40.dp.toPx()) * e   // dari jalur ruler timeline
            val sx = .55f + .45f * k; scaleX = sx
            alpha = sstep(0f, .5f, k)
        })
        Spacer(Modifier.width(12.dp))
        Text(fmtLabel(ed.t, ed.project.fps) + " / " + fmtLabel(ed.dur(), ed.project.fps), Modifier.graphicsLayer {
            val k = (ed.pv * 2f - 1f).coerceIn(0f, 1f); val e = 1f - k
            // dari kapsul waktu playhead (tengah layar) menyusuri slider ke ujung kanan
            translationX = -(screenW.dp.toPx() / 2f - 18.dp.toPx() - size.width / 2f) * e
            translationY = (ed.pvGeo.ctrl + 17.dp.toPx() - 40.dp.toPx()) * e
            alpha = sstep(0f, .5f, k)
        }, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, softWrap = false)
    }
}

/** Slider timeline polos untuk mode preview besar: seret = geser playhead (play dijeda selama menyeret lalu dilanjutkan), trek menebal saat disentuh. */
@Composable
private fun MiniSeek(ed: EditorState, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    var down by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (down) 1f else 0f, spring(.5f, 600f), label = "ms-g")
    val track = cs.onSurface.copy(alpha = .18f); val fill = cs.primary; val handle = cs.onSurface
    val d = ed.dur().coerceAtLeast(.001); val frac = (ed.t / d).toFloat().coerceIn(0f, 1f)
    Canvas(modifier.height(48.dp).pointerInput(ed) {
        awaitEachGesture {
            val d0 = awaitFirstDown(requireUnconsumed = false)
            val pad = 14.dp.toPx(); val usable = (size.width - 2 * pad).coerceAtLeast(1f)
            fun at(x: Float): Double = ((x - pad) / usable).coerceIn(0f, 1f).toDouble() * ed.dur()
            val wasPlaying = ed.playing
            ed.touchStart(); down = true; hap.tick()
            ed.seekTo(at(d0.position.x)); d0.consume()
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.first()
                if (!ch.pressed) break
                ed.seekTo(at(ch.position.x)); ch.consume()
            }
            down = false
            if (wasPlaying) ed.play()
        }
    }) {
        val pad = 14.dp.toPx(); val usable = (size.width - 2 * pad).coerceAtLeast(1f); val cy = size.height / 2
        val th = (6.dp.toPx() + 4.dp.toPx() * grow); val x = pad + usable * frac
        drawRoundRect(track, Offset(pad, cy - th / 2), Size(usable, th), CornerRadius(th / 2))
        drawRoundRect(fill, Offset(pad, cy - th / 2), Size((x - pad).coerceAtLeast(th), th), CornerRadius(th / 2))
        val hh = 22.dp.toPx() + 8.dp.toPx() * grow; val hw = 4.dp.toPx() - 1.dp.toPx() * grow
        drawRoundRect(handle, Offset(x - hw / 2, cy - hh / 2), Size(hw, hh), CornerRadius(hw / 2))
    }
}

/**
 * Bilah bawah sheet (gaya YouTube Create): SATU bilah untuk seluruh rantai sheet (induk -> anak -> cucu), tidak diganti tiap halaman.
 * Induk: "Batal" (kiri) + "Selesai" (kanan). Anak: "Back" (kiri, tanpa latar) + undo / redo (kanan).
 * Perpindahannya MORPH di tempat: latar tombol kiri melebur, label "Batal" bertukar jadi panah + Back, "Selesai" menyusut ke tepi,
 * slot undo / redo tumbuh dari titik. Tombol yang sama tidak pernah dianimasikan ulang.
 * Pasangan morph \"dock\" (wadah kiri <-> kapsul dock) dan \"done\" (tombol kanan <-> tombol centang dock) tetap, jadi saat sheet menutup bilah ini mengecil kembali ke dock.
 */
/** isi tengah terakhir bilah bawah, ditahan selama animasi keluar */
private class MidHold { var f: (@Composable () -> Unit)? = null }

@Composable
private fun SheetBar(ed: EditorState, sch: MorphChannel?, solo: Boolean, onCancel: () -> Unit, onBack: () -> Unit, onDone: () -> Unit, key: Any, histAlways: Boolean = false, action: SheetAction? = null, bare: Boolean = false, middle: (@Composable () -> Unit)? = null, search: BarSearch? = null, trash: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val mo = LocalMotion.current
    // s: 0 = sheet induk, 1 = sheet anak (pegas cepat, hampir kritis: berbobot tapi tidak goyang)
    val s by animateFloatAsState(if (solo) 1f else 0f, if (mo.reduced) tween(120) else spring(.86f, 620f), label = "bar-solo")
    // undo muncul hanya setelah ada perubahan di sheet ini (atau rantai sheet ini); redo hanya setelah undo dipakai di sini
    val base = remember(key) { ed.histNet }
    var undone by remember(key) { mutableStateOf(false) }
    // undo / redo HANYA di sheet anak ([solo]); sheet induk (di samping Selesai) tidak punya. [key] = awal rantai sheet, jadi pindah halaman tidak menyembunyikan undo.
    // [histAlways] tidak lagi dipakai (sheet induk, termasuk sheet titik, tanpa undo / redo).
    val showUndo = solo && ed.histNet > base && ed.canUndo
    val showRedo = solo && undone && ed.canRedo
    val sc = s.coerceIn(0f, 1f)
    // tombol kanan: "Selesai" di sheet induk biasa, tombol AKSI (mis. Paste) selama sheet punya [action] (induk maupun anak), hilang di sheet [bare] / anak biasa
    val actK by animateFloatAsState(if (action != null) 1f else 0f, if (mo.reduced) tween(120) else spring(.86f, 620f), label = "bar-act")
    val bareK by animateFloatAsState(if (bare) 1f else 0f, if (mo.reduced) tween(120) else spring(.86f, 620f), label = "bar-bare")
    val rk: () -> Float = { ((1f - s.coerceIn(0f, 1f) * (1f - actK.coerceIn(0f, 1f))) * (1f - bareK.coerceIn(0f, 1f))).coerceIn(0f, 1f) }
    val lastAct = remember { arrayOfNulls<SheetAction>(1) }; if (action != null) lastAct[0] = action
    val shownAct = if (action != null || actK > .02f) lastAct[0] else null
    val actOn = action?.enabled?.invoke() ?: true
    val actA by animateFloatAsState(if (actOn) 1f else .4f, tween(120), label = "bar-act-a")
    val midA = remember { androidx.compose.animation.core.Animatable(0f) }   // mulai dari 0: kapsul selalu TUMBUH, juga saat sheet baru dibuka
    LaunchedEffect(middle != null) { midA.animateTo(if (middle != null) 1f else 0f, if (mo.reduced) tween(120) else spring(.72f, 340f)) }
    val midK = midA.value
    val lastMid = remember { MidHold() }; if (middle != null) lastMid.f = middle
    val mid = if (middle != null || midK > .02f) lastMid.f else null
    // kapsul Search (sheet Font / Add effect): tumbuh di sisi kanan, sebaris dengan Back
    val findK by animateFloatAsState(if (search != null) 1f else 0f, if (mo.reduced) tween(120) else spring(.72f, 420f), label = "bar-find")
    val lastFind = remember { arrayOfNulls<BarSearch>(1) }; if (search != null) lastFind[0] = search
    val find = if (search != null || findK > .02f) lastFind[0] else null
    val trashK by animateFloatAsState(if (trash != null) 1f else 0f, if (mo.reduced) tween(120) else spring(.62f, 420f), label = "bar-trash")
    val backAt = remember { arrayOfNulls<LayoutCoordinates>(1) }; val doneAt = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth().padding(start = (16f - 6f * sc).dp, end = (16f - 4f * sc).dp, top = 12.dp, bottom = 12.dp + navBottom()),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        MorphFrame(sch, "dock", true, Modifier.height(48.dp).onGloballyPositioned { backAt[0] = it }.melar(), bg = { cs.surfaceContainerHighest.copy(alpha = 1f - s.coerceIn(0f, 1f)) }, radius = 24.dp) {
            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(24.dp)).clickable(remember { MutableInteractionSource() }, null) { hap.click(); if (solo) onBack() else onCancel() }
                .padding(horizontal = (26f - 10f * sc - 6f * midK.coerceIn(0f, 1f)).dp).morphInAt(sch, 2), Alignment.Center) {
                Text("Batal", Modifier.shrinkW { 1f - s }.graphicsLayer { alpha = 1f - sstep(0f, .55f, s) }, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(600), maxLines = 1, softWrap = false)
                Row(Modifier.shrinkW { s }.graphicsLayer { alpha = sstep(.45f, 1f, s) }, verticalAlignment = Alignment.CenterVertically) {
                    Ic(Sym.ArrowBack, size = 20.dp); Spacer(Modifier.width(8.dp)); Text("Back", fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
        }
        if (mid != null) Box(Modifier.weight(1f).height(48.dp).padding(horizontal = 12.dp), Alignment.Center) {
            Box(Modifier.graphicsLayer { val q = midK.coerceAtLeast(0f) * sstep(.3f, .95f, sch?.p?.invoke() ?: 1f); scaleX = .25f + .75f * q; scaleY = .6f + .4f * q; alpha = sstep(0f, .6f, q) }) { mid() }
        }
        Row(Modifier.zIndex(2f), verticalAlignment = Alignment.CenterVertically) {
            UndoSlot(showUndo, Sym.Undo) { undone = true; ed.undo() }
            UndoSlot(showRedo, Sym.Redo) { ed.redo() }
            if (trash != null || trashK > .02f) Box(Modifier.zIndex(1f).shrinkW { trashK }.padding(start = 6.dp).graphicsLayer { val k = trashK.coerceAtLeast(0f); scaleX = k; scaleY = k; alpha = k.coerceIn(0f, 1f) }) {
                Box(Modifier.size(48.dp).melar().clip(CircleShape).background(cs.errorContainer)
                    .then(if (trash != null) Modifier.clickable { trash() } else Modifier), Alignment.Center) { Ic(Sym.Delete, tint = cs.onErrorContainer, size = 22.dp) }
            }
            if (find != null) Box(Modifier.shrinkW { findK }.padding(end = (8f * rk()).dp).graphicsLayer { val k = findK.coerceAtLeast(0f); scaleX = .6f + .4f * k; scaleY = .6f + .4f * k; alpha = k.coerceIn(0f, 1f) }) {
                Row(Modifier.height(48.dp).onGloballyPositioned { find.capsule = it }.melar().clip(RoundedCornerShape(24.dp)).background(cs.primaryContainer)
                    .then(if (search != null) Modifier.clickable { hap.click(); find.back = backAt[0]; find.done = if (rk() > .6f) doneAt[0] else null; find.onClick(find) } else Modifier).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(Sym.Search, tint = cs.onPrimaryContainer, size = 22.dp); Spacer(Modifier.width(8.dp))
                    Text("Search", color = cs.onPrimaryContainer, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
            // AKAR MASALAH undo / redo yang "tidak bisa dipencet" di sheet anak: [shrinkW] hanya mengecilkan kotak layout Selesai ke lebar 0, tapi isinya tetap
            // selebar aslinya dan terpusat di kotak itu, jadi meluber ~56dp ke kiri, tepat di atas slot undo / redo (anak terakhir Row = z paling atas).
            // clickable(enabled = false) TETAP menjadi node pointer-input yang kena hit-test, jadi ia menelan sentuhan tanpa melakukan apa-apa.
            // Perbaikan: tombol Selesai hanya punya penanganan sentuh selama benar-benar hidup (bukan solo dan sudah hampir selebar penuh);
            // selain itu tidak ada node pointer sama sekali, jadi tidak bisa menelan apa pun.
            val doneLive = rk() > .6f
            MorphPart(sch, "done", true, (if (doneLive) Modifier.melar() else Modifier).shrinkW(rk)) {
                val act = actK.coerceIn(0f, 1f)
                Box(Modifier.graphicsLayer { val q = 1f - rk(); alpha = (1f - sstep(0f, .6f, q)) * (1f - act + act * actA); val k = 1f - .2f * q; scaleX = k; scaleY = k }
                    .height(48.dp).onGloballyPositioned { if (action != null) ed.actBounds = it.boundsInRoot(); doneAt[0] = it }.clip(RoundedCornerShape(24.dp)).background(androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, act))
                    .then(if (doneLive) Modifier.clickable(remember { MutableInteractionSource() }, null) { hap.confirm(); if (action != null) action.onClick() else onDone() } else Modifier)
                    .padding(horizontal = (28f - 8f * midK.coerceIn(0f, 1f)).dp), Alignment.Center) {
                    Text(shownAct?.label?.invoke() ?: "Selesai", color = androidx.compose.ui.graphics.lerp(cs.surface, cs.onPrimary, act), fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
        }
    }
    }
}

/** Lebar layout menyusut ke [f] x lebar alaminya (isi tetap terpusat di kotaknya): dipakai supaya sebuah komponen MENGAMBIL / MELEPAS ruang dengan halus, bukan loncat. */
internal fun Modifier.shrinkW(f: () -> Float): Modifier = layout { m, c ->
    val p = m.measure(c); val w = (p.width * f().coerceIn(0f, 1f)).roundToInt()
    layout(w, p.height) { p.place((w - p.width) / 2, 0) }
}

/**
 * Slot undo / redo di bilah sheet anak (sisi kanan). Lebar slot ikut pegas: 0 saat tidak dibutuhkan, 42dp saat tampil;
 * tombolnya sendiri membesar dari titik, jadi undo yang muncul menyorong redo (dan sebaliknya) dengan halus, bukan loncat.
 */
@Composable
internal fun UndoSlot(show: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val k by animateFloatAsState(if (show) 1f else 0f, spring(.65f, 520f), label = "undo-slot")
    // zIndex: slot selalu di atas tetangga selebar apa pun (mis. tombol yang sedang menyusut) supaya sentuhannya tidak pernah dicegat
    Box(Modifier.zIndex(1f).width(42.dp * k.coerceAtLeast(0f)).height(42.dp), Alignment.Center) {
        Box(Modifier.requiredSize(42.dp).graphicsLayer { scaleX = k; scaleY = k; alpha = k.coerceIn(0f, 1f) }, Alignment.Center) {
            if (k > .02f) {
                val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
                var pr by remember { mutableStateOf(false) }
                Box(Modifier.size(sdp(42f)).clip(CircleShape).background(if (pr) cs.surfaceContainerHighest else Color.Transparent)
                    .tapDown(show, { pr = it }) { hap.tick(); onClick() }, Alignment.Center) {
                    Ic(icon, tint = if (show) cs.onSurface else androidx.compose.ui.graphics.lerp(cs.surface, cs.onSurface, .3f), size = sicon(22f))
                }
            }
        }
    }
}

/** Bottom sheet biasa (Canvas, Export, Transition, Hierarchy, Rename, ...): kartu bertepi atas tumpul; seluruh animasinya = naik dari bawah. Panjangnya diatur pegangan di bawah preview (PreviewHandle). */
@Composable
private fun SheetPanel(ed: EditorState, spec: PanelSpec, normal: Float, full: Float) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(cs.surface)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val st = ed.subs.lastOrNull()
            if (st != null) st.content() else spec.content()
        }
    }
}

/** Keputusan "preview nembus ke atas atau tidak" ada di SATU tempat ini: rasio vertikal (lebar < tinggi) = nembus, header melayang di atasnya. */
internal fun ratioBleeds(w: Int, h: Int): Boolean = w <= h   // 1:1 ikut menembus ke atas: kanvas persegi butuh tinggi sebanyak mungkin

/**
 * Header editor: hanya dua tombol ikon. Kiri = kembali, kanan = titik tiga (menu Aspect ratio / Export / Rename).
 * Digambar sebagai lapisan di ATAS kolom editor (bukan di dalamnya), jadi pada rasio vertikal (lihat [ratioBleeds]) preview bisa
 * menembus sampai tepi atas dan header melayang di atasnya: lingkaran tonal semi-solid muncul seiring [bleed] (0..1), tanpa blur / gradient / shadow.
 * Titik tiga = tombol 40dp yang memuai (morph) jadi kartu menu yang tumbuh dari titik itu; ikonnya berputar jadi tanda tutup lalu kembali.
 * Rename: dialog kecil di tengah yang tumbuh dari item "Rename" ([RenameDialog]).
 */
@Composable
private fun EditorTop(ed: EditorState, bleed: () -> Float, zoom: () -> Float, intro: () -> Float, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    var open by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var renameFrom by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var org by remember { mutableStateOf(Offset.Zero) }
    val mp = remember { Animatable(0f) }
    LaunchedEffect(open) { mp.animateTo(if (open) 1f else 0f, if (m.reduced) tween<Float>(160) else spring<Float>(.78f, 420f, .0005f)) }
    BackHandler(enabled = open) { open = false }
    val top = statusTop() + 6.dp
    val cardW = 252.dp; val cardH = 40.dp + 48.dp * 6 + 8.dp
    Box(Modifier.fillMaxSize().onGloballyPositioned { org = it.boundsInRoot().topLeft }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val e = intro(); val z = zoom()
            alpha = sstep(.05f, .6f, e) * (1f - sstep(0f, .5f, z)); translationY = -(1f - e) * 56.dp.toPx() - z * 72.dp.toPx()
        }) {
            // ketuk di luar menu = tutup
            if (open) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { open = false } })
            Box(Modifier.align(Alignment.TopStart).padding(start = 4.dp, top = top)) {
                IBtn(Sym.ArrowBack, onBack, size = 40.dp, bg = cs.surfaceContainerHighest.copy(alpha = .74f * bleed()))
            }
            val q = mp.value; val qc = q.coerceIn(0f, 1f)
            val closedBg = cs.surfaceContainerHighest.copy(alpha = .74f * bleed())
            val cardBg = androidx.compose.ui.graphics.lerp(closedBg, cs.surfaceContainerHighest, sstep(0f, .45f, qc))
            // urutan modifier penting: clip + background di LUAR layout, jadi keduanya mengikuti ukuran animasi; isi diukur sekali pada ukuran akhir
            Box(Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = top)
                .clip(RoundedCornerShape((20f + 6f * qc).dp))
                .background(cardBg)
                .layout { meas, _ ->
                    val fw = cardW.roundToPx(); val fh = cardH.roundToPx(); val s0 = 40.dp.roundToPx()
                    val p = meas.measure(androidx.compose.ui.unit.Constraints.fixed(fw, fh))
                    val w = (s0 + (fw - s0) * q).roundToInt().coerceAtLeast(1); val h = (s0 + (fh - s0) * q).roundToInt().coerceAtLeast(1)
                    layout(w, h) { p.place(w - fw, 0) }
                }) {
                Column(Modifier.align(Alignment.TopStart).padding(top = 40.dp).width(cardW)) {
                    HeaderMenuItem(0, Sym.AspectRatio, "Canvas ratio", null, open, { mp.value }) { hap.tick(); open = false; openRatioPanel(ed) }
                    HeaderMenuItem(1, Sym.Palette, "Canvas background", null, open, { mp.value }) { hap.tick(); open = false; openBackgroundPanel(ed) }
                    HeaderMenuItem(2, Sym.SwapHoriz, "Quick Replace", null, open, { mp.value }) { hap.tick(); open = false; if (ed.playing) ed.pause(); ed.batchSheet = true }
                    HeaderMenuItem(3, Sym.FileUpload, "Export", null, open, { mp.value }) { hap.tick(); open = false; openExportPanel(ed) }
                    HeaderMenuItem(4, Sym.LibraryAdd, "Export as template", null, open, { mp.value }) { hap.tick(); open = false; exportAsTemplate(ed.app, ed.project) }
                    HeaderMenuItem(5, Sym.Edit, "Rename", null, open, { mp.value },
                        Modifier.onGloballyPositioned { if (open) renameFrom = it.boundsInRoot() }) { hap.tick(); open = false; renaming = true }
                }
                Box(Modifier.align(Alignment.TopEnd).size(40.dp)) {
                    MorphSurface({ hap.tick(); open = !open }, Modifier.fillMaxSize(), rest = 20.dp, pressed = 14.dp, scale = .9f) {
                        Ic(Sym.MoreVert, Modifier.graphicsLayer {
                            val a = 1f - sstep(0f, .5f, mp.value); alpha = a; rotationZ = 90f * mp.value; val sc = .6f + .4f * a; scaleX = sc; scaleY = sc
                        }, tint = cs.onSurface)
                        Ic(Sym.Close, Modifier.graphicsLayer {
                            val a = sstep(.25f, .85f, mp.value); alpha = a; rotationZ = -90f * (1f - mp.value.coerceIn(0f, 1f)); val sc = .6f + .4f * a; scaleX = sc; scaleY = sc
                        }, tint = cs.onSurface)
                    }
                }
            }
        }
        RenameDialog(ed, renaming, renameFrom, org) { renaming = false }
    }
}

/** Satu item menu header: muncul bertahap (stagger) seiring kartu memuai. */
@Composable
internal fun HeaderMenuItem(
    i: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, trail: String?, enabled: Boolean, p: () -> Float,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    MorphSurface(onClick, modifier.fillMaxWidth().height(48.dp).padding(horizontal = 6.dp, vertical = 1.dp).graphicsLayer {
        val a = sstep(.3f + .05f * i, .75f + .05f * i, p()); alpha = a; translationY = (1f - a) * 10.dp.toPx()
    }, rest = 18.dp, pressed = 12.dp, scale = .97f, enabled = enabled, align = Alignment.CenterStart) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Ic(icon, tint = cs.onSurface, size = 20.dp)
            Spacer(Modifier.width(12.dp))
            Text(label, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(650), maxLines = 1, softWrap = false)
            if (trail != null) {
                Spacer(Modifier.weight(1f))
                Text(trail, color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(700), style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * Dialog rename kecil di tengah (bukan bottom sheet). Kartu TUMBUH dari kotak item "Rename" di menu (posisi, ukuran, sudut berinterpolasi dengan
 * satu progres pegas) dan menutup dengan gerak balik. Isi diukur sekali pada ukuran akhir dan hanya dipotong kartu, jadi teks tidak menata ulang.
 * Tidak memakai imePadding: kartu duduk sedikit di atas tengah supaya keyboard tidak menutupinya dan layout tidak melompat.
 * Perilaku lama dipertahankan: maks 40 karakter, nama kosong / tidak berubah = nama lama dipertahankan.
 */
@Composable
private fun RenameDialog(ed: EditorState, show: Boolean, from: androidx.compose.ui.geometry.Rect?, org: Offset, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current; val focus = LocalFocusManager.current
    val rp = remember { Animatable(0f) }
    // progres keluar: kartu TETAP di tempatnya (rp tetap 1), hanya memudar + mengecil sedikit dari tengahnya sendiri.
    // Menciut ke kotak item menu tidak dipakai karena item itu sudah menutup duluan, jadi kartu terlihat menyusut lalu mendadak hilang.
    val out = remember { Animatable(1f) }
    var live by remember { mutableStateOf(false) }
    var tf by remember { mutableStateOf(TextFieldValue("")) }
    val fr = remember { FocusRequester() }
    val limit = 40
    LaunchedEffect(show) {
        if (show) {
            val n = ed.project.name; tf = TextFieldValue(n, TextRange(0, n.length)); live = true
            out.snapTo(1f); rp.snapTo(0f)
            rp.animateTo(1f, if (m.reduced) tween<Float>(160) else spring<Float>(.8f, 380f, .0005f))
        } else if (live) {
            out.animateTo(0f, tween<Float>(if (m.reduced) 120 else 200, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            live = false; rp.snapTo(0f)
        }
    }
    LaunchedEffect(show) { if (show) { delay(150); runCatching { fr.requestFocus() } } }
    fun close(save: Boolean) {
        if (!show) return
        if (save) { val n = tf.text.trim(); if (n.isNotEmpty() && n != ed.project.name) { ed.rename(n); hap.confirm() } }
        focus.clearFocus(); onDismiss()
    }
    BackHandler(enabled = show) { close(false) }
    if (!live) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val d = LocalDensity.current.density
        val W = constraints.maxWidth.toFloat(); val Hh = constraints.maxHeight.toFloat()
        val fw = min(W - 48f * d, 328f * d); val fh = 184f * d
        val tl = (W - fw) / 2f; val tt = Hh * .38f - fh / 2f
        val s = from?.translate(-org.x, -org.y) ?: androidx.compose.ui.geometry.Rect(W / 2f - 40f * d, tt, W / 2f + 40f * d, tt + 40f * d)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = rp.value.coerceIn(0f, 1f) * out.value }.background(Color.Black.copy(alpha = .52f))
            .pointerInput(show) { detectTapGestures { close(false) } })
        val q = rp.value; val qc = q.coerceIn(0f, 1f)
        Box(Modifier
            .offset { IntOffset(lerpF(s.left, tl, q).roundToInt(), lerpF(s.top, tt, q).roundToInt()) }
            .graphicsLayer { val o = out.value; alpha = o; val k = .94f + .06f * o; scaleX = k; scaleY = k }
            .clip(RoundedCornerShape((18f + 10f * qc).dp))
            .background(cs.surfaceContainerHighest)
            .layout { meas, _ ->
                val w = lerpF(s.width, fw, q).roundToInt().coerceAtLeast(1); val h = lerpF(s.height, fh, q).roundToInt().coerceAtLeast(1)
                val p = meas.measure(androidx.compose.ui.unit.Constraints.fixed(fw.roundToInt(), fh.roundToInt()))
                layout(w, h) { p.place((w - p.width) / 2, (h - p.height) / 2) }
            }
            .pointerInput(Unit) { detectTapGestures { } }
        ) {
            Column(Modifier.fillMaxSize().graphicsLayer { alpha = sstep(.35f, .85f, rp.value) }.padding(20.dp)) {
                Text("Rename project", color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight(750), maxLines = 1)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        BasicTextField(
                            tf, { tf = it.copy(text = it.text.replace("\n", " ").take(limit)) }, Modifier.fillMaxWidth().focusRequester(fr),
                            textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(650)), singleLine = true,
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(cs.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { close(true) }),
                            decorationBox = { inner ->
                                if (tf.text.isEmpty()) Text("Project name", color = cs.onSurfaceVariant.copy(alpha = .6f), fontSize = 16.sp, fontWeight = FontWeight(650), maxLines = 1)
                                inner()
                            })
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("${tf.text.length}/$limit", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(650), style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    Btn("Cancel", { close(false) }, kind = BK.Tonal, size = BS.Sm)
                    Btn("Save", { close(true) }, kind = BK.Primary, size = BS.Sm)
                }
            }
        }
    }
}

/**
 * Siluet bagian komponen yang keluar dari kanvas saat digeser / dicubit: abu-abu semi-transparan (BUKAN shadow). Digambar sebagai lapisan
 * seukuran layar di atas kolom editor, jadi siluet terlihat sampai ke bawah (menimpa area timeline), tidak terpotong kotak stage.
 * Geometri memakai kotak stage ([stage], koordinat root) + [stageGeo] yang sama dengan StageView; bagian di dalam kanvas tidak digambar (ClipOp.Difference).
 * Satu klip = kuadran mengikuti matriks layer (sama dengan kotak seleksi); group / pilihan banyak = kotak batas dunia per item.
 */
@Composable
private fun GestureSilhouette(ed: EditorState, stage: () -> androidx.compose.ui.geometry.Rect) {
    val silA by animateFloatAsState(if (ed.stageGest != 0) 1f else 0f, LocalMotion.current.bounce(2), label = "sil")
    val base = MaterialTheme.colorScheme.onSurface
    var org by remember { mutableStateOf(Offset.Zero) }
    if (silA <= .01f) return
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { org = it.boundsInRoot().topLeft }) {
        val sb = stage()
        if (sb.width <= 0f || sb.height <= 0f) return@Canvas
        val sil = base.copy(alpha = (.4f * silA).coerceIn(0f, 1f))
        val p = ed.project; val W = p.canvas.w.toFloat(); val H = p.canvas.h.toFloat()
        val g = stageGeo(p, sb.width, sb.height, stagePad(density)); val k = g.k
        val e = 1.5.dp.toPx(); val kL = g.cx - W * k / 2f - e; val kT = g.cy - H * k / 2f - e; val kR = g.cx + W * k / 2f + e; val kB = g.cy + H * k / 2f + e
        val ssel = ed.sel
        val isGroupSel = ssel is ClipSel && ed.clipOf(ssel.id)?.isGroup == true
        translate(sb.left - org.x, sb.top - org.y) {
            if (ssel is MultiSel || isGroupSel) {
                val items: List<String> = if (ssel is MultiSel) ssel.ids else listOf((ssel as ClipSel).id)
                for (id in items) {
                    val b = ed.boundsOf(listOf(id)) ?: continue
                    val x0 = g.cx + b[0] * k; val y0 = g.cy + b[1] * k; val x1 = g.cx + b[2] * k; val y1 = g.cy + b[3] * k
                    clipRect(kL, kT, kR, kB, ClipOp.Difference) { val q = 5.dp.toPx(); drawRoundRect(sil, Offset(x0 - q, y0 - q), Size(x1 - x0 + 2 * q, y1 - y0 + 2 * q), CornerRadius(6.dp.toPx())) }
                }
            } else if (ssel is ClipSel) {
                val l = renderFrame(p, ed.t).firstOrNull { it.c.id == ssel.id }
                if (l != null) {
                    ed.painter.frameOf(l, W, H, ed.fr5); val lm = l.lin()
                    val n1 = hypot(lm[0], lm[1]).coerceAtLeast(1e-6); val n2 = hypot(lm[2], lm[3]).coerceAtLeast(1e-6)
                    val nm = androidx.compose.ui.graphics.Matrix().apply { values[0] = (lm[0] / n1).toFloat(); values[1] = (lm[1] / n1).toFloat(); values[4] = (lm[2] / n2).toFloat(); values[5] = (lm[3] / n2).toFloat() }
                    val skx = n1.toFloat() * k; val sky = n2.toFloat() * k
                    val fx0 = ed.fr5[0] * skx; val fy0 = ed.fr5[1] * sky; val fx1 = ed.fr5[2] * skx; val fy1 = ed.fr5[3] * sky
                    withTransform({ clipRect(kL, kT, kR, kB, ClipOp.Difference); translate(g.cx + l.x.toFloat() * k, g.cy + l.y.toFloat() * k); transform(nm) }) {
                        val q = 1.dp.toPx(); drawRoundRect(sil, Offset(fx0 - q, fy0 - q), Size(fx1 - fx0 + 2 * q, fy1 - fy0 + 2 * q), CornerRadius(6.dp.toPx()))
                    }
                }
            }
        }
    }
}

/**
 * Panel bacaan langsung selama geser / cubit di preview: menggantikan timeline di slotnya (lihat [IdleStack]); tinggi slot
 * timeline tidak berubah (mengikuti level preview saat ini) dan blok bawah tidak memendek (lihat [GEST_EXPAND]).
 * Geser = Position X | Position Y dengan tanda +; cubit / gagang = Scale | Rotation dengan tanda "/". Tandanya penanda visual yang hidup:
 *  - "+": batang horizontal menyala (primary) selama X berubah, batang vertikal menyala selama Y berubah (padam setelah jari diam sebentar).
 *  - "/": berputar mengikuti nilai rotasi (0 = miring seperti "/").
 * Nilai diambil dari sumber yang sama dengan Inspector ([propDef] + objVal, rata-rata untuk pilihan banyak), tanpa menghitung ulang.
 * Angka memakai tabular figures supaya lebarnya tidak goyang. X / Y tepat di tengah kanvas tampil "Center".
 */
@Composable
private fun GestureReadout(ed: EditorState) {
    var last by remember { mutableIntStateOf(1) }
    val kind = if (ed.stageGest != 0) ed.stageGest else last
    SideEffect { last = kind }
    val pa by animateFloatAsState(if (kind == 2) 1f else 0f, spring(.8f, 520f), label = "rdk")
    val ids = ed.selIds.distinct()
    fun avg(k: String): Double = if (ids.isEmpty()) 0.0 else ids.map { ed.objVal(it, k) }.average()
    val vx = avg("x"); val vy = avg("y"); val vr = avg("r")
    fun pos(v: Double, k: String): String = if (v.roundToInt() == 0) "Center" else propDef(k)!!.f(v)
    val sc = propDef("s")!!.f(avg("s")); val rt = propDef("r")!!.f(vr)
    // sumbu yang sedang berubah menyala; padam 170ms setelah berhenti berubah
    val ax = remember { Animatable(0f) }; val ay = remember { Animatable(0f) }
    val ix = vx.roundToInt(); val iy = vy.roundToInt(); val seen = remember { intArrayOf(ix, iy) }
    LaunchedEffect(ix) { if (seen[0] != ix) { seen[0] = ix; ax.animateTo(1f, tween(70)); delay(170); ax.animateTo(0f, spring(1f, 300f)) } }
    LaunchedEffect(iy) { if (seen[1] != iy) { seen[1] = iy; ay.animateTo(1f, tween(70)); delay(170); ay.animateTo(0f, spring(1f, 300f)) } }
    Box(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // hanya memudar (alpha): judul & angka tidak pernah berubah ukuran, jadi tidak terlihat meloncat
        ReadPair("Position X", pos(vx, "x"), "Position Y", pos(vy, "y"), true, { ax.value }, { ay.value }, 0f,
            Modifier.graphicsLayer { alpha = 1f - pa })
        ReadPair("Scale", sc, "Rotation", rt, false, { 0f }, { 0f }, vr.toFloat(),
            Modifier.graphicsLayer { alpha = pa })
    }
}

/** Ukuran TETAP (tidak bergantung panjang nilai, tidak dianimasikan): angka & judul tidak boleh terlihat loncat. */
private const val RD_VALUE_SP = 34f
private const val RD_LABEL_SP = 16f

@Composable
private fun ReadPair(la: String, va: String, lb: String, vb: String, plus: Boolean, hotX: () -> Float, hotY: () -> Float, rotDeg: Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        // sel "Scale" tetap memakai animasi nilai lamanya (pop); sel lain: angka biasa, tanpa animasi
        ReadCell(la, va, hotX, Modifier.weight(1f), keepPop = la == "Scale")
        Canvas(Modifier.padding(horizontal = 6.dp).size(40.dp)) {
            val w = size.width; val h = size.height; val sw = 6.dp.toPx()
            if (plus) {
                // batang vertikal = sumbu Y, horizontal = sumbu X
                drawRect(androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, hotY()), Offset(w / 2f - sw / 2f, 0f), Size(sw, h))
                drawRect(androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, hotX()), Offset(0f, h / 2f - sw / 2f), Size(w, sw))
            } else rotate(rotDeg - 25f, Offset(w / 2f, h / 2f)) {
                drawLine(cs.onSurface, Offset(w / 2f, 0f), Offset(w / 2f, h), sw, StrokeCap.Butt)
            }
        }
        ReadCell(lb, vb, hotY, Modifier.weight(1f), keepPop = false)
    }
}

private fun rdValueStyle() = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum")

@Composable
private fun ReadCell(label: String, value: String, hot: () -> Float, modifier: Modifier, keepPop: Boolean) {
    val cs = MaterialTheme.colorScheme
    val h = hot().coerceIn(0f, 1f)
    val ink = androidx.compose.ui.graphics.lerp(cs.onSurface, cs.primary, h)
    // tidak ada skala di kolom ini: hanya warna yang menyala saat sumbunya berubah
    Column(modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = ink.copy(alpha = .72f), fontSize = RD_LABEL_SP.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
        if (keepPop) {
            val pop = remember { Animatable(1f) }
            LaunchedEffect(value) { pop.snapTo(1.12f); pop.animateTo(1f, spring(.4f, 600f)) }
            Text(value, Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }, color = ink, fontSize = RD_VALUE_SP.sp, lineHeight = (RD_VALUE_SP * 1.2f).sp,
                fontWeight = FontWeight(850), style = rdValueStyle(), maxLines = 1, softWrap = false)
        } else RdText(value, ink)
    }
}

@Composable
private fun RdText(t: String, color: Color) =
    Text(t, color = color, fontSize = RD_VALUE_SP.sp, lineHeight = (RD_VALUE_SP * 1.2f).sp, fontWeight = FontWeight(850), style = rdValueStyle(), maxLines = 1, softWrap = false)

/** Slot samping header: lebar ikut menyusut (1-e), isi meluncur ke luar tepi (dipotong Row), memudar & mengecil sedikit. */
@Composable
private fun HeaderSlot(e: Float, start: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.layout { mea, c ->
        val pl = mea.measure(c.copy(minWidth = 0)); val k = (1f - e).coerceIn(0f, 1f)
        val w = (pl.width * k).roundToInt()
        layout(w, pl.height) {
            pl.placeWithLayer(if (start) w - pl.width else 0, 0) {
                alpha = sstep(.3f, 1f, k); val sc = .86f + .14f * k; scaleX = sc; scaleY = sc
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (start) 0f else 1f, .5f)
            }
        }
    }) { content() }
}

/** drawText bawaan menghitung maxWidth dari sisa kanvas -> negatif (crash) kalau teks di luar tepi kanan. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTextSafe(tm: androidx.compose.ui.text.TextMeasurer, text: String, topLeft: androidx.compose.ui.geometry.Offset, style: androidx.compose.ui.text.TextStyle) {
    val r = tm.measure(text, style, softWrap = false)
    drawText(r, topLeft = topLeft)
}

/** napas kotak seleksi teks (dp) */
private const val TEXT_BOX_X = 9f
private const val TEXT_BOX_Y = 5f

private fun stageTint(idle: Color, hot: Color, f: Float) = androidx.compose.ui.graphics.lerp(idle, hot, f.coerceIn(0f, 1f))

/** Kotak seleksi: sudut membulat, ada halo supaya terbaca di latar apa pun, muncul dengan pegas. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.stageBox(o: Offset, s: Size, col: Color, halo: Color, hot: Float, intro: Float, dash: PathEffect? = null) {
    val p = (8f * (1f - intro)).dp.toPx()
    val tl = o - Offset(p, p); val sz = Size(s.width + 2 * p, s.height + 2 * p); val r = CornerRadius(5.dp.toPx())
    val w = (2f + hot).dp.toPx()
    // bayangan tipis berwarna lawan: tetap terbaca saat latar di bawah kotak setengah terang setengah gelap
    drawRoundRect(halo, tl, sz, r, style = Stroke(w + 2.dp.toPx(), pathEffect = dash))
    drawRoundRect(col, tl, sz, r, style = Stroke(w, pathEffect = dash))
}

/** Gagang skala + putar. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.stageHandle(hc: Offset, col: Color, ink: Color, halo: Color, hot: Float, intro: Float) {
    val r = (15f + 4f * hot).dp.toPx() * intro.coerceAtLeast(0f)
    if (r < 1f) return
    drawCircle(col, r, hc)
    val a = r * .34f; val h = r * .29f; val sw = 2.25.dp.toPx()
    val p = hc + Offset(-a, -a); val q = hc + Offset(a, a)
    drawLine(ink, p, q, sw, StrokeCap.Round)
    drawLine(ink, q, q - Offset(h, 0f), sw, StrokeCap.Round); drawLine(ink, q, q - Offset(0f, h), sw, StrokeCap.Round)
    drawLine(ink, p, p + Offset(h, 0f), sw, StrokeCap.Round); drawLine(ink, p, p + Offset(0f, h), sw, StrokeCap.Round)
}
