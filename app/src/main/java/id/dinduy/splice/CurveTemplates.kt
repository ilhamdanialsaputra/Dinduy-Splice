package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ShowChart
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
 * CurveTemplates.kt — Motion Curves, tingkat 2 dari 3 (nested sheet).
 *
 *   Timeline -> [1] daftar kurva (TimelineHost) -> [2] template kurva (file ini) -> [3] editor kurva (CurvePage)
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
    CurveTemplate("Spring", "Physical", Ease("spring", E_STD, .45)),
    CurveTemplate("Bounce", "Physical", Ease("bounce")),
    CurveTemplate("Hold", "Physical", Ease("hold")),
)

/** Nama template untuk easing ini; "Custom" bila titik kendalinya sudah digeser dari semua template. */
internal fun templateName(e: Ease): String = CURVE_TEMPLATES.firstOrNull { sameE(it.ease, e) }?.name ?: "Custom"

/**
 * Konteks satu sesi edit kurva, dipakai BERSAMA oleh tingkat 2 dan 3 (dibuat sekali di [openCurve]).
 * Undo / redo / reset tidak hilang saat pengguna naik-turun antar tingkat.
 */
internal class CurveSession(val orig: Ease) {
    /** posisi mini-kurva template aktif (koordinat wilayah kanal sub): titik awal kurva yang TUMBUH jadi grafik editor (dan menyusut kembali) */
    var mini: Rect? = null
    /** wadah yang berubah jadi kartu grafik: thumbnail template terpilih, atau tombol "Edit curve" bila kurva sudah Custom */
    var cg: Rect? = null
    /** gulir daftar template dipertahankan antar tingkat, jadi kembali dari editor mendarat di tempat yang sama */
    val scroll = ScrollState(0)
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

/** Easing tiap properti yang berubah di keyframe waktu [t] (segmen yang benar-benar bergerak): inilah yang ditimpa kurva "Semua". */
internal fun peerEases(c: Clip, t: Double): List<Ease> = c.kf.values.mapNotNull { l ->
    val j = l.indexOfFirst { abs(it.t - t) < .0015 }
    if (j >= 0 && j + 1 < l.size && abs(l[j + 1].v - l[j].v) > 1e-6) l[j].ease else null
}

/** Penanda "kurva berbeda-beda" (dipakai baris Semua, header template dan editor): jelas, tanpa angka. */
@Composable
internal fun CurveMixedChip() {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.clip(RoundedCornerShape(9.dp)).background(cs.tertiaryContainer).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text("Beragam", fontSize = 11.sp, fontWeight = FontWeight(750), color = cs.onTertiaryContainer, maxLines = 1)
    }
}

/** Lingkaran ikon properti (sama persis di baris daftar dan header halaman, supaya bisa jadi pasangan morph). */
@Composable
internal fun CurveGlyph(icon: ImageVector, all: Boolean) {
    val cs = MaterialTheme.colorScheme
    Box(Modifier.size(34.dp).clip(CircleShape).background(if (all) cs.primary else cs.primaryContainer), Alignment.Center) {
        Ic(icon, tint = if (all) cs.onPrimary else cs.onPrimaryContainer, size = 18.dp)
    }
}

/**
 * Header yang SAMA untuk halaman template dan editor kurva: [<] (ikon) Judul / (mini kurva) nama template ... [reset][undo][redo].
 * Karena bentuknya identik, perpindahan template <-> editor tidak menggerakkan header sama sekali (salinan asal diganti salinan tujuan
 * di titik tengah morph, [vis] = 1 / 0 bergantian), jadi yang bergerak hanya yang memang berbeda.
 * [rowPairs] true = ikon, judul, dan mini kurva adalah pasangan morph baris daftar kurva ("cico" / "clab" / "ccur").
 */
@Composable
internal fun CurveHeader(
    ed: EditorState, c0: Clip, k: String, all: Boolean, ease: Ease, mixed: Boolean, peers: Int, sess: CurveSession,
    onReset: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit, vis: () -> Float, rowPairs: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val bch = LocalSubMorph.current
    val rch = if (rowPairs) LocalSheetMorph.current else null
    val sub = if (all) peers.toString() + " properti · " + (if (mixed) "beragam" else templateName(ease)) else templateName(ease)
    Row(Modifier.graphicsLayer { alpha = vis() }.fillMaxWidth().padding(start = 10.dp, end = 10.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        MorphPart(bch, "tile", true) { IBtn(Icons.Rounded.ChevronLeft, { ed.back() }, size = 40.dp) }
        MorphPart(bch, "title", true, Modifier.weight(1f).padding(start = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MorphPart(rch, "cico", true) { CurveGlyph(curveIcon(c0, k, all), all) }
                Column {
                    MorphPart(rch, "clab", true) {
                        Text(curveTitle(c0, k, all), fontSize = 18.sp, fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (all && mixed) MorphPart(rch, "ccur", true) { CurveMixedChip() }
                        else MorphPart(rch, "ccur", true) { Canvas(Modifier.size(26.dp, 14.dp)) { drawMiniEase(ease, cs.primary, 2.dp.toPx()) } }
                        Text(sub, fontSize = 12.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        MorphPart(bch, "refresh", true) { IBtn(Icons.Rounded.Refresh, onReset, enabled = ease != sess.orig, size = 40.dp) }
        MorphPart(bch, "undo", true) { IBtn(Icons.AutoMirrored.Rounded.Undo, onUndo, enabled = sess.hist.isNotEmpty(), size = 40.dp) }
        MorphPart(bch, "redo", true) { IBtn(Icons.AutoMirrored.Rounded.Redo, onRedo, enabled = sess.fut.isNotEmpty(), size = 40.dp) }
    }
}

/**
 * Tile template, TANPA bingkai: thumbnail bergerak + nama + mini kurva langsung di atas latar halaman.
 * Terpilih = cincin tipis di thumbnail + nama berwarna. Thumbnail terpilih adalah WADAH "cg": saat Edit curve ia berubah bentuk
 * jadi kartu grafik editor, foto memudar, mini kurvanya tumbuh jadi kurva besar, tile lain terdorong menjauh dari titik itu.
 */
@Composable
private fun TemplateTile(
    t: CurveTemplate, on: Boolean, photo: ImageBitmap, phase: () -> Float, idx: Int,
    pch: MorphChannel?, sess: CurveSession, modifier: Modifier, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ring by animateColorAsState(if (on) cs.primary else Color.Transparent, tween(200), label = "tpl-ring")
    val fg by animateColorAsState(if (on) cs.primary else cs.onSurface, tween(200), label = "tpl-fg")
    val line = if (on) cs.primary else cs.onSurfaceVariant
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(RoundedCornerShape(18.dp)).then(if (on) Modifier else Modifier.subRadiate(pch, idx)).clickable(onClick = onClick)) {
        MorphFrame(if (on) pch else null, "cg", false,
            Modifier.fillMaxWidth().aspectRatio(1.3f).onGloballyPositioned { if (on) sess.cg = pch?.rectOfLc(it) },
            bg = { if (on) cs.primaryContainer else Color.Transparent }, radius = 16.dp) {
            Box(Modifier.fillMaxSize().clip(shape)) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - sstep(0f, .35f, pch?.p() ?: 0f) }) {
                    Canvas(Modifier.fillMaxSize()) { drawTemplatePreview(photo, t.ease, phase()) }
                    Box(Modifier.fillMaxSize().border(2.5.dp, ring, shape))
                    if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape).background(cs.primary), Alignment.Center) {
                        Ic(Icons.Rounded.Check, tint = cs.onPrimary, size = 14.dp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().then(if (on) Modifier.subRadiate(pch, 0, true) else Modifier).padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.name, Modifier.weight(1f), color = fg, fontSize = 11.5.sp, fontWeight = FontWeight(if (on) 800 else 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.size(26.dp, 15.dp)
                .onGloballyPositioned { if (on) sess.mini = pch?.rectOfLc(it) }
                .graphicsLayer { alpha = if (on && (pch?.p() ?: 0f) > .001f) 0f else 1f }) { drawMiniEase(t.ease, line, 2.dp.toPx()) }
        }
    }
}

/**
 * Tingkat 2: kumpulan template. Ketuk template = langsung dipakai (stage memutar gerak dengan kurva itu).
 * "Edit curve" membuka tingkat 3. Kembali (Back) = naik ke tingkat 1.
 * [base] = kedalaman tumpukan sub-halaman saat halaman ini paling atas (0 bila ia sheet dasar dari timeline).
 *
 * Tampilan: tanpa kartu / bingkai; semua duduk langsung di latar sheet. Kurva "Semua" diberi penjelasan eksplisit (berapa properti yang ditimpa,
 * seragam atau beragam) dan template tidak ditandai terpilih bila kurvanya beragam, jadi tidak ada klaim palsu.
 */
@Composable
internal fun CurveTemplatesPage(ed: EditorState, id: String, k: String, i: Int, all: Boolean, sess: CurveSession, base: Int) {
    val c0 = ed.clipOf(id); val arr0 = c0?.kf?.get(k)
    if (c0 == null || arr0 == null || i + 1 >= arr0.size) { LaunchedEffect(Unit) { ed.back() }; return }
    val a = arr0[i]; val b = arr0[i + 1]
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val dn = LocalDensity.current.density
    val bch = LocalSubMorph.current; val sch = LocalSheetMorph.current; val pch = LocalPageSub.current
    val pg = if (bch == null) sch else null
    val cur = a.ease
    val peers = if (all) peerEases(c0, a.t) else emptyList()
    val mixed = all && peers.any { !sameE(it, cur) }
    val curSel: Ease? = if (mixed) null else cur
    val onTile = curSel != null && CURVE_TEMPLATES.any { sameE(it.ease, curSel) }
    val photo = ImageBitmap.imageResource(R.drawable.fx_model)
    var ph by remember { mutableFloatStateOf(0f) }
    var touching by remember { mutableStateOf(false) }
    val top = ed.panel != null && ed.subs.size == base
    val seg = (b.t - a.t).coerceIn(.8, 3.0).toFloat()
    // satu jam untuk semua thumbnail (dibaca di fase gambar, tanpa recompose); stage ikut memutar segmen ini ~30 fps saat jari tidak di layar
    LaunchedEffect(top) {
        if (!top) return@LaunchedEffect
        var last = withFrameNanos { it }; var lastPush = 0L
        while (true) {
            val now = withFrameNanos { it }
            ph = (ph + (now - last) / 1e9f) % 600f; last = now
            if (!touching && now - lastPush >= 30_000_000L) {
                lastPush = now
                val x = ((ph % (seg + .5f)) / seg).coerceIn(0f, 1f)
                val cl = ed.clipOf(id)
                if (cl != null) ed.seekC(cl.start + a.t + x * (b.t - a.t))
            }
        }
    }
    fun write(e: Ease) = writeCurveEase(ed, id, k, i, all, e)
    fun apply(e: Ease) { write(e); sess.push(ed, e) }
    val groups = remember { CURVE_TEMPLATES.groupBy { it.group } }
    val openEditor = { hap.click(); pch?.origin = sess.cg?.center; openCurveEditor(ed, id, k, i, all, sess) }

    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
            touching = false
        }
    }) {
        CurveHeader(ed, c0, k, all, cur, mixed, peers.size, sess,
            onReset = { write(sess.orig); sess.push(ed, sess.orig) },
            onUndo = { sess.undo()?.let { write(it); ed.commit() } },
            onRedo = { sess.redo()?.let { write(it); ed.commit() } },
            vis = { if (pch == null || pch.p() < .5f) 1f else 0f }, rowPairs = pch != null)
        // wadah halaman = pasangan wadah baris daftar kurva ("crow"): baris yang diketuk MEMBESAR jadi halaman ini
        MorphFrame(sch, "crow", true, Modifier.weight(1f).fillMaxWidth(), bg = { cs.surface }, radius = 0.dp) {
            MorphPart(bch, "strip", true, Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxWidth().morphInAt(pg, 0).verticalScroll(sess.scroll).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)) {
                        if (all) {
                            Row(Modifier.subRadiate(pch, 0).fillMaxWidth().padding(start = 4.dp, bottom = 10.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Ic(Icons.Rounded.AllInclusive, tint = cs.primary, size = 18.dp)
                                Text(
                                    if (mixed) "Menimpa " + peers.size + " kurva yang kini berbeda-beda. Pilih satu template untuk menyeragamkan semuanya."
                                    else "Berlaku untuk " + peers.size + " properti di keyframe ini sekaligus.",
                                    color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(600), lineHeight = 17.sp)
                            }
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val gap = 10.dp; val cell = (maxWidth - gap * 2) / 3
                            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                groups.forEach { (g, list) ->
                                    Text(g, Modifier.subRadiate(pch, 1).padding(start = 4.dp, top = 6.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(750))
                                    list.chunked(3).forEach { row ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                            row.forEach { t ->
                                                val n = CURVE_TEMPLATES.indexOf(t)
                                                val on = curSel != null && sameE(t.ease, curSel)
                                                TemplateTile(t, on, photo, { ph }, n, pch, sess, Modifier.width(cell).morphInAt(pg, 1 + n / 3)) { hap.click(); apply(t.ease) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().morphInAt(pg, 3).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)) {
                        if (!onTile) MorphFrame(pch, "cg", false,
                            Modifier.fillMaxWidth().onGloballyPositioned {
                                val r = pch?.rectOfLc(it); sess.cg = r
                                if (r != null) { val c = r.center; sess.mini = Rect(c.x - 13f * dn, c.y - 7.5f * dn, c.x + 13f * dn, c.y + 7.5f * dn) }
                            }, bg = { cs.primaryContainer }, radius = 28.dp) {
                            Box(Modifier.graphicsLayer { alpha = 1f - sstep(0f, .3f, pch?.p() ?: 0f) }) {
                                Btn("Edit curve", openEditor, Modifier.fillMaxWidth(), icon = Icons.Rounded.ShowChart, kind = BK.Pc)
                            }
                        } else Box(Modifier.subRadiate(pch, 9)) {
                            Btn("Edit curve", openEditor, Modifier.fillMaxWidth(), icon = Icons.Rounded.ShowChart, kind = BK.Pc)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp + navBottom()))
    }
}
