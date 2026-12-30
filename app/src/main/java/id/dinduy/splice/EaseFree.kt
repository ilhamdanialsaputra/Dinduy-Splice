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
        EaseGrow(origin) { CurveScaffold(ed, tg, sess, base, "Easing", Sym.ShowChart, listOf(value.value), false, loop = loop) }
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

/**
 * Kotak easing (transisi & motion). Yang terpilih menggelap dengan ikon edit di tengah; ketuk sekali lagi = sheet kurva.
 * [split] = animasi belah milik halaman pemanggil.
 */
@Composable
internal fun EaseTile(
    ed: EditorState, name: String, on: Boolean, modifier: Modifier, split: @Composable (Color, Dp) -> Modifier,
    onPick: () -> Unit, onEdit: (TrOrigin) -> Unit, compact: Boolean = false, art: @Composable (Color, Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val radius by animateDpAsState(if (on) (if (compact) 28.dp else 40.dp) else (if (compact) 18.dp else 22.dp), spring(.6f, 380f), label = "ez-r")
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(200), label = "ez-bg")
    val k by animateFloatAsState(if (on) 1f else 0f, spring(.62f, 420f), label = "ez-k")
    val fg = if (on) cs.onPrimary else cs.onSurface
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .92f)
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val density = LocalDensity.current
    Box(
        modifier.onGloballyPositioned { at[0] = it }.jellyScale(jelly).then(split(bg, radius))
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))
            .clickable(src, LocalIndication.current) {
                if (!on) { ed.hap.click(); onPick() }
                else at[0].rootRect()?.let { r ->
                    ed.hap.confirm(); onEdit(TrOrigin(r, lerp(bg, Color.Black, .42f), with(density) { radius.toPx() }))
                }
            }
            .semantics { selected = on; if (on) onClick("Edit curve", null) },
    ) {
        art(if (on) cs.onPrimary else cs.primary, Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = if (compact) 24.dp else 30.dp))
        val dim = k.coerceIn(0f, 1f)
        if (dim > .01f) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .42f * dim)))
            Box(
                Modifier.align(Alignment.Center).padding(bottom = if (compact) 18.dp else 0.dp).graphicsLayer { alpha = dim; val z = .5f + .5f * k; scaleX = z; scaleY = z }
                    .size(if (compact) 32.dp else 44.dp).clip(CircleShape).background(Color.Black.copy(alpha = .4f)),
                Alignment.Center,
            ) { Ic(Sym.Edit, tint = Color.White, size = if (compact) 17.dp else 22.dp) }
        }
        Text(
            name, Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            color = if (on) Color.White else fg, fontSize = 13.sp, fontWeight = FontWeight(if (on) 850 else 650), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
