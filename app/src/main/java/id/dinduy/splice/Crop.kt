package id.dinduy.splice

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RoundedCorner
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * Crop.kt — crop media sebagai BINGKAI.
 *
 * Model: crop = 4 inset (kiri, atas, kanan, bawah; pecahan kotak media) + kebulatan sudut. Semuanya properti keyable
 * ("cl","ct","cr","cb","cq"), jadi crop ikut keyframe, auto-keyframe, kurva (Motion curve), prev/next key, dan undo
 * lewat jalur yang sama dengan x/y/s/r/o. Isi media TIDAK bergeser saat di-crop: tepi bingkai bergerak, konten diam
 * (seperti jendela / masker) — kiri->kanan, kanan->kiri, atas, bawah, sudut, semuanya bebas.
 *
 * Render: dihitung di fragment shader (rounded-rect SDF, anti-alias) -> tanpa pass tambahan, tanpa tekstur baru.
 * Layer.cp membawa nilai crop ke GL, Painter (fallback / export CPU), hit-test, dan kotak seleksi.
 *
 * Mode edit (ed.cropId != null): preview menggambar media UTUH, overlay menggelapkan bagian di luar bingkai,
 * dan SEMUA gestur stage menjadi gestur bingkai:
 *   - tepi / sudut           : seret untuk memotong (jari tidak melompat: selisih dari titik sentuh)
 *   - di dalam bingkai       : geser seluruh bingkai
 *   - dua jari               : cubit = skala bingkai, geser = pindahkan bingkai
 *   - rasio terkunci (chip)  : sudut menjaga rasio, tepi menskala sisi lain di sekitar pusat
 *   - magnet                 : tepi media + tengah (haptik + garis tertiary)
 * ===================================================================================== */

private const val C_L = 1
private const val C_T = 2
private const val C_R = 4
private const val C_B = 8
private const val C_MV = 16
private const val S_CX = 32
private const val S_CY = 64
private const val CM = .04f

/* ---------------- overlay ---------------- */

/** Gambar bingkai crop di atas stage: scrim di luar bingkai, garis bingkai, braket sudut, pil tepi, grid sepertiga saat menyeret. */
internal fun DrawScope.drawCropOverlay(
    l: Layer, bw: Float, bh: Float, g: StageGeo, cp: DoubleArray?, active: Boolean, snap: Int, frameC: Color, snapC: Color,
) {
    val k = g.k; val sc = (l.s * l.sm).toFloat().coerceAtLeast(1e-4f) * k
    val pw = bw * sc; val ph = bh * sc
    val fr = FloatArray(5); cropLocalInto(cp, bw, bh, fr)
    val fl = fr[0] * sc; val ft = fr[1] * sc; val frr = fr[2] * sc; val fb = fr[3] * sc; val rad = fr[4] * sc
    withTransform({
        translate(g.cx + (l.x + l.dx).toFloat() * k, g.cy + (l.y + l.dy).toFloat() * k)
        rotate((l.r + l.dr).toFloat(), Offset.Zero)
    }) {
        // scrim: kotak media penuh dikurangi bingkai
        val scrim = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(-pw / 2, -ph / 2, pw / 2, ph / 2))
            addRoundRect(RoundRect(Rect(fl, ft, frr, fb), CornerRadius(rad)))
        }
        drawPath(scrim, Color.Black.copy(alpha = .6f))
        // garis tengah magnet
        if ((snap and S_CX) != 0) drawLine(snapC.copy(alpha = .85f), Offset(0f, -ph / 2), Offset(0f, ph / 2), 1.5.dp.toPx())
        if ((snap and S_CY) != 0) drawLine(snapC.copy(alpha = .85f), Offset(-pw / 2, 0f), Offset(pw / 2, 0f), 1.5.dp.toPx())
        val fw = frr - fl; val fh = fb - ft
        // grid sepertiga (hanya saat menyeret)
        if (active) {
            val gc = Color.White.copy(alpha = .38f); val gw = 1.dp.toPx()
            for (i in 1..2) {
                drawLine(gc, Offset(fl + fw * i / 3f, ft), Offset(fl + fw * i / 3f, fb), gw)
                drawLine(gc, Offset(fl, ft + fh * i / 3f), Offset(frr, ft + fh * i / 3f), gw)
            }
        }
        // garis bingkai
        drawRoundRect(frameC, Offset(fl, ft), Size(fw, fh), CornerRadius(rad), style = Stroke(2.dp.toPx()))
        // sisi yang menempel
        val sw = 4.dp.toPx()
        if ((snap and C_L) != 0) drawLine(snapC, Offset(fl, ft + rad), Offset(fl, fb - rad), sw, StrokeCap.Round)
        if ((snap and C_R) != 0) drawLine(snapC, Offset(frr, ft + rad), Offset(frr, fb - rad), sw, StrokeCap.Round)
        if ((snap and C_T) != 0) drawLine(snapC, Offset(fl + rad, ft), Offset(frr - rad, ft), sw, StrokeCap.Round)
        if ((snap and C_B) != 0) drawLine(snapC, Offset(fl + rad, fb), Offset(frr - rad, fb), sw, StrokeCap.Round)
        // braket sudut
        val arm = min(22.dp.toPx(), min(fw, fh) / 3f); val bt = 4.5.dp.toPx()
        drawLine(frameC, Offset(fl, ft), Offset(fl + arm, ft), bt, StrokeCap.Round); drawLine(frameC, Offset(fl, ft), Offset(fl, ft + arm), bt, StrokeCap.Round)
        drawLine(frameC, Offset(frr, ft), Offset(frr - arm, ft), bt, StrokeCap.Round); drawLine(frameC, Offset(frr, ft), Offset(frr, ft + arm), bt, StrokeCap.Round)
        drawLine(frameC, Offset(fl, fb), Offset(fl + arm, fb), bt, StrokeCap.Round); drawLine(frameC, Offset(fl, fb), Offset(fl, fb - arm), bt, StrokeCap.Round)
        drawLine(frameC, Offset(frr, fb), Offset(frr - arm, fb), bt, StrokeCap.Round); drawLine(frameC, Offset(frr, fb), Offset(frr, fb - arm), bt, StrokeCap.Round)
        // pil tepi (hanya bila cukup ruang di antara braket)
        val pl = 24.dp.toPx(); val room = arm * 2 + pl + 8.dp.toPx()
        val mx = (fl + frr) / 2; val my = (ft + fb) / 2
        if (fw > room) {
            drawLine(frameC, Offset(mx - pl / 2, ft), Offset(mx + pl / 2, ft), bt, StrokeCap.Round)
            drawLine(frameC, Offset(mx - pl / 2, fb), Offset(mx + pl / 2, fb), bt, StrokeCap.Round)
        }
        if (fh > room) {
            drawLine(frameC, Offset(fl, my - pl / 2), Offset(fl, my + pl / 2), bt, StrokeCap.Round)
            drawLine(frameC, Offset(frr, my - pl / 2), Offset(frr, my + pl / 2), bt, StrokeCap.Round)
        }
    }
}

/* ---------------- gestur ---------------- */

/**
 * Semua gestur stage saat mode crop. Perhitungan dalam pecahan kotak media (u, v: 0..1) lewat kebalikan transform layer,
 * jadi benar untuk layer yang diputar / diskala. Nilai ditulis lewat ed.setCrop (auto-keyframe bila klip armed); commit di akhir gestur.
 */
internal suspend fun AwaitPointerEventScope.cropGesture(ed: EditorState, down: PointerInputChange, g: StageGeo, dn: Float) {
    val id = ed.cropId ?: return
    val lay = ed.layerOf(id)
    if (lay == null || ed.project.isLockedId(id)) {
        if (lay != null) ed.lockedToast()
        while (true) { val ev = awaitPointerEvent(); if (ev.changes.none { it.pressed }) break }
        return
    }
    ed.touchStart()
    val W = ed.project.canvas.w.toFloat(); val H = ed.project.canvas.h.toFloat()
    val (bw, bh) = ed.painter.boxOf(lay, W, H)
    val sc = (lay.s * lay.sm).toFloat().coerceAtLeast(1e-4f)
    val th = Math.toRadians(lay.r + lay.dr); val cs = cos(th).toFloat(); val sn = sin(th).toFloat()
    val ox = g.cx + (lay.x + lay.dx).toFloat() * g.k; val oy = g.cy + (lay.y + lay.dy).toFloat() * g.k
    val pw = bw * sc * g.k; val ph = bh * sc * g.k
    fun uOf(px: Float, py: Float): Float = ((px - ox) * cs + (py - oy) * sn) / pw + .5f
    fun vOf(px: Float, py: Float): Float = (-(px - ox) * sn + (py - oy) * cs) / ph + .5f

    val c0 = ed.clipOf(id) ?: return
    val tl0 = (ed.tc - c0.start).coerceIn(0.0, c0.dur)
    val cv = normCrop(evalProp(c0, "cl", tl0), evalProp(c0, "ct", tl0), evalProp(c0, "cr", tl0), evalProp(c0, "cb", tl0), 0.0)
    val L0 = cv[0].toFloat(); val T0 = cv[1].toFloat(); val R0 = cv[2].toFloat(); val B0 = cv[3].toFloat()
    var cL = L0; var cT = T0; var cR = R0; var cB = B0     // nilai terkini (diperbarui tiap tulis)

    // ---- apa yang disentuh: sudut > tepi > dalam (geser) ----
    val px0 = down.position.x; val py0 = down.position.y
    val u0 = uOf(px0, py0); val v0 = vOf(px0, py0)
    val fx = (u0 - .5f) * pw; val fy = (v0 - .5f) * ph                         // titik sentuh dalam px layar, sumbu mengikuti layer
    val fl = (L0 - .5f) * pw; val fr = (.5f - R0) * pw; val ft = (T0 - .5f) * ph; val fb = (.5f - B0) * ph
    val hitC = 34f * dn; val hitE = 26f * dn
    var mask = 0
    run {
        val cx4 = floatArrayOf(fl, fr, fl, fr); val cy4 = floatArrayOf(ft, ft, fb, fb)
        val cm4 = intArrayOf(C_L or C_T, C_R or C_T, C_L or C_B, C_R or C_B)
        var best = hitC
        for (i in 0..3) { val d = hypot(fx - cx4[i], fy - cy4[i]); if (d < best) { best = d; mask = cm4[i] } }
        if (mask != 0) return@run
        val inside = fx > fl && fx < fr && fy > ft && fy < fb
        val tiny = (fr - fl) < 70f * dn || (fb - ft) < 70f * dn
        if (inside && tiny) { mask = C_MV; return@run }                         // bingkai kecil: dalam = geser (tepi tetap bisa lewat sudut / di luar)
        val inX = fx >= fl - hitE && fx <= fr + hitE; val inY = fy >= ft - hitE && fy <= fb + hitE
        if (inX && inY) {
            var bd = hitE
            if (abs(fx - fl) < bd) { bd = abs(fx - fl); mask = C_L }
            if (abs(fx - fr) < bd) { bd = abs(fx - fr); mask = C_R }
            if (abs(fy - ft) < bd) { bd = abs(fy - ft); mask = C_T }
            if (abs(fy - fb) < bd) { bd = abs(fy - fb); mask = C_B }
            if (mask == 0 && inside) mask = C_MV
        }
    }

    val thrU = 8f * dn / pw; val thrV = 8f * dn / ph
    val slop = 4f * dn
    var moved = false; var pinch = false; var snapNow = 0
    var pd0 = 1f; var pmu = 0f; var pmv = 0f; var sL = 0f; var sT = 0f; var sR = 0f; var sB = 0f

    fun write(l: Float, t: Float, r: Float, b: Float) {
        val n = normCrop(l.toDouble(), t.toDouble(), r.toDouble(), b.toDouble(), 0.0)
        cL = n[0].toFloat(); cT = n[1].toFloat(); cR = n[2].toFloat(); cB = n[3].toFloat()
        ed.setCrop(id, n[0], n[1], n[2], n[3])
    }
    fun setSnap(v: Int) { if (v != snapNow && v != 0) ed.hap.tick(); snapNow = v; ed.cropSnap = v }

    ed.cropActive = mask != 0
    try {
        while (true) {
            val ev = awaitPointerEvent(); val pressed = ev.changes.filter { it.pressed }
            if (pressed.size >= 2) {
                // dua jari: cubit = skala bingkai (rasio terjaga), geser = pindahkan bingkai
                val a = pressed[0].position; val b = pressed[1].position
                val d = hypot(a.x - b.x, a.y - b.y).coerceAtLeast(1f); val mx = (a.x + b.x) / 2; val my = (a.y + b.y) / 2
                if (!pinch) { pinch = true; pd0 = d; pmu = uOf(mx, my); pmv = vOf(mx, my); sL = cL; sT = cT; sR = cR; sB = cB; ed.cropActive = true }
                val fw = 1 - sL - sR; val fh = 1 - sT - sB
                val fMax = min(1f / fw, 1f / fh); val fMin = min(max(CM / fw, CM / fh), fMax)
                val f = (d / pd0).coerceIn(fMin, fMax)
                val nw = fw * f; val nh = fh * f
                val ccx = (sL + 1 - sR) / 2 + (uOf(mx, my) - pmu); val ccy = (sT + 1 - sB) / 2 + (vOf(mx, my) - pmv)
                val cx2 = ccx.coerceIn(nw / 2, 1 - nw / 2); val cy2 = ccy.coerceIn(nh / 2, 1 - nh / 2)
                write(cx2 - nw / 2, cy2 - nh / 2, 1 - (cx2 + nw / 2), 1 - (cy2 + nh / 2))
                moved = true; ev.changes.forEach { it.consume() }
                continue
            }
            if (pinch) { if (pressed.isEmpty()) break else continue }
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
            if (!ch.pressed) break
            if (mask == 0) continue
            if (!moved && hypot(ch.position.x - px0, ch.position.y - py0) < slop) continue
            moved = true
            val du = uOf(ch.position.x, ch.position.y) - u0; val dv = vOf(ch.position.x, ch.position.y) - v0
            var nl = L0; var nt = T0; var nr = R0; var nb = B0; var sn2 = 0
            val aspect = ed.cropAspect
            if (mask == C_MV) {
                // geser seluruh bingkai; magnet ke tepi media dan ke tengah
                var dl = du.coerceIn(-L0, R0); var dt = dv.coerceIn(-T0, B0)
                if (abs(L0 + dl) < thrU) { dl = -L0; sn2 = sn2 or C_L }
                else if (abs(R0 - dl) < thrU) { dl = R0; sn2 = sn2 or C_R }
                else if (abs((L0 + dl) - (R0 - dl)) < thrU) { dl = (R0 - L0) / 2; sn2 = sn2 or S_CX }
                if (abs(T0 + dt) < thrV) { dt = -T0; sn2 = sn2 or C_T }
                else if (abs(B0 - dt) < thrV) { dt = B0; sn2 = sn2 or C_B }
                else if (abs((T0 + dt) - (B0 - dt)) < thrV) { dt = (B0 - T0) / 2; sn2 = sn2 or S_CY }
                nl = L0 + dl; nr = R0 - dl; nt = T0 + dt; nb = B0 - dt
            } else if (aspect == null) {
                // bebas: tiap tepi bergerak sendiri
                if ((mask and C_L) != 0) {
                    var v = (L0 + du).coerceIn(0f, max(0f, 1 - R0 - CM))
                    if (v < thrU) { v = 0f; sn2 = sn2 or C_L } else if (abs(v - R0) < thrU && R0 <= 1 - R0 - CM) { v = R0; sn2 = sn2 or S_CX }
                    nl = v
                }
                if ((mask and C_R) != 0) {
                    var v = (R0 - du).coerceIn(0f, max(0f, 1 - L0 - CM))
                    if (v < thrU) { v = 0f; sn2 = sn2 or C_R } else if (abs(v - L0) < thrU && L0 <= 1 - L0 - CM) { v = L0; sn2 = sn2 or S_CX }
                    nr = v
                }
                if ((mask and C_T) != 0) {
                    var v = (T0 + dv).coerceIn(0f, max(0f, 1 - B0 - CM))
                    if (v < thrV) { v = 0f; sn2 = sn2 or C_T } else if (abs(v - B0) < thrV && B0 <= 1 - B0 - CM) { v = B0; sn2 = sn2 or S_CY }
                    nt = v
                }
                if ((mask and C_B) != 0) {
                    var v = (B0 - dv).coerceIn(0f, max(0f, 1 - T0 - CM))
                    if (v < thrV) { v = 0f; sn2 = sn2 or C_B } else if (abs(v - T0) < thrV && T0 <= 1 - T0 - CM) { v = T0; sn2 = sn2 or S_CY }
                    nb = v
                }
            } else {
                // rasio terkunci. af = lebar/tinggi dalam pecahan kotak
                val af = (aspect * bh / bw).toFloat()
                val minW = max(CM, CM * af); val minH = max(CM, CM / af)
                val pl = L0; val pr = 1 - R0; val pt = T0; val pb = 1 - B0
                val horiz = (mask and (C_L or C_R)) != 0; val vert = (mask and (C_T or C_B)) != 0
                if (horiz && vert) {
                    // sudut: sudut seberang tetap, ukuran mengikuti jari, rasio terjaga
                    val left = (mask and C_L) != 0; val top = (mask and C_T) != 0
                    val axp = if (left) pr else pl; val ayp = if (top) pb else pt
                    val cxp = (if (left) pl else pr) + du; val cyp = (if (top) pt else pb) + dv
                    val cap = min(if (left) axp else 1 - axp, (if (top) ayp else 1 - ayp) * af)
                    val w = max(min(max(abs(cxp - axp), abs(cyp - ayp) * af), cap), min(minW, cap)); val h = w / af
                    val nL = if (left) axp - w else axp; val nT = if (top) ayp - h else ayp
                    nl = nL; nr = 1 - (nL + w); nt = nT; nb = 1 - (nT + h)
                } else if (horiz) {
                    // tepi kiri/kanan: lebar berubah, tinggi mengikuti di sekitar pusat vertikal
                    val right = (mask and C_R) != 0
                    val raw = if (right) (pr + du) - pl else pr - (pl + du)
                    val cap = min(if (right) 1 - pl else pr, af)
                    val w = max(min(raw, cap), min(minW, cap)); val h = w / af
                    val top = ((T0 + 1 - B0) / 2 - h / 2).coerceIn(0f, max(0f, 1 - h))
                    nt = top; nb = 1 - (top + h)
                    if (right) { nl = pl; nr = 1 - (pl + w) } else { nr = R0; nl = pr - w }
                } else {
                    // tepi atas/bawah: tinggi berubah, lebar mengikuti di sekitar pusat horizontal
                    val bottom = (mask and C_B) != 0
                    val raw = if (bottom) (pb + dv) - pt else pb - (pt + dv)
                    val cap = min(if (bottom) 1 - pt else pb, 1 / af)
                    val h = max(min(raw, cap), min(minH, cap)); val w = h * af
                    val left = ((L0 + 1 - R0) / 2 - w / 2).coerceIn(0f, max(0f, 1 - w))
                    nl = left; nr = 1 - (left + w)
                    if (bottom) { nt = pt; nb = 1 - (pt + h) } else { nb = B0; nt = pb - h }
                }
            }
            setSnap(sn2)
            write(nl, nt, nr, nb)
            ch.consume()
        }
    } finally {
        ed.cropActive = false; ed.cropSnap = 0
        if (moved) ed.commit()
    }
}

/* ---------------- panel ---------------- */

/** Masuk mode crop untuk satu klip media: playhead masuk ke klip, stage dikunci ke klip ini, panel crop naik. */
fun openCrop(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return; val m = c.m ?: return
    if (c.type != "media" || m.kind == "audio") return
    if (ed.playing) ed.pause()
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    ed.sel = ClipSel(id)
    ed.cropAspect = null; ed.cropAspectKey = "free"
    ed.openPanel(PanelSpec(.40f, onClose = {
        ed.cropId = null; ed.cropAspect = null; ed.cropAspectKey = "free"; ed.cropActive = false; ed.cropSnap = 0; ed.lockId = null; ed.commit()
    }, fromDock = false, dp = 316f, flat = true, morph = false) { CropPanel(ed, id) })
    ed.cropId = id; ed.lockId = id
}

private fun cropReadout(c: Clip, tl: Double): String {
    val m = c.m ?: return "Crop"; val cp = cropAt(c, tl) ?: return "Crop"
    if (m.w <= 0 || m.h <= 0) return "Crop"
    return "Crop · ${((1 - cp[0] - cp[2]) * m.w).roundToInt()} × ${((1 - cp[1] - cp[3]) * m.h).roundToInt()}"
}

@Composable
fun CropPanel(ed: EditorState, id: String) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id)?.m != null } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        CropHeader(ed, id)
        KeyStrip(ed, id)
        CropPresets(ed, id)
        CropCorners(ed, id)
        Spacer(Modifier.height(8.dp + navBottom()))
    }
}

@Composable
private fun CropHeader(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val c = ed.clipOf(id) ?: return
    val tl = ed.tc - c.start; val tlc = tl.coerceIn(0.0, c.dur)
    // tombol kurva: muncul bila playhead ada di antara dua key pada salah satu properti crop (kurva dipakai bersama semua properti crop)
    val ck = CK.firstOrNull { segAt(c, it, tl) >= 0 }; val seg = ck?.let { segAt(c, it, tl) } ?: -1
    val cropped = cropAt(c, tlc) != null
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 7.dp)).background(cs.primaryContainer), Alignment.Center) { Ic(Icons.Rounded.Crop, tint = cs.onPrimaryContainer, size = 22.dp) }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(cropReadout(c, tlc), fontSize = 18.sp, fontWeight = FontWeight(800), letterSpacing = (-.2).sp, maxLines = 1)
            KfStatus(ed, id)
        }
        AnimatedVisibility(seg >= 0, enter = fadeIn(tween(160)) + expandHorizontally(tween(240)), exit = fadeOut(tween(100)) + shrinkHorizontally(tween(200))) {
            HeadBtn(Icons.Rounded.ShowChart, { ck?.let { openCurve(ed, id, it, seg) } }, shape = RoundedCornerShape(16.dp), size = DpSize(40.dp, 40.dp))
        }
        HeadBtn(Icons.Rounded.Refresh, { ed.resetCrop(id) }, enabled = cropped, shape = RoundedCornerShape(16.dp), size = DpSize(40.dp, 40.dp))
        DoneBtn(ed)
    }
}

private class CropPreset(val key: String, val label: String, val aspect: Double?)

@Composable
private fun CropPresets(ed: EditorState, id: String) {
    val m = ed.clipOf(id)?.m ?: return
    val cv = ed.project.canvas
    val list = remember(cv.w, cv.h, m.w, m.h) {
        buildList {
            add(CropPreset("free", "Free", null))
            if (m.w > 0 && m.h > 0) add(CropPreset("orig", "Original", m.w.toDouble() / m.h))
            add(CropPreset("canvas", "Canvas", cv.w.toDouble() / cv.h))
            RATIOS.forEach { add(CropPreset(it.id, it.id, it.w.toDouble() / it.h)) }
        }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        list.forEach { p ->
            Chip(p.label, {
                ed.cropAspectKey = p.key; ed.cropAspect = p.aspect; ed.hap.click()
                p.aspect?.let { ed.fitCropAspect(id, it) }
            }, on = ed.cropAspectKey == p.key)
        }
    }
}

@Composable
private fun CropCorners(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val v = ed.objVal(id, "cq")
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Ic(Icons.Rounded.RoundedCorner, tint = if (v > .004) cs.primary else cs.onSurfaceVariant, size = 22.dp)
        Text("Corners", Modifier.width(64.dp), fontSize = 13.sp, fontWeight = FontWeight(700), color = cs.onSurfaceVariant, maxLines = 1)
        CapsuleSlider(v, 0.0, 1.0, .01, 0.0, { ed.setProp(id, "cq", it) }, { ed.commit() }, Modifier.weight(1f), compact = true)
    }
}
