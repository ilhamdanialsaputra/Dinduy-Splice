package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* =====================================================================================
 * CurveTemplates.kt — Motion Curves: sheet kurva (tingkat 2 + 3 dalam SATU halaman, [CurveSheetPage]).
 *
 *   Timeline -> [1] daftar kurva (TimelineHost) -> [2] template kurva -> [3] editor kurva (mode edit di halaman yang sama)
 *
 * Tingkat 2 hanya memilih "karakter gerak" dari kumpulan template. Tiap template punya thumbnail animasi:
 * foto contoh bergerak mengikuti kurvanya (bukan gambar statis), jadi pantulan, overshoot, atau tahan terlihat langsung.
 * Tingkat 3 adalah editor titik kendali; ia TIDAK menampilkan daftar template lagi.
 *
 * Ini Motion curve (easing antar-keyframe). Color Curves (kurva nada di sheet Effect) adalah fitur lain dan tidak lewat sini.
 * ===================================================================================== */

internal class CurveTemplate(val name: String, val group: String, val ease: Ease)

private fun bz(a: Double, b: Double, c: Double, d: Double) = Ease("bezier", listOf(a, b, c, d))

internal val CURVE_TEMPLATES: List<CurveTemplate> = listOf(
    CurveTemplate("Linear", "Smooth", bz(0.0, 0.0, 1.0, 1.0)),
    CurveTemplate("Ease", "Smooth", bz(.25, .1, .25, 1.0)),
    CurveTemplate("Ease in", "Smooth", bz(.42, 0.0, 1.0, 1.0)),
    CurveTemplate("Ease out", "Smooth", bz(0.0, 0.0, .58, 1.0)),
    CurveTemplate("In-out", "Smooth", bz(.42, 0.0, .58, 1.0)),
    CurveTemplate("Soft", "Smooth", bz(.65, 0.0, .35, 1.0)),
    CurveTemplate("Emphasized", "Expressive", bz(.2, 0.0, 0.0, 1.0)),
    CurveTemplate("Expo out", "Expressive", bz(.16, 1.0, .3, 1.0)),
    CurveTemplate("Anticipate", "Expressive", bz(.36, -.4, .64, 1.0)),
    CurveTemplate("Overshoot", "Expressive", bz(.34, 1.5, .64, 1.0)),
    CurveTemplate("Back", "Expressive", bz(.68, -.4, .32, 1.4)),
    CurveTemplate("Punch", "JJ", bz(.29, -.59, .75, -.4)),
    CurveTemplate("Slam", "JJ", bz(0.0, 0.0, 0.0, 1.0)),
    CurveTemplate("Charge", "JJ", bz(1.0, 0.0, 1.0, 1.0)),
    CurveTemplate("Snap", "JJ", bz(0.0, 1.0, .58, 1.0)),
    CurveTemplate("Spring", "Physical", Ease("spring", E_STD, .45)),
    CurveTemplate("Bounce", "Physical", Ease("bounce")),
    CurveTemplate("Elastic", "Physical", Ease("elastic")),
    CurveTemplate("Elastic+", "Physical", Ease("elastic2", E_STD, .45)),
    CurveTemplate("Elastic rev", "Physical", Ease("relastic", E_STD, .45)),
    CurveTemplate("Hold", "Physical", Ease("hold")),
)

/** Nama template untuk easing ini; "Custom" bila titik kendalinya sudah digeser dari semua template. */
internal fun templateName(e: Ease): String = CURVE_TEMPLATES.firstOrNull { sameE(it.ease, e) }?.name ?: "Custom"

/**
 * Konteks satu sesi edit kurva, dipakai BERSAMA oleh tingkat 2 dan 3 (dibuat sekali di [openCurve]).
 * Undo / redo / reset tidak hilang saat pengguna naik-turun antar tingkat.
 */
internal class CurveSession(val orig: Ease) {
    val hist = mutableStateListOf<Ease>()
    val fut = mutableStateListOf<Ease>()
    /** easing terakhir yang sudah di-commit (acuan undo) */
    var saved by mutableStateOf(orig)

    fun push(ed: EditorState, e: Ease) {
        if (e == saved) return
        hist.add(saved); if (hist.size > 60) hist.removeAt(0)
        fut.clear(); saved = e; ed.commit()
    }
    fun undo(): Ease? { if (hist.isEmpty()) return null; fut.add(saved); val e = hist.removeAt(hist.lastIndex); saved = e; return e }
    fun redo(): Ease? { if (fut.isEmpty()) return null; hist.add(saved); val e = fut.removeAt(fut.lastIndex); saved = e; return e }
}

private val DIM = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    .4f, 0f, 0f, 0f, 0f, 0f, .4f, 0f, 0f, 0f, 0f, 0f, .4f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))

/** Satu putaran thumbnail: gerak mengikuti kurva (1,1 dtk) -> tahan di ujung -> kembali halus. */
private const val T_MOVE = 1.1f
private const val T_HOLD = .6f
private const val T_BACK = .4f
private const val T_CYCLE = T_MOVE + T_HOLD + T_BACK

/**
 * Thumbnail template: foto dimredupkan, lalu sebuah "jendela" terang bergeser dari kiri ke kanan.
 * Posisi jendela = nilai kurva, jadi overshoot (melewati titik akhir), anticipate (mundur dulu), bounce, dan hold terlihat sebagai gerak nyata.
 * Dua titik di dasar menandai posisi awal dan akhir.
 */
private fun DrawScope.drawTemplatePreview(img: ImageBitmap, e: Ease, ph: Float) {
    val w = size.width; val h = size.height; val dn = density
    val k = maxOf(w / img.width, h / img.height)
    val sw = (w / k).toInt().coerceAtMost(img.width); val sh = (h / k).toInt().coerceAtMost(img.height)
    val src = IntOffset((img.width - sw) / 2, (img.height - sh) / 2)
    val dst = IntSize(w.toInt(), h.toInt())
    fun photo(f: ColorFilter?) = drawImage(img, srcOffset = src, srcSize = IntSize(sw, sh), dstSize = dst, colorFilter = f)
    photo(DIM)

    val c = ph % T_CYCLE
    val pos = when {
        c < T_MOVE -> evalEase(e, (c / T_MOVE).toDouble()).toFloat()
        c < T_MOVE + T_HOLD -> 1f
        else -> 1f - sstep(0f, 1f, (c - T_MOVE - T_HOLD) / T_BACK)
    }
    val ww = w * .44f; val top = 8f * dn; val wh = h - 22f * dn; val mg = w * .1f
    val travel = w - ww - 2 * mg
    val x = mg + pos * travel
    val rr = 13f * dn
    val win = Path().apply { addRoundRect(RoundRect(Rect(x, top, x + ww, top + wh), CornerRadius(rr))) }
    clipPath(win) { photo(null) }
    drawRoundRect(Color.White.copy(alpha = .92f), Offset(x, top), Size(ww, wh), CornerRadius(rr), style = Stroke(1.6f * dn))

    val ty = h - 8f * dn; val sx = mg + ww / 2; val ex = mg + travel + ww / 2
    drawLine(Color.White.copy(alpha = .5f), Offset(sx, ty), Offset(ex, ty), 1.5f * dn, StrokeCap.Round)
    drawCircle(Color.White.copy(alpha = .9f), 2.6f * dn, Offset(sx, ty))
    drawCircle(Color.White.copy(alpha = .9f), 2.6f * dn, Offset(ex, ty))
}

/** Kartu satu kurva. Dipakai baris daftar kurva DAN kepala sheet kurva dengan wujud yang sama persis, jadi baris yang diketuk naik jadi kepala tanpa berganti rupa. */
@Composable
internal fun CurveCard(
    label: String, icon: ImageVector, eases: List<Ease>, all: Boolean, modifier: Modifier = Modifier,
    contentAlpha: () -> Float = { 1f }, draw: () -> Float = { 1f }, onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val bg = if (all) cs.primaryContainer else cs.surfaceContainerHigh
    val fg = if (all) cs.onPrimaryContainer else cs.onSurface
    val line = if (all) cs.onPrimaryContainer else cs.primary
    // "Semua": satu garis tegas = semua kurva seragam; beberapa garis samar = campuran (belum disamakan); angka = jumlah kurva yang dikendalikan
    val same = eases.all { sameE(it, eases.first()) }
    Box(modifier.height(56.dp).clip(RoundedCornerShape(22.dp)).background(bg).then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)) {
        Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 16.dp).graphicsLayer { alpha = contentAlpha() }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (all) cs.primary.copy(alpha = .16f) else cs.surfaceContainerHighest), Alignment.Center) {
                Ic(icon, tint = fg, size = 22.dp)
            }
            Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), color = fg, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (all && eases.size > 1) Box(Modifier.padding(end = 10.dp).size(24.dp).clip(CircleShape).background(cs.primary.copy(alpha = .16f)), Alignment.Center) {
                Text(eases.size.toString(), color = fg, fontSize = 12.sp, fontWeight = FontWeight(800), maxLines = 1)
            }
            Canvas(Modifier.size(52.dp, 28.dp)) {
                val r = draw()
                if (same) drawMiniEase(eases.first(), line, 3.dp.toPx(), r)
                else eases.forEach { drawMiniEase(it, line.copy(alpha = .5f), 2.dp.toPx(), r) }
            }
        }
    }
}

/** Ubin template: datar, tanpa bingkai. Ubin yang aktif adalah wadah asal \"gcard\": saat Edit ia MEMBESAR jadi kartu grafik, ubin lain diserap. */
@Composable
private fun TemplateTile(t: CurveTemplate, on: Boolean, photo: ImageBitmap, phase: () -> Float, ch: MorphChannel?, edit: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, tween(180), label = "tpl-bg")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    val line = if (on) cs.primary else cs.onSurfaceVariant
    val shape = RoundedCornerShape(20.dp)
    val body: @Composable () -> Unit = {
        Column(Modifier.padding(5.dp).graphicsLayer { if (on) alpha = 1f - sstep(0f, .3f, edit()) }) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(15.dp))) {
                Canvas(Modifier.fillMaxSize()) { drawTemplatePreview(photo, t.ease, phase()) }
            }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f), color = fg, fontSize = 11.5.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Canvas(Modifier.size(26.dp, 15.dp)) { drawMiniEase(t.ease, line, 2.dp.toPx()) }
            }
        }
    }
    if (on) MorphFrame(ch, "gcard", false, modifier.clip(shape).clickable(onClick = onClick), bg = { bg }, radius = 20.dp) { body() }
    else Box(modifier.graphicsLayer { val e = sstep(0f, .4f, edit()); alpha = 1f - e; val k = 1f - .12f * e; scaleX = k; scaleY = k }.clip(shape).background(bg).clickable(onClick = onClick)) { body() }
}

@Composable
private fun TemplateGrid(cur: Ease?, photo: ImageBitmap, phase: () -> Float, ch: MorphChannel?, edit: () -> Float, onPick: (Ease) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val groups = remember { CURVE_TEMPLATES.groupBy { it.group } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = 8.dp; val cell = (maxWidth - 32.dp - gap * 2) / 3
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            groups.forEach { (g, list) ->
                Text(g, Modifier.padding(start = 4.dp, top = 6.dp).graphicsLayer { alpha = 1f - sstep(0f, .3f, edit()) }, color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(750))
                list.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { t -> TemplateTile(t, cur != null && sameE(t.ease, cur), photo, phase, ch, edit, Modifier.width(cell)) { hap.click(); onPick(t.ease) } }
                    }
                }
            }
        }
    }
}

/**
 * Bilah bawah sheet kurva: sama dengan bilah sheet anak (Back tanpa latar di kiri; reset / undo / redo tumbuh di kanan hanya bila relevan).
 * Tombol \"Edit\" di kanan MENYUSUT habis saat mode edit aktif, dan slot reset / undo / redo tetap di tempatnya (tidak dianimasikan ulang).
 */
@Composable
private fun CurveBar(
    dock: MorphChannel?, grow: MorphChannel?, editing: Boolean, canReset: Boolean, canUndo: Boolean, canRedo: Boolean,
    onBack: () -> Unit, onEdit: () -> Unit, onReset: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val mo = LocalMotion.current
    val e by animateFloatAsState(if (editing) 1f else 0f, if (mo.reduced) tween(120) else spring(.86f, 620f), label = "cv-bar")
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 12.dp + navBottom()),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        MorphFrame(dock, "dock", true, Modifier.height(48.dp).melar(), bg = { Color.Transparent }, radius = 24.dp) {
            Box(Modifier.fillMaxHeight().clip(RoundedCornerShape(24.dp)).clickable(remember { MutableInteractionSource() }, null) { hap.click(); onBack() }
                .padding(horizontal = 16.dp).morphInAt(grow, 2), Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Ic(Sym.ArrowBack, tint = cs.onSurface, size = 20.dp); Spacer(Modifier.width(8.dp))
                    Text("Back", color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            UndoSlot(canReset, Sym.Refresh) { onReset() }
            UndoSlot(canUndo, Sym.Undo) { onUndo() }
            UndoSlot(canRedo, Sym.Redo) { onRedo() }
            // sama dengan SheetBar: isi yang menyusut meluber keluar kotak 0-lebar; clickable nonaktif tetap menelan sentuhan, jadi dipasang hanya saat hidup
            val editLive = !editing && e < .3f
            Box(Modifier.shrinkW { 1f - e }.morphInAt(grow, 2)) {
                Box(Modifier.graphicsLayer { val q = e.coerceIn(0f, 1f); alpha = 1f - sstep(0f, .6f, q); val k = 1f - .2f * q; scaleX = k; scaleY = k }
                    .height(48.dp).clip(RoundedCornerShape(24.dp)).background(cs.onSurface)
                    .then(if (editLive) Modifier.clickable(remember { MutableInteractionSource() }, null) { hap.confirm(); onEdit() } else Modifier)
                    .padding(horizontal = 26.dp), Alignment.Center) {
                    Text("Edit", color = cs.surface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/**
 * Sheet kurva (tingkat 2 + 3 jadi SATU halaman): kepala = kartu kurva yang SAMA dengan baris daftar (baris yang diketuk naik jadi kepala),
 * badan = kumpulan template, lalu mode edit: ubin template aktif MEMBESAR jadi kartu grafik (wadah benar-benar berubah bentuk), ubin lain diserap.
 * Kepala dan bilah bawah tidak berganti saat pindah mode. Back dari mode edit = kembali ke template; Back dari template = kembali ke daftar.
 * [base] = kedalaman tumpukan sub-halaman saat halaman ini paling atas (0 bila ia sheet dasar dari timeline).
 */
@Composable
internal fun CurveSheetPage(ed: EditorState, id: String, k: String, i: Int, all: Boolean, sess: CurveSession, base: Int) {
    val c0 = ed.clipOf(id); val arr0 = c0?.kf?.get(k)
    if (c0 == null || arr0 == null || i + 1 >= arr0.size) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val a = arr0[i]; val b = arr0[i + 1]
    val eases = if (all) allEases(ed, id).ifEmpty { listOf(a.ease) } else listOf(a.ease)
    val tg = remember(id, k, i, all) {
        fun key(j: Int) = ed.clipOf(id)?.kf?.get(k)?.getOrNull(j)
        CurveTarget(
            read = { if (key(i + 1) == null) null else key(i)?.ease },
            write = { writeCurveEase(ed, id, k, i, all, it) },
            span = { (key(i + 1)?.t ?: 1.0) - (key(i)?.t ?: 0.0) },
            seek = { u -> val cl = ed.clipOf(id); val p = key(i); val q = key(i + 1); if (cl != null && p != null && q != null) ed.seekC(cl.start + p.t + u * (q.t - p.t)) },
        )
    }
    CurveScaffold(
        ed, tg, sess, base, curveTitle(c0, k, all), curveIcon(c0, k, all), eases, all,
        loop = ed.toGlobal(c0.start + a.t) to ed.toGlobal(c0.start + b.t), point = if (all) null else id to k,
    )
}

/** Yang sedang diedit sheet kurva: segmen keyframe, atau easing bebas (transisi, motion, animasi teks). [read] null = sumbernya hilang. */
internal class CurveTarget(
    val read: () -> Ease?,
    val write: (Ease) -> Unit,
    val span: () -> Double,
    val seek: (Double) -> Unit,
)

/** Badan bersama sheet kurva: kepala, kisi template, editor grafik, bilah bawah. */
@Composable
internal fun CurveScaffold(
    ed: EditorState, tg: CurveTarget, sess: CurveSession, base: Int, title: String, icon: ImageVector,
    eases: List<Ease>, all: Boolean, loop: Pair<Double, Double>? = null, point: Pair<String, String>? = null, header: Boolean = true,
) {
    val now = tg.read()
    if (now == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val cs = MaterialTheme.colorScheme; val mo = LocalMotion.current
    val bch = LocalSubMorph.current; val sch = LocalSheetMorph.current
    // dari daftar kurva (bch null): kartu & bilah berpasangan dengan baris / dock lewat kanal sheet. Dari inspektur (sub-halaman): tumbuh lewat kanal sub, tanpa pasangan.
    val pairCh = if (bch == null) sch else null
    val grow = bch ?: sch
    val mixed = all && eases.any { !sameE(it, eases.first()) }
    val cur: Ease? = if (mixed) null else now
    val photo = ImageBitmap.imageResource(R.drawable.fx_model)
    var ph by remember { mutableFloatStateOf(0f) }
    var touching by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val edit = remember { Animatable(0f).apply { updateBounds(0f, 1.15f) } }
    LaunchedEffect(editing) { edit.animateTo(if (editing) 1f else 0f, if (mo.reduced) tween(160) else spring(.86f, 460f)) }
    BackHandler(enabled = editing) { editing = false }
    val cvCh = remember { MorphChannel().also { it.p = { edit.value } } }
    val top = ed.panel != null && ed.subs.size == base
    val seg = tg.span().coerceIn(.8, 3.0).toFloat()
    // satu jam untuk semua thumbnail (dibaca di fase gambar, tanpa recompose); stage ikut memutar segmen ini ~30 fps saat jari tidak di layar (mode template)
    LaunchedEffect(top, editing) {
        if (!top || editing) return@LaunchedEffect
        var last = withFrameNanos { it }; var lastPush = 0L
        while (true) {
            val now = withFrameNanos { it }
            ph = (ph + (now - last) / 1e9f) % 600f; last = now
            if (!touching && !ed.playing && now - lastPush >= 30_000_000L) {
                lastPush = now
                val x = ((ph % (seg + .5f)) / seg).coerceIn(0f, 1f)
                tg.seek(x.toDouble())
            }
        }
    }
    SideEffect {
        ed.curveLoop = if (top) loop else null
        ed.curvePt = if (top) point else null
    }
    DisposableEffect(Unit) { onDispose { if (ed.playing) ed.pause(); ed.curveLoop = null; ed.curvePt = null } }
    fun write(e: Ease) = tg.write(e)
    fun applyE(e: Ease) { write(e); sess.push(ed, e) }

    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
            touching = false
        }
    }) {
        if (!header) Spacer(Modifier.height(10.dp))
        else Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp).morphInAt(if (pairCh == null) grow else null, 0)) {
            MorphPart(pairCh, "crow", true, Modifier.fillMaxWidth()) { CurveCard(title, icon, eases, all, Modifier.fillMaxWidth()) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().morphInAt(grow, 1).onGloballyPositioned { cvCh.region = it }.drawBehind { cvCh.drawContainers(this) }) {
            val gridOn by remember { derivedStateOf { !(editing && edit.value > .999f) } }
            val graphOn by remember { derivedStateOf { editing || edit.value > .001f } }
            if (gridOn) Box(Modifier.fillMaxSize().deadTouch(editing)) {
                TemplateGrid(cur, photo, { ph }, cvCh, { edit.value }) { e -> applyE(e) }
            }
            if (graphOn) Box(Modifier.fillMaxSize().deadTouch(!editing)) {
                CurveEditorBody(ed, tg, sess, cvCh, top && editing, { edit.value })
            }
        }
        CurveBar(
            pairCh, grow, editing,
            canReset = mixed || now != sess.orig, canUndo = sess.hist.isNotEmpty(), canRedo = sess.fut.isNotEmpty(),
            onBack = { if (editing) editing = false else ed.back() },
            onEdit = { editing = true },
            onReset = { applyE(sess.orig) },
            onUndo = { sess.undo()?.let { write(it); ed.commit() } },
            onRedo = { sess.redo()?.let { write(it); ed.commit() } },
        )
    }
}
