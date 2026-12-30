package id.dinduy.splice

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/* Kurva bebas untuk semua tempat yang dulu hanya punya preset: transisi, motion, animasi teks. */
private val TYPES = listOf("bezier" to "Bezier", "spring" to "Spring", "elastic2" to "Elastic", "relastic" to "Elastic reverse", "bounce" to "Bounce", "elastic" to "Elastic out", "hold" to "Hold")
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

/** Sheet kurva untuk easing tanpa keyframe: tampilan sama persis dengan kurva keyframe, tumbuh dari kotak [origin]. */
internal fun openFreeEase(
    ed: EditorState, init: Ease, origin: TrOrigin? = null, span: () -> Double = { 1.0 }, seek: (Double) -> Unit = {}, loop: Pair<Double, Double>? = null, apply: (Ease) -> Unit,
) {
    if (ed.playing) ed.pause()
    val t0 = ed.t
    val value = mutableStateOf(init)
    val tg = CurveTarget({ value.value }, { value.value = it; apply(it) }, span, seek)
    val sess = CurveSession(init)
    val base = ed.subs.size + 1
    ed.panelSub(onClose = { ed.commit(); ed.seekTo(t0) }, frac = .62f) {
        EaseGrow(origin) { CurveScaffold(ed, tg, sess, base, "Easing", Sym.ShowChart, listOf(value.value), false, loop = loop, header = false) }
    }
}

/** Container transform: sheet tumbuh dari kotak yang diketuk, dan menyusut kembali ke sana saat Back. */
@Composable
private fun EaseGrow(origin: TrOrigin?, content: @Composable () -> Unit) {
    val ch = LocalSubMorph.current
    val surface = MaterialTheme.colorScheme.surface
    val at = remember { arrayOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { at[0] = it.positionInRoot() }.drawBehind {
        if (origin == null || ch == null) return@drawBehind
        val q = ch.p().coerceIn(0f, 1f)
        if (q >= 1f || q <= 0f) return@drawBehind
        val box = androidx.compose.ui.geometry.lerp(origin.rect.translate(-at[0].x, -at[0].y), Rect(Offset.Zero, size), q)
        val color = lerp(origin.color, surface, sstep(0f, .6f, q)).copy(alpha = sstep(0f, .12f, q))
        drawRoundRect(color, box.topLeft, box.size, CornerRadius(origin.radius + (32.dp.toPx() - origin.radius) * q))
    }) { content() }
}

/** Tombol kurva untuk rel: gambar kurva + nama; diketuk langsung membuka sheet kurva. */
@Composable
internal fun EaseButton(ed: EditorState, ease: Ease, modifier: Modifier, onOpen: (TrOrigin) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .95f)
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val radius = 24.dp
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    Row(
        modifier.onGloballyPositioned { at[0] = it }.jellyScale(jelly).clip(RoundedCornerShape(radius)).background(cs.surfaceContainerHigh)
            .clickable(src, LocalIndication.current) { at[0].rootRect()?.let { ed.hap.tick(); onOpen(TrOrigin(it, cs.surfaceContainerHigh, radiusPx)) } }
            .padding(start = 20.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(52.dp, 28.dp)) { drawMiniEase(ease, cs.primary, 3.dp.toPx()) }
        Text(templateName(ease), Modifier.weight(1f).padding(horizontal = 14.dp), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Ic(Sym.ChevronRight, tint = cs.onSurfaceVariant, size = 22.dp)
    }
}
