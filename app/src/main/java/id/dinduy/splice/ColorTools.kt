package id.dinduy.splice

import android.graphics.Bitmap
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlin.math.*

/* =====================================================================================
 * ColorTools.kt — bentuk morphing, nilai yang bisa diketik, dan pipet warna di atas preview.
 * ===================================================================================== */

/* ---------------- bentuk Material 3 Expressive yang saling morph ---------------- */

private const val BLOB_N = 96

/** tiap bentuk = jari-jari per sudut (dinormalkan), jadi dua bentuk apa pun bisa di-morph dengan interpolasi */
private val BLOBS: List<FloatArray> by lazy {
    fun wave(lobes: Int, amp: Float): (Float) -> Float = { a -> 1f + amp * cos(lobes * a) }
    val squircle: (Float) -> Float = { a -> (abs(cos(a)).pow(4f) + abs(sin(a)).pow(4f)).pow(-.25f) }
    val pill: (Float) -> Float = { a -> 1f / sqrt((cos(a) / 1.15f).pow(2) + (sin(a) / .84f).pow(2)) }
    listOf(wave(1, 0f), wave(9, .075f), squircle, wave(4, .17f), wave(8, .1f), pill, wave(5, .08f), wave(12, .065f), wave(6, .13f), wave(3, .11f)).map { f ->
        val r = FloatArray(BLOB_N) { f(it * 2f * PI.toFloat() / BLOB_N) }
        val top = r.maxOrNull() ?: 1f
        FloatArray(BLOB_N) { r[it] / top }
    }
}

internal fun blobPath(c: Offset, radius: Float, from: Int, to: Int, t: Float, rot: Float): Path {
    val a = BLOBS[from % BLOBS.size]; val b = BLOBS[to % BLOBS.size]; val p = Path()
    for (i in 0 until BLOB_N) {
        val ang = i * 2f * PI.toFloat() / BLOB_N + rot
        val r = radius * (a[i] + (b[i] - a[i]) * t)
        val x = c.x + r * cos(ang); val y = c.y + r * sin(ang)
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close(); return p
}

/** Penampil warna: tiap warna berganti, bentuknya morph ke bentuk berikutnya sambil berputar. */
@Composable
internal fun MorphSwatch(col: Int, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val latest by rememberUpdatedState(col)
    var step by remember { mutableIntStateOf(1) }
    val t = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        // conflate: selama digeser, morph berantai dengan tempo nyaman, tidak gemetar tiap frame
        snapshotFlow { latest }.drop(1).conflate().collect {
            if (!m.reduced) { t.snapTo(0f); step++; t.animateTo(1f, spring(.55f, 260f)) }
        }
    }
    val shown by animateColorAsState(Color(col or (0xFF shl 24)), tween(140), label = "swatch-c")
    Canvas(modifier) {
        val k = t.value
        val path = blobPath(center, size.minDimension / 2f * (.92f + .08f * k.coerceIn(0f, 1f)), step - 1, step, k, (step - 1 + k) * .7f)
        drawPath(path, shown)
        drawPath(path, cs.onSurface.copy(alpha = .18f), style = Stroke(1.dp.toPx()))
    }
}

/* ---------------- nilai yang bisa diketik ---------------- */

/**
 * Tampil persis seperti teks biasa; diketuk = bisa diketik (isinya terpilih semua). [onType] dipanggil tiap ketikan,
 * [onDone] saat selesai (tombol Done atau fokus pindah).
 */
@Composable
internal fun TypedValue(
    value: String, width: Dp, style: TextStyle, prefix: String = "", suffix: String = "", number: Boolean = false,
    clean: (String) -> String, onType: (String) -> Unit, onDone: (String) -> Unit, onFocus: (Boolean) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme; val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(TextFieldValue(value)) }
    var typed by remember { mutableStateOf(false) }
    // nilai berubah dari luar (palet, pipet, dial): isi kolom ikut
    LaunchedEffect(value) { if (draft.text != value) { draft = TextFieldValue(value, TextRange(value.length)); typed = false } }
    // pilih semua SESUDAH ketukan selesai menaruh kursor, jadi ketikan pertama langsung mengganti nilai lama
    LaunchedEffect(focused) { if (focused) { delay(60); draft = draft.copy(selection = TextRange(0, draft.text.length)) } }
    val line by animateFloatAsState(if (focused) 1f else 0f, spring(.7f, 500f), label = "typed-line")
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (prefix.isNotEmpty()) Text(prefix, style = style, color = cs.onSurface)
        BasicTextField(
            if (focused) draft else TextFieldValue(value),
            { n ->
                val text = clean(n.text)
                val changed = text != draft.text
                draft = TextFieldValue(text, TextRange(min(n.selection.end, text.length)))
                if (changed) { typed = true; onType(text) }
            },
            Modifier.width(width).onFocusChanged {
                if (it.isFocused && !focused) { draft = TextFieldValue(value, TextRange(0, value.length)); typed = false }
                if (!it.isFocused && focused && typed) { typed = false; onDone(draft.text) }
                focused = it.isFocused; onFocus(it.isFocused)
            }.drawBehind {
                // garis tipis hanya saat mengetik; selebihnya tidak ada hiasan apa pun
                if (line > .01f) drawLine(cs.primary, Offset(size.width / 2 * (1 - line), size.height + 1.dp.toPx()), Offset(size.width / 2 * (1 + line), size.height + 1.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            },
            textStyle = style.copy(color = cs.onSurface), singleLine = true, cursorBrush = SolidColor(cs.primary),
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Ascii, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        )
        if (suffix.isNotEmpty()) Text(suffix, style = style, color = cs.onSurface)
    }
}

/* ---------------- pipet warna ---------------- */

internal class Eyedrop(val initial: Int, val onPick: (Int) -> Unit)

/** Lapisan di atas preview: geser jari, lup memperbesar piksel di bawahnya, lepas = warna diambil. */
@Composable
internal fun EyedropOverlay(ed: EditorState, req: Eyedrop, tv: TextureView?) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    if (tv == null) { LaunchedEffect(req) { Toasts.show("Color picker needs the GPU preview"); ed.eyedrop = null }; return }
    // potret diambil saat jari menyentuh (bukan saat pipet dibuka): waktu itu kanvas sudah selesai membesar
    val buf = remember(req) { arrayOfNulls<Bitmap>(1) }
    var shot by remember(req) { mutableStateOf<ImageBitmap?>(null) }
    BackHandler { ed.eyedrop = null }
    var at by remember(req) { mutableStateOf<Offset?>(null) }
    var col by remember(req) { mutableIntStateOf(req.initial or (0xFF shl 24)) }
    val intro = remember(req) { Animatable(0f) }
    LaunchedEffect(req) { if (ed.playing) ed.pause(); intro.animateTo(1f, spring(.55f, 380f)) }
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize().pointerInput(req) {
            awaitEachGesture {
                val d = awaitFirstDown()
                if (!tv.isAvailable || tv.width <= 0 || tv.height <= 0) return@awaitEachGesture
                val bmp = buf[0]?.takeIf { it.width == tv.width && it.height == tv.height } ?: Bitmap.createBitmap(tv.width, tv.height, Bitmap.Config.ARGB_8888)
                if (runCatching { tv.getBitmap(bmp) }.isFailure) return@awaitEachGesture
                buf[0] = bmp; shot = bmp.asImageBitmap()
                fun sample(p: Offset) {
                    val x = p.x.toInt().coerceIn(0, bmp.width - 1); val y = p.y.toInt().coerceIn(0, bmp.height - 1)
                    val c = bmp.getPixel(x, y)
                    // di luar kanvas (transparan) warna terakhir dipertahankan
                    if ((c ushr 24) > 8) { val n = c or (0xFF shl 24); if (n != col) col = n }
                    at = Offset(x.toFloat(), y.toFloat())
                }
                d.consume(); sample(d.position); hap.tick()
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!e.pressed) { e.consume(); hap.confirm(); req.onPick(col); ed.eyedrop = null; break }
                    sample(e.position); e.consume()
                }
            }
        }) {
            val k = intro.value
            val image = shot; val p = at
            // lup baru muncul begitu jari menyentuh
            if (image == null || p == null) return@Canvas
            val r = 50.dp.toPx() * k.coerceAtLeast(0f)
            if (r < 4f) return@Canvas
            // lup di atas jari; pindah ke bawah bila mentok tepi atas
            val up = p.y - r * 2 - 20.dp.toPx() >= 0f
            val c = Offset(p.x.coerceIn(r + 8.dp.toPx(), max(r + 8.dp.toPx(), size.width - r - 8.dp.toPx())), if (up) p.y - r - 34.dp.toPx() else p.y + r + 34.dp.toPx())
            drawCircle(Color.Black.copy(alpha = .25f), r + 5.dp.toPx(), c + Offset(0f, 3.dp.toPx()))
            val src = 13
            val sx = (p.x.toInt() - src / 2).coerceIn(0, max(0, image.width - src)); val sy = (p.y.toInt() - src / 2).coerceIn(0, max(0, image.height - src))
            val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
            clipPath(disc) {
                drawRect(cs.surface)
                drawImage(image, IntOffset(sx, sy), IntSize(min(src, image.width), min(src, image.height)),
                    IntOffset((c.x - r).roundToInt(), (c.y - r).roundToInt()), IntSize((2 * r).roundToInt(), (2 * r).roundToInt()), filterQuality = FilterQuality.None)
            }
            val cell = 2 * r / src
            drawRect(Color.Black.copy(alpha = .55f), c - Offset(cell / 2 + 1, cell / 2 + 1), Size(cell + 2, cell + 2), style = Stroke(3.dp.toPx()))
            drawRect(Color.White, c - Offset(cell / 2, cell / 2), Size(cell, cell), style = Stroke(1.5.dp.toPx()))
            drawCircle(Color(col), r, c, style = Stroke(11.dp.toPx()))
            drawCircle(Color.White, r + 5.5.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            drawCircle(Color.Black.copy(alpha = .3f), r - 5.5.dp.toPx(), c, style = Stroke(1.dp.toPx()))
            drawCircle(Color.Black.copy(alpha = .5f), 7.dp.toPx(), p, style = Stroke(3.5.dp.toPx()))
            drawCircle(Color.White, 7.dp.toPx(), p, style = Stroke(1.5.dp.toPx()))
        }
        // petunjuk + batal
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp + navBottom()).graphicsLayer { val k = intro.value; scaleX = k; scaleY = k }
            .height(44.dp).clip(RoundedCornerShape(22.dp)).background(cs.inverseSurface).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            MorphSwatch(col, Modifier.size(26.dp))
            Text("#" + String.format(java.util.Locale.US, "%06X", col and 0xFFFFFF), Modifier.padding(start = 8.dp, end = 10.dp), color = cs.inverseOnSurface, fontSize = 14.sp, fontWeight = FontWeight(800))
            Box(Modifier.size(36.dp).clip(CircleShape).clickable { ed.hap.click(); ed.eyedrop = null }, Alignment.Center) { Ic(Sym.Close, tint = cs.inverseOnSurface, size = 20.dp) }
        }
    }
}
