package id.dinduy.splice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * ColorPanel.kt — panel warna fill (solid / linear / radial).
 *   atas  : penampil warna morphing + hex yang bisa diketik, pipet, dan grup tombol (Palette · Custom)
 *   Palette : kisi nada; sentuh lalu geser untuk mencoba warna
 *   Custom  : bidang saturasi / terang + bilah rona
 * ===================================================================================== */

internal const val SHEET_COLOR_DP = SHEET_TOOL_DP + 110f

private enum class CTab(val label: String, val icon: ImageVector) {
    Palette("Palette", Sym.Palette), Custom("Custom", Sym.Tune)
}

private var lastColorTab = CTab.Palette

private fun hsv(h: Float, s: Float, v: Float, a: Int = 255) = android.graphics.Color.HSVToColor(a, floatArrayOf(h, s, v))

/** Palet 9 kolom x 4 baris: netral + 8 rona, dari lembut ke pekat. Baris kedua = PAL bawaan. */
private val SWATCHES: IntArray by lazy {
    val hues = doubleArrayOf(25.0, 75.0, 110.0, 150.0, 200.0, 255.0, 295.0, 345.0)
    val neutral = intArrayOf(-1, 0xFFC4C6CF.toInt(), 0xFF5E606A.toInt(), 0xFF000000.toInt())
    IntArray(36) { i ->
        val c = i % 9; val r = i / 9
        if (c == 0) neutral[r] else when (r) {
            0 -> oklch(.91, .06, hues[c - 1])
            1 -> PAL[c - 1]
            2 -> oklch(.56, .17, hues[c - 1])
            else -> oklch(.40, .11, hues[c - 1])
        }
    }
}

/** bentuk cookie (bergerigi lembut) untuk lup dan titik terpilih; [amp] 0 = lingkaran */
private fun cookie(c: Offset, r: Float, amp: Float, rot: Float): Path {
    val p = Path(); val n = 72
    for (i in 0 until n) {
        val a = i * 2f * PI.toFloat() / n
        val rr = r * (1f + amp * cos(9f * a))
        val x = c.x + rr * cos(a + rot); val y = c.y + rr * sin(a + rot)
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close(); return p
}

@Composable
internal fun ColorPanel(ed: EditorState, id: String, fid: String) {
    val c0 = ed.clipOf(id) ?: return
    val v = viewOf(c0); val f = findFill(v, fid) ?: return
    val grad = f.kind != "solid" && f.stops.size >= 2
    val gk = "$id#g$fid"
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    val now = fillNow(v, f, tl)
    fun posOf(s: GStop) = valOf(v, "f:$fid:${s.id}:p", tl).toFloat().coerceIn(0f, 1f)
    val sorted = if (grad) f.stops.sortedBy { posOf(it) } else emptyList()
    fun colOf(s: GStop) = now?.colors?.getOrNull(sorted.indexOfFirst { it.id == s.id }) ?: s.color
    val stop = if (!grad) null else f.stops.firstOrNull { it.id == paintSel[gk] } ?: sorted.first()
    val col = if (stop != null) colOf(stop) else now?.colors?.firstOrNull() ?: f.color

    var tab by remember(fid) { mutableStateOf(lastColorTab) }
    DisposableEffect(Unit) { onDispose { ed.eyedrop = null } }

    // HSV disimpan sendiri supaya rona tidak hilang saat pekat / terang nol
    val h = remember(fid, stop?.id) { FloatArray(3).also { android.graphics.Color.colorToHSV(col, it) } }
    val seen = remember(fid, stop?.id) { intArrayOf(col) }
    var hsvTick by remember { mutableIntStateOf(0) }
    if (seen[0] != col) { seen[0] = col; android.graphics.Color.colorToHSV(col, h) }
    val alpha = col ushr 24

    fun put(next: Int) {
        writeColor(ed, id, fid, next, stop?.id)
        seen[0] = next
    }
    fun putRgb(rgb: Int) { val next = (alpha shl 24) or (rgb and 0xFFFFFF); android.graphics.Color.colorToHSV(next, h); hsvTick++; put(next) }
    fun putHsv() { hsvTick++; put(hsv(h[0], h[1], h[2], alpha)) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)) {
        ColorHeader(col, if (stop == null) "Solid fill" else "Stop ${sorted.indexOfFirst { it.id == stop.id } + 1} of ${sorted.size}", tab,
            onHex = { rgb -> putRgb(rgb) }, onHexDone = { ed.commit() },
            onDrop = {
                ed.hap.click()
                ed.eyedrop = if (ed.eyedrop != null) null else Eyedrop(col) { picked -> putRgb(picked); ed.commit() }
            },
        ) { tab = it; lastColorTab = it; ed.hap.tick() }
        if (grad) Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Box(Modifier.weight(1f).padding(end = 6.dp)) { StopBar(ed, id, fid, gk, sorted.map { Triple(it.id, posOf(it), colOf(it)) }, stop?.id) }
            ActionKey(Sym.SwapHoriz, true, first = true) {
                ensure(ed, id); ed.setProps(id, sorted.map { "f:$fid:${it.id}:p" to (1.0 - posOf(it)) }); ed.commit(); ed.hap.click()
            }
            ActionKey(Sym.Delete, sorted.size > 2, last = true) { if (stop != null) dropStop(ed, id, fid, gk, stop.id) }
        }
        AnimatedContent(
            tab, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp), label = "color-tab",
            transitionSpec = {
                val d = if (targetState.ordinal > initialState.ordinal) 1 else -1
                (slideInHorizontally(spring(.82f, 420f)) { d * it / 3 } + fadeIn(tween(200, 50))) togetherWith
                    (slideOutHorizontally(spring(1f, 500f)) { -d * it / 3 } + fadeOut(tween(90)))
            },
        ) { t ->
            when (t) {
                CTab.Palette -> SwatchGrid(col, { putRgb(it) }) { ed.commit() }
                CTab.Custom -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    hsvTick.let { _ ->
                        SvField(h[0], h[1], h[2], col, Modifier.weight(1f).fillMaxWidth(), { s, va -> h[1] = s; h[2] = va; putHsv() }) { ed.commit() }
                        HueBar(h[0], { h[0] = it; putHsv() }) { ed.commit() }
                    }
                }
            }
        }
    }
}

/* ---------------- kepala: penampil warna + hex + pipet + grup tombol ---------------- */

@Composable
private fun ColorHeader(col: Int, sub: String, tab: CTab, onHex: (Int) -> Unit, onHexDone: () -> Unit, onDrop: () -> Unit, onTab: (CTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val hex = String.format(java.util.Locale.US, "%06X", col and 0xFFFFFF)
    var typing by remember { mutableStateOf(false) }
    // bila keyboard menutupi baris ini, baris diangkat sebatas yang perlu
    val bottom = remember { floatArrayOf(0f) }
    val ime = WindowInsets.ime; val d = LocalDensity.current; val rootH = LocalView.current.rootView.height
    Row(
        Modifier.fillMaxWidth().height(48.dp).zIndex(1f).onGloballyPositioned { bottom[0] = it.positionInWindow().y + it.size.height }
            .graphicsLayer { translationY = if (typing) -max(0f, bottom[0] + 8.dp.toPx() - (rootH - ime.getBottom(d))) else 0f }
            .background(cs.surface),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MorphSwatch(col, Modifier.size(44.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            fun parse(t: String): Int? = when (t.length) {
                6 -> t.toIntOrNull(16)
                3 -> t.map { "$it$it" }.joinToString("").toIntOrNull(16)
                else -> null
            }
            TypedValue(
                hex, 64.dp, TextStyle(fontFamily = UiFont, fontSize = 15.sp, fontWeight = FontWeight(800)), prefix = "#",
                clean = { s -> s.uppercase().filter { it in "0123456789ABCDEF" }.takeLast(6) },
                onType = { t -> if (t.length == 6) parse(t)?.let(onHex) },
                onDone = { t -> parse(t)?.let { onHex(it); onHexDone() } },
                onFocus = { typing = it },
            )
            Text(sub, color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight(600), maxLines = 1, softWrap = false)
        }
        Box(Modifier.size(40.dp).melar().clip(CircleShape).background(cs.surfaceContainerHigh).clickable(onClick = onDrop), Alignment.Center) {
            Ic(Sym.Colorize, tint = cs.onSurface, size = 20.dp)
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            CTab.entries.forEachIndexed { i, t ->
                val on = t == tab
                val inner by animateDpAsState(if (on) 20.dp else 6.dp, spring(.6f, 500f), label = "seg-r")
                val width by animateDpAsState(if (on) 94.dp else 44.dp, spring(.62f, 480f), label = "seg-w")
                val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(180), label = "seg-bg")
                val l = if (i == 0) 20.dp else inner.coerceAtLeast(0.dp); val r = if (i == CTab.entries.lastIndex) 20.dp else inner.coerceAtLeast(0.dp)
                Box(Modifier.width(width).height(40.dp).melar().clip(RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r))
                    .background(bg).clickable { onTab(t) }, Alignment.Center) {
                    val fg = if (on) cs.onPrimary else cs.onSurfaceVariant
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Ic(t.icon, tint = fg, size = 20.dp)
                        AnimatedVisibility(on) {
                            Text(t.label, Modifier.padding(start = 6.dp), color = fg, fontSize = 13.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/* ---------------- Palette ---------------- */

@Composable
private fun SwatchGrid(cur: Int, onPick: (Int) -> Unit, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    val sel = SWATCHES.indexOfFirst { it and 0xFFFFFF == cur and 0xFFFFFF }
    var last by remember { mutableIntStateOf(sel) }; var prev by remember { mutableIntStateOf(-1) }
    val grow = remember { Animatable(1f) }
    LaunchedEffect(sel) { if (sel != last) { prev = last; last = sel; grow.snapTo(0f); grow.animateTo(1f, spring(.4f, 520f)) } }
    // gelombang masuk diagonal
    val intro = remember { Animatable(if (m.reduced) 1f else 0f) }
    LaunchedEffect(Unit) { intro.animateTo(1f, tween(460, easing = LinearEasing)) }
    val pick by rememberUpdatedState(onPick); val done by rememberUpdatedState(onDone)
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown()
            fun at(p: Offset): Int {
                val ch = min(size.height / 4f, size.width / 9f * 1.3f); val top = (size.height - ch * 4) / 2f
                val c = (p.x / (size.width / 9f)).toInt().coerceIn(0, 8); val r = ((p.y - top) / ch).toInt().coerceIn(0, 3)
                return r * 9 + c
            }
            var i = at(d.position); d.consume(); pick(SWATCHES[i]); hap.tick()
            while (true) {
                val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                if (!e.pressed) { e.consume(); break }
                val n = at(e.position); e.consume()
                if (n != i) { i = n; pick(SWATCHES[i]); hap.tick() }
            }
            done()
        }
    }) {
        val cw = size.width / 9f; val ch = min(size.height / 4f, cw * 1.3f); val top = (size.height - ch * 4) / 2f
        val rad = min(cw, ch) * .39f
        for (i in 0 until 36) {
            val c = i % 9; val r = i / 9
            val k = when (i) { last -> grow.value; prev -> 1f - grow.value.coerceIn(0f, 1f); else -> 0f }
            val a = ((intro.value * 460f - (c + r) * 24f) / 200f).coerceIn(0f, 1f)
            val appear = 1f + 2.4f * (a - 1f).pow(3) + 1.4f * (a - 1f).pow(2)   // sedikit melewati lalu duduk
            if (appear <= .02f) continue
            val o = Offset(cw * (c + .5f), top + ch * (r + .5f))
            val path = cookie(o, rad * (1f + .14f * k) * appear, .1f * k.coerceIn(0f, 1f), k * .6f)
            drawPath(path, Color(SWATCHES[i]))
            drawPath(path, cs.onSurface.copy(alpha = .13f), style = Stroke(1.dp.toPx()))
            if (k > .02f) drawCircle(cs.primary.copy(alpha = k.coerceIn(0f, 1f)), rad * (1f + .14f * k) + 4.dp.toPx(), o, style = Stroke(2.5.dp.toPx()))
        }
    }
}

/* ---------------- Custom ---------------- */

@Composable
internal fun SvField(hue: Float, s: Float, va: Float, col: Int, modifier: Modifier, onChange: (Float, Float) -> Unit, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    var down by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (down) 1f else 0f, spring(.55f, 520f), label = "sv-press")
    Box(modifier) {
        Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).pointerInput(Unit) {
            awaitEachGesture {
                val d = awaitFirstDown()
                val pad = 18.dp.toPx()
                fun push(p: Offset) = change(((p.x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f), 1f - ((p.y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f))
                d.consume(); down = true; hap.tick(); push(d.position)
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!e.pressed) { e.consume(); break }
                    push(e.position); e.consume()
                }
                down = false; done()
            }
        }) {
            drawRect(Brush.horizontalGradient(listOf(Color.White, Color(hsv(hue, 1f, 1f)))))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        }
        // gagang + lup digambar di lapisan tanpa potong: lup boleh keluar bidang
        Canvas(Modifier.fillMaxSize()) {
            val pad = 18.dp.toPx()
            val o = Offset(pad + s.coerceIn(0f, 1f) * (size.width - 2 * pad), pad + (1f - va.coerceIn(0f, 1f)) * (size.height - 2 * pad))
            val color = Color(col or (0xFF shl 24))
            val r = (12f + 2f * press).dp.toPx()
            drawCircle(Color.Black.copy(alpha = .28f), r + 2.dp.toPx(), o)
            drawCircle(Color.White, r, o); drawCircle(color, r - 3.5.dp.toPx(), o)
            val k = press.coerceAtLeast(0f)
            if (k > .02f) {
                val up = if (o.y < 70.dp.toPx()) -1f else 1f
                val at = Offset(o.x, o.y - up * 52.dp.toPx() * k)
                val path = cookie(at, 24.dp.toPx() * k, .07f, hue / 60f)
                drawPath(path, cs.surface, style = Stroke(9.dp.toPx()))
                drawPath(path, color)
            }
        }
    }
}

@Composable
internal fun HueBar(hue: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    var down by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (down) 1f else 0f, spring(.5f, 600f), label = "hue-press")
    val rainbow = remember { (0..6).map { Color(hsv(it * 60f, 1f, 1f)) } }
    Canvas(Modifier.fillMaxWidth().height(40.dp).pointerInput(Unit) {
        awaitEachGesture {
            val d = awaitFirstDown()
            val pad = 16.dp.toPx()
            fun push(x: Float) = change(((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f) * 359.9f)
            d.consume(); down = true; hap.tick(); push(d.position.x)
            while (true) {
                val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                if (!e.pressed) { e.consume(); break }
                push(e.position.x); e.consume()
            }
            down = false; done()
        }
    }) {
        val pad = 16.dp.toPx(); val th = 28.dp.toPx(); val cy = size.height / 2f
        drawRoundRect(Brush.horizontalGradient(rainbow, startX = pad, endX = size.width - pad), Offset(0f, cy - th / 2), Size(size.width, th), CornerRadius(th / 2))
        val x = pad + hue / 360f * (size.width - 2 * pad)
        val w = (8f - 3f * press).dp.toPx(); val hh = (40f + 6f * press).dp.toPx()
        drawRoundRect(cs.surface, Offset(x - w / 2 - 4.dp.toPx(), cy - hh / 2), Size(w + 8.dp.toPx(), hh), CornerRadius(w))
        drawRoundRect(cs.onSurface, Offset(x - w / 2, cy - hh / 2), Size(w, hh), CornerRadius(w / 2))
    }
}

/* ---------------- titik warna ---------------- */

private fun DrawScope.pin(o: Offset, color: Color, k: Float, ring: Color) {
    val r = (11f + 4f * k).dp.toPx()
    drawCircle(Color.Black.copy(alpha = .25f), r + 1.5.dp.toPx(), o + Offset(0f, 1.dp.toPx()))
    drawCircle(Color.White, r, o)
    drawCircle(color, r - 3.5.dp.toPx(), o)
    if (k > .02f) drawCircle(ring.copy(alpha = k.coerceIn(0f, 1f)), r + 2.5.dp.toPx(), o, style = Stroke(2.5.dp.toPx()))
}

private fun addStopAt(ed: EditorState, id: String, fid: String, gk: String, pos: Float) {
    ensure(ed, id)
    var nid: String? = null
    ed.modify(id) { cl -> val (nc, n) = addStop(cl, fid, pos.toDouble()); nid = n; nc }
    val n = nid
    if (n != null) { paintSel[gk] = n; ed.commit(); ed.hap.confirm() } else Toasts.show("Maximum 8 color stops")
}

private fun dropStop(ed: EditorState, id: String, fid: String, gk: String, sid: String) {
    ensure(ed, id)
    ed.modify(id) { removeStop(it, fid, sid) }; paintSel.remove(gk); ed.commit(); ed.hap.click()
}

/** Bilah gradasi untuk tab Palette / Custom: ketuk titik = pilih, geser = pindah, ketuk kosong = titik baru. */
@Composable
private fun StopBar(ed: EditorState, id: String, fid: String, gk: String, stops: List<Triple<String, Float, Int>>, sel: String?) {
    val cs = MaterialTheme.colorScheme
    val cur by rememberUpdatedState(stops)
    if (stops.size < 2) return
    Canvas(Modifier.fillMaxWidth().height(36.dp).pointerInput(id, fid) {
        awaitEachGesture {
            val d = awaitFirstDown()
            val pad = 18.dp.toPx(); val track = size.width - 2 * pad
            val hit = cur.minByOrNull { abs(pad + it.second * track - d.position.x) }?.takeIf { abs(pad + it.second * track - d.position.x) < 24.dp.toPx() }
            if (hit != null) { paintSel[gk] = hit.first; ed.hap.tick() }
            var moved = false; var up = false
            while (true) {
                val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                if (!e.pressed) { up = true; e.consume(); break }
                if (!moved && abs(e.position.x - d.position.x) > viewConfiguration.touchSlop) moved = true
                if (moved && hit != null) { ensure(ed, id); ed.setProp(id, "f:$fid:${hit.first}:p", ((e.position.x - pad) / track).coerceIn(0f, 1f).toDouble()); e.consume() }
            }
            if (hit != null && moved) ed.commit()
            else if (hit == null && up && !moved) addStopAt(ed, id, fid, gk, ((d.position.x - pad) / track).coerceIn(0f, 1f))
        }
    }) {
        val pad = 18.dp.toPx(); val track = size.width - 2 * pad
        val brush = Brush.horizontalGradient(*stops.map { it.second to Color(it.third) }.toTypedArray(), startX = pad, endX = size.width - pad)
        val th = 24.dp.toPx()
        drawRoundRect(brush, Offset(0f, (size.height - th) / 2), Size(size.width, th), CornerRadius(th / 2))
        stops.forEach { pin(Offset(pad + it.second * track, size.height / 2), Color(it.third), if (it.first == sel) 1f else 0f, cs.primary) }
    }
}

@Composable
private fun ActionKey(icon: ImageVector, enabled: Boolean, first: Boolean = false, last: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val a = if (first) 18.dp else 6.dp; val b = if (last) 18.dp else 6.dp
    val alpha by animateFloatAsState(if (enabled) 1f else .35f, tween(160), label = "key-a")
    Box(Modifier.width(40.dp).height(36.dp).melar().clip(RoundedCornerShape(topStart = a, bottomStart = a, topEnd = b, bottomEnd = b))
        .background(cs.surfaceContainerHigh).clickable(enabled = enabled, onClick = onClick), Alignment.Center) {
        Ic(icon, tint = cs.onSurface.copy(alpha = alpha), size = 18.dp)
    }
}
