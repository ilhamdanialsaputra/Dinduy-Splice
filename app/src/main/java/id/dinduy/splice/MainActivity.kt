package id.dinduy.splice

import android.os.Bundle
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
    val fromColor: androidx.compose.ui.graphics.Color? = MorphHub.takeColor()
    val fromRadius: Float = MorphHub.takeRadius()
    val ghost: (@Composable () -> Unit)? = MorphHub.takeGhost()
    val list: Boolean = MorphHub.takeList()
    val badge: (@Composable () -> Unit)? = MorphHub.takeBadge()
    val badgeRect: Rect? = MorphHub.takeBadgeRect()
    class New(val assetIds: List<String>, origin: Rect?) : Page(origin)
    /** instant = langsung penuh tanpa animasi masuk (project baru: halaman "New project" sudah menutupi layar). */
    class Edit(val project: Project, origin: Rect?, val shared: Fly? = MorphHub.take(), val instant: Boolean = false, val fromNew: NewMorph? = null) : Page(origin) { var stage by mutableStateOf<Rect?>(null) }
    class Pick(origin: Rect?) : Page(origin)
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
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim)) {
            Box(Modifier.fillMaxSize()) {
                MainScreen(app, { p, r -> open(Page.Edit(p, r)) }, { ids, r -> open(Page.New(ids, r)) })
            }
            pages.toList().forEachIndexed { idx, page ->
                key(page) {
                    val isTop = idx == pages.lastIndex
                    PageLayer(page, if (isTop) back.value else 0f, (page as? Page.Edit)?.let { e ->
                        // gambar terbang = persis gambar kartu: provider thumbnail yang sama (bukan frame preview) dan project TERKINI dari editor (bukan snapshot saat dibuka)
                        ThumbSpec({ editor?.takeIf { it.project.id == e.project.id }?.project ?: e.project }, app.thumbs, e.shared,
                            { MorphHub.cards[e.project.id]?.thumb?.invoke() }, { e.stage }, { editor?.takeIf { it.project.id == e.project.id }?.let { it.stageLive || it.glFailed } ?: true })
                    }, onHandoff = { reset ->
                        pages.removeAll { it is Page.New }; MorphHub.nm = null; if (reset) scope.launch { MorphHub.reset() }
                    }, onGone = {
                        pages.remove(page); MorphHub.fabOpen = false; MorphHub.landed = false; if (page is Page.Edit && MorphHub.openId == page.project.id) { MorphHub.openId = null; MorphHub.openRect = null }
                        if (page is Page.Edit) { if (editor?.project?.id == page.project.id) editor = null; if (pages.none { it is Page.Edit }) restoreId = null }
                    }) {
                        when (page) {
                            is Page.New -> NewProjectPage(app, page.assetIds, { close(page) }) { np, nm ->
                                scope.launch { repo.save(np) }; app.mediaSel.clear()
                                if (nm != null) {
                                    // halaman New project TETAP ada di bawah: kotak stage, kotak rasio & tombol Start melar jadi stage, kanvas & dock editor
                                    MorphHub.nm = nm
                                    open(Page.Edit(np, null, null, true, nm))
                                } else {
                                    val i = pages.indexOf(page); if (i >= 0) pages.removeAt(i)
                                    scope.launch { MorphHub.reset() }
                                    open(Page.Edit(np, null, null, true))
                                }
                            }
                            is Page.Edit -> {
                                val ed = remember(page) { EditorState(app, page.project) }
                                DisposableEffect(ed) { editor = ed; onDispose { ed.dispose() } }
                                EditorScreen(ed, { close(page) }, { page.stage = it }) { open(Page.Pick(null)) }
                            }
                            is Page.Pick -> MediaPickerPage(app, { close(page) }) { list -> editor?.addAssets(list); close(page) }
                        }
                    }
                }
            }
            ToastOverlay()
            crash?.let { txt ->
                AlertDialog(onDismissRequest = {}, title = { Text("Crash terakhir") },
                    text = { Box(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) { Text(txt.take(6000), fontSize = 10.sp) } },
                    dismissButton = { TextButton({
                        runCatching {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", txt))
                            android.widget.Toast.makeText(ctx, "Tersalin", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Salin") } },
                    confirmButton = { TextButton({ runCatching { File(ctx.filesDir, "crash.txt").delete() }; crash = null }) { Text("Tutup") } })
            }
        }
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

class ThumbSpec(val project: () -> Project, val frames: FrameProvider, val shared: Fly?, val card: () -> Fly?, val to: () -> Rect?, val live: () -> Boolean = { true })

/**
 * Container transform karet: wadah tumbuh dari rect kartu/FAB ke layar penuh (atau sebaliknya). Tiap sisi punya pegas
 * sendiri ([Rubber]) sehingga bentuknya melar dan memantul, sudutnya ikut bulat/melar. Isi sumber (ghost) menempel di
 * pusat wadah lalu memudar; isi editor ikut pusat wadah sambil tumbuh (skala seragam, tidak gepeng) dan memudar masuk.
 * Halaman yang dibuka tanpa kartu (project baru) tetap morph balik ke kartunya saat ditutup.
 */
@Composable
private fun PageLayer(page: Page, backP: Float, thumb: ThumbSpec?, onHandoff: (Boolean) -> Unit, onGone: () -> Unit, content: @Composable () -> Unit) {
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
    val nm = edit?.fromNew
    val local = remember { Animatable(if (instant) 1f else 0f) }
    val enter = remember { Animatable(if (instant && nm == null) 0f else 1f) }
    // alpha gambar terbang: 1 selama terbang/mendarat, baru memudar SETELAH stage asli di bawahnya siap (tanpa crossfade yang bolong = tanpa kedip)
    remember { if (openMorph) { MorphHub.thumbA = 1f }; 0 }   // sinkron di komposisi pertama: tidak ada frame tanpa gambar terbang
    val win = remember { mutableStateOf(IntSize.Zero) }
    // sumber terkini: wadah selalu menuju/menguncup ke posisi kartu SEKARANG
    val liveO: () -> Rect? = { edit?.let { e -> MorphHub.live[e.project.id]?.takeIf { it.width > 1f && it.height > 1f } } ?: src }

    LaunchedEffect(Unit) {
        if (openMorph) {
            val s = snapshotFlow { win.value }.first { it.width > 0 }
            rb.snap(0f); rb.run(1f, page.origin!!, s.width.toFloat(), s.height.toFloat(), isList)
            withTimeoutOrNull(700) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
            animate(1f, 0f, animationSpec = tween(160)) { v, _ -> MorphHub.thumbA = v }
        } else if (instant) {
            if (nm != null) {
                nm.run()
                withTimeoutOrNull(700) { snapshotFlow { thumb?.live?.invoke() ?: true }.first { it } }
                if (MorphHub.nm === nm) { nm.ovA.animateTo(0f, tween(180)); if (MorphHub.nm === nm) onHandoff(true) }
            } else enter.animateTo(1f, m.eff(2))
        } else local.animateTo(1f, m.spatial(3))
    }
    LaunchedEffect(page.closing) {
        if (!page.closing) return@LaunchedEffect
        MorphHub.thumbA = 1f   // gambar terbang langsung opak di atas stage
        if (morph && edit != null) MorphHub.cards[edit.project.id]?.let { ghost = it.ghostT }   // saat mendarat, isi kartu (termasuk thumbnail) sudah ada di bawah gambar terbang
        if (nm != null && MorphHub.nm === nm) { nm.finishNow(); onHandoff(false) }
        if (!morph && edit != null) {
            val id = edit.project.id; val lr = MorphHub.live[id]; val ci = MorphHub.cards[id]
            if (lr != null && ci != null && lr.width > 1f && lr.height > 1f) {
                // dibuka tanpa kartu (project baru): morph balik ke kartunya di home, bukan zoom-out
                morph = true; src = lr; fromC = ci.color(); fromR = ci.radius(); ghost = ci.ghost; isList = ci.list; badge = ci.badge; badgeSrc = ci.badgeRect()
                MorphHub.openId = id; MorphHub.openRect = lr
                rb.snap(1f)
            }
        }
        if (morph) {
            val s = snapshotFlow { win.value }.first { it.width > 0 }
            rb.run(0f, liveO() ?: src ?: Rect(0f, 0f, 1f, 1f), s.width.toFloat(), s.height.toFloat(), isList)
            // mendarat: kartu asli tampil dulu di bawah wadah (identik), tunggu 2 frame, baru lepas halaman (pelepasan editor yang berat tidak lagi terlihat sebagai kedip)
            MorphHub.landed = true
            withFrameNanos { }; withFrameNanos { }
        } else local.animateTo(0f, m.spatial(3))
        onGone()
    }

    val surface = MaterialTheme.colorScheme.surface
    val fallback = MaterialTheme.colorScheme.surfaceContainer
    // isi editor mengikuti pusat wadah + skala seragam (dx, dy, s)
    val xf: (Float, Float) -> Triple<Float, Float, Float> = { W, H ->
        val oo = liveO()
        if (morph && oo != null) { val cr = rb.rect(oo, W, H); Triple(cr.center.x - W / 2f, cr.center.y - H / 2f, .84f + .16f * rb.main.value) } else Triple(0f, 0f, 1f)
    }
    Box(Modifier.fillMaxSize().onSizeChanged { win.value = it; MorphHub.winW = it.width.toFloat(); MorphHub.winH = it.height.toFloat() }) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val W = size.width; val H = size.height; val bs = 1f - .1f * backP
            val oo = liveO()
            if (morph && oo != null) {
                val cr = rb.rect(oo, W, H); val fr = if (fromR > 0f) fromR else 28f * dn; val bk = backP * 28f * dn
                shape = RubberShape(cr, cornerR(fr, (rb.l.value + rb.t.value) / 2f) + bk, cornerR(fr, (rb.r.value + rb.t.value) / 2f) + bk,
                    cornerR(fr, (rb.r.value + rb.b.value) / 2f) + bk, cornerR(fr, (rb.l.value + rb.b.value) / 2f) + bk)
                clip = true; scaleX = bs; scaleY = bs
            } else {
                val q = local.value
                translationY = (1f - q) * H * .12f; alpha = q.coerceIn(0f, 1f); scaleX = bs; scaleY = bs
                clip = true; shape = RoundedCornerShape(((1f - q) * 28f + backP * 28f).coerceAtLeast(0f).dp)
            }
        }.drawBehind { if (nm != null && MorphHub.nm != null) Unit else drawRect(if (morph) androidx.compose.ui.graphics.lerp(fromC ?: fallback, surface, (rb.main.value * 2.2f).coerceIn(0f, 1f)) else surface) }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (morph) sstep(.18f, .8f, rb.main.value) else enter.value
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
            val painter = remember { Painter() }; val lastFrom = remember { arrayOfNulls<Fly>(1) }
            Canvas(Modifier.fillMaxSize()) {
                val q = (if (morph) rb.main.value else local.value).coerceIn(0f, 1f)
                val a = if (morph) MorphHub.thumbA else 1f - sstep(.98f, .998f, q); if (a <= .01f) return@Canvas
                (thumb.frames as? ThumbStore)?.version?.intValue   // thumbnail baru selesai di-decode -> gambar ulang
                val from0 = thumb.card() ?: thumb.shared; if (from0 != null) lastFrom[0] = from0
                val from = from0 ?: lastFrom[0] ?: return@Canvas   // rect kartu sempat hilang (kartu re-layout) -> pakai yang terakhir, jangan menghilang
                val (dx, dy, s) = xf(size.width, size.height); val cx = size.width / 2f; val cy = size.height / 2f
                val to = thumb.to()?.let { t0 ->
                    Rect(cx + (t0.left - cx) * s + dx, cy + (t0.top - cy) * s + dy, cx + (t0.right - cx) * s + dx, cy + (t0.bottom - cy) * s + dy)
                } ?: from.clip
                // clip (well <-> stage) dan konten (kanvas cover <-> stage) berinterpolasi bersamaan: di ujung kartu isinya persis thumbnail kartu (cover), di ujung editor persis stage
                fun mix(a: Rect, b: Rect) = Rect(a.left + (b.left - a.left) * q, a.top + (b.top - a.top) * q, a.right + (b.right - a.right) * q, a.bottom + (b.bottom - a.bottom) * q)
                val cl = mix(from.clip, to); val ct = mix(from.content, to)
                val l = cl.left; val t = cl.top; val r = cl.right; val b = cl.bottom
                val pr = thumb.project(); val k = ct.width / pr.canvas.w.toFloat(); if (k <= 0f || r <= l || b <= t) return@Canvas
                drawIntoCanvas { cv ->
                    val n = cv.nativeCanvas; n.saveLayerAlpha(l, t, r, b, (a * 255).toInt()); val cr0 = 24f * dn * (1f - q); n.clipPath(android.graphics.Path().apply { addRoundRect(android.graphics.RectF(l, t, r, b), cr0, cr0, android.graphics.Path.Direction.CW) }); n.translate(ct.left, ct.top); n.scale(k, k)
                    painter.draw(n, pr, 0.0, thumb.frames); n.restore()
                }
            }
        }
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
