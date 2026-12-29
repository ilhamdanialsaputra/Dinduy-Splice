package id.dinduy.splice

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.*

/* =====================================================================================
 * EffectsUI.kt — sheet Effects (Material 3 Expressive):
 *   Effects (daftar berkelompok) ─┬─ satu efek ── parameter / grup / look / file LUT   (EffectParamsUI.kt)
 *                                 └─ Add effect (9 kategori) ── kisi efek per kategori
 * Transisi: induk <-> anak = geser horizontal ([fxNav], [fxLag]); anak <-> cucu = kartu yang diketuk membelah
 * / berubah bentuk jadi isi halaman berikutnya ([fxSplit]). Gambar kategori ada di FxCategoryArt.kt.
 * ===================================================================================== */

/** PropDef untuk parameter efek (dipakai halaman parameter dan halaman Motion curve). */
internal fun efxPropDef(c: Clip, k: String): PropDef? {
    val p = efxParam(c, k) ?: return null
    return PropDef(k, p.label, p.min, p.max, p.step, efxParamIcon(p.k)) { v -> efxParamFmt(p, v) }
}

/** Pilihan untuk parameter berjenis daftar (fmt "c=A,B,C"), atau null. */
internal fun efxChoices(p: EfxParam): List<String>? = if (p.fmt.startsWith("c=")) p.fmt.substring(2).split(',') else null

/** Format angka satu parameter: efek katalog memakai [EfxParam.fmt], efek bawaan memakai [efxFmt]. */
internal fun efxParamFmt(p: EfxParam, v: Double): String = when (p.fmt.firstOrNull()) {
    'p' -> "${(v * 100).roundToInt()}%"
    'd' -> "${v.roundToInt()}°"
    'x' -> String.format(java.util.Locale.US, "%.2f×", v)
    'i' -> v.roundToInt().toString()
    'f' -> String.format(java.util.Locale.US, "%.2f", v)
    'c' -> efxChoices(p)?.getOrNull(v.roundToInt()) ?: v.roundToInt().toString()
    else -> efxFmt(p.k, v)
}

/** Format angka parameter efek (dipakai halaman efek, sheet Adjust, dan halaman Motion curve). */
internal fun efxFmt(k: String, v: Double): String = when (k) {
    "rad" -> v.roundToInt().toString()
    "hue" -> "${v.roundToInt()}°"
    "ex" -> String.format(java.util.Locale.US, "%+.2f", v)
    "ct", "sat", "amt" -> "${(v * 100).roundToInt()}%"
    else -> (v * 100).roundToInt().toString()
}

internal fun efxParamIcon(k: String) = when (k) {
    "rad" -> Sym.BlurOn; "ex" -> Sym.Exposure; "br" -> Sym.LightMode; "ct" -> Sym.Contrast
    "hi" -> Sym.WbSunny; "sd" -> Sym.DarkMode; "sat" -> Sym.InvertColors; "vib" -> Sym.Colorize
    "hue", "hueA", "hueB", "hueS", "hueH" -> Sym.Palette; "tmp" -> Sym.Thermostat; "tnt" -> Sym.Tonality; "amt" -> Sym.Opacity
    "speed", "shutter" -> Sym.Speed; "angle", "rot", "spin" -> Sym.RotateRight; "cx", "cy", "x", "y", "offx", "offy", "pos", "posx" -> Sym.Target
    "size", "scale", "radius", "width", "len", "dist" -> Sym.Resize; "density", "count", "blocks", "segments", "tiles", "levels", "samples" -> Sym.GridView
    "blur", "soft" -> Sym.BlurOn; "seed" -> Sym.Shuffle; "noise", "grain", "dust" -> Sym.Airwave; "edge" -> Sym.BorderColor
    "sway", "drift", "wobble", "move" -> Sym.Moving; "wind" -> Sym.SwapHoriz; "fall" -> Sym.SwapVert; "zoom" -> Sym.ZoomIn
    else -> Sym.Tune
}
internal fun efxIcon(type: String) = when (type) {
    EFX_BLUR -> Sym.BlurOn; EFX_BC -> Sym.LightMode; EFX_COLOR -> Sym.Palette
    EFX_FILTER -> Sym.FilterVintage; EFX_CURVE -> Sym.Timeline; EFX_LUT -> Sym.GridOn
    else -> catIcon(efxCategory(type))
}
internal fun catIcon(cat: String) = when (cat) {
    "Motion" -> Sym.Moving; "Blur" -> Sym.BlurOn; "Glitch" -> Sym.Shuffle; "Retro" -> Sym.Movie; "Color" -> Sym.Palette
    "Distort" -> Sym.Gesture; "Stylize" -> Sym.AutoFixHigh; "Light" -> Sym.WbSunny; "Particles" -> Sym.AcUnit; else -> Sym.AutoAwesome
}

internal fun efxAllowed(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

internal fun efxEdit(ed: EditorState, id: String, f: (Clip) -> Clip) {
    if (!efxAllowed(ed, id)) return
    ed.modify(id, f); ed.hap.click(); ed.commit()
}

/* ================= navigasi ================= */

/** Buka sheet efek untuk klip media / teks / shape / group. Semua halaman setinggi sama (SHEET_EFFECTS_DP). */
fun openEffects(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    ed.warnBasicPreview(true)
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    val scroll = ScrollState(0)
    ed.openPanel(PanelSpec(.46f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { EffectsPanel(ed, id, scroll) }.also { it.layer = 1 })
    if (!c.isGroup) ed.lockId = id
}

/** [split] true = cucu: halaman baru membelah keluar dari kartu yang diketuk; false = geser horizontal. */
internal fun fxChild(ed: EditorState, split: Boolean, doneBack: Boolean = false, layer: Int = (ed.panel?.layer ?: 1) + 1, trash: (() -> Unit)? = null, content: @Composable () -> Unit) {
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = doneBack, content = content).also { it.layer = layer; it.split = split; it.trash = trash })
}

private fun openEffectPicker(ed: EditorState, id: String) {
    val tiles = HashMap<String, Rect>()
    fxChild(ed, split = false, doneBack = true) { PickerPage(ed, id, tiles) }
}

private fun openCategory(ed: EditorState, id: String, cat: String, tiles: HashMap<String, Rect>) {
    val scroll = ScrollState(0)
    fxChild(ed, split = true, doneBack = true) { CategoryPage(ed, id, cat, tiles, scroll) }
}

/** Tambah efek [type] lalu langsung buka editornya. */
private fun addEffect(ed: EditorState, id: String, type: String, backs: Int) {
    val c = ed.clipOf(id) ?: return
    if (!efxAllowed(ed, id)) return
    if (c.efx.size >= EFX_MAX) { Toasts.show("Maximum $EFX_MAX effects"); return }
    val nid = uid("e")
    efxEdit(ed, id) { keyNewEfx(addEfx(it, type, nid), nid, ed.t) }
    // lapisan lebih tinggi dari halaman pemilih: editor efek baru masuk dari kanan (maju), bukan terbaca sebagai "kembali"
    val from = ed.panel?.layer ?: 1
    repeat(backs) { ed.sheetBack() }
    openEffect(ed, id, nid, from + 1)
}

/* ================= transisi ================= */

/** Keterbukaan transisi (0 = halaman dangkal, 1 = halaman dalam), sama nilainya di kedua halaman. */
private fun fxOpenness(page: PageRole, deeper: Boolean) = if (page.isB == deeper) page.ch.p() else 1f - page.ch.p()

/** Badan halaman: geser penuh (induk <-> anak), atau diam sambil surut sementara cucunya tumbuh. */
@Composable
internal fun Modifier.fxNav(): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val split = LocalPageSplit.current
    return graphicsLayer {
        val q = fxOpenness(page, deeper)
        if (!split) translationX = (size.width + 24.dp.toPx()) * (if (deeper) 1f - q else -q)
        else if (!deeper) {
            alpha = 1f - sstep(0f, .35f, q)
            val k = 1f - .06f * q.coerceIn(0f, 1f); scaleX = k; scaleY = k
        }
    }
}

/** Saat geser, baris bawah sedikit tertinggal: gerak terasa lentur. */
@Composable
internal fun Modifier.fxLag(row: Int): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val split = LocalPageSplit.current
    return graphicsLayer {
        if (!split) { val q = fxOpenness(page, deeper); translationX = (if (deeper) 1f - q else q) * 26.dp.toPx() * row.coerceAtMost(3) }
    }
}

/** Isi halaman cucu yang tidak berasal dari kartu (tab, tombol): menyusul muncul setelah kartunya membesar. */
@Composable
internal fun Modifier.fxAppear(): Modifier {
    val page = LocalPage.current ?: return this
    val deeper = LocalPageDeeper.current
    val split = LocalPageSplit.current
    return graphicsLayer { if (split && deeper) alpha = sstep(.45f, .95f, fxOpenness(page, true)) }
}

/** Kartu asal sebuah halaman cucu: kotaknya (koordinat root) dan warnanya. */
internal class FxOrigin(val rect: () -> Rect?, val color: Color)

/**
 * Bidang yang membelah keluar dari kartu asal: posisi, ukuran, sudut, dan warnanya berubah bentuk; isinya menyusul.
 * Di halaman biasa (atau tanpa asal) hanya menggambar latar membulat.
 */
@Composable
internal fun Modifier.fxSplit(origin: FxOrigin?, color: Color, radius: Dp, delay: Float = 0f): Modifier {
    val page = LocalPage.current
    val deeper = LocalPageDeeper.current
    val split = LocalPageSplit.current
    val at = remember { arrayOf(Offset.Zero) }
    fun progress(): Float =
        if (origin == null || page == null || !deeper || !split) 1f else ((fxOpenness(page, true) - delay) / (1f - delay)).coerceAtLeast(0f)
    return onGloballyPositioned { at[0] = it.positionInRoot() }
        .drawBehind {
            val k = progress()
            val from = origin?.rect?.invoke()?.translate(-at[0].x, -at[0].y)
            val to = Rect(Offset.Zero, size)
            val box = if (from == null) to else lerp(from, to, k)
            val c = k.coerceIn(0f, 1f)
            val r = (24.dp.toPx() * (1f - c) + radius.toPx() * c).coerceAtLeast(0f)
            val col = if (origin == null) color else lerp(origin.color, color, sstep(0f, .7f, c)).copy(alpha = sstep(0f, .12f, c))
            drawRoundRect(col, box.topLeft, box.size, CornerRadius(r))
        }
        .graphicsLayer {
            val k = progress().coerceIn(0f, 1f)
            alpha = sstep(.5f, .95f, k); translationY = (1f - k) * 14.dp.toPx()
        }
}

/** Header sheet + badan setinggi sheet. [still] = judul tidak beranimasi saat pindah ke / dari cucu (judulnya sama). */
@Composable
internal fun FxPage(ed: EditorState, id: String, type: String, title: String, still: Boolean = false, body: @Composable BoxScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalTitleStill provides (still && LocalPageSplit.current)) { InspHeader(ed, id, type, title) }
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Box(Modifier.fillMaxSize().fxNav(), content = body)
        }
    }
}

/* ================= induk: daftar efek ================= */

private val ROW_H = 64.dp
private val ROW_GAP = 2.dp

@Composable
private fun EffectsPanel(ed: EditorState, id: String, scroll: ScrollState) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    FxPage(ed, id, c.type, "Effects") {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (c.efx.isEmpty()) EffectsHero(Modifier.fillMaxSize().fxLag(1)) else EffectList(ed, id, c, scroll)
            }
            AddButton(ed, id, c.efx.size)
        }
    }
}

@Composable
private fun AddButton(ed: EditorState, id: String, count: Int) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 16.dp else 28.dp, spring(.55f, 500f), label = "add-r")
    Box(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp).fillMaxWidth().height(52.dp).fxLag(3).melar()
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(cs.primary)
            .clickable(src, LocalIndication.current) {
                ed.hap.tick()
                if (count >= EFX_MAX) Toasts.show("Maximum $EFX_MAX effects") else openEffectPicker(ed, id)
            },
    ) {
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
            Ic(Sym.Add, tint = cs.onPrimary, size = 22.dp)
            Text("Add effect", Modifier.padding(start = 8.dp), color = cs.onPrimary, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
        }
        if (count > 0) Text("$count/$EFX_MAX", Modifier.align(Alignment.CenterEnd).padding(end = 20.dp), color = cs.onPrimary.copy(alpha = .72f), fontSize = 12.sp, fontWeight = FontWeight(700))
    }
}

/**
 * Daftar berkelompok: satu baris per efek, atas = diterapkan lebih dulu.
 * Ketuk = buka, sakelar = nyala / mati, tahan lalu geser = urutkan, geser ke kiri = hapus.
 */
@Composable
private fun EffectList(ed: EditorState, id: String, c: Clip, scroll: ScrollState) {
    val cs = MaterialTheme.colorScheme
    val stride = with(LocalDensity.current) { (ROW_H + ROW_GAP).toPx() }
    val rowPx = with(LocalDensity.current) { ROW_H.toPx() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val viewH = remember { IntArray(1) }
    val scope = rememberCoroutineScope()
    // padding ada DI DALAM kolom gulir supaya baris yang terangkat tidak terpotong tepi gulir
    Column(
        Modifier.fillMaxSize().onGloballyPositioned { viewH[0] = it.size.height }.verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        c.efx.forEachIndexed { i, e ->
            key(e.id) {
                val dragging = dragId == e.id
                // saat urutan / jumlah berubah, baris lain meluncur ke slot barunya
                val off = remember { Animatable(0f) }
                var last by remember { mutableIntStateOf(i) }
                LaunchedEffect(i) {
                    if (last != i) {
                        if (dragId == e.id) last = i
                        else { off.snapTo(off.value + (last - i) * stride); last = i; off.animateTo(0f, spring(.8f, 420f)) }
                    }
                }
                var swipe by remember { mutableFloatStateOf(0f) }
                fun drop() { val from = dragY; scope.launch { off.snapTo(from); dragId = null; dragY = 0f; off.animateTo(0f, spring(.7f, 450f)) }; ed.commit() }
                fun settle(to: Float, then: () -> Unit = {}) { scope.launch { animate(swipe, to, animationSpec = spring(.85f, 600f)) { v, _ -> swipe = v }; then() } }

                val lifted by animateFloatAsState(if (dragging) 1f else 0f, spring(.6f, 500f), label = "lift")
                val first = i == 0; val end = i == c.efx.lastIndex
                val top by animateDpAsState(if (dragging || swipe < -1f || first) 24.dp else 6.dp, spring(.7f, 500f), label = "r-top")
                val bottom by animateDpAsState(if (dragging || swipe < -1f || end) 24.dp else 6.dp, spring(.7f, 500f), label = "r-bot")
                val shape = RoundedCornerShape(top.coerceAtLeast(0.dp), top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp))
                Box(
                    Modifier.fillMaxWidth().height(ROW_H).zIndex(if (dragging) 1f else 0f).fxLag(i)
                        .graphicsLayer {
                            translationY = if (dragging) dragY else off.value + if (dragId == e.id) 0f else (last - i) * stride
                            val k = 1f + .03f * lifted; scaleX = k; scaleY = k
                        }
                        .pointerInput(e.id) {
                            var armed = false
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (armed && efxAllowed(ed, id)) settle(-size.width.toFloat()) { efxEdit(ed, id) { removeEfx(it, e.id) }; swipe = 0f } else settle(0f)
                                    armed = false
                                },
                                onDragCancel = { armed = false; settle(0f) },
                            ) { change, dx ->
                                change.consume()
                                swipe = (swipe + dx).coerceIn(-size.width.toFloat(), 0f)
                                val now = -swipe > size.width * .38f
                                if (now != armed) { armed = now; ed.hap.tick() }
                            }
                        },
                ) {
                    if (swipe < -1f) Box(Modifier.matchParentSize().clip(shape).background(cs.errorContainer), Alignment.CenterEnd) {
                        Ic(Sym.Delete, Modifier.padding(end = 24.dp), tint = cs.onErrorContainer, size = 24.dp)
                    }
                    val bg by animateColorAsState(if (dragging) cs.surfaceContainerHighest else cs.surfaceContainerHigh, spring(1f, 600f), label = "row-bg")
                    val tone = fxTone(efxCategory(e.type))
                    val round by animateDpAsState(if (e.on) 14.dp else 22.dp, spring(.45f, 420f), label = "av-r")
                    val avatar by animateColorAsState(if (e.on) tone.container else cs.surfaceContainerHighest, spring(1f, 500f), label = "av-bg")
                    Row(
                        Modifier.fillMaxSize().graphicsLayer { translationX = swipe }.clip(shape).background(bg)
                            .pointerInput(e.id) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { if (efxAllowed(ed, id)) { dragId = e.id; dragY = 0f; ed.hap.click() } },
                                    onDrag = drag@{ ch, d ->
                                        if (dragId != e.id) return@drag
                                        ch.consume(); dragY += d.y
                                        val list = ed.clipOf(id)?.efx ?: return@drag
                                        var at = list.indexOfFirst { it.id == e.id }
                                        val step = if (dragY > stride / 2 && at < list.size - 1) 1 else if (dragY < -stride / 2 && at > 0) -1 else 0
                                        if (step != 0) { ed.modify(id) { moveEfx(it, e.id, at + step) }; dragY -= step * stride; at += step; ed.hap.tick() }
                                        // gulir otomatis saat baris yang diseret mendekati tepi
                                        val y = at * stride + dragY - scroll.value
                                        val push = if (y < 0f) -12f else if (y + rowPx > viewH[0]) 12f else 0f
                                        if (push != 0f) dragY += scroll.dispatchRawDelta(push)
                                    },
                                    onDragEnd = { drop() },
                                    onDragCancel = { drop() },
                                )
                            }
                            .clickable { ed.hap.tick(); openEffect(ed, id, e.id) }
                            .padding(start = 12.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(round.coerceAtLeast(0.dp))).background(avatar), Alignment.Center) {
                            Ic(efxIcon(e.type).fillIf(e.on), tint = if (e.on) tone.ink else cs.onSurfaceVariant, size = 22.dp)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(efxDef(e.type)?.name ?: e.type, color = if (e.on) cs.onSurface else cs.onSurfaceVariant, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = when (e.type) { EFX_FILTER -> lookName(e); EFX_LUT -> if (e.ref.isEmpty()) "No file" else LutStore.label(e.ref); else -> null }
                            if (sub != null) Text(sub, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DSwitch(e.on) { efxEdit(ed, id) { toggleEfx(it, e.id) } }
                    }
                }
            }
        }
        if (c.efx.size > 1) Text("Hold to reorder, swipe to delete", Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1)
    }
}

/* ================= Add effect: kategori ================= */

private fun effectsOf(cat: String) = EFX_DEFS.filter { efxCategory(it.type) == cat && it.type !in FX_LEGACY }

/** Isi ubin kategori; dipakai ubin asli dan salinannya yang morph ke halaman cari (harus identik). */
@Composable
private fun ColumnScope.TileFace(cat: String, count: Int, index: Int, tone: FxTone) {
    // satu baris dan satu kolom kisi 3×3 tidak pernah sefase, jadi hanya tiga ubin yang bergerak sekaligus
    FxCategoryArt(cat, tone, (index % 3 + index / 3) % 3, Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp, bottom = 2.dp))
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(cat, Modifier.weight(1f), color = tone.onContainer, fontSize = 13.sp, fontWeight = FontWeight(750), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Text("$count", color = tone.ink, fontSize = 11.sp, fontWeight = FontWeight(800), maxLines = 1)
    }
}

@Composable
private fun CategoryTile(
    ed: EditorState, cat: String, count: Int, index: Int, tiles: HashMap<String, Rect>, coords: HashMap<String, LayoutCoordinates>,
    modifier: Modifier, onClick: () -> Unit,
) {
    val tone = fxTone(cat)
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 36.dp else 22.dp, spring(.45f, 420f), label = "cat-r")
    Column(
        modifier.onGloballyPositioned { coords[cat] = it }.melar().clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).background(tone.container)
            .clickable(src, LocalIndication.current) {
                coords[cat].rootRect()?.let { tiles[cat] = it }
                ed.hap.tick(); onClick()
            },
    ) { TileFace(cat, count, index, tone) }
}

@Composable
private fun PickerPage(ed: EditorState, id: String, tiles: HashMap<String, Rect>) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val coords = remember { HashMap<String, LayoutCoordinates>() }
    val scroll = rememberScrollState()
    val ctx = LocalContext.current
    // hasil cari: satu wakil tiap kategori dulu (ubinnya membuka jadi kartu itu), sisanya berurutan per kategori
    val searchList = remember {
        val first = FX_CATEGORIES.mapNotNull { cat -> effectsOf(cat).firstOrNull { it.type != EFX_MOBLUR } }
        first + FX_CATEGORIES.flatMap { effectsOf(it) }.filter { it !in first }
    }
    // thumbnail yang akan langsung terlihat saat Search disiapkan lebih dulu, supaya morph tidak menampilkan kartu kosong
    LaunchedEffect(Unit) { searchList.take(12).forEach { FxThumbs.effect(ctx, it.type) } }
    FxPage(ed, id, c.type, "Add effect") {
        EffectSearch(ed, id, "Add effect", searchList, panel, scroll, 1, coords)
        val cats = remember { FX_CATEGORIES.map { it to effectsOf(it).size }.filter { it.second > 0 } }
        Column(
            Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            cats.chunked(3).forEachIndexed { r, row ->
                Row(Modifier.weight(1f).fillMaxWidth().fxLag(r), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEachIndexed { k, (cat, n) ->
                        CategoryTile(ed, cat, n, r * 3 + k, tiles, coords, Modifier.weight(1f).fillMaxHeight()) { openCategory(ed, id, cat, tiles) }
                    }
                }
            }
        }
    }
}

/**
 * Buka / tutup Search dari kisi kategori: tiap ubin berubah bentuk (posisi, ukuran, warna) jadi kartu efek pertama
 * kategorinya yang terlihat; kartu lain menyusul dari bawah. Kebalikannya saat menutup, apa pun kata kuncinya.
 */
@Composable
private fun PickerSearchMorph(m: SearchMorph, rects: Map<String, Rect?>) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val step = with(density) { (EFX_CARD_H + 8.dp).toPx() }
    val from = (m.scroll / step).toInt().coerceAtLeast(0) * 2
    val cards = m.shown.drop(from).take(14)
    val cats = FX_CATEGORIES.filter { rects[it] != null }
    // ubin -> indeks kartu pasangannya
    val partner = cats.mapNotNull { cat -> val i = cards.indexOfFirst { efxCategory(it) == cat }; if (i < 0) null else cat to i }.toMap()
    val lone = cats.filter { it !in partner }
    val tileOf = partner.entries.associate { (cat, i) -> i to cat }
    fun stagger(p: Float, k: Int): Float { val d = k.coerceAtMost(8) * .025f; return ((p - d) / (1f - d)).coerceIn(0f, 1f) }
    androidx.compose.ui.layout.Layout(content = {
        cards.forEachIndexed { i, type ->
            val cat = tileOf[i]
            val tone = if (cat != null) fxTone(cat) else null
            val order = if (cat != null) cats.indexOf(cat) else i
            Box(
                Modifier.graphicsLayer { if (cat == null) alpha = sstep(.3f, 1f, m.p()) }.clip(RoundedCornerShape(22.dp)).drawBehind {
                    val q = stagger(m.p(), order)
                    drawRect(if (tone == null) cs.surfaceContainerHigh else lerp(tone.container, cs.surfaceContainerHigh, sstep(0f, .7f, q)))
                },
            ) {
                if (cat != null && tone != null) Column(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(0f, .4f, stagger(m.p(), order)) }) {
                    TileFace(cat, effectsOf(cat).size, order, tone)
                }
                CardFace(efxDef(type)?.name ?: type, type, 22.dp, Modifier.fillMaxSize().graphicsLayer {
                    alpha = if (cat == null) 1f else sstep(.35f, .85f, stagger(m.p(), order))
                })
            }
        }
        // ubin tanpa pasangan (hasil tersaring): muncul / hilang di tempat
        lone.forEach { cat ->
            val tone = fxTone(cat)
            Column(Modifier.graphicsLayer { val p = m.p(); alpha = 1f - sstep(0f, .5f, p); val k = 1f - .15f * p; scaleX = k; scaleY = k }
                .clip(RoundedCornerShape(22.dp)).background(tone.container)) { TileFace(cat, effectsOf(cat).size, FX_CATEGORIES.indexOf(cat), tone) }
        }
    }) { ms, c ->
        val p = m.p()
        val gap = 8.dp.toPx(); val side = 16.dp.toPx(); val cardW = (c.maxWidth - 2 * side - gap) / 2f; val cardH = EFX_CARD_H.toPx()
        val top = m.gridTop() + 8.dp.toPx() - m.scroll
        fun slot(i: Int): Rect {
            val n = from + i
            val x = side + (n % 2) * (cardW + gap); val y = top + (n / 2) * (cardH + gap)
            return Rect(x, y, x + cardW, y + cardH)
        }
        fun tile(cat: String) = rects[cat]!!.translate(-m.origin.x, -m.origin.y)
        val boxes = cards.indices.map { i ->
            val cat = tileOf[i]
            if (cat != null) lerp(tile(cat), slot(i), stagger(p, cats.indexOf(cat))) else slot(i).translate(0f, (1f - p) * 56.dp.toPx())
        } + lone.map { tile(it) }
        val placed = ms.mapIndexed { i, ms1 ->
            val b = boxes[i]
            ms1.measure(androidx.compose.ui.unit.Constraints.fixed(b.width.roundToInt().coerceAtLeast(0), b.height.roundToInt().coerceAtLeast(0)))
        }
        layout(c.maxWidth, c.maxHeight) { placed.forEachIndexed { i, pl -> pl.place(boxes[i].left.roundToInt(), boxes[i].top.roundToInt()) } }
    }
}

/* ================= Add effect: isi kategori ================= */

private val EFX_CARD_H = 124.dp

/** Satu kategori saja (rapi dan terkurung); pindah kategori lewat Back, cari semua efek lewat Search. */
@Composable
private fun CategoryPage(ed: EditorState, id: String, cat: String, tiles: HashMap<String, Rect>, scroll: ScrollState) {
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val list = remember(cat) { effectsOf(cat) }
    val keys = remember(cat) { list.map { it.type } }
    val origin = FxOrigin({ tiles[cat] }, fxTone(cat).container)
    FxPage(ed, id, c.type, cat) {
        // cari selalu mencakup semua efek; kategori yang sedang dibuka ada di paling atas (sama dengan yang terlihat)
        val searchList = remember(cat) { list + EFX_DEFS.filter { efxCategory(it.type) != cat && it.type !in FX_LEGACY } }
        EffectSearch(ed, id, cat, searchList, panel, scroll, 2)
        Box(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
                SlideGrid(keys, keys, EFX_CARD_H) { i, type ->
                    EffectCard(list[i].name, type, origin, min(i, 5) * .035f) { ed.hap.tick(); addEffect(ed, id, type, 2) }
                }
            }
        }
    }
}

/** Daftarkan tombol Search untuk halaman pemilih. [backs] = halaman pemilih yang ditutup setelah memilih. [coords] = ubin kategori (untuk morph). */
@Composable
private fun EffectSearch(
    ed: EditorState, id: String, title: String, defs: List<EfxDef>, panel: Array<LayoutCoordinates?>, scroll: ScrollState, backs: Int,
    coords: Map<String, LayoutCoordinates>? = null,
) {
    val pvF = LocalSheetPv.current
    val headPx = with(LocalDensity.current) { (SheetDims.HEAD + (SheetDims.HEAD_C - SheetDims.HEAD) * pvF().coerceIn(0f, 1f)).dp.toPx() }
    BarSearchSlot(ed) { bar ->
        val grid = panel[0].rootRect(); val cap = bar.capsule.rootRect(); val back = bar.back.rootRect()
        if (grid != null && cap != null && back != null) ed.search = SearchReq(
            title, "Search effects", defs.map { SearchItem(it.type, it.name, it.type + " " + efxCategory(it.type)) }, EFX_CARD_H, 8.dp,
            // isi ini duduk tepat di bawah header sheet
            Rect(grid.left, grid.top - headPx, grid.right, grid.bottom), grid, cap, back, bar.done.rootRect(), scroll.value, pvF(), true,
            { type -> addEffect(ed, id, type, backs) },
        ) { type, onClick -> EffectCard(efxDef(type)?.name ?: type, type, null, 0f, onClick) }.also { req ->
            if (coords != null) {
                val rects = coords.mapValues { it.value.rootRect() }
                req.intro = { m -> PickerSearchMorph(m, rects) }
            }
        }
    }
}

/** Preview dari shader asli di atas, nama di bawahnya. */
@Composable
private fun CardFace(name: String, type: String, radius: Dp, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(modifier) {
        EffectThumb(type, Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp).fillMaxWidth().weight(1f)
            .clip(RoundedCornerShape((radius - 4.dp).coerceAtLeast(0.dp))))
        Text(name, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EffectCard(name: String, type: String, origin: FxOrigin?, delay: Float, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val radius by animateDpAsState(if (pressed) 32.dp else 22.dp, spring(.45f, 420f), label = "card-r")
    CardFace(
        name, type, radius,
        Modifier.fillMaxWidth().height(EFX_CARD_H).melar().fxSplit(origin, cs.surfaceContainerHigh, radius.coerceAtLeast(0.dp), delay)
            .clip(RoundedCornerShape(radius.coerceAtLeast(0.dp))).clickable(src, LocalIndication.current, onClick = onClick),
    )
}
