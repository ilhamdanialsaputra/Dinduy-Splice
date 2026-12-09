package id.dinduy.splice

import android.net.Uri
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
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.isSpecified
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
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Navigasi = daftar halaman sederhana (tanpa library). Satu Activity. */
sealed class Page(val origin: Rect?) {
    var closing by mutableStateOf(false)
    /** progress of a slide page (0 = off-screen, 1 = in place): the layer below reads it for its parallax / dim / scale */
    var slideP by mutableFloatStateOf(0f)
    /** Settings & Diagnostics slide in horizontally over the page below instead of rising from the bottom */
    val slide: Boolean get() = this is Prefs || this is Diagnostics
    val fromColor: androidx.compose.ui.graphics.Color? = MorphHub.takeColor()
    val fromRadius: Float = MorphHub.takeRadius()
    val ghost: (@Composable () -> Unit)? = MorphHub.takeGhost()
    val list: Boolean = MorphHub.takeList()
    val badge: (@Composable () -> Unit)? = MorphHub.takeBadge()
    val badgeRect: Rect? = MorphHub.takeBadgeRect()
    /** New project: system photo picker already returned [uris]; the files are imported and optimized, then the editor opens. */
    class New(val uris: List<Uri>) : Page(null)
    /** instant = langsung penuh tanpa animasi masuk (project baru: halaman "New project" sudah menutupi layar). */
    class Edit(val project: Project, origin: Rect?, val shared: Rect? = MorphHub.take(), val instant: Boolean = false, val fromNew: NewMorph? = null) : Page(origin) { var stage by mutableStateOf<Rect?>(null) }
    class Pick(origin: Rect?) : Page(origin)
    class Diagnostics(origin: Rect?) : Page(origin)
    class Prefs(origin: Rect?) : Page(origin)
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Root() }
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
            repo.projects.collect { app.projects = it; app.loaded = true }
        }
    }
    LaunchedEffect(app.loaded) {
        val id = restoreId
        if (app.loaded && id != null && pages.isEmpty()) repo.load(id)?.let { pages.add(Page.Edit(it, null)) }
    }
    DisposableEffect(Unit) { onDispose { app.preview.close() } }

    fun close(p: Page) { p.closing = true }
    fun open(p: Page) {
        if (p is Page.Edit) {
            restoreId = p.project.id; val oo = p.origin
            if (oo != null && oo.width > 0f) { MorphHub.openId = p.project.id; MorphHub.openRect = oo } else { MorphHub.openId = null; MorphHub.openRect = null }
        }
        MorphHub.landed = false
        pages.add(p)
    }
    SideEffect { MorphHub.pagesOpen = pages.size }
    LaunchedEffect(pages.isEmpty()) { if (pages.isEmpty()) MorphHub.reset() }

    DinduyTheme(app.settings) {
        val back = remember { Animatable(0f) }
        PredictiveBackHandler(pages.isNotEmpty()) { flow ->
            try { flow.collect { back.snapTo(it.progress) }; pages.lastOrNull()?.let { close(it) }; back.snapTo(0f) }
            catch (e: CancellationException) { back.animateTo(0f); throw e }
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
                            { MorphHub.cards[e.project.id]?.well?.invoke() }, { e.stage }, { editor?.takeIf { it.project.id == e.project.id }?.let { it.stageLive || it.glFailed } ?: true },
                            {
                                // simpan perubahan terakhir SEKARANG dan tunggu daftar proyek di home ikut urut ulang: kartu tidak lompat setelah morph menutup mendarat
                                val ed = editor?.takeIf { it.project.id == e.project.id }
                                if (ed != null) {
                                    val ts = ed.project.ts; val stored = app.projects.firstOrNull { it.id == e.project.id }?.ts
                                    if (stored == null || stored < ts) {
                                        ed.flush()
                                        withTimeoutOrNull(600) { snapshotFlow { app.projects.firstOrNull { it.id == e.project.id }?.ts ?: 0L }.first { it >= ts } }
                                        withFrameNanos { }
                                    }
                                }
                            },
                            radius = { MorphHub.cards[e.project.id]?.wellR?.invoke() ?: 0f },
                            wellColor = { MorphHub.cards[e.project.id]?.wellColor?.invoke()?.takeIf { it.isSpecified } ?: androidx.compose.ui.graphics.Color.Transparent })
                    }, onHandoff = { reset ->
                        pages.removeAll { it is Page.New }; MorphHub.nm = null; if (reset) scope.launch { MorphHub.reset() }
                    }, onGone = {
                        pages.remove(page); MorphHub.fabOpen = false; MorphHub.landed = false; if (page is Page.Edit && MorphHub.openId == page.project.id) { MorphHub.openId = null; MorphHub.openRect = null }
                        if (page is Page.Edit) { if (editor?.project?.id == page.project.id) editor = null; if (pages.none { it is Page.Edit }) restoreId = null }
                    }) {
                        when (page) {
                            // FAB -> pemilih media Android -> layar optimize -> editor. Layar optimize TETAP ada di bawah sampai editor selesai tampil (lihat onHandoff)
                            is Page.New -> PrepareScreen(app, page.uris, { page.closing }, { close(page) }) { np -> open(Page.Edit(np, null, null, true)) }
                            is Page.Edit -> {
                                val ed = remember(page) { EditorState(app, page.project) }
                                DisposableEffect(ed) { editor = ed; onDispose { ed.dispose() } }
                                EditorScreen(ed, { close(page) }, { page.stage = it }) { open(Page.Pick(null)) }
                            }
                            is Page.Pick -> MediaPickerPage(app, { close(page) }) { list -> editor?.addAssets(list); close(page) }
                            is Page.Diagnostics -> DiagnosticsPage { close(page) }
                            is Page.Prefs -> SettingsPage(app, { close(page) }) { open(Page.Diagnostics(null)) }
                        }
                    }
                }
            }
            ToastOverlay()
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
private fun Modifier.parallaxUnder(u: () -> Float): Modifier = this.graphicsLayer {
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

/** Wadah morph dengan radius tiap sudut sendiri: sudut ikut melar/tertinggal bersama dua sisi yang membentuknya. */
class RubberShape(val rc: Rect, val tl: Float, val tr: Float, val br: Float, val bl: Float) : Shape {
    fun roundRect() = RoundRect(rc.left, rc.top, rc.right, rc.bottom, CornerRadius(tl.coerceAtLeast(0f)), CornerRadius(tr.coerceAtLeast(0f)), CornerRadius(br.coerceAtLeast(0f)), CornerRadius(bl.coerceAtLeast(0f)))
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(roundRect())
}

/** Radius sudut: bulat selama wadah masih melar, baru lurus saat hampir penuh; di bawah 0 (overshoot menutup) justru membulat lebih besar. */
private fun cornerR(fr: Float, q: Float): Float =
    if (q <= 0f) fr * (1f - q * 1.6f) else { val x = (q / .85f).coerceIn(0f, 1f); fr * (1f - x * x * (3f - 2f * x)) }

/** Persegi preview terbang + progres tiap sisinya (kiri, atas, kanan, bawah) */
class PrevGeo(val rect: Rect, val lp: Float, val tp: Float, val rp: Float, val bp: Float)

class ThumbSpec(val project: () -> Project, val frames: FrameProvider, val shared: Rect?, val card: () -> Rect?, val to: () -> Rect?, val live: () -> Boolean = { true }, val sync: suspend () -> Unit = {},
    /** radius (px) & warna well preview di kartu: preview terbang memakai keduanya, jadi sudutnya tidak pernah jadi kotak mendadak */
    val radius: () -> Float = { 0f }, val wellColor: () -> androidx.compose.ui.graphics.Color = { androidx.compose.ui.graphics.Color.Transparent })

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
    var isList by remember { mutableStateOf(page.list) }
    var badge by remember { mutableStateOf(page.badge) }
    var badgeSrc by remember { mutableStateOf(page.badgeRect) }
    val instant = edit?.instant == true
    val slide = page.slide; val focus = page is Page.New
    // slide: spring hampir kritis (nyaris tanpa overshoot, supaya tepi halaman tidak membuka celah); lainnya: pegas ekspresif bawaan
    val spec: FiniteAnimationSpec<Float> = if (slide) remember { spring<Float>(.92f, 300f, .001f) } else m.spatial(3)
    val nm = edit?.fromNew
    val local = remember { Animatable(if (instant) 1f else 0f) }
    val enter = remember { Animatable(if (instant && nm == null) 0f else 1f) }
    // alpha gambar terbang: 1 selama terbang/mendarat, baru memudar SETELAH stage asli di bawahnya siap (tanpa crossfade yang bolong = tanpa kedip)
    remember { if (openMorph) { MorphHub.thumbA = 1f }; 0 }   // sinkron di komposisi pertama: tidak ada frame tanpa gambar terbang
    val win = remember { mutableStateOf(IntSize.Zero) }
    // sumber terkini: wadah selalu menuju/menguncup ke posisi kartu SEKARANG
    val liveO: () -> Rect? = { edit?.let { e -> MorphHub.live[e.project.id]?.takeIf { it.width > 1f && it.height > 1f } } ?: src }

    LaunchedEffect(page) { snapshotFlow { local.value }.collect { page.slideP = it.coerceIn(0f, 1f) } }
    LaunchedEffect(Unit) {
        // urutan buka dibatalkan begitu halaman mulai menutup: tidak ada dua animasi yang berebut thumbA / rubber (itu sumber kedip saat menutup di tengah animasi buka)
        val seq = launch {
            if (openMorph) {
                val s = snapshotFlow { win.value }.first { it.width > 0 }
                rb.snap(0f); rb.run(1f, page.origin!!, s.width.toFloat(), s.height.toFloat(), isList)
                withTimeoutOrNull(500) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
                animate(1f, 0f, animationSpec = tween(120, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> MorphHub.thumbA = v }
            } else if (instant) {
                if (nm != null) {
                    nm.run()
                    withTimeoutOrNull(700) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
                    if (MorphHub.nm === nm) { nm.ovA.animateTo(0f, tween(180)); if (MorphHub.nm === nm) onHandoff(true) }
                } else { enter.animateTo(1f, m.eff(2)); if (!page.closing) onHandoff(true) }   // pilih media -> editor: setelah editor tampil penuh, halaman pilih media dilepas
            } else local.animateTo(1f, spec)
        }
        snapshotFlow { page.closing }.first { it }
        seq.cancel()
    }
    LaunchedEffect(page.closing) {
        if (!page.closing) return@LaunchedEffect
        if (instant && nm == null) onHandoff(false)   // ditutup sebelum animasi masuk selesai: halaman pilih media jangan muncul lagi
        if (nm != null && MorphHub.nm === nm) { nm.finishNow(); onHandoff(false) }
        // 1) Editor masih menutupi layar: simpan, tunggu urutan kartu final, lalu geser home (INSTAN, tak terlihat) sampai kartu tujuan utuh di dalam layar
        //    (kartu yang baru diedit bisa pindah ke baris Continue / jauh di bawah / di luar layar)
        if (edit != null && nm == null) {
            thumb?.sync?.invoke()
            MorphHub.reveal?.invoke(edit.project.id, false)
        }
        // 2) Ambil ulang SEMUA info sumber dari kartu SEKARANG (posisi, ukuran, warna, radius, isi): kartu bisa sudah berubah jenis (Other -> Continue) / geser sejak dibuka
        if (edit != null && nm == null) {
            val id = edit.project.id; val ci = MorphHub.cards[id]; val nb = ci?.bounds?.invoke() ?: MorphHub.live[id]
            if (ci != null && nb != null && nb.width > 1f && nb.height > 1f) {
                val wasMorph = morph
                morph = true; src = nb; fromC = ci.color(); fromR = ci.radius(); ghost = ci.ghostT; isList = ci.list; badge = ci.badge; badgeSrc = ci.badgeRect()
                MorphHub.live[id] = nb; MorphHub.openId = id; MorphHub.openRect = nb
                if (!wasMorph) { MorphHub.thumbA = 0f; rb.snap(1f) }   // dibuka tanpa kartu (project baru): morph balik ke kartunya di home, bukan zoom-out
            }
        }
        if (morph) {
            val s = snapshotFlow { win.value }.first { it.width > 0 }
            // 3) pra-muat thumbnail yang akan digambar sebagai preview terbang. Kalau belum ter-decode (kartu baru ter-compose oleh auto-scroll), preview kosong sementara stage sudah
            //    disembunyikan -> seluruh layar berkedip. Tunggu (maks 300 ms) sampai siap, lalu beri 2 frame supaya layout hasil auto-scroll benar-benar diam sebelum morph mulai.
            if (edit != null && nm == null && thumb != null) {
                withTimeoutOrNull(300) {
                    while (true) {
                        val ready = renderFrame(thumb.project(), 0.0).all { l -> l.c.m?.thumb == null || thumb.frames.frame(l) != null }
                        if (ready) break; withFrameNanos { }
                    }
                }
                withFrameNanos { }; withFrameNanos { }
                // posisi kartu bisa bergeser sedikit selama menunggu: ambil ulang sekali lagi
                MorphHub.cards[edit.project.id]?.bounds?.invoke()?.takeIf { it.width > 1f && it.height > 1f }?.let { nb2 -> src = nb2; MorphHub.live[edit.project.id] = nb2; MorphHub.openRect = nb2 }
            }
            kotlinx.coroutines.coroutineScope {
                // preview kartu cross-fade MASUK di atas stage yang masih penuh (bukan tiba-tiba opak): isi stage (frame terkini) dan thumbnail kartu bisa beda, pergantian instan itulah yang berkedip
                launch { animate(MorphHub.thumbA, 1f, animationSpec = tween(110, easing = androidx.compose.animation.core.LinearEasing)) { v, _ -> MorphHub.thumbA = v } }
                launch { rb.run(0f, liveO() ?: src ?: Rect(0f, 0f, 1f, 1f), s.width.toFloat(), s.height.toFloat(), isList) }
            }
            MorphHub.thumbA = 1f
            // mendarat: kartu asli tampil dulu di bawah wadah (identik), tunggu 2 frame, baru lepas halaman (pelepasan editor yang berat tidak lagi terlihat sebagai kedip)
            MorphHub.landed = true
            withFrameNanos { }; withFrameNanos { }
        } else local.animateTo(0f, spec)
        onGone()
    }

    val surface = MaterialTheme.colorScheme.surface
    val fallback = MaterialTheme.colorScheme.surfaceContainer
    // bentuk wadah morph SAAT INI (satu sumber untuk clip isi DAN lukisan latar: latar tidak pernah bergantung pada clip, jadi tidak mungkin memenuhi layar kalau clip gagal)
    val rubberNow: (Float, Float, Float) -> RubberShape? = { W, H, bk ->
        val oo = liveO()
        if (morph && oo != null) {
            val cr = rb.rect(oo, W, H); val fr = if (fromR > 0f) fromR else 28f * dn
            RubberShape(cr, cornerR(fr, (rb.l.value + rb.t.value) / 2f) + bk, cornerR(fr, (rb.r.value + rb.t.value) / 2f) + bk,
                cornerR(fr, (rb.r.value + rb.b.value) / 2f) + bk, cornerR(fr, (rb.l.value + rb.b.value) / 2f) + bk)
        } else null
    }
    // geometri preview terbang: tiap sisinya memakai pegas yang SAMA dengan sisi wadah yang bersangkutan -> preview ikut melar / tertinggal / memantul bersama wadah
    val lastWell = remember { arrayOfNulls<Rect>(1) }
    val prev: () -> PrevGeo? = prev@{
        val th = thumb ?: return@prev null
        val from0 = th.card() ?: th.shared; if (from0 != null) lastWell[0] = from0
        val a0 = from0 ?: lastWell[0] ?: return@prev null
        val s0 = th.to() ?: a0
        val q = local.value.coerceIn(0f, 1f)
        val lp = if (morph) rb.l.value else q; val tp = if (morph) rb.t.value else q; val rp = if (morph) rb.r.value else q; val bp = if (morph) rb.b.value else q
        PrevGeo(Rect(a0.left + (s0.left - a0.left) * lp, a0.top + (s0.top - a0.top) * tp, a0.right + (s0.right - a0.right) * rp, a0.bottom + (s0.bottom - a0.bottom) * bp), lp, tp, rp, bp)
    }
    // isi editor mengikuti pusat wadah + skala seragam (dx, dy, s)
    val xf: (Float, Float) -> Triple<Float, Float, Float> = { W, H ->
        val oo = liveO()
        if (morph && oo != null) { val cr = rb.rect(oo, W, H); Triple(cr.center.x - W / 2f, cr.center.y - H / 2f, .84f + .16f * rb.main.value) } else Triple(0f, 0f, 1f)
    }
    Box(Modifier.fillMaxSize().parallaxUnder(under).onSizeChanged { win.value = it; MorphHub.winW = it.width.toFloat(); MorphHub.winH = it.height.toFloat() }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val W = size.width; val H = size.height; val bs = 1f - .1f * backP
            val bk = backP * 28f * dn
            val rs = rubberNow(W, H, bk)
            if (rs != null) {
                shape = rs
                clip = true; scaleX = bs; scaleY = bs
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
        }.drawBehind {
                if (nm != null && MorphHub.nm != null) Unit
                else if (morph) {
                    val col = androidx.compose.ui.graphics.lerp(fromC ?: fallback, surface, (rb.main.value * 2.2f).coerceIn(0f, 1f))
                    val rs = rubberNow(size.width, size.height, backP * 28f * dn)
                    // digambar PERSIS di bentuk wadah (bukan persegi layar penuh yang mengandalkan clip): kalau clip sempat gagal, tidak ada layar penuh yang berkedip
                    if (rs != null) drawPath(androidx.compose.ui.graphics.Path().apply { addRoundRect(rs.roundRect()) }, col)
                } else drawRect(if (instant && nm == null) surface.copy(alpha = enter.value.coerceIn(0f, 1f)) else surface)
            }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (morph) sstep(.18f, .8f, rb.main.value) else enter.value
                // isi halaman slide tertinggal sedikit di belakang tepinya: ada kedalaman, bukan satu papan datar
                if (slide) translationX = (1f - local.value.coerceIn(0f, 1f)) * size.width * .16f
            }.drawWithContent {
                val (dx, dy, s) = xf(size.width, size.height)
                if (dx == 0f && dy == 0f && s == 1f) drawContent()
                else translate(dx, dy) { scale(s, s, Offset(size.width / 2f, size.height / 2f)) { this@drawWithContent.drawContent() } }
            }) { content() }
            val gh = ghost; val sr = src
            if (morph && gh != null && sr != null) MorphGhost(sr, {
                val w = win.value; liveO()?.let { rb.rect(it, w.width.toFloat(), w.height.toFloat()).center } ?: sr.center
            }, { rb.main.value }, gh)
        }
        if (thumb != null && nm == null) {
            val painter = remember { Painter() }
            val bgPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }
            Canvas(Modifier.fillMaxSize()) {
                val q = (if (morph) rb.main.value else local.value).coerceIn(0f, 1f)
                val a = if (morph) MorphHub.thumbA else 1f - sstep(.98f, .998f, q); if (a <= .01f) return@Canvas
                (thumb.frames as? ThumbStore)?.version?.intValue   // thumbnail baru selesai di-decode -> gambar ulang
                val g = prev() ?: return@Canvas
                val r = g.rect; val w = r.width; val h = r.height; if (w < 1f || h < 1f) return@Canvas
                val pr = thumb.project(); val pw = pr.canvas.w.toFloat(); val ph = pr.canvas.h.toFloat()
                val wr = thumb.radius()
                // sudut mengikuti sisi-sisinya (sama seperti wadah): bulat di kartu, meluruh jadi siku di stage, tidak pernah siku mendadak
                val tl = cornerR(wr, (g.lp + g.tp) / 2f); val trr = cornerR(wr, (g.rp + g.tp) / 2f)
                val brr = cornerR(wr, (g.rp + g.bp) / 2f); val bl = cornerR(wr, (g.lp + g.bp) / 2f)
                // isi: contain di kartu (seluruh frame terlihat), mengisi penuh saat tiba di stage (rasio sama -> keduanya identik)
                val avg = (g.lp + g.tp + g.rp + g.bp) / 4f
                val contain = min(w / pw, h / ph); val cover = maxOf(w / pw, h / ph)
                val k = contain + (cover - contain) * sstep(.15f, .85f, avg)
                bgPaint.color = thumb.wellColor().toArgb()
                drawIntoCanvas { cv ->
                    val n = cv.nativeCanvas
                    val path = android.graphics.Path().apply { addRoundRect(android.graphics.RectF(r.left, r.top, r.right, r.bottom), floatArrayOf(tl, tl, trr, trr, brr, brr, bl, bl), android.graphics.Path.Direction.CW) }
                    n.save(); n.clipPath(path)
                    if (a < .999f) n.saveLayerAlpha(r.left, r.top, r.right, r.bottom, (a * 255).toInt()) else n.save()
                    n.drawRect(r.left, r.top, r.right, r.bottom, bgPaint)
                    n.translate(r.center.x - pw * k / 2f, r.center.y - ph * k / 2f); n.scale(k, k)
                    painter.draw(n, pr, 0.0, thumb.frames); n.restore(); n.restore()
                }
            }
        }
        // New project -> editor: kotak stage, kotak rasio & tombol Start melar jadi stage, kanvas & dock
        if (nm != null && MorphHub.nm === nm && thumb != null) NewMorphOverlay(nm, thumb.frames)
        // badge durasi: lapisan paling atas, menempel di sudut kanan-bawah PREVIEW (bukan di pusat wadah) dan ikut pegas sisi kanan / bawahnya,
        // jadi selalu sinkron dengan preview. Ia keluar lebih dulu saat membuka dan masuk paling akhir saat menutup.
        val bd = badge; val bs0 = badgeSrc
        if (morph && bd != null && bs0 != null) {
            val d = LocalDensity.current
            Box(Modifier.size(with(d) { bs0.width.toDp() }, with(d) { bs0.height.toDp() }).graphicsLayer {
                val g = prev()
                if (g == null) { alpha = 0f } else {
                    val avg = (g.lp + g.tp + g.rp + g.bp) / 4f
                    translationX = g.rect.right - 8f * dn - bs0.width; translationY = g.rect.bottom - 8f * dn - bs0.height
                    alpha = (1f - sstep(0f, .35f, avg)) * MorphHub.thumbA.coerceIn(0f, 1f)
                }
            }) { bd() }
        }
    }
}
