package id.dinduy.splice

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/* Kurva bebas untuk semua tempat yang dulu hanya punya preset: transisi, motion, animasi teks. */
private val TYPES = listOf("bezier" to "Bezier", "spring" to "Spring", "elastic2" to "Elastic", "relastic" to "Elastic reverse", "bounce" to "Bounce")
private fun bz(a: Double, b: Double, c: Double, d: Double) = Ease("bezier", listOf(a, b, c, d))

internal fun trSeed(i: Int) = listOf(bz(0.0, 0.0, 1.0, 1.0), bz(.33, 0.0, .67, 1.0), bz(.32, 0.0, .67, 0.0), bz(.33, 1.0, .68, 1.0))[i.coerceIn(0, 3)]
internal fun motionSeed(id: String) = when (id) { "linear" -> bz(0.0, 0.0, 1.0, 1.0); "snappy" -> bz(.2, .9, .1, 1.0); "overshoot" -> bz(.34, 1.56, .64, 1.0); else -> bz(.2, 0.0, 0.0, 1.0) }

/* motion: disimpan di string ease, "c:<preset asal>|tipe,x1,y1,x2,y2,z" */
internal fun encEase(base: String, e: Ease) = "c:$base|${e.t},${e.p.joinToString(",")},${e.z}"
internal fun baseEaseId(s: String) = if (s.startsWith("c:")) s.substring(2).substringBefore('|') else s
internal fun decEase(s: String): Ease {
    val a = s.substringAfter('|').split(',')
    return Ease(a[0], (1..4).map { a.getOrNull(it)?.toDoubleOrNull() ?: 0.0 }, a.getOrNull(5)?.toDoubleOrNull() ?: .45)
}

/* transisi: disimpan di map parameter (_cu, _c0.._c3, _cz) */
internal fun trCustom(p: Map<String, Double>): Ease? = p["_cu"]?.let { t ->
    Ease(TYPES[t.toInt().coerceIn(0, TYPES.lastIndex)].first, (0..3).map { p["_c$it"] ?: 0.0 }, p["_cz"] ?: .45)
}
internal fun trCustomMap(e: Ease): Map<String, Double> =
    mapOf("_cu" to TYPES.indexOfFirst { it.first == e.t }.coerceAtLeast(0).toDouble(), "_cz" to e.z) + (0..3).associate { "_c$it" to e.p[it] }
internal fun trEaseOf(p: Map<String, Double>, x: Double): Double = trCustom(p)?.let { evalEase(it, x) } ?: trEase(p["_ease"] ?: 0.0, x)

@Composable
internal fun EditDot(tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = .18f)).clickable(onClick = onClick), Alignment.Center) { Ic(Sym.Edit, tint = tint, size = 18.dp) }
}

internal fun openFreeEase(ed: EditorState, init: Ease, apply: (Ease) -> Unit) {
    ed.panelSub(onClose = { ed.commit() }, frac = .62f) { FreeEasePage(ed, init, apply) }
}

/** Grafik: seret titik kontrol bebas; rentang y -0.6..1.6 sehingga bisa overshoot / anticipate. */
@Composable
private fun FreeEasePage(ed: EditorState, init: Ease, apply: (Ease) -> Unit) {
    var e by remember { mutableStateOf(init) }
    val cs = MaterialTheme.colorScheme
    fun set(n: Ease) { e = n; apply(n) }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Kurva", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Chip("Selesai", { ed.commit(); ed.sheetBack() }, height = 36.dp)
        }
        Canvas(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh).padding(14.dp).pointerInput(Unit) {
            var h = 0
            detectDragGestures(onDragStart = { o ->
                fun d(i: Int) = (Offset((e.p[i].toFloat()) * size.width, ((1.6 - e.p[i + 1]) / 2.2).toFloat() * size.height) - o).getDistance()
                h = if (d(0) <= d(2)) 0 else 2
            }, onDragEnd = { ed.commit() }) { ch, _ ->
                ch.consume()
                if (e.t == "bezier") {
                    val q = e.p.toMutableList()
                    q[h] = (ch.position.x / size.width).toDouble().coerceIn(0.0, 1.0)
                    q[h + 1] = (1.6 - 2.2 * ch.position.y / size.height).coerceIn(-.6, 1.6)
                    set(e.copy(p = q))
                }
            }
        }) {
            fun at(x: Double, y: Double) = Offset(x.toFloat() * size.width, ((1.6 - y) / 2.2).toFloat() * size.height)
            for (y in 0..1) drawLine(cs.outlineVariant, at(0.0, y.toDouble()), at(1.0, y.toDouble()), 1.dp.toPx())
            val path = Path()
            for (i in 0..120) { val o = at(i / 120.0, evalEase(e, i / 120.0)); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
            drawPath(path, cs.primary, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            if (e.t == "bezier") for (i in listOf(0, 2)) {
                val o = at(e.p[i], e.p[i + 1])
                drawLine(cs.tertiary, at(i / 2.0, i / 2.0), o, 2.dp.toPx()); drawCircle(cs.tertiary, 10.dp.toPx(), o)
            }
        }
        if (e.t == "spring" || e.t.endsWith("elastic") || e.t == "elastic2") Slider(e.z.toFloat(), { set(e.copy(z = it.toDouble())) }, onValueChangeFinished = { ed.commit() }, valueRange = .12f..0.95f)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((t, name) in TYPES) Chip(name, { set(e.copy(t = t)); ed.commit() }, on = e.t == t, height = 36.dp)
        }
    }
}
