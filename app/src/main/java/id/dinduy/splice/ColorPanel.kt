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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * ColorPanel.kt — panel warna fill (solid / linear / radial).
 *   atas  : pratinjau "cookie" + hex, dan grup tombol tersambung (Angle|Center · Palette · Custom)
 *   Palette : kisi nada; sentuh lalu geser untuk mencoba warna
 *   Custom  : bidang saturasi / terang + bilah rona
 *   Angle   : (linear) putar arah dan geser titik warna langsung di kanvas
 *   Center  : (radial) pindahkan pusat, tarik cincin radius, titik warna di garis radius
 * ===================================================================================== */

internal const val SHEET_COLOR_DP = SHEET_TOOL_DP + 110f

private enum class CTab(val label: String, val icon: ImageVector) {
    Shape("Angle", Sym.Gradient), Palette("Palette", Sym.Palette), Custom("Custom", Sym.Tune)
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

/** bentuk cookie (bergerigi lembut); [amp] 0 = lingkaran */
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
internal fun ColorPanel(ed: EditorState, id: String, fid: String, shapeFirst: Boolean) {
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

    var tab by remember(fid) { mutableStateOf(if (shapeFirst && grad) CTab.Shape else lastColorTab) }
    if (tab == CTab.Shape && !grad) tab = CTab.Palette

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

    val tabs = if (grad) CTab.entries.toList() else listOf(CTab.Palette, CTab.Custom)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)) {
        ColorHeader(col, if (stop == null) "Solid fill" else "Stop ${sorted.indexOfFirst { it.id == stop.id } + 1} of ${sorted.size}",
            tabs, tab, if (f.kind == "radial") "Center" else "Angle") { tab = it; if (it != CTab.Shape) lastColorTab = it; ed.hap.tick() }
        AnimatedVisibility(grad && tab != CTab.Shape) {
            StopBar(ed, id, fid, gk, sorted.map { Triple(it.id, posOf(it), colOf(it)) }, stop?.id)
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
                CTab.Shape -> GradientStage(ed, id, fid, gk)
            }
        }
    }
}

/* ---------------- kepala: cookie + hex + grup tombol ---------------- */

@Composable
private fun ColorHeader(col: Int, sub: String, tabs: List<CTab>, tab: CTab, shapeLabel: String, onTab: (CTab) -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val shown by animateColorAsState(Color(col or (0xFF shl 24)), tween(120), label = "hdr-c")
    val hue = remember(col) { FloatArray(3).also { android.graphics.Color.colorToHSV(col, it) }[0] }
    // cookie berputar mengikuti rona: tenang, tapi terasa hidup saat digeser
    val rot by animateFloatAsState(hue / 120f, spring(.7f, 220f), label = "hdr-r")
    val pop = remember { Animatable(1f) }
    LaunchedEffect(tab, sub) { if (!m.reduced) { pop.snapTo(.82f); pop.animateTo(1f, spring(.35f, 480f)) } }
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(44.dp)) {
            val r = size.minDimension / 2f / 1.1f * pop.value
            val path = cookie(center, r, .075f, rot)
            drawPath(path, shown)
            drawPath(path, cs.onSurface.copy(alpha = .18f), style = Stroke(1.dp.toPx()))
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text("#" + String.format(java.util.Locale.US, "%06X", col and 0xFFFFFF), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
            Text(sub, color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight(600), maxLines = 1, softWrap = false)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            tabs.forEachIndexed { i, t ->
                val on = t == tab
                val inner by animateDpAsState(if (on) 20.dp else 6.dp, spring(.6f, 500f), label = "seg-r")
                val width by animateDpAsState(if (on) 94.dp else 44.dp, spring(.62f, 480f), label = "seg-w")
                val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(180), label = "seg-bg")
                val l = if (i == 0) 20.dp else inner.coerceAtLeast(0.dp); val r = if (i == tabs.lastIndex) 20.dp else inner.coerceAtLeast(0.dp)
                Box(Modifier.width(width).height(40.dp).melar().clip(RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r))
                    .background(bg).clickable { onTab(t) }, Alignment.Center) {
                    val fg = if (on) cs.onPrimary else cs.onSurfaceVariant
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Ic(t.icon, tint = fg, size = 20.dp)
                        AnimatedVisibility(on) {
                            Text(if (t == CTab.Shape) shapeLabel else t.label, Modifier.padding(start = 6.dp), color = fg, fontSize = 13.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false)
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
private fun SvField(hue: Float, s: Float, va: Float, col: Int, modifier: Modifier, onChange: (Float, Float) -> Unit, onDone: () -> Unit) {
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
private fun HueBar(hue: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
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
    Canvas(Modifier.padding(top = 6.dp).fillMaxWidth().height(36.dp).pointerInput(id, fid) {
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

/* ---------------- kanvas gradasi: linear & radial ---------------- */

private class GState(
    val radial: Boolean, val ang: Float, val cx: Float, val cy: Float, val rad: Float,
    val stops: List<Triple<String, Float, Int>>, val sel: String,
)

/** Geometri kanvas, dipakai bersama oleh gambar dan sentuhan. Rumus gradasinya sama persis dengan renderer. */
private class GGeo(val art: Rect, g: GState, knobSide: Float, private val gap: Float, private val w: Float, private val h: Float) {
    val radial = g.radial
    val dir = Offset(cos(Math.toRadians(g.ang.toDouble())).toFloat(), sin(Math.toRadians(g.ang.toDouble())).toFloat())
    val half = (abs(dir.x) * art.width + abs(dir.y) * art.height) / 2f
    val a = art.center - dir * half
    val b = art.center + dir * half
    val center = Offset(art.left + g.cx * art.width, art.top + g.cy * art.height)
    val radius = max(1f, g.rad * max(art.width, art.height))
    private fun inside(p: Offset) = Offset(p.x.coerceIn(gap, w - gap), p.y.coerceIn(gap, h - gap))
    /** gagang putar (linear) / gagang radius (radial) */
    val knob = if (g.radial) inside(center + Offset(radius * knobSide, 0f)) else inside(b + dir * (gap * 1.7f))
    fun pinAt(p: Float, drop: Float): Offset = if (radial) inside(center + Offset((knob.x - center.x) * p, drop)) else inside(a + (b - a) * p)
    fun project(t: Offset): Float = if (radial) ((t.x - center.x) / (knob.x - center.x).let { if (abs(it) < 1f) 1f else it }).coerceIn(0f, 1f)
        else { val ab = b - a; (((t - a).x * ab.x + (t - a).y * ab.y) / max(1f, ab.x * ab.x + ab.y * ab.y)).coerceIn(0f, 1f) }
}

@Composable
private fun GradientStage(ed: EditorState, id: String, fid: String, gk: String) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    fun read(): GState? {
        val c = ed.clipOf(id) ?: return null
        val v = viewOf(c); val f = findFill(v, fid) ?: return null
        if (f.kind == "solid" || f.stops.size < 2) return null
        val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
        fun at(k: String) = valOf(v, "f:$fid:$k", tl).toFloat()
        val now = fillNow(v, f, tl)
        val s = f.stops.sortedBy { at("${it.id}:p") }
        val list = s.mapIndexed { i, st -> Triple(st.id, at("${st.id}:p").coerceIn(0f, 1f), now?.colors?.getOrNull(i) ?: st.color) }
        return GState(f.kind == "radial", at("a"), at("cx"), at("cy"), at("rad"), list, list.firstOrNull { it.first == paintSel[gk] }?.first ?: list.first().first)
    }
    val g = read() ?: return

    // rasio bidang mengikuti objek aslinya (dibatasi supaya tetap enak disentuh)
    val aspect = remember(id) {
        ed.layerOf(id)?.let { l ->
            val box = FloatArray(8); ed.painter.frameOf(l, ed.project.canvas.w.toFloat(), ed.project.canvas.h.toFloat(), box)
            ((box[2] - box[0]) / max(1f, box[3] - box[1])).coerceIn(.8f, 2.4f)
        } ?: 1.6f
    }
    fun artOf(w: Float, h: Float, mx: Float, my: Float): Rect {
        val mw = w - 2 * mx; val mh = h - 2 * my
        val aw = min(mw, mh * aspect); val ah = aw / aspect
        return Rect((w - aw) / 2f, (h - ah) / 2f, (w + aw) / 2f, (h + ah) / 2f)
    }
    // garis radius berayun ke sisi yang lapang
    val side by animateFloatAsState(if (g.cx <= .55f) 1f else -1f, spring(.7f, 260f), label = "g-side")
    var held by remember { mutableStateOf(0) }   // 0 tidak, 1 titik, 2 putar / radius, 3 pusat
    val press by animateFloatAsState(if (held != 0) 1f else 0f, spring(.5f, 520f), label = "g-press")
    val selPop = remember { Animatable(1f) }
    LaunchedEffect(g.sel) { selPop.snapTo(0f); selPop.animateTo(1f, spring(.4f, 500f)) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainer).pointerInput(id, fid) {
            awaitEachGesture {
                val d = awaitFirstDown()
                val s0 = read() ?: return@awaitEachGesture
                val art = artOf(size.width.toFloat(), size.height.toFloat(), 40.dp.toPx(), 30.dp.toPx())
                val gap = 18.dp.toPx(); val drop = 24.dp.toPx()
                val geo = GGeo(art, s0, if (s0.cx <= .55f) 1f else -1f, gap, size.width.toFloat(), size.height.toFloat())
                val t0 = d.position
                val pinHit = s0.stops.minByOrNull { (geo.pinAt(it.second, drop) - t0).getDistance() }
                    ?.takeIf { (geo.pinAt(it.second, drop) - t0).getDistance() < 24.dp.toPx() }
                val dc = (t0 - geo.center).getDistance()
                val mode = when {
                    pinHit != null && (t0 - geo.knob).getDistance() > (t0 - geo.pinAt(pinHit.second, drop)).getDistance() -> 1
                    !s0.radial -> 2
                    (t0 - geo.knob).getDistance() < 28.dp.toPx() || abs(dc - geo.radius) < 20.dp.toPx() || dc > geo.radius -> 2
                    else -> 3
                }
                d.consume()
                if (mode == 1) { paintSel[gk] = pinHit!!.first; hap.tick() }
                held = mode
                var moved = false; var up = false
                var raw = s0.ang
                var lastA = atan2(t0.y - art.center.y, t0.x - art.center.x)
                var snapped = false
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!e.pressed) { up = true; e.consume(); break }
                    val t = e.position; e.consume()
                    if (!moved) { if ((t - t0).getDistance() <= viewConfiguration.touchSlop) continue; moved = true; ensure(ed, id) }
                    if (mode == 1) {
                        ed.setProp(id, "f:$fid:${pinHit!!.first}:p", geo.project(t).toDouble())
                    } else if (mode == 2 && !s0.radial) {
                        val now = atan2(t.y - art.center.y, t.x - art.center.x)
                        var delta = Math.toDegrees((now - lastA).toDouble()).toFloat()
                        if (delta > 180f) delta -= 360f else if (delta < -180f) delta += 360f
                        lastA = now; raw = (raw + delta).coerceIn(-360f, 360f)
                        val near = (raw / 45f).roundToInt() * 45f
                        val on = abs(raw - near) < 4f
                        if (on && !snapped) hap.snap()
                        snapped = on
                        ed.setProp(id, "f:$fid:a", (if (on) near else raw).toDouble())
                    } else if (mode == 2) {
                        val r = ((t - geo.center).getDistance() / max(art.width, art.height)).coerceIn(.05f, 1.5f)
                        ed.setProp(id, "f:$fid:rad", r.toDouble())
                    } else {
                        var nx = (s0.cx + (t.x - t0.x) / art.width).coerceIn(0f, 1f)
                        var ny = (s0.cy + (t.y - t0.y) / art.height).coerceIn(0f, 1f)
                        val onX = abs(nx - .5f) < .03f; val onY = abs(ny - .5f) < .03f
                        if (onX) nx = .5f
                        if (onY) ny = .5f
                        if (onX && onY && !snapped) hap.snap()
                        snapped = onX && onY
                        ed.setProps(id, listOf("f:$fid:cx" to nx.toDouble(), "f:$fid:cy" to ny.toDouble()))
                    }
                }
                held = 0
                if (moved) ed.commit()
                else if (up && mode != 1) {
                    // ketuk di garis = titik warna baru di posisi itu
                    val p = geo.project(t0)
                    val onLine = (geo.pinAt(p, 0f) - t0).getDistance() < 18.dp.toPx()
                    if (onLine) addStopAt(ed, id, fid, gk, p)
                }
            }
        }) {
            val art = artOf(size.width, size.height, 40.dp.toPx(), 30.dp.toPx())
            val gap = 18.dp.toPx(); val drop = 24.dp.toPx()
            val geo = GGeo(art, g, side, gap, size.width, size.height)
            val colors = g.stops.map { it.second to Color(it.third) }.toTypedArray()
            val brush = if (g.radial) Brush.radialGradient(*colors, center = geo.center, radius = geo.radius)
                else Brush.linearGradient(*colors, start = geo.a, end = geo.b)
            val cr = 20.dp.toPx()
            val shape = Path().apply { addRoundRect(RoundRect(art, CornerRadius(cr))) }
            clipPath(shape) { drawRect(brush, art.topLeft, art.size) }
            drawPath(shape, cs.onSurface.copy(alpha = .14f), style = Stroke(1.dp.toPx()))
            val shade = Color.Black.copy(alpha = .3f)
            fun line(p: Offset, q: Offset) {
                drawLine(shade, p, q, 5.dp.toPx(), StrokeCap.Round); drawLine(Color.White, p, q, 2.5.dp.toPx(), StrokeCap.Round)
            }
            if (g.radial) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 7.dp.toPx()))
                val thick = (2f + 1.5f * (if (held == 2) press else 0f)).dp.toPx()
                drawCircle(shade, geo.radius, geo.center, style = Stroke(thick + 2.dp.toPx(), pathEffect = dash))
                drawCircle(Color.White, geo.radius, geo.center, style = Stroke(thick, pathEffect = dash))
                line(geo.center, geo.knob)
                // pusat
                val pr = (9f + 3f * (if (held == 3) press else 0f)).dp.toPx()
                drawCircle(shade, pr + 2.dp.toPx(), geo.center)
                drawCircle(Color.White, pr, geo.center)
                drawCircle(cs.primary, pr * .45f, geo.center)
            } else {
                line(geo.a, geo.b); line(geo.b, geo.knob)
                drawCircle(Color.White, 3.5.dp.toPx(), art.center)
            }
            g.stops.forEach {
                val on = it.first == g.sel
                val o = geo.pinAt(it.second, drop)
                if (g.radial) line(geo.pinAt(it.second, 0f), o)
                pin(o, Color(it.third), if (on) selPop.value + (if (held == 1) press * .5f else 0f) else 0f, cs.primary)
            }
            // gagang putar / radius: cookie yang membesar saat dipegang
            val kr = (13f + 4f * (if (held == 2) press else 0f)).dp.toPx()
            val knob = cookie(geo.knob, kr, .09f, Math.toRadians(if (g.radial) (g.rad * 180f).toDouble() else g.ang.toDouble()).toFloat())
            drawPath(knob, Color.White, style = Stroke(4.dp.toPx()))
            drawPath(knob, cs.primary)
            drawCircle(cs.onPrimary, 3.dp.toPx(), geo.knob)
        }
        GradientActions(ed, id, fid, gk, g)
    }
}

@Composable
private fun GradientActions(ed: EditorState, id: String, fid: String, gk: String, g: GState) {
    val cs = MaterialTheme.colorScheme
    val tl = ed.clipOf(id)?.let { (ed.tc - it.start).coerceIn(0.0, it.dur) } ?: 0.0
    // kurva gerak tetap bisa diatur bila sudut / pusat / radius sedang di antara dua keyframe
    val curve = (if (g.radial) listOf("rad", "cx", "cy") else listOf("a")).firstNotNullOfOrNull { k ->
        val key = "f:$fid:$k"; val c = ed.clipOf(id); val seg = if (c == null) -1 else segAt(c, key, tl)
        if (seg >= 0) key to seg else null
    }
    fun edit(kv: List<Pair<String, Double>>) { ensure(ed, id); ed.setProps(id, kv); ed.commit(); ed.hap.click() }
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp, topEnd = 8.dp, bottomEnd = 8.dp))
            .background(cs.secondaryContainer).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (g.radial) "Radius" else "Angle", color = cs.onSecondaryContainer.copy(alpha = .75f), fontSize = 12.sp, fontWeight = FontWeight(700), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(if (g.radial) "${(g.rad * 100).roundToInt()}%" else "${g.ang.roundToInt()}°", color = cs.onSecondaryContainer, fontSize = 18.sp, fontWeight = FontWeight(800), maxLines = 1, softWrap = false)
        }
        if (curve != null) ActionKey(Sym.ShowChart, true) { openCurve(ed, id, curve.first, curve.second) }
        if (g.radial) ActionKey(Sym.FilterCenterFocus, abs(g.cx - .5f) > .001f || abs(g.cy - .5f) > .001f) { edit(listOf("f:$fid:cx" to .5, "f:$fid:cy" to .5)) }
        else ActionKey(Sym.RotateRight, true) {
            val next = ((g.ang / 45f).roundToInt() * 45 + 45).let { if (it > 360) it - 360 else it }
            edit(listOf("f:$fid:a" to next.toDouble()))
        }
        ActionKey(Sym.SwapHoriz, true) { edit(g.stops.map { "f:$fid:${it.first}:p" to (1.0 - it.second) }) }
        ActionKey(Sym.Add, g.stops.size < 8) {
            // di tengah celah terlebar
            var at = .5f; var wide = -1f
            for (i in 0 until g.stops.size - 1) { val w = g.stops[i + 1].second - g.stops[i].second; if (w > wide) { wide = w; at = g.stops[i].second + w / 2 } }
            addStopAt(ed, id, fid, gk, at)
        }
        ActionKey(Sym.Delete, g.stops.size > 2, last = true) { dropStop(ed, id, fid, gk, g.sel) }
    }
}

@Composable
private fun ActionKey(icon: ImageVector, enabled: Boolean, last: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp, topEnd = if (last) 22.dp else 8.dp, bottomEnd = if (last) 22.dp else 8.dp)
    val alpha by animateFloatAsState(if (enabled) 1f else .35f, tween(160), label = "key-a")
    Box(Modifier.width(44.dp).fillMaxHeight().melar().clip(shape).background(cs.surfaceContainerHigh).clickable(enabled = enabled, onClick = onClick), Alignment.Center) {
        Ic(icon, tint = cs.onSurface.copy(alpha = alpha), size = 20.dp)
    }
}
