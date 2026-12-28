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
private const val EPX = 128
private const val ECOLS = 6
private class Emoji(val bmp: ImageBitmap, val frames: Int, val period: Float)
private val strips = object : android.util.LruCache<String, Emoji>(32 * 1024 * 1024) { override fun sizeOf(key: String, value: Emoji) = value.bmp.width * value.bmp.height * 4 }
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val stripQueue = Dispatchers.Default.limitedParallelism(1)   // satu per satu: gulir tetap mulus

private fun renderEmoji(ctx: android.content.Context, code: String, n: Int): Emoji {
    val comp = notoComp(ctx, code); val d = lottieOf(comp)
    val sheet = Bitmap.createBitmap(EPX * minOf(n, ECOLS), EPX * ((n + ECOLS - 1) / ECOLS), Bitmap.Config.ARGB_8888)
    val one = Bitmap.createBitmap(EPX, EPX, Bitmap.Config.ARGB_8888)
    val cv = android.graphics.Canvas(sheet); val oc = android.graphics.Canvas(one)
    d.setBounds(0, 0, EPX, EPX)
    for (i in 0 until n) {
        one.eraseColor(0); d.setProgress(if (n == 1) .5f else i / n.toFloat()); d.draw(oc)
        cv.drawBitmap(one, (i % ECOLS) * EPX.toFloat(), (i / ECOLS) * EPX.toFloat(), null)
    }
    one.recycle(); sheet.prepareToDraw()
    return Emoji(sheet.asImageBitmap(), n, comp.duration.coerceIn(500f, 3000f) / 1000f)
}

/** Gambar diam dulu (cepat), strip animasinya menyusul. */
@Composable
private fun rememberEmoji(code: String): Emoji? {
    val ctx = LocalContext.current
    val e by produceState<Emoji?>(strips.get(code), code) {
        if (value == null) {
            value = withContext(Dispatchers.Default) { runCatching { renderEmoji(ctx, code, 1) }.getOrNull() }
            withContext(stripQueue) { runCatching { renderEmoji(ctx, code, 24) }.getOrNull() }?.let { strips.put(code, it); value = it }
        }
    }
    return e
}

/** Nomor bingkai berubah ~8-12x per detik, jadi kanvasnya hanya digambar ulang saat itu. */
@Composable
private fun EmojiFrame(e: Emoji, clock: () -> Float, modifier: Modifier) {
    val i by remember(e) { derivedStateOf { ((clock() / e.period % 1f) * e.frames).toInt().coerceIn(0, e.frames - 1) } }
    Canvas(modifier) {
        val side = size.minDimension.toInt()
        drawImage(e.bmp, IntOffset((i % ECOLS) * EPX, (i / ECOLS) * EPX), IntSize(EPX, EPX),
            IntOffset((size.width.toInt() - side) / 2, (size.height.toInt() - side) / 2), IntSize(side, side))
    }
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
private fun StickerHub(ed: EditorState) {
    val ctx = LocalContext.current
    val noto = remember { notoList(ctx) }
    val cs = MaterialTheme.colorScheme
    val clock = rememberClock()
    val face = noto.firstOrNull()?.let { rememberEmoji(it.first) }
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().trNav().padding(start = 16.dp, end = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Stickers", Modifier.padding(horizontal = 4.dp).height(36.dp), color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight(800))
                TrHubCard(ed, "Emoji", "${noto.size} animated", false, Modifier.weight(1.2f).fillMaxWidth(),
                    { o -> ed.openChild(stickerSpec(2) { EmojiPage(ed, noto, o) }) }) { art ->
                    face?.let { EmojiFrame(it, clock, art) }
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
    val clock = rememberClock()
    StickerPage("Emoji", "Noto by Google, CC BY 4.0", origin) {
        LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(noto, key = { it.first }) { Tile(it.first, clock) { add(ed, it.first, it.second) } }
        }
    }
}

@Composable
private fun CalloutPage(ed: EditorState, origin: TrOrigin) {
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val cs = MaterialTheme.colorScheme
    val radius = with(LocalDensity.current) { 18.dp.toPx() }
    val clock = rememberClock()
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
            items(STICKER_DRAWN, key = { it.id }) { Tile(it.id, clock) { add(ed, it.id, it.name) } }
        }
    }
}

@Composable
private fun Tile(id: String, clock: () -> Float, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val d = remember(id) { STICKER_DRAWN.firstOrNull { it.id == id } }
    val emoji = if (d == null) rememberEmoji(id) else null
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .86f)
    val busy = stickerBusy == id
    val corner by animateDpAsState(if (busy) 48.dp else 20.dp, spring(.5f, 500f), label = "stk-r")
    Box(Modifier.fillMaxWidth().aspectRatio(1f).jellyScale(jelly).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
        .background(cs.surfaceContainerHigh).clickable(src, null, onClick = onClick), Alignment.Center) {
        val art = Modifier.fillMaxSize().padding(10.dp).graphicsLayer { alpha = if (busy) .25f else 1f }
        if (d != null) Canvas(art) { drawIntoCanvas { drawSticker(it.nativeCanvas, d, stickerColor, (clock() % 2f) / 2f, size.width) } }
        else emoji?.let { EmojiFrame(it, clock, art) }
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
