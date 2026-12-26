package id.dinduy.splice

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import android.os.Bundle
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.sp
import java.io.File
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Navigasi = daftar halaman sederhana (tanpa library). Satu Activity. */
sealed class Page(val origin: Rect?) {
    var closing by mutableStateOf(false)
    /** progress of a slide page (0 = off-screen, 1 = in place): the layer below reads it for its parallax / dim / scale */
    var slideP by mutableFloatStateOf(0f)
    /** Halaman yang masuk menggeser dari kanan di atas halaman di bawahnya: Settings, Diagnostics, preview template, dan editor yang dibuka dari template */
    val slide: Boolean get() = this is Prefs || this is Diagnostics || this is Template || (this is Edit && pushing)
    val fromColor: androidx.compose.ui.graphics.Color? = MorphHub.takeColor()
    val fromRadius: Float = MorphHub.takeRadius()
    val ghost: (@Composable () -> Unit)? = MorphHub.takeGhost()
    val list: Boolean = MorphHub.takeList()
    val badge: (@Composable () -> Unit)? = MorphHub.takeBadge()
    val badgeRect: Rect? = MorphHub.takeBadgeRect()
    /** New project: system photo picker already returned [uris]; the files are imported and optimized, then the editor opens. */
    class New(val uris: List<Uri>) : Page(null)
    /** instant = langsung penuh tanpa animasi masuk (project baru: halaman "New project" sudah menutupi layar). */
    class Edit(val project: Project, origin: Rect?, val shared: Rect? = MorphHub.take(), val instant: Boolean = false, val fromNew: NewMorph? = null, val restored: Boolean = false, push: Boolean = false) : Page(origin) {
        var stage by mutableStateOf<Rect?>(null)
        /** true selama editor masih menggeser masuk di atas preview template */
        var pushing by mutableStateOf(push)
    }
    class Pick(origin: Rect?) : Page(origin)
    class Diagnostics(origin: Rect?) : Page(origin)
    class Prefs(origin: Rect?) : Page(origin)
    class Template(val install: TemplateInstall) : Page(null) { var session: TemplateSession? = null }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // saat Activity dibuat ulang, intent lama masih menempel: jangan diimpor dua kali
        if (savedInstanceState == null) handleIntent(intent)
        setContent { Root() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** "Buka dengan Dinduy". Hanya content://, supaya app lain tidak bisa menunjuk file privat kita lewat file://. */
    private fun handleIntent(i: Intent?) {
        if (i?.action != Intent.ACTION_VIEW || i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = i.data?.takeIf { it.scheme == "content" } ?: return
        TemplateImport.open(this, uri)
    }
}

@Composable
private fun Root() {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val repo = (ctx.applicationContext as App).repo
    val app = remember { AppState(ctx, repo, scope) }
    val pages = remember { mutableStateListOf<Page>() }
    var restoreId by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var crash by remember { mutableStateOf(runCatching { File(ctx.filesDir, "crash.txt").takeIf { it.exists() }?.readText() }.getOrNull()) }

    LaunchedEffect(Unit) {
        launch { repo.seedOnce() }
        launch { repo.settings.collect { app.settings = it } }
        launch { repo.assets.collect { app.assets = it } }
        launch {
            repo.projects.collect { app.projects = app.merge(it); app.loaded = true }
        }
    }
    // Proses sempat dimatikan sistem saat app di latar belakang: editor dipulihkan LANGSUNG, tanpa menunggu daftar proyek, tanpa beranda sekilas, tanpa animasi masuk.
    // Selama pemulihan, layar ditutup permukaan polos (lihat `restoring` di bawah) supaya beranda tidak sempat terlihat.
    val restoring = restoreId != null && pages.isEmpty()
    LaunchedEffect(Unit) {
        val id = restoreId
        if (id != null && pages.isEmpty()) {
            runCatching { app.settings = repo.settings.first() }   // tema benar sejak frame pertama editor
            val p = runCatching { repo.load(id) }.getOrNull()
            if (p != null && pages.isEmpty()) pages.add(Page.Edit(p, null, null, restored = true)) else restoreId = null
        }
    }
    DisposableEffect(Unit) { onDispose { app.preview.close() } }

    fun close(p: Page) { p.closing = true }
    fun open(p: Page) {
        if (p is Page.Edit) {
            restoreId = p.project.id; val oo = p.origin
            if (oo != null && oo.width > 0f) { MorphHub.openId = p.project.id; MorphHub.openRect = oo } else { MorphHub.openId = null; MorphHub.openRect = null }
        }
        MorphHub.landed = false; MorphHub.closing = false
        pages.add(p)
    }
    SideEffect { MorphHub.pagesOpen = pages.size }
    LaunchedEffect(pages.isEmpty()) { if (pages.isEmpty()) MorphHub.reset() }

    // paket baru siap: tutup dulu halaman lain (editor menyimpan perubahannya), baru tampilkan preview
    val incoming = TemplateImport.pending
    LaunchedEffect(incoming) {
        if (incoming == null || pages.any { it is Page.Template && it.install === incoming }) return@LaunchedEffect
        pages.forEach { it.closing = true }
        snapshotFlow { pages.isEmpty() }.first { it }
        open(Page.Template(incoming))
    }

    DinduyTheme(app.settings) {
        val back = remember { Animatable(0f) }
        PredictiveBackHandler(pages.isNotEmpty()) { flow ->
            try {
                flow.collect { back.snapTo(it.progress) }
                pages.lastOrNull()?.let { close(it) }
                // dulu snapTo(0f): halaman yang sedang mengecil karena gestur MELONCAT ke ukuran penuh, baru menutup (terasa kaku). Sekarang kembali mulus selagi wadah menutup.
                back.animateTo(0f, tween(160, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            } catch (e: CancellationException) { back.animateTo(0f); throw e }
        }
        // how far the layer at index i is pushed back by a slide page above it (-1 = home)
        val under: (Int) -> Float = { i ->
            val up = pages.getOrNull(i + 1)
            if (up != null && up.slide) up.slideP * (1f - (if (i + 1 == pages.lastIndex) back.value else 0f) * .9f) else 0f
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim)) {
            Box(Modifier.fillMaxSize().parallaxUnder { under(-1) }) {
                MainScreen(app, { p, r -> open(Page.Edit(p, r)) }, { uris -> open(Page.New(uris)) }, { open(Page.Prefs(null)) })
            }
            pages.toList().forEachIndexed { idx, page ->
                key(page) {
                    val isTop = idx == pages.lastIndex
                    PageLayer(page, if (isTop) back.value else 0f, { under(idx) }, (page as? Page.Edit)?.let { e ->
                        // gambar terbang = persis gambar kartu: provider thumbnail yang sama (bukan frame preview) dan project TERKINI dari editor (bukan snapshot saat dibuka)
                        ThumbSpec({ editor?.takeIf { it.project.id == e.project.id }?.project ?: e.project }, app.thumbs, e.shared,
                            { MorphHub.cards[e.project.id]?.thumb?.invoke() }, { e.stage }, { editor?.takeIf { it.project.id == e.project.id }?.let { it.stageLive || it.glFailed } ?: true },
                            {
                                // simpan perubahan terakhir ke DB di latar (tidak ditunggu) dan pasang ke daftar beranda SEKETIKA: urutan kartu final tanpa menunggu Room, kartu tidak lompat setelah morph menutup mendarat
                                val ed = editor?.takeIf { it.project.id == e.project.id }
                                if (ed != null) {
                                    val ts = ed.project.ts; val stored = app.projects.firstOrNull { it.id == e.project.id }?.ts
                                    if (stored == null || stored < ts) { ed.flush(); app.noteEdited(ed.project) }
                                }
                            },
                            corner = { MorphHub.cards[e.project.id]?.let { ci -> if (ci.kind == CardKind.Pager) 0f else ci.thumbR() } })
                    }, onHandoff = { reset ->
                        pages.removeAll { it is Page.New || it is Page.Template }; MorphHub.nm = null; if (reset) scope.launch { MorphHub.reset() }
                    }, onGone = {
                        if (page is Page.Template) TemplateImport.discard(page.install)
                        pages.remove(page); MorphHub.fabOpen = false; MorphHub.landed = false; MorphHub.closing = false; if (page is Page.Edit && MorphHub.openId == page.project.id) { MorphHub.openId = null; MorphHub.openRect = null }
                        if (page is Page.Edit) { if (editor?.project?.id == page.project.id) editor = null; if (pages.none { it is Page.Edit }) restoreId = null }
                    }) {
                        when (page) {
                            // FAB -> pemilih media Android -> layar optimize -> editor. Layar optimize TETAP ada di bawah sampai editor selesai tampil (lihat onHandoff)
                            is Page.New -> PrepareScreen(app, page.uris, { page.closing }, { close(page) }) { np -> open(Page.Edit(np, null, null, true)) }
                            is Page.Edit -> {
                                val ed = remember(page) { EditorState(app, page.project).also { it.closing = { page.closing } } }
                                DisposableEffect(ed) { editor = ed; onDispose { ed.dispose() } }
                                EditorScreen(ed, { close(page) }, { page.stage = it }) { open(Page.Pick(null)) }
                            }
                            is Page.Pick -> MediaPickerPage(app, { close(page) }) { list -> editor?.addAssets(list); close(page) }
                            is Page.Diagnostics -> DiagnosticsPage { close(page) }
                            is Page.Template -> TemplatePreviewScreen(page.session ?: TemplateSession(app, page.install).also { page.session = it }, { close(page) }) { open(Page.Edit(it, null, null, push = true)) }
                            is Page.Prefs -> SettingsPage(app, { close(page) }) { open(Page.Diagnostics(null)) }
                        }
                    }
                }
            }
            if (restoring) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
            if (TemplateImport.busy) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = .56f))
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }, Alignment.Center) {
                CircularProgressIndicator()
            }
            ToastOverlay()
            FlashOverlay()
            crash?.let { txt ->
                AlertDialog(onDismissRequest = {}, title = { Text("Last crash") },
                    text = { Box(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) { Text(txt.take(6000), fontSize = 10.sp) } },
                    dismissButton = { TextButton({
                        runCatching {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", txt))
                            android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Copy") } },
                    confirmButton = { TextButton({ runCatching { File(ctx.filesDir, "crash.txt").delete() }; crash = null }) { Text("Close") } })
            }
        }
    }
}

/** Layer di bawah halaman slide: bergeser ke kiri (parallax), mengecil sedikit, sudutnya membulat dan meredup selagi halaman baru menutupinya. */
internal fun Modifier.parallaxUnder(u: () -> Float): Modifier = this.graphicsLayer {
    val q = u().coerceIn(0f, 1f)
    if (q > 0f) {
        translationX = -size.width * .26f * q
        val k = 1f - .07f * q; scaleX = k; scaleY = k
        shape = RoundedCornerShape((32f * q).dp); clip = true
    }
}.drawWithContent {
    drawContent()
    val q = u().coerceIn(0f, 1f)
    if (q > 0f) drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = .34f * q))
}

/**
 * Geseran ala Settings (masuk dari kanan, sudut depan membulat lalu lurus) yang hanya mengubah GAMBAR: boundsInRoot di dalam halaman tidak ikut
 * bergeser, jadi posisi stage yang dicatat preview template / editor (dipakai animasi export dan tutup) tetap benar.
 */
private fun Modifier.slideDrawn(on: Boolean, q: () -> Float, back: Float): Modifier = drawWithContent {
    val p = if (on) q().coerceIn(0f, 1f) else 1f
    if (!on || (p >= 1f && back <= 0f)) { drawContent(); return@drawWithContent }
    val l = CornerRadius((1f - p) * 44.dp.toPx()); val r = CornerRadius(back * 32.dp.toPx())
    val path = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, l, r, r, l)) }
    val k = 1f - .1f * back
    translate((1f - p) * size.width + back * size.width * .05f, 0f) {
        scale(k, k, center) { clipPath(path) { this@drawWithContent.drawContent() } }
    }
}

/** Wadah morph dengan radius tiap sudut sendiri: sudut ikut melar/tertinggal bersama dua sisi yang membentuknya. */
class RubberShape(val rc: Rect, val tl: Float, val tr: Float, val br: Float, val bl: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(rc.left, rc.top, rc.right, rc.bottom, CornerRadius(tl.coerceAtLeast(0f)), CornerRadius(tr.coerceAtLeast(0f)), CornerRadius(br.coerceAtLeast(0f)), CornerRadius(bl.coerceAtLeast(0f))))
}

/** Radius sudut: bulat selama wadah masih melar, baru lurus saat hampir penuh; di bawah 0 (overshoot menutup) justru membulat lebih besar. */
private fun cornerR(fr: Float, q: Float): Float =
    if (q <= 0f) fr * (1f - q * 1.6f) else { val x = (q / .85f).coerceIn(0f, 1f); fr * (1f - x * x * (3f - 2f * x)) }

/** Lama peleburan (ms) gambar kartu di atas stage editor saat menutup; wadah baru bergerak sesudahnya. Kecilkan kalau menutup terasa menunggu. */
private const val CLOSE_DISSOLVE_MS = 56

class ThumbSpec(val project: () -> Project, val frames: FrameProvider, val shared: Rect?, val card: () -> Rect?, val to: () -> Rect?, val live: () -> Boolean = { true }, val sync: suspend () -> Unit = {},
    /** radius sudut (px layar) gambar preview di kartu yang SEBENARNYA terlihat; null = kartu tak dikenal, 0 = siku (di-letterbox / cover) */
    val corner: () -> Float? = { null })

/**
 * Gambar terbang antara kartu dan stage editor.
 *
 * Dulu: satu Canvas yang MENGGAMBAR ULANG seluruh proyek (+ clipPath + saveLayer) di setiap frame animasi, dan dipotong oleh jendela hitungan sendiri
 * yang tidak terkunci ke wadah (tiap sisi wadah punya pegas berbeda, jadi saat rasio kartu dan kanvas berbeda gambar bisa keluar / tertinggal dari wadah).
 * Sekarang: isi proyek digambar SEKALI di lapisannya sendiri; tiap frame hanya properti lapisan yang berubah (geser, skala, alpha), tanpa menggambar ulang.
 * Pemotongannya dilakukan oleh wadah morph (gambar ini anak wadah), jadi bentuknya selalu pas dengan sudut dan sisi wadah.
 * Gerak gambar: rect gambar kartu (cover bisa lebih besar dari kartu) -> rect kanvas di editor, rasionya sama di kedua ujung sehingga skalanya seragam, tidak gepeng.
 */
@Composable
private fun FlyPreview(page: Page, thumb: ThumbSpec, morph: () -> Boolean, local: () -> Float, liveFrame: android.graphics.Bitmap?, xf: (Float, Float) -> Triple<Float, Float, Float>) {
    val rb = MorphHub.rubber
    val painter = remember { Painter() }
    val lastFrom = remember { arrayOfNulls<Rect>(1) }; val openFrom = remember { arrayOfNulls<Rect>(1) }
    val dim = remember { intArrayOf(0, 0) }; val out = remember { FloatArray(3) }; val lastR = remember { floatArrayOf(0f) }
    val q: () -> Float = { (if (morph()) rb.main.value else local()).coerceIn(0f, 1f) }
    val alphaNow: () -> Float = { if (morph()) MorphHub.thumbA else 1f - sstep(.98f, .998f, q()) }
    // lapisan hanya "hidup" selagi terlihat: saat tak terlihat tidak ada yang digambar dan perubahan proyek di editor tidak memicu apa pun di sini
    val show = remember { derivedStateOf { alphaNow() > .01f } }
    /** isi out = [kiri, atas, kanan] rect gambar saat ini (koordinat layar); false = belum ada rect kartu */
    fun geo(): Boolean {
        val W = MorphHub.winW; val H = MorphHub.winH; if (W <= 0f || H <= 0f) return false
        // membuka: titik awal = rect kartu saat diketuk (dikunci, tidak ikut kartu yang pindah baris); menutup: ikut kartu SEKARANG
        val from0 = if (!page.closing) openFrom[0] ?: (thumb.card() ?: thumb.shared)?.also { openFrom[0] = it } else thumb.card() ?: thumb.shared
        if (from0 != null) lastFrom[0] = from0
        val from = from0 ?: lastFrom[0] ?: return false   // rect kartu sempat hilang (kartu re-layout) -> pakai yang terakhir, jangan menghilang
        val (dx, dy, s) = xf(W, H); val cx = W / 2f; val cy = H / 2f
        val to = thumb.to()?.let { t0 ->
            Rect(cx + (t0.left - cx) * s + dx, cy + (t0.top - cy) * s + dy, cx + (t0.right - cx) * s + dx, cy + (t0.bottom - cy) * s + dy)
        } ?: from
        val qq = q()
        // tiap tepi gambar (kiri / atas / kanan) menumpang pegas tepi wadah yang SAMA, bukan satu progres umum: sisi wadah punya pegas sendiri-sendiri, jadi dengan progres umum tepi gambar
        // sempat terpotong / berjarak beberapa px dari tepi wadah (mis. tepi kanan gambar 16:9 terpotong ~5 px). Skala tetap seragam (tinggi dihitung dari lebar).
        // HANYA saat menutup: saat membuka, sisi wadah yang jauh dari tepi layar (kartu Other projects di luar tengah) memakai pegas lembek, jadi gambar yang menumpangnya tiba lebih lambat dari editor
        val mo = morph() && page.closing
        val ql = if (mo) rb.l.value else qq; val qt = if (mo) rb.t.value else qq; val qr = if (mo) rb.r.value else qq
        out[0] = from.left + (to.left - from.left) * ql; out[1] = from.top + (to.top - from.top) * qt; out[2] = from.right + (to.right - from.right) * qr
        return true
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = alphaNow() }) {
        Box(Modifier.layout { m, c ->
            if (show.value) { val pr = thumb.project(); dim[0] = pr.canvas.w; dim[1] = pr.canvas.h }
            val p = m.measure(Constraints.fixed(dim[0].coerceAtLeast(1), dim[1].coerceAtLeast(1)))
            layout(c.maxWidth, c.maxHeight) { p.place(0, 0) }
        }.graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0f)
            // progres SELALU dibaca dulu: blok lapisan ini terdaftar ke pegas wadah, jadi ikut dihitung ulang tiap frame animasi walau di frame pertama ukuran layar belum diketahui
            val q0 = q()
            if (q0.isNaN() || !show.value || size.width < 2f || !geo()) alpha = 0f
            else {
                val k = (out[2] - out[0]) / size.width
                if (k <= 0f) alpha = 0f else {
                    translationX = out[0]; translationY = out[1]; scaleX = k; scaleY = k
                    // sudut gambar ikut sudut well kartu (membundar di kartu, meluruh jadi siku di editor). Tanpa ini sudut bawah gambar kartu grid / list siku selagi mendarat,
                    // lalu mendadak membundar saat kartu asli tampil. Radius dalam px layar dibagi skala lapisan; null (kartu hilang) = pakai nilai terakhir.
                    val fr0 = thumb.corner()?.also { lastR[0] = it } ?: lastR[0]
                    val rr = if (fr0 > .5f) cornerR(fr0, q0) else 0f
                    if (rr > .5f) { clip = true; shape = RoundedCornerShape(rr / k) }
                }
            }
        }) {
            Canvas(Modifier.fillMaxSize()) {
                if (!show.value) return@Canvas
                (thumb.frames as? ThumbStore)?.version?.intValue   // thumbnail baru selesai di-decode -> gambar ulang
                val pr = thumb.project()
                drawIntoCanvas { cv -> ThumbRender.draw(cv.nativeCanvas, painter, pr, thumb.frames) }
            }
            // frame bergerak yang tampil saat kartu diketuk: dilebur ke gambar kartu selagi membuka, supaya tidak loncat
            if (liveFrame != null && !page.closing) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(0f, .45f, rb.main.value.coerceIn(0f, 1f)) }) {
                drawIntoCanvas { cv -> cv.nativeCanvas.drawBitmap(liveFrame, null, android.graphics.RectF(0f, 0f, size.width, size.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
            }
        }
    }
}

/**
 * Container transform karet: wadah tumbuh dari rect kartu/FAB ke layar penuh (atau sebaliknya). Tiap sisi punya pegas
 * sendiri ([Rubber]) sehingga bentuknya melar dan memantul, sudutnya ikut bulat/melar. Isi sumber (ghost) menempel di
 * pusat wadah lalu memudar; isi editor ikut pusat wadah sambil tumbuh (skala seragam, tidak gepeng) dan memudar masuk.
 * Halaman yang dibuka tanpa kartu (project baru) tetap morph balik ke kartunya saat ditutup.
 */
@Composable
private fun PageLayer(page: Page, backP: Float, under: () -> Float, thumb: ThumbSpec?, onHandoff: (Boolean) -> Unit, onGone: () -> Unit, content: @Composable () -> Unit) {
    val m = LocalMotion.current; val dn = LocalDensity.current.density; val rb = MorphHub.rubber
    val edit = page as? Page.Edit
    val openMorph = page.origin?.let { it.width > 0f } == true
    var morph by remember { mutableStateOf(openMorph) }
    var src by remember { mutableStateOf(page.origin) }
    var fromC by remember { mutableStateOf(page.fromColor) }
    var fromR by remember { mutableFloatStateOf(page.fromRadius) }
    var ghost by remember { mutableStateOf(page.ghost) }
    var wellGhost by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }   // menutup: well kartu (latar + thumbnail), hanya muncul di ujung pendaratan
    var isList by remember { mutableStateOf(page.list) }
    var badge by remember { mutableStateOf(page.badge) }
    var badgeSrc by remember { mutableStateOf(page.badgeRect) }
    val instant = edit?.instant == true
    val restored = edit?.restored == true   // dipulihkan setelah proses dimatikan sistem: langsung penuh, tanpa animasi masuk apa pun
    val slide = page.slide; val focus = page is Page.New
    // halaman yang berisi preview video digeser di fase GAMBAR (lihat slideDrawn), bukan lewat translationX layer
    val drawnSlide = page is Page.Template || edit?.pushing == true
    // slide: spring hampir kritis (nyaris tanpa overshoot, supaya tepi halaman tidak membuka celah); lainnya: pegas ekspresif bawaan
    val spec: FiniteAnimationSpec<Float> = if (slide) remember { spring<Float>(.92f, 300f, .001f) } else m.spatial(3)
    val nm = edit?.fromNew
    val local = remember { Animatable(if (instant || restored) 1f else 0f) }
    val enter = remember { Animatable(if (instant && nm == null) 0f else 1f) }
    // alpha gambar terbang: 1 selama terbang/mendarat, baru memudar SETELAH stage asli di bawahnya siap (tanpa crossfade yang bolong = tanpa kedip)
    remember { if (openMorph) { MorphHub.thumbA = 1f }; 0 }   // sinkron di komposisi pertama: tidak ada frame tanpa gambar terbang
    val win = remember { mutableStateOf(IntSize.Zero) }
    val liveFrame = remember { MorphHub.liveFrame.takeIf { openMorph }.also { MorphHub.liveFrame = null } }
    // sumber terkini: wadah selalu menuju/menguncup ke posisi kartu SEKARANG
    // Saat MEMBUKA, sumber dikunci ke rect kartu waktu diketuk: autosave memindahkan proyek ke baris Continue di tengah animasi, dan kartunya (yang di luar layar) tiba-tiba jadi "sumber"
    // -> wadah, isi editor, dan preview terbang loncat. Hanya saat MENUTUP wadah menuju posisi kartu SEKARANG.
    val liveO: () -> Rect? = {
        if (page.closing) edit?.let { e -> MorphHub.live[e.project.id]?.takeIf { it.width > 1f && it.height > 1f } } ?: src
        else src ?: edit?.let { e -> MorphHub.live[e.project.id]?.takeIf { it.width > 1f && it.height > 1f } }
    }

    LaunchedEffect(page) { snapshotFlow { local.value }.collect { page.slideP = it.coerceIn(0f, 1f) } }
    LaunchedEffect(Unit) {
        // urutan buka dibatalkan begitu halaman mulai menutup: tidak ada dua animasi yang berebut thumbA / rubber (itu sumber kedip saat menutup di tengah animasi buka)
        val seq = launch {
            if (openMorph) {
                val s = snapshotFlow { win.value }.first { it.width > 0 }
                rb.snap(0f); rb.run(1f, page.origin!!, s.width.toFloat(), s.height.toFloat(), isList)
                withTimeoutOrNull(500) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
                animate(1f, 0f, animationSpec = tween(90, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> MorphHub.thumbA = v }
            } else if (restored) {
                // sudah penuh sejak frame pertama
            } else if (instant) {
                if (nm != null) {
                    nm.run()
                    withTimeoutOrNull(700) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
                    if (MorphHub.nm === nm) { nm.ovA.animateTo(0f, tween(180)); if (MorphHub.nm === nm) onHandoff(true) }
                } else { enter.animateTo(1f, m.eff(2)); if (!page.closing) onHandoff(true) }   // pilih media -> editor: setelah editor tampil penuh, halaman pilih media dilepas
            } else {
                // halaman berat (preview template / editor): beri komposisi pertamanya waktu dulu, supaya awal geseran tidak terlewat
                if (drawnSlide) { withFrameNanos { }; withFrameNanos { } }
                local.animateTo(1f, spec)
                if (edit?.pushing == true && !page.closing) { edit.pushing = false; onHandoff(true) }
            }
        }
        snapshotFlow { page.closing }.first { it }
        seq.cancel()
    }
    LaunchedEffect(page.closing) {
        if (!page.closing) return@LaunchedEffect
        // pre-warm beranda berhenti (snapshotFlow di HomeTab melihat flag ini); mulai dari sini urusan menutup yang memegang beranda
        MorphHub.closing = true
        if ((instant && nm == null) || edit?.pushing == true) onHandoff(false)   // ditutup sebelum animasi masuk selesai: halaman pilih media jangan muncul lagi
        if (nm != null && MorphHub.nm === nm) { nm.finishNow(); onHandoff(false) }
        // 1) Editor masih menutupi layar: simpan (daftar beranda dipasang seketika, tanpa menunggu Room), lalu rapikan beranda (INSTAN, tak terlihat) sampai kartu tujuan utuh di dalam layar.
        //    Pre-warm selama editor terbuka biasanya sudah merapikannya: `moved` = false, jadi tidak ada satu frame pun yang menunggu.
        var moved = false
        if (edit != null && nm == null) {
            thumb?.sync?.invoke()
            moved = MorphHub.reveal?.invoke(edit.project.id, false) ?: false
        }
        // 2) Ambil ulang SEMUA info sumber dari kartu SEKARANG (posisi, ukuran, warna, radius, isi): kartu bisa sudah berubah jenis (Other -> Continue) / geser sejak dibuka
        if (edit != null && nm == null) {
            val id = edit.project.id; val ci = MorphHub.cards[id]; val nb = ci?.bounds?.invoke() ?: MorphHub.live[id]
            if (ci != null && nb != null && nb.width > 1f && nb.height > 1f) {
                val wasMorph = morph
                morph = true; src = nb; fromC = ci.color(); fromR = ci.radius(); ghost = ci.ghost; wellGhost = ci.ghostW; isList = ci.list; badge = ci.badge; badgeSrc = ci.badgeRect()
                MorphHub.live[id] = nb; MorphHub.openId = id; MorphHub.openRect = nb
                if (!wasMorph) { MorphHub.thumbA = 0f; rb.snap(1f) }   // dibuka tanpa kartu (project baru / dipulihkan): morph balik ke kartunya di home, bukan zoom-out
            }
        }
        if (morph) {
            edit?.pushing = false
            val s = snapshotFlow { win.value }.first { it.width > 0 }
            // 3) pra-muat thumbnail yang akan digambar sebagai preview terbang. Kalau belum ter-decode, preview kosong sementara stage sudah disembunyikan -> seluruh layar berkedip.
            //    Biasanya sudah siap (tidak menunggu apa pun); hanya kalau belum, tunggu (maks 300 ms). Frame tambahan HANYA kalau beranda tadi bergeser (supaya layout hasil auto-scroll diam).
            if (edit != null && nm == null && thumb != null) {
                withTimeoutOrNull(300) {
                    while (true) {
                        val ready = renderFrame(thumb.project(), 0.0).all { l -> l.c.m?.thumb == null || thumb.frames.frame(l) != null }
                        if (ready) break; withFrameNanos { }
                    }
                }
                if (moved) withFrameNanos { }
                // posisi kartu bisa bergeser sedikit selama menunggu: ambil ulang sekali lagi
                MorphHub.cards[edit.project.id]?.bounds?.invoke()?.takeIf { it.width > 1f && it.height > 1f }?.let { nb2 -> src = nb2; MorphHub.live[edit.project.id] = nb2; MorphHub.openRect = nb2 }
            }
            kotlinx.coroutines.coroutineScope {
                // preview kartu cross-fade MASUK di atas stage yang masih penuh (bukan tiba-tiba opak): isi stage (frame terkini) dan thumbnail kartu bisa beda, pergantian instan itulah yang berkedip
                // Editor masih penuh (utuh di tempatnya): lebur gambar kartu masuk DI TEMPAT dulu (rect preview terbang = rect stage persis), baru wadah mulai menciut.
                // Dulu peleburan 80 ms berjalan bersamaan dengan pegas menutup yang kencang (~65% jarak tempuh dalam 80 ms): stage editor nyaris diam sementara gambar kartu
                // sudah menciut di atasnya -> tampak seperti preview editor ketimpa thumbnail yang tidak sinkron.
                if (MorphHub.thumbA < .999f && rb.main.value > .97f) {
                    animate(MorphHub.thumbA, 1f, animationSpec = tween(CLOSE_DISSOLVE_MS, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> MorphHub.thumbA = v }
                } else launch { animate(MorphHub.thumbA, 1f, animationSpec = tween(80, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> MorphHub.thumbA = v } }
                rb.run(0f, liveO() ?: src ?: Rect(0f, 0f, 1f, 1f), s.width.toFloat(), s.height.toFloat(), isList)
            }
            MorphHub.thumbA = 1f
            // mendarat: kartu asli tampil dulu di bawah wadah (identik), tunggu 2 frame, baru lepas halaman (pelepasan editor yang berat tidak lagi terlihat sebagai kedip; gerak sudah selesai, jadi hitch ini tak terlihat)
            MorphHub.landed = true
            withFrameNanos { }; withFrameNanos { }
        } else local.animateTo(0f, spec)
        onGone()
    }

    val surface = MaterialTheme.colorScheme.surface
    val fallback = MaterialTheme.colorScheme.surfaceContainer
    // isi editor mengikuti pusat wadah + skala seragam (dx, dy, s)
    val xf: (Float, Float) -> Triple<Float, Float, Float> = { W, H ->
        val oo = liveO()
        if (morph && oo != null) { val cr = rb.rect(oo, W, H); Triple(cr.center.x - W / 2f, cr.center.y - H / 2f, .84f + .16f * rb.main.value) } else Triple(0f, 0f, 1f)
    }
    Box(Modifier.fillMaxSize().parallaxUnder(under).onSizeChanged { win.value = it; MorphHub.winW = it.width.toFloat(); MorphHub.winH = it.height.toFloat() }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val W = size.width; val H = size.height; val bs = 1f - .1f * backP
            val oo = liveO()
            if (morph && oo != null) {
                val cr = rb.rect(oo, W, H); val fr = if (fromR > 0f) fromR else 28f * dn; val bk = backP * 28f * dn
                shape = RubberShape(cr, cornerR(fr, (rb.l.value + rb.t.value) / 2f) + bk, cornerR(fr, (rb.r.value + rb.t.value) / 2f) + bk,
                    cornerR(fr, (rb.r.value + rb.b.value) / 2f) + bk, cornerR(fr, (rb.l.value + rb.b.value) / 2f) + bk)
                clip = true; scaleX = bs; scaleY = bs
            } else if (drawnSlide) {
                // digambar oleh slideDrawn di bawah
            } else if (slide) {
                // geser horizontal dari tepi kanan; sudut depan membulat lalu meluruskan saat tiba
                val q = local.value.coerceIn(0f, 1f); val rr = ((1f - q) * 44f).dp; val br = (backP * 32f).dp
                translationX = (1f - q) * W + backP * W * .05f; scaleX = bs; scaleY = bs
                clip = true; shape = RoundedCornerShape(topStart = rr, bottomStart = rr, topEnd = br, bottomEnd = br)
            } else if (focus) {
                // layar persiapan: tumbuh dari tengah (fade-through + sedikit membal), tanpa naik dari bawah
                val q = local.value
                alpha = (q * 1.6f).coerceIn(0f, 1f); val k = (.9f + .1f * q) * bs; scaleX = k; scaleY = k
                clip = true; shape = RoundedCornerShape((((1f - q.coerceIn(0f, 1f)) * 40f) + backP * 28f).coerceAtLeast(0f).dp)
            } else {
                val q = local.value
                translationY = (1f - q) * H * .12f; alpha = q.coerceIn(0f, 1f); scaleX = bs; scaleY = bs
                clip = true; shape = RoundedCornerShape(((1f - q) * 28f + backP * 28f).coerceAtLeast(0f).dp)
            }
        }.slideDrawn(drawnSlide, { local.value }, backP).drawBehind { if (nm != null && MorphHub.nm != null) Unit else drawRect(if (morph) androidx.compose.ui.graphics.lerp(fromC ?: fallback, surface, (rb.main.value * 2.2f).coerceIn(0f, 1f)) else if (instant && nm == null) surface.copy(alpha = enter.value.coerceIn(0f, 1f)) else surface) }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (morph) sstep(.22f, .86f, rb.main.value) else enter.value
                // isi halaman slide tertinggal sedikit di belakang tepinya: ada kedalaman, bukan satu papan datar
                if (slide && !drawnSlide) translationX = (1f - local.value.coerceIn(0f, 1f)) * size.width * .16f
            }.drawWithContent {
                val (mx, dy, s) = xf(size.width, size.height)
                // isi tertinggal sedikit di belakang tepi halaman, sama seperti Settings
                val dx = if (drawnSlide) mx + (1f - local.value.coerceIn(0f, 1f)) * size.width * .16f else mx
                if (dx == 0f && dy == 0f && s == 1f) drawContent()
                else translate(dx, dy) { scale(s, s, Offset(size.width / 2f, size.height / 2f)) { this@drawWithContent.drawContent() } }
            }) {
                // isi editor punya lapisan (RenderNode) sendiri: direkam SEKALI, lalu tiap frame morph hanya diputar ulang dengan geser + skala.
                // Tanpa ini seluruh UI editor (timeline, dock, top bar) ikut digambar ulang di tiap frame animasi, itu sumber berat / patah-patah saat buka & tutup.
                // Koordinat layout tidak berubah (identitas), jadi boundsInRoot di dalam editor tetap benar.
                Box(Modifier.fillMaxSize().graphicsLayer { }) { content() }
            }
            val gh = ghost; val sr = src
            if (morph && gh != null && sr != null) MorphGhost(sr, {
                val w = win.value; liveO()?.let { rb.rect(it, w.width.toFloat(), w.height.toFloat()).center } ?: sr.center
            }, { rb.main.value }, gh)
            // well kartu (latar abu + thumbnail) baru muncul di ~5% terakhir pendaratan: sebelumnya ikut memudar masuk sejak ~40% dan, karena mengikuti pusat wadah (bukan jalur preview terbang),
            // thumbnail kedua itu mengintip sebagai garis / tepi ganda di sisi preview (paling jelas di carousel dan rasio tinggi)
            val wg = wellGhost
            if (morph && wg != null && sr != null) MorphGhost(sr, {
                val w = win.value; liveO()?.let { rb.rect(it, w.width.toFloat(), w.height.toFloat()).center } ?: sr.center
            }, { rb.main.value }, wg, { q -> 1f - sstep(0f, .05f, q) })
            // gambar terbang menempel DI DALAM wadah: dipotong bentuk wadah itu sendiri (tidak pernah keluar dari wadah, sinkron dengan sisinya yang melar, apa pun rasionya)
            if (thumb != null && nm == null && !drawnSlide) FlyPreview(page, thumb, { morph }, { local.value }, liveFrame, xf)
        }
        // selagi menutup: lapisan penelan sentuhan di ATAS isi editor, jadi preview / tombol di bawahnya tidak menerima sentuhan baru sama sekali
        if (page.closing) Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
        // New project -> editor: kotak stage, kotak rasio & tombol Start melar jadi stage, kanvas & dock
        if (nm != null && MorphHub.nm === nm && thumb != null) NewMorphOverlay(nm, thumb.frames)
        // badge durasi: lapisan paling atas (di atas preview yang terbang), menempel di kartu yang tumbuh lalu memudar bersama ghost
        val bd = badge; val bs0 = badgeSrc; val sr2 = src
        if (morph && bd != null && bs0 != null && sr2 != null) {
            val d = LocalDensity.current
            Box(Modifier.size(with(d) { bs0.width.toDp() }, with(d) { bs0.height.toDp() }).graphicsLayer {
                val w = win.value; val c = liveO()?.let { rb.rect(it, w.width.toFloat(), w.height.toFloat()).center } ?: sr2.center
                val q = rb.main.value; val k = 1f + .08f * q.coerceIn(0f, 1f)
                val rx = bs0.center.x - sr2.center.x; val ry = bs0.center.y - sr2.center.y
                translationX = c.x + rx * k - bs0.width / 2f; translationY = c.y + ry * k - bs0.height / 2f
                alpha = 1f - sstep(.02f, .4f, q); scaleX = k; scaleY = k
            }) { bd() }
        }
    }
}
