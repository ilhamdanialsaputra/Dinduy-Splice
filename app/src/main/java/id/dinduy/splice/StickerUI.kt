package id.dinduy.splice

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import com.airbnb.lottie.LottieDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private var stickerColor by mutableIntStateOf(0xFFFF3B30.toInt())
private val PRESETS = listOf(0xFFFF3B30, 0xFFFFC928, 0xFF34A853, 0xFF1A73E8, 0xFFFFFFFF).map { it.toInt() }

fun openStickers(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { StickerPanel(ed) })
}

private fun place(ed: EditorState, a: Asset, scale: Double) {
    ed.closePanel()
    ed.addClip(cMedia(a, r3(ed.tc)).copy(name = a.name, base = Base(s = scale)), "overlay")
}

private fun add(ed: EditorState, id: String, name: String) {
    ed.hap.tick()
    ed.app.scope.launch {
        try { place(ed, makeSticker(ed.app.ctx, id, name, stickerColor), .4) }
        catch (e: Throwable) { Diag.warn("stiker gagal", e); Toasts.show("Could not create that sticker") }
    }
}

@Composable
private fun StickerPanel(ed: EditorState) {
    var page by remember { mutableIntStateOf(0) } // 0 grid, 1 color, 2 your own
    val ctx = LocalContext.current
    val all = remember { STICKER_DRAWN.map { it.id to it.name } + notoList(ctx) }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val area = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pv = LocalSheetPv.current
    BackHandler(page != 0) { page = 0 }
    BarSearchSlot(ed) { bar ->
        val sheet = panel[0].rootRect(); val grid = area[0].rootRect(); val cap = bar.capsule.rootRect(); val back = bar.back.rootRect()
        if (sheet != null && grid != null && cap != null && back != null) ed.search = SearchReq(
            "Sticker", "Search stickers", all.map { SearchItem(it.first, it.second) }, 120.dp, 8.dp,
            sheet, grid, cap, back, bar.done.rootRect(), 0, pv(), true, { k -> add(ed, k, all.first { it.first == k }.second) },
        ) { k, onClick -> Tile(k, onClick) }
    }
    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        SheetHeader(ed, "Stickers") { StatusLine("Noto Emoji by Google, CC BY 4.0", false, false) }
        RailPage {
            AnimatedContent(page, Modifier.fillMaxSize().onGloballyPositioned { area[0] = it }, transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                slideInHorizontally(spring(.85f, 500f)) { it * dir } togetherWith slideOutHorizontally(spring(.85f, 500f)) { -it * dir }
            }, label = "stp") { p ->
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        if (p != 0) Chip("Back", { page = 0 }, height = 44.dp)
                        else {
                            Chip("Your own", { page = 2 }, icon = Sym.UploadFile, height = 44.dp)
                            Spacer(Modifier.weight(1f))
                            Text("Color for dotted", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            Box(Modifier.size(44.dp).melar().clip(CircleShape).background(Color(stickerColor)).clickable { page = 1 })
                        }
                    }
                    when (p) {
                        0 -> ThumbGrid(all.size, { all[it].first }) { i -> Tile(all[i].first) { add(ed, all[i].first, all[i].second) } }
                        1 -> ColorPage()
                        else -> OwnPage(ed)
                    }
                }
            }
        }
    }
}

/** Hanya kartu yang terlihat di kisi yang dikomposisi, jadi hanya itu yang dianimasikan. */
@Composable
private fun Tile(id: String, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val d = remember(id) { STICKER_DRAWN.firstOrNull { it.id == id } }
    val lottie by produceState<LottieDrawable?>(null, id) {
        if (d == null) value = withContext(Dispatchers.IO) { runCatching { LottieDrawable().apply { setComposition(notoComp(ctx, id)) } }.getOrNull() }
    }
    val ms by produceState(0L) { while (true) withFrameMillis { value = it } }
    Box(Modifier.fillMaxWidth().aspectRatio(1f).melar().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)) {
        Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            drawIntoCanvas { c ->
                val dr = lottie
                if (d != null) drawSticker(c.nativeCanvas, d, stickerColor, (ms % 2000) / 2000f, size.width)
                else dr?.composition?.let { comp ->
                    val dur = comp.duration.coerceIn(1f, 3000f)
                    dr.setProgress((ms % dur.toLong().coerceAtLeast(1)) / dur); dr.setBounds(0, 0, size.width.toInt(), size.height.toInt()); dr.draw(c.nativeCanvas)
                }
            }
        }
        if (d != null) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp).clip(CircleShape).background(Color(stickerColor)))
    }
}

@Composable
private fun ColorPage() {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(stickerColor, it) } }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    fun apply() { stickerColor = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            PRESETS.forEach { c -> Box(Modifier.size(48.dp).melar().clip(CircleShape).background(Color(c)).clickable {
                stickerColor = c; val a = FloatArray(3); android.graphics.Color.colorToHSV(c, a); h = a[0]; s = a[1]; v = a[2]
            }) }
        }
        SvField(h, s, v, stickerColor, Modifier.fillMaxWidth().weight(1f), { a, b -> s = a; v = b; apply() }, {})
        HueBar(h, { h = it; apply() }, {})
    }
}

@Composable
private fun OwnPage(ed: EditorState) {
    var busy by remember { mutableStateOf(false) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ed.app.scope.launch {
                try {
                    val a = importUri(ed.app.ctx, uri)
                    if (a.kind != "image") Toasts.show("Pick a PNG, WebP or JPG image") else place(ed, a, .4)
                } catch (e: Throwable) { Toasts.show("Could not read that file") } finally { busy = false }
            }
        }
    }
    val animated = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ed.app.scope.launch {
                try { place(ed, importAnimatedSticker(ed.app.ctx, uri), .45) }
                catch (e: Throwable) { Diag.warn("impor stiker gagal", e); Toasts.show(e.message ?: "Could not read that animation") }
                finally { busy = false }
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Chip("PNG / WebP", { if (!busy) image.launch(arrayOf("image/png", "image/webp", "image/jpeg")) }, Modifier.fillMaxWidth(), icon = Sym.Image, height = 56.dp)
        Chip("GIF", { if (!busy) animated.launch(arrayOf("image/gif")) }, Modifier.fillMaxWidth(), icon = Sym.Animation, height = 56.dp)
        Chip("Lottie", { if (!busy) animated.launch(arrayOf("application/json", "application/zip", "application/octet-stream")) }, Modifier.fillMaxWidth(), icon = Sym.UploadFile, height = 56.dp)
        if (busy) Text("Preparing…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}
