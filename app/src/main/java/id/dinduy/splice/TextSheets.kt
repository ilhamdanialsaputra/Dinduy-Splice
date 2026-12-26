package id.dinduy.splice

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/* =====================================================================================
 * TextSheets.kt — sheet anak teks: pemilih Font (kisi 2 kolom + halaman cari), intro Curve, dan opsi Curve.
 * ===================================================================================== */

private fun textChild(wizIdx: Int?, dp: Float = SHEET_TOOL_DP, content: @Composable () -> Unit) =
    PanelSpec(.40f, fromDock = true, dp = dp, flat = true, morph = true, content = content).also { it.wizIdx = wizIdx }

private fun unlocked(ed: EditorState, id: String): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }

/* ================= Font ================= */

/** [from] = bidang sheet, [fab] = tombol cari; keduanya titik awal morph ke halaman penuh. */
internal class FontPageReq(val id: String, val from: Rect, val fab: Rect)

internal fun openFontSheet(ed: EditorState, id: String, wizIdx: Int) =
    ed.openChild(textChild(wizIdx, SHEET_EFFECTS_DP) { FontSheet(ed, id) })

private fun pickFont(ed: EditorState, id: String, key: String) {
    if (!unlocked(ed, id) || ed.clipOf(id)?.tx?.font == key) return
    ed.modify(id) { it.copy(tx = it.tx!!.copy(font = key)) }; ed.commit(); ed.hap.click()
}

@Composable
private fun FontSheet(ed: EditorState, id: String) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id)?.tx != null } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val panel = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val fab = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val tx = ed.clipOf(id)?.tx ?: return
    Column(Modifier.fillMaxSize().onGloballyPositioned { panel[0] = it }) {
        InspHeader(ed, id, "text", "Font", Sym.CustomTypography)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Box(Modifier.fillMaxSize()) {
                val sample = sampleOf(tx.text)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FONTS.chunked(2).forEachIndexed { r, pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEachIndexed { k, d -> FontCard(d, sample, tx.font == d.key, Modifier.weight(1f).popIn(r * 2 + k)) { pickFont(ed, id, d.key) } }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(64.dp))
                }
                val cs = MaterialTheme.colorScheme
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 8.dp).popIn(3).onGloballyPositioned { fab[0] = it }.size(56.dp).melar()
                    .clip(RoundedCornerShape(18.dp)).background(cs.primaryContainer).clickable {
                        val p = panel[0]; val f = fab[0]
                        if (p != null && f != null && p.isAttached && f.isAttached) { ed.hap.click(); ed.fontPage = FontPageReq(id, p.boundsInRoot(), f.boundsInRoot()) }
                    }, Alignment.Center) { Ic(Sym.Search, tint = cs.onPrimaryContainer, size = 26.dp) }
            }
        }
    }
}

private fun sampleOf(text: String) = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(12) ?: "Aa"

@Composable
private fun FontCard(d: FontDef, sample: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val r by animateDpAsState(if (on) 36.dp else 20.dp, m.bounce(1), label = "font-r")
    val bg by animateColorAsState(if (on) cs.primaryContainer else cs.surfaceContainerHigh, tween(220), label = "font-bg")
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    val check by animateFloatAsState(if (on) 1f else 0f, m.bounce(1), label = "font-ok")
    val family = remember(d.key) { FontFamily(androidx.compose.ui.text.font.Typeface(AppFonts.face(d.key, 600))) }
    Box(modifier.height(96.dp).melar().clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg).clickable(onClick = onClick)) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(sample, color = fg, fontSize = 26.sp, fontFamily = family, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(d.name, Modifier.padding(top = 4.dp), color = if (on) fg else cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(700), maxLines = 1)
        }
        Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(22.dp).graphicsLayer { scaleX = check; scaleY = check; alpha = check.coerceIn(0f, 1f) }
            .clip(CircleShape).background(cs.primary), Alignment.Center) { Ic(Sym.Check, tint = cs.onPrimary, size = 14.dp) }
    }
}

/** Tempatkan di rect yang berubah tiap frame (dibaca di fase layout, tanpa recomposition). */
private fun Modifier.rect(r: () -> Rect): Modifier = layout { m, c ->
    val b = r(); val p = m.measure(Constraints.fixed(b.width.roundToInt().coerceAtLeast(0), b.height.roundToInt().coerceAtLeast(0)))
    layout(c.maxWidth, c.maxHeight) { p.place(b.left.roundToInt(), b.top.roundToInt()) }
}

private fun mix(a: Rect, b: Rect, t: Float) = Rect(
    a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t, a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t)

/** Halaman cari font: bidang sheet MEMBESAR jadi satu halaman, tombol kaca pembesar MEMANJANG jadi bilah cari. */
@Composable
internal fun FontPageHost(ed: EditorState) {
    val req = ed.fontPage ?: return
    key(req) { FontPage(ed, req) }
}

@Composable
private fun FontPage(ed: EditorState, req: FontPageReq) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val p = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }; val focus = LocalFocusManager.current
    var origin by remember { mutableStateOf<Offset?>(null) }
    var q by remember { mutableStateOf("") }
    var closing by remember { mutableStateOf(false) }
    fun close() {
        if (closing) return
        closing = true; focus.clearFocus()
        scope.launch {
            p.animateTo(0f, if (m.reduced) tween(120) else spring(.95f, 500f, .001f))
            ed.fontPage = null
        }
    }
    BackHandler { close() }
    LaunchedEffect(origin != null) {
        if (origin == null) return@LaunchedEffect
        p.animateTo(1f, if (m.reduced) tween(140) else spring(.82f, 340f, .001f))
        if (!closing) runCatching { fr.requestFocus() }
    }
    val tx = ed.clipOf(req.id)?.tx
    if (tx == null) { LaunchedEffect(Unit) { ed.fontPage = null }; return }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        val o = origin ?: return@BoxWithConstraints
        val d = androidx.compose.ui.platform.LocalDensity.current
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val statusPx = WindowInsets.statusBars.getTop(d).toFloat()
        val from = req.from.translate(-o.x, -o.y).let { Rect(it.left, it.top, it.right, h) }
        val fab = req.fab.translate(-o.x, -o.y)
        val bar = with(d) { Rect(64.dp.toPx(), statusPx + 8.dp.toPx(), w - 16.dp.toPx(), statusPx + 64.dp.toPx()) }
        fun t() = p.value
        // latar belakang meredup; sentuhan tidak tembus ke editor
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = t().coerceIn(0f, 1f) }.background(Color.Black.copy(.32f))
            .clickable(remember { MutableInteractionSource() }, null) {})
        Box(Modifier.rect { mix(from, Rect(0f, 0f, w, h), t()) }.graphicsLayer {
            val rr = 32.dp.toPx() * (1f - t().coerceIn(0f, 1f)); clip = true; shape = RoundedCornerShape(rr, rr, 0f, 0f)
        }.background(cs.surface).clickable(remember { MutableInteractionSource() }, null) {})
        // isi halaman: muncul menyusul setelah bidangnya cukup besar
        Column(Modifier.fillMaxSize().padding(top = with(d) { (statusPx + 72.dp.toPx()).toDp() }).imePadding().graphicsLayer {
            val a = sstep(.35f, .9f, t()); alpha = a; translationY = (1f - a) * 40.dp.toPx()
        }) {
            val list = searchFonts(q)
            val sample = sampleOf(tx.text)
            if (list.isEmpty()) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Ic(Sym.SearchOff, tint = cs.onSurfaceVariant, size = 40.dp)
                Text("No fonts match “$q”", Modifier.padding(top = 12.dp, bottom = 16.dp), color = cs.onSurface, fontSize = 16.sp, fontWeight = FontWeight(700))
                Chip("Clear search", { q = "" }, icon = Sym.Close)
            } else LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp + navBottom()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(list, key = { it.key }) { f ->
                    FontCard(f, sample, tx.font == f.key, Modifier.animateItem()) { pickFont(ed, req.id, f.key); close() }
                }
            }
        }
        val backTop = with(d) { statusPx + 12.dp.toPx() }
        Box(Modifier.graphicsLayer {
            translationX = 8.dp.toPx(); translationY = backTop
            val a = sstep(.55f, 1f, t()); alpha = a; scaleX = a; scaleY = a
        }) { IBtn(Sym.ArrowBack, { close() }) }
        // tombol cari -> bilah cari (satu wadah yang sama)
        Box(Modifier.rect { mix(fab, bar, t()) }.graphicsLayer {
            clip = true; shape = RoundedCornerShape(18.dp.toPx() + 10.dp.toPx() * t().coerceIn(0f, 1f))
        }.drawBehind { drawRect(lerp(cs.primaryContainer, cs.surfaceContainerHigh, t().coerceIn(0f, 1f))) }) {
            Row(Modifier.fillMaxSize().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Ic(Sym.Search, tint = cs.onSurfaceVariant, size = 26.dp)
                Box(Modifier.weight(1f).padding(horizontal = 12.dp).graphicsLayer { alpha = sstep(.5f, 1f, t()) }) {
                    if (q.isEmpty()) Text("Search fonts", color = cs.onSurfaceVariant, fontSize = 16.sp, maxLines = 1)
                    BasicTextField(
                        q, { q = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                        textStyle = TextStyle(fontFamily = UiFont, color = cs.onSurface, fontSize = 16.sp), cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    )
                }
                androidx.compose.animation.AnimatedVisibility(q.isNotEmpty(),
                    enter = androidx.compose.animation.scaleIn(spring(.6f, 500f)), exit = androidx.compose.animation.scaleOut(tween(100))) {
                    IBtn(Sym.Close, { q = "" }, size = 40.dp)
                }
            }
        }
    }
}

/* ================= Curve ================= */

/** Kartu Curve: sudah melengkung = langsung ke kontrol titik; belum = halaman pengenalan dengan sakelar. */
internal fun openTextCurve(ed: EditorState, id: String, wizIdx: Int) {
    if (ed.clipOf(id)?.tx?.ext?.onPath == true) openVec(ed, id, true)
    else ed.openChild(textChild(wizIdx) { CurveIntro(ed, id) })
}

@Composable
private fun CurveIntro(ed: EditorState, id: String) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id)?.tx != null } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val cs = MaterialTheme.colorScheme
    var on by remember { mutableStateOf(false) }
    // beri waktu sakelar bergerak dulu, lalu sheet bermorph ke kontrol titik
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        delay(240)
        if (!unlocked(ed, id)) { on = false; return@LaunchedEffect }
        ed.sheetBack(); openVec(ed, id, true)
    }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, "text", "Curve", Sym.Timeline)
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CurveArt(Modifier.weight(1f).fillMaxWidth())
                TextSwitchRow("Curve text", "Bend your words along a line", Sym.Timeline, on, RoundedCornerShape(28.dp), Modifier.fillMaxWidth().height(68.dp)) { on = it }
            }
        }
    }
}

/**
 * Ilustrasi garis pensil: garis lurus tergambar, lalu melengkung bersama huruf "curve", lengkap dengan gagang titik.
 * Goresannya "bergetar" tiap 120 ms (line boil) seperti animasi gambar tangan.
 */
@Composable
private fun CurveArt(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme; val still = LocalMotion.current.reduced
    val clock = remember { mutableFloatStateOf(if (still) 2.4f else 0f) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) withFrameNanos { clock.floatValue = (it - start) / 1e9f }
    }
    val face = remember { AppFonts.face("casual", 700) }
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER; typeface = face } }
    Canvas(modifier) {
        val time = clock.floatValue; val cycle = time % 4.8f
        val draw = sstep(0f, 1.1f, cycle)
        // lengkung: pegas sedikit melewati, lalu lurus lagi sebelum putaran berikutnya
        val up = ((cycle - 1.2f) / .9f).coerceIn(0f, 1f)
        val spr = if (up <= 0f) 0f else 1f - exp(-5f * up) * cos(8f * up)
        val bend = spr * (1f - sstep(3.9f, 4.5f, cycle))
        val out = 1f - sstep(4.5f, 4.8f, cycle)
        val w = size.width; val h = size.height
        val lw = min(w * .72f, 300.dp.toPx()); val x0 = (w - lw) / 2f; val base = h * .72f; val amp = min(h * .36f, 52.dp.toPx())
        fun pt(u: Float) = Offset(x0 + lw * u, base - bend * amp * sin(PI.toFloat() * u))
        val boil = (time / .12f).toInt()
        fun jit(i: Int, pass: Int): Float { val s = sin((i * 12.9898f + boil * 78.233f + pass * 37.7f)) * 43758.547f; return (s - floor(s) - .5f) * 1.6.dp.toPx() }
        fun sketch(a: Offset, b: Offset, seed: Int, color: Color, width: Float) =
            drawLine(color, a + Offset(jit(seed, 1), jit(seed + 3, 1)), b + Offset(jit(seed + 7, 1), jit(seed + 11, 1)), width, StrokeCap.Round)
        // dua lintasan tipis yang tidak persis sama = tekstur pensil
        for (pass in 0..1) {
            val path = Path(); val n = 28
            for (i in 0..(n * draw).toInt()) {
                val q = pt(i / n.toFloat()) + Offset(jit(i, pass), jit(i + 50, pass))
                if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
            }
            drawPath(path, cs.onSurface.copy(alpha = (if (pass == 0) .9f else .35f) * out),
                style = Stroke((if (pass == 0) 2.4f else 1.4f).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // pensil mengikuti ujung garis
        if (draw < 1f) {
            val tip = pt(draw); val u = 1.dp.toPx()
            val a = tip + Offset(7 * u, -13 * u); val b = tip + Offset(22 * u, -41 * u)
            sketch(tip, a + Offset(-5 * u, -2 * u), 1, cs.primary, 2 * u); sketch(tip, a + Offset(4 * u, 2 * u), 2, cs.primary, 2 * u)
            sketch(a + Offset(-5 * u, -2 * u), b + Offset(-5 * u, -2 * u), 3, cs.primary, 2 * u); sketch(a + Offset(4 * u, 2 * u), b + Offset(4 * u, 2 * u), 4, cs.primary, 2 * u)
            sketch(b + Offset(-5 * u, -2 * u), b + Offset(4 * u, 2 * u), 5, cs.primary, 2 * u)
        }
        // gagang titik lengkung
        val hk = sstep(.4f, 1f, bend) * out
        if (hk > 0f) {
            val top = pt(.5f); val reach = 46.dp.toPx() * hk
            sketch(top + Offset(-reach, 0f), top + Offset(reach, 0f), 20, cs.primary.copy(alpha = hk), 1.6.dp.toPx())
            for ((i, q) in listOf(top + Offset(-reach, 0f), top + Offset(reach, 0f)).withIndex())
                drawCircle(cs.primary.copy(alpha = hk), 4.dp.toPx(), q + Offset(jit(30 + i, 0), jit(33 + i, 0)), style = Stroke(1.8.dp.toPx()))
            drawCircle(cs.primary.copy(alpha = hk), 4.5.dp.toPx() * hk, top)
        }
        // huruf "curve" menumpang di garis
        paint.textSize = min(h * .24f, 34.sp.toPx()); paint.color = cs.onSurface.toArgb()
        drawIntoCanvas { c ->
            "curve".forEachIndexed { i, ch ->
                val u = .2f + i * .15f
                val pop = sstep(u * .9f, u * .9f + .25f, cycle / 1.1f) * out
                if (pop <= 0f) return@forEachIndexed
                val q = pt(u)
                val ang = Math.toDegrees(atan2((-bend * amp * PI.toFloat() * cos(PI.toFloat() * u)).toDouble(), lw.toDouble())).toFloat()
                val bob = sin(time * 4f - i * .7f) * 2.dp.toPx()
                paint.alpha = (255 * pop.coerceIn(0f, 1f)).toInt()
                c.nativeCanvas.save()
                c.nativeCanvas.translate(q.x, q.y); c.nativeCanvas.rotate(ang)
                c.nativeCanvas.drawText(ch.toString(), jit(60 + i, 0) * .5f, -12.dp.toPx() + bob + (1f - pop) * 14.dp.toPx(), paint)
                c.nativeCanvas.restore()
            }
        }
    }
}

/** Baris sakelar besar: seluruh baris bisa diketuk. */
@Composable
private fun TextSwitchRow(title: String, sub: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, shape: RoundedCornerShape, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    Row(modifier.melar().clip(shape).background(cs.surfaceContainerHigh).clickable { hap.click(); onChange(!on) }.padding(start = 14.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(icon, on)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
            Text(sub, color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DSwitch(on, onChange)
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val r by animateDpAsState(if (on) 13.dp else 20.dp, LocalMotion.current.bounce(1), label = "ai-r")
    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(220), label = "ai-bg")
    Box(modifier.size(40.dp).clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg), Alignment.Center) {
        Ic(icon, tint = if (on) cs.onPrimary else cs.onSurface, size = 22.dp)
    }
}

/** Isi sheet anak "Curve options": dua baris aksi ketuk (tanpa geser mendatar). */
@Composable
internal fun ColumnScope.TextCurveOptions(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val onPath = ed.clipOf(id)?.tx?.ext?.onPath == true
    var on by remember { mutableStateOf(onPath) }
    LaunchedEffect(onPath) { on = onPath }   // undo / redo
    LaunchedEffect(on) {
        if (on == (ed.clipOf(id)?.tx?.ext?.onPath == true)) return@LaunchedEffect
        delay(240)
        if (!unlocked(ed, id)) { on = !on; return@LaunchedEffect }
        ed.modify(id) { setTextExt(it) { e -> e.copy(onPath = on) } }; ed.commit()
        if (!on) {
            // keluar dari halaman ini + editor titik, lalu kembali ke pengenalan Curve
            ed.sheetBack(); ed.sheetBack()
            ed.openChild(textChild(null) { CurveIntro(ed, id) })
        }
    }
    val spin = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    Column(Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp + SHEET_BOTTOM_DP.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TextSwitchRow("Curve text", if (on) "Turn off for straight text" else "Back to straight text", Sym.Timeline, on,
            RoundedCornerShape(28.dp, 28.dp, 8.dp, 8.dp), Modifier.weight(1f).fillMaxWidth().pageStagger(0)) { on = it }
        Row(Modifier.weight(1f).fillMaxWidth().pageStagger(1).melar().clip(RoundedCornerShape(8.dp, 8.dp, 28.dp, 28.dp)).background(cs.surfaceContainerHigh)
            .clickable(enabled = on) {
                if (unlocked(ed, id)) {
                    ed.modify(id) { vecSmoothAll(it, true, false) }; ed.commit(); ed.hap.confirm()
                    scope.launch { spin.snapTo(0f); spin.animateTo(360f, m.spatial(3)) }
                }
            }.graphicsLayer { alpha = if (on) 1f else .4f }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(Sym.AutoFixHigh, false, Modifier.graphicsLayer { rotationZ = spin.value })
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Smooth all points", color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
                Text("Even out every bend", color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1)
            }
        }
    }
}
