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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Navigasi = daftar halaman sederhana (tanpa library). Satu Activity. */
sealed class Page(val origin: Rect?) {
    var closing by mutableStateOf(false)
    class New(val assetIds: List<String>, origin: Rect?) : Page(origin)
    class Edit(val project: Project, origin: Rect?) : Page(origin)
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
    fun open(p: Page) { pages.add(p); if (p is Page.Edit) restoreId = p.project.id }

    DinduyTheme(app.settings) {
        val m = LocalMotion.current
        val under by animateFloatAsState(if (pages.isNotEmpty()) .92f else 1f, m.spatial(3), label = "under")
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
                    PageLayer(page, if (isTop) back.value else 0f, onGone = {
                        pages.remove(page); if (page is Page.Edit) { if (editor?.project?.id == page.project.id) editor = null; if (pages.none { it is Page.Edit }) restoreId = null }
                    }) {
                        when (page) {
                            is Page.New -> NewProjectPage(app, page.assetIds, { close(page) }) { np ->
                                scope.launch { repo.save(np) }; app.mediaSel.clear()
                                val i = pages.indexOf(page); if (i >= 0) pages.removeAt(i)
                                open(Page.Edit(np, null))
                            }
                            is Page.Edit -> {
                                val ed = remember(page) { EditorState(app, page.project) }
                                DisposableEffect(ed) { editor = ed; onDispose { ed.dispose() } }
                                EditorScreen(ed, { close(page) }) { open(Page.Pick(null)) }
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

/** Transisi halaman: container-transform dari origin (atau slide+fade), plus progres predictive back. */
@Composable
private fun PageLayer(page: Page, backP: Float, onGone: () -> Unit, content: @Composable () -> Unit) {
    val m = LocalMotion.current;
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, m.spatial(3)) }
    LaunchedEffect(page.closing) { if (page.closing) { p.animateTo(0f, m.spatial(3)); onGone() } }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val q = p.value; val o = page.origin; val W = size.width; val H = size.height
        val bs = 1f - .1f * backP
        if (o != null && o.width > 0f) {
            val sx = o.width / W; val sy = o.height / H
            scaleX = (sx + (1f - sx) * q) * bs; scaleY = (sy + (1f - sy) * q) * bs
            translationX = (o.center.x - W / 2) * (1f - q); translationY = (o.center.y - H / 2) * (1f - q)
            alpha = (q * 4f).coerceIn(0f, 1f)
        } else {
            translationY = (1f - q) * H * .12f; alpha = q.coerceIn(0f, 1f); scaleX = bs; scaleY = bs
        }
        clip = true; shape = RoundedCornerShape(((1f - q) * 28f + backP * 28f).coerceAtLeast(0f).dp)
    }.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) { content() }
}
