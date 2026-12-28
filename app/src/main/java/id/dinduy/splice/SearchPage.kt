package id.dinduy.splice

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.*

/* =====================================================================================
 * SearchPage.kt — halaman cari yang tumbuh DARI sheet (Font, Add effect).
 * Pada p = 0 halaman ini identik dengan sheet (header, kisi, posisi gulir, tombol bilah bawah). Membuka = tepi atas sheet
 * naik lurus (sudut tetap kotak) sampai penuh, dan kapsul "Search" di baris Back melebar jadi bilah cari.
 * ===================================================================================== */

/** Tombol "Search" di bilah bawah. Didaftarkan oleh isi sheet; bilah menampilkannya hanya untuk sheet pemiliknya. */
internal class BarSearch(val owner: PanelSpec?, val onClick: (BarSearch) -> Unit) {
    var capsule: LayoutCoordinates? = null
    var back: LayoutCoordinates? = null
    var done: LayoutCoordinates? = null
}

@Composable
internal fun BarSearchSlot(ed: EditorState, open: (BarSearch) -> Unit) {
    val owner = remember { ed.panel }
    val cb by rememberUpdatedState(open)
    DisposableEffect(Unit) {
        val s = BarSearch(owner) { cb(it) }
        ed.barSearch.add(s)
        onDispose { ed.barSearch.remove(s) }
    }
}

internal class SearchItem(val key: String, val name: String, val tags: String = "")

internal class SearchReq(
    val title: String, val hint: String, val items: List<SearchItem>, val cellH: Dp, val gridTop: Dp,
    val sheet: Rect, val grid: Rect, val capsule: Rect, val back: Rect, val done: Rect?,
    val scroll: Int, val pv: Float,
    /** true = pilihan diterapkan setelah halaman menutup (sheet di bawahnya akan berganti) */
    val pickAfterClose: Boolean,
    val onPick: (String) -> Unit,
    val cell: @Composable (key: String, onClick: () -> Unit) -> Unit,
) {
    /** Opsional: isi sheet yang BEDA dari kisi hasil, morph ke / dari kisi. Selama tampil, kisi asli disembunyikan. */
    var intro: (@Composable (SearchMorph) -> Unit)? = null
}

/** Keadaan untuk [SearchReq.intro]; lambda dibaca di fase layout / gambar. [gridTop] = tepi atas viewport kisi (px, koordinat halaman). */
internal class SearchMorph(val p: () -> Float, val shown: List<String>, val scroll: Int, val gridTop: () -> Float, val origin: Offset)

internal fun LayoutCoordinates?.rootRect(): Rect? = this?.takeIf { it.isAttached }?.boundsInRoot()

/**
 * Kisi 2 kolom yang semua kartunya SELALU ada: saat disaring, kartu meluncur ke slot barunya dan yang tidak cocok
 * mengecil lalu hilang di tempat. Tidak ada kartu yang dibuat ulang, jadi tidak ada kedipan.
 */
@Composable
internal fun SlideGrid(keys: List<String>, shown: List<String>, cellH: Dp, modifier: Modifier = Modifier, cell: @Composable (Int, String) -> Unit) {
    val m = LocalMotion.current
    val rows = (shown.size + 1) / 2
    val tall by animateDpAsState((cellH + 8.dp) * rows.toFloat(), spring(1f, 500f), label = "grid-h")
    val vis = remember { keys.associateWith { Animatable(if (it in shown) 1f else 0f) } }
    val pos = remember { keys.associateWith { k -> val i = maxOf(shown.indexOf(k), 0); Animatable(Offset((i % 2).toFloat(), (i / 2).toFloat()), Offset.VectorConverter) } }
    LaunchedEffect(shown) {
        keys.forEach { k ->
            val at = shown.indexOf(k); val v = vis.getValue(k); val p = pos.getValue(k)
            if (at >= 0) {
                val to = Offset((at % 2).toFloat(), (at / 2).toFloat())
                launch {
                    if (v.value < .05f) p.snapTo(to) else launch { p.animateTo(to, if (m.reduced) tween(120) else spring(.84f, 360f)) }
                    v.animateTo(1f, spring(1f, 420f))
                }
            } else launch { v.animateTo(0f, tween(120)) }
        }
    }
    Layout({ keys.forEachIndexed { i, k -> key(k) { Box(propagateMinConstraints = true) { cell(i, k) } } } }, modifier.fillMaxWidth()) { ms, c ->
        val gap = 8.dp.roundToPx(); val w = (c.maxWidth - gap) / 2; val h = cellH.roundToPx()
        val ps = ms.map { it.measure(Constraints.fixed(w.coerceAtLeast(0), h)) }
        layout(c.maxWidth, tall.roundToPx().coerceAtLeast(0)) {
            ps.forEachIndexed { i, pl ->
                val k = keys[i]; val v = vis.getValue(k); val on = k in shown
                // kartu tersembunyi tidak ditempatkan sama sekali: tidak bisa tersentuh
                if (on || v.value > .01f) {
                    val o = pos.getValue(k).value
                    pl.placeWithLayer((o.x * (w + gap)).roundToInt(), (o.y * (h + gap)).roundToInt(), if (on) 1f else 0f) {
                        val a = v.value.coerceIn(0f, 1f); alpha = a; val s = .84f + .16f * a; scaleX = s; scaleY = s
                    }
                }
            }
        }
    }
}

/** Tempatkan di rect yang berubah tiap frame (dibaca di fase layout, tanpa recomposition). */
private fun Modifier.rect(r: () -> Rect): Modifier = layout { m, c ->
    val b = r(); val p = m.measure(Constraints.fixed(b.width.roundToInt().coerceAtLeast(0), b.height.roundToInt().coerceAtLeast(0)))
    layout(c.maxWidth, c.maxHeight) { p.place(b.left.roundToInt(), b.top.roundToInt()) }
}

private fun mixF(a: Float, b: Float, t: Float) = a + (b - a) * t

@Composable
internal fun SearchPageHost(ed: EditorState) {
    val req = ed.search ?: return
    key(req) { SearchPage(ed, req) }
}

@Composable
private fun SearchPage(ed: EditorState, req: SearchReq) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val d = LocalDensity.current
    val p = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }; val focus = LocalFocusManager.current
    var origin by remember { mutableStateOf<Offset?>(null) }
    var q by remember { mutableStateOf("") }
    var closing by remember { mutableStateOf(false) }
    val scroll = rememberScrollState(req.scroll)
    val ime = WindowInsets.ime; val nav = WindowInsets.navigationBars; val status = WindowInsets.statusBars
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun matches(s: String) = req.items.filter { s.isEmpty() || it.name.contains(s, true) || it.tags.contains(s, true) }.map { it.key }
    // yang sedang terlihat saat menutup: itulah yang dilipat kembali oleh intro
    var snap by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    fun close(picked: String? = null) {
        if (closing) return
        snap = matches(q.trim()) to scroll.value
        closing = true
        scope.launch {
            // keyboard ditutup LEBIH DULU, sama persis dengan menutupnya manual. Selama ia bergerak fokus dan teks tidak
            // disentuh: melepas fokus / mengganti teks di tengah animasi memutus sambungan input dan merusak gerak keyboard.
            if (ime.getBottom(d) > nav.getBottom(d)) {
                keyboard?.hide()
                kotlinx.coroutines.withTimeoutOrNull(700) { snapshotFlow { ime.getBottom(d) <= nav.getBottom(d) }.first { it } }
            }
            focus.clearFocus(); q = ""
            launch { scroll.animateScrollTo(req.scroll, tween(260)) }
            p.animateTo(0f, if (m.reduced) tween(120) else tween(340, 0, CubicBezierEasing(.2f, 0f, 0f, 1f)))
            ed.search = null
            if (picked != null) req.onPick(picked)
        }
    }
    BackHandler { close() }
    LaunchedEffect(origin != null) {
        if (origin == null) return@LaunchedEffect
        p.animateTo(1f, if (m.reduced) tween(140) else spring(.9f, 320f, .001f))
        if (!closing) runCatching { fr.requestFocus() }
    }
    // hanya saat kata kunci BERUBAH: gulir awal harus tetap sama dengan posisi di sheet
    val lastQ = remember { arrayOf("") }
    LaunchedEffect(q) { if (q != lastQ[0]) { lastQ[0] = q; if (!closing) scroll.animateScrollTo(0) } }
    val shown = remember(q) { matches(q.trim()) }
    val introOn by remember { derivedStateOf { p.value < .999f } }
    val keys = remember { req.items.map { it.key } }
    val headerOn by remember { derivedStateOf { p.value < .5f } }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val o = origin ?: return@BoxWithConstraints
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        fun px(x: Dp) = with(d) { x.toPx() }
        fun Rect.local() = translate(-o.x, -o.y)
        val sheet = req.sheet.local(); val grid = req.grid.local(); val cap = req.capsule.local(); val back = req.back.local(); val done = req.done?.local()
        fun t() = p.value.coerceIn(0f, 1f)
        fun inset() = maxOf(ime.getBottom(d), nav.getBottom(d)).toFloat()
        // baris bawah SELALU duduk di atas keyboard (tidak dikalikan progres): naik-turunnya persis mengikuti keyboard
        fun rowTop() = cap.top - (inset() - nav.getBottom(d))
        fun top() = mixF(sheet.top, 0f, t())
        // kanvas di atas sheet meredup; sentuhan tidak tembus ke editor
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = t() }.background(Color.Black.copy(.32f)).clickable(remember { MutableInteractionSource() }, null) {})
        // bidang halaman = bidang sheet yang tepi atasnya naik lurus; sudut selalu kotak
        Box(Modifier.rect { Rect(0f, top(), w, h) }.background(cs.surface).clickable(remember { MutableInteractionSource() }, null) {})
        // kisi: viewport yang sama dengan di sheet, hanya memanjang
        Box(Modifier.rect {
            Rect(0f, mixF(grid.top, status.getTop(d) + px(64.dp), t()), w, rowTop() - px(12.dp))
        }.clipToBounds()) {
            Column(Modifier.fillMaxSize().graphicsLayer { alpha = if (req.intro != null && p.value < .999f) 0f else 1f }.verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = req.gridTop, bottom = 16.dp)) {
                SlideGrid(keys, shown, req.cellH) { _, k -> // font: pilih lalu tetap di sini (ditutup manual lewat Back). Efek: menutup, lalu sheet berganti ke editornya.
                    req.cell(k) { if (req.pickAfterClose) close(k) else req.onPick(k) } }
            }
            androidx.compose.animation.AnimatedVisibility(
                shown.isEmpty(), Modifier.align(Alignment.Center),
                enter = androidx.compose.animation.fadeIn(tween(200, 100)) + androidx.compose.animation.scaleIn(spring(.7f, 400f), .85f),
                exit = androidx.compose.animation.fadeOut(tween(90)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Ic(Sym.SearchOff, tint = cs.onSurfaceVariant, size = 40.dp)
                    Text("No results", Modifier.padding(top = 10.dp), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700))
                }
            }
        }
        val intro = req.intro
        if (intro != null && introOn) {
            fun gridTop() = mixF(grid.top, status.getTop(d) + px(64.dp), t())
            Box(Modifier.fillMaxSize().drawWithContent { clipRect(0f, gridTop(), size.width, rowTop() - px(12.dp)) { this@drawWithContent.drawContent() } }) {
                intro(SearchMorph({ t() }, snap?.first ?: shown, snap?.second ?: req.scroll, { gridTop() }, o))
            }
        }
        // seekbar + play milik sheet, memudar sambil ikut naik
        if (headerOn) Box(Modifier.fillMaxWidth().graphicsLayer { translationY = top(); alpha = 1f - sstep(0f, .35f, t()) }) {
            CompositionLocalProvider(LocalSheetPv provides { req.pv }) { SheetHeader(ed, req.title, noTitle = true) {} }
        }
        // judul: benda yang sama, pindah dari tempatnya di sheet ke atas halaman
        Text(req.title, Modifier.fillMaxWidth().graphicsLayer {
            val cp = req.pv.coerceIn(0f, 1f); val ex = (-req.pv).coerceIn(0f, 1f)
            val from = sheet.top + (SheetDims.TOP_PAD + SheetDims.SEEK_H + SheetDims.EXT_HEAD * ex + SheetDims.PLAY_H + SheetDims.TITLE_H * (1f - cp) / 2f).dp.toPx()
            val to = status.getTop(d) + 32.dp.toPx()
            translationY = mixF(from, to, t()) - size.height / 2f
            alpha = mixF(1f - sstep(0f, .45f, cp), 1f, sstep(0f, .5f, t()))
        }, color = cs.onSurface, fontSize = 20.sp, fontWeight = FontWeight(750), letterSpacing = (-.2).sp, maxLines = 1, textAlign = TextAlign.Center)
        // bilah bawah
        Box(Modifier.rect { Rect(0f, rowTop() - px(12.dp), w, h) }.background(cs.surface))
        if (done != null) Box(Modifier.rect { Rect(done.left, rowTop(), done.right, rowTop() + done.height) }.graphicsLayer { alpha = 1f - sstep(0f, .4f, t()) }
            .clip(RoundedCornerShape(24.dp)).background(cs.onSurface), Alignment.Center) {
            Text("Selesai", color = cs.surface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1)
        }
        Box(Modifier.rect { Rect(back.left, rowTop(), back.right, rowTop() + back.height) }.clip(RoundedCornerShape(24.dp))
            .drawBehind { if (done != null) drawRect(cs.surfaceContainerHighest.copy(alpha = 1f - t())) }
            .clickable { ed.hap.click(); close() }, Alignment.Center) {
            if (done != null) Text("Batal", Modifier.graphicsLayer { alpha = 1f - sstep(0f, .4f, t()) }, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(600), maxLines = 1, softWrap = false)
            Row(Modifier.graphicsLayer { alpha = if (done != null) sstep(.3f, .8f, t()) else 1f }, verticalAlignment = Alignment.CenterVertically) {
                Ic(Sym.ArrowBack, size = 20.dp); Spacer(Modifier.width(8.dp)); Text("Back", color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
        }
        // kapsul Search -> bilah cari (wadah yang sama, ikon tetap di tepi kirinya)
        Box(Modifier.rect {
            val k = p.value
            Rect(mixF(cap.left, back.right + px(8.dp), k), rowTop(), mixF(cap.right, w - px(12.dp), k.coerceAtMost(1f)), rowTop() + cap.height)
        }.drawBehind { drawRoundRect(lerp(cs.primaryContainer, cs.surfaceContainerHigh, t()), cornerRadius = CornerRadius(size.height / 2f)) }) {
            Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Ic(Sym.Search, tint = cs.onSurface, size = 22.dp)
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text("Search", Modifier.graphicsLayer { alpha = 1f - sstep(0f, .35f, t()) }, color = cs.onPrimaryContainer, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                    Box(Modifier.graphicsLayer { alpha = sstep(.35f, .8f, t()) }) {
                        if (q.isEmpty()) Text(req.hint, color = cs.onSurfaceVariant, fontSize = 16.sp, maxLines = 1, softWrap = false)
                        BasicTextField(
                            q, { q = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                            textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 16.sp), cursorBrush = SolidColor(cs.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        )
                    }
                }
                if (q.isNotEmpty()) IBtn(Sym.Close, { q = "" }, size = 40.dp)
            }
        }
    }
}
