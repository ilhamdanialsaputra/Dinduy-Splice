package id.dinduy.splice

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.CircularProgressIndicator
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
private var stickerBusy by mutableStateOf<String?>(null)
private val PRESETS = listOf(0xFFFF3B30, 0xFFFF9500, 0xFFFFC928, 0xFF34A853, 0xFF1A73E8, 0xFFAF52DE, 0xFFFFFFFF).map { it.toInt() }
private val thumbs = android.util.LruCache<String, ImageBitmap>(120)

/** Satu gambar diam per emoji: kisi tidak lagi memutar puluhan Lottie sekaligus. */
private fun notoThumb(ctx: android.content.Context, code: String): ImageBitmap = thumbs.get(code) ?: run {
    val d = LottieDrawable().apply { setComposition(notoComp(ctx, code)) }
    val b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
    d.setProgress(0f); d.setBounds(0, 0, 160, 160); d.draw(android.graphics.Canvas(b))
    b.asImageBitmap().also { thumbs.put(code, it) }
}

@Composable
private fun rememberThumb(code: String): ImageBitmap? {
    val ctx = LocalContext.current
    val pic by produceState<ImageBitmap?>(thumbs.get(code), code) {
        if (value == null) value = withContext(Dispatchers.Default) { runCatching { notoThumb(ctx, code) }.getOrNull() }
    }
    return pic
}

private fun stickerSpec(layer: Int, onClose: () -> Unit = {}, content: @Composable () -> Unit) =
    PanelSpec(.46f, onClose = onClose, fromDock = layer == 1, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = layer > 1, content = content)
        .also { it.layer = layer; it.fast = true }

fun openStickers(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(stickerSpec(1, { ed.commit() }) { StickerHub(ed) })
}

private fun place(ed: EditorState, a: Asset, scale: Double) {
    ed.closePanel()
    ed.addClip(cMedia(a, r3(ed.tc)).copy(name = a.name, base = Base(s = scale)), "overlay")
    ed.checkMissing()   // buang tanda "hilang" lama untuk berkas ini
}

private fun add(ed: EditorState, id: String, name: String) {
    if (stickerBusy != null) return
    ed.hap.tick(); stickerBusy = id
    ed.app.scope.launch {
        try { place(ed, makeSticker(ed.app.ctx, id, name, stickerColor), .4) }
        catch (e: Throwable) { Diag.warn("stiker gagal", e); Toasts.show("Could not create that sticker") }
        finally { stickerBusy = null }
    }
}

/** Kerangka halaman: judul, lalu satu wadah besar yang membelah keluar dari kartu yang diketuk. */
@Composable
private fun StickerPage(title: String, sub: String, origin: TrOrigin?, trailing: @Composable () -> Unit = {}, body: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val r = with(LocalDensity.current) { 28.dp.toPx() }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().trNav().padding(horizontal = 12.dp)) {
                Row(Modifier.trLag(0, true).fillMaxWidth().height(44.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight(800), maxLines = 1)
                    Text(sub, Modifier.weight(1f).padding(start = 10.dp), color = cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    trailing()
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)
                    .trSplit(origin, cs.surfaceContainer, { r }).clip(RoundedCornerShape(28.dp))) { body() }
            }
        }
    }
}

@Composable
private fun StickerSearch(ed: EditorState, all: List<Pair<String, String>>, sheet: () -> LayoutCoordinates?) {
    val pv = LocalSheetPv.current
    BarSearchSlot(ed) { bar ->
        val s = sheet().rootRect(); val cap = bar.capsule.rootRect(); val back = bar.back.rootRect()
        if (s != null && cap != null && back != null) ed.search = SearchReq(
            "Sticker", "Search stickers", all.map { SearchItem(it.first, it.second) }, 120.dp, 8.dp,
            s, s, cap, back, bar.done.rootRect(), 0, pv(), true, { k -> add(ed, k, all.first { it.first == k }.second) },
        ) { k, onClick -> Tile(k, false, onClick) }
    }
}

@Composable
private fun StickerHub(ed: EditorState) {
    val ctx = LocalContext.current
    val noto = remember { notoList(ctx) }
    val all = remember { STICKER_DRAWN.map { it.id to it.name } + noto }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val cs = MaterialTheme.colorScheme
    val clock = rememberClock()
    val face = noto.firstOrNull()?.let { rememberThumb(it.first) }
    StickerSearch(ed, all) { panel[0] }
    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        Spacer(Modifier.height(10.dp))
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().trNav().padding(start = 16.dp, end = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Stickers", Modifier.padding(horizontal = 4.dp).height(36.dp), color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight(800))
                TrHubCard(ed, "Emoji", "${noto.size} animated", false, Modifier.weight(1.2f).fillMaxWidth(),
                    { o -> ed.openChild(stickerSpec(2) { EmojiPage(ed, noto, o) }) }) { art ->
                    Canvas(art) {
                        val side = size.minDimension
                        val y = kotlin.math.sin(clock() * 2.4f) * side * .05f
                        face?.let { drawImage(it, dstOffset = IntOffset(((size.width - side) / 2).toInt(), ((size.height - side) / 2 + y).toInt()), dstSize = IntSize(side.toInt(), side.toInt())) }
                    }
                }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TrHubCard(ed, "Callouts", "Pick any color", false, Modifier.weight(1f).fillMaxHeight(),
                        { o -> ed.openChild(stickerSpec(2) { CalloutPage(ed, o) }) }) { art ->
                        Canvas(art) {
                            val side = size.minDimension
                            drawIntoCanvas { c ->
                                c.nativeCanvas.save(); c.nativeCanvas.translate((size.width - side) / 2, (size.height - side) / 2)
                                drawSticker(c.nativeCanvas, STICKER_DRAWN[1], stickerColor, (clock() % 2f) / 2f, side); c.nativeCanvas.restore()
                            }
                        }
                    }
                    TrHubCard(ed, "Your own", "Image, GIF, Lottie", false, Modifier.weight(1f).fillMaxHeight(),
                        { o -> ed.openChild(stickerSpec(2) { StickerPage("Your own", "", o) { OwnCards(ed) } }) }) { art ->
                        Box(art, Alignment.Center) { Ic(Sym.UploadFile, tint = cs.primary, size = 34.dp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmojiPage(ed: EditorState, noto: List<Pair<String, String>>, origin: TrOrigin) {
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    StickerSearch(ed, noto) { panel[0] }
    Box(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        StickerPage("Emoji", "Noto by Google, CC BY 4.0", origin) {
            LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(noto, key = { it.first }) { Tile(it.first, false) { add(ed, it.first, it.second) } }
            }
        }
    }
}

@Composable
private fun CalloutPage(ed: EditorState, origin: TrOrigin) {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val cs = MaterialTheme.colorScheme
    val radius = with(LocalDensity.current) { 18.dp.toPx() }
    StickerPage("Callouts", "", origin, {
        Row(Modifier.height(40.dp).onGloballyPositioned { at[0] = it }.melar().clip(CircleShape).background(cs.surfaceContainerHigh)
            .clickable {
                val rect = at[0].rootRect() ?: return@clickable
                val from = TrOrigin(rect, cs.surfaceContainerHigh, radius)
                ed.hap.tick(); ed.openChild(stickerSpec(3) { StickerPage("Color", "", from) { ColorBody() } })
            }.padding(start = 8.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(Color(stickerColor)))
            Text("Color", Modifier.padding(start = 8.dp), color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight(700))
        }
    }) {
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(STICKER_DRAWN, key = { it.id }) { Tile(it.id, true) { add(ed, it.id, it.name) } }
        }
    }
}

@Composable
private fun Tile(id: String, live: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val d = remember(id) { STICKER_DRAWN.firstOrNull { it.id == id } }
    val pic = if (d == null) rememberThumb(id) else null
    val clock = if (live) rememberClock() else null
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .86f)
    val busy = stickerBusy == id
    val corner by animateDpAsState(if (busy) 48.dp else 20.dp, spring(.5f, 500f), label = "stk-r")
    Box(Modifier.fillMaxWidth().aspectRatio(1f).jellyScale(jelly).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
        .background(cs.surfaceContainerHigh).clickable(src, null, onClick = onClick), Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(10.dp).graphicsLayer { alpha = if (busy) .25f else 1f }) {
            if (d != null) drawIntoCanvas { drawSticker(it.nativeCanvas, d, stickerColor, clock?.let { c -> (c() % 2f) / 2f } ?: .5f, size.width) }
            else pic?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }
        }
        if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
    }
}

@Composable
private fun ColorBody() {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(stickerColor, it) } }
    var h by remember { mutableFloatStateOf(hsv[0]) }
    var s by remember { mutableFloatStateOf(hsv[1]) }
    var v by remember { mutableFloatStateOf(hsv[2]) }
    fun apply() { stickerColor = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            PRESETS.forEach { c -> Box(Modifier.size(36.dp).melar().clip(RoundedCornerShape(if (c == stickerColor) 11.dp else 18.dp)).background(Color(c)).clickable {
                stickerColor = c; val a = FloatArray(3); android.graphics.Color.colorToHSV(c, a); h = a[0]; s = a[1]; v = a[2]
            }) }
        }
        SvField(h, s, v, stickerColor, Modifier.fillMaxWidth().weight(1f), { a, b -> s = a; v = b; apply() }, {})
        HueBar(h, { h = it; apply() }, {})
    }
}

@Composable
private fun OwnCards(ed: EditorState) {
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
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        @Composable fun ColumnScope.card(title: String, sub: String, icon: ImageVector, go: () -> Unit) = Row(
            Modifier.weight(1f).fillMaxWidth().melar().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHighest)
                .clickable(enabled = !busy, onClick = go).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ic(icon, tint = cs.primary, size = 28.dp)
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight(800))
                Text(if (busy) "Preparing…" else sub, color = cs.onSurfaceVariant, fontSize = 12.sp)
            }
        }
        card("Image", "PNG, WebP or JPG", Sym.Image) { image.launch(arrayOf("image/png", "image/webp", "image/jpeg")) }
        card("GIF", "Animated picture", Sym.Animation) { animated.launch(arrayOf("image/gif")) }
        card("Lottie", "JSON or .lottie file", Sym.UploadFile) { animated.launch(arrayOf("application/json", "application/zip", "application/octet-stream")) }
    }
}
