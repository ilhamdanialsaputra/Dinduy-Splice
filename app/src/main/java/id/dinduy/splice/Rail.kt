package id.dinduy.splice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* =====================================================================================
 * Rail.kt — rel properti inspektur, satu bahasa desain untuk SEMUA jenis klip / objek.
 *
 *  - Keadaan awal: baris kotak tumpul (ikon) dengan nama di atasnya, bisa digeser.
 *  - Ketuk satu kotak -> SEMUA kotak memuai (morph, pegas hampir kritis, tidak memantul) jadi capsule
 *    selebar layar dikurangi sedikit, sehingga capsule kiri & kanan tetap "nongol" di tepi.
 *  - Di mode capsule: geser NAMA di atas untuk pindah antar tombol (nama terdekat ke tengah ter-highlight).
 *    Tombol "<" di ujung kanan capsule mengerutkan semuanya kembali jadi kotak.
 *  - Isi capsule SELALU di dalam capsule itu sendiri (tidak ada panel di bawah):
 *      slider  -> penggaris bertikat, garis tengah tetap, geser penggaris untuk mengubah nilai
 *      lainnya -> kontrol mini (teks, pilihan, warna, saklar, ...)
 *  - Ikon di kiri capsule berganti jadi ANGKA (warna primer) begitu nilainya bukan default.
 *  - Tombol kurva ada DI DALAM capsule (kanan, sebelum "<"), hanya muncul bila posisi sekarang ada di antara dua keyframe;
 *    penggaris menyempit halus memberi tempat. Tidak ada baris tambahan di bawah rel.
 * ===================================================================================== */

internal class RailSlider(val value: () -> Double, val min: Double, val max: Double, val step: Double, val def: Double?, val onChange: (Double) -> Unit, val onEnd: () -> Unit, val text: () -> String)

/**
 * Satu tombol rel. Salah satu: [slider] (penggaris) atau [control] (kontrol mini di dalam capsule, di dalam Row).
 * [curveSeg] / [onCurve]: bila curveSeg() >= 0, tombol kurva muncul di dalam capsule tombol ini.
 */
internal class RailItem(
    val key: String, val label: String, val icon: ImageVector, val mark: Boolean = false,
    val slider: RailSlider? = null,
    val curveSeg: (() -> Int)? = null, val onCurve: ((Int) -> Unit)? = null,
    val control: (@Composable RowScope.() -> Unit)? = null,
)

private val RAIL_EASE = CubicBezierEasing(.2f, 0f, 0f, 1f)
private val LABEL_H = 30.dp
private val CAP_H = 56.dp
private const val TILE_W = 68f      // dp
private const val TILE_GAP = 6f     // dp
private const val LEAD = 12f        // dp
private const val DIV_W = 19f       // dp (titik pemisah + celah)
private const val SIDE = 30f        // dp: sisa di kiri/kanan capsule aktif -> capsule tetangga nongol
private const val PAGE_GAP = 8f     // dp
private const val TICK_GAP = 9f     // dp antar tikungan penggaris

/**
 * Geser horizontal yang langsung responsif: ambang lebih kecil dari draggable bawaan, klaim begitu gerak dominan horizontal,
 * lepas ke gestur lain bila dominan vertikal. Delta pertama membawa jarak ambang (tidak ada \"lag\" di awal geseran).
 */
@Composable
private fun Modifier.hDrag(onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: (Float) -> Unit): Modifier {
    val sS by rememberUpdatedState(onStart); val dS by rememberUpdatedState(onDrag); val eS by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop * .6f
            val vt = VelocityTracker(); vt.addPosition(down.uptimeMillis, down.position)
            var started = false; var lastX = down.position.x
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                vt.addPosition(ch.uptimeMillis, ch.position)
                if (!ch.pressed) { if (started) eS(vt.calculateVelocity().x); break }
                val dx = ch.position.x - down.position.x; val dy = ch.position.y - down.position.y
                if (!started) {
                    if (abs(dx) > slop && abs(dx) >= abs(dy) * .8f) { started = true; sS() }
                    else if (abs(dy) > slop * 3f && abs(dy) > abs(dx) * 1.5f) break
                }
                if (started) { val mx = ch.position.x; dS(mx - lastX); lastX = mx; ch.consume() }
            }
        }
    }
}

@Composable
internal fun PropRail(items: List<RailItem>, sel: Int, split: Int, open: Boolean, onOpen: (Boolean) -> Unit, onSel: (Int) -> Unit) {
    val growCh = LocalSheetMorph.current
    val hap = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val ss = LocalSheetScale.current; val labelH = LABEL_H * ss; val capH = CAP_H * ss
    val n = items.size
    // satu penggerak morph: 0 = kotak, 1 = capsule. Pegas hampir kritis: mulus, tidak memantul liar.
    val e by animateFloatAsState(if (open) 1f else 0f, spring(.88f, 280f), label = "rail-e")
    var pos by remember { mutableFloatStateOf(sel.toFloat()) }   // halaman (pecahan) yang ada di tengah
    var sc by remember { mutableFloatStateOf(0f) }               // gulir baris kotak (px)
    var posJob by remember { mutableStateOf<Job?>(null) }
    var scJob by remember { mutableStateOf<Job?>(null) }
    var tickPage by remember { mutableIntStateOf(sel) }
    val openS by rememberUpdatedState(open)
    val nS by rememberUpdatedState(n)
    val selS by rememberUpdatedState(sel)
    val onSelS by rememberUpdatedState(onSel)
    val onOpenS by rememberUpdatedState(onOpen)
    LaunchedEffect(sel, n) { if (abs(pos - sel) > 1.5f) pos = sel.toFloat() }

    Column(Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(labelH + capH).clipToBounds()) {
            val dn = LocalDensity.current.density
            val vw = constraints.maxWidth.toFloat()
            val tileW = TILE_W * ss * dn; val tileGap = TILE_GAP * dn; val lead = LEAD * dn; val divW = DIV_W * dn
            val side = SIDE * dn; val pgap = PAGE_GAP * dn
            val pageW = (vw - 2f * side).coerceAtLeast(tileW)
            val stride = pageW + pgap
            val contentW = lead * 2f + n * tileW + (n - 1).coerceAtLeast(0) * tileGap + (if (split in 1 until n) divW else 0f)
            val maxSc = (contentW - vw).coerceAtLeast(0f)
            val strideS by rememberUpdatedState(stride)
            val maxScS by rememberUpdatedState(maxSc)

            fun cX(i: Int) = lead + i * (tileW + tileGap) + (if (split in 1..i) divW else 0f)
            fun scFor(i: Int) = (cX(i) + tileW / 2f - vw / 2f).coerceIn(0f, maxSc)

            fun openAt(i: Int) {
                posJob?.cancel(); scJob?.cancel()
                pos = i.toFloat(); tickPage = i
                hap.tick(); onSel(i); onOpen(true)
            }
            fun goPage(t: Int) {
                posJob?.cancel(); hap.tick(); tickPage = t; onSel(t)
                posJob = scope.launch { animate(pos, t.toFloat(), animationSpec = spring(1f, 380f)) { v, _ -> pos = v } }
            }
            fun collapse() {
                hap.tick(); onOpen(false)
                val target = scFor(pos.roundToInt().coerceIn(0, (n - 1).coerceAtLeast(0)))
                scJob?.cancel()
                scJob = scope.launch { animate(sc, target, animationSpec = spring(1f, 300f)) { v, _ -> sc = v } }
            }
            // geser: mode capsule = pindah halaman (lewat nama di atas); mode kotak = gulir baris
            val dragFrom = remember { FloatArray(1) }
            fun dragBy(dx: Float) {
                if (openS) {
                    val p = (pos - dx / strideS).coerceIn(-.3f, (nS - 1) + .3f)
                    pos = p
                    val pg = p.roundToInt().coerceIn(0, (nS - 1).coerceAtLeast(0))
                    if (pg != tickPage) { tickPage = pg; hap.tick() }
                } else sc = (sc - dx).coerceIn(0f, maxScS)
            }
            fun settle(vPx: Float) {
                if (openS) {
                    // keputusan pindah: geser > 24dp ATAU lemparan cukup cepat (bukan harus melewati separuh layar)
                    val vel = -vPx / strideS; val moved = pos - dragFrom[0]; val thr = 24f * dn / strideS
                    val fwd = moved > thr || vel > .5f; val back = moved < -thr || vel < -.5f
                    val t = (dragFrom[0].roundToInt() + (if (fwd && !back) 1 else if (back && !fwd) -1 else 0)).coerceIn(0, (nS - 1).coerceAtLeast(0))
                    if (t != selS) { hap.tick(); onSelS(t) }
                    tickPage = t
                    posJob?.cancel()
                    posJob = scope.launch { animate(pos, t.toFloat(), vel, animationSpec = spring(1f, 380f)) { v, _ -> pos = v } }
                } else {
                    scJob?.cancel()
                    scJob = scope.launch {
                        val a = Animatable(sc)
                        a.updateBounds(0f, maxScS)
                        a.animateDecay(-vPx, exponentialDecay()) { sc = value }
                    }
                }
            }
            val dragMod = Modifier.hDrag({ posJob?.cancel(); scJob?.cancel(); dragFrom[0] = pos }, { dragBy(it) }, { settle(it) })
            Box(Modifier.fillMaxSize().then(if (!open) dragMod else Modifier)) {
                for (i in 0 until n) {
                    val item = items[i]
                    val xc = cX(i) - sc
                    val xe = side + (i - pos) * stride
                    val x = xc + (xe - xc) * e
                    val w = tileW + (pageW - tileW) * e
                    if (x + w < -40f * dn || x > vw + 40f * dn) continue
                    val prox = (1f - abs(i - pos)).coerceIn(0f, 1f)
                    key(item.key) {
                        RailCell(
                            item, Modifier.offset { IntOffset(x.roundToInt(), 0) }.graphicsLayer {
                                // tile tumbuh bergiliran dari capsule dock (hanya selama morph sheet)
                                val gm = growCh?.grow("rail") ?: 1f
                                if (gm < 1f) { val dly = minOf(i, 7) * .05f; val q = sstep(0f, 1f, ((gm - dly) / (1f - dly)).coerceIn(0f, 1f)); val k = .55f + .45f * q; scaleX = k; scaleY = k; alpha = q }
                            }, (w / dn).dp, (pageW / dn).dp, e, prox,
                            open, i == sel, e > .1f && abs(i - pos) < 2.2f,
                            { openAt(i) }, { goPage(i) }, { collapse() },
                        )
                    }
                }
                if (split in 1 until n && e < .34f) {
                    val dx = cX(split - 1) + tileW + 12.5f * dn - sc
                    Box(
                        Modifier.offset { IntOffset((dx - 1.5f * dn).roundToInt(), ((labelH.value + (capH.value - 18f) / 2f) * dn).roundToInt()) }
                            .size(3.dp, 18.dp).graphicsLayer { alpha = (1f - e * 3f).coerceIn(0f, 1f) }
                            .clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant)
                    )
                }
                // area nama di atas capsule = kendali geser untuk pindah tombol
                if (open) Box(Modifier.fillMaxWidth().height(labelH).then(dragMod))
            }
        }
    }
}

@Composable
private fun RailIcon(item: RailItem, tint: Color, ring: Color) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(sicon(24f)), Alignment.Center) {
        Ic(item.icon, tint = tint, size = sicon(24f))
        if (item.mark) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(9.dp).clip(CircleShape).background(cs.tertiary).border(1.5.dp, ring, CircleShape))
    }
}

@Composable
private fun RailCell(
    item: RailItem, modifier: Modifier, w: Dp, pageW: Dp, e: Float, prox: Float,
    open: Boolean, selected: Boolean, showBody: Boolean,
    onTile: () -> Unit, onPeek: () -> Unit, onCollapse: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ss = LocalSheetScale.current
    val sl = item.slider
    val v = sl?.value?.invoke() ?: 0.0
    val modified = if (sl != null) (sl.def != null && abs(v - sl.def) > 1e-9) else item.mark
    val lab = lerp(cs.onSurfaceVariant, if (modified) cs.primary else cs.onSurface, prox)
    val peek by rememberUpdatedState(onPeek)
    val ring = cs.surfaceContainerHigh
    val hap = LocalHaptics.current
    // tombol kurva: hanya di capsule yang aktif, bila posisi sekarang ada di antara dua keyframe
    val seg = if (selected && open) (item.curveSeg?.invoke() ?: -1) else -1
    val lastSeg = remember { IntArray(1) }
    if (seg >= 0) lastSeg[0] = seg
    val curveCb by rememberUpdatedState(item.onCurve)
    val curveW by animateDpAsState(if (seg >= 0) sdp(46f) else 0.dp, spring(.9f, 420f), label = "curve-w")
    Column(modifier.requiredWidth(w)) {
        Box(Modifier.fillMaxWidth().height(LABEL_H * ss), Alignment.Center) {
            Text(item.label, Modifier.wrapContentWidth(unbounded = true), color = lab, fontSize = ssp(12f), fontWeight = FontWeight(if (prox > .5f) 800 else 600), maxLines = 1, softWrap = false)
        }
        Box(
            Modifier.fillMaxWidth().height(CAP_H * ss).clip(RoundedCornerShape((18f + 10f * e.coerceIn(0f, 1f)).dp)).background(ring)
                .then(if (!open) Modifier.clickable(onClick = onTile) else Modifier)
        ) {
            // lapisan kotak: ikon di tengah, memudar saat memuai
            Box(Modifier.align(Alignment.Center).graphicsLayer { alpha = 1f - sstep(0f, .4f, e) }) {
                RailIcon(item, if (modified) cs.primary else cs.onSurface, ring)
            }
            // lapisan capsule: [ikon / angka] [penggaris atau kontrol mini] [<]
            if (showBody) Box(Modifier.requiredWidth(pageW).fillMaxHeight().align(Alignment.CenterStart).graphicsLayer { alpha = sstep(.4f, .95f, e) }) {
                if (sl != null) RulerSlider(sl, Modifier.fillMaxSize(), 58.dp, sdp(44f) + 6.dp + curveW)
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(if (sl != null) 58.dp else 52.dp).fillMaxHeight(), Alignment.Center) {
                        if (sl != null) {
                            val showNum = sl.def == null || modified
                            Crossfade(showNum, animationSpec = tween(160), label = "lead") { num ->
                                if (num) Text(sl.text(), color = if (modified) cs.primary else cs.onSurface, fontSize = ssp(15f), fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
                                else RailIcon(item, cs.onSurface, ring)
                            }
                        } else RailIcon(item, if (modified) cs.primary else cs.onSurface, ring)
                    }
                    if (sl != null) Spacer(Modifier.weight(1f))
                    else Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.control?.invoke(this)
                    }
                    if (sl != null && curveW.value > .5f) Box(Modifier.width(curveW).fillMaxHeight(), Alignment.Center) {
                        val fa = (curveW / sdp(46f)).coerceIn(0f, 1f)
                        Box(
                            Modifier.requiredSize(sdp(40f)).graphicsLayer { alpha = fa; scaleX = .6f + .4f * fa; scaleY = .6f + .4f * fa }
                                .clip(CircleShape).background(cs.primaryContainer).clickable { hap.tick(); curveCb?.invoke(lastSeg[0]) },
                            Alignment.Center,
                        ) { Ic(Icons.Rounded.ShowChart, tint = cs.onPrimaryContainer, size = sicon(22f)) }
                    }
                    Box(
                        Modifier.padding(end = 6.dp).size(sdp(44f)).clip(CircleShape).then(if (selected) Modifier.clickable(onClick = onCollapse) else Modifier),
                        Alignment.Center,
                    ) { Ic(Icons.Rounded.ChevronLeft, tint = cs.onSurface, size = sicon(26f)) }
                }
            }
            // capsule tetangga yang nongol di tepi: ketuk = pilih (tidak menyentuh kontrol di dalamnya)
            if (open && !selected) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { peek() } })
        }
    }
}

/* ---------- penggaris (slider) ---------- */

private class RulerGeo(val tv: Double, val kMax: Int, val kd: Float?)

/**
 * Penggaris bertikat gaya editor foto: garis tengah tetap, tikungan bergeser di bawahnya.
 * Tikungan antara titik default dan nilai sekarang berwarna primer. Haptik tiap tikungan, klik di titik default.
 */
@Composable
private fun RulerSlider(sl: RailSlider, modifier: Modifier, leftPad: Dp, rightPad: Dp) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val slS by rememberUpdatedState(sl)
    val value = sl.value()
    val vS by rememberUpdatedState(value)
    val g = remember(sl.min, sl.max, sl.step, sl.def) {
        val range = (sl.max - sl.min).coerceAtLeast(1e-9)
        val unit = if (sl.step > 0) sl.step else range / 100.0
        val steps = range / unit
        val mult = listOf(1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000).firstOrNull { steps / it <= 100.0 } ?: 20000
        val tv = unit * mult
        RulerGeo(tv, (range / tv).roundToInt().coerceAtLeast(1), sl.def?.let { ((it - sl.min) / tv).toFloat() })
    }
    var local by remember { mutableStateOf<Float?>(null) }
    val u = local ?: ((value - sl.min) / g.tv).toFloat().coerceIn(0f, g.kMax.toFloat())
    val modified = sl.def != null && abs(value - sl.def) > 1e-9
    val prim = cs.primary; val dim = cs.onSurfaceVariant; val line = cs.onSurface

    Canvas(modifier.pointerInput(g) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val s = slS
            val slop = viewConfiguration.touchSlop; val gapPx = TICK_GAP * density
            val uStart = ((vS - s.min) / g.tv).toFloat().coerceIn(0f, g.kMax.toFloat())
            var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = uStart.roundToInt(); var inDef = false
            fun push(x: Float) {
                var uu = (uStart - (x - d.position.x) / gapPx).coerceIn(0f, g.kMax.toFloat())
                var v = s.min + uu * g.tv
                val kd = g.kd
                if (kd != null && s.def != null && abs(uu - kd) < .3f) { uu = kd; v = s.def; if (!inDef) { inDef = true; hap.click() } } else inDef = false
                if (s.step > 0) v = (v / s.step).roundToInt() * s.step
                v = (Math.round(v * 1e6) / 1e6).coerceIn(s.min, s.max)
                val tk = uu.roundToInt(); if (tk != lastTick) { lastTick = tk; if (!inDef) hap.tick() }
                local = uu
                if (v != lastV) { lastV = v; s.onChange(v) }
            }
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) break
                val dx = ch.position.x - d.position.x; val dy = ch.position.y - d.position.y
                if (!claimed && !cancelled) {
                    if (abs(dx) > slop * .5f && abs(dx) >= abs(dy) * .8f) claimed = true
                    else if (abs(dy) > slop * 1.5f && abs(dy) > abs(dx) * 1.5f) cancelled = true
                }
                if (cancelled) break
                if (claimed) { push(ch.position.x); ch.consume() }
            }
            local = null; if (!cancelled && claimed) s.onEnd()
        }
    }) {
        val w = size.width; val h = size.height; val cx = w / 2f; val cy = h / 2f
        val gap = TICK_GAP.dp.toPx(); val lp = leftPad.toPx(); val rp = w - rightPad.toPx(); val fade = 22.dp.toPx()
        val kLo = max(0, floor(u - (cx - lp) / gap).toInt()); val kHi = min(g.kMax, ceil(u + (rp - cx) / gap).toInt())
        val kd = g.kd; val kdi = kd?.roundToInt()
        for (k in kLo..kHi) {
            val x = cx + (k - u) * gap
            val a = min((x - lp) / fade, (rp - x) / fade).coerceIn(0f, 1f)
            if (a <= 0f) continue
            val isDef = kdi != null && k == kdi
            val major = isDef || k % 5 == 0
            val th = (if (isDef) 24f else if (major) 19f else 12f).dp.toPx()
            val hl = modified && kd != null && k >= min(kd, u) - .01f && k <= max(kd, u) + .01f
            val col = if (hl) prim.copy(alpha = a) else dim.copy(alpha = a * (if (major) .75f else .45f))
            drawLine(col, Offset(x, cy - th / 2f), Offset(x, cy + th / 2f), (if (hl) 2.6f else if (major) 1.8f else 1.4f).dp.toPx(), StrokeCap.Round)
        }
        drawLine(if (modified) prim else line, Offset(cx, 0f), Offset(cx, h), 2.dp.toPx())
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
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        opts.forEach { (v, label) ->
            val on = v == value
            val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "sg-bg")
            val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "sg-fg")
            Box(Modifier.weight(1f).height(sdp(38f)).clip(RoundedCornerShape(19.dp)).background(bg).clickable { if (!on) { hap.tick(); onSel(v) } }, Alignment.Center) {
                Text(label, color = fg, fontSize = ssp(13f), fontWeight = FontWeight(650), maxLines = 1, softWrap = false)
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
