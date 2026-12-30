package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.*

/* =====================================================================================
 * TransitionAdjust.kt — pengaturan transisi pustaka, bergaya wizard:
 *   Adjust ─┬─ Easing   : 4 kartu kurva
 *           ├─ Settings : slider besar (angka tunggal)
 *           ├─ Axes     : slider X / Y (vektor)
 *           ├─ Colors   : palet
 *           └─ Options  : sakelar
 * Kelompok dibaca otomatis dari parameter tiap shader; yang kosong tidak muncul.
 * Transisi yang hanya punya easing langsung membuka kartu kurvanya.
 * ===================================================================================== */

private enum class TrGroup(val title: String) { Easing("Easing"), Settings("Settings"), Axes("Axes"), Colors("Colors"), Options("Options") }

private fun trParamsOf(all: List<TrParam>, g: TrGroup): List<TrParam> = when (g) {
    TrGroup.Easing -> emptyList()
    TrGroup.Settings -> all.filter { !it.isColor && !it.isBool && it.def.size == 1 }
    TrGroup.Axes -> all.filter { !it.isColor && !it.isBool && it.def.size > 1 }
    TrGroup.Colors -> all.filter { it.isColor }
    TrGroup.Options -> all.filter { it.isBool }
}

private val TR_EASES = listOf("Linear", "Smooth", "Ease in", "Ease out")   // indeks = nilai "_ease" (lihat trEase)

private fun paramLabel(q: TrParam) = spacedName(q.name.replaceFirstChar { it.uppercase() }).replace('_', ' ')

private fun trChild(ed: EditorState, layer: Int, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = false, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content).also { it.layer = layer; it.fast = true })

internal fun openTrAdjust(ed: EditorState, id: String, st: TrSheet, from: TrOrigin? = null) {
    val type = ed.clipOf(id)?.trans?.type ?: return
    if (type == "none") return
    val spec = PanelSpec(.46f, fromDock = false, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true) { TrAdjustHub(ed, id, st, from) }
    spec.layer = 2; spec.fast = true
    spec.middle = { TrReset(ed, id, st) }   // sebaris Back / undo / redo
    ed.openChild(spec)
}

@Composable
private fun TrReset(ed: EditorState, id: String, st: TrSheet) {
    val cs = MaterialTheme.colorScheme
    val tr = ed.clipOf(id)?.trans ?: return
    val def = min(.8, st.maxD)
    val any = tr.p.isNotEmpty() || abs(tr.dur - def) > 1e-6
    val a by animateFloatAsState(if (any) 1f else .4f, label = "tr-reset-a")
    Row(
        Modifier.height(48.dp).graphicsLayer { alpha = a }.clip(CircleShape).background(cs.surfaceContainerHigh)
            .clickable(enabled = any) {
                ed.modify(id) { x -> x.copy(trans = x.trans?.copy(dur = def, p = emptyMap())) }; ed.commit(); ed.hap.confirm(); st.restart++
            }.padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Ic(Sym.Refresh, tint = cs.onSurface, size = 20.dp)
        Text("Reset", Modifier.padding(start = 8.dp), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
    }
}

private fun trPut(ed: EditorState, id: String, k: String, v: Double) {
    ed.modify(id) { x -> x.copy(trans = x.trans?.let { t -> t.copy(p = t.p + (k to v)) }) }
}

private fun trDrop(ed: EditorState, id: String, k: String) {
    ed.modify(id) { x -> x.copy(trans = x.trans?.let { t -> t.copy(p = t.p - k) }) }
}

/** Kerangka halaman: header ringkas, judul + nama transisi, lalu isinya. */
@Composable
private fun TrPage(ed: EditorState, id: String, title: String, restart: Int, body: @Composable ColumnScope.(Trans, String) -> Unit) {
    val c = ed.clipOf(id)
    val tr = c?.trans
    val page = LocalPage.current
    if (c == null || tr == null || tr.type == "none" || (title != "Adjust" && title != "Easing" && !tr.type.startsWith(GL_TR))) {
        // mis. setelah undo: transisinya tidak punya pengaturan lagi, naik satu halaman
        if (page == null || page.isB) LaunchedEffect(Unit) { if (c == null) ed.closePanel() else ed.sheetBack() }
        return
    }
    TransPreview(ed, id, restart)
    val cs = MaterialTheme.colorScheme
    val name = tr.type.removePrefix(GL_TR)
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(10.dp))
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().trNav().padding(start = 16.dp, end = 16.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.trLag(0, true).fillMaxWidth().height(40.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight(800), letterSpacing = (-.3).sp, maxLines = 1)
                    Text(transName(tr.type), Modifier.weight(1f).padding(start = 12.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(600),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                body(tr, name)
            }
        }
    }
}

/* ================= Adjust (induk wizard) ================= */

@Composable
private fun TrAdjustHub(ed: EditorState, id: String, st: TrSheet, from: TrOrigin?) {
    val clock = rememberClock()
    TrPage(ed, id, "Adjust", st.restart) { tr, name ->
        val cs = MaterialTheme.colorScheme
        val lib = tr.type.startsWith(GL_TR)   // bawaan hanya punya durasi
        val params = remember(name) { if (lib) FxAssets.paramsOf(name) else emptyList() }
        val groups = TrGroup.values().filter { it == TrGroup.Easing || trParamsOf(params, it).isNotEmpty() }
        // durasi satu-satunya slider di sheet ini: jadikan tokoh utama
        val solo = groups.size <= 2 && TrGroup.Settings !in groups && TrGroup.Axes !in groups
        val r24 = with(LocalDensity.current) { 28.dp.toPx() }
        val split = if (from == null) Modifier else Modifier.trSplit(from, cs.surfaceContainerHigh, { r24 })
        if (solo) HeroSlider(
            "Duration",
            RailSlider(
                { ed.clipOf(id)?.trans?.dur ?: tr.dur }, .1, max(.25, st.maxD), .05, min(.8, st.maxD),
                { v -> ed.modify(id) { it.copy(trans = it.trans?.copy(dur = v)) } }, { st.restart++; ed.commit() },
                { String.format(Locale.US, "%.2fs", ed.clipOf(id)?.trans?.dur ?: tr.dur) },
            ),
            Modifier.weight(1f).fillMaxWidth().then(split).clip(RoundedCornerShape(28.dp)).background(cs.surfaceContainer),
        ) else TrDurationSlider(
            value = tr.dur, min = .1, max = max(.25, st.maxD), step = .05, def = min(.8, st.maxD), enabled = true,
            onChange = { v -> ed.modify(id) { it.copy(trans = it.trans?.copy(dur = v)) } },
            onEnd = { st.restart++; ed.commit() },
            modifier = Modifier.fillMaxWidth().height(56.dp).then(split).trLag(0),
        )
        // jumlah ganjil: Easing selebar penuh, sisanya berpasangan
        val rows = if (groups.isEmpty()) emptyList() else if (groups.size % 2 == 1) listOf(listOf(groups[0])) + groups.drop(1).chunked(2) else groups.chunked(2)
        if (rows.isNotEmpty()) Column(if (solo) Modifier.height(72.dp).fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEachIndexed { r, row ->
                Row(Modifier.weight(1f).fillMaxWidth().trLag(r), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { g ->
                        val list = trParamsOf(params, g)
                        val ease = (tr.p["_ease"] ?: 0.0).roundToInt().coerceIn(0, TR_EASES.lastIndex)
                        val changed = if (g == TrGroup.Easing) ease != 0 || "_cu" in tr.p else list.any { q -> q.def.indices.any { tr.p.containsKey(q.key(it)) } }
                        val sub = when (g) {
                            TrGroup.Easing -> if ("_cu" in tr.p) "Custom" else TR_EASES[ease]
                            TrGroup.Settings -> if (list.size == 1) paramLabel(list[0]) else "${list.size} sliders"
                            TrGroup.Axes -> if (list.size == 1) paramLabel(list[0]) else "${list.size} controls"
                            TrGroup.Colors -> if (list.size == 1) paramLabel(list[0]) else "${list.size} colors"
                            TrGroup.Options -> if (list.size == 1) paramLabel(list[0]) else "${list.size} switches"
                        }
                        val hubBg = if (changed) cs.primaryContainer else cs.surfaceContainerHigh
                        val hubSplit = if (from == null) Modifier else Modifier.trSplit(from, hubBg, { r24 }, .05f * (r + 1))
                        TrHubCard(ed, g.title, sub, changed, Modifier.weight(1f).fillMaxHeight().then(hubSplit), { o ->
                            trChild(ed, 3) {
                                when (g) {
                                    TrGroup.Easing -> TrEasingPage(ed, id, o)
                                    TrGroup.Settings, TrGroup.Axes -> TrSliderPage(ed, id, g, o)
                                    TrGroup.Colors -> TrColorPage(ed, id, o)
                                    TrGroup.Options -> TrOptionPage(ed, id, o)
                                }
                            }
                        }) { art ->
                            when (g) {
                                TrGroup.Easing -> TrCurveArt(ease, cs.primary, clock, art, trCustom(tr.p))
                                TrGroup.Settings -> TrSliderArt(cs.primary, clock, art)
                                TrGroup.Axes -> TrAxesArt(cs.primary, clock, art)
                                TrGroup.Colors -> TrColorArt(list.map { q -> tr.p[q.name]?.toLong()?.toInt() ?: q.defColor() }, clock, art)
                                TrGroup.Options -> TrSwitchArt(cs.primary, cs.surfaceContainerHighest, cs.onPrimary, clock, art)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Kartu pintu ke satu kelompok; saat diketuk menjadi asal belahan halaman berikutnya. */
@Composable
internal fun TrHubCard(
    ed: EditorState, title: String, sub: String, changed: Boolean, modifier: Modifier,
    onOpen: (TrOrigin) -> Unit, art: @Composable (Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (changed) cs.primaryContainer else cs.surfaceContainerHigh, spring(1f, 500f), label = "hubc-bg")
    val fg = if (changed) cs.onPrimaryContainer else cs.onSurface
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .94f)
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val radius = 24.dp
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    BoxWithConstraints(
        modifier.onGloballyPositioned { at[0] = it }.jellyScale(jelly).clip(RoundedCornerShape(radius)).background(bg)
            .clickable(src, LocalIndication.current) {
                val r = at[0].rootRect() ?: return@clickable
                ed.hap.tick(); onOpen(TrOrigin(r, bg, radiusPx))
            },
    ) {
        val words: @Composable (Alignment.Horizontal) -> Unit = { align ->
            Column(horizontalAlignment = align) {
                Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight(800), maxLines = 1)
                Text(sub, color = fg.copy(alpha = .72f), fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (maxHeight < 104.dp) Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            art(Modifier.size(40.dp))
            Box(Modifier.padding(start = 12.dp)) { words(Alignment.Start) }
        } else Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { art(Modifier.fillMaxHeight().aspectRatio(1.3f, true)) }
            words(Alignment.CenterHorizontally)
        }
    }
}

/* ---------- gambar kartu (bentuk geometris bergerak) ---------- */

@Composable
private fun TrCurveArt(ease: Int, color: Color, clock: () -> Float, modifier: Modifier, custom: Ease? = null) {
    val path = remember { Path() }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        fun pt(p: Float) = Offset(w * (.08f + .84f * p), h * (.86f - .72f * (custom?.let { evalEase(it, p.toDouble()) } ?: trEase(ease.toDouble(), p.toDouble())).toFloat()))
        path.reset()
        for (i in 0..32) { val q = pt(i / 32f); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
        drawPath(path, color.copy(alpha = .5f), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val p = ((clock() % 1.6f) / 1.15f).coerceAtMost(1f)
        drawCircle(color, 5.dp.toPx(), pt(p))
    }
}

@Composable
private fun TrSliderArt(color: Color, clock: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val t = clock(); val sw = 6.dp.toPx(); val l = size.width * .1f; val w = size.width * .8f
        for (i in 0..2) {
            val y = size.height * (.24f + .26f * i)
            val x = l + w * (.5f + .36f * sin(t * 1.7f + i * 2.1f))
            drawLine(color.copy(alpha = .25f), Offset(l, y), Offset(l + w, y), sw, StrokeCap.Round)
            drawLine(color, Offset(l, y), Offset(x, y), sw, StrokeCap.Round)
            drawCircle(color, sw * .95f, Offset(x, y))
        }
    }
}

@Composable
private fun TrAxesArt(color: Color, clock: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val t = clock() * 1.5f; val s = size.minDimension * .42f
        val p = Offset(center.x + s * .7f * cos(t), center.y + s * .55f * sin(t * 1.3f))
        val sw = 3.dp.toPx()
        drawLine(color.copy(alpha = .25f), Offset(center.x - s, p.y), Offset(center.x + s, p.y), sw, StrokeCap.Round)
        drawLine(color.copy(alpha = .25f), Offset(p.x, center.y - s), Offset(p.x, center.y + s), sw, StrokeCap.Round)
        drawCircle(color, 6.dp.toPx(), p)
    }
}

@Composable
private fun TrColorArt(colors: List<Int>, clock: () -> Float, modifier: Modifier) {
    val ring = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val n = colors.size.coerceIn(1, 4)
        val r = size.minDimension * .3f
        val step = r * 1.05f
        val x0 = center.x - step * (n - 1) / 2f
        for (i in 0 until n) {
            val o = Offset(x0 + step * i, center.y + sin(clock() * 2.2f + i * 1.3f) * r * .14f)
            drawCircle(Color(colors[i]), r, o)
            drawCircle(ring, r, o, style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun TrSwitchArt(on: Color, off: Color, knob: Color, clock: () -> Float, modifier: Modifier) {
    Canvas(modifier) {
        val h = min(size.height * .5f, size.width * .46f); val w = h * 1.8f
        val l = center.x - w / 2; val t = center.y - h / 2
        val u = ((clock() % 2.4f) - 1.2f)
        val k = sstep(0f, .25f, u) - sstep(0f, .25f, u + 1.2f) + 1f   // 0..1 bolak-balik dengan jeda
        val f = k.coerceIn(0f, 1f)
        drawRoundRect(androidx.compose.ui.graphics.lerp(off, on, f), Offset(l, t), Size(w, h), CornerRadius(h / 2))
        drawCircle(androidx.compose.ui.graphics.lerp(on, knob, f), h * (.28f + .08f * f), Offset(l + h / 2 + (w - h) * f, center.y))
    }
}

/* ================= Easing ================= */

@Composable
private fun TrEasingPage(ed: EditorState, id: String, origin: TrOrigin?) {
    var restart by remember { mutableIntStateOf(0) }
    val clock = rememberClock()
    TrPage(ed, id, "Easing", restart) { tr, _ ->
        val cs = MaterialTheme.colorScheme
        val cur = (tr.p["_ease"] ?: 0.0).roundToInt()
        val density = LocalDensity.current
        TR_EASES.indices.chunked(2).forEachIndexed { r, pair ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { mode ->
                    val on = mode == cur
                    val radius by animateDpAsState(if (on) 44.dp else 22.dp, spring(.45f, 360f), label = "tre-r")
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHigh, tween(200), label = "tre-bg")
                    val fg = if (on) cs.onPrimary else cs.onSurface
                    val src = remember { MutableInteractionSource() }
                    val jelly = rememberJelly(src, .92f)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().jellyScale(jelly)
                            .trSplit(origin, bg, { with(density) { radius.toPx() } }, mode * .04f)
                            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp)))
                            .clickable(src, LocalIndication.current) { ed.hap.click(); if (!on) { ed.modify(id) { x -> x.copy(trans = x.trans?.let { t -> t.copy(p = t.p.filterKeys { !it.startsWith("_c") } + ("_ease" to mode.toDouble())) }) }; ed.commit() }; restart++ }
                            .semantics { selected = on }.padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val custom = if (on) trCustom(tr.p) else null
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            TrCurveArt(mode, if (on) cs.onPrimary else cs.primary, clock, Modifier.fillMaxSize(), custom)
                            if (on) EditDot(fg, Modifier.align(Alignment.TopEnd)) {
                                openFreeEase(ed, custom ?: trSeed(mode)) { e ->
                                    ed.modify(id) { x -> x.copy(trans = x.trans?.let { t -> t.copy(p = t.p + ("_ease" to mode.toDouble()) + trCustomMap(e)) }) }
                                }
                            }
                        }
                        Text(if (custom != null) "Custom" else TR_EASES[mode], color = fg, fontSize = 13.sp, fontWeight = FontWeight(if (on) 850 else 650), maxLines = 1)
                    }
                }
            }
        }
    }
}

/* ================= slider ================= */

/** Tumpukan kartu yang membelah dari kartu asal; tingginya berbagi ruang dan menggulir bila tidak muat. */
@Composable
private fun ColumnScope.TrCardStack(count: Int, minH: Dp, maxH: Dp, origin: TrOrigin?, card: @Composable (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val radiusPx = with(LocalDensity.current) { 24.dp.toPx() }
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
        val h = ((maxHeight - 8.dp * (count - 1).toFloat()) / count.toFloat()).coerceIn(minH, maxH)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until count) Box(
                Modifier.fillMaxWidth().height(h).trSplit(origin, cs.surfaceContainerHigh, { radiusPx }, min(i, 4) * .05f).clip(RoundedCornerShape(24.dp)),
                Alignment.Center,
            ) { card(i) }
        }
    }
}

/** Nama + angka (ketuk angka = bawaan) + trek tebal. */
@Composable
private fun TrValueSlider(
    ed: EditorState, title: String, value: Double, min: Double, max: Double, step: Double, def: Double, whole: Boolean,
    set: (Double) -> Unit, end: () -> Unit, reset: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val changed = abs(value - def) > 1e-6
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (whole) value.roundToInt().toString() else String.format(Locale.US, "%.2f", value),
                Modifier.padding(start = 8.dp).clip(CircleShape).clickable(enabled = changed) { ed.hap.click(); reset() }.padding(horizontal = 6.dp),
                color = if (changed) cs.primary else cs.onSurfaceVariant,
                style = TextStyle(fontFamily = UiFont, fontSize = 22.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
        DSlider(value, min, max, set, step = step, tall = true, onEnd = end)
    }
}

@Composable
private fun TrSliderPage(ed: EditorState, id: String, group: Any, origin: TrOrigin?) {
    val g = group as TrGroup
    TrPage(ed, id, g.title, 0) { tr, name ->
        val list = remember(name, g) { trParamsOf(FxAssets.paramsOf(name), g) }
        if (list.isEmpty()) { LaunchedEffect(Unit) { ed.sheetBack() }; return@TrPage }
        val axes = g == TrGroup.Axes
        val only = list.singleOrNull()?.takeIf { it.def.size == 1 }
        if (only != null) {
            val cs = MaterialTheme.colorScheme
            val k = only.key(0); val (lo, hi) = only.range(0)
            val r = with(LocalDensity.current) { 28.dp.toPx() }
            fun now() = ed.clipOf(id)?.trans?.p?.get(k) ?: only.def[0]
            HeroSlider(
                paramLabel(only),
                RailSlider(::now, lo, hi, if (only.isInt) 1.0 else if (hi - lo > 20) .5 else .01, only.def[0],
                    { v -> trPut(ed, id, k, v) }, { ed.commit() },
                    { if (only.isInt) now().roundToInt().toString() else String.format(Locale.US, "%.2f", now()) }),
                Modifier.weight(1f).fillMaxWidth().trSplit(origin, cs.surfaceContainerHigh, { r }).clip(RoundedCornerShape(28.dp)),
            )
            return@TrPage
        }
        val tallest = list.maxOf { it.def.size }
        TrCardStack(list.size, if (axes) (44 + 74 * tallest).dp else 96.dp, if (axes) (64 + 82 * tallest).dp else 132.dp, origin) { n ->
            val q = list[n]
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (q.def.size > 1) Text(paramLabel(q), Modifier.padding(horizontal = 18.dp, vertical = 2.dp), color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp, fontWeight = FontWeight(800), maxLines = 1)
                for (i in q.def.indices) {
                    val k = q.key(i); val (lo, hi) = q.range(i)
                    val step = if (q.isInt) 1.0 else if (hi - lo > 20) .5 else .01
                    key(name, k) {
                        TrValueSlider(
                            ed, if (q.def.size == 1) paramLabel(q) else listOf("X", "Y", "Z", "W")[i],
                            tr.p[k] ?: q.def[i], lo, hi, step, q.def[i], q.isInt,
                            { v -> trPut(ed, id, k, v) }, { ed.commit() }, { trDrop(ed, id, k); ed.commit() },
                        )
                    }
                }
            }
        }
    }
}

/* ================= warna ================= */

/** Baris pertama netral (petak pertama = bawaan transisi), dua baris pekat, satu baris lembut. */
private val TR_PALETTE: List<Int> by lazy {
    listOf(0xFFFFFFFF, 0xFFC4C6CF, 0xFF8E9099, 0xFF5E606A, 0xFF2E3036, 0xFF111111,
        0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF32ADE6, 0xFF007AFF,
        0xFF5856D6, 0xFFAF52DE, 0xFFFF2D92, 0xFFA4E04A, 0xFF00E5FF, 0xFFFF6F61, 0xFF8D6E63).map { it.toInt() } +
        doubleArrayOf(25.0, 75.0, 110.0, 150.0, 200.0, 255.0, 330.0).map { oklch(.9, .06, it) }
}
private const val TR_PALETTE_COLS = 7

@Composable
private fun TrColorPage(ed: EditorState, id: String, origin: TrOrigin?) {
    var restart by remember { mutableIntStateOf(0) }
    var which by remember { mutableStateOf("") }
    TrPage(ed, id, "Colors", restart) { tr, name ->
        val cs = MaterialTheme.colorScheme
        val list = remember(name) { trParamsOf(FxAssets.paramsOf(name), TrGroup.Colors) }
        if (list.isEmpty()) { LaunchedEffect(Unit) { ed.sheetBack() }; return@TrPage }
        val q = list.firstOrNull { it.name == which } ?: list[0]
        if (list.size > 1) Row(Modifier.trLag(0, true).fillMaxWidth().height(52.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { p ->
                val on = p.name == q.name
                val r by animateDpAsState(if (on) 26.dp else 16.dp, spring(.5f, 420f), label = "trk-r")
                val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, tween(180), label = "trk-bg")
                val src = remember { MutableInteractionSource() }
                val jelly = rememberJelly(src, .92f)
                Row(
                    Modifier.fillMaxHeight().jellyScale(jelly).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg)
                        .clickable(src, LocalIndication.current) { ed.hap.tick(); which = p.name }.semantics { selected = on }.padding(start = 12.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(tr.p[p.name]?.toLong()?.toInt() ?: p.defColor())).border(1.dp, cs.outlineVariant, CircleShape))
                    Text(paramLabel(p), Modifier.padding(start = 10.dp), color = if (on) cs.onPrimaryContainer else cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1)
                }
            }
        }
        val stored = tr.p[q.name]?.toLong()?.toInt()
        val isDefault = stored == null || stored == q.defColor()
        TrCardStack(1, 160.dp, 260.dp, origin) {
            Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
                val cells: List<Int?> = listOf<Int?>(null) + TR_PALETTE
                cells.chunked(TR_PALETTE_COLS).forEach { row ->
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        row.forEach { col ->
                            val on = if (col == null) isDefault else !isDefault && stored == col
                            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                                TrSwatch(col ?: q.defColor(), col == null, on) {
                                    ed.hap.click()
                                    if (col == null) trDrop(ed, id, q.name) else trPut(ed, id, q.name, col.toDouble())
                                    ed.commit(); restart++
                                }
                            }
                        }
                        repeat(TR_PALETTE_COLS - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Satu warna: bulat; terpilih = morph jadi kotak membulat, sedikit membesar, dengan centang. */
@Composable
private fun TrSwatch(argb: Int, isDefault: Boolean, on: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val jelly = rememberJelly(src, .8f)
    val r by animateDpAsState(if (on) 11.dp else 18.dp, spring(.45f, 420f), label = "trs-r")
    val grow by animateFloatAsState(if (on) 1.12f else 1f, spring(.45f, 420f), label = "trs-s")
    val col = Color(argb)
    val shape = RoundedCornerShape(r.coerceAtLeast(0.dp))
    val clear = col.alpha < .5f
    val mark = if (clear) cs.onSurface else if (col.red * .299f + col.green * .587f + col.blue * .114f > .55f) Color(0xFF111111) else Color.White
    Box(
        Modifier.size(34.dp).jellyScale(jelly).graphicsLayer { scaleX = grow; scaleY = grow }.clip(shape).background(col).border(1.dp, cs.outlineVariant, shape)
            .clickable(src, null, onClick = onClick).semantics { selected = on; contentDescription = if (isDefault) "Default color" else "Color" },
        Alignment.Center,
    ) {
        if (on) Ic(Sym.Check, tint = mark, size = 20.dp)
        else if (isDefault) Ic(Sym.Refresh, tint = mark, size = 18.dp)
    }
}

/* ================= sakelar ================= */

@Composable
private fun TrOptionPage(ed: EditorState, id: String, origin: TrOrigin?) {
    var restart by remember { mutableIntStateOf(0) }
    TrPage(ed, id, "Options", restart) { tr, name ->
        val cs = MaterialTheme.colorScheme
        val list = remember(name) { trParamsOf(FxAssets.paramsOf(name), TrGroup.Options) }
        if (list.isEmpty()) { LaunchedEffect(Unit) { ed.sheetBack() }; return@TrPage }
        TrCardStack(list.size, 76.dp, 96.dp, origin) { n ->
            val q = list[n]
            val on = (tr.p[q.name] ?: q.def[0]).roundToInt() != 0
            fun flip(v: Boolean) { trPut(ed, id, q.name, if (v) 1.0 else 0.0); ed.commit(); restart++ }
            Row(Modifier.fillMaxSize().clickable { ed.hap.click(); flip(!on) }.padding(start = 20.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(paramLabel(q), Modifier.weight(1f), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
                DSwitch(on) { flip(it) }
            }
        }
    }
}
