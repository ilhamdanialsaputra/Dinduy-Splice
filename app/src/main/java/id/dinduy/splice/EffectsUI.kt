package id.dinduy.splice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.animateColorAsState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Canvas
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.provider.OpenableColumns
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.*

/* =====================================================================================
 * EffectsUI.kt — sheet tumpukan efek: baris kartu (urutan, mata, tambah) + PropRail untuk
 * parameter efek terpilih. Komponen slider sama dengan inspektur lain.
 * ===================================================================================== */

private val CHIP_W = 124.dp
private val CHIP_GAP = 6.dp

/** PropDef untuk parameter efek (dipakai rel dan halaman Motion curve). */
internal fun efxPropDef(c: Clip, k: String): PropDef? {
    val p = efxParam(c, k) ?: return null
    return PropDef(k, p.label, p.min, p.max, p.step, efxParamIcon(p.k)) { v -> efxFmt(p.k, v) }
}

/** Format angka parameter efek (dipakai rel efek, sheet Adjust, dan halaman Motion curve). */
internal fun efxFmt(k: String, v: Double): String = when (k) {
    "rad" -> v.roundToInt().toString()
    "hue" -> "${v.roundToInt()}°"
    "ex" -> String.format(java.util.Locale.US, "%+.2f", v)
    "ct", "sat", "amt" -> "${(v * 100).roundToInt()}%"
    else -> (v * 100).roundToInt().toString()
}

internal fun efxParamIcon(k: String) = when (k) {
    "rad" -> Icons.Rounded.BlurOn; "ex" -> Icons.Rounded.Exposure; "br" -> Icons.Rounded.LightMode; "ct" -> Icons.Rounded.Contrast
    "hi" -> Icons.Rounded.WbSunny; "sd" -> Icons.Rounded.DarkMode; "sat" -> Icons.Rounded.InvertColors; "vib" -> Icons.Rounded.Colorize
    "hue" -> Icons.Rounded.Palette; "tmp" -> Icons.Rounded.Thermostat; "tnt" -> Icons.Rounded.Tonality; "amt" -> Icons.Rounded.Opacity
    else -> Icons.Rounded.Timeline
}
private fun efxIcon(type: String) = when (type) {
    EFX_BLUR -> Icons.Rounded.BlurOn; EFX_BC -> Icons.Rounded.LightMode; EFX_COLOR -> Icons.Rounded.Palette
    EFX_FILTER -> Icons.Rounded.FilterVintage; EFX_CURVE -> Icons.Rounded.Timeline; else -> Icons.Rounded.Gradient
}

internal fun efxAllowed(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

internal fun efxEdit(ed: EditorState, id: String, f: (Clip) -> Clip) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id, f); ed.hap.click(); ed.commit()
}

/** Buka sheet efek untuk klip media / teks / shape / group. */
fun openEffects(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { EffectsPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

@Composable
fun EffectsPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var selId by remember(id) { mutableStateOf(ed.inspSel["$id#efx"]) }
    var adding by remember(id) { mutableStateOf(false) }
    val cur = c.efx.firstOrNull { it.id == selId } ?: c.efx.firstOrNull()
    fun select(e: String) { selId = e; ed.inspSel["$id#efx"] = e }

    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Effects", Icons.Rounded.AutoAwesome)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
            // baris efek + rel = SATU bagian morph "rail": tumbuh dari capsule dock dan ikut ke halaman kurva bersama-sama
            val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
            MorphPart(sch, "rail", true, Modifier.fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    EffectRow(ed, id, c, cur?.id, adding || c.efx.isEmpty(), { select(it); adding = false }, { adding = !adding }) { type ->
                        if (c.efx.size >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects")
                        else {
                            val nid = uid("e")
                            efxEdit(ed, id) { addEfx(it, type, nid) }
                            select(nid); adding = false
                        }
                    }
                    // tinggi tetap (label + capsule rel), supaya tidak melompat saat daftar masih kosong
                    Box(Modifier.fillMaxWidth().height((SheetDims.DIAL_H + SheetDims.STAGE_H).dp), Alignment.Center) {
                        AnimatedContent(cur?.id, transitionSpec = {
                            (slideInVertically(spring(.85f, 400f)) { it / 5 } + fadeIn(tween(200, 60))) togetherWith fadeOut(tween(90))
                        }, contentAlignment = Alignment.Center, label = "efx-body") { eid ->
                            val cur = c.efx.firstOrNull { it.id == eid }
                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                        if (cur == null) Text("Pick an effect to start", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(650))
                        else key(cur.id) {
                            when (cur.type) {
                                EFX_CURVE -> CurveEditor(ed, id, c, cur)
                                // filter: deretan thumbnail (sama dengan sheet Filters) + slider kekuatan
                                EFX_FILTER -> FilterPicker(ed, id, cur, removeOnNone = true)
                                else -> EffectRail(ed, id, c, cur)
                            }
                        }
                            }
                        }
                    }
                }
            } }
        }
    }
}

/** Tumbuh bergiliran saat sheet naik, rumus yang sama dengan tile PropRail. */
private fun Modifier.efxGrow(ch: MorphChannel?, i: Int): Modifier = graphicsLayer {
    val gm = ch?.grow("rail") ?: 1f
    if (gm < 1f) {
        val dly = minOf(i, 7) * .05f; val q = sstep(0f, 1f, ((gm - dly) / (1f - dly)).coerceIn(0f, 1f)); val k = .55f + .45f * q
        scaleX = k; scaleY = k; alpha = q
    }
}

@Composable
private fun EffectRail(ed: EditorState, id: String, c: Clip, e: Effect) {
    val items = ArrayList<RailItem>()
    efxDef(e.type)?.params?.forEach { p ->
        val k = efxKey(e.id, p.k)
        efxPropDef(c, k)?.let { items += propItem(ed, id, it, c) }
    }
    if (e.type == EFX_LUT) items.add(0, RailItem("src", "File", Icons.Rounded.UploadFile, e.ref.isNotEmpty()) { LutRow(ed, id, e, Modifier.weight(1f)) })
    items += RailItem("remove", "Remove", Icons.Rounded.Delete, false) {
        Text("Remove effect", Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)
        IBtn(Icons.Rounded.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, sel = true, size = 40.dp)
    }
    val ik = "$id#efx#${e.id}"
    var selKey by remember { mutableStateOf(ed.inspSel[ik] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    PropRail(items, idx, items.size - 1, ed.railOpen, { ed.railOpen = it }) { selKey = items[it].key; ed.inspSel[ik] = selKey }
}

/** Baris efek: kiri diterapkan lebih dulu. Tekan lama lalu geser untuk mengurutkan. Mode tambah mengganti isi dengan pilihan jenis. */
@Composable
private fun EffectRow(
    ed: EditorState, id: String, c: Clip, selected: String?, adding: Boolean,
    onSelect: (String) -> Unit, onToggleAdd: () -> Unit, onAdd: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sch = LocalSheetMorph.current
    val stride = with(LocalDensity.current) { (CHIP_W + CHIP_GAP).toPx() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragX by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val seen = remember { c.efx.map { it.id }.toMutableSet() }

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (c.efx.isNotEmpty()) Box(
            Modifier.padding(end = CHIP_GAP).size(44.dp).efxGrow(sch, 0).clip(CircleShape).background(cs.primaryContainer).clickable { ed.hap.tick(); onToggleAdd() },
            Alignment.Center,
        ) { val turn by animateFloatAsState(if (adding) 45f else 0f, spring(.6f, 450f), label = "efx-add")
            Ic(Icons.Rounded.Add, Modifier.graphicsLayer { rotationZ = turn }, tint = cs.onPrimaryContainer, size = 24.dp) }

        // daftar <-> pilihan tambah: morph dari sisi tombol +
        AnimatedContent(adding, Modifier.weight(1f), transitionSpec = {
            val o = TransformOrigin(0f, .5f)
            (fadeIn(tween(200, 70)) + scaleIn(spring(.75f, 420f), .7f, o)) togetherWith (fadeOut(tween(100)) + scaleOut(tween(160), .7f, o))
        }, label = "efx-mode") { adding ->
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), verticalAlignment = Alignment.CenterVertically) {
            if (adding) EFX_DEFS.forEachIndexed { i, d -> Chip(d.name, { onAdd(d.type) }, Modifier.efxGrow(sch, i + 1), icon = efxIcon(d.type), height = 44.dp) }
            else c.efx.forEachIndexed { i, e ->
                key(e.id) {
                    val on = e.id == selected
                    val dragging = dragId == e.id
                    // geser halus saat urutan berubah, tumbuh dari bulat ke capsule saat baru ditambah
                    val off = remember { Animatable(0f) }
                    var last by remember { mutableIntStateOf(i) }
                    val fresh = remember { seen.add(e.id) }
                    val grow = remember { Animatable(if (fresh) 0f else 1f) }
                    LaunchedEffect(Unit) { grow.animateTo(1f, spring(.65f, 320f)) }
                    LaunchedEffect(i) {
                        if (last != i) {
                            if (dragId == e.id) last = i
                            else { off.snapTo(off.value + (last - i) * stride); last = i; off.animateTo(0f, spring(.8f, 420f)) }
                        }
                    }
                    fun drop() { val from = dragX; scope.launch { off.snapTo(from); dragId = null; dragX = 0f; off.animateTo(0f, spring(.7f, 450f)) }; ed.commit() }
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "efx-bg")
                    val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurface, tween(220), label = "efx-fg")
                    Row(
                        Modifier.width(CHIP_W * (.35f + .65f * grow.value.coerceIn(0f, 1.08f))).height(44.dp).zIndex(if (dragging) 1f else 0f).efxGrow(sch, i + 1)
                            .graphicsLayer { if (dragging) { translationX = dragX; scaleX = 1.06f; scaleY = 1.06f } else translationX = off.value + if (dragId == e.id) 0f else (last - i) * stride }
                            .clip(RoundedCornerShape(if (on) 22.dp else 14.dp)).background(bg)
                            .pointerInput(e.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { if (efxAllowed(ed, id)) { dragId = e.id; dragX = 0f; ed.hap.click(); onSelect(e.id) } },
                                    onDrag = drag@{ ch, d ->
                                        if (dragId != e.id) return@drag
                                        ch.consume(); dragX += d.x
                                        val list = ed.clipOf(id)?.efx ?: return@drag
                                        val i = list.indexOfFirst { it.id == e.id }
                                        val step = if (dragX > stride / 2 && i < list.size - 1) 1 else if (dragX < -stride / 2 && i > 0) -1 else 0
                                        if (step != 0) { ed.modify(id) { moveEfx(it, e.id, i + step) }; dragX -= step * stride; ed.hap.tick() }
                                    },
                                    onDragEnd = { drop() },
                                    onDragCancel = { drop() },
                                )
                            }
                            .clickable { ed.hap.tick(); onSelect(e.id) }
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            efxDef(e.type)?.name ?: e.type, Modifier.weight(1f).graphicsLayer { alpha = if (e.on) 1f else .45f },
                            color = fg, fontSize = 14.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Box(Modifier.size(36.dp).clip(CircleShape).clickable { efxEdit(ed, id) { toggleEfx(it, e.id) } }, Alignment.Center) {
                            Ic(if (e.on) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, tint = fg, size = 20.dp)
                        }
                    }
                }
            }
        }
        }
    }
}

/** Impor file .cube (disalin ke penyimpanan aplikasi) dan pilih dari yang sudah diimpor. */
@Composable
private fun LutRow(ed: EditorState, id: String, e: Effect, modifier: Modifier = Modifier) {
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
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(CHIP_GAP), verticalAlignment = Alignment.CenterVertically) {
        Chip("Import .cube", { pick.launch(arrayOf("*/*")) }, icon = Icons.Rounded.UploadFile, height = 40.dp * LocalSheetScale.current)
        if (e.ref.isNotEmpty() && e.ref !in luts) Chip("Missing: ${LutStore.label(e.ref)}", {}, on = true, height = 40.dp * LocalSheetScale.current)
        luts.forEach { ref -> Chip(LutStore.label(ref), { efxEdit(ed, id) { setEfxRef(it, e.id, ref) } }, on = e.ref == ref, height = 40.dp * LocalSheetScale.current) }
    }
}

private const val LUT_MAX_BYTES = 12 * 1024 * 1024

/** Grafik kurva: pilih kanal, lalu geser salah satu dari lima titik ke arah mana pun. Titik bisa di-keyframe. */
@Composable
private fun CurveEditor(ed: EditorState, id: String, c: Clip, e: Effect) {
    val cs = MaterialTheme.colorScheme
    var ch by remember { mutableStateOf(ed.inspSel["$id#crv#${e.id}"] ?: "m") }
    val tl = (ed.tc - c.start).coerceIn(0.0, c.dur)
    val keys = curveKeys(e.id, ch)
    val now = keys.map { evalProp(c, it, tl).toFloat() }
    val ys = now.take(CURVE_PTS); val xs = now.drop(CURVE_PTS)
    // segmen easing: key pertama di kanal ini yang nilainya berubah di sekitar playhead
    val seg = keys.firstNotNullOfOrNull { k -> segAt(c, k, ed.tc - c.start).takeIf { it >= 0 }?.let { k to it } }
    val line = when (ch) { "r" -> Color(0xFFE5484D); "g" -> Color(0xFF30A46C); "b" -> Color(0xFF3E8BFF); else -> cs.primary }
    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            CURVE_CHANNELS.forEach { k ->
                Box(
                    Modifier.width(44.dp).weight(1f).padding(vertical = 1.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (k == ch) cs.primary else cs.surfaceContainerHighest)
                        .clickable { ed.hap.tick(); ch = k; ed.inspSel["$id#crv#${e.id}"] = k },
                    Alignment.Center,
                ) { Text(if (k == "m") "All" else k.uppercase(), color = if (k == ch) cs.onPrimary else cs.onSurface, fontSize = 12.sp, fontWeight = FontWeight(700)) }
            }
        }
        Canvas(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHigh)
                .pointerInput(id, e.id, ch) {
                    val pad = 10.dp.toPx()
                    var idx = -1
                    var grab = Offset.Zero   // jarak titik ke jari, supaya titik tidak melompat saat dipegang
                    detectDragGestures(
                        onDragStart = start@{ o ->
                            idx = -1
                            val cc = ed.clipOf(id) ?: return@start
                            if (!efxAllowed(ed, id)) return@start
                            val t = (ed.tc - cc.start).coerceIn(0.0, cc.dur)
                            val v = curveKeys(e.id, ch).map { evalProp(cc, it, t).toFloat() }
                            val w = size.width - 2 * pad; val h = size.height - 2 * pad
                            val spots = List(CURVE_PTS) { Offset(pad + v[CURVE_PTS + it] * w, pad + (1f - v[it]) * h) }
                            idx = spots.indices.minByOrNull { (spots[it] - o).getDistanceSquared() } ?: -1
                            if (idx >= 0) { grab = spots[idx] - o; ed.hap.tick() }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            if (idx >= 0) {
                                val p = change.position + grab
                                val x = ((p.x - pad) / (size.width - 2 * pad)).toDouble()
                                val y = 1.0 - (p.y - pad) / (size.height - 2 * pad)
                                ed.editCurve(id, e.id, ch) { cl, t -> moveCurvePoint(cl, e.id, ch, idx, x, y, t) }
                            }
                        },
                        onDragEnd = { ed.commit() }, onDragCancel = { ed.commit() },
                    )
                },
        ) {
            val pad = 10.dp.toPx()
            val w = size.width - 2 * pad; val h = size.height - 2 * pad
            fun at(x: Float, y: Float) = Offset(pad + x * w, pad + (1f - y) * h)
            for (i in 0 until CURVE_PTS) { val x = i / (CURVE_PTS - 1f); drawLine(cs.outlineVariant, at(x, 0f), at(x, 1f), 1.dp.toPx()) }
            drawLine(cs.outlineVariant, at(0f, 0f), at(1f, 1f), 1.dp.toPx())
            var prev = at(0f, curveAt(xs, ys, 0f))
            for (i in 1..64) { val next = at(i / 64f, curveAt(xs, ys, i / 64f)); drawLine(line, prev, next, 2.5.dp.toPx()); prev = next }
            for (i in 0 until CURVE_PTS) drawCircle(line, 5.dp.toPx(), at(xs[i], ys[i]))
        }
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            IBtn(Icons.Rounded.Refresh, {
                val flat = List(CURVE_PTS) { it / (CURVE_PTS - 1.0) }
                ed.editCurve(id, e.id, ch) { cl, t -> setCurveChannel(cl, e.id, ch, flat, flat, t) }
                ed.hap.click(); ed.commit()
            }, tonal = true, size = 40.dp * LocalSheetScale.current)
            if (seg != null) IBtn(Icons.Rounded.ShowChart, { openCurve(ed, id, seg.first, seg.second) }, sel = true, size = 40.dp * LocalSheetScale.current)
            IBtn(Icons.Rounded.Delete, { efxEdit(ed, id) { removeEfx(it, e.id) } }, tonal = true, size = 40.dp * LocalSheetScale.current)
        }
    }
}
