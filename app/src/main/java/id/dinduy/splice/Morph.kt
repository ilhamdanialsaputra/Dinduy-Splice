package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * Serah-terima halaman "New project" -> editor (container transform ala Material 3 Expressive).
 *
 * Halaman New project TETAP tampil di bawah selama transisi. Tiga bagiannya benar-benar berubah bentuk:
 *  - kotak stage (abu) .......... melar jadi wadah stage editor
 *  - kotak rasio (label 9:16) ... melar jadi kanvas editor (warna ikut berubah, isi project muncul)
 *  - tombol "Start editing" ..... melar jadi kapsul dock "+ Add"
 * Sisanya: halaman lama memudar, top bar turun, timeline naik. Tiap bagian punya pegas sendiri (sedikit overshoot),
 * jadi gerakannya melar & memantul, bukan fade biasa. Semua rect dalam koordinat root.
 */
class NewMorph(
    val stage0: Rect, val ratio0: Rect, val btn0: Rect,
    val ratioLabel: String, val dims: String, val btnLabel: String, val project: Project,
) {
    val eFade = Animatable(0f); val eStage = Animatable(0f); val eRatio = Animatable(0f); val eBtn = Animatable(0f); val eBars = Animatable(0f)
    /** opasitas seluruh lapisan morph; memudar terakhir, setelah stage & dock asli di bawahnya siap */
    val ovA = Animatable(1f)
    // tujuan, dilaporkan EditorScreen setelah layout
    var stageBox: Rect? = null; var canvasRect: Rect? = null; var dock: Rect? = null

    fun stageShow() = sstep(.9f, .995f, eStage.value)
    fun dockShow() = sstep(.9f, .995f, eBtn.value)

    suspend fun run() = coroutineScope {
        launch { eFade.animateTo(1f, tween(300)) }
        launch { eStage.animateTo(1f, spring<Float>(.8f, 240f, .002f)) }
        launch { delay(40); eRatio.animateTo(1f, spring<Float>(.72f, 250f, .002f)) }
        launch { delay(70); eBtn.animateTo(1f, spring<Float>(.7f, 270f, .002f)) }
        launch { delay(100); eBars.animateTo(1f, spring<Float>(.84f, 220f, .002f)) }
    }

    suspend fun finishNow() { eFade.snapTo(1f); eStage.snapTo(1f); eRatio.snapTo(1f); eBtn.snapTo(1f); eBars.snapTo(1f); ovA.snapTo(0f) }
}

private fun lerpRect(a: Rect, b: Rect, t: Float) =
    Rect(a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t, a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t)

private fun fixRect(r: Rect) = Rect(r.left, r.top, max(r.right, r.left + 1f), max(r.bottom, r.top + 1f))
private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun DrawScope.iconText(center: Offset, vp: VectorPainter, tl: TextLayoutResult, iconPx: Float, gapPx: Float, color: Color, alpha: Float) {
    val total = iconPx + gapPx + tl.size.width
    val x0 = center.x - total / 2f
    translate(x0, center.y - iconPx / 2f) { with(vp) { draw(Size(iconPx, iconPx), alpha = alpha, colorFilter = ColorFilter.tint(color)) } }
    drawText(tl, color = color.copy(alpha = alpha), topLeft = Offset(x0 + iconPx + gapPx, center.y - tl.size.height / 2f))
}

/** Lapisan morph di atas editor: wadah stage, kanvas, dan tombol yang berubah bentuk dari halaman New project ke editor. */
@Composable
fun NewMorphOverlay(nm: NewMorph, frames: FrameProvider) {
    val c = MaterialTheme.colorScheme; val dn = LocalDensity.current.density
    val painter = remember { Painter() }
    val tm = androidx.compose.ui.text.rememberTextMeasurer()
    val arrow = rememberVectorPainter(Icons.AutoMirrored.Rounded.ArrowForward)
    val plus = rememberVectorPainter(Icons.Rounded.Add)
    val base = MaterialTheme.typography.bodyLarge
    val surfC = c.surfaceContainer; val surfPage = c.surface; val primC = c.primaryContainer; val prim = c.primary; val onPrim = c.onPrimary
    val onPC = c.onPrimaryContainer; val onSV = c.onSurfaceVariant
    val canvasBg = Color(nm.project.canvas.bg)
    Canvas(Modifier.fillMaxSize()) {
        val a = nm.ovA.value.coerceIn(0f, 1f); if (a <= .005f) return@Canvas

        // 1) wadah stage: kotak abu halaman New -> wadah stage editor
        val es = nm.eStage.value
        val sb = nm.stageBox ?: nm.stage0
        val s = fixRect(lerpRect(nm.stage0, sb, es))
        // wadah melebar sampai tepi layar, sudutnya meluruh jadi 0 dan warnanya larut ke permukaan halaman (editor tidak punya bingkai stage)
        drawRoundRect(lerp(surfC, surfPage, sstep(.2f, .85f, es)).copy(alpha = a), s.topLeft, s.size, CornerRadius(lerpF(32f * dn, 0f, sstep(0f, .9f, es)).coerceAtLeast(0f)))

        // 2) kotak rasio -> kanvas editor (warna ikut berubah ke warna kanvas, isi project muncul)
        val er = nm.eRatio.value
        val cr = nm.canvasRect ?: nm.ratio0
        val r = fixRect(lerpRect(nm.ratio0, cr, er))
        val r0 = min(44f, max(20f, min(nm.ratio0.width, nm.ratio0.height) / dn / 4f)) * dn
        val rr = (r0 * (1f - er.coerceIn(0f, 1f))).coerceAtLeast(0f)
        drawRoundRect(lerp(primC, canvasBg, sstep(.05f, .55f, er)).copy(alpha = a), r.topLeft, r.size, CornerRadius(rr))
        val la = sstep(.3f, .8f, er) * a
        if (la > .01f) drawIntoCanvas { cv ->
            val n = cv.nativeCanvas; val pr = nm.project
            val pw = pr.canvas.w.toFloat(); val ph = pr.canvas.h.toFloat(); val k = min(r.width / pw, r.height / ph)
            val ox = r.center.x - pw * k / 2f; val oy = r.center.y - ph * k / 2f
            val path = android.graphics.Path().apply { addRoundRect(android.graphics.RectF(r.left, r.top, r.right, r.bottom), rr, rr, android.graphics.Path.Direction.CW) }
            n.save(); n.clipPath(path)
            n.saveLayerAlpha(r.left, r.top, r.right, r.bottom, (la * 255).toInt())
            n.translate(ox, oy); n.scale(k, k); painter.draw(n, pr, 0.0, frames, effects = true)
            n.restore(); n.restore()
        }
        val lb = (1f - sstep(0f, .3f, er)) * a
        if (lb > .01f) {
            val t1 = tm.measure(nm.ratioLabel, base.copy(fontSize = 34.sp, fontWeight = FontWeight(800)), softWrap = false, maxLines = 1)
            val t2 = tm.measure(nm.dims, base.copy(fontSize = 12.sp, fontWeight = FontWeight(650)), softWrap = false, maxLines = 1)
            var y = r.center.y - (t1.size.height + t2.size.height) / 2f
            drawText(t1, color = onPC.copy(alpha = lb), topLeft = Offset(r.center.x - t1.size.width / 2f, y)); y += t1.size.height
            drawText(t2, color = onSV.copy(alpha = lb), topLeft = Offset(r.center.x - t2.size.width / 2f, y))
        }

        // 3) tombol Start editing -> kapsul dock "+ Add"
        val eb = nm.eBtn.value
        val dk = nm.dock ?: nm.btn0
        val b = fixRect(lerpRect(nm.btn0, dk, eb))
        drawRoundRect(lerp(prim, primC, sstep(.15f, .7f, eb)).copy(alpha = a), b.topLeft, b.size, CornerRadius(lerpF(44f * dn, 32f * dn, eb).coerceAtLeast(0f)))
        val a1 = (1f - sstep(0f, .35f, eb)) * a
        if (a1 > .01f) {
            val tl = tm.measure(nm.btnLabel, base.copy(fontSize = 22.sp, fontWeight = FontWeight(750)), softWrap = false, maxLines = 1)
            iconText(b.center, arrow, tl, 28f * dn, 8f * dn, onPrim, a1)
        }
        val a2 = sstep(.5f, .9f, eb) * a
        if (a2 > .01f) {
            val tl = tm.measure("Add", base.copy(fontSize = 17.sp, fontWeight = FontWeight(750)), softWrap = false, maxLines = 1)
            iconText(b.center, plus, tl, 28f * dn, 10f * dn, onPC, a2)
        }
    }
}
