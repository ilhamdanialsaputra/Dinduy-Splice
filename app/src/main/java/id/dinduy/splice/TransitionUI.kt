@file:OptIn(ExperimentalFoundationApi::class)

package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlin.math.*

/* =====================================================================================
 * TransitionUI.kt — sheet "Transition": SATU tempat untuk None, transisi bawaan, dan pustaka.
 *   atas  : Search, None, tab kategori (bisa digeser)
 *   tengah: kisi 2 kolom per kategori; geser ke samping = pindah kategori
 *   bawah : durasi (slider tebal) + Adjust (hanya bila transisinya punya pengaturan)
 * Pengaturan ada di TransitionAdjust.kt, halaman cari di TransitionSearch.kt.
 * ===================================================================================== */

/** Keadaan sheet yang harus bertahan saat halaman induk dibuat ulang (kembali dari Adjust). */
internal class TrSheet(val maxD: Double, current: String) {
    val cats: List<String>
    private val types: List<List<String>>
    init {
        val all = FxAssets.transitions
        val pairs = TR_CATEGORIES.map { it to trTypesIn(all, it) }.filter { it.second.isNotEmpty() }
        cats = pairs.map { it.first }; types = pairs.map { it.second }
    }
    /** kategori yang sedang dibuka */
    var page = pageOf(current).coerceAtLeast(0)
    /** dinaikkan untuk memutar ulang pratinjau video */
    var restart by mutableIntStateOf(0)
    /** dipilih lewat Search: sheet meluncur ke kategorinya */
    var reveal by mutableStateOf<String?>(null)
    private val grids = HashMap<Int, LazyGridState>()
    private val first = current

    fun typesAt(p: Int): List<String> = types[p]
    fun allTypes(): List<String> = types.flatten().distinct()
    fun pageOf(type: String): Int = trCategoryOfType(type)?.let { cats.indexOf(it) } ?: -1
    /** posisi gulir per kategori; saat pertama dibuka, transisi yang dipakai sudah terlihat */
    fun grid(p: Int): LazyGridState = grids.getOrPut(p) {
        val i = types[p].indexOf(first).coerceAtLeast(0)
        LazyGridState(i - i % 2)
    }
}

fun openTransition(ed: EditorState, id: String) {
    val f = ed.project.find(id) ?: return; val prev = ed.project.rowsAt(f.path).getOrNull(f.ti)?.clips?.getOrNull(f.ci - 1) ?: return
    if (ed.playing) ed.pause(); val t0 = ed.t
    val maxD = (max(.3, min(2.0, min(prev.dur, f.c.dur))) * 100).roundToInt() / 100.0
    if (f.c.trans == null) ed.modify(id) { it.copy(trans = Trans("slide", min(.8, maxD))) }
    val st = TrSheet(maxD, ed.clipOf(id)?.trans?.type ?: "none")
    ed.openPanel(
        PanelSpec(.46f, onClose = {
            ed.trSearch = null
            ed.clipOf(id)?.let { if (it.trans?.type == "none") ed.modify(id) { c -> c.copy(trans = null) } }; ed.commit(); ed.seekTo(t0)
        }, fromDock = false, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { TransitionPanel(ed, id, st) }.also { it.layer = 1 },
    )
}

/** Pasang transisi [type] ("none" = tanpa). Memilih yang sedang dipakai tidak menyentuh apa pun (parameternya tetap). */
internal fun trPick(ed: EditorState, id: String, st: TrSheet, type: String) {
    val c = ed.clipOf(id) ?: return
    if ((c.trans?.type ?: "none") == type) return
    if (type == "none") ed.modify(id) { it.copy(trans = null) }
    else ed.modify(id) { it.copy(trans = Trans(type, it.trans?.dur ?: min(.8, st.maxD))) }
    ed.commit()
}

/** Ulangi potongan di sekitar transisi selama sheet transisi terbuka (hanya halaman yang sedang dituju). */
@Composable
internal fun TransPreview(ed: EditorState, id: String, restart: Int) {
    val page = LocalPage.current
    val active = (page == null || page.isB) && ed.trSearch == null
    val fresh = remember { booleanArrayOf(true) }
    LaunchedEffect(restart, active) {
        if (!active) return@LaunchedEffect
        // seek video + decode di tengah transisi halaman membuat geserannya patah: tunggu dulu
        if (fresh[0]) { delay(420); fresh[0] = false }
        var ph = 0.0; var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }; ph += (now - last) / 1e9; last = now
            val cl = ed.clipOf(id) ?: break; val d = cl.trans?.dur ?: .6
            val s0 = max(0.0, cl.start - d / 2 - .6); val s1 = cl.start + d / 2 + .6; val len = s1 - s0 + .4
            ed.seekC(min(s1, s0 + ph % len))
        }
    }
}

/* ================= transisi halaman (pola yang sama dengan sheet Motion) ================= */

/** Kartu asal sebuah halaman cucu: kotaknya (koordinat root), warna, dan sudutnya. */
internal class TrOrigin(val rect: Rect, val color: Color, val radius: Float)

/** Keterbukaan transisi (0 = halaman dangkal, 1 = halaman dalam), sama nilainya di kedua halaman. */
private fun trOpen(page: PageRole, deeper: Boolean) = if (page.isB == deeper) page.ch.p() else 1f - page.ch.p()

/** Badan halaman. Induk <-> anak: geser penuh. Anak <-> cucu: halaman dangkal surut, kartu halaman dalam membelah. */
@Composable
internal fun Modifier.trNav(): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    return graphicsLayer {
        val q = trOpen(page, deeper)
        if (peak <= 2) translationX = (size.width + 24.dp.toPx()) * (if (deeper) 1f - q else -q)
        else if (!deeper) { alpha = 1f - sstep(0f, .35f, q); val k = 1f - .06f * q.coerceIn(0f, 1f); scaleX = k; scaleY = k }
    }
}

/** Saat geser induk <-> anak, baris bawah sedikit tertinggal. */
@Composable
internal fun Modifier.trLag(row: Int): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    return graphicsLayer {
        if (peak <= 2) { val q = trOpen(page, deeper); translationX = (if (deeper) 1f - q else q) * 28.dp.toPx() * row.coerceAtMost(3) }
    }
}

/** Kartu yang membelah keluar dari kartu yang diketuk: posisi, ukuran, sudut, dan warna bersambung; isinya menyusul. */
@Composable
internal fun Modifier.trSplit(origin: TrOrigin?, color: Color, radius: () -> Float, delay: Float = 0f): Modifier {
    val page = LocalPage.current
    val deeper = LocalPageDeeper.current
    val peak = LocalPagePeak.current
    val at = remember { arrayOf(Offset.Zero) }
    fun progress(): Float =
        if (origin == null || page == null || !deeper || peak < 3) 1f else ((trOpen(page, true) - delay) / (1f - delay)).coerceAtLeast(0f)
    return onGloballyPositioned { at[0] = it.positionInRootSafe() }
        .drawBehind {
            val k = progress()
            val own = Rect(Offset.Zero, size)
            val box = if (origin == null) own else androidx.compose.ui.geometry.lerp(origin.rect.translate(-at[0].x, -at[0].y), own, k)
            val c = k.coerceIn(0f, 1f)
            val from = origin?.radius ?: radius()
            val r = (from + (radius() - from) * c).coerceAtLeast(0f)
            val col = if (origin == null) color else lerp(origin.color, color, sstep(0f, .7f, c))
            drawRoundRect(col.copy(alpha = col.alpha * (if (origin == null) 1f else sstep(0f, .08f, c))), box.topLeft, box.size, CornerRadius(r))
        }
        .graphicsLayer {
            val k = progress().coerceIn(0f, 1f)
            alpha = sstep(.55f, .95f, k); translationY = (1f - k) * 14.dp.toPx()
        }
}

private fun LayoutCoordinates.positionInRootSafe(): Offset = if (isAttached) localToRoot(Offset.Zero) else Offset.Zero

/* ================= kenyal ================= */

/**
 * Skala kenyal: mengecil saat ditekan, memantul saat dilepas. Dibaca dari interaksi, jadi ketukan kilat (tekan + lepas
 * datang bersamaan, umum di dalam daftar yang bisa digulir) tetap terlihat mengecil lalu memantul.
 */
@Composable
internal fun rememberJelly(src: MutableInteractionSource, down: Float = .9f): () -> Float {
    val s = remember { Animatable(1f) }
    val still = LocalMotion.current.reduced
    LaunchedEffect(src) {
        src.interactions.filterIsInstance<PressInteraction>().collectLatest { i ->
            when (i) {
                is PressInteraction.Press -> s.animateTo(down, spring(.7f, 900f))
                is PressInteraction.Release -> {
                    if (s.value > down + .02f) s.animateTo(down, tween(70))
                    s.animateTo(1f, spring(if (still) 1f else .34f, 480f))
                }
                is PressInteraction.Cancel -> s.animateTo(1f, spring(.7f, 500f))
            }
        }
    }
    return remember { { s.value } }
}

internal fun Modifier.jellyScale(k: () -> Float): Modifier = graphicsLayer { val v = k(); scaleX = v; scaleY = v }

/* ================= induk ================= */

/** Header ringkas (play + seekbar satu baris) supaya ruang kisinya lega. Komponennya sama dengan sheet lain, hanya selalu padat. */
@Composable
internal fun TrHeader(ed: EditorState, title: String) {
    CompositionLocalProvider(LocalSheetPv provides { 1f }) { SheetHeader(ed, title) {} }
}

@Composable
internal fun TransitionPanel(ed: EditorState, id: String, st: TrSheet) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cur = c.trans?.type ?: "none"
    TransPreview(ed, id, st.restart)
    val pager = rememberPagerState(initialPage = st.page) { st.cats.size }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { st.page = it; ed.hap.tick() } }
    LaunchedEffect(st.reveal) {
        val t = st.reveal ?: return@LaunchedEffect
        // sudah ada di kategori yang terbuka (mis. Popular): tidak perlu pindah
        val p = if (t in st.typesAt(pager.currentPage)) pager.currentPage else st.pageOf(t)
        if (p >= 0) {
            val i = st.typesAt(p).indexOf(t)
            pager.scrollToPage(p)
            if (i >= 0) st.grid(p).scrollToItem(i - i % 2)
        }
        st.reveal = null
    }
    val pics = rememberTrPics()
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val find = remember { arrayOfNulls<LayoutCoordinates>(1) }

    fun choose(type: String) { ed.hap.click(); trPick(ed, id, st, type); st.restart++ }
    fun search() {
        val sheet = panel[0].rootRect() ?: return; val button = find[0].rootRect() ?: return
        ed.hap.tick()
        val items = st.allTypes().map { TrSearchItem(it, transName(it), trCategoryOfType(it)?.let(::trShortName) ?: "") }
        ed.trSearch = TrSearchReq(id, sheet, button, items, pics) { choose(it); st.reveal = it }
    }

    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        TrHeader(ed, "Transition")
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().trNav()) {
                Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TrRoundBtn(Sym.Search, "Search transitions", false, Modifier.onGloballyPositioned { find[0] = it }) { search() }
                    Spacer(Modifier.width(6.dp))
                    TrRoundBtn(Sym.Block, "None", cur == "none", Modifier) { choose("none") }
                    Spacer(Modifier.width(8.dp))
                    TrTabs(st.cats.map(::trShortName), st.cats, pager, Modifier.weight(1f))
                }
                HorizontalPager(
                    pager, Modifier.weight(1f).fillMaxWidth(), key = { st.cats[it] },
                    flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = spring(.9f, 480f)),
                ) { p ->
                    val types = st.typesAt(p)
                    LazyVerticalGrid(
                        GridCells.Fixed(2), Modifier.fillMaxSize(), state = st.grid(p),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(types, key = { it }) { type -> TrCard(type, transName(type), cur == type, pics, Modifier) { choose(type) } }
                    }
                }
                TrDurationBar(ed, id, st)
            }
        }
    }
}

/** Tombol ikon di baris tab (Search, None): terpilih = membulat penuh + warna utama. */
@Composable
private fun TrRoundBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .86f)
    val r by animateDpAsState(if (on) 22.dp else 15.dp, spring(.5f, 420f), label = "trb-r")
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(180), label = "trb-bg")
    Box(
        modifier.size(44.dp).jellyScale(jelly).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg)
            .clickable(src, null, onClick = onClick).semantics { contentDescription = desc; selected = on },
        Alignment.Center,
    ) { Ic(icon, tint = if (on) cs.onPrimary else cs.onSurface, size = 22.dp) }
}

/* ================= tab kategori ================= */

/**
 * Tab yang bisa digeser. Indikatornya mengikuti jari di pager: tepi depan melesat lebih dulu, tepi belakang menyusul,
 * jadi pilnya meregang lalu mengumpul, sudutnya ikut berubah di tengah jalan.
 */
@Composable
private fun TrTabs(names: List<String>, keys: List<String>, pager: PagerState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val hap = LocalHaptics.current
    val sc = rememberScrollState()
    val n = names.size
    val lefts = remember { mutableStateListOf<Float>().apply { repeat(n) { add(0f) } } }
    val rights = remember { mutableStateListOf<Float>().apply { repeat(n) { add(0f) } } }
    var view by remember { mutableIntStateOf(0) }
    var tap by remember { mutableIntStateOf(-1) }
    val jump = remember { Animatable(1f) }
    val from = remember { FloatArray(2) }
    val clock = rememberClock()
    fun pos() = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (n - 1).toFloat())
    fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
    fun fast(q: Float) = if (q < 1f) 1f - (1f - q) * (1f - q) else q
    fun slow(q: Float) = if (q < 1f) q * q else q
    /** tepi kiri, tepi kanan, seberapa "di tengah jalan" (0..1) */
    fun edges(): Triple<Float, Float, Float> {
        val t = tap
        if (t >= 0) {
            val q = jump.value.coerceAtLeast(0f); val fwd = lefts[t] >= from[0]
            val l = mix(from[0], lefts[t], if (fwd) slow(q) else fast(q))
            val r = mix(from[1], rights[t], if (fwd) fast(q) else slow(q))
            return Triple(l, r, q.coerceIn(0f, 1f))
        }
        val p = pos(); val i = floor(p).toInt().coerceIn(0, n - 1); val j = min(i + 1, n - 1); val f = p - i
        return Triple(mix(lefts[i], lefts[j], slow(f)), mix(rights[i], rights[j], fast(f)), f)
    }
    fun go(i: Int) {
        if (i == pager.currentPage && tap < 0) return
        hap.click()
        scope.launch {
            val e = edges(); from[0] = e.first; from[1] = e.second
            jump.snapTo(0f); tap = i
            try {
                val a = launch { jump.animateTo(1f, spring(.78f, 420f)) }
                pager.animateScrollToPage(i, animationSpec = spring(.92f, 420f))
                a.join()
            } finally { if (tap == i) tap = -1 }
        }
    }
    val sel = if (tap >= 0) tap else pager.currentPage
    val target = if (tap >= 0) tap else pager.targetPage
    LaunchedEffect(target, rights[target], view) {
        if (view > 0 && rights[target] > 0f) sc.animateScrollTo(((lefts[target] + rights[target]) / 2f - view / 2f).roundToInt().coerceAtLeast(0), spring(.9f, 380f))
    }
    val pill = cs.secondaryContainer
    Box(modifier.fillMaxHeight().onSizeChanged { view = it.width }.horizontalScroll(sc), Alignment.CenterStart) {
        Row(
            Modifier.drawBehind {
                val (l, r, f) = edges()
                if (r - l > 1f) {
                    val mid = sin(PI.toFloat() * f.coerceIn(0f, 1f))
                    val h = 40.dp.toPx() - 6.dp.toPx() * mid
                    val rad = h / 2f - (h / 2f - 11.dp.toPx()) * mid
                    drawRoundRect(pill, Offset(l, (size.height - h) / 2f), Size(r - l, h), CornerRadius(rad))
                }
            }.padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            names.forEachIndexed { i, name ->
                val on = i == sel
                val fg by animateColorAsState(if (on) cs.onSecondaryContainer else cs.onSurfaceVariant, tween(160), label = "tab-fg")
                val src = remember { MutableInteractionSource() }
                val jelly = rememberJelly(src, .9f)
                Row(
                    Modifier.onGloballyPositioned {
                        val x = it.positionInParent().x; val r = x + it.size.width
                        if (lefts[i] != x) lefts[i] = x
                        if (rights[i] != r) rights[i] = r
                    }.height(40.dp).jellyScale(jelly).clip(CircleShape).clickable(src, null) { go(i) }
                        .semantics { selected = on }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrShapeIcon(keys[i], fg, clock, { (1f - abs((if (tap >= 0) tap.toFloat() else pos()) - i)).coerceIn(0f, 1f) })
                    Text(name, Modifier.padding(start = 7.dp), color = fg, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** Bentuk expressive per kategori: jari-jari sebagai fungsi sudut (0..1). */
private fun trRadius(cat: String): (Float) -> Float = when (cat) {
    "Popular" -> { a -> .8f + .2f * cos(5f * a) }
    "Wipe" -> { a -> .8f / (abs(cos(a)).pow(4) + abs(sin(a)).pow(4)).pow(.25f) }
    "Slide & push" -> { a -> .68f / sqrt((.68f * cos(a)).pow(2) + sin(a).pow(2)) }
    "Zoom" -> { a -> .9f + .1f * cos(9f * a) }
    "3D & spin" -> { a -> .9f + .075f * cos(6f * a) }
    "Glitch" -> { a -> .66f + .34f * abs(cos(2f * a)).pow(3) }
    "Light" -> { a -> .85f + .15f * cos(12f * a) }
    "Dissolve" -> { a -> .8f + .2f * cos(4f * a) }
    "Nature" -> { a -> .72f + .28f * abs(cos(3f * a)).pow(.6f) }
    "Shapes" -> { a -> .84f + .16f * cos(3f * a) }
    else -> { a -> .86f + .14f * cos(8f * a) }
}

private val TR_SPIN = listOf("Popular", "Wipe", "Slide & push", "Zoom", "3D & spin", "Glitch", "Light", "Dissolve", "Nature", "Shapes", "More")

/** Ikon tab: diam = berputar pelan; terpilih = membesar, berputar, dan morph ke bentuk tetangganya lalu kembali. */
@Composable
private fun TrShapeIcon(cat: String, color: Color, clock: () -> Float, amount: () -> Float) {
    val own = remember(cat) { trRadius(cat) }
    val next = remember(cat) { trRadius(TR_SPIN[(TR_SPIN.indexOf(cat) + 3) % TR_SPIN.size]) }
    val path = remember { Path() }
    Canvas(Modifier.size(16.dp)) {
        val t = clock(); val s = amount()
        val m = s * (.5f - .5f * cos(t * 2.6f))
        val turn = t * .35f + s * 1.6f
        val r = size.minDimension / 2f * (.92f + .16f * s)
        path.reset()
        for (i in 0 until 64) {
            val a = (i * 2.0 * PI / 64).toFloat()
            val k = (own(a) + (next(a) - own(a)) * m) * r
            val x = center.x + cos(a + turn) * k; val y = center.y + sin(a + turn) * k
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, color)
    }
}

/* ================= kartu ================= */

/** Dua foto contoh yang sama dengan yang dipakai merender thumbnail pustaka. */
internal class TrPics(val from: ImageBitmap, val to: ImageBitmap)

@Composable
internal fun rememberTrPics(): TrPics {
    val a = ImageBitmap.imageResource(R.drawable.fx_model); val b = ImageBitmap.imageResource(R.drawable.fx_beach)
    return remember(a, b) { TrPics(a, b) }
}

/**
 * Satu transisi. Ditekan mengecil lalu memantul (juga bila sudah terpilih). Terpilih = bingkainya morph jadi bulat dan
 * namanya menebal; tidak ada garis tepi, cincin, centang, atau lapisan warna.
 */
@Composable
internal fun TrCard(type: String, name: String, on: Boolean, pics: TrPics, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .9f)
    val round = animateFloatAsState(if (on) 1f else 0f, spring(.5f, 380f), label = "trc-r")
    val weight by animateIntAsState(if (on) 850 else 550, tween(160), label = "trc-w")
    val ink by animateColorAsState(if (on) cs.onSurface else cs.onSurfaceVariant, tween(160), label = "trc-ink")
    Column(
        modifier.fillMaxWidth().jellyScale(jelly).clickable(src, null, onClick = onClick).semantics { selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.42f).graphicsLayer {
                val rest = 16.dp.toPx(); val full = size.minDimension / 2f
                shape = RoundedCornerShape((rest + (full - rest) * round.value).coerceIn(0f, full)); clip = true
            }.background(cs.surfaceContainerHigh),
        ) {
            if (type.startsWith(GL_TR)) TransitionThumbImage(type.removePrefix(GL_TR), Modifier.fillMaxSize())
            else TrLivePreview(type, pics, Modifier.fillMaxSize())
        }
        Text(name, Modifier.fillMaxWidth().padding(top = 5.dp, start = 6.dp, end = 6.dp), color = ink, fontSize = 12.sp, fontWeight = FontWeight(weight),
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** Pratinjau hidup transisi bawaan, memakai rumus yang sama persis dengan render video ([trFx]). */
@Composable
private fun TrLivePreview(type: String, pics: TrPics, modifier: Modifier) {
    val clock = rememberClock()
    val still = LocalMotion.current.reduced
    val clip = remember { Path() }
    Canvas(modifier) {
        val period = 1.7f; val t = clock()
        val turn = (t / period).toInt(); val ph = t - turn * period
        val p = if (still) .5f else ((ph - .3f) / 1f).coerceIn(0f, 1f)
        // bergantian A -> B lalu B -> A, jadi putarannya tidak pernah meloncat
        val a = if (still || turn % 2 == 0) pics.from else pics.to
        val b = if (a === pics.from) pics.to else pics.from
        drawRect(Color.Black)
        when {
            p <= 0f -> trLayer(a, null, clip)
            p >= 1f -> trLayer(b, null, clip)
            else -> {
                trLayer(a, trFx(type, p.toDouble(), "out", size.width.toDouble()), clip)
                trLayer(b, trFx(type, p.toDouble(), "in", size.width.toDouble()), clip)
            }
        }
    }
}

/** Satu lapisan: geser, putar, skala, lalu potong (urutan yang sama dengan kompositor). */
private fun DrawScope.trLayer(img: ImageBitmap, fx: Fx?, path: Path) {
    val w = size.width; val h = size.height
    val scaleTo = max(w / img.width, h / img.height)
    val sw = (w / scaleTo).roundToInt().coerceIn(1, img.width); val sh = (h / scaleTo).roundToInt().coerceIn(1, img.height)
    fun DrawScope.photo() = drawImage(img, IntOffset((img.width - sw) / 2, (img.height - sh) / 2), IntSize(sw, sh), IntOffset.Zero, IntSize(w.roundToInt(), h.roundToInt()))
    if (fx == null) { photo(); return }
    withTransform({
        translate(fx.dx.toFloat(), fx.dy.toFloat())
        rotate(fx.dr.toFloat(), center)
        scale(fx.sm.toFloat(), fx.sm.toFloat(), center)
    }) {
        when (val k = fx.clip) {
            null -> clipRect { photo() }
            is Circ -> {
                val r = (k.pct / 100 * sqrt((w * w + h * h) / 2.0)).toFloat()
                if (r > .5f) { path.reset(); path.addOval(Rect(center, r)); clipRect { clipPath(path) { photo() } } }
            }
            is Inset -> {
                val l = (k.left / 100 * w).toFloat(); val t = (k.top / 100 * h).toFloat()
                val r = w - (k.right / 100 * w).toFloat(); val b = h - (k.bottom / 100 * h).toFloat()
                if (r - l > .5f && b - t > .5f) {
                    val cr = CornerRadius(min((r - l) / 2f, (k.roundPct / 100 * w).toFloat()), min((b - t) / 2f, (k.roundPct / 100 * h).toFloat()))
                    path.reset(); path.addRoundRect(RoundRect(Rect(l, t, r, b), cr))
                    clipPath(path) { photo() }
                }
            }
        }
    }
}

/* ================= durasi + Adjust ================= */

@Composable
private fun TrDurationBar(ed: EditorState, id: String, st: TrSheet) {
    val cs = MaterialTheme.colorScheme
    val tr = ed.clipOf(id)?.trans
    val cur = tr?.type ?: "none"
    // bawaan tidak punya pengaturan; transisi pustaka punya easing (dan sering parameter lain)
    val adjust = cur.startsWith(GL_TR)
    val k by animateFloatAsState(if (adjust) 1f else 0f, spring(.72f, 420f), label = "adj-k")
    val def = min(.8, st.maxD)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp).height(60.dp).trLag(1), verticalAlignment = Alignment.CenterVertically) {
        TrDurationSlider(
            value = tr?.dur ?: def, min = .1, max = max(.25, st.maxD), step = .05, def = def, enabled = cur != "none",
            onChange = { v -> if (ed.clipOf(id)?.trans != null) ed.modify(id) { it.copy(trans = it.trans!!.copy(dur = v)) } },
            onEnd = { st.restart++; ed.commit() },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        if (adjust || k > .01f) Box(Modifier.shrinkW { k }) {
            val src = remember { MutableInteractionSource() }
            val jelly = rememberJelly(src, .9f)
            Row(
                Modifier.padding(start = 8.dp).height(60.dp).jellyScale(jelly)
                    .graphicsLayer { alpha = k.coerceIn(0f, 1f) }.clip(RoundedCornerShape(22.dp)).background(cs.primaryContainer)
                    .clickable(src, null, enabled = adjust) { ed.hap.tick(); openTrAdjust(ed, id, st) }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ic(Sym.Tune, tint = cs.onPrimaryContainer, size = 22.dp)
                Text("Adjust", Modifier.padding(start = 8.dp), color = cs.onPrimaryContainer, fontSize = 16.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * Slider durasi tebal (Material 3 Expressive): trek terisi + gagang batang + trek sisa. Angkanya ada di dalam bagian terisi
 * dan pindah ke seberang gagang bila bagian itu terlalu sempit. Geser relatif; ketuk dua kali = bawaan.
 */
@Composable
private fun TrDurationSlider(
    value: Double, min: Double, max: Double, step: Double, def: Double, enabled: Boolean,
    onChange: (Double) -> Unit, onEnd: () -> Unit, modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val d = androidx.compose.ui.platform.LocalDensity.current
    val vNow by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange); val end by rememberUpdatedState(onEnd)
    var down by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<Float?>(null) }
    val range = (max - min).coerceAtLeast(1e-9)
    val target = local ?: ((value - min) / range).toFloat().coerceIn(0f, 1f)
    val fr = animateFloatAsState(target, if (local != null) spring(1f, 2400f) else spring(.78f, 480f), label = "dur-f")
    val grow = animateFloatAsState(if (down) 1f else 0f, spring(.55f, 600f), label = "dur-g")
    val lastTap = remember { LongArray(1) }
    var width by remember { mutableIntStateOf(0) }
    var labelW by remember { mutableIntStateOf(0) }
    val pad = with(d) { 10.dp.toPx() }
    fun handleX(w: Float) = pad + fr.value.coerceIn(0f, 1f) * (w - 2 * pad)
    val inside by remember(width, labelW) { derivedStateOf { handleX(width.toFloat()) - with(d) { 8.dp.toPx() } >= labelW + with(d) { 28.dp.toPx() } } }
    val shift by animateFloatAsState(if (inside) 0f else 1f, spring(.78f, 500f), label = "dur-l")
    val ink by animateColorAsState(if (inside) cs.onPrimary else cs.onSurface, tween(140), label = "dur-ink")
    val dim by animateFloatAsState(if (enabled) 1f else .38f, tween(160), label = "dur-a")
    Box(
        modifier.graphicsLayer { alpha = dim }.onSizeChanged { width = it.width }
            .semantics { contentDescription = "Duration" }
            .pointerInput(min, max, step, def, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    val usable = (size.width - 2 * pad).coerceAtLeast(1f)
                    val f0 = ((vNow - min) / range).toFloat().coerceIn(0f, 1f)
                    var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = (f0 * 30).toInt()
                    down = true
                    fun push(x: Float) {
                        val f = (f0 + (x - first.position.x) / usable).coerceIn(0f, 1f)
                        var v = min + f * range
                        if (step > 0) v = (v / step).roundToInt() * step
                        v = (Math.round(v * 1e6) / 1e6).coerceIn(min, max)
                        val tk = (f * 30).toInt(); if (tk != lastTick) { lastTick = tk; hap.tick() }
                        local = f
                        if (v != lastV) { lastV = v; change(v) }
                    }
                    while (true) {
                        val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == first.id } ?: break
                        if (!ch.pressed) {
                            if (!claimed && !cancelled) {
                                val now = ch.uptimeMillis
                                if (now - lastTap[0] < 320L) { hap.click(); change(def); end(); lastTap[0] = 0L } else lastTap[0] = now
                            }
                            break
                        }
                        val dx = ch.position.x - first.position.x; val dy = ch.position.y - first.position.y
                        if (!claimed && !cancelled) {
                            if (abs(dx) > slop * .5f && abs(dx) >= abs(dy) * .8f) claimed = true
                            else if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) cancelled = true
                        }
                        if (cancelled) break
                        if (claimed) { push(ch.position.x); ch.consume() }
                    }
                    local = null; down = false
                    if (claimed && !cancelled) end()
                }
            },
        Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val x = handleX(size.width)
            val hw = 5.dp.toPx() - 2.dp.toPx() * grow.value
            val gap = 6.dp.toPx()
            val out = 22.dp.toPx(); val inner = 6.dp.toPx()
            val top = 4.dp.toPx(); val h = size.height - 2 * top
            val path = Path()
            fun part(l: Float, r: Float, rl: Float, rr: Float, col: Color) {
                if (r - l < 2f) return
                val a = min(rl, (r - l) / 2f); val b = min(rr, (r - l) / 2f)
                path.reset()
                path.addRoundRect(RoundRect(l, top, r, top + h, CornerRadius(a), CornerRadius(b), CornerRadius(b), CornerRadius(a)))
                drawPath(path, col)
            }
            part(0f, x - hw / 2 - gap, out, inner, cs.primary)
            part(x + hw / 2 + gap, size.width, inner, out, cs.surfaceContainerHighest)
            drawRoundRect(cs.primary, Offset(x - hw / 2, 0f), Size(hw, size.height), CornerRadius(hw / 2))
            if (size.width - x > 28.dp.toPx()) drawCircle(cs.onSurfaceVariant, 2.5.dp.toPx(), Offset(size.width - 14.dp.toPx(), size.height / 2))
        }
        Row(
            Modifier.graphicsLayer {
                val inX = 16.dp.toPx(); val outX = handleX(width.toFloat()) + 18.dp.toPx()
                translationX = inX + (outX - inX) * shift
            }.onSizeChanged { labelW = it.width },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Ic(Sym.Timer, tint = ink, size = 22.dp)
            Text(
                String.format(java.util.Locale.US, "%.2fs", value), Modifier.padding(start = 8.dp), color = ink,
                style = TextStyle(fontFamily = UiFont, fontSize = 20.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false,
            )
        }
    }
}
