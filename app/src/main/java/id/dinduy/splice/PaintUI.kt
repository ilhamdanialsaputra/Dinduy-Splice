package id.dinduy.splice

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/* =====================================================================================
 * PaintUI.kt — kontrol inspektur untuk teks kaya dan shape berlapis, SATU bahasa dengan rel properti lain (Rail.kt):
 *   Teks  : Align, Spacing, Lines, Style (Fill / Outline / Shadow), Animate, Curve.
 *   Shape : Paint (daftar Fill + Stroke, tambah / hapus / urutan), jenis fill, gradient bar dengan titik warna, sudut / pusat, opacity,
 *           lebar / cap / join / dash stroke. Titik vektor: lihat VecUI.kt.
 * Semua nilai keyable ditulis lewat ed.setProp (auto-keyframe, kurva Motion curve, undo) — sama dengan x / y / s / r / o.
 * Data kaya dibuat malas ([viewOf] untuk tampilan, [ensure] saat menulis): klip yang tidak disentuh tetap persis seperti proyek lama.
 * ===================================================================================== */

/** Pilihan paint yang sedang diedit per klip: "<id>#s" -> id fill / stroke (shape); "<id>#t" -> fill | stroke | shadow (teks); "<id>#g" -> id titik gradient. */
internal val paintSel = mutableStateMapOf<String, String>()

/** Salinan klip dengan data kaya sudah ada (virtual -> nyata). Murni; id tetap ("f0", "k0") jadi stabil antar pemanggilan. */
internal fun viewOf(c: Clip): Clip = when (c.type) {
    "shape" -> richShape(c)
    "text" -> { val r = richText(c); if (r.tx?.ext?.fill == null) setTextFill(r, solidFill(r.tx!!.color, "f0")) else r }
    else -> c
}

private fun ensure(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (viewOf(c) != c) ed.modify(id) { viewOf(it) }
}

private fun pct(v: Double) = (v * 100).roundToInt().toString() + "%"
private fun px1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)

/** Slider properti keyable gaya (auto-keyframe + tombol kurva). */
private fun sSlider(ed: EditorState, id: String, key: String, label: String, icon: ImageVector, min: Double, max: Double, step: Double, def: Double?, fmt: (Double) -> String): RailItem {
    fun cur(): Double { val cc = ed.clipOf(id) ?: return min; val v = viewOf(cc); return valOf(v, key, (ed.tc - v.start).coerceIn(0.0, v.dur)) }
    val a = ed.clipOf(id)?.kf?.get(key)
    val moving = a != null && a.any { abs(it.v - a[0].v) > 1e-6 }
    return RailItem("s:$key", label, icon, moving,
        RailSlider({ cur() }, min, max, step, def, { v -> ensure(ed, id); ed.setProp(id, key, v) }, { ed.commit() }, { fmt(cur()) }),
        curveSeg = { val cc = ed.clipOf(id); if (cc == null) -1 else segAt(cc, key, ed.tc - cc.start) },
        onCurve = { seg -> openCurve(ed, id, key, seg) })
}

/** Slider nilai diskret / non-keyable (disimpan di data dasar). */
private fun nSlider(ed: EditorState, id: String, key: String, label: String, icon: ImageVector, min: Double, max: Double, step: Double, def: Double,
                    get: (Clip) -> Double, set: (Clip, Double) -> Clip, fmt: (Double) -> String): RailItem {
    fun cur(): Double = ed.clipOf(id)?.let { get(viewOf(it)) } ?: def
    return RailItem("n:$key", label, icon, false,
        RailSlider({ cur() }, min, max, step, def, { v -> ensure(ed, id); ed.modify(id) { set(viewOf(it), v) } }, { ed.commit() }, { fmt(cur()) }))
}

@Composable
private fun RowScope.Note(t: String) = Text(t, Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)

/* ================= fill (dipakai teks, outline, shape fill, shape stroke) ================= */

private fun writeColor(ed: EditorState, id: String, fid: String, col: Int, stop: String?) {
    ensure(ed, id)
    val p = if (stop == null) "f:$fid" else "f:$fid:$stop"
    val kv = arrayListOf("$p:r" to ((col shr 16) and 255) / 255.0, "$p:g" to ((col shr 8) and 255) / 255.0, "$p:b" to (col and 255) / 255.0)
    if (stop != null) kv += "$p:a" to ((col ushr 24) and 255) / 255.0
    ed.setProps(id, kv)
}

private fun fillColorNow(ed: EditorState, v: Clip, f: Fill): Int {
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    return fillNow(v, f, tl)?.colors?.firstOrNull() ?: f.color
}

/** Dipanggil setelah jenis fill dipilih di sheet "Type". */
internal var fillTypeDone: () -> Unit = {}

/** Item rel untuk satu fill: jenis, warna / gradient, sudut / pusat, opacity. selKey = kunci paintSel untuk titik gradient terpilih. */
private fun fillItems(ed: EditorState, id: String, v: Clip, fid: String, tag: String): List<RailItem> {
    val f = findFill(v, fid) ?: return emptyList()
    val out = ArrayList<RailItem>()
    out += RailItem("ftype$tag", f.kind.replaceFirstChar { it.uppercase() }, Sym.Gradient, f.kind != "solid") {
        listOf("solid" to "Solid", "linear" to "Linear", "radial" to "Radial").forEach { (k, name) ->
            Chip(name, { if (k != f.kind) { ensure(ed, id); ed.modify(id) { setFillKind(it, fid, k) }; ed.commit() }; fillTypeDone() }, Modifier.weight(1f), icon = if (k == f.kind) Sym.Check else Sym.Gradient, on = k == f.kind, height = 88.dp)
        }
    }
    if (f.kind == "solid") {
        out += RailItem("fcol$tag", "Color", Sym.Palette) {
            RailSwatches(fillColorNow(ed, v, f), { col -> if (col != null) { writeColor(ed, id, fid, col, null); ed.commit() } }, Modifier.weight(1f))
        }
    } else {
        val gk = "$id#g$fid"
        val stop = f.stops.firstOrNull { it.id == paintSel[gk] } ?: f.stops.first()
        out += RailItem("fgrad$tag", "Colors", Sym.Gradient, true) { GradientBar(ed, id, fid, gk) }
        out += RailItem("fstop$tag", "Stop", Sym.Palette) {
            val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
            val col = fillNow(v, f, tl)?.let { stop.color } ?: stop.color
            RailSwatches(col, { c2 -> if (c2 != null) { writeColor(ed, id, fid, c2, stop.id); ed.commit() } }, Modifier.weight(1f))
            IBtn(Sym.Delete, {
                if (f.stops.size > 2) { ensure(ed, id); ed.modify(id) { removeStop(it, fid, stop.id) }; paintSel.remove(gk); ed.commit(); ed.hap.click() }
            }, tonal = true, enabled = f.stops.size > 2, size = 40.dp)
        }
        if (f.kind == "linear") out += sSlider(ed, id, "f:$fid:a", "Angle", Sym.SquareFoot, -360.0, 360.0, 1.0, 90.0) { it.roundToInt().toString() + "°" }
        else {
            out += sSlider(ed, id, "f:$fid:cx", "Center X", Sym.AlignHorizontalCenter, 0.0, 1.0, .01, .5, ::pct)
            out += sSlider(ed, id, "f:$fid:cy", "Center Y", Sym.AlignVerticalCenter, 0.0, 1.0, .01, .5, ::pct)
            out += sSlider(ed, id, "f:$fid:rad", "Radius", Sym.RadioButtonUnchecked, .05, 1.5, .01, .7, ::pct)
        }
    }
    out += sSlider(ed, id, "f:$fid:o", "Opacity", Sym.Opacity, 0.0, 1.0, .01, 1.0, ::pct)
    return out
}

/** Bar gradient: ketuk area kosong = tambah titik, ketuk titik = pilih, seret = geser (posisi di-keyframe lewat auto-keyframe). */
@Composable
private fun RowScope.GradientBar(ed: EditorState, id: String, fid: String, gk: String) {
    val c0 = ed.clipOf(id) ?: return
    val v = viewOf(c0); val f = findFill(v, fid) ?: return
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    val now = fillNow(v, f, tl)
    val sel = f.stops.firstOrNull { it.id == paintSel[gk] }?.id ?: f.stops.first().id
    val cs = MaterialTheme.colorScheme
    val stops: Array<Pair<Float, Color>> = if (now != null && now.colors.size >= 2) Array(now.colors.size) { now.pos[it] to Color(now.colors[it]) }
        else arrayOf(0f to Color(f.stops.first().color), 1f to Color(f.stops.last().color))
    Box(Modifier.weight(1f).height(52.dp).pointerInput(id, fid) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pad = 16.dp.toPx(); val track = (size.width - 2 * pad).coerceAtLeast(1f)
            val cc = ed.clipOf(id)?.let { viewOf(it) } ?: return@awaitEachGesture
            val ff = findFill(cc, fid) ?: return@awaitEachGesture
            val t0 = (ed.tc - cc.start).coerceIn(0.0, cc.dur)
            var best: GStop? = null; var bd = 30.dp.toPx()
            for (s in ff.stops) { val d = abs(pad + valOf(cc, "f:$fid:${s.id}:p", t0).toFloat() * track - down.position.x); if (d < bd) { bd = d; best = s } }
            val hit = best
            if (hit != null) {
                paintSel[gk] = hit.id; ed.hap.tick()
                var moved = false
                while (true) {
                    val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (!moved && abs(ch.position.x - down.position.x) < 4.dp.toPx()) continue
                    moved = true
                    ensure(ed, id); ed.setProp(id, "f:$fid:${hit.id}:p", ((ch.position.x - pad) / track).coerceIn(0f, 1f).toDouble()); ch.consume()
                }
                if (moved) ed.commit()
            } else {
                var moved = false
                while (true) {
                    val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    if (abs(ch.position.x - down.position.x) > 6.dp.toPx()) moved = true
                }
                if (!moved) {
                    ensure(ed, id)
                    var nid: String? = null
                    ed.modify(id) { cl -> val (nc, n) = addStop(cl, fid, ((down.position.x - pad) / track).coerceIn(0f, 1f).toDouble()); nid = n; nc }
                    nid?.let { paintSel[gk] = it }
                    ed.commit(); ed.hap.click()
                }
            }
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 16.dp.toPx(); val h = 26.dp.toPx(); val top = (size.height - h) / 2f
            drawRoundRect(Brush.horizontalGradient(*stops, startX = pad, endX = size.width - pad), Offset(pad, top), Size(size.width - 2 * pad, h), CornerRadius(h / 2f))
            val track = size.width - 2 * pad
            for (s in f.stops) {
                val p = valOf(v, "f:$fid:${s.id}:p", tl).toFloat().coerceIn(0f, 1f)
                val x = pad + p * track; val on = s.id == sel
                val col = stops.minByOrNull { abs(it.first - p) }?.second ?: Color.Gray
                drawCircle(Color.White, (if (on) 13.dp else 10.dp).toPx(), Offset(x, size.height / 2f))
                drawCircle(col, (if (on) 9.dp else 6.5.dp).toPx(), Offset(x, size.height / 2f))
                if (on) drawCircle(cs.primary, (13.dp).toPx(), Offset(x, size.height / 2f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            }
        }
    }
}

/* ================= align ================= */

private val ALIGNS = listOf("left" to Sym.FormatAlignLeft, "center" to Sym.FormatAlignCenter, "right" to Sym.FormatAlignRight, "justify" to Sym.FormatAlignJustify)
private val ALIGN_W = floatArrayOf(1f, .62f, .88f, .5f)

/** Baris-baris teks mini; [at] 0..3 pecahan = bentuknya berubah mulus dari satu perataan ke perataan berikutnya. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.alignGlyph(c: Offset, at: Float, color: Color) {
    val w = 22.dp.toPx(); val gap = 5.dp.toPx(); val sw = 2.4.dp.toPx()
    fun width(a: Int, i: Int) = if (a == 3) w else w * ALIGN_W[i]
    fun left(a: Int, i: Int) = when (a) { 1 -> (w - width(a, i)) / 2; 2 -> w - width(a, i); else -> 0f }
    val a = at.toInt().coerceIn(0, 2); val t = (at - a).coerceIn(0f, 1f)
    for (i in 0..3) {
        val x = c.x - w / 2 + left(a, i) + (left(a + 1, i) - left(a, i)) * t
        val len = width(a, i) + (width(a + 1, i) - width(a, i)) * t
        val y = c.y + (i - 1.5f) * gap
        drawLine(color, Offset(x + sw / 2, y), Offset(x + len - sw / 2, y), sw, StrokeCap.Round)
    }
}

/** Slider 4 posisi: ketuk atau geser. Gagang kapsulnya melar saat meluncur dan gambar barisnya ikut berubah bentuk. */
@Composable
private fun AlignTrack(cur: String, onPick: (String) -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val sel = ALIGNS.indexOfFirst { it.first == cur }.let { if (it < 0) 1 else it }
    var drag by remember { mutableStateOf<Float?>(null) }
    val target = drag ?: sel.toFloat()
    val pos by animateFloatAsState(target, if (drag != null) spring(1f, 1800f) else spring(.72f, 420f), label = "align-pos")
    val pick by rememberUpdatedState(onPick); val curNow by rememberUpdatedState(sel)
    Canvas(modifier.height(56.dp).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun at(x: Float) = (x / (size.width / 4f) - .5f).coerceIn(0f, 3f)
            var x = down.position.x; var last = curNow; var moved = false
            var ok = false
            while (true) {
                val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                x = ch.position.x
                if (!ch.pressed) { ok = true; ch.consume(); break }
                if (ch.isConsumed) break
                if (!moved && abs(x - down.position.x) > viewConfiguration.touchSlop) moved = true
                if (moved) {
                    drag = at(x); ch.consume()
                    val n = at(x).roundToInt(); if (n != last) { last = n; hap.tick() }
                }
            }
            if (ok) { val n = at(x).roundToInt(); if (n != curNow) { pick(ALIGNS[n].first); if (!moved) hap.click() } }
            drag = null
        }
    }) {
        val slot = size.width / 4f; val h = size.height; val pad = 4.dp.toPx()
        drawRoundRect(cs.surfaceContainerHighest, cornerRadius = CornerRadius(h / 2))
        for (i in 0..3) alignGlyph(Offset(slot * (i + .5f), h / 2), i.toFloat(), cs.onSurfaceVariant.copy(alpha = .55f))
        val stretch = (abs(target - pos) * slot * .22f).coerceAtMost(slot * .3f)
        val x = (pos * slot + pad - stretch / 2).coerceIn(pad, size.width - slot + pad)
        val pw = (slot - 2 * pad + stretch).coerceAtMost(size.width - pad - x)
        drawRoundRect(cs.primary, Offset(x, pad), Size(pw, h - 2 * pad), CornerRadius(h / 2))
        alignGlyph(Offset(x + pw / 2, h / 2), pos.coerceIn(0f, 3f), cs.onPrimary)
    }
}

/* ================= warna ================= */

/** Trek warna bergradien; [value] 0..1. Ketuk / geser langsung ke posisi jari. */
@Composable
private fun ColorTrack(label: String, value: Float, colors: List<Color>, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    var down by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (down) 1f else 0f, spring(.55f, 600f), label = "ct-g")
    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(44.dp), color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(700), maxLines = 1)
        Canvas(Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) {
            awaitEachGesture {
                val d = awaitFirstDown()
                val pad = 15.dp.toPx()
                fun push(x: Float) = change(((x - pad) / (size.width - 2 * pad)).coerceIn(0f, 1f))
                var live = false; var x = d.position.x
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    x = ch.position.x
                    if (!ch.pressed) { if (!live) { push(x); hap.tick() }; live = true; ch.consume(); break }
                    if (ch.isConsumed) break   // gestur gulir vertikal mengambil alih
                    if (!live && abs(x - d.position.x) > viewConfiguration.touchSlop) { live = true; down = true; hap.tick() }
                    if (live) { push(x); ch.consume() }
                }
                down = false
                if (live) done()
            }
        }) {
            val pad = 15.dp.toPx(); val h = 22.dp.toPx(); val cy = size.height / 2
            drawRoundRect(Brush.horizontalGradient(colors, startX = pad, endX = size.width - pad), Offset(0f, cy - h / 2), Size(size.width, h), CornerRadius(h / 2))
            val x = pad + value.coerceIn(0f, 1f) * (size.width - 2 * pad)
            val tw = (8f - 3f * grow).dp.toPx(); val th = (30f + 4f * grow).dp.toPx()
            drawRoundRect(cs.surface, Offset(x - tw / 2 - 3.dp.toPx(), cy - th / 2), Size(tw + 6.dp.toPx(), th), CornerRadius(tw))
            drawRoundRect(cs.onSurface, Offset(x - tw / 2, cy - th / 2), Size(tw, th), CornerRadius(tw / 2))
        }
    }
}

private fun hsvColor(h: Float, s: Float, v: Float, a: Int = 255) = android.graphics.Color.HSVToColor(a, floatArrayOf(h, s, v))

/** Sheet anak "Color": strip palet + rona / pekat / terang (gradient: ditambah bar titik). Tanpa geser mendatar. */
@Composable
internal fun ColorPanel(ed: EditorState, id: String, fid: String) {
    val c0 = ed.clipOf(id) ?: return
    val v = viewOf(c0); val f = findFill(v, fid) ?: return
    val solid = f.kind == "solid"
    val gk = "$id#g$fid"
    val stop = if (solid) null else f.stops.firstOrNull { it.id == paintSel[gk] } ?: f.stops.first()
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    val col = if (stop == null) fillColorNow(ed, v, f) else {
        val at = f.stops.sortedBy { valOf(v, "f:$fid:${it.id}:p", tl) }.indexOfFirst { it.id == stop.id }
        fillNow(v, f, tl)?.colors?.getOrNull(at) ?: stop.color
    }
    // HSV disimpan sendiri: rona tidak hilang saat pekat / terang nol
    val hsv = remember(fid, stop?.id) { FloatArray(3).also { android.graphics.Color.colorToHSV(col, it) } }
    val wrote = remember(fid, stop?.id) { intArrayOf(col) }
    var tick by remember { mutableIntStateOf(0) }
    if (wrote[0] != col) { wrote[0] = col; android.graphics.Color.colorToHSV(col, hsv) }   // diubah dari luar (palet, undo, playhead)
    val alpha = col ushr 24
    fun set(i: Int, x: Float) {
        hsv[i] = x
        val next = hsvColor(hsv[0], hsv[1], hsv[2], alpha)
        tick++
        writeColor(ed, id, fid, next, stop?.id)
        // warna yang benar-benar tersimpan bisa berbeda tipis (pembulatan): ikuti nilai dari proyek
        ed.clipOf(id)?.let { viewOf(it) }?.let { nv -> findFill(nv, fid)?.let { nf ->
            val tt = (ed.tc - nv.start).coerceIn(0.0, nv.dur)
            val at = if (stop == null) 0 else nf.stops.sortedBy { valOf(nv, "f:$fid:${it.id}:p", tt) }.indexOfFirst { it.id == stop.id }
            wrote[0] = fillNow(nv, nf, tt)?.colors?.getOrNull(at) ?: next
        } }
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (stop != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GradientBar(ed, id, fid, gk)
                IBtn(Sym.Delete, {
                    if (f.stops.size > 2) { ensure(ed, id); ed.modify(id) { removeStop(it, fid, stop.id) }; paintSel.remove(gk); ed.commit(); ed.hap.click() }
                }, tonal = true, enabled = f.stops.size > 2, size = 40.dp)
            }
            RailSwatches(col, { c -> if (c != null) { writeColor(ed, id, fid, c, stop?.id); ed.commit() } }, Modifier.fillMaxWidth())
            tick.let { _ ->
                ColorTrack("Hue", hsv[0] / 360f, (0..6).map { Color(hsvColor(it * 60f, 1f, 1f)) }, { set(0, it * 360f) }, { ed.commit() })
                ColorTrack("Vivid", hsv[1], listOf(Color(hsvColor(hsv[0], 0f, hsv[2])), Color(hsvColor(hsv[0], 1f, hsv[2]))), { set(1, it) }, { ed.commit() })
                ColorTrack("Light", hsv[2], listOf(Color.Black, Color(hsvColor(hsv[0], hsv[1], 1f))), { set(2, it) }, { ed.commit() })
            }
        }
    }
}

/* ================= stroke ================= */

private fun strokeItems(ed: EditorState, id: String, v: Clip, kid: String, text: Boolean): List<RailItem> {
    val s = findStroke(v, kid) ?: return emptyList()
    val out = ArrayList<RailItem>()
    out += sSlider(ed, id, "k:$kid:w", "Width", Sym.LineWeight, 0.0, 40.0, .5, 4.0, ::px1)
    out += sSlider(ed, id, "k:$kid:o", "Line opacity", Sym.Opacity, 0.0, 1.0, .01, 1.0, ::pct)
    out += RailItem("kjoin", "Join", Sym.Polyline, s.join != "round") {
        RailSeg(listOf("miter" to "Miter", "round" to "Round", "bevel" to "Bevel"), s.join, { k ->
            ensure(ed, id); ed.modify(id) { mapStroke(it, kid) { st -> st.copy(join = k) } }; ed.commit()
        }, Modifier.weight(1f))
    }
    if (!text) out += RailItem("kcap", "Cap", Sym.LineEndCircle, s.cap != "round") {
        RailSeg(listOf("butt" to "Butt", "round" to "Round", "square" to "Square"), s.cap, { k ->
            ensure(ed, id); ed.modify(id) { mapStroke(it, kid) { st -> st.copy(cap = k) } }; ed.commit()
        }, Modifier.weight(1f))
    }
    out += RailItem("kdash", "Dash", Sym.LineStyle, s.dash > 0.0) {
        Note(if (s.dash > 0.0) "Dashed line" else "Solid line")
        RailToggle(s.dash > 0.0) { on ->
            ensure(ed, id)
            ed.modify(id) { mapStroke(it, kid) { st -> if (on) st.copy(dash = 8.0, gap = 6.0, doff = 0.0) else st.copy(dash = 0.0, gap = 0.0, doff = 0.0) } }
            ed.modify(id) { pruneStyle(it) }; ed.commit()
        }
    }
    if (s.dash > 0.0) {
        out += sSlider(ed, id, "k:$kid:dl", "Dash", Sym.LineStyle, .5, 80.0, .5, 8.0, ::px1)
        out += sSlider(ed, id, "k:$kid:dg", "Gap", Sym.FormatLetterSpacing, 0.0, 80.0, .5, 6.0, ::px1)
        out += sSlider(ed, id, "k:$kid:do", "Offset", Sym.Moving, -100.0, 100.0, .5, 0.0, ::px1)
    }
    return out
}

/* ================= shape: daftar fill + stroke ================= */

internal fun shapeStyleItems(ed: EditorState, id: String, c0: Clip): List<RailItem> {
    val c = viewOf(c0); val x = c.sh?.ext ?: return emptyList()
    val key = "$id#s"
    val cur = paintSel[key]
    val kSel = x.strokes.firstOrNull { it.id == cur }
    val fSel = x.fills.firstOrNull { it.id == cur } ?: if (kSel == null) x.fills.firstOrNull() else null
    val sSel = kSel ?: if (fSel == null) x.strokes.firstOrNull() else null
    val out = ArrayList<RailItem>()
    out += RailItem("paints", "Paint", Sym.Layers, x.fills.size + x.strokes.size > 1) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            x.fills.forEachIndexed { i, f -> Chip("Fill ${i + 1}", { paintSel[key] = f.id }, on = f.id == fSel?.id) }
            x.strokes.forEachIndexed { i, s -> Chip("Stroke ${i + 1}", { paintSel[key] = s.id }, on = s.id == sSel?.id) }
            Chip("Fill", {
                var nid = ""; ensure(ed, id)
                ed.modify(id) { cl -> val (nc, n) = addShapeFill(cl, PAL[(x.fills.size * 3 + 1) % 8]); nid = n; nc }
                paintSel[key] = nid; ed.commit(); ed.hap.click()
            }, icon = Sym.Add, height = 36.dp)
            Chip("Stroke", {
                var nid = ""; ensure(ed, id)
                ed.modify(id) { cl -> val (nc, n) = addShapeStroke(cl, PAL[(x.strokes.size * 3 + 8) % 8]); nid = n; nc }
                paintSel[key] = nid; ed.commit(); ed.hap.click()
            }, icon = Sym.Add, height = 36.dp)
        }
    }
    val sid = fSel?.id ?: sSel?.id
    if (sid != null) {
        out += fillItems(ed, id, c, if (fSel != null) fSel.id else sSel!!.fill.id, "")
        if (sSel != null) out += strokeItems(ed, id, c, sSel.id, false)
        out += RailItem("pops", "Remove", Sym.Delete) {
            Chip("Remove", {
                ensure(ed, id); ed.modify(id) { if (fSel != null) removeShapeFill(it, sid) else removeShapeStroke(it, sid) }; paintSel.remove(key); ed.commit(); ed.hap.click()
            }, Modifier.weight(1f), icon = Sym.Delete)
        }
    }
    return out
}

/* ================= teks ================= */

private val EASES: List<Pair<String, Ease>> = listOf(
    "Smooth" to Ease("bezier", listOf(.2, 0.0, 0.0, 1.0)), "Linear" to Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0)),
    "Ease in" to Ease("bezier", listOf(.42, 0.0, 1.0, 1.0)), "Ease out" to Ease("bezier", listOf(0.0, 0.0, .58, 1.0)),
    "Overshoot" to Ease("bezier", listOf(.34, 1.5, .64, 1.0)), "Spring" to Ease("spring", E_STD, .45), "Bounce" to Ease("bounce"),
)

private fun setAnim(ed: EditorState, id: String, f: (TextAnim?) -> TextAnim?) {
    ensure(ed, id); ed.modify(id) { setTextExt(it) { e -> e.copy(anim = f(e.anim)) } }; ed.commit()
}

internal fun pickAnim(ed: EditorState, id: String, k: String) {
            if (k == "none") setAnim(ed, id) { null }
            else setAnim(ed, id) { old -> (old ?: TextAnim()).copy(style = k, dur = if (k == "type") .02 else (old?.dur?.takeIf { d -> d > .05 } ?: .6), stagger = if (k == "type") .06 else (old?.stagger ?: .05)) }
}

/** Item rel teks kaya (setelah Font): Align, Spacing, Lines, Style, Animate, Curve. */
internal fun textStyleItems(ed: EditorState, id: String, c0: Clip): List<RailItem> {
    val c = viewOf(c0); val e = c.tx?.ext ?: return emptyList()
    val out = ArrayList<RailItem>()
    out += RailItem("align", "Align", ALIGNS.first { it.first == (e.align.takeIf { a -> ALIGNS.any { it.first == a } } ?: "center") }.second, e.align != "center") {
        AlignTrack(e.align, { k -> ensure(ed, id); ed.modify(id) { setTextExt(it) { x -> x.copy(align = k) } }; ed.commit() }, Modifier.weight(1f))
    }
    out += sSlider(ed, id, "t:ls", "Spacing", Sym.SpaceBar, -.1, 1.0, .01, 0.0) { String.format(java.util.Locale.US, "%.2f", it) }
    out += sSlider(ed, id, "t:lh", "Lines", Sym.FormatLineSpacing, .6, 2.5, .05, 1.1) { String.format(java.util.Locale.US, "%.2f", it) }

    // ---- Style: Fill / Outline / Shadow ----
    val tk = "$id#t"; val which = paintSel[tk] ?: "fill"
    out += RailItem("tpaint", "Style", Sym.Palette, e.stroke != null || e.shadow != null || e.fill?.kind != "solid") {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Fill", { paintSel[tk] = "fill" }, on = which == "fill")
            Chip("Outline", { paintSel[tk] = "stroke" }, on = which == "stroke")
            Chip("Shadow", { paintSel[tk] = "shadow" }, on = which == "shadow")
        }
    }
    when (which) {
        "stroke" -> {
            val s = e.stroke
            if (s == null) out += RailItem("oc", "Outline", Sym.BorderColor) {
                RailSwatches(null, { col ->
                    if (col != null) { ensure(ed, id); ed.modify(id) { setTextStroke(it, StrokeSpec(uid("k"), solidFill(col, uid("f")), w = 4.0)) }; ed.commit(); ed.hap.click() }
                }, Modifier.weight(1f), none = true)
            } else {
                out += RailItem("oc", "Outline", Sym.BorderColor, true) {
                    Note("Outline on")
                    IBtn(Sym.Delete, { ensure(ed, id); ed.modify(id) { setTextStroke(it, null) }; ed.commit(); ed.hap.click() }, tonal = true, size = 40.dp)
                }
                out += fillItems(ed, id, c, s.fill.id, "o")
                out += strokeItems(ed, id, c, s.id, true)
            }
        }
        "shadow" -> {
            val d = e.shadow
            if (d == null) out += RailItem("sc", "Shadow", Sym.BlurOn) {
                RailSwatches(null, { col ->
                    if (col != null) { ensure(ed, id); ed.modify(id) { setTextShadow(it, ShadowSpec(uid("d"), color = col)) }; ed.commit(); ed.hap.click() }
                }, Modifier.weight(1f), none = true, list = listOf(0xFF000000.toInt()) + PAL)
            } else {
                out += RailItem("sc", "Shadow", Sym.BlurOn, true) {
                    RailSwatches(d.color, { col ->
                        ensure(ed, id)
                        ed.modify(id) { if (col == null) setTextShadow(it, null) else mapShadow(it, d.id) { s2 -> s2.copy(color = col) } }; ed.commit()
                    }, Modifier.weight(1f), none = true, list = listOf(0xFF000000.toInt()) + PAL)
                }
                out += sSlider(ed, id, "d:${d.id}:b", "Blur", Sym.BlurOn, 0.0, 60.0, .5, 8.0, ::px1)
                out += sSlider(ed, id, "d:${d.id}:x", "Shadow X", Sym.SwapHoriz, -60.0, 60.0, .5, 6.0, ::px1)
                out += sSlider(ed, id, "d:${d.id}:y", "Shadow Y", Sym.SwapVert, -60.0, 60.0, .5, 6.0, ::px1)
                out += sSlider(ed, id, "d:${d.id}:o", "Shadow opacity", Sym.Opacity, 0.0, 1.0, .01, .6, ::pct)
            }
        }
        else -> out += fillItems(ed, id, c, e.fill?.id ?: "f0", "")
    }

    // ---- Animate ----
    val an = e.anim
    out += RailItem("anim", "Animate", Sym.Animation, an != null) {
        RailSeg(listOf("none" to "None", "fade" to "Fade", "slide" to "Slide", "pop" to "Pop", "type" to "Type"), an?.style ?: "none", { k -> pickAnim(ed, id, k) }, Modifier.weight(1f))
    }
    if (an != null) {
        out += RailItem("aunit", "Unit", Sym.TextFields, an.unit != "char") {
            RailSeg(listOf("char" to "Letters", "word" to "Words", "line" to "Lines"), an.unit, { k -> setAnim(ed, id) { it?.copy(unit = k) } }, Modifier.weight(1f))
        }
        if (an.style != "type") out += nSlider(ed, id, "adur", "Duration", Sym.Timer, .05, 3.0, .05, .6, { it.tx?.ext?.anim?.dur ?: .6 }, { cl, v -> setTextExt(cl) { x -> x.copy(anim = x.anim?.copy(dur = v)) } }) { String.format(java.util.Locale.US, "%.2fs", it) }
        out += nSlider(ed, id, "astag", "Stagger", Sym.Timeline, 0.0, .6, .01, .05, { it.tx?.ext?.anim?.stagger ?: .05 }, { cl, v -> setTextExt(cl) { x -> x.copy(anim = x.anim?.copy(stagger = v)) } }) { String.format(java.util.Locale.US, "%.2fs", it) }
        if (an.style != "type") out += RailItem("aease", "Easing", Sym.ShowChart) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((name, ez) in EASES) Chip(name, { setAnim(ed, id) { it?.copy(ease = ez) } }, on = an.ease == ez, height = 36.dp)
            }
        }
        if (an.style == "slide") {
            out += RailItem("adir", "Direction", Sym.SwapVert) {
                RailSeg(listOf("up" to "Up", "down" to "Down", "left" to "Left", "right" to "Right"), an.dir, { k -> setAnim(ed, id) { it?.copy(dir = k) } }, Modifier.weight(1f))
            }
            out += nSlider(ed, id, "adist", "Distance", Sym.Straighten, .1, 3.0, .05, .8, { it.tx?.ext?.anim?.dist ?: .8 }, { cl, v -> setTextExt(cl) { x -> x.copy(anim = x.anim?.copy(dist = v)) } }) { String.format(java.util.Locale.US, "%.2f×", it) }
        }
        out += RailItem("aorder", "Order", Sym.Category, an.order != "fwd") {
            RailSeg(listOf("fwd" to "Forward", "rev" to "Reverse", "mid" to "Middle", "rand" to "Random"), an.order, { k -> setAnim(ed, id) { it?.copy(order = k) } }, Modifier.weight(1f))
        }
        out += RailItem("aout", "Exit", Sym.Animation, an.out) {
            Note(if (an.out) "Animates out at the end" else "Stays on screen")
            RailToggle(an.out) { v -> setAnim(ed, id) { it?.copy(out = v) } }
        }
    }

    // ---- Curve (teks mengikuti jalur lengkung) ----
    out += RailItem("curve", "Curve", Sym.Timeline, e.onPath) {}   // kartu hub membukanya lewat openTextCurve
    return out
}

/* ================= halaman Motion curve untuk key gaya ================= */

/** PropDef (label / rentang / format) untuk key gaya, agar halaman Motion curve bisa menampilkannya. */
internal fun stylePropDef(k: String): PropDef? {
    if (!isStyleKey(k)) return null
    val p = k.split(':')
    val last = p.last()
    fun pc(l: String, ic: ImageVector) = PropDef(k, l, 0.0, 1.0, .01, ic) { pct(it) }
    return when (p[0]) {
        "f" -> when {
            p.size == 4 && last == "p" -> pc("Stop position", Sym.Gradient)
            p.size == 4 -> pc("Stop color", Sym.Palette)
            last == "a" -> PropDef(k, "Gradient angle", -360.0, 360.0, 1.0, Sym.SquareFoot) { it.roundToInt().toString() + "°" }
            last == "rad" -> PropDef(k, "Gradient radius", .05, 1.5, .01, Sym.RadioButtonUnchecked) { pct(it) }
            last == "cx" || last == "cy" -> pc("Gradient center", Sym.FilterCenterFocus)
            last == "o" -> pc("Fill opacity", Sym.Opacity)
            else -> pc("Color", Sym.Palette)
        }
        "k" -> when (last) {
            "w" -> PropDef(k, "Line width", 0.0, 40.0, .5, Sym.LineWeight) { px1(it) }
            "o" -> pc("Line opacity", Sym.Opacity)
            else -> PropDef(k, "Dash", -100.0, 100.0, .5, Sym.LineStyle) { px1(it) }
        }
        "d" -> when (last) {
            "o" -> pc("Shadow opacity", Sym.Opacity)
            "b" -> PropDef(k, "Shadow blur", 0.0, 60.0, .5, Sym.BlurOn) { px1(it) }
            else -> PropDef(k, "Shadow offset", -60.0, 60.0, .5, Sym.SwapHoriz) { px1(it) }
        }
        "n" -> PropDef(k, "Point", -.75, .75, .01, Sym.Gesture) { String.format(java.util.Locale.US, "%.2f", it) }
        "t" -> if (last == "ls") PropDef(k, "Spacing", -.1, 1.0, .01, Sym.SpaceBar) { String.format(java.util.Locale.US, "%.2f", it) }
               else PropDef(k, "Line spacing", .6, 2.5, .05, Sym.FormatLineSpacing) { String.format(java.util.Locale.US, "%.2f", it) }
        else -> null
    }
}

/**
 * Key yang berbagi easing di halaman Motion curve: kanal warna satu titik / satu fill bergerak serempak, dan SEMUA titik vektor satu shape
 * (morph) memakai kurva yang sama pada segmen yang sama.
 */
internal fun styleSiblings(c: Clip, k: String): List<String>? {
    if (!isStyleKey(k)) return null
    val p = k.split(':')
    if (p[0] == "n") return c.kf.keys.filter { it.startsWith("n:") }
    if (p[0] == "f" && (p.size == 3 || p.size == 4) && (p.last() in listOf("r", "g", "b") || (p.size == 4 && p.last() == "a"))) {
        val base = p.dropLast(1).joinToString(":")   // f:<fill> (solid, tanpa alpha) atau f:<fill>:<stop> (dengan alpha)
        return (if (p.size == 4) listOf("r", "g", "b", "a") else listOf("r", "g", "b")).map { "$base:$it" }.filter { c.kf.containsKey(it) }
    }
    return null
}

/* ================= wizard Style: pemilih paint (halaman induk) ================= */

private class StyleTile(val key: String, val label: String, val kind: String, val colors: List<Color>, val on: Boolean)

private fun fillColors(ed: EditorState, v: Clip, f: Fill): List<Color> {
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    val n = fillNow(v, f, tl)
    return (n?.colors?.toList() ?: listOf(f.color)).map { Color(it) }
}

/**
 * Halaman induk sheet Style (teks dan shape) = wizard seperti Mask / Effects: deretan ubin, satu per paint.
 * Teks: Fill / Outline / Shadow (yang belum ada tampil "+" dan dibuat saat diketuk). Shape: semua fill + stroke, ditambah ubin "Add fill" / "Add stroke".
 * Ketuk ubin = paint itu dipilih (dibuat bila perlu) lalu halaman anak (pengaturannya) terbuka lewat [onOpen].
 */
@Composable
internal fun StylePicker(ed: EditorState, id: String, onOpen: (String?) -> Unit) {
    val c0 = ed.clipOf(id) ?: return
    val v = viewOf(c0)
    val tiles = ArrayList<StyleTile>()
    val selId: String?
    if (v.type == "text") {
        val e = v.tx?.ext ?: return
        val f = e.fill
        val ft = StyleTile("fill", "Fill", "fill", if (f != null) fillColors(ed, v, f) else listOf(Color(v.tx!!.color)), true)
        val ot = StyleTile("stroke", "Outline", "stroke", e.stroke?.let { fillColors(ed, v, it.fill) } ?: emptyList(), e.stroke != null)
        tiles += if (e.over && e.stroke != null) listOf(ot, ft) else listOf(ft, ot)
        tiles += StyleTile("shadow", "Shadow", "shadow", e.shadow?.let { listOf(Color(it.color)) } ?: emptyList(), e.shadow != null)
        selId = paintSel["$id#t"] ?: "fill"
    } else {
        val x = v.sh?.ext ?: return
        // kiri = lapis teratas
        paintOrder(x).asReversed().forEach { pid ->
            x.fills.firstOrNull { it.id == pid }?.let { tiles += StyleTile(pid, "Fill", "fill", fillColors(ed, v, it), true) }
            x.strokes.firstOrNull { it.id == pid }?.let { tiles += StyleTile(pid, "Stroke", "stroke", fillColors(ed, v, it.fill), true) }
        }
        tiles += StyleTile("+fill", "Add fill", "fill", emptyList(), false)
        tiles += StyleTile("+stroke", "Add stroke", "stroke", emptyList(), false)
        selId = paintSel["$id#s"] ?: x.fills.firstOrNull()?.id
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        var drag by remember { mutableStateOf<String?>(null) }
        var dx by remember { mutableStateOf(0f) }
        tiles.forEachIndexed { i, t -> key(t.key) {
            val move = if (t.on && t.key != "shadow" && (v.type == "shape" || v.tx?.ext?.stroke != null)) Modifier.pointerInput(t.key) {
                val stride = 112.dp.toPx()
                fun drop() { drag = null; dx = 0f; ed.commit() }
                detectDragGesturesAfterLongPress(
                    onDragStart = { drag = t.key; dx = 0f; ed.hap.click() },
                    onDrag = { ch, d ->
                        ch.consume(); dx += d.x
                        val step = if (dx > stride / 2) 1 else if (dx < -stride / 2) -1 else 0
                        val now = ed.clipOf(id)?.let { viewOf(it) }
                        val x = now?.sh?.ext; val e = now?.tx?.ext
                        // urutan id bawah -> atas; ke kanan = turun satu lapis
                        val ids = if (x != null) paintOrder(x) else if (e?.over == true) listOf("fill", "stroke") else listOf("stroke", "fill")
                        if (step != 0 && ids.indexOf(t.key) - step in ids.indices) {
                            ensure(ed, id)
                            ed.modify(id) { if (x != null) moveShapePaint(it, t.key, -step) else setTextExt(it) { te -> te.copy(over = !te.over) } }
                            dx -= step * stride; ed.hap.tick()
                        }
                    },
                    onDragEnd = { drop() }, onDragCancel = { drop() },
                )
            } else Modifier
            Box(Modifier.zIndex(if (drag == t.key) 1f else 0f).graphicsLayer { if (drag == t.key) { translationX = dx; scaleX = 1.06f; scaleY = 1.06f } }.then(move)) {
                StyleTileView(t, t.on && t.key == selId, i) { styleTap(ed, id, t.key, onOpen) }
            }
        } }
    }
}

private fun styleTap(ed: EditorState, id: String, k: String, onOpen: (String?) -> Unit) {
    ensure(ed, id)
    val v = ed.clipOf(id)?.let { viewOf(it) } ?: return
    if (v.type == "text") {
        val e = v.tx?.ext ?: return
        when (k) {
            "stroke" -> if (e.stroke == null) { onOpen("stroke"); return }
            "shadow" -> if (e.shadow == null) {
                ed.modify(id) { setTextShadow(it, ShadowSpec(uid("d"), color = 0xFF000000.toInt())) }; ed.commit(); ed.hap.click()
            }
        }
        paintSel["$id#t"] = k
    } else {
        val x = v.sh?.ext ?: return
        val key = "$id#s"
        when (k) {
            "+fill" -> { onOpen("fill"); return }
            "+stroke" -> { onOpen("stroke"); return }
            else -> paintSel[key] = k
        }
    }
    onOpen(null)
}

/** Buat paint baru dengan jenis yang dipilih (satu langkah undo). */
private fun addPaint(ed: EditorState, id: String, stroke: Boolean, kind: String) {
    ensure(ed, id)
    val v = ed.clipOf(id)?.let { viewOf(it) } ?: return
    var fid = ""
    if (v.type == "text") {
        // warna awal outline = kebalikan fill supaya langsung terlihat
        val base = v.tx?.ext?.fill?.let { fillColorNow(ed, v, it) } ?: v.tx!!.color
        val lum = (((base shr 16) and 255) * .299 + ((base shr 8) and 255) * .587 + (base and 255) * .114) / 255.0
        fid = uid("f")
        ed.modify(id) { setTextStroke(it, StrokeSpec(uid("k"), solidFill(if (lum > .6) 0xFF111111.toInt() else 0xFFFFFFFF.toInt(), fid), w = 4.0)) }
        paintSel["$id#t"] = "stroke"
    } else {
        val x = v.sh?.ext ?: return
        ed.modify(id) { cl ->
            val (nc, n) = if (stroke) addShapeStroke(cl, PAL[(x.strokes.size * 3 + 8) % 8]) else addShapeFill(cl, PAL[(x.fills.size * 3 + 1) % 8])
            fid = if (stroke) findStroke(nc, n)!!.fill.id else n
            paintSel["$id#s"] = n; nc
        }
    }
    if (kind != "solid") ed.modify(id) { setFillKind(it, fid, kind) }
    ed.commit(); ed.hap.click()
}

/** Langkah pertama "Add": pilih Solid / Linear / Radial, baru lanjut ke parameternya. */
@Composable
internal fun PaintKindPicker(ed: EditorState, id: String, stroke: Boolean, onDone: () -> Unit) {
    val v = ed.clipOf(id)?.let { viewOf(it) } ?: return
    val x = v.sh?.ext
    val col = if (x != null) PAL[if (stroke) (x.strokes.size * 3 + 8) % 8 else (x.fills.size * 3 + 1) % 8] else {
        // sama dengan addPaint: outline teks = kebalikan terang / gelap dari fill
        val base = v.tx?.ext?.fill?.let { fillColorNow(ed, v, it) } ?: v.tx?.color ?: -1
        if (Color(base).luminance() > .6f) 0xFF111111.toInt() else 0xFFFFFFFF.toInt()
    }
    KindCards(Color(col), Color(partnerColor(col)), null) { addPaint(ed, id, stroke, it); onDone() }
}

internal fun paintBrush(kind: String, colors: List<Color>): Brush = when {
    kind == "solid" || colors.size < 2 -> SolidColor(colors.first())
    kind == "radial" -> Brush.radialGradient(colors)
    else -> Brush.verticalGradient(colors)
}

/** Paint yang sedang diedit: jenis + warna aslinya (untuk tombol Type dan pilihan jenis). */
internal fun editingPaint(ed: EditorState, id: String): Pair<String, List<Color>>? {
    val v = ed.clipOf(id)?.let { viewOf(it) } ?: return null
    val f = if (v.type == "text") {
        val e = v.tx?.ext ?: return null
        if (paintSel["$id#t"] == "stroke") e.stroke?.fill ?: return null else e.fill ?: return "solid" to listOf(Color(v.tx!!.color))
    } else {
        val x = v.sh?.ext ?: return null
        val sel = paintSel["$id#s"]
        x.strokes.firstOrNull { it.id == sel }?.fill ?: x.fills.firstOrNull { it.id == sel } ?: x.fills.firstOrNull() ?: return null
    }
    return f.kind to fillColors(ed, v, f)
}

/** Tiga kartu tinggi dengan contoh: dipakai saat menambah paint dan saat ganti jenis. */
@Composable
internal fun KindCards(first: Color, second: Color, selected: String?, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("solid" to "Solid", "linear" to "Linear", "radial" to "Radial").forEachIndexed { i, (k, name) ->
            val brush = paintBrush(k, listOf(first, second))
            Box(Modifier.weight(1f).fillMaxHeight().popIn(i).melar().clip(RoundedCornerShape(22.dp)).background(brush).clickable { onPick(k) }) {
                if (k == selected) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = .55f)), Alignment.Center) { Ic(Sym.Check, tint = Color.White, size = 18.dp) }
                PhotoLabel(name, Modifier.align(Alignment.BottomStart))
            }
        }
    }
}

@Composable
private fun StyleTileView(t: StyleTile, selected: Boolean, i: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val k by animateFloatAsState(if (selected) 1f else 0f, spring(.7f, 420f), label = "st-on")
    val anim by rememberInfiniteTransition(label = "add").animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "add-t")
    Box(Modifier.size(104.dp).popIn(i).melar().clip(RoundedCornerShape(20.dp)).clickable { onClick() }) {
        Canvas(Modifier.fillMaxSize()) {
            val dn = density
            when {
                !t.on -> {
                    drawRect(cs.surfaceContainerHighest)
                    val ink = cs.onSurfaceVariant.copy(alpha = .28f)
                    val at = Offset(18 * dn, 14 * dn); val box = Size(68 * dn, 56 * dn); val round = CornerRadius(16 * dn)
                    if (t.kind == "stroke") {
                        // garis putus yang berjalan
                        drawRoundRect(ink, at, box, round, style = Stroke(6 * dn, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14 * dn, 10 * dn), -anim * 96 * dn)))
                    } else {
                        // isi naik lalu turun di dalam bentuk
                        val level = if (anim < .5f) anim * 2f else 2f - anim * 2f
                        drawRoundRect(ink, at, box, round, style = Stroke(2 * dn))
                        clipRect(top = at.y + box.height * (1f - level)) { drawRoundRect(ink, at, box, round) }
                    }
                }
                t.kind == "fill" -> drawRect(if (t.colors.size > 1) Brush.linearGradient(t.colors) else SolidColor(t.colors.first()))
                t.kind == "stroke" -> {
                    drawRect(Color(0xFF26262B))
                    drawRoundRect(t.colors.firstOrNull() ?: Color.White, Offset(26 * dn, 16 * dn), Size(52 * dn, 44 * dn), CornerRadius(12 * dn), style = Stroke(5 * dn))
                }
                else -> {
                    drawRect(Color(0xFFD9D9DE))
                    drawRoundRect((t.colors.firstOrNull() ?: Color.Black).copy(alpha = .75f), Offset(32 * dn, 24 * dn), Size(46 * dn, 40 * dn), CornerRadius(10 * dn))
                    drawRoundRect(Color.White, Offset(24 * dn, 16 * dn), Size(46 * dn, 40 * dn), CornerRadius(10 * dn))
                }
            }
        }
        if (!t.on) Box(Modifier.fillMaxSize().padding(bottom = 20.dp), Alignment.Center) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)).background(cs.surface), Alignment.Center) { Ic(Sym.Add, tint = cs.onSurface, size = 24.dp) }
        }
        // terpilih: kontras + ikon panel kontrol (sama dengan Mask)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Color.Black.copy(alpha = .42f)))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = k; scaleX = .6f + .4f * k; scaleY = .6f + .4f * k }, Alignment.Center) {
            Icon(Sym.Tune, null, Modifier.size(30.dp), Color.White)
        }
        PhotoLabel(t.label, Modifier.align(Alignment.BottomStart))
    }
}
