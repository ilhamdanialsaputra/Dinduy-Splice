package id.dinduy.splice

import androidx.compose.ui.draw.clipToBounds
import kotlin.math.min
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

/* =====================================================================================
 * TransitionSearch.kt — halaman cari transisi (semua kategori sekaligus), tumbuh dari tombol Search di sheet.
 * Bidang halaman naik dari tepi atas sheet, tombol bulatnya memanjang jadi bilah cari di atas. Hasilnya kisi malas:
 * hanya kartu yang terlihat yang dirender, dan saat disaring kartunya meluncur ke tempat barunya.
 * ===================================================================================== */

internal class TrSearchItem(val type: String, val name: String, val cat: String)

internal class TrSearchReq(
    val id: String, val sheet: Rect, val button: Rect, val grid: Rect, val index: Int, val offset: Int, val items: List<TrSearchItem>, val pics: TrPics, val onPick: (String) -> Unit,
)

@Composable
internal fun TransSearchHost(ed: EditorState) {
    val req = ed.trSearch ?: return
    if (ed.panel == null || ed.clipOf(req.id) == null) { LaunchedEffect(Unit) { ed.trSearch = null }; return }
    key(req) { TransSearch(ed, req) }
}

/** Tempatkan di rect yang berubah tiap frame (dibaca di fase layout, tanpa recomposition). */
private fun Modifier.trPlace(r: () -> Rect): Modifier = layout { m, c ->
    val b = r(); val p = m.measure(Constraints.fixed(b.width.roundToInt().coerceAtLeast(0), b.height.roundToInt().coerceAtLeast(0)))
    layout(c.maxWidth, c.maxHeight) { p.place(b.left.roundToInt(), b.top.roundToInt()) }
}

private fun trMix(a: Float, b: Float, t: Float) = a + (b - a) * t

@Composable
private fun TransSearch(ed: EditorState, req: TrSearchReq) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val d = LocalDensity.current
    val p = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }; val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var origin by remember { mutableStateOf<Offset?>(null) }
    var q by remember { mutableStateOf("") }
    var closing by remember { mutableStateOf(false) }
    val grid = rememberLazyGridState(req.index, req.offset)
    var gone by remember { mutableStateOf(false) }
    val hint by remember { derivedStateOf { p.value < .2f } }
    val dragged by grid.interactionSource.collectIsDraggedAsState()
    val ime = WindowInsets.ime; val nav = WindowInsets.navigationBars; val status = WindowInsets.statusBars
    fun close(picked: String? = null) {
        if (closing) return
        closing = true
        gone = picked != null
        // diterapkan lebih dulu: kartunya terlihat morph jadi bulat, dan sheet di bawah sudah berada di kategorinya
        if (picked != null) req.onPick(picked)
        scope.launch {
            if (picked != null) delay(160)
            // keyboard ditutup lebih dulu (pola yang sama dengan SearchPage), baru halamannya turun
            if (ime.getBottom(d) > nav.getBottom(d)) {
                keyboard?.hide()
                withTimeoutOrNull(700) { snapshotFlow { ime.getBottom(d) <= nav.getBottom(d) }.first { it } }
            }
            focus.clearFocus()
            if (picked == null) { q = ""; launch { grid.animateScrollToItem(req.index, req.offset) } }
            p.animateTo(0f, if (m.reduced) tween(120) else tween(360, 0, CubicBezierEasing(.2f, 0f, 0f, 1f)))
            ed.trSearch = null
        }
    }
    BackHandler { close() }
    LaunchedEffect(origin != null) {
        if (origin == null) return@LaunchedEffect
        p.animateTo(1f, if (m.reduced) tween(140) else spring(.86f, 420f, .001f))
        if (!closing) runCatching { fr.requestFocus() }
    }
    LaunchedEffect(dragged) { if (dragged) keyboard?.hide() }
    val lastQ = remember { arrayOf("") }
    LaunchedEffect(q) { if (q != lastQ[0]) { lastQ[0] = q; if (!closing) grid.scrollToItem(0) } }
    val shown = remember(q) {
        val s = q.trim()
        if (s.isEmpty()) req.items else req.items.filter { it.name.contains(s, true) || it.type.contains(s, true) || it.cat.contains(s, true) }
    }
    val cur = ed.clipOf(req.id)?.trans?.type ?: "none"
    var pin by remember { mutableStateOf<String?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.graphicsLayer { alpha = if (gone) sstep(0f, .45f, p.value) else 1f }) {
        val o = origin ?: return@BoxWithConstraints
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        fun px(x: Dp) = with(d) { x.toPx() }
        val sheet = req.sheet.translate(-o.x, -o.y); val button = req.button.translate(-o.x, -o.y)
        val from = req.grid.translate(-o.x, -o.y)
        fun t() = p.value.coerceIn(0f, 1f)
        fun barTop() = status.getTop(d) + px(8.dp)
        // editor di belakang meredup; sentuhan tidak tembus
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = t() }.background(Color.Black.copy(.32f)).clickable(remember { MutableInteractionSource() }, null) {})
        // bidang halaman = bidang sheet yang tepi atasnya naik lurus (seperti pemilih font / cari efek)
        Box(Modifier.trPlace { Rect(0f, trMix(sheet.top, 0f, t()), w, h) }.graphicsLayer { alpha = sstep(0f, .08f, t()) }
            .background(cs.surface).clickable(remember { MutableInteractionSource() }, null) {})
        // hasil: viewport kisi yang sama dengan di sheet, hanya memanjang
        Box(Modifier.trPlace {
            Rect(0f, trMix(from.top, barTop() + px(68.dp), t()), w, trMix(from.bottom, h - maxOf(ime.getBottom(d), nav.getBottom(d)), t()))
        }.clipToBounds()) {
            LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.fillMaxSize(), state = grid,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(shown, key = { _, it -> it.type }) { _, item ->
                    TrCard(item.type, item.name, item.type == cur, req.pics, Modifier.animateItem(),
                        { ed.hap.confirm(); focus.clearFocus(); pin = item.type }, hint) { ed.hap.tick(); close(item.type) }
                }
            }
            if (shown.isEmpty()) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Ic(Sym.SearchOff, tint = cs.onSurfaceVariant, size = 40.dp)
                Text("No results", Modifier.padding(top = 10.dp), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700))
            }
        }
        // Back
        Box(Modifier.trPlace { Rect(px(8.dp), barTop() + px(4.dp), px(56.dp), barTop() + px(52.dp)) }
            .graphicsLayer { val a = sstep(.35f, .9f, t()); alpha = a; val k = .7f + .3f * a; scaleX = k; scaleY = k }) {
            IBtn(Sym.ArrowBack, { ed.hap.click(); close() }, size = 48.dp)
        }
        // tombol Search -> bilah cari (wadah yang sama)
        Box(Modifier.trPlace {
            val k = p.value.coerceAtLeast(0f); val x = k.coerceAtMost(1f)
            val l = trMix(button.left, px(60.dp), x); val tp = trMix(button.top, barTop(), k)
            Rect(l, tp, trMix(button.right, w - px(12.dp), x), tp + trMix(button.height, px(56.dp), x))
        }.drawBehind {
            val full = size.height / 2f
            val a = CornerRadius(trMix(22.dp.toPx(), full, t())); val b = CornerRadius(trMix(6.dp.toPx(), full, t()))
            drawPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, a, b, b, a)) }, cs.surfaceContainerHigh)
        }) {
            Row(Modifier.fillMaxSize().padding(start = 11.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Ic(Sym.Search, Modifier.graphicsLayer { translationX = 7.dp.toPx() * t() }, tint = cs.onSurface, size = 22.dp)
                Box(Modifier.weight(1f).padding(start = 15.dp).graphicsLayer { alpha = sstep(.4f, .9f, t()) }) {
                    if (q.isEmpty()) Text("Search transitions", color = cs.onSurfaceVariant, fontSize = 16.sp, maxLines = 1, softWrap = false)
                    BasicTextField(
                        q, { q = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                        textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 16.sp), cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    )
                }
                if (q.isNotEmpty()) IBtn(Sym.Close, { q = "" }, size = 40.dp)
            }
        }
    }
    pin?.let { TrPinSheet(it, req.pics) { pin = null } }
}
