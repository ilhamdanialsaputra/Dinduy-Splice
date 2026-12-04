package id.dinduy.splice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
    class New(val assetIds: List<String>, origin: Rect?) : Page(origin)
    class Edit(val project: Project, origin: Rect?, val shared: Rect? = MorphHub.take()) : Page(origin) { var stage by mutableStateOf<Rect?>(null) }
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
        pages.add(p)
    }
    SideEffect { MorphHub.pagesOpen = pages.size }
    LaunchedEffect(pages.isEmpty()) { if (pages.isEmpty()) MorphHub.openP.snapTo(0f) }

    DinduyTheme(app.settings) {
        val m = LocalMotion.current
        // morph dari kartu / FAB: layar bawah TIDAK ikut mengecil (kartu lain yang memberi ruang, FAB digambar wadah); halaman biasa tetap mengecilkan layar bawah
        val topMorph = pages.lastOrNull()?.let { (it.origin?.width ?: 0f) > 0f } == true
        val under by animateFloatAsState(if (pages.isEmpty() || topMorph) 1f else .92f, m.spatial(3), label = "under")
        val back = remember { Animatable(0f) }
        PredictiveBackHandler(pages.isNotEmpty()) { flow ->
            try { flow.collect { back.snapTo(it.progress) }; pages.lastOrNull()?.let { close(it) }; back.snapTo(0f) }
            catch (e: CancellationException) { back.animateTo(0f); throw e }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim)) {
            Box(Modifier.fillMaxSize().graphicsLayer { scaleX = under; scaleY = under; val rr = ((1f - under) / .08f * 32f).coerceAtLeast(0f); clip = rr > .5f; shape = RoundedCornerShape(rr.dp) }) {
                MainScreen(app, { p, r -> open(Page.Edit(p, r)) }, { ids, r -> open(Page.New(ids, r)) })
            }
            pages.toList().forEachIndexed { idx, page ->
                key(page) {
                    val isTop = idx == pages.lastIndex
                    PageLayer(page, if (isTop) back.value else 0f, (page as? Page.Edit)?.let { e -> e.shared?.let { sh -> ThumbSpec(e.project, app.thumbs, sh) { e.stage } } }, onGone = {
                        pages.remove(page); if (page is Page.Edit && MorphHub.openId == page.project.id) { MorphHub.openId = null; MorphHub.openRect = null }
                        if (page is Page.Edit) { if (editor?.project?.id == page.project.id) editor = null; if (pages.none { it is Page.Edit }) restoreId = null }
                    }) {
                        when (page) {
                            is Page.New -> NewProjectPage(app, page.assetIds, { close(page) }) { np ->
                                scope.launch { repo.save(np) }; app.mediaSel.clear()
                                val i = pages.indexOf(page); if (i >= 0) pages.removeAt(i)
                                scope.launch { MorphHub.openP.snapTo(0f) }
                                open(Page.Edit(np, null))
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

class MorphShape(val l: Float, val t: Float, val r: Float, val b: Float, val rad: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(RoundRect(l, t, r, b, CornerRadius(rad.coerceAtLeast(0f))))
}

class ThumbSpec(val project: Project, val frames: FrameProvider, val from: Rect, val to: () -> Rect?)

/**
 * Container transform sungguhan: wadah membesar dari rect kartu ke layar penuh (isi TIDAK di-scale/gepeng,
 * hanya di-mask), kartu memudar lewat latar yang menutup, lalu isi editor fade-in. Thumbnail preview
 * berpindah sebagai shared element dari kartu ke posisi kanvas di editor (dan sebaliknya saat ditutup).
 */
@Composable
private fun PageLayer(page: Page, backP: Float, thumb: ThumbSpec?, onGone: () -> Unit, content: @Composable () -> Unit) {
    val m = LocalMotion.current; val dn = LocalDensity.current.density
    val o = page.origin; val morph = o != null && o.width > 0f
    // morph memakai progres bersama (MorphHub.openP) supaya kartu lain & FAB bergerak serempak dengan wadah
    val local = remember { Animatable(0f) }
    val p = if (morph) MorphHub.openP else local
    val openSpec: androidx.compose.animation.core.AnimationSpec<Float> = if (!morph) m.spatial(3) else if (m.reduced) m.eff(2) else androidx.compose.animation.core.spring<Float>(.88f, 460f)
    val closeSpec: androidx.compose.animation.core.AnimationSpec<Float> = if (!morph) m.spatial(3) else if (m.reduced) m.eff(2) else androidx.compose.animation.core.spring<Float>(.92f, 520f)
    LaunchedEffect(Unit) { if (morph) p.snapTo(0f); p.animateTo(1f, openSpec) }
    LaunchedEffect(page.closing) { if (page.closing) { p.animateTo(0f, closeSpec); onGone() } }
    val surface = MaterialTheme.colorScheme.surface
    val fromC = page.fromColor ?: MaterialTheme.colorScheme.surfaceContainer; val fr = if (page.fromRadius > 0f) page.fromRadius else 28f * dn
    // sumber terkini: saat menutup, wadah menguncup ke posisi kartu SEKARANG (bukan posisi saat dibuka)
    val liveO: () -> Rect? = { (page as? Page.Edit)?.let { e -> MorphHub.live[e.project.id]?.takeIf { it.width > 1f && it.height > 1f } } ?: o }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer {
            val q = p.value; val W = size.width; val H = size.height; val bs = 1f - .1f * backP
            val oo = liveO()
            if (morph && oo != null) {
                shape = MorphShape(oo.left * (1f - q), oo.top * (1f - q), oo.right * (1f - q) + W * q, oo.bottom * (1f - q) + H * q, (fr * (1f - q) + backP * 28f * dn))
                clip = true; scaleX = bs; scaleY = bs
            } else {
                translationY = (1f - q) * H * .12f; alpha = q.coerceIn(0f, 1f); scaleX = bs; scaleY = bs
                clip = true; shape = RoundedCornerShape(((1f - q) * 28f + backP * 28f).coerceAtLeast(0f).dp)
            }
        }.drawBehind { drawRect(if (morph) androidx.compose.ui.graphics.lerp(fromC, surface, (p.value * 2.2f).coerceIn(0f, 1f)) else surface) }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = if (morph) ((p.value - .3f) / .5f).coerceIn(0f, 1f) else 1f
                if (morph) translationY = (1f - p.value.coerceIn(0f, 1f)) * 24f * dn
            }) { content() }
            val gh = page.ghost
            if (morph && o != null && gh != null) MorphGhost(o, liveO, { p.value }, gh)
        }
        if (thumb != null) {
            val painter = remember { Painter() }
            Canvas(Modifier.fillMaxSize()) {
                val q = p.value.coerceIn(0f, 1f); val f0 = thumb.from; val lo = liveO()
                val from = if (lo != null && o != null) Rect(lo.left + (f0.left - o.left), lo.top + (f0.top - o.top), lo.left + (f0.left - o.left) + f0.width, lo.top + (f0.top - o.top) + f0.height) else f0
                val to = thumb.to() ?: from
                val a = if (q < .6f) 1f else (1f - (q - .6f) / .3f).coerceIn(0f, 1f); if (a <= .01f) return@Canvas
                val l = from.left + (to.left - from.left) * q; val t = from.top + (to.top - from.top) * q
                val r = from.right + (to.right - from.right) * q; val b = from.bottom + (to.bottom - from.bottom) * q
                val pr = thumb.project; val k = (r - l) / pr.canvas.w.toFloat(); if (k <= 0f) return@Canvas
                drawIntoCanvas { cv ->
                    val n = cv.nativeCanvas; n.saveLayerAlpha(l, t, r, b, (a * 255).toInt()); n.clipRect(l, t, r, b); n.translate(l, t); n.scale(k, k)
                    painter.draw(n, pr, min(1.2, pr.dur() / 2), thumb.frames, thumb = true); n.restore()
                }
            }
        }
    }
}
