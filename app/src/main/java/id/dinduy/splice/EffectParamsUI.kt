package id.dinduy.splice

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

/* =====================================================================================
 * EffectParamsUI.kt — halaman satu efek (wizard bertingkat):
 *   bar Nyala | Hapus  +  Amount besar  +  ubin parameter / baris grup
 *   ubin / baris diketuk -> membelah jadi slider besar / daftar slider grup (cucu)
 *   Filter: kartu look -> kisi look. LUT: kartu file -> daftar .cube. Curves: kanal tegak + bidang kurva.
 * ===================================================================================== */

/** Sheet anak: satu efek. */
internal fun openEffect(ed: EditorState, id: String, eid: String, layer: Int = (ed.panel?.layer ?: 1) + 1) {
    val scroll = ScrollState(0)
    val tiles = HashMap<String, Rect>()
    fxChild(ed, split = false, layer = layer) { EffectPage(ed, id, eid, scroll, tiles) }
}

/** Sheet cucu: [key] = "p:<param>" | "g:<grup>" | "looks" | "files". */
private fun openDetail(ed: EditorState, id: String, eid: String, key: String, tiles: HashMap<String, Rect>, color: Color) {
    val origin = FxOrigin({ tiles[key] }, color)
    fxChild(ed, split = true) { DetailPage(ed, id, eid, key, origin) }
}

/** Efek hilang (hapus / undo) -> naik satu tingkat; isi terakhir tetap tergambar selama transisi keluar. */
@Composable
private fun EffectGate(ed: EditorState, id: String, eid: String, body: @Composable (Clip, Effect) -> Unit) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val owner = remember { ed.panel }
    val live = c.efx.firstOrNull { it.id == eid }
    val last = remember { arrayOfNulls<Effect>(1) }
    if (live != null) last[0] = live
    else LaunchedEffect(Unit) { if (ed.panel === owner) ed.sheetBack() }
    val e = live ?: last[0] ?: return
    body(c, e)
}

private fun shortLabel(l: String) = when (l) {
    "Amount of particles" -> "Fill"
    "Protect highlights" -> "Protect"
    else -> l.substringBefore(" (").removeSuffix(" px")
}

private fun lookId(e: Effect) = if (e.ref.isEmpty()) "none" else e.ref.removePrefix(presetRef(""))
internal fun lookName(e: Effect) = colorPreset(lookId(e))?.name ?: "Original"

@Composable
private fun EffectPage(ed: EditorState, id: String, eid: String, scroll: ScrollState, tiles: HashMap<String, Rect>) {
    EffectGate(ed, id, eid) { c, e ->
        val def = efxDef(e.type)
        val cs = MaterialTheme.colorScheme
        FxPage(ed, id, c.type, def?.name ?: "Effect", still = true) {
            if (e.type == EFX_CURVE) CurveEditor(ed, id, c, e)
            else Column(Modifier.fillMaxSize()) {
                FxActions(ed, id, e) {}
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val params = def?.params.orEmpty()
                    val hero = params.firstOrNull { it.k == "amt" }
                    val rest = params.filter { it !== hero }
                    if (e.type == EFX_FILTER) LinkCard(ed, "looks", "Look", lookName(e), tiles, { LookThumb(lookId(e), Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))) }) {
                        openDetail(ed, id, eid, "looks", tiles, cs.surfaceContainerHigh)
                    }
                    if (e.type == EFX_LUT) LinkCard(ed, "files", "LUT file", if (e.ref.isEmpty()) "Choose a .cube file" else LutStore.label(e.ref), tiles, { LeadIcon(Sym.UploadFile) }) {
                        openDetail(ed, id, eid, "files", tiles, cs.surfaceContainerHigh)
                    }
                    if (hero != null) FxParam(ed, id, eid, hero, Modifier.fillMaxWidth().fxLag(1), label = if (e.type == EFX_FILTER || e.type == EFX_LUT) "Strength" else null)
                    val groups = rest.map { it.group }.distinct()
                    when {
                        groups.size >= 2 -> Column(Modifier.fxLag(2), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            groups.forEachIndexed { i, g ->
                                GroupRow(ed, g, rest.filter { it.group == g }, tiles, i == 0, i == groups.lastIndex) {
                                    openDetail(ed, id, eid, "g:$g", tiles, cs.surfaceContainerHigh)
                                }
                            }
                        }
                        rest.size <= 2 -> rest.forEach { p -> FxParam(ed, id, eid, p, Modifier.fillMaxWidth().fxLag(2)) }
                        else -> rest.chunked(2).forEachIndexed { r, row ->
                            Row(Modifier.fillMaxWidth().fxLag(r + 2), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { p ->
                                    ParamTile(ed, id, eid, p, tiles, Modifier.weight(1f)) { openDetail(ed, id, eid, "p:${p.k}", tiles, cs.surfaceContainerHigh) }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailPage(ed: EditorState, id: String, eid: String, key: String, origin: FxOrigin) {
    EffectGate(ed, id, eid) { c, e ->
        val cs = MaterialTheme.colorScheme
        val def = efxDef(e.type)
        FxPage(ed, id, c.type, def?.name ?: "Effect", still = true) {
            when {
                key == "looks" -> LooksGrid(ed, id, e, origin)
                key == "files" -> LutFiles(ed, id, e, origin)
                key.startsWith("g:") -> {
                    val group = key.substring(2)
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(group, Modifier.padding(start = 6.dp).fxAppear(), color = cs.primary, fontSize = 14.sp, fontWeight = FontWeight(750), maxLines = 1)
                        def?.params.orEmpty().filter { it.group == group && it.k != "amt" }.forEachIndexed { i, p ->
                            FxParam(ed, id, eid, p, Modifier.fillMaxWidth(), origin = origin, delay = min(i, 5) * .045f)
                        }
                    }
                }
                else -> def?.params?.firstOrNull { it.k == key.substring(2) }?.let { p ->
                    Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp)) {
                        FxParam(ed, id, eid, p, Modifier.fillMaxSize(), origin = origin, big = true)
                    }
                }
            }
        }
    }
}

/* ================= bar aksi ================= */

/** Nyala / mati dan hapus di tempat yang jelas, di atas parameter. */
@Composable
private fun FxActions(ed: EditorState, id: String, e: Effect, extra: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    fun toggle() = efxEdit(ed, id) { toggleEfx(it, e.id) }
    val bg by animateColorAsState(if (e.on) cs.primaryContainer else cs.surfaceContainerHigh, spring(1f, 500f), label = "on-bg")
    val radius by animateDpAsState(if (e.on) 24.dp else 16.dp, spring(.5f, 450f), label = "on-r")
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp).height(48.dp).fxLag(0),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(bg).clickable { toggle() }.padding(start = 18.dp, end = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (e.on) "On" else "Off", Modifier.weight(1f), color = if (e.on) cs.onPrimaryContainer else cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
            DSwitch(e.on) { toggle() }
        }
        extra()
        IBtn(Sym.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, bg = cs.errorContainer, tint = cs.onErrorContainer)
    }
}

/* ================= parameter ================= */

/** Slider keyframe-aware untuk satu parameter; nilai terakhir diingat supaya tidak melompat saat efek dihapus. */
@Composable
private fun rememberParam(ed: EditorState, id: String, eid: String, p: EfxParam): RailSlider {
    val k = efxKey(eid, p.k)
    val last = remember(k) { doubleArrayOf(p.def) }
    val read = {
        val c = ed.clipOf(id)
        if (c != null && c.efx.any { it.id == eid }) last[0] = valOf(c, k, (ed.tc - c.start).coerceIn(0.0, c.dur))
        last[0]
    }
    return RailSlider(read, p.min, p.max, p.step, p.def, { v -> ed.setProp(id, k, v) }, { ed.commit() }, { efxParamFmt(p, read()) })
}

@Composable
private fun FxParam(
    ed: EditorState, id: String, eid: String, p: EfxParam, modifier: Modifier,
    label: String? = null, origin: FxOrigin? = null, delay: Float = 0f, big: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val k = efxKey(eid, p.k)
    val sl = rememberParam(ed, id, eid, p)
    val v = sl.value()
    val choices = efxChoices(p)
    val changed = abs(v - p.def) > 1e-6
    val radius by animateDpAsState(if (changed && choices == null) 32.dp else 22.dp, spring(.55f, 380f), label = "pm-r")
    val r = radius.coerceAtLeast(0.dp)
    val name = label ?: shortLabel(p.label)
    val c = ed.clipOf(id)
    val seg = if (c == null) -1 else segAt(c, k, ed.tc - c.start)
    Column(
        modifier.fxSplit(origin, cs.surfaceContainerHigh, r, delay).clip(RoundedCornerShape(r)).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = if (big) Arrangement.Center else Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (choices != null) {
            val cols = if (choices.size <= 3 && choices.all { it.length <= 8 }) choices.size else 2
            val sel = v.roundToInt()
            Text(name, Modifier.fillMaxWidth().padding(bottom = 8.dp), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
            Column(if (big) Modifier.weight(1f) else Modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.chunked(cols).forEachIndexed { row, list ->
                    Row(if (big) Modifier.weight(1f).fillMaxWidth() else Modifier.height(48.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEachIndexed { j, option ->
                            val i = row * cols + j
                            val on = i == sel
                            val corner by animateDpAsState(if (on) 24.dp else 12.dp, spring(.45f, 420f), label = "opt-r")
                            val fill by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, spring(1f, 600f), label = "opt-bg")
                            Box(
                                Modifier.weight(1f).fillMaxHeight().melar().clip(RoundedCornerShape(corner.coerceAtLeast(0.dp))).background(fill)
                                    .clickable { if (efxAllowed(ed, id)) { ed.setProp(id, k, i.toDouble()); ed.hap.click(); ed.commit() } },
                                Alignment.Center,
                            ) { Text(option, color = if (on) cs.onPrimary else cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight(if (on) 800 else 650), maxLines = 1) }
                        }
                        repeat(cols - list.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        } else {
            val hue = p.fmt == "d" && p.min == 0.0 && p.max == 360.0
            val dot: @Composable () -> Unit = {
                if (hue) Box(Modifier.padding(end = 8.dp).size(if (big) 28.dp else 16.dp).clip(CircleShape).background(Color.hsv(v.toFloat().coerceIn(0f, 360f), .72f, .95f)))
            }
            val value: @Composable (Int) -> Unit = { size ->
                Text(
                    sl.text(),
                    Modifier.clip(CircleShape).clickable(enabled = changed) { ed.hap.click(); sl.onChange(p.def); sl.onEnd() }.padding(horizontal = 6.dp),
                    color = if (changed) cs.primary else cs.onSurfaceVariant, maxLines = 1,
                    style = TextStyle(fontFamily = UiFont, fontSize = size.sp, fontWeight = FontWeight(800), fontFeatureSettings = "tnum"),
                )
            }
            val curve: @Composable () -> Unit = {
                if (seg >= 0) IBtn(Sym.ShowChart, { openCurve(ed, id, k, seg) }, size = 36.dp, tonal = true)
            }
            if (big) {
                Text(name, color = cs.onSurfaceVariant, fontSize = 15.sp, fontWeight = FontWeight(700), maxLines = 1)
                Row(verticalAlignment = Alignment.CenterVertically) { dot(); value(44); curve() }
                FxSlider(sl, Modifier.padding(top = 8.dp).fillMaxWidth().height(84.dp), 56.dp)
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    curve(); dot(); value(19)
                }
                FxSlider(sl, Modifier.padding(top = 2.dp).fillMaxWidth().height(56.dp), 40.dp)
            }
        }
    }
}

/**
 * Slider Material 3 Expressive ukuran besar: trek tebal, gagang batang dengan celah. Geser relatif dari mana saja,
 * ketuk dua kali = reset, magnet di titik default. Geseran vertikal dilepas ke gulir.
 */
@Composable
private fun FxSlider(sl: RailSlider, modifier: Modifier, trackH: Dp) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val slS by rememberUpdatedState(sl)
    val value = sl.value()
    val vS by rememberUpdatedState(value)
    var down by remember { mutableStateOf(false) }
    var local by remember { mutableStateOf<Float?>(null) }
    val range = (sl.max - sl.min).coerceAtLeast(1e-9)
    val target = local ?: ((value - sl.min) / range).toFloat().coerceIn(0f, 1f)
    val fr by animateFloatAsState(target, if (local != null) spring(1f, 2400f) else spring(.78f, 500f), label = "fxs-f")
    val handleW by animateDpAsState(if (down) 3.dp else 6.dp, spring(.6f, 700f), label = "fxs-w")
    val grow by animateFloatAsState(if (down) 1f else 0f, spring(.45f, 500f), label = "fxs-g")
    val defFr = sl.def?.let { ((it - sl.min) / range).toFloat().coerceIn(0f, 1f) }
    val centered = defFr != null && defFr > .02f && defFr < .98f
    val lastTap = remember { LongArray(1) }
    val path = remember { Path() }
    Canvas(modifier.pointerInput(sl.min, sl.max, sl.step, sl.def) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false)
            val s = slS
            val slop = viewConfiguration.touchSlop
            val usable = (size.width - 12f * density).coerceAtLeast(1f)
            val f0 = ((vS - s.min) / range).toFloat().coerceIn(0f, 1f)
            var claimed = false; var cancelled = false; var lastV = Double.NaN; var lastTick = (f0 * 40).toInt(); var inDef = false
            down = true
            while (true) {
                val ev = awaitPointerEvent(); val ch = ev.changes.firstOrNull { it.id == d.id } ?: break
                if (!ch.pressed) {
                    if (!claimed && !cancelled) {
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
                if (claimed) {
                    var f = (f0 + dx / usable).coerceIn(0f, 1f)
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
                    ch.consume()
                }
            }
            local = null; down = false
            if (claimed && !cancelled) s.onEnd()
        }
    }) {
        val w = size.width; val cy = size.height / 2f
        val h = trackH.toPx(); val pad = 6.dp.toPx()
        val x = pad + fr.coerceIn(0f, 1f) * (w - 2 * pad)
        val hw = handleW.toPx().coerceAtLeast(1f)
        val gap = hw / 2f + 5.dp.toPx()
        val outer = CornerRadius(h * .34f); val inner = CornerRadius(4.dp.toPx())
        fun seg(l: Float, r: Float, color: Color, lc: CornerRadius, rc: CornerRadius) {
            if (r - l < 1.5f) return
            path.reset(); path.addRoundRect(RoundRect(l, cy - h / 2f, r, cy + h / 2f, lc, rc, rc, lc)); drawPath(path, color)
        }
        val on = cs.primary; val off = cs.surfaceContainerHighest
        seg(0f, x - gap, if (centered) off else on, outer, inner)
        seg(x + gap, w, off, inner, outer)
        if (centered && defFr != null) {
            val mid = pad + defFr * (w - 2 * pad)
            if (x > mid) seg(mid, x - gap, on, inner, inner) else seg(x + gap, mid, on, inner, inner)
            if (abs(mid - x) > gap) drawLine(cs.onSurfaceVariant, Offset(mid, cy - h * .28f), Offset(mid, cy + h * .28f), 2.dp.toPx(), StrokeCap.Round)
        }
        if (x < w - 28.dp.toPx()) drawCircle(on, 2.5.dp.toPx(), Offset(w - 12.dp.toPx(), cy))
        val hh = (h + 12.dp.toPx() + 4.dp.toPx() * grow.coerceAtLeast(0f)).coerceAtMost(size.height)
        drawRoundRect(on, Offset(x - hw / 2f, cy - hh / 2f), Size(hw, hh), CornerRadius(hw / 2f))
    }
}

/* ================= kartu pintu ================= */

/** Ubin parameter: nama + nilai. Diketuk = membelah jadi slider besar. */
@Composable
private fun ParamTile(ed: EditorState, id: String, eid: String, p: EfxParam, tiles: HashMap<String, Rect>, modifier: Modifier, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val sl = rememberParam(ed, id, eid, p)
    val changed = abs(sl.value() - p.def) > 1e-6
    val radius by animateDpAsState(if (changed) 32.dp else 20.dp, spring(.5f, 420f), label = "tile-r")
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Column(
        modifier.height(68.dp).onGloballyPositioned { at[0] = it }.melar().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(cs.surfaceContainerHigh)
            .clickable { at[0].rootRect()?.let { tiles["p:${p.k}"] = it }; ed.hap.tick(); onOpen() }
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(shortLabel(p.label), color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sl.text(), color = if (changed) cs.primary else cs.onSurface, fontSize = 19.sp, fontWeight = FontWeight(800), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Baris grup (gaya daftar berkelompok). */
@Composable
private fun GroupRow(ed: EditorState, group: String, params: List<EfxParam>, tiles: HashMap<String, Rect>, first: Boolean, last: Boolean, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val top = if (first) 24.dp else 6.dp; val bottom = if (last) 24.dp else 6.dp
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(
        Modifier.fillMaxWidth().height(60.dp).onGloballyPositioned { at[0] = it }.melar().clip(RoundedCornerShape(top, top, bottom, bottom)).background(cs.surfaceContainerHigh)
            .clickable { at[0].rootRect()?.let { tiles["g:$group"] = it }; ed.hap.tick(); onOpen() }
            .padding(start = 20.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(group, color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(750), maxLines = 1)
            Text(params.joinToString(", ") { shortLabel(it.label) }, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Ic(Sym.ChevronRight, Modifier.padding(start = 8.dp), tint = cs.onSurfaceVariant, size = 22.dp)
    }
}

/** Kartu pintu dengan gambar di kiri (look / file LUT). */
@Composable
private fun LinkCard(
    ed: EditorState, key: String, title: String, value: String, tiles: HashMap<String, Rect>, lead: @Composable () -> Unit, onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val at = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Row(
        Modifier.fillMaxWidth().height(72.dp).fxLag(0).onGloballyPositioned { at[0] = it }.melar().clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh)
            .clickable { at[0].rootRect()?.let { tiles[key] = it }; ed.hap.tick(); onOpen() }
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        lead()
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(650), maxLines = 1)
            Text(value, color = cs.onSurface, fontSize = 17.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Ic(Sym.ChevronRight, tint = cs.onSurfaceVariant, size = 22.dp)
    }
}

@Composable
private fun LeadIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(cs.primaryContainer), Alignment.Center) {
        Ic(icon, tint = cs.onPrimaryContainer, size = 24.dp)
    }
}

/* ================= Filter ================= */

@Composable
private fun LookThumb(pid: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState(FilterThumbs.peek(pid), pid) { value = FilterThumbs.peek(pid) ?: FilterThumbs.load(ctx, pid) }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        img?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
    }
}

/** Kisi semua look; yang terpilih membulat jadi lingkaran. */
@Composable
private fun LooksGrid(ed: EditorState, id: String, e: Effect, origin: FxOrigin) {
    val cs = MaterialTheme.colorScheme
    val selected = lookId(e)
    val state = rememberLazyGridState((COLOR_PRESETS.indexOfFirst { it.id == selected } - 3).coerceAtLeast(0))
    Box(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp).fxSplit(origin, cs.surfaceContainerHigh, 28.dp).clip(RoundedCornerShape(28.dp))) {
        LazyVerticalGrid(
            GridCells.Fixed(3), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(COLOR_PRESETS, key = { it.id }) { preset ->
                val on = preset.id == selected
                val corner by animateIntAsState(if (on) 50 else 18, spring(.55f, 420f), label = "look-r")
                val shape = RoundedCornerShape(percent = corner.coerceIn(0, 50))
                Column(
                    Modifier.melar().clickable {
                        val cur = ed.clipOf(id)?.efx?.firstOrNull { it.id == e.id } ?: return@clickable
                        if (cur.ref != presetRef(preset.id)) efxEdit(ed, id) { cl -> setEfxRef(if (cur.on) cl else toggleEfx(cl, cur.id), cur.id, presetRef(preset.id)) }
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LookThumb(preset.id, Modifier.fillMaxWidth().aspectRatio(1f).border(if (on) 4.dp else 0.dp, if (on) cs.primary else Color.Transparent, shape).clip(shape))
                    Text(preset.name, Modifier.fillMaxWidth().padding(top = 6.dp), color = if (on) cs.primary else cs.onSurfaceVariant, fontSize = 12.sp,
                        fontWeight = FontWeight(if (on) 800 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/* ================= LUT ================= */

private const val LUT_MAX_BYTES = 12 * 1024 * 1024

/** Impor file .cube (disalin ke penyimpanan aplikasi) dan pilih dari yang sudah diimpor. */
@Composable
private fun LutFiles(ed: EditorState, id: String, e: Effect, origin: FxOrigin) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var luts by remember { mutableStateOf(LutStore.list()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { q -> if (q.moveToFirst()) q.getString(0) else null } ?: "LUT.cube"
                    require(name.endsWith(".cube", true)) { "Pick a .cube file" }
                    val bytes = checkNotNull(ctx.contentResolver.openInputStream(uri)) { "Could not open the file" }.use { ins ->
                        // InputStream.readNBytes baru ada di API 33, minSdk 31
                        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536)
                        while (out.size() <= LUT_MAX_BYTES) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                        out.toByteArray()
                    }
                    require(bytes.size <= LUT_MAX_BYTES) { "LUT file is too large" }
                    LutStore.import(name, bytes.decodeToString())
                }
            }
            res.onSuccess { ref -> luts = LutStore.list(); efxEdit(ed, id) { setEfxRef(it, e.id, ref) } }
                .onFailure { Toasts.show(it.message ?: "Could not import this LUT") }
        }
    }
    val missing = e.ref.isNotEmpty() && e.ref !in luts
    Column(
        Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp).fxSplit(origin, cs.surfaceContainerHigh, 28.dp)
            .clip(RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).melar().clip(CircleShape).background(cs.primary).clickable { ed.hap.tick(); pick.launch(arrayOf("*/*")) },
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Ic(Sym.UploadFile, tint = cs.onPrimary, size = 22.dp)
            Text("Import .cube", Modifier.padding(start = 8.dp), color = cs.onPrimary, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        if (missing) Text("Missing: ${LutStore.label(e.ref)}", Modifier.padding(start = 8.dp, bottom = 6.dp), color = cs.error, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (luts.isEmpty()) Text("No LUTs yet", Modifier.fillMaxWidth().padding(top = 16.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.Center)
        luts.forEachIndexed { i, ref ->
            val on = e.ref == ref
            val top = if (i == 0) 20.dp else 6.dp; val bottom = if (i == luts.lastIndex) 20.dp else 6.dp
            val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHighest, spring(1f, 600f), label = "lut-bg")
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(top, top, bottom, bottom)).background(bg)
                    .clickable { if (!on) efxEdit(ed, id) { setEfxRef(it, e.id, ref) } }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(LutStore.label(ref), Modifier.weight(1f), color = if (on) cs.onPrimaryContainer else cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(if (on) 800 else 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (on) Ic(Sym.Check, tint = cs.onPrimaryContainer, size = 22.dp)
            }
        }
    }
}

/* ================= Curves ================= */

/**
 * COLOR Curves (kurva nada). BUKAN Motion curve. Kanal All / R / G / B di kolom tegak, lima titik bisa digeser dan
 * di-keyframe. Nyala, reset, easing, dan hapus ada di bar atas.
 */
@Composable
private fun CurveEditor(ed: EditorState, id: String, c: Clip, e: Effect) {
    val cs = MaterialTheme.colorScheme
    var ch by remember { mutableStateOf(ed.inspSel["$id#crv#${e.id}"] ?: "m") }
    var active by remember { mutableIntStateOf(-1) }       // titik yang terakhir dipegang (diberi halo)
    var dragging by remember { mutableStateOf(false) }
    var loupe by remember { mutableStateOf(Offset.Unspecified) }
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    fun tintOf(k: String) = when (k) { "r" -> Color(0xFFE5484D); "g" -> Color(0xFF30A46C); "b" -> Color(0xFF3E8BFF); else -> cs.primary }
    val keys = curveKeys(e.id, ch)
    val allNow = CURVE_CHANNELS.associateWith { k -> curveKeys(e.id, k).map { evalProp(c, it, tl).toFloat() } }
    val now = allNow[ch] ?: keys.map { evalProp(c, it, tl).toFloat() }
    val ys = now.take(CURVE_PTS); val xs = now.drop(CURVE_PTS)
    // segmen easing: key pertama di kanal ini yang nilainya berubah di sekitar playhead
    val seg = keys.firstNotNullOfOrNull { k -> segAt(c, k, ed.tc - c.start).takeIf { it >= 0 }?.let { k to it } }
    val line = tintOf(ch)
    val halo by animateFloatAsState(if (dragging) 1f else 0f, spring(.6f, 500f), label = "crv-halo")
    val tm = rememberTextMeasurer(cacheSize = 16)
    val hint = remember(cs.onSurfaceVariant) { TextStyle(fontFamily = UiFont, color = cs.onSurfaceVariant.copy(alpha = .75f), fontSize = 10.sp, fontWeight = FontWeight(650)) }
    val readStyle = remember(line) { TextStyle(fontFamily = UiFont, color = line, fontSize = 12.sp, fontWeight = FontWeight(800)) }
    Column(Modifier.fillMaxSize()) {
        FxActions(ed, id, e) {
            IBtn(Sym.Refresh, {
                val flat = List(CURVE_PTS) { it / (CURVE_PTS - 1.0) }
                ed.editCurve(id, e.id, ch) { cl, t -> setCurveChannel(cl, e.id, ch, flat, flat, t) }
                active = -1; ed.hap.click(); ed.commit()
            }, tonal = true)
            if (seg != null) IBtn(Sym.ShowChart, { openCurve(ed, id, seg.first, seg.second) }, sel = true)
        }
        Row(Modifier.weight(1f).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).fxLag(1), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.width(48.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                CURVE_CHANNELS.forEach { k ->
                    val on = k == ch
                    val tint = tintOf(k)
                    val radius by animateDpAsState(if (on) 24.dp else 10.dp, spring(.45f, 420f), label = "crv-r")
                    val fill by animateColorAsState(if (on) tint else cs.surfaceContainerHigh, spring(1f, 600f), label = "crv-c")
                    Box(
                        Modifier.fillMaxWidth().weight(1f).melar().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(fill)
                            .clickable { ed.hap.tick(); ch = k; active = -1; ed.inspSel["$id#crv#${e.id}"] = k },
                        Alignment.Center,
                    ) {
                        Text(if (k == "m") "All" else k.uppercase(), color = if (on) (if (k == "m") cs.onPrimary else Color.White) else (if (k == "m") cs.onSurface else tint),
                            fontSize = 14.sp, fontWeight = FontWeight(800), maxLines = 1)
                    }
                }
            }
            Canvas(
                Modifier.weight(1f).fillMaxHeight().pointLoupe(-56f) { loupe }.clip(RoundedCornerShape(24.dp)).background(cs.surfaceContainerHigh)
                    .pointerInput(id, e.id, ch) {
                        val padX = 14.dp.toPx(); val padT = 14.dp.toPx(); val padB = 22.dp.toPx()
                        var idx = -1
                        var grab = Offset.Zero   // jarak titik ke jari, supaya titik tidak melompat saat dipegang
                        detectDragGestures(
                            onDragStart = start@{ o ->
                                idx = -1
                                val cc = ed.clipOf(id) ?: return@start
                                if (!efxAllowed(ed, id)) return@start
                                val t = (ed.tc - cc.start).coerceIn(0.0, cc.dur)
                                val v = curveKeys(e.id, ch).map { evalProp(cc, it, t).toFloat() }
                                val w = size.width - 2 * padX; val h = size.height - padT - padB
                                val spots = List(CURVE_PTS) { Offset(padX + v[CURVE_PTS + it] * w, padT + (1f - v[it]) * h) }
                                idx = spots.indices.minByOrNull { (spots[it] - o).getDistanceSquared() } ?: -1
                                if (idx >= 0) { grab = spots[idx] - o; active = idx; dragging = true; loupe = spots[idx]; ed.hap.tick() }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                if (idx >= 0) {
                                    val p = change.position + grab
                                    loupe = p
                                    val x = ((p.x - padX) / (size.width - 2 * padX)).toDouble()
                                    val y = 1.0 - (p.y - padT) / (size.height - padT - padB)
                                    ed.editCurve(id, e.id, ch) { cl, t -> moveCurvePoint(cl, e.id, ch, idx, x, y, t) }
                                }
                            },
                            onDragEnd = { dragging = false; loupe = Offset.Unspecified; ed.commit() },
                            onDragCancel = { dragging = false; loupe = Offset.Unspecified; ed.commit() },
                        )
                    },
            ) {
                val dn = density
                val padX = 14.dp.toPx(); val padT = 14.dp.toPx(); val padB = 22.dp.toPx()
                val w = size.width - 2 * padX; val h = size.height - padT - padB
                fun at(x: Float, y: Float) = Offset(padX + x * w, padT + (1f - y) * h)
                val dash = PathEffect.dashPathEffect(floatArrayOf(7f * dn, 6f * dn), 0f)
                fun curvePath(v: List<Float>, close: Boolean): Path {
                    val vy = v.take(CURVE_PTS); val vx = v.drop(CURVE_PTS)
                    val p = Path()
                    for (q in 0..64) { val x = q / 64f; val o = at(x, curveAt(vx, vy, x).coerceIn(0f, 1f)); if (q == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y) }
                    if (close) { p.lineTo(at(1f, 0f).x, at(1f, 0f).y); p.lineTo(at(0f, 0f).x, at(0f, 0f).y); p.close() }
                    return p
                }
                for (q in 1..3) {
                    val f = q / 4f
                    drawLine(cs.outlineVariant, at(f, 0f), at(f, 1f), 1f * dn)
                    drawLine(cs.outlineVariant, at(0f, f), at(1f, f), 1f * dn)
                }
                drawLine(cs.outline, at(0f, 0f), at(1f, 1f), 1.2f * dn, pathEffect = dash)   // acuan: tanpa perubahan
                drawText(tm, "Shadows", Offset(padX, size.height - padB + 5f * dn), hint)
                val hl = tm.measure("Highlights", hint)
                drawText(tm, "Highlights", Offset(padX + w - hl.size.width, size.height - padB + 5f * dn), hint)
                CURVE_CHANNELS.forEach { k -> if (k != ch) allNow[k]?.let { v -> drawPath(curvePath(v, false), tintOf(k).copy(alpha = .3f), style = Stroke(1.6f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
                drawPath(curvePath(now, true), line.copy(alpha = .12f))
                drawPath(curvePath(now, false), line, style = Stroke(3.5f * dn, cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (active in 0 until CURVE_PTS) {
                    val pt = at(xs[active], ys[active])
                    if (halo > .01f) {
                        drawLine(line.copy(alpha = .5f * halo.coerceIn(0f, 1f)), pt, Offset(pt.x, at(0f, 0f).y), 1.4f * dn, pathEffect = dash)
                        drawLine(line.copy(alpha = .5f * halo.coerceIn(0f, 1f)), pt, Offset(padX, pt.y), 1.4f * dn, pathEffect = dash)
                        drawText(tm, "In ${(xs[active] * 100).roundToInt()}%   Out ${(ys[active] * 100).roundToInt()}%", Offset(padX + 8f * dn, padT + 4f * dn), readStyle)
                    }
                }
                for (i in 0 until CURVE_PTS) {
                    val pt = at(xs[i], ys[i]); val on = i == active
                    if (on) drawCircle(line.copy(alpha = .22f), (15f + 7f * halo.coerceAtLeast(0f)) * dn, pt)
                    drawCircle(cs.surface, (if (on) 10f else 8.5f) * dn, pt)
                    drawCircle(line, (if (on) 7f else 6f) * dn, pt)
                }
            }
        }
    }
}
