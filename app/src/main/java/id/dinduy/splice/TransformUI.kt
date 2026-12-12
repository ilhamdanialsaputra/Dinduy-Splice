package id.dinduy.splice

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/* =====================================================================================
 * TransformUI.kt — item rel untuk transform: Left–right, Up–down, Width, Height, Ratio (gembok), Rotate, Skew X/Y, Reset, Opacity.
 * Dipakai inspektur klip DAN panel objek/group, satu bahasa untuk semua.
 *
 * Model: lebar = s, tinggi = s · ar. Gembok TERKUNCI (default): mengubah lebar atau tinggi menskala keduanya, rasio terjaga.
 * Gembok TERBUKA: lebar dan tinggi berdiri sendiri (sisi yang tidak disentuh tetap). Semua properti (s, ar, skx, sky) bisa di-keyframe.
 * ===================================================================================== */

internal const val AR_MIN = .02
internal const val AR_MAX = 50.0
private const val SZ_MIN = .05
private const val SZ_MAX = 4.0

/** Nilai & tulis skala X/Y untuk SATU objek (single) atau banyak objek (multi-select: perubahan relatif, rasio masing-masing terjaga). */
internal class SizeCtl(val ed: EditorState, val ids: List<String>, val single: String?) {
    private fun tops() = ids.distinct()
    private fun avg(f: (String) -> Double): Double { val l = tops().map(f); return if (l.isEmpty()) 0.0 else l.average() }
    fun width() = avg { ed.objVal(it, "s") }
    fun ratio() = avg { ed.objVal(it, "ar") }
    fun height() = avg { ed.objVal(it, "s") * ed.objVal(it, "ar") }
    fun neutral() = tops().all { abs(ed.objVal(it, "ar") - 1.0) < 1e-6 && abs(ed.objVal(it, "skx")) < 1e-6 && abs(ed.objVal(it, "sky")) < 1e-6 }

    private fun write(k: String, v: Double) { if (single != null) ed.setProp(single, k, v) else ed.setMulti(ids, k, v) }

    fun setWidth(v: Double) {
        val w = width(); val r = ratio(); val nv = v.coerceIn(.02, 30.0)
        write("s", nv)
        if (!ed.sizeLock) write("ar", (r * w / nv).coerceIn(AR_MIN, AR_MAX))   // tinggi tetap
    }
    fun setHeight(v: Double) {
        val h = height().coerceAtLeast(1e-6); val nv = v.coerceAtLeast(.02)
        if (ed.sizeLock) write("s", (width() * nv / h).coerceIn(.02, 30.0))     // skala keduanya, rasio terjaga
        else write("ar", (ratio() * nv / h).coerceIn(AR_MIN, AR_MAX))           // lebar tetap
    }
    fun reset() { for (id in tops()) { ed.setProp(id, "ar", 1.0); ed.setProp(id, "skx", 0.0); ed.setProp(id, "sky", 0.0) } }
    fun key(k: String): List<Kf> = single?.let { ed.clipOf(it)?.kf?.get(k) } ?: emptyList()
    fun moving(vararg ks: String): Boolean = ks.any { k -> val a = key(k); a.any { abs(it.v - a[0].v) > 1e-6 } }
}

private fun pct(v: Double) = (v * 100).roundToInt().toString() + "%"
private fun deg(v: Double) = v.roundToInt().toString() + "°"

@Composable
private fun RowScope.SizeNote(text: String) = Text(text, Modifier.weight(1f).padding(start = 4.dp), fontSize = 14.sp, fontWeight = FontWeight(650), maxLines = 1)

/**
 * Semua item transform. [curve] = tombol kurva (hanya inspektur klip yang punya; panel objek mengirim null).
 */
internal fun transformItems(ed: EditorState, ids: List<String>, single: String?, curve: ((String) -> Pair<() -> Int, (Int) -> Unit>?)? = null): List<RailItem> {
    val sc = SizeCtl(ed, ids, single)
    fun lin(k: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, min: Double, max: Double, step: Double, def: Double, fmt: (Double) -> String): RailItem {
        fun cur() = if (single != null) ed.objVal(single, k) else ids.distinct().map { ed.objVal(it, k) }.let { if (it.isEmpty()) 0.0 else it.average() }
        val cv = curve?.invoke(k)
        return RailItem(k, label, icon, sc.moving(k),
            RailSlider({ cur() }, min, max, step, def,
                { if (single != null) ed.setProp(single, k, it) else ed.setMulti(ids, k, it) }, { ed.commit() }, { fmt(cur()) }),
            curveSeg = cv?.first, onCurve = cv?.second).kf(k)
    }
    val x = lin("x", "Left–right", Icons.Rounded.SwapHoriz, -700.0, 700.0, 1.0, 0.0) { it.roundToInt().toString() }
    val y = lin("y", "Up–down", Icons.Rounded.SwapVert, -1000.0, 1000.0, 1.0, 0.0) { it.roundToInt().toString() }
    val r = lin("r", "Rotate", Icons.Rounded.RotateRight, -360.0, 360.0, 1.0, 0.0, ::deg)
    val o = lin("o", "Opacity", Icons.Rounded.Opacity, 0.0, 1.0, .01, 1.0, ::pct)
    val skx = lin("skx", "Skew X", Icons.Rounded.FormatItalic, -SKEW_MAX, SKEW_MAX, 1.0, 0.0, ::deg)
    val sky = lin("sky", "Skew Y", Icons.Rounded.Height, -SKEW_MAX, SKEW_MAX, 1.0, 0.0, ::deg)

    val cw = curve?.invoke("s"); val ch = curve?.invoke("ar")
    val w = RailItem("s", "Width", Icons.Rounded.SwapHoriz, sc.moving("s"),
        RailSlider({ sc.width() }, SZ_MIN, SZ_MAX, .01, 1.0, { sc.setWidth(it) }, { ed.commit() }, { pct(sc.width()) }),
        curveSeg = cw?.first, onCurve = cw?.second).kf("s")
    val h = RailItem("sh", "Height", Icons.Rounded.Height, sc.moving("s", "ar"),
        RailSlider({ sc.height() }, SZ_MIN, SZ_MAX, .01, 1.0, { sc.setHeight(it) }, { ed.commit() }, { pct(sc.height()) }),
        curveSeg = ch?.first, onCurve = ch?.second).also { it.kfKey = { if (ed.sizeLock) "s" else "ar" } }
    val lock = RailItem("lock", "Ratio", if (ed.sizeLock) Icons.Rounded.Lock else Icons.Rounded.LockOpen, !ed.sizeLock) {
        SizeNote(if (ed.sizeLock) "Width and height move together" else "Width and height are separate")
        RailToggle(ed.sizeLock) { ed.sizeLock = it }
    }
    val reset = RailItem("shape0", "Reset", Icons.Rounded.Refresh, !sc.neutral()) {
        SizeNote(if (sc.neutral()) "Shape is not stretched" else "Clear stretch and skew")
        IBtn(Icons.Rounded.Refresh, { sc.reset(); ed.commit() }, sel = true, enabled = !sc.neutral(), size = 40.dp)
    }
    return listOf(x, y, w, h, lock, r, skx, sky, reset, o)
}
