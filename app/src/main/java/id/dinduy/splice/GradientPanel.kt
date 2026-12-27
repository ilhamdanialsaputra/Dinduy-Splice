package id.dinduy.splice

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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * GradientPanel.kt — geometri gradasi saja (warna & titik ada di ColorPanel).
 *   linear : dial arah bergelombang + 8 arah cepat
 *   radial : bidang pusat (dengan titik magnet 3x3) + slider radius tebal
 * ===================================================================================== */

private class Geo(val radial: Boolean, val ang: Float, val cx: Float, val cy: Float, val rad: Float, val stops: Array<Pair<Float, Color>>)

private fun readGeo(ed: EditorState, id: String, fid: String): Geo? {
    val c = ed.clipOf(id) ?: return null
    val v = viewOf(c); val f = findFill(v, fid) ?: return null
    if (f.kind == "solid" || f.stops.size < 2) return null
    val tl = (ed.tc - v.start).coerceIn(0.0, v.dur)
    fun at(k: String) = valOf(v, "f:$fid:$k", tl).toFloat()
    val now = fillNow(v, f, tl)
    val sorted = f.stops.sortedBy { at("${it.id}:p") }
    val stops = Array(sorted.size) { i -> at("${sorted[i].id}:p").coerceIn(0f, 1f) to Color(now?.colors?.getOrNull(i) ?: sorted[i].color) }
    return Geo(f.kind == "radial", at("a"), at("cx"), at("cy"), at("rad"), stops)
}

@Composable
internal fun GradientPanel(ed: EditorState, id: String, fid: String) {
    val g = readGeo(ed, id, fid) ?: return
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (g.radial) RadialControls(ed, id, fid, g) else AngleControls(ed, id, fid, g)
    }
}

/** tombol kurva gerak, muncul hanya bila nilainya sedang berada di antara dua keyframe */
@Composable
private fun CurveKey(ed: EditorState, id: String, keys: List<String>, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val c = ed.clipOf(id) ?: return
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    val hit = keys.firstNotNullOfOrNull { k -> val s = segAt(c, k, tl); if (s >= 0) k to s else null } ?: return
    Box(modifier.size(40.dp).melar().clip(CircleShape).background(cs.secondaryContainer).clickable { ed.hap.click(); openCurve(ed, id, hit.first, hit.second) }, Alignment.Center) {
        Ic(Sym.ShowChart, tint = cs.onSecondaryContainer, size = 20.dp)
    }
}

/* ---------------- linear ---------------- */

@Composable
private fun ColumnScope.AngleControls(ed: EditorState, id: String, fid: String, g: Geo) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val key = "f:$fid:a"
    fun norm(a: Float) = ((a % 360f) + 360f) % 360f
    /** tanpa keyframe nilainya dijaga 0..360; dengan keyframe putaran berlanjut supaya animasinya searah */
    fun write(raw: Float) {
        ensure(ed, id)
        val free = ed.clipOf(id)?.kf?.get(key).isNullOrEmpty()
        ed.setProp(id, key, (if (free) norm(raw) else raw.coerceIn(-360f, 360f)).toDouble())
    }
    val shownAngle = norm(g.ang).roundToInt() % 360
    var held by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.5f, 420f), label = "dial-press")
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(held) { while (held) withFrameNanos { phase = (it / 1_000_000L % 100000L) / 160f } }

    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        Canvas(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).pointerInput(id, fid) {
            awaitEachGesture {
                val d = awaitFirstDown()
                val c = Offset(size.width / 2f, size.height / 2f)
                fun angleOf(p: Offset) = Math.toDegrees(atan2(p.y - c.y, p.x - c.x).toDouble()).toFloat()
                val start = readGeo(ed, id, fid)?.ang ?: return@awaitEachGesture
                d.consume(); held = true; hap.tick()
                // sentuhan pertama langsung melompat ke arah jari lewat jalan terpendek
                var delta = angleOf(d.position) - norm(start)
                while (delta > 180f) delta -= 360f
                while (delta < -180f) delta += 360f
                var raw = start + delta; var last = angleOf(d.position); var stuck = Int.MIN_VALUE
                fun push() {
                    val near = (raw / 45f).roundToInt() * 45
                    if (abs(raw - near) < 5f) { if (stuck != near) { stuck = near; hap.snap() }; write(near.toFloat()) }
                    else { stuck = Int.MIN_VALUE; write(raw) }
                }
                push()
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!e.pressed) { e.consume(); break }
                    val now = angleOf(e.position)
                    var step = now - last
                    if (step > 180f) step -= 360f else if (step < -180f) step += 360f
                    last = now; raw += step; e.consume(); push()
                }
                held = false; ed.commit()
            }
        }) {
            val c = center; val ring = size.minDimension / 2f - 16.dp.toPx()
            if (ring <= 24.dp.toPx()) return@Canvas
            val sweep = norm(g.ang)
            drawCircle(cs.surfaceContainerHighest, ring, c, style = Stroke(7.dp.toPx()))
            // busur aktif bergelombang (M3 Expressive); gelombangnya hidup saat dipegang
            if (sweep > 1f) {
                val wave = Path(); val n = (sweep / 2f).toInt().coerceAtLeast(2)
                val amp = (2f + 1.6f * press).dp.toPx()
                for (i in 0..n) {
                    val a = sweep * i / n; val rad = Math.toRadians(a.toDouble()).toFloat()
                    val taper = (min(a, sweep - a) / 14f).coerceIn(0f, 1f)
                    val r = ring + amp * taper * sin(rad * 18f - phase)
                    val p = c + Offset(cos(rad), sin(rad)) * r
                    if (i == 0) wave.moveTo(p.x, p.y) else wave.lineTo(p.x, p.y)
                }
                drawPath(wave, cs.primary, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val rad = Math.toRadians(sweep.toDouble()).toFloat(); val dir = Offset(cos(rad), sin(rad))
            val inner = ring - 16.dp.toPx()
            // isi: pratinjau gradasi; saat dipegang bentuknya morph dari lingkaran ke cookie
            val disc = blobPath(c, inner * (1f - .03f * press), 0, 1, press.coerceIn(0f, 1f), rad * press)
            clipPath(disc) { drawRect(Brush.linearGradient(*g.stops, start = c - dir * inner, end = c + dir * inner)) }
            drawPath(disc, cs.onSurface.copy(alpha = .12f), style = Stroke(1.dp.toPx()))
            // gagang pil melintang di cincin
            val reach = (12f + 3f * press).dp.toPx()
            drawLine(cs.surface, c + dir * (ring - reach), c + dir * (ring + reach), (15f - 2f * press).dp.toPx(), StrokeCap.Round)
            drawLine(cs.onSurface, c + dir * (ring - reach), c + dir * (ring + reach), (7f - 2f * press).dp.toPx(), StrokeCap.Round)
        }
        // angka di tengah: bisa diketik
        Box(Modifier.clip(RoundedCornerShape(24.dp)).background(cs.surface).padding(horizontal = 14.dp, vertical = 8.dp), Alignment.Center) {
            TypedValue(
                shownAngle.toString(), 50.dp, TextStyle(fontFamily = UiFont, fontSize = 24.sp, fontWeight = FontWeight(800), textAlign = TextAlign.End), suffix = "°", number = true,
                clean = { s -> s.filter { it.isDigit() }.takeLast(3) },
                onType = {}, onDone = { t -> t.toIntOrNull()?.let { write(it.toFloat()); ed.commit() } },
            )
        }
        CurveKey(ed, id, listOf(key), Modifier.align(Alignment.TopEnd))
    }
    // 8 arah cepat, grup tombol tersambung; yang aktif membulat penuh
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until 8) {
            val a = i * 45
            val on = shownAngle == a
            val inner by animateDpAsState(if (on) 20.dp else 6.dp, spring(.55f, 500f), label = "dir-r")
            val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(160), label = "dir-bg")
            val grow by animateFloatAsState(if (on) 1.35f else 1f, spring(.55f, 500f), label = "dir-w")
            val l = if (i == 0) 20.dp else inner.coerceAtLeast(0.dp); val r = if (i == 7) 20.dp else inner.coerceAtLeast(0.dp)
            Box(Modifier.weight(grow.coerceAtLeast(.5f)).fillMaxHeight().melar().clip(RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r))
                .background(bg).clickable { hap.click(); write(a.toFloat()); ed.commit() }, Alignment.Center) {
                Ic(Sym.ArrowForward, Modifier.graphicsLayer { rotationZ = a.toFloat() }, tint = if (on) cs.onPrimary else cs.onSurfaceVariant, size = 18.dp)
            }
        }
    }
}

/* ---------------- radial ---------------- */

@Composable
private fun ColumnScope.RadialControls(ed: EditorState, id: String, fid: String, g: Geo) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    // rasio bidang mengikuti objek aslinya
    val aspect = remember(id) {
        ed.layerOf(id)?.let { l ->
            val box = FloatArray(8); ed.painter.frameOf(l, ed.project.canvas.w.toFloat(), ed.project.canvas.h.toFloat(), box)
            ((box[2] - box[0]) / max(1f, box[3] - box[1])).coerceIn(.8f, 2.4f)
        } ?: 1.6f
    }
    var holdPad by remember { mutableStateOf(false) }
    var holdRad by remember { mutableStateOf(false) }
    val puck by animateFloatAsState(if (holdPad) 1f else 0f, spring(.45f, 520f), label = "puck")
    val ringA by animateFloatAsState(if (holdRad) 1f else 0f, tween(180), label = "ring")

    Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
        Canvas(Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true).pointerInput(id, fid) {
            awaitEachGesture {
                val d = awaitFirstDown()
                var stuck = false
                fun push(p: Offset) {
                    var x = (p.x / size.width).coerceIn(0f, 1f); var y = (p.y / size.height).coerceIn(0f, 1f)
                    // magnet ke 9 titik: sudut, tengah sisi, dan pusat
                    val sx = (x * 2).roundToInt() / 2f; val sy = (y * 2).roundToInt() / 2f
                    val near = abs(x - sx) * size.width < 12.dp.toPx() && abs(y - sy) * size.height < 12.dp.toPx()
                    if (near) { x = sx; y = sy; if (!stuck) hap.snap() }
                    stuck = near
                    ed.setProps(id, listOf("f:$fid:cx" to x.toDouble(), "f:$fid:cy" to y.toDouble()))
                }
                d.consume(); holdPad = true; ensure(ed, id); push(d.position)
                while (true) {
                    val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                    if (!e.pressed) { e.consume(); break }
                    push(e.position); e.consume()
                }
                holdPad = false; ed.commit()
            }
        }) {
            val area = Rect(Offset.Zero, size)
            val shape = Path().apply { addRoundRect(RoundRect(area, CornerRadius(28.dp.toPx()))) }
            val c = Offset(g.cx * size.width, g.cy * size.height)
            val radius = max(1f, g.rad * max(size.width, size.height))
            clipPath(shape) {
                drawRect(Brush.radialGradient(*g.stops, center = c, radius = radius))
                // cincin radius hanya samar, jelas saat radius sedang diatur
                drawCircle(Color.Black.copy(alpha = .12f + .18f * ringA), radius, c, style = Stroke((3f + 2f * ringA).dp.toPx()))
                drawCircle(Color.White.copy(alpha = .45f + .55f * ringA), radius, c, style = Stroke((1.2f + ringA).dp.toPx()))
            }
            drawPath(shape, cs.onSurface.copy(alpha = .14f), style = Stroke(1.dp.toPx()))
            val pad = 12.dp.toPx()
            for (ix in 0..2) for (iy in 0..2) {
                val p = Offset(pad + (size.width - 2 * pad) * ix / 2f, pad + (size.height - 2 * pad) * iy / 2f)
                drawCircle(Color.Black.copy(alpha = .25f), 3.5.dp.toPx(), p); drawCircle(Color.White.copy(alpha = .85f), 2.dp.toPx(), p)
            }
            val r = (13f + 4f * puck).dp.toPx()
            val at = Offset(c.x.coerceIn(pad, size.width - pad), c.y.coerceIn(pad, size.height - pad))
            val body = blobPath(at, r, 0, 1, puck.coerceIn(0f, 1f), puck)
            drawCircle(Color.Black.copy(alpha = .25f), r + 2.dp.toPx(), at)
            drawPath(body, Color.White)
            drawCircle(cs.primary, r * .48f, at)
        }
        CurveKey(ed, id, listOf("f:$fid:cx", "f:$fid:cy"), Modifier.align(Alignment.TopEnd))
    }
    RadiusSlider(ed, id, fid, g.rad, holdRad) { holdRad = it }
}

/** Slider tebal Material 3 Expressive: label dan nilai duduk di dalam trek. */
@Composable
private fun RadiusSlider(ed: EditorState, id: String, fid: String, value: Float, held: Boolean, onHeld: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val lo = .05f; val hi = 1.5f
    val frac = ((value - lo) / (hi - lo)).coerceIn(0f, 1f)
    val press by animateFloatAsState(if (held) 1f else 0f, spring(.5f, 560f), label = "rad-press")
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
            Canvas(Modifier.fillMaxSize().pointerInput(id, fid) {
                awaitEachGesture {
                    val d = awaitFirstDown()
                    var tick = -1
                    fun push(x: Float) {
                        val f = (x / size.width).coerceIn(0f, 1f); val v = lo + (hi - lo) * f
                        val t = (v * 10).toInt(); if (t != tick) { tick = t; hap.tick() }
                        ed.setProp(id, "f:$fid:rad", v.toDouble())
                    }
                    d.consume(); onHeld(true); ensure(ed, id); push(d.position.x)
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break
                        if (!e.pressed) { e.consume(); break }
                        push(e.position.x); e.consume()
                    }
                    onHeld(false); ed.commit()
                }
            }) {
                val th = (44f - 4f * press).dp.toPx(); val top = (size.height - th) / 2
                val bar = (5f - 2f * press).dp.toPx(); val gap = 5.dp.toPx()
                val x = (frac * size.width).coerceIn(bar / 2, size.width - bar / 2)
                val big = CornerRadius(16.dp.toPx()); val small = CornerRadius(4.dp.toPx())
                fun piece(l: Float, r: Float, color: Color, leftBig: Boolean) {
                    if (r - l < 1f) return
                    drawPath(Path().apply {
                        addRoundRect(RoundRect(Rect(l, top, r, top + th), topLeft = if (leftBig) big else small, bottomLeft = if (leftBig) big else small,
                            topRight = if (leftBig) small else big, bottomRight = if (leftBig) small else big))
                    }, color)
                }
                piece(0f, x - bar / 2 - gap, cs.primary, true)
                piece(x + bar / 2 + gap, size.width, cs.secondaryContainer, false)
                drawRoundRect(cs.primary, Offset(x - bar / 2, (size.height - 52.dp.toPx()) / 2), Size(bar, 52.dp.toPx()), CornerRadius(bar / 2))
            }
            Text("Radius", Modifier.align(Alignment.CenterStart).padding(start = 16.dp), color = if (frac > .24f) cs.onPrimary else cs.onSecondaryContainer, fontSize = 13.sp, fontWeight = FontWeight(750))
            Text("${(value * 100).roundToInt()}%", Modifier.align(Alignment.CenterEnd).padding(end = 16.dp), color = if (frac > .86f) cs.onPrimary else cs.onSecondaryContainer, fontSize = 15.sp, fontWeight = FontWeight(800))
        }
    }
}
