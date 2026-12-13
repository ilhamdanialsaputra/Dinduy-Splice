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

@Composable
private fun TemplateTile(t: CurveTemplate, on: Boolean, photo: ImageBitmap, phase: () -> Float, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainer, tween(220), label = "tpl-bg")
    val edge by animateColorAsState(if (on) cs.primary else Color.Transparent, tween(200), label = "tpl-edge")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    val line = if (on) cs.primary else cs.onSurfaceVariant
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.clip(shape).background(bg).border(2.dp, edge, shape).clickable(onClick = onClick).padding(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(15.dp))) {
            Canvas(Modifier.fillMaxSize()) { drawTemplatePreview(photo, t.ease, phase()) }
            if (on) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).clip(CircleShape).background(cs.primary), Alignment.Center) {
                Ic(Icons.Rounded.Check, tint = cs.onPrimary, size = 14.dp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 2.dp, top = 6.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.name, Modifier.weight(1f), color = fg, fontSize = 11.5.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.size(26.dp, 15.dp)) { drawMiniEase(t.ease, line, 2.dp.toPx()) }
        }
    }
}

/**
 * Tingkat 2: kumpulan template. Ketuk template = langsung dipakai (stage memutar gerak dengan kurva itu).
 * "Edit curve" membuka tingkat 3. Kembali (Back) = naik ke tingkat 1.
 * [base] = kedalaman tumpukan sub-halaman saat halaman ini paling atas (0 bila ia sheet dasar dari timeline).
 */
@Composable
internal fun CurveTemplatesPage(ed: EditorState, id: String, k: String, i: Int, all: Boolean, sess: CurveSession, base: Int) {
    val c0 = ed.clipOf(id); val arr0 = c0?.kf?.get(k)
    if (c0 == null || arr0 == null || i + 1 >= arr0.size) { LaunchedEffect(Unit) { ed.back() }; return }
    val a = arr0[i]; val b = arr0[i + 1]
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val bch = LocalSubMorph.current; val sch = LocalSheetMorph.current
    val pg = if (bch == null) sch else null
    val cur = a.ease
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

    Column(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            do { val e = awaitPointerEvent(PointerEventPass.Initial) } while (e.changes.any { it.pressed })
            touching = false
        }
    }) {
        Row(Modifier.morphInAt(pg, 0).fillMaxWidth().padding(start = 10.dp, end = 10.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            MorphPart(bch, "tile", true) { IBtn(Icons.Rounded.ChevronLeft, { ed.back() }, size = 40.dp) }
            MorphPart(bch, "title", true, Modifier.weight(1f).padding(start = 6.dp)) {
                Column {
                    Text(curveTitle(c0, k, all), fontSize = 18.sp, fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Choose a motion style", fontSize = 12.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1)
                }
            }
            MorphPart(bch, "refresh", true) { IBtn(Icons.Rounded.Refresh, { write(sess.orig); sess.push(ed, sess.orig) }, enabled = cur != sess.orig, size = 40.dp) }
            MorphPart(bch, "undo", true) { IBtn(Icons.AutoMirrored.Rounded.Undo, { sess.undo()?.let { write(it); ed.commit() } }, enabled = sess.hist.isNotEmpty(), size = 40.dp) }
            MorphPart(bch, "redo", true) { IBtn(Icons.AutoMirrored.Rounded.Redo, { sess.redo()?.let { write(it); ed.commit() } }, enabled = sess.fut.isNotEmpty(), size = 40.dp) }
        }
        MorphPart(sch, "crow", true, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), bg = { cs.surfaceContainerHigh }, hasBg = true, radius = 28.dp) {
            MorphPart(bch, "strip", true, Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).morphBg({ cs.surfaceContainerHigh }, 28.dp, MorphRole(sch, "crow", true))) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val gap = 8.dp; val cell = (maxWidth - 24.dp - gap * 2) / 3
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                            groups.forEach { (g, list) ->
                                Text(g, Modifier.padding(start = 4.dp, top = 4.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(750))
                                list.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                        row.forEach { t ->
                                            TemplateTile(t, sameE(t.ease, cur), photo, { ph }, Modifier.width(cell)) { hap.click(); apply(t.ease) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp)) {
                        Btn("Edit curve", { hap.click(); openCurveEditor(ed, id, k, i, all, sess) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.ShowChart)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp + navBottom()))
    }
}
