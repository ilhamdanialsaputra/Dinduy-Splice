package id.dinduy.splice

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/* =====================================================================================
 * FilterUI.kt — dua sheet ringkas yang dipecah dari tumpukan Effects (alur gaya YouTube Create):
 *  - Filters : deretan thumbnail (foto contoh di res/drawable-nodpi/filter_sample.jpg) diwarnai
 *              PERSIS dengan fungsi preset yang di-bake jadi LUT, + slider kekuatan.
 *  - Adjust  : 10 penyesuaian (Light + Color) langsung sebagai alat, tanpa harus menambah efek dulu.
 *              Efek Light / Color dibuat otomatis saat slider pertama kali digeser.
 * Sheet Effects tetap ada untuk kontrol lengkap (urutan, blur, kurva, LUT, beberapa efek sekaligus).
 * ===================================================================================== */

/* ---------------- thumbnail filter ---------------- */

internal object FilterThumbs {
    private const val SIDE = 192
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()
    @Volatile private var px: IntArray? = null
    private var w = 0; private var h = 0

    fun peek(id: String): ImageBitmap? = cache[id]

    private fun base(ctx: Context): IntArray? {
        px?.let { return it }
        synchronized(this) {
            px?.let { return it }
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false }
            val b = BitmapFactory.decodeResource(ctx.resources, R.drawable.filter_sample, o) ?: return null
            val k = SIDE.toFloat() / min(b.width, b.height)
            val s = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true) else b
            val arr = IntArray(s.width * s.height); s.getPixels(arr, 0, s.width, 0, 0, s.width, s.height)
            w = s.width; h = s.height; px = arr
            return arr
        }
    }

    /** "none" = foto asli. Selain itu id preset dari COLOR_PRESETS. Dihitung sekali di thread latar, lalu disimpan. */
    suspend fun load(ctx: Context, id: String): ImageBitmap? = cache[id] ?: withContext(Dispatchers.Default) {
        val src = base(ctx) ?: return@withContext null
        val f = if (id == "none") null else colorPreset(id)?.apply
        val out = if (f == null) src.copyOf() else IntArray(src.size).also { o ->
            val c = FloatArray(3)
            for (i in src.indices) {
                val p = src[i]
                c[0] = ((p shr 16) and 255) / 255f; c[1] = ((p shr 8) and 255) / 255f; c[2] = (p and 255) / 255f
                f(c)
                o[i] = (0xFF shl 24) or ((c[0] * 255f + .5f).toInt().coerceIn(0, 255) shl 16) or
                    ((c[1] * 255f + .5f).toInt().coerceIn(0, 255) shl 8) or (c[2] * 255f + .5f).toInt().coerceIn(0, 255)
            }
        }
        val bmp = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        cache[id] = bmp
        bmp
    }
}

internal fun presetIdOf(e: Effect?): String = if (e == null || e.ref.isEmpty()) "none" else e.ref.removePrefix(presetRef(""))

/** Satu ubin filter: foto contoh + nama. Terpilih = sudut membulat (morph) + lencana centang yang meletup. */
@Composable
private fun FilterTile(id: String, label: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val img by produceState(FilterThumbs.peek(id), id) { if (value == null) value = FilterThumbs.load(ctx, id) }
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) 12.dp else if (selected) 30.dp else 18.dp, spring(.55f, 480f), label = "ft-r")
    val k by animateFloatAsState(if (selected) 1f else 0f, spring(.5f, 520f), label = "ft-k")
    val press by animateFloatAsState(if (pr) .92f else 1f, spring(.5f, 700f), label = "ft-p")
    Column(Modifier.width(sdp(78f)).clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(sdp(70f)).graphicsLayer { val s = press * (1f + .05f * k.coerceAtLeast(0f)); scaleX = s; scaleY = s }
                .clip(RoundedCornerShape(r)).background(cs.surfaceContainerHigh),
        ) {
            img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(22.dp).graphicsLayer { val q = k.coerceAtLeast(0f); scaleX = q; scaleY = q }
                    .clip(CircleShape).background(cs.primary),
                Alignment.Center,
            ) { Ic(Icons.Rounded.Check, tint = cs.onPrimary, size = 16.dp) }
        }
        Text(
            label, Modifier.padding(top = 6.dp).fillMaxWidth(), fontSize = ssp(12f), fontWeight = FontWeight(if (selected) 800 else 600),
            color = if (selected) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/** Deretan ubin: Original + semua preset. Ubin terpilih selalu digeser ke tengah. */
@Composable
internal fun FilterStrip(selected: String, onPick: (String) -> Unit) {
    val sc = rememberScrollState()
    val ids = remember { listOf("none" to "Original") + COLOR_PRESETS.map { it.id to it.name } }
    val first = remember { BooleanArray(1) { true } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = 78f * LocalSheetScale.current * dn; val gap = 6f * dn; val lead = 12f * dn
        val idx = ids.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        LaunchedEffect(idx, vw) {
            val t = (lead + idx * (cellW + gap) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t) } else sc.animateScrollTo(t, spring(1f, 320f))
        }
        Row(Modifier.horizontalScroll(sc).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ids.forEach { (pid, name) -> key(pid) { FilterTile(pid, name, pid == selected) { onPick(pid) } } }
        }
    }
}

/**
 * Pemilih filter: thumbnail + slider kekuatan. [e] = efek Filter yang sedang diedit (null = belum ada).
 * [removeOnNone]: "Original" menghapus efek ini (dipakai di sheet Effects maupun Filters).
 */
@Composable
internal fun FilterPicker(ed: EditorState, id: String, e: Effect?, removeOnNone: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        FilterStrip(presetIdOf(e)) { pid ->
            val cur = ed.clipOf(id)?.efx?.firstOrNull { it.id == e?.id }
            when {
                pid == "none" -> if (cur != null && removeOnNone) efxEdit(ed, id) { removeEfx(it, cur.id) }
                cur != null -> if (cur.ref != presetRef(pid)) efxEdit(ed, id) { c -> setEfxRef(if (cur.on) c else toggleEfx(c, cur.id), cur.id, presetRef(pid)) }
                else -> addFilter(ed, id, pid)
            }
        }
        Box(Modifier.fillMaxWidth().height(sdp(54f)).padding(horizontal = 14.dp), Alignment.Center) {
            if (e == null) Text("Tap a look to apply it", color = cs.onSurfaceVariant, fontSize = ssp(13f), fontWeight = FontWeight(650))
            else {
                val key = efxKey(e.id, "amt")
                fun cur(): Double { val c = ed.clipOf(id) ?: return 1.0; return valOf(c, key, (ed.tc - c.start).coerceIn(0.0, c.dur)) }
                val sl = RailSlider({ cur() }, 0.0, 1.0, .01, 1.0, { v -> ed.setProp(id, key, v) }, { ed.commit() }, { "${(cur() * 100).roundToInt()}%" })
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Ic(Icons.Rounded.Opacity, tint = cs.onSurfaceVariant, size = sicon(22f))
                    ExpressiveSlider(sl, Modifier.weight(1f))
                    Text(sl.text(), Modifier.widthIn(min = sdp(44f)), fontSize = ssp(15f), fontWeight = FontWeight(800), maxLines = 1, textAlign = TextAlign.End)
                }
            }
        }
    }
}

internal fun addFilter(ed: EditorState, id: String, pid: String) {
    val c = ed.clipOf(id) ?: return
    if (c.efx.size >= EFX_MAX) { Toasts.show("Maximum $EFX_MAX effects"); return }
    val nid = uid("e")
    efxEdit(ed, id) { setEfxRef(addEfx(it, EFX_FILTER, nid), nid, presetRef(pid)) }
}

private fun prepTool(ed: EditorState, id: String): Clip? {
    val c = ed.clipOf(id) ?: return null
    if (c.isAudioOnly) return null
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    return c
}

/* ---------------- sheet Filters ---------------- */

fun openFiltersLegacy(ed: EditorState, id: String) {
    val c = prepTool(ed, id) ?: return
    // tinggi: atas 8 + header 52 + thumbnail 92 + kekuatan 54 + bawah 18
    ed.openPanel(PanelSpec(.34f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = 252f, flat = true, morph = true) { FiltersPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

@Composable
fun FiltersPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val e = c.efx.firstOrNull { it.type == EFX_FILTER }
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Filters") {
            val name = if (e == null) "Original" else colorPreset(presetIdOf(e))?.name ?: "Filter"
            StatusLine(if (e != null && !e.on) "$name · hidden" else name, e != null && e.on, false)
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 18.dp + navBottom()), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.fillMaxWidth()) { FilterPicker(ed, id, e) }
        }
    }
}

/* ---------------- sheet Adjust ---------------- */

/** Efek pertama bertipe [type]; dibuat (dan dinyalakan) bila belum ada. null = klip terkunci / tumpukan penuh. */
internal fun ensureEfx(ed: EditorState, id: String, type: String): String? {
    if (ed.project.isLockedId(id)) { ed.lockedToast(); return null }
    val c = ed.clipOf(id) ?: return null
    val e = c.efx.firstOrNull { it.type == type }
    if (e != null) { if (!e.on) ed.modify(id) { toggleEfx(it, e.id) }; return e.id }
    if (c.efx.size >= EFX_MAX) { Toasts.show("Maximum $EFX_MAX effects"); return null }
    val nid = uid("e"); ed.modify(id) { addEfx(it, type, nid) }
    return nid
}

internal fun adjustItems(ed: EditorState, id: String, types: List<String> = listOf(EFX_BC, EFX_COLOR)): Pair<List<RailItem>, Int> {
    val out = ArrayList<RailItem>()
    var split = 0
    for (type in types) {
        if (type == EFX_COLOR) split = out.size
        val def = efxDef(type) ?: continue
        for (p in def.params) {
            fun eff(): Effect? = ed.clipOf(id)?.efx?.firstOrNull { it.type == type }
            fun cur(): Double {
                val c = ed.clipOf(id) ?: return p.def; val e = eff() ?: return p.def
                if (!e.on) return p.def
                return valOf(c, efxKey(e.id, p.k), (ed.tc - c.start).coerceIn(0.0, c.dur))
            }
            val sl = RailSlider({ cur() }, p.min, p.max, p.step, p.def,
                { v -> val eid = ensureEfx(ed, id, type) ?: return@RailSlider; ed.setProp(id, efxKey(eid, p.k), v) },
                { ed.commit() }, { efxFmt(p.k, cur()) }, railTrack(p.k))
            out += RailItem(
                "$type:${p.k}", p.label, efxParamIcon(p.k), false, sl,
                curveSeg = { val c = ed.clipOf(id); val e = eff(); if (c == null || e == null) -1 else segAt(c, efxKey(e.id, p.k), ed.tc - c.start) },
                onCurve = { seg -> eff()?.let { openCurve(ed, id, efxKey(it.id, p.k), seg) } },
            ).also { ri -> ri.kfKey = { eff()?.let { efxKey(it.id, p.k) } } }
        }
    }
    return out to split
}

fun openAdjustLegacy(ed: EditorState, id: String) {
    val c = prepTool(ed, id) ?: return
    ed.openPanel(PanelSpec(.40f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { AdjustPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

@Composable
fun AdjustPanel(ed: EditorState, id: String) {
    val ctype by remember(id) { derivedStateOf { ed.clipOf(id)?.type } }
    val type = ctype
    if (type == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val (items, split) = remember(id) { adjustItems(ed, id) }
    val ik = "$id#adj"
    var selKey by remember(id) { mutableStateOf(ed.inspSel[ik] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, type, "Adjust", Icons.Rounded.Tune)
        KeyStrip(ed, id)
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
            val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
            MorphPart(sch, "rail", true, Modifier.fillMaxWidth()) { MorphPart(bch, "rail", false, Modifier.fillMaxWidth()) {
                PropRail(items, idx, split, false, {}) { selKey = items[it].key; ed.inspSel[ik] = selKey }
            } }
        }
    }
}

fun openFilters(ed: EditorState, id: String) = openTool(ed, id, "color")
fun openAdjust(ed: EditorState, id: String) = openTool(ed, id, "color")
