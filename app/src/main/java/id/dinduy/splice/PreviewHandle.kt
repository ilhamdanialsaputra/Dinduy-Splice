package id.dinduy.splice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* =====================================================================================
 * PreviewHandle.kt — pegangan drag di bawah preview.
 *
 * SATU pegangan kecil (garis tipis, bukan kartu / tombol besar) di batas preview dan kontrol bawah:
 *  - TANPA sheet : tarik = ubah ukuran preview. Berhenti di empat tingkat:
 *        -1 kecil   (preview mengecil, timeline LEGA: baris tinggi)
 *         0 normal
 *        .5 besar   (timeline RAPAT: baris tipis, dock menyingkir)
 *         1 penuh   (hanya transport, sama dengan mode preview penuh)
 *  - DENGAN sheet: tarik = sheet memanjang (-1) / normal (0) / menggepeng (+1). Header sheet memadat jadi satu baris.
 *
 * Gerak: jari menempel 1:1 dengan pegangan (jarak dihitung dari fungsi tinggi yang SAMA dipakai layout, dibalik dengan bisection),
 * lepas = pegas dengan kecepatan lempar jari, snap ke tingkat terdekat (diproyeksikan dengan kecepatan), haptik tiap melewati tingkat.
 * ===================================================================================== */

internal val PV_HANDLE_H = 16.dp   // area sentuh tetap diperluas Compose ke minimum 48dp bila tidak ada sasaran lain

/**
 * Saat panel bacaan gestur aktif (geser / cubit komponen di preview):
 *  false = ukuran blok bawah TETAP (breadcrumb + dock tidak menyusut, preview tidak ikut meluas); panel bacaan duduk di slot timeline yang
 *          tingginya terus mengikuti level preview (4 level, [PvGeo.tlH]); breadcrumb + dock + baris kontrol menghilang total.
 *  true  = perilaku lama: breadcrumb + dock menyusut ke nol dan preview meluas ke bawah (blok bawah memendek).
 */
internal const val GEST_EXPAND = false

/** Tingkat berhenti (nilai pv) dan indeks tingkatnya, untuk konteks tanpa sheet. */
internal val PV_STOPS = floatArrayOf(-1f, 0f, .5f, 1f)
internal val PV_LVLS = intArrayOf(-1, 0, 1, 2)

/** nilai pv dari tingkat idle (-1, 0, 1, 2) */
internal fun pvOfLevel(l: Int): Float = when (l) { -1 -> -1f; 0 -> 0f; 1 -> .5f; else -> 1f }

/**
 * Ukuran baris timeline yang mengikuti ukuran preview. Bentuk timeline TIDAK diperas dengan skala: tiap tingkat punya ukuran sendiri
 * (lega saat preview kecil, rapat saat preview besar) dan di antaranya berinterpolasi mulus. Dibaca dari fase layout / gambar.
 */
object TlMetrics {
    var src: EditorState? = null
    val pv: Float get() = src?.pv ?: 0f
    /** 0 normal .. 1 rapat (tercapai di pv = .5) */
    val compact: Float get() = (pv / .5f).coerceIn(0f, 1f)
    /** 0 normal .. 1 lega (tercapai di pv = -1) */
    val tall: Float get() = (-pv).coerceIn(0f, 1.15f)
}

/** Hubungan jarak pegangan (px, turun = positif) dengan nilai pv; satu per konteks (idle / sheet). */
class PvCtx(
    val disp: (Float) -> Float, val inv: (Float) -> Float,
    val stops: FloatArray, val lvls: IntArray, val canClose: Boolean = false,
) {
    val lo: Float get() = stops.first()
    val hi: Float get() = stops.last()
    companion object { val NONE = PvCtx({ 0f }, { 0f }, floatArrayOf(0f), intArrayOf(0)) }
}

/** Geometri sheet: tinggi berubah linear terhadap sv (menggepeng sebesar [save] px, memanjang sebesar [ext] px). */
internal fun sheetCtx(save: Float, ext: Float, canClose: Boolean): PvCtx {
    val st = ArrayList<Float>(3); val lv = ArrayList<Int>(3)
    if (ext > 1f) { st.add(-1f); lv.add(-1) }
    st.add(0f); lv.add(0)
    if (save > 1f) { st.add(1f); lv.add(1) }
    return PvCtx(
        disp = { v -> if (v >= 0f) save * v else ext * v },
        inv = { d -> if (d >= 0f) (if (save > 0f) d / save else 0f) else (if (ext > 0f) d / ext else 0f) },
        stops = st.toFloatArray(), lvls = lv.toIntArray(), canClose = canClose,
    )
}

/**
 * Geometri bagian bawah editor (idle) sebagai fungsi pv. Dipakai layout [IdleStack] DAN gestur pegangan, jadi jari menempel 1:1.
 * Satuan px. pv > 0: dock + breadcrumb menyingkir (0..0,5), lalu baris kontrol + timeline diserahkan ke transport (0,5..1).
 * pv < 0: timeline memanjang sebesar [extra].
 * Semua bagian linear terhadap pv, jadi total tinggi monoton (bisection pada [inv] selalu valid).
 */
class PvGeo {
    var ctrl = 0f; var crumb = 0f; var dock = 0f
    var tl0 = 0f; var tlC = 0f; var extra = 0f; var mini = 0f
    fun s0(pv: Float) = (pv * 2f).coerceIn(0f, 1f)
    fun s1(pv: Float) = (pv * 2f - 1f).coerceIn(0f, 1f)
    fun dockH(pv: Float) = dock * (1f - s0(pv))
    fun crumbH(pv: Float) = crumb * (1f - s0(pv))
    fun ctrlH(pv: Float) = ctrl * (1f - s1(pv))
    fun trH(pv: Float) = mini * s1(pv)
    fun tlH(pv: Float): Float =
        if (pv < 0f) tl0 + extra * (-pv).coerceAtMost(1.15f)
        else (tl0 + (tlC - tl0) * s0(pv) - tlC * s1(pv)).coerceAtLeast(0f)
    fun total(pv: Float) = ctrlH(pv) + crumbH(pv) + dockH(pv) + tlH(pv) + trH(pv)
    /** jarak (px) pegangan turun dari posisi normal */
    fun disp(pv: Float): Float = total(0f) - total(pv.coerceIn(-1.15f, 1f))
    fun inv(d: Float): Float {
        if (d <= 0f) return if (extra > 1f) d / extra else 0f
        val full = disp(1f)
        if (full <= 1f) return 0f
        if (d >= full) return 1f + (d - full) / full
        var lo = 0f; var hi = 1f
        repeat(24) { val mid = (lo + hi) / 2f; if (disp(mid) < d) lo = mid else hi = mid }
        return (lo + hi) / 2f
    }
}

/** Potongan vertikal [top, bottom] (koordinat lokal) dari sebuah layer: isi yang slot-nya menyusut "dimakan" tepi slot. */
private class BandShape(val top: Float, val bottom: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rectangle(Rect(0f, top, size.width, bottom))
}

/**
 * Susunan idle di bawah preview. Lima bagian (baris kontrol, breadcrumb, timeline, dock, transport mini) disusun dari tinggi yang
 * dihitung [PvGeo] dari ukuran preview: preview besar = dock & breadcrumb menyingkir, timeline merapat lalu menyerahkan tempatnya ke transport.
 * Tiap bagian diukur SEKALI pada tinggi alaminya dan hanya dipotong slot-nya (bukan diperas), timeline diukur pada tingginya sendiri
 * (ia menata ulang isinya dengan ukuran baris yang berbeda, lihat [TlMetrics]).
 *
 * Panel bacaan gestur ([readout], bagian ke-6): [gest] (0..1, pegas). Dengan [GEST_EXPAND] = false (bawaan) tidak ada slot yang berubah tinggi:
 * breadcrumb + dock + baris kontrol tetap menempati ruangnya tetapi HILANG TOTAL (alpha 0, tidak ditempatkan = tidak bisa disentuh), preview tidak meluas, blok bawah setinggi sebelum gestur; timeline juga tidak ditempatkan selama gestur. Dengan true, slot breadcrumb & dock
 * menyusut ke nol (preview meluas ke bawah sebesar itu).
 * Slot timeline TIDAK menyusut: ia tetap setinggi level preview saat ini (4 level, [PvGeo.tlH]); timeline memudar dan panel bacaan memudar masuk
 * di slot yang sama pada tinggi yang sama.
 */
@Composable
internal fun IdleStack(
    ed: EditorState, tl0Dp: Float, tlCDp: Float, extraDp: Float,
    controls: @Composable () -> Unit, crumb: @Composable () -> Unit, timeline: @Composable () -> Unit,
    dock: @Composable () -> Unit, transport: @Composable () -> Unit,
    gest: () -> Float = { 0f }, readout: @Composable () -> Unit = {}, square: () -> Float = { 0f },
) {
    val geo = ed.pvGeo
    Layout(content = {
        Box { controls() }
        Box { crumb() }
        Box { timeline() }
        Box { dock() }
        Box { transport() }
        Box { readout() }
    }) { ms, c ->
        val w = c.maxWidth
        val lc = Constraints(w, w, 0, c.maxHeight)
        val pCtrl = ms[0].measure(lc); val pCrumb = ms[1].measure(lc); val pDock = ms[3].measure(lc); val pTr = ms[4].measure(lc)
        val dn = density
        geo.ctrl = pCtrl.height.toFloat(); geo.crumb = pCrumb.height.toFloat(); geo.dock = pDock.height.toFloat()
        // rasio 1:1: timeline menyusut (paling banyak sampai 150dp) supaya slot preview >= lebar layar -> kanvas persegi penuh selebar layar.
        // Dihitung pada pv = 0 saja (konstan terhadap pv) supaya geometri tarik-pegangan tetap monoton dan tidak bergetar.
        val tl0o = tl0Dp * dn; val sqK = square().coerceIn(0f, 1f)
        val cut = if (sqK > .001f) (w + 2f * stagePad(dn) - (c.maxHeight - (geo.ctrl + geo.crumb + geo.dock + tl0o))).coerceIn(0f, (tl0o - min(150f * dn, tl0o)).coerceAtLeast(0f)) * sqK else 0f
        geo.tl0 = tl0o - cut; geo.tlC = min(tlCDp * dn, geo.tl0); geo.extra = extraDp * dn
        geo.mini = min(pTr.height.toFloat(), geo.ctrl + geo.tlC)
        val pv = ed.pv.coerceIn(-1.15f, 1f)
        val gq = gest().coerceIn(0f, 1.1f); val gc = gq.coerceAtMost(1f)
        val gx = if (GEST_EXPAND) gc else 0f   // seberapa jauh breadcrumb + dock menyusut selama gestur (0 = tetap)
        val hCtrl = geo.ctrlH(pv).roundToInt(); val hCrumb = (geo.crumbH(pv) * (1f - gx)).roundToInt(); val hDock = (geo.dockH(pv) * (1f - gx)).roundToInt()
        val hTlN = geo.tlH(pv).roundToInt().coerceAtLeast(0); val hTr = geo.trH(pv).roundToInt()
        val hTl = hTlN
        val pTl = ms[2].measure(Constraints(w, w, hTlN, hTlN))
        val pRd = ms[5].measure(Constraints(w, w, hTlN, hTlN))
        val s0 = geo.s0(pv); val s1 = geo.s1(pv)
        val gDim = 1f - sstep(0f, .5f, gc)   // selama gestur: baris kontrol, breadcrumb, dock HILANG TOTAL (hanya panel bacaan yang tampak)
        val aCtrl = (1f - sstep(0f, .4f, s1)) * gDim; val aCrumb = (1f - sstep(0f, .6f, s0)) * gDim; val aDock = (1f - sstep(0f, .6f, s0)) * gDim
        val aTl = (1f - sstep(0f, .6f, s1)) * (1f - sstep(0f, .45f, gc)); val aTr = 1f   // transport: tiap bagiannya punya alpha sendiri (lihat BigTransport)
        val aRd = sstep(.25f, .8f, gc)
        layout(w, hCtrl + hCrumb + hTl + hDock + hTr) {
            var y = 0
            // slot bawah-menempel: isi tertahan di dasar slot, yang menyusut memakannya dari atas
            // baris kontrol DIAM di atas (tidak dipotong / diangkat) dan memudar: tombol play-nya jadi titik awal morph ke transport (lihat BigTransport)
            if (aCtrl > .001f) pCtrl.placeWithLayer(0, 0) { alpha = aCtrl }
            y += hCtrl
            if (hCrumb > 0 && aCrumb > .001f) pCrumb.placeWithLayer(0, y + hCrumb - pCrumb.height) { alpha = aCrumb; if (hCrumb < pCrumb.height) { clip = true; shape = BandShape((pCrumb.height - hCrumb).toFloat(), pCrumb.height.toFloat()) } }
            y += hCrumb
            if (aTl > .001f) pTl.placeWithLayer(0, y) { alpha = aTl; if (hTl < pTl.height) { clip = true; shape = BandShape(0f, hTl.toFloat()) } }
            if (gc > .002f && hTlN > 0) pRd.placeWithLayer(0, y) { alpha = aRd }
            y += hTl
            // dock: menempel di atas slot, bagian bawahnya yang terpotong lebih dulu
            if (hDock > 0 && aDock > .001f) pDock.placeWithLayer(0, y) { alpha = aDock; if (hDock < pDock.height) { clip = true; shape = BandShape(0f, hDock.toFloat()) } }
            y += hDock
            // transport duduk di atas (tanpa wipe dari bawah); play / seekbar / waktu masing-masing meluncur dari posisi komponen asalnya (BigTransport)
            if (hTr > 0) {
                val totH = hCtrl + hTl + hTr; val yTr = min(0, totH - pTr.height)
                pTr.placeWithLayer(0, yTr) { alpha = aTr; if (yTr < 0) { clip = true; shape = BandShape((-yTr).toFloat(), pTr.height.toFloat()) } }
            }
        }
    }
}

private fun band(raw: Float, lo: Float, hi: Float): Float {
    val a = .18f
    return when {
        raw > hi -> { val o = raw - hi; hi + o * a / (o + a) }
        raw < lo -> { val o = lo - raw; lo - o * a / (o + a) }
        else -> raw
    }
}

/**
 * Pegangan: garis kecil di tengah, area sentuh selebar layar setinggi [PV_HANDLE_H]. Saat disentuh garis menebal & memanjang;
 * di ujung rentang (preview penuh / timeline terlebar, sheet terpendek / terpanjang) garis menekuk jadi chevron yang menunjuk arah yang masih bisa ditarik.
 * Ketuk = pindah ke tingkat lain (normal <-> penuh, atau sheet normal <-> memanjang).
 * [canDrag]: false selama sheet sedang membuka / menutup (konteksnya belum menetap).
 */
@Composable
internal fun PreviewHandle(ed: EditorState, canDrag: () -> Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val m = LocalMotion.current
    var down by remember { mutableStateOf(false) }
    val g by animateFloatAsState(if (down) 1f else 0f, if (m.reduced) tween(90) else spring(.58f, 560f), label = "pvh")
    val ink = cs.onSurfaceVariant; val hot = cs.onSurface
    Box(modifier.fillMaxWidth().height(PV_HANDLE_H).pointerInput(ed) {
        awaitEachGesture {
            val d0 = awaitFirstDown(requireUnconsumed = false)
            if (!canDrag()) return@awaitEachGesture
            val ctx = ed.pvCtx
            val sheet = ed.panel != null
            val slop = viewConfiguration.touchSlop
            val v0 = if (sheet) ed.sv else ed.pv
            val disp0 = ctx.disp(v0)
            val vt = VelocityTracker(); vt.addPosition(d0.uptimeMillis, Offset.Zero)
            var acc = 0f; var started = false; var raw = v0; var lastStop = Float.NaN
            try {
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == d0.id } ?: break
                    if (!ch.pressed) {
                        down = false
                        if (!started) {
                            // ketuk: normal -> besar / memanjang; selain normal -> kembali normal
                            val cur = if (sheet) ed.svLvl else ed.pvLvl
                            val nxt = if (cur != 0) 0 else if (sheet) -1 else 2
                            if (nxt == 0 || nxt in ctx.lvls) {
                                if (sheet) ed.svLvl = nxt else ed.pvLvl = nxt
                                ed.pvVel = 0f; ed.pvTick++; hap.click()
                            }
                        } else {
                            val vy = vt.calculateVelocity().y
                            val cur = if (sheet) ed.sv else ed.pv
                            val e = .02f
                            val slope = ((ctx.disp(cur + e) - ctx.disp(cur - e)) / (2f * e)).let { if (abs(it) < 1f) 1f else it }
                            val vPv = (vy / slope).coerceIn(-14f, 14f)
                            val proj = cur + vPv * .16f
                            var bi = 0; var bd = Float.MAX_VALUE
                            for (i in ctx.stops.indices) { val dd = abs(ctx.stops[i] - proj); if (dd < bd) { bd = dd; bi = i } }
                            val closing = ctx.canClose && (raw > ctx.hi + .32f || (raw > ctx.hi && vPv > 5f))
                            ed.pvVel = vPv
                            if (!closing) { if (sheet) ed.svLvl = ctx.lvls[bi] else ed.pvLvl = ctx.lvls[bi] }
                            ed.pvDrag = false; ed.pvTick++
                            if (closing) ed.closePanel()
                            hap.tick()
                        }
                        break
                    }
                    acc += ch.position.y - ch.previousPosition.y
                    vt.addPosition(ch.uptimeMillis, Offset(0f, acc))
                    if (!started && abs(acc) > slop) { started = true; ed.pvDrag = true; down = true; hap.tick() }
                    if (started) {
                        raw = ctx.inv(disp0 + acc)
                        val shown = band(raw, ctx.lo, ctx.hi)
                        if (sheet) ed.sv = shown else ed.pv = shown
                        // detent: sedikit "klik" tiap melewati tingkat berhenti
                        var near = Float.NaN
                        for (s in ctx.stops) if (abs(shown - s) < .035f) near = s
                        if (!near.isNaN() && near != lastStop) hap.tick()
                        lastStop = near
                        ch.consume()
                    }
                }
            } finally {
                down = false
                if (ed.pvDrag) { ed.pvDrag = false; ed.pvTick++ }
            }
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            val v = if (ed.panel != null) ed.sv else ed.pv
            val up = sstep(.75f, 1f, v); val dn = sstep(-.75f, -1f, v)
            val gg = g.coerceIn(0f, 1f)
            val hw = (15f + 7f * gg).dp.toPx(); val sw = (4f + 1.2f * gg).dp.toPx()
            val cx = size.width / 2f; val cy = size.height / 2f
            // di ujung rentang garis menekuk jadi chevron: ujung atas (^) = hanya bisa ditarik ke atas, ujung bawah (v) = hanya ke bawah
            val cyc = cy + (dn - up) * 3.4.dp.toPx()
            val col = androidx.compose.ui.graphics.lerp(ink.copy(alpha = .34f), hot.copy(alpha = .78f), gg)
            val p = Path().apply { moveTo(cx - hw, cy); lineTo(cx, cyc); lineTo(cx + hw, cy) }
            drawPath(p, col, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
