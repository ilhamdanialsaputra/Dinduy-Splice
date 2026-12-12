package id.dinduy.splice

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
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
) {
    /** Kunci properti keyable milik item ini (null = tidak bisa di-keyframe). Dipakai scrubber mode layar dan tombol Keyframe. */
    var kfKey: (() -> String?)? = null
}

/** Salinan item dengan label / kunci lain; kfKey ikut. */
internal fun RailItem.copyWith(label: String = this.label, key: String = this.key): RailItem =
    RailItem(key, label, icon, mark, slider, curveSeg, onCurve, control).also { it.kfKey = kfKey }

/** Tandai item sebagai keyable lewat properti [k]. */
internal fun RailItem.kf(k: String): RailItem { kfKey = { k }; return this }

/** Tinggi isi sheet (dp, belum termasuk bilah navigasi): header 56 + kartu KeyStrip lama + rel + napas. Dipakai openInspector / Crop / Mask / Key / Warp / Adjust. */
internal const val SHEET_TOOL_DP = 416f
/** Sheet Effects = di atas + baris efek 60 + panggung yang lebih tinggi. */
internal const val SHEET_EFFECTS_DP = 476f
/** Jarak bawah rel ke dasar sheet (belum termasuk bilah navigasi). */
internal const val SHEET_BOTTOM_DP = 22f

private val RAIL_EASE = CubicBezierEasing(.2f, 0f, 0f, 1f)
internal const val CTRL_H = 72f     // dp: panggung kontrol (slider / kontrol mini)
private const val TOOL_W = 72f      // dp: lebar satu sel alat
private const val TOOL_D = 54f      // dp: diameter tombol alat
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
internal fun growQ(gm: Float, i: Int): Float {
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
internal fun PropRail(items: List<RailItem>, sel: Int, split: Int, open: Boolean, onOpen: (Boolean) -> Unit, onSel: (Int) -> Unit) {
    val n = items.size
    if (n == 0) return
    val growCh = LocalSheetMorph.current
    val ss = LocalSheetScale.current
    val hap = LocalHaptics.current
    val si = sel.coerceIn(0, n - 1)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height((CTRL_H * ss).dp).clipToBounds().graphicsLayer {
            val gm = growCh?.grow("rail") ?: 1f
            if (gm < 1f) { val q = sstep(.2f, 1f, gm); alpha = q; translationY = (1f - q) * 18f * density }
        }) {
            AnimatedContent(
                si,
                transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    val sp = spring(.9f, 520f, IntOffset.VisibilityThreshold)
                    (slideInHorizontally(sp) { w -> d * w / 5 } + fadeIn(tween(220, 60))) togetherWith
                        (slideOutHorizontally(sp) { w -> -d * w / 5 } + fadeOut(tween(90))) using SizeTransform(clip = true)
                },
                label = "rail-stage",
            ) { i -> items.getOrNull(i)?.let { ControlStage(it) } }
        }
        ToolDial(items, si, split) { i -> if (i != si) { hap.tick(); onSel(i) } }
    }
}

@Composable
private fun ControlStage(item: RailItem) {
    val sl = item.slider
    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (sl != null) SliderStage(item, sl) else item.control?.invoke(this)
    }
}

@Composable
private fun RowScope.SliderStage(item: RailItem, sl: RailSlider) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val v = sl.value()
    val modified = sl.def != null && abs(v - sl.def) > 1e-9
    val seg = item.curveSeg?.invoke() ?: -1
    val lastSeg = remember { IntArray(1) }
    if (seg >= 0) lastSeg[0] = seg
    val curveCb by rememberUpdatedState(item.onCurve)
    var active by remember { mutableStateOf(false) }
    val cw by animateDpAsState(if (seg >= 0) sdp(44f) else 0.dp, spring(.62f, 420f), label = "curve-w")
    // chip angka: polos saat default, jadi chip tonal begitu diubah (ketuk = kembali ke default); membesar sedikit saat slider disentuh
    val numBg by animateColorAsState(if (modified) cs.primaryContainer else Color.Transparent, tween(220), label = "num-bg")
    val numCol by animateColorAsState(if (modified) cs.onPrimaryContainer else cs.onSurface, tween(220), label = "num")
    val numScale by animateFloatAsState(if (active) 1.14f else 1f, spring(.55f, 520f), label = "num-s")
    Box(
        Modifier.width(sdp(68f)).height(sdp(40f)).clip(RoundedCornerShape(20.dp)).background(numBg)
            .clickable(enabled = modified) { hap.click(); sl.def?.let { sl.onChange(it); sl.onEnd() } },
        Alignment.Center,
    ) {
        Text(
            sl.text(), Modifier.graphicsLayer { scaleX = numScale; scaleY = numScale },
            color = numCol, fontSize = ssp(16f), fontWeight = FontWeight(800), maxLines = 1, softWrap = false,
            style = TextStyle(fontFeatureSettings = "tnum"), textAlign = TextAlign.Center,
        )
    }
    ExpressiveSlider(sl, Modifier.weight(1f), onActive = { active = it })
    if (cw.value > .5f) Box(Modifier.width(cw).fillMaxHeight(), Alignment.Center) {
        val fa = (cw / sdp(44f)).coerceIn(0f, 1.2f)
        Box(
            Modifier.requiredSize(sdp(44f)).graphicsLayer { scaleX = .5f + .5f * fa; scaleY = .5f + .5f * fa; alpha = fa.coerceIn(0f, 1f) }
                .clip(RoundedCornerShape(16.dp)).background(cs.primaryContainer).clickable { hap.tick(); curveCb?.invoke(lastSeg[0]) },
            Alignment.Center,
        ) { Ic(Icons.Rounded.ShowChart, tint = cs.onPrimaryContainer, size = sicon(22f)) }
    }
}

/**
 * Slider gaya Material 3 Expressive: trek tebal berbentuk pil, gagang batang tegak dengan celah di kiri-kanannya.
 *  - Bila default ada di tengah rentang (mis. Brightness), isian tumbuh DARI titik default (slider terpusat), bukan dari kiri.
 *  - [RailSlider.track] != null: trek berupa gradien warna (Temperature, Tint, Hue, ...), gagang memakai warna teks supaya selalu terbaca.
 *  - Geser RELATIF dari mana saja (gagang tidak pernah melompat ke jari) -> presisi di layar kecil.
 *  - Saat disentuh: trek menebal, gagang memanjang (pegas memantul). Magnet + haptik di titik default.
 *  - Ketuk dua kali = kembali ke default. Gestur vertikal dilepas ke scroll.
 *  - [onActive] dipanggil true saat jari turun, false saat lepas (dipakai chip angka untuk ikut membesar).
 */
@Composable
internal fun ExpressiveSlider(sl: RailSlider, modifier: Modifier = Modifier, onActive: ((Boolean) -> Unit)? = null) {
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
    val track = cs.surfaceContainerHighest; val fill = cs.primary
    val handle = if (grad != null) cs.onSurface else cs.primary
    val dotOn = cs.onPrimary; val dotOff = cs.onSurfaceVariant
    val dotGrad = Color(0xFF1B1B1F).copy(alpha = .55f)
    Canvas(modifier.fillMaxHeight().pointerInput(sl.min, sl.max, sl.step, sl.def) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val s = slS
            val slop = viewConfiguration.touchSlop
            val pad = 12f * density; val usable = (size.width - 2 * pad).coerceAtLeast(1f)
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
        val cy = size.height / 2f
        val g = grow.coerceAtLeast(0f)
        val trk = (16f + 8f * g).dp.toPx(); val thW = (4f + 1.5f * g).dp.toPx(); val thH = (40f + 10f * g).dp.toPx()
        val pad = 12.dp.toPx(); val x = pad + fr * (size.width - 2 * pad)
        val gap = 6.dp.toPx(); val top = cy - trk / 2f; val rOut = trk / 2f; val rIn = 3.dp.toPx()
        val lx = x - thW / 2f - gap; val rx = x + thW / 2f + gap
        val gb = grad?.let { Brush.horizontalGradient(it, startX = pad, endX = size.width - pad) }
        fun seg(l: Float, r: Float, c: Color, roundL: Boolean, roundR: Boolean) {
            if (r - l < 1f) return
            val rl = if (roundL) rOut else rIn; val rr = if (roundR) rOut else rIn
            val p = Path().apply { addRoundRect(RoundRect(l, top, r, top + trk, CornerRadius(rl), CornerRadius(rr), CornerRadius(rr), CornerRadius(rl))) }
            if (gb != null) drawPath(p, gb) else drawPath(p, c)
        }
        if (centered && defFr != null) {
            val dxp = pad + defFr * (size.width - 2 * pad)
            if (x >= dxp) {
                // kiri: trek sampai default, isian default -> gagang, trek sisa
                seg(0f, min(dxp, lx), track, true, false)
                if (lx > dxp) seg(dxp, lx, fill, false, false)
                seg(rx, size.width, track, false, true)
            } else {
                seg(0f, lx, track, true, false)
                if (rx < dxp) seg(rx, dxp, fill, false, false)
                seg(max(dxp, rx), size.width, track, false, true)
            }
            if (abs(dxp - x) > thW / 2f + gap + 4.dp.toPx()) drawCircle(if (gb != null) dotGrad else if (abs(dxp - x) < 1f) dotOn else dotOff.copy(alpha = .8f), 2.5.dp.toPx(), Offset(dxp, cy))
        } else {
            seg(0f, lx, fill, true, false)
            seg(rx, size.width, track, false, true)
            if (defFr != null) {
                val dxp = pad + defFr * (size.width - 2 * pad)
                if (abs(dxp - x) > thW / 2f + gap + 4.dp.toPx()) drawCircle(if (gb != null) dotGrad else if (dxp < lx) dotOn.copy(alpha = .85f) else dotOff.copy(alpha = .8f), 2.5.dp.toPx(), Offset(dxp, cy))
            }
            // titik henti di ujung kanan (penanda M3 Expressive)
            if (gb == null && size.width - rOut > rx + 4.dp.toPx()) drawCircle(dotOff.copy(alpha = .7f), 2.dp.toPx(), Offset(size.width - rOut, cy))
        }
        drawRoundRect(handle, Offset(x - thW / 2f, cy - thH / 2f), Size(thW, thH), CornerRadius(thW / 2f))
    }
}

/**
 * Deretan tombol alat. Terpilih selalu digeser ke tengah. Titik kecil memisahkan grup (mis. Arrange | Style).
 * Lapisan bawah (Canvas) menggambar bulatan tonal tiap alat + SATU blob seleksi; lapisan atas berisi ikon + label.
 * Blob punya dua tepi dengan pegas berbeda: tepi depan melesat, tepi belakang menyusul -> melar searah gerak, lalu menyusut jadi squircle.
 */
@Composable
private fun ToolDial(items: List<RailItem>, si: Int, split: Int, onPick: (Int) -> Unit) {
    val growCh = LocalSheetMorph.current
    val ss = LocalSheetScale.current
    val cs = MaterialTheme.colorScheme
    val sc = rememberScrollState()
    val n = items.size
    val first = remember { BooleanArray(1) { true } }
    val gray = cs.surfaceContainerHigh; val prim = cs.primary
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), contentAlignment = Alignment.TopCenter) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = TOOL_W * ss * dn; val divW = DIV_W * dn; val lead = LEAD * dn; val dia = TOOL_D * ss * dn
        fun cx(i: Int) = lead + i * cellW + (if (split in 1..i && split < n) divW else 0f)
        val tl0 = cx(si) + (cellW - dia) / 2f
        val bl = remember { Animatable(tl0) }; val br = remember { Animatable(tl0 + dia) }
        LaunchedEffect(si, vw, n, split) {
            val tl = cx(si) + (cellW - dia) / 2f; val tr = tl + dia
            val t = (cx(si) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t); bl.snapTo(tl); br.snapTo(tr) }
            else {
                val right = tl > bl.value
                launch { bl.animateTo(tl, spring(if (right) 1f else .8f, if (right) 170f else 780f)) }
                launch { br.animateTo(tr, spring(if (right) .8f else 1f, if (right) 780f else 170f)) }
                sc.animateScrollTo(t, spring(1f, 320f))
            }
        }
        Box(Modifier.horizontalScroll(sc)) {
            Canvas(Modifier.matchParentSize()) {
                val gm = growCh?.grow("rail") ?: 1f
                for (i in 0 until n) {
                    val q = growQ(gm, i)
                    if (q > .01f) drawCircle(gray.copy(alpha = gray.alpha * q), dia / 2f * (.55f + .45f * q), Offset(cx(i) + cellW / 2f, dia / 2f))
                }
                val qs = growQ(gm, si)
                val l = bl.value; val r = br.value
                val stretch = ((r - l) / dia - 1f).coerceIn(0f, 2f)
                val h = dia * (1f - .1f * stretch / 2f)
                val k = .55f + .45f * qs
                val hw = (r - l) / 2f * k; val hh = h / 2f * k; val mx = (l + r) / 2f
                if (qs > .01f && hw > 1f) drawRoundRect(prim.copy(alpha = qs), Offset(mx - hw, dia / 2f - hh), Size(hw * 2f, hh * 2f), CornerRadius(minOf(18f * ss * dn * k, hh, hw)))
            }
            Row(Modifier.padding(horizontal = LEAD.dp), verticalAlignment = Alignment.Top) {
                items.forEachIndexed { i, item ->
                    if (i == split && split in 1 until n) Box(Modifier.width(DIV_W.dp).height((TOOL_D * ss).dp), Alignment.Center) {
                        Box(Modifier.size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    key(item.key) {
                        ToolCell(item, i == si, Modifier.width((TOOL_W * ss).dp).graphicsLayer {
                            val gm = growCh?.grow("rail") ?: 1f
                            if (gm < 1f) { val q = growQ(gm, i); val k = .55f + .45f * q; scaleX = k; scaleY = k; alpha = q }
                        }) { onPick(i) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCell(item: RailItem, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sl = item.slider
    val v = sl?.value?.invoke() ?: 0.0
    val modified = if (sl != null) (sl.def != null && abs(v - sl.def) > 1e-9) else item.mark
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .86f else 1f, spring(.5f, 700f), label = "tc-p")
    val lift by animateFloatAsState(if (selected) 1f else 0f, spring(.6f, 380f), label = "tc-k")
    val fg by animateColorAsState(if (selected) cs.onPrimary else if (modified) cs.primary else cs.onSurface, tween(150), label = "tc-fg")
    val lab by animateColorAsState(if (selected) cs.onSurface else cs.onSurfaceVariant, tween(200), label = "tc-l")
    val showNum = sl != null && modified
    Column(modifier.clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(sdp(TOOL_D)).graphicsLayer { val s = press * (1f + .04f * lift); scaleX = s; scaleY = s },
            Alignment.Center,
        ) {
            Crossfade(showNum, animationSpec = tween(140), label = "tc-c") { num ->
                if (num && sl != null) Text(sl.text(), color = fg, fontSize = ssp(12.5f), fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
                else Box(Modifier.size(sicon(24f)), Alignment.Center) {
                    Ic(item.icon, tint = fg, size = sicon(24f))
                    if (item.mark && sl == null) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(8.dp).clip(CircleShape).background(if (selected) cs.onPrimary else cs.tertiary))
                }
            }
        }
        Text(
            item.label, Modifier.padding(top = 6.dp).fillMaxWidth(), color = lab, fontSize = ssp(11.5f), fontWeight = FontWeight(if (selected) 800 else 600),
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
    Box(Modifier.size(54.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(bg).clickable { hap.click(); onChange(!on) }, Alignment.CenterStart) {
        Box(Modifier.offset(x = x + (24.dp - d) / 2).size(d).clip(CircleShape).background(th))
    }
}

/** Pilihan 2-3 opsi, satu baris pil kecil. */
@Composable
internal fun <T> RailSeg(opts: List<Pair<T, String>>, value: T, onSel: (T) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        opts.forEach { (v, label) ->
            val on = v == value
            val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(220), label = "sg-bg")
            val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "sg-fg")
            Box(Modifier.weight(1f).height(sdp(44f)).clip(RoundedCornerShape(22.dp)).background(bg).clickable { if (!on) { hap.tick(); onSel(v) } }, Alignment.Center) {
                Text(label, color = fg, fontSize = ssp(13.5f), fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
            }
        }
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
