package id.dinduy.splice

import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.core.animateTo
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.Adjust
import androidx.compose.material.icons.rounded.ChangeHistory
import androidx.compose.material.icons.rounded.Hexagon
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Square
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.SwipeRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Abc
import androidx.compose.material.icons.rounded.ShortText
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.foundation.layout.Column
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt


/* =====================================================================================
 * Rail.kt — rel properti untuk SEMUA sheet (inspektur, efek, crop, mask/key/warp, objek, adjust).
 * Pola "panggung + deretan alat" (lihat PropRail). Kontrol mini seragam di bagian bawah file.
 * ===================================================================================== */

/**
 * [track] (opsional): warna gradien untuk trek slider (mis. Temperature biru -> amber, Tint hijau -> magenta).
 * null = trek tonal biasa. Gradien dipetakan ke seluruh rentang nilai, jadi warna di bawah gagang = warna nilai itu.
 */
internal class RailSlider(
    val value: () -> Double, val min: Double, val max: Double, val step: Double, val def: Double?,
    val onChange: (Double) -> Unit, val onEnd: () -> Unit, val text: () -> String,
    val track: List<Color>? = null,
)

/**
 * Satu tombol rel. Salah satu: [slider] (penggaris) atau [control] (kontrol mini di dalam panggung, di dalam Row).
 * [curveSeg] / [onCurve]: bila curveSeg() >= 0, tombol kurva muncul di panggung ini.
 */
internal class RailItem(
    val key: String, val label: String, val icon: ImageVector, val mark: Boolean = false,
    val slider: RailSlider? = null,
    val curveSeg: (() -> Int)? = null, val onCurve: ((Int) -> Unit)? = null,
    val control: (@Composable RowScope.() -> Unit)? = null,
)

/**
 * Tinggi sheet = JUMLAH komponen yang benar-benar dipakai tata letak (bukan tebakan). Tiap angka dipakai langsung oleh komponennya
 * (SheetHeader, ToolDial, panggung slider, SheetBar), jadi mengubah satu komponen otomatis mengubah tinggi sheet.
 * Belum termasuk bilah navigasi sistem (ditambahkan SheetBar / EditorScreen).
 */
internal object SheetDims {
    const val TOP_PAD = 5f      // napas atas (seekbar + play sengaja naik ke atas, tetap ada celah)
    const val SEEK_H = 22f      // seekbar tipis
    const val PLAY_H = 44f      // tombol play / pause (rapat ke seekbar)
    const val TITLE_H = 59f     // judul di tengah (menyerap sisa tinggi supaya total HEAD tetap 130)
    const val HEAD = TOP_PAD + SEEK_H + PLAY_H + TITLE_H
    const val DIAL_H = 112f     // cincin 68 + label + napas
    const val STAGE_H = 92f     // panggung slider: sengaja lega, gagang jauh dari ikon
    const val BAR_H = 72f       // Batal / Selesai (12 + 48 + 12)
    // bentuk MENGGEPENG (EditorState.sv = 1): header jadi satu baris, label ikon hilang, panggung sedikit lebih rendah. Memanjang (sv = -1): sheet lebih tinggi.
    const val HEAD_C = 52f
    const val DIAL_C = 84f
    const val STAGE_C = 80f
    const val COMPACT_SAVE = (HEAD - HEAD_C) + (DIAL_H - DIAL_C) + (STAGE_H - STAGE_C)
    const val EXT_HEAD = 0f
    const val EFFECT_ROW = 60f  // ruang ekstra sheet Effects (daftar efek / pemilih jenis / editor efek, ketiganya setinggi sama)
    // sheet editor titik: header SATU baris (HEAD_C) + dua baris kontrol + bilah bawah. "More" = rel alat biasa yang dipadatkan.
    const val POINT_BODY = 128f
    const val POINT = HEAD_C + POINT_BODY + BAR_H
    const val POINT_MORE = HEAD_C + DIAL_C + STAGE_C + BAR_H
    const val TOOL = HEAD + DIAL_H + STAGE_H + BAR_H
    const val EFFECTS = TOOL + EFFECT_ROW
}
/** Seberapa menggepeng (+) / memanjang (-) sheet (EditorState.sv). Lambda: hanya dibaca di fase layout / gambar, tidak merekomposisi tiap frame saat pegangan ditarik. */
internal val LocalSheetPv = compositionLocalOf<() -> Float> { { 0f } }
internal const val SHEET_TOOL_DP = SheetDims.TOOL
internal const val SHEET_POINT_DP = SheetDims.POINT
internal const val SHEET_POINT_MORE_DP = SheetDims.POINT_MORE
internal const val SHEET_EFFECTS_DP = SheetDims.EFFECTS
/** Isi sheet berada di atas SheetBar (yang sudah memegang jarak bawah + bilah navigasi), jadi tidak ada jarak bawah tambahan. */
internal const val SHEET_BOTTOM_DP = 0f

private val RAIL_EASE = CubicBezierEasing(.2f, 0f, 0f, 1f)
internal const val CTRL_H = SheetDims.STAGE_H   // dp: panggung kontrol (slider / kontrol mini)
private const val TOOL_W = 84f      // dp: lebar satu sel alat
private const val TOOL_D = 68f      // dp: diameter cincin pilihan
private const val DIV_W = 18f       // dp: titik pemisah grup
private const val LEAD = 10f        // dp

/** Warna trek untuk alat warna / cahaya. null = trek biasa. Kunci = kunci parameter efek (Adjust). */
internal fun railTrack(k: String): List<Color>? = when (k) {
    "ex", "br" -> listOf(Color(0xFF101014), Color(0xFFF4F4F7))
    "sat", "vib" -> listOf(Color(0xFF8E8E93), Color(0xFFE0457B), Color(0xFFFFA726))
    "hue" -> listOf(Color(0xFF00E5FF), Color(0xFF2979FF), Color(0xFFD500F9), Color(0xFFFF1744), Color(0xFFFFC400), Color(0xFF00E676), Color(0xFF00E5FF))
    "tmp" -> listOf(Color(0xFF3D8BFF), Color(0xFFE8ECF4), Color(0xFFFFA23A))
    "tnt" -> listOf(Color(0xFF2EDB6B), Color(0xFFECEFF4), Color(0xFFE23DD0))
    else -> null
}

/** Progres tumbuh (0..1) tile ke-[i] saat sheet naik: bergiliran, rumus yang sama untuk tombol, latar, dan blob seleksi. */
private fun growQ(gm: Float, i: Int): Float {
    if (gm >= 1f) return 1f
    val dly = minOf(i, 7) * .05f
    return sstep(0f, 1f, ((gm - dly) / (1f - dly)).coerceIn(0f, 1f))
}

/**
 * Rel properti gaya "panggung + alat", satu bahasa untuk SEMUA sheet.
 *  - Atas: panggung kontrol alat terpilih. Ganti alat = panggung bergeser sumbu-X pendek + memudar (shared axis), arah mengikuti urutan.
 *    Slider: chip angka di kiri (berubah jadi chip tonal saat nilai diubah, ketuk = reset), slider M3 Expressive di tengah,
 *    tombol kurva tumbuh di kanan bila playhead ada di antara 2 keyframe.
 *  - Bawah: deretan tombol bulat berlabel. Penanda terpilih = SATU blob primer yang meluncur antar tombol dan MELAR searah gerak
 *    (sisi depan cepat, sisi belakang menyusul pelan), lalu mengendap jadi squircle. Nilai yang sudah diubah tampil sebagai angka di tombolnya.
 *  - [open] / [onOpen] dipertahankan supaya pemanggil lama tetap jalan; panggung selalu terlihat.
 */
@Composable
internal fun PropRail(items: List<RailItem>, sel: Int, split: Int, open: Boolean, onOpen: (Boolean) -> Unit, splits: List<Int> = emptyList(), onSel: (Int) -> Unit) {
    val n = items.size
    if (n == 0) return
    // titik pemisah grup: [split] lama + [splits] tambahan (indeks item pertama tiap grup baru)
    val cuts = (listOf(split) + splits).filter { it in 1 until n }.distinct().sorted()
    val growCh = LocalSheetMorph.current
    val hap = LocalHaptics.current
    val m = LocalMotion.current
    val si = sel.coerceIn(0, n - 1)
    val pvF = LocalSheetPv.current
    Column(Modifier.fillMaxWidth()) {
        ToolDial(items, si, cuts) { i -> if (i != si) { hap.tick(); onSel(i) } }
        // tinggi panggung menyusut saat sheet menggepeng; isi tetap diukur penuh dan hanya dipotong (slider tidak berubah)
        Box(Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
            val full = SheetDims.STAGE_H.dp.roundToPx(); val k = pvF().coerceIn(0f, 1f)
            val h = (full + (SheetDims.STAGE_C.dp.roundToPx() - full) * k).roundToInt()
            val p = m.measure(c.copy(minHeight = full, maxHeight = full))
            layout(p.width, h) { p.place(0, 0) }
        }.graphicsLayer {
            val gm = growCh?.grow("rail") ?: 1f
            if (gm < 1f) { val q = sstep(.25f, 1f, gm); alpha = q; translationY = (1f - q) * 18f * density }
        }) {
            AnimatedContent(
                si,
                transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    val sp = if (m.reduced) spring(1f, 900f, IntOffset.VisibilityThreshold) else spring(.9f, 520f, IntOffset.VisibilityThreshold)
                    (slideInHorizontally(sp) { w -> d * w / 5 } + fadeIn(tween(220, 60))) togetherWith
                        (slideOutHorizontally(sp) { w -> -d * w / 5 } + fadeOut(tween(90))) using SizeTransform(clip = true)
                },
                label = "rail-stage",
            ) { i -> items.getOrNull(i)?.let { ControlStage(it) } }
        }
    }
}

@Composable
private fun ControlStage(item: RailItem) {
    val sl = item.slider
    // slider: seluruh panggung (selebar sheet, setinggi panggung) adalah zona sentuh, jempol tidak perlu tepat di gagang / trek
    if (sl != null) { SliderStage(item, sl); return }
    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item.control?.invoke(this)
    }
}

@Composable
private fun SliderStage(item: RailItem, sl: RailSlider) {
    val cs = MaterialTheme.colorScheme
    var active by remember { mutableStateOf(false) }
    // angka hanya muncul saat gagang disentuh (kecil, di atas gagang) supaya sheet tetap lega; ikon tidak pernah berubah jadi angka
    val tip by animateFloatAsState(if (active) 1f else 0f, spring(.7f, 600f), label = "tip")
    Box(Modifier.fillMaxSize()) {
        ExpressiveSlider(sl, Modifier.fillMaxSize(), onActive = { active = it }, inset = 28.dp)
        Text(
            sl.text(), Modifier.align(Alignment.TopCenter).padding(top = 6.dp).graphicsLayer { alpha = tip; scaleX = .9f + .1f * tip; scaleY = .9f + .1f * tip },
            color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false,
            style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"),
        )
    }
}

/**
 * Slider gaya Material 3 Expressive: trek tebal berbentuk pil, gagang batang tegak dengan celah di kiri-kanannya.
 *  - Bila default ada di tengah rentang (mis. Brightness), isian tumbuh DARI titik default (slider terpusat), bukan dari kiri.
 *  - [RailSlider.track] != null: trek berupa gradien warna (Temperature, Tint, Hue, ...), gagang memakai warna teks supaya selalu terbaca.
 *  - Geser RELATIF dari mana saja (gagang tidak pernah melompat ke jari) -> presisi di layar kecil.
 *  - Saat disentuh: trek menebal, gagang memanjang (pegas memantul). Magnet + haptik di titik default.
 *  - Ketuk dua kali = kembali ke default. Gestur vertikal dilepas ke scroll.
 *  - [inset]: jarak trek dari tepi kotak; kotak sentuhnya tetap SELURUH [modifier], jadi bisa dibuat sebesar panggung (hitbox lebar, trek tetap rapi).
 *  - [onActive] dipanggil true saat jari turun, false saat lepas (dipakai chip angka untuk ikut membesar).
 */
@Composable
internal fun ExpressiveSlider(sl: RailSlider, modifier: Modifier = Modifier, onActive: ((Boolean) -> Unit)? = null, inset: androidx.compose.ui.unit.Dp = 0.dp) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val slS by rememberUpdatedState(sl)
    val activeCb by rememberUpdatedState(onActive)
    val value = sl.value()
    val vS by rememberUpdatedState(value)
    var down by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<Float?>(null) }
    val range = (sl.max - sl.min).coerceAtLeast(1e-9)
    val target = local ?: ((value - sl.min) / range).toFloat().coerceIn(0f, 1f)
    val fr by animateFloatAsState(target, if (local != null) spring(1f, 2400f) else spring(.8f, 520f), label = "xs-f")
    val grow by animateFloatAsState(if (down) 1f else 0f, spring(.5f, 600f), label = "xs-g")
    val defFr = sl.def?.let { ((it - sl.min) / range).toFloat().coerceIn(0f, 1f) }
    val centered = defFr != null && defFr > .02f && defFr < .98f
    val lastTap = remember { LongArray(1) }
    val grad = sl.track
    val track = cs.onSurface.copy(alpha = .18f); val fill = cs.onSurface.copy(alpha = .62f)
    val handle = cs.onSurface
    val dotOn = cs.onPrimary; val dotOff = cs.onSurfaceVariant
    val dotGrad = Color(0xFF1B1B1F).copy(alpha = .55f)
    Canvas(modifier.fillMaxHeight().pointerInput(sl.min, sl.max, sl.step, sl.def) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val s = slS
            val slop = viewConfiguration.touchSlop
            val pad = 12f * density + inset.toPx(); val usable = (size.width - 2 * pad).coerceAtLeast(1f)
            val f0 = ((vS - s.min) / range).toFloat().coerceIn(0f, 1f)
            var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = (f0 * 40).toInt(); var inDef = false
            down = true; activeCb?.invoke(true)
            fun push(x: Float) {
                var f = (f0 + (x - d.position.x) / usable).coerceIn(0f, 1f)
                var v = s.min + f * range
                if (s.def != null) {
                    val df = ((s.def - s.min) / range).toFloat()
                    if (abs(f - df) < .018f) { f = df; v = s.def; if (!inDef) { inDef = true; hap.click() } } else inDef = false
                }
                if (s.step > 0) v = (v / s.step).roundToInt() * s.step
                v = (Math.round(v * 1e6) / 1e6).coerceIn(s.min, s.max)
                val tk = (f * 40).toInt(); if (tk != lastTick) { lastTick = tk; if (!inDef) hap.tick() }
                local = f
                if (v != lastV) { lastV = v; s.onChange(v) }
            }
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) {
                    if (!claimed && !cancelled) {
                        // ketuk ganda = reset ke default
                        val now = ch.uptimeMillis
                        if (now - lastTap[0] < 320L && s.def != null) { hap.click(); s.onChange(s.def); s.onEnd(); lastTap[0] = 0L } else lastTap[0] = now
                    }
                    break
                }
                val dx = ch.position.x - d.position.x; val dy = ch.position.y - d.position.y
                if (!claimed && !cancelled) {
                    if (abs(dx) > slop * .5f && abs(dx) >= abs(dy) * .8f) claimed = true
                    else if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) cancelled = true
                }
                if (cancelled) break
                if (claimed) { push(ch.position.x); ch.consume() }
            }
            local = null; down = false; activeCb?.invoke(false)
            if (claimed && !cancelled) s.onEnd()
        }
    }) {
        // slider tipis: trek 4dp, gagang bulat putih polos (tanpa celah / batang), gagang sedikit membesar saat disentuh
        val cy = size.height / 2f + 10.dp.toPx()
        val g = grow.coerceAtLeast(0f)
        val trk = (4f + 1.5f * g).dp.toPx(); val pad = 16.dp.toPx() + inset.toPx(); val x = pad + fr * (size.width - 2 * pad)
        val top = cy - trk / 2f; val rr = CornerRadius(trk / 2f)
        val gb = grad?.let { Brush.horizontalGradient(it, startX = pad, endX = size.width - pad) }
        if (gb != null) drawRoundRect(gb, Offset(pad, top), Size(size.width - 2 * pad, trk), rr) else drawRoundRect(track, Offset(pad, top), Size(size.width - 2 * pad, trk), rr)
        if (gb == null) {
            val from = if (centered && defFr != null) pad + defFr * (size.width - 2 * pad) else pad
            val l = min(from, x); val r = max(from, x)
            if (r - l > 1f) drawRoundRect(fill, Offset(l, top), Size(r - l, trk), rr)
        }
        if (defFr != null) {
            val dxp = pad + defFr * (size.width - 2 * pad)
            if (abs(dxp - x) > 16.dp.toPx()) drawCircle(if (gb != null) dotGrad else dotOff.copy(alpha = .9f), 2.dp.toPx(), Offset(dxp, cy))
        }
        drawCircle(Color.Black.copy(alpha = .28f), (11f + 2.5f * g).dp.toPx() + 1.dp.toPx(), Offset(x, cy + 1.dp.toPx()))
        drawCircle(handle, (11f + 2.5f * g).dp.toPx(), Offset(x, cy))
    }
}

/**
 * Deretan ikon bulat gaya YouTube Create. Digeser kiri-kanan; ikon yang melewati tengah otomatis TERPILIH (snap + haptik) dan
 * ditandai SATU cincin putih cair yang memanjang menuju
 * tombol tujuan lalu mengumpul lagi. Ukuran ikon tetap. Ikon tidak pernah berganti jadi angka: nilai yang sudah diubah ditandai titik kecil di pojok ikon.
 * Cincin = pasangan morph "ico" (tumbuh dari ikon dock yang ditekan).
 */
@Composable
private fun ToolDial(items: List<RailItem>, si: Int, cuts: List<Int>, onPick: (Int) -> Unit) {
    val growCh = LocalSheetMorph.current
    val wizKey = LocalWizKey.current?.let { "wi$it" }
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val sc = rememberScrollState()
    val n = items.size
    val first = remember { BooleanArray(1) { true } }
    val ring = cs.onSurface
    val pvF = LocalSheetPv.current
    // tinggi dial menyusut saat sheet menggepeng (label memudar); isi diukur penuh, dipotong oleh pembungkus
    Box(Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
        val full = SheetDims.DIAL_H.dp.roundToPx(); val k = pvF().coerceIn(0f, 1f)
        val h = (full + (SheetDims.DIAL_C.dp.roundToPx() - full) * k).roundToInt()
        val p = m.measure(c.copy(minHeight = full, maxHeight = full))
        layout(p.width, h) { p.place(0, 0) }
    }) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(SheetDims.DIAL_H.dp)) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = TOOL_W * dn; val divW = DIV_W * dn; val lead = (vw - cellW) / 2f
        fun cx(i: Int) = lead + i * cellW + cuts.count { it <= i } * divW   // pusat sel i - cellW/2, di koordinat isi
        val dragged = remember { BooleanArray(1) }
        val pick by rememberUpdatedState(onPick)
        fun at(i: Int) = (cx(i) + cellW / 2f - vw / 2f).roundToInt()
        // geseran dari zona kosong (judul sheet) dihitung sama dengan geseran di rel sendiri: pilihan ikut berpindah + snap saat lepas
        val zoneSrc = remember { MutableInteractionSource() }
        LaunchedEffect(sc) { sc.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) dragged[0] = true } }
        LaunchedEffect(zoneSrc) { zoneSrc.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) dragged[0] = true } }
        LaunchedEffect(vw, n, cuts) {
            androidx.compose.runtime.snapshotFlow { sc.value }.collect { v -> if (dragged[0]) pick((0 until n).minBy { abs(at(it) - v) }) }
        }
        val sel by rememberUpdatedState(si)
        LaunchedEffect(vw, n, cuts) {
            androidx.compose.runtime.snapshotFlow { sc.isScrollInProgress }.collect { busy ->
                if (!busy && dragged[0]) { dragged[0] = false; launch { sc.animateScrollTo(at(sel), spring(1f, 400f)) } }
            }
        }
        LaunchedEffect(si, vw, n, cuts) {
            val t = at(si).coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t) }
            else if (!dragged[0]) sc.animateScrollTo(t, if (m.reduced) spring(1f, 900f) else spring(1f, 320f))
        }
        val fling = remember(vw, n, cuts) {
            object : androidx.compose.foundation.gestures.FlingBehavior {
                override suspend fun androidx.compose.foundation.gestures.ScrollScope.performFling(initialVelocity: Float): Float {
                    val from = sc.value.toFloat()
                    val guess = androidx.compose.animation.core.exponentialDecay<Float>(1.1f).calculateTargetValue(from, initialVelocity)
                    val to = at((0 until n).minBy { abs(at(it) - guess) }).toFloat()
                    var last = from
                    androidx.compose.animation.core.AnimationState(from, initialVelocity).animateTo(to, spring(1f, 130f, 1f)) {
                        val d = value - last; last = value
                        if (abs(d - scrollBy(d)) > 1f) cancelAnimation()
                    }
                    return 0f
                }
            }
        }
        // area kosong di sekitar rel (judul sheet) ikut menggeser rel ini
        RegisterRailSwipe(sc, fling, zoneSrc)
        val ringD = TOOL_D
        // Cincin CAIR berbentuk kapsul: dua ujung (kepala cepat, ekor kental) sama-sama menuju tombol terpilih, dalam satuan indeks tombol.
        // Geser / lompat jauh -> ujungnya terpisah sehingga cincin memanjang melewati beberapa tombol sekaligus, lalu mengumpul lagi.
        val head = remember { Animatable(si.toFloat()) }
        val tail = remember { Animatable(si.toFloat()) }
        LaunchedEffect(si) {
            launch { head.animateTo(si.toFloat(), if (m.reduced) spring(1f, 900f) else spring(.85f, 900f)) }
            launch { tail.animateTo(si.toFloat(), if (m.reduced) spring(1f, 900f) else spring(1f, 38f)) }
        }
        MorphPart(growCh, "ico", true, Modifier.align(Alignment.TopCenter).padding(top = 2.dp).size(ringD.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val gm = growCh?.grow("rail") ?: 1f
                val q = growQ(gm, si)
                if (q <= .01f) return@Canvas
                val r = size.minDimension / 2f * (.6f + .4f * q) - 1.dp.toPx()
                // posisi indeks pecahan -> x di layar (ikut bergeser bersama ikon)
                fun at(p: Float): Float {
                    val i = p.toInt().coerceIn(0, (n - 2).coerceAtLeast(0))
                    val a = cx(i); val b = if (n > 1) cx(i + 1) else a
                    return center.x + a + (b - a) * (p - i) + cellW / 2f - vw / 2f - sc.value
                }
                val h = head.value
                val t = tail.value.coerceIn(h - 8f, h + 8f)
                val xh = at(h); val xt = at(t)
                // satu kapsul utuh yang melar: tinggi tetap, lebarnya dari ekor sampai kepala
                val left = min(xh, xt) - r; val right = max(xh, xt) + r
                drawRoundRect(
                    ring.copy(alpha = q), Offset(left, center.y - r), Size(right - left, 2f * r), CornerRadius(r),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()),
                )
            }
        }
        Box(Modifier.fillMaxSize().horizontalScroll(sc, flingBehavior = fling)) {
            Row(Modifier.padding(horizontal = (lead / dn).dp), verticalAlignment = Alignment.Top) {
                items.forEachIndexed { i, item ->
                    if (i in cuts) Box(Modifier.width(DIV_W.dp).height((ringD + 4f).dp), Alignment.Center) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    key(item.key) {
                        ToolCell(item, i == si, pairKey = if (i == 0) wizKey else null, modifier = Modifier.tapWhileScrolling(sc) { onPick(i) }.width(TOOL_W.dp).padding(top = 2.dp).graphicsLayer {
                            // ukuran ikon TETAP saat digeser; hanya animasi tumbuh saat sheet dibuka
                            val gm = growCh?.grow("rail") ?: 1f
                            if (gm < 1f) { val q = growQ(gm, i); val k = .55f + .45f * q; scaleX = k; scaleY = k; alpha = q }
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, (ringD / 2f) / (ringD + 22f))
                        }) { onPick(i) }
                    }
                }
            }
        }
    }
    }
}

/** true bila nilai alat ini sudah diubah dari bawaan (dipakai titik penanda di ikon rel dan kartu wizard). */
internal fun railModified(item: RailItem): Boolean {
    val sl = item.slider
    return if (sl != null) (sl.def != null && abs(sl.value() - sl.def) > 1e-9) else item.mark
}

@Composable
private fun ToolCell(item: RailItem, selected: Boolean, modifier: Modifier, pairKey: String? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sl = item.slider
    val modified = railModified(item)
    val pvF = LocalSheetPv.current
    val fg by animateColorAsState(if (selected) cs.onSurface else cs.onSurface.copy(alpha = .86f), tween(150), label = "tc-fg")
    val lab by animateColorAsState(if (selected) cs.onSurface else cs.onSurfaceVariant, tween(200), label = "tc-l")
    Column(modifier.melar().clickable(remember { MutableInteractionSource() }, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(TOOL_D.dp), Alignment.Center) {
            Box(Modifier.size(28.dp), Alignment.Center) {
                if (pairKey != null && selected) PagePart(pairKey) { Ic(item.icon, tint = fg, size = 28.dp) } else Ic(item.icon, tint = fg, size = 28.dp)
                // penanda nilai berubah: titik kecil, bukan angka
                androidx.compose.animation.AnimatedVisibility(modified, Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp), enter = androidx.compose.animation.scaleIn(spring(.5f, 500f)), exit = androidx.compose.animation.scaleOut()) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(cs.primary))
                }
            }
        }
        Text(
            item.label, Modifier.padding(top = 4.dp).fillMaxWidth().graphicsLayer { alpha = 1f - sstep(0f, .55f, pvF().coerceIn(0f, 1f)) }, color = lab, fontSize = 12.sp, fontWeight = FontWeight(if (selected) 750 else 600),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/* ---------- kontrol mini di dalam capsule (seragam untuk semua jenis klip) ---------- */

/** Saklar kecil tanpa ikon centang. */
@Composable
internal fun RailToggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "tg-bg")
    val th by animateColorAsState(if (on) cs.onPrimary else cs.outline, tween(220), label = "tg-th")
    val x by animateDpAsState(if (on) 24.dp else 4.dp, tween(240, easing = RAIL_EASE), label = "tg-x")
    val d by animateDpAsState(if (on) 24.dp else 18.dp, tween(240, easing = RAIL_EASE), label = "tg-d")
    Box(Modifier.melar().size(54.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(bg).clickable { hap.click(); onChange(!on) }, Alignment.CenterStart) {
        Box(Modifier.offset(x = x + (24.dp - d) / 2).size(d).clip(CircleShape).background(th))
    }
}

/** Pilihan 2-3 opsi, satu baris pil kecil. */
@Composable
internal fun <T> RailSeg(opts: List<Pair<T, String>>, value: T, onSel: (T) -> Unit, modifier: Modifier = Modifier) {
    val hap = LocalHaptics.current
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        opts.forEach { (v, label) ->
            val on = v == value
            val (icon, desc) = capInfo(label)
            Capsule(icon, label, desc, on) { if (!on) { hap.tick(); onSel(v) } }
        }
    }
}

/** Capsule panjang: ikon + nama + penjelasan singkat. */
@Composable
internal fun Capsule(icon: ImageVector, title: String, desc: String, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(220), label = "cap-bg")
    val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "cap-fg")
    // morph: yang terpilih berubah dari pil jadi kotak membulat, dengan pegas
    val rad by animateDpAsState(if (on) 18.dp else 28.dp, spring(.45f, 500f), label = "cap-r")
    val pad by animateDpAsState(if (on) 24.dp else 16.dp, spring(.55f, 500f), label = "cap-p")
    Row(Modifier.melar().height(56.dp).clip(RoundedCornerShape(rad.coerceAtLeast(0.dp))).background(bg).clickable(onClick = onClick).padding(start = pad, end = pad + 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Ic(icon, tint = fg, size = 22.dp)
        Column {
            Text(title, color = fg, fontSize = 14.sp, fontWeight = FontWeight(750), maxLines = 1)
            if (desc.isNotEmpty()) Text(desc, color = fg.copy(alpha = .75f), fontSize = 11.sp, maxLines = 1)
        }
    }
}

private fun capInfo(l: String): Pair<ImageVector, String> {
    val i = Icons.Rounded
    return when (l) {
        "Off" -> i.Block to "No keying"
        "Color" -> i.Colorize to "Key one color"
        "Hue" -> i.Palette to "Key a hue range"
        "Chroma" -> i.Wallpaper to "Green / blue screen"
        "Luma" -> i.LightMode to "Key by brightness"
        "Remove" -> i.Delete to "Erase selection"
        "Keep only" -> i.FilterAlt to "Erase the rest"
        "Edit" -> i.Tune to "Recolor selection"
        "3×3" -> i.GridOn to "Simple bend"
        "4×4" -> i.GridOn to "More control"
        "5×5" -> i.GridOn to "Fine detail"
        "Sans" -> i.TextFields to "Clean, modern"
        "Serif" -> i.TextFields to "Classic, formal"
        "Mono" -> i.TextFields to "Equal width"
        "Fill" -> i.Crop to "Cover the frame"
        "Fit" -> i.FitScreen to "Show everything"
        "Solid" -> i.Circle to "One color"
        "Linear" -> i.Gradient to "Straight blend"
        "Radial" -> i.Adjust to "From the center"
        "Miter" -> i.ChangeHistory to "Sharp corner"
        "Round" -> i.Circle to "Soft edge"
        "Bevel" -> i.Hexagon to "Cut corner"
        "Butt" -> i.HorizontalRule to "Ends at point"
        "Square" -> i.Square to "Extended end"
        "None" -> i.Block to "No animation"
        "Fade" -> i.Opacity to "Appear softly"
        "Slide" -> i.SwipeRight to "Move into place"
        "Pop" -> i.AutoAwesome to "Bounce in"
        "Type" -> i.Keyboard to "Typewriter"
        "Letters" -> i.Abc to "One by one"
        "Words" -> i.ShortText to "Word by word"
        "Lines" -> i.Notes to "Line by line"
        "Up" -> i.ArrowUpward to "Moves upward"
        "Down" -> i.ArrowDownward to "Moves downward"
        "Left" -> i.ArrowBack to "Moves left"
        "Right" -> i.ArrowForward to "Moves right"
        "Forward" -> i.ArrowForward to "Start to end"
        "Reverse" -> i.ArrowBack to "End to start"
        "Middle" -> i.UnfoldMore to "Center first"
        "Random" -> i.Shuffle to "Shuffled"
        else -> i.Tune to ""
    }
}

/** Deretan bulatan warna yang bisa digeser. Yang terpilih: cincin + bentuknya menyempit (tanpa centang). */
@Composable
internal fun RailSwatches(cur: Int?, onPick: (Int?) -> Unit, modifier: Modifier = Modifier, none: Boolean = false, list: List<Int> = PAL) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val all: List<Int?> = if (none) listOf<Int?>(null) + list else list
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        all.forEach { col ->
            val on = cur == col
            val r by animateDpAsState(if (on) 10.dp else 15.dp, tween(220, easing = RAIL_EASE), label = "sw-r")
            val ringC by animateColorAsState(if (on) cs.primary else Color.Transparent, tween(200), label = "sw-ring")
            Box(Modifier.size(sicon(42f)).clip(CircleShape).border(2.dp, ringC, CircleShape).clickable { hap.tick(); onPick(col) }, Alignment.Center) {
                Box(Modifier.size(sicon(30f)).clip(RoundedCornerShape(r)).background(if (col == null) cs.surfaceContainerHighest else Color(col)), Alignment.Center) {
                    if (col == null) Ic(Icons.Rounded.Block, tint = cs.onSurface, size = 18.dp)
                }
            }
        }
    }
}

/** Deretan tombol bentuk (shape) yang bisa digeser. */
@Composable
internal fun RailShapes(keys: List<String>, cur: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        keys.forEach { k ->
            val on = cur == k
            val r by animateDpAsState(if (on) 20.dp else 12.dp, tween(220, easing = RAIL_EASE), label = "sh-r")
            Box(Modifier.size(sicon(42f)).clip(RoundedCornerShape(r)).background(if (on) cs.primary else cs.surfaceContainerHighest).clickable { hap.click(); onPick(k) }, Alignment.Center) {
                ShapeIcon(k, if (on) cs.onPrimary else cs.onSurfaceVariant, Modifier.size(sicon(26f)))
            }
        }
    }
}
