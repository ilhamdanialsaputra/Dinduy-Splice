package id.dinduy.splice

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/* =====================================================================================
 * TimeUI.kt — FASE 3 (UI): Reverse, Freeze frame, dan sheet Speed curve (time remap).
 * Logika: TimeMap.kt. Sheet Time (wizard) punya empat kartu: Speed, Duration, Reverse & freeze, Speed curve.
 * Kartu Speed curve membuka sheet anak berisi grafik: sumbu X = isi klip (waktu sumber), sumbu Y = kecepatan (skala log, 1x di tengah).
 * ===================================================================================== */

/** Reverse: satu tombol. Jendela sumber tetap, hanya arah putarnya berbalik; durasi klip tidak berubah. */
internal fun reverseItem(ed: EditorState, id: String): RailItem {
    val c = ed.clipOf(id)
    return RailItem("reverse", "Reverse", Icons.Rounded.FastRewind, c?.isReversed == true) {
        val on = ed.clipOf(id)?.isReversed == true
        Chip(if (on) "Play forward" else "Play backward", { ed.toggleReverse(id) }, Modifier.weight(1f), icon = Icons.Rounded.FastRewind, on = on)
    }
}

/** Freeze frame di playhead: klip baru sepanjang 2 dtk menahan satu frame; klip asal dibelah (lihat freezeClipAt). */
internal fun freezeItem(ed: EditorState, id: String): RailItem =
    RailItem("freeze", "Freeze frame", Icons.Rounded.AcUnit) {
        Chip("Freeze frame at playhead", {
            val before = ed.selClip?.id
            ed.freeze()
            if (ed.selClip?.id != before) ed.closePanel()
        }, Modifier.weight(1f), icon = Icons.Rounded.AcUnit)
    }

/** Klip beku: satu tombol untuk mengembalikannya jadi video biasa (mulai dari frame yang ditahan). */
internal fun unfreezeItem(ed: EditorState, id: String): RailItem =
    RailItem("unfreeze", "Frozen frame", Icons.Rounded.AcUnit, true) {
        Chip("Play as video from this frame", {
            ed.modify(id) { it.copy(tm = it.tm?.copy(frz = false).norm(), au = it.au.copy(mute = false)) }
            ed.commit(); ed.seekTo(ed.t)
        }, Modifier.weight(1f), icon = Icons.Rounded.Speed)
    }

/** Kartu Speed curve di sheet Time. Ketuk kartunya langsung membuka sheet grafik (lihat WizardHub di Inspector). */
internal fun rampItem(ed: EditorState, id: String): RailItem {
    val c = ed.clipOf(id)
    return RailItem("ramp", "Speed curve", Icons.Rounded.ShowChart, c?.hasRamp == true) {
        Chip("Open speed curve", { openSpeedCurve(ed, id) }, Modifier.weight(1f), icon = Icons.Rounded.ShowChart)
    }
}

/** Buka sheet kurva kecepatan sebagai sheet anak. Klip tanpa kurva dibuatkan kurva datar dari kecepatannya sekarang (durasi tidak berubah). */
internal fun openSpeedCurve(ed: EditorState, id: String, wizIdx: Int? = null) {
    val c = ed.clipOf(id) ?: return
    if (c.type != "media" || c.isFrozen) return
    if (ed.playing) ed.pause()
    if (!c.hasRamp) ed.enableRamp(id)
    ed.openChild(PanelSpec(.5f, fromDock = true, dp = SheetDims.TOOL + 70f, flat = true, morph = true) { SpeedCurvePanel(ed, id) }.also { it.wizIdx = wizIdx })
}

/* ---------------- grafik ---------------- */

private const val LOG_RANGE = 4.6051701859880914   // ln(RAMP_MAX / RAMP_MIN) = ln(100)

/** kecepatan total -> posisi vertikal 0 (atas, RAMP_MAX) .. 1 (bawah, RAMP_MIN) */
private fun yFrac(v: Double): Double = 1.0 - ln(v.coerceIn(RAMP_MIN, RAMP_MAX) / RAMP_MIN) / LOG_RANGE
private fun yToSpeed(f: Double): Double = RAMP_MIN * exp((1.0 - f.coerceIn(0.0, 1.0)) * LOG_RANGE)

private fun fmtSpeed(v: Double): String = String.format(java.util.Locale.US, if (v < 1.0) "%.2fx" else "%.1fx", v)

@Composable
internal fun SpeedCurvePanel(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val c0 = ed.clipOf(id)
    if (c0 == null || c0.type != "media" || c0.isFrozen) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var sel by remember(id) { mutableIntStateOf(-1) }
    var loupe by remember(id) { androidx.compose.runtime.mutableStateOf(Offset.Unspecified) }
    val pts = c0.tm?.ramp ?: emptyList()
    val a = c0.inn; val b = max(clipSrcEnd(c0), a + .05)
    val status = if (c0.hasRamp) "Length " + fmtKfTime(c0.dur) else "No curve"
    val hap = ed.hap
    val sc = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Speed curve") { StatusLine(status, c0.hasRamp, false) }
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
                RegisterRailSwipe(sc)
                Row(Modifier.fillMaxWidth().horizontalScroll(sc).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RAMP_PRESETS.forEach { (pid, name) ->
                        Chip(name, {
                            val cc = ed.clipOf(id) ?: return@Chip
                            ed.setRamp(id, rampPreset(pid, cc.inn, max(clipSrcEnd(cc), cc.inn + .05)))
                            sel = -1; ed.commit(); hap.click()
                        }, height = 36.dp)
                    }
                }
                Canvas(
                    Modifier.fillMaxWidth().weight(1f).pointLoupe(-56f) { loupe }.pointerInput(id) {
                        awaitEachGesture {
                            val dn = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat(); val h = size.height.toFloat(); val dnsty = density
                            val padX = 18f * dnsty; val padY = 14f * dnsty
                            val cw = max(1f, w - 2 * padX); val ch = max(1f, h - 2 * padY)
                            val cl = ed.clipOf(id) ?: return@awaitEachGesture
                            val ra = cl.inn; val rb = max(clipSrcEnd(cl), ra + .05)
                            val list = cl.tm?.ramp ?: emptyList()
                            fun px(s: Double) = padX + ((s - ra) / (rb - ra)).toFloat() * cw
                            fun py(v: Double) = padY + yFrac(v).toFloat() * ch
                            // titik terdekat dalam 30dp
                            var hit = -1; var best = 30f * dnsty
                            for (i in list.indices) {
                                val d = (Offset(px(list[i].s), py(list[i].v * cl.speed)) - dn.position).getDistance()
                                if (d < best) { best = d; hit = i }
                            }
                            if (hit < 0) {
                                // sentuh kosong: batalkan pilihan (tanpa menelan geseran lain)
                                while (true) {
                                    val ev = awaitPointerEvent(); val chg = ev.changes.firstOrNull { it.id == dn.id } ?: break
                                    if (!chg.pressed) { sel = -1; break }
                                }
                                return@awaitEachGesture
                            }
                            sel = hit; hap.tick(); dn.consume()
                            val spd = cl.speed
                            val offX = px(list[hit].s) - dn.position.x; val offY = py(list[hit].v * spd) - dn.position.y
                            var snapped = false
                            while (true) {
                                val ev = awaitPointerEvent(); val chg = ev.changes.firstOrNull { it.id == dn.id } ?: break
                                if (!chg.pressed) break
                                val cur = ed.clipOf(id) ?: break
                                val l2 = (cur.tm?.ramp ?: emptyList())
                                if (hit >= l2.size) break
                                val eps = (rb - ra) * .02
                                val lo = if (hit > 0) l2[hit - 1].s + eps else ra
                                val hi = if (hit < l2.size - 1) l2[hit + 1].s - eps else rb
                                val nx = (ra + ((chg.position.x + offX - padX) / cw).coerceIn(0f, 1f) * (rb - ra)).coerceIn(min(lo, hi), max(lo, hi))
                                var total = yToSpeed(((chg.position.y + offY - padY) / ch).toDouble())
                                // magnet ke 1x (haptik saat menempel)
                                val near1 = abs(ln(total)) < .06
                                if (near1) total = 1.0
                                if (near1 != snapped) { snapped = near1; if (near1) hap.tick() }
                                val nv = (total / spd).coerceIn(RAMP_MIN, RAMP_MAX)
                                val np = l2.toMutableList(); np[hit] = RampPt(nx, nv)
                                ed.setRamp(id, np)
                                loupe = Offset(px(nx), py(total))
                                chg.consume()
                            }
                            loupe = Offset.Unspecified
                            ed.commit()
                        }
                    },
                ) {
                    val cl = ed.clipOf(id) ?: return@Canvas
                    val dnsty = density
                    val padX = 18f * dnsty; val padY = 14f * dnsty
                    val cw = size.width - 2 * padX; val ch = size.height - 2 * padY
                    if (cw <= 1f || ch <= 1f) return@Canvas
                    val ra = cl.inn; val rb = max(clipSrcEnd(cl), ra + .05)
                    val list = cl.tm?.ramp ?: emptyList()
                    fun px(s: Double) = padX + ((s - ra) / (rb - ra)).toFloat() * cw
                    fun py(v: Double) = padY + yFrac(v).toFloat() * ch
                    drawRoundRect(cs.surfaceContainerHigh, Offset(0f, 0f), size, CornerRadius(20f * dnsty))
                    // garis bantu 0.25x .. 8x; 1x lebih tegas
                    for (g in listOf(.25, .5, 2.0, 4.0, 8.0)) drawLine(cs.outlineVariant, Offset(padX, py(g)), Offset(padX + cw, py(g)), 1f * dnsty)
                    drawLine(cs.outline, Offset(padX, py(1.0)), Offset(padX + cw, py(1.0)), 1.6f * dnsty)
                    // playhead (posisi sumber di waktu sekarang)
                    val tl = (ed.tc - cl.start).coerceIn(0.0, cl.dur)
                    val ps = clipSrcAt(cl, tl)
                    if (ps in ra..rb) drawLine(cs.tertiary, Offset(px(ps), padY), Offset(px(ps), padY + ch), 2f * dnsty, cap = StrokeCap.Round)
                    // kurva
                    val path = Path()
                    val n = 120
                    for (i in 0..n) {
                        val s = ra + (rb - ra) * i / n
                        val x = px(s); val y = py(clipSpeedAt(cl, s))
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, cs.primary, style = Stroke(3.2f * dnsty, cap = StrokeCap.Round))
                    // titik
                    for (i in list.indices) {
                        val p = list[i]
                        if (p.s < ra - 1e-6 || p.s > rb + 1e-6) continue
                        val c1 = Offset(px(p.s), py(p.v * cl.speed))
                        val on = i == sel
                        drawCircle(if (on) cs.primary else cs.surface, (if (on) 11f else 8f) * dnsty, c1)
                        drawCircle(cs.primary, (if (on) 11f else 8f) * dnsty, c1, style = Stroke(2.4f * dnsty))
                    }
                }
                val selPt = pts.getOrNull(sel)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (selPt != null) "Point ${sel + 1} · " + fmtSpeed(selPt.v * c0.speed) else "Drag a point · 1x is the middle line",
                        Modifier.weight(1f).padding(start = 4.dp), color = cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1,
                    )
                    Chip("Add", {
                        val cc = ed.clipOf(id) ?: return@Chip
                        val l = cc.tm?.ramp ?: emptyList()
                        val ra = cc.inn; val rb = max(clipSrcEnd(cc), ra + .05)
                        val want = clipSrcAt(cc, (ed.tc - cc.start).coerceIn(0.0, cc.dur)).coerceIn(ra + (rb - ra) * .03, rb - (rb - ra) * .03)
                        val minGap = (rb - ra) * .02
                        if (l.any { abs(it.s - want) < minGap }) { ed.hap.tick(); return@Chip }
                        val v = (clipSpeedAt(cc, want) / cc.speed).coerceIn(RAMP_MIN, RAMP_MAX)
                        val np = (l + RampPt(want, v)).sortedBy { it.s }
                        ed.setRamp(id, np); sel = np.indexOfFirst { it.s == want }; ed.commit(); ed.hap.click()
                    }, icon = Icons.Rounded.Add, height = 36.dp)
                    Chip("Delete", {
                        val cc = ed.clipOf(id) ?: return@Chip
                        val l = cc.tm?.ramp ?: emptyList()
                        if (sel < 0 || sel >= l.size || l.size <= 2) { ed.hap.tick(); return@Chip }
                        ed.setRamp(id, l.filterIndexed { i, _ -> i != sel }); sel = -1; ed.commit(); ed.hap.click()
                    }, icon = Icons.Rounded.Delete, height = 36.dp)
                    Chip("Reset", {
                        val cc = ed.clipOf(id) ?: return@Chip
                        ed.setRamp(id, listOf(RampPt(cc.inn, 1.0 / cc.speed), RampPt(max(clipSrcEnd(cc), cc.inn + .05), 1.0 / cc.speed)).map { RampPt(it.s, it.v.coerceIn(RAMP_MIN, RAMP_MAX)) })
                        sel = -1; ed.commit(); ed.hap.click()
                    }, icon = Icons.Rounded.Refresh, height = 36.dp)
                }
            }
        }
    }
}
