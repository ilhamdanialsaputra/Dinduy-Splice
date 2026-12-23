package id.dinduy.splice

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import kotlin.math.ceil
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/* =====================================================================================
 * Keyframes.kt — desain titik keyframe (dipakai timeline utama & strip keyframe di inspektur).
 *
 * Bentuk: "permata" (belah ketupat membulat) yang MORPH jadi "cookie" bergelombang saat playhead
 * mendekat (morph kontinu berdasarkan jarak, jadi memantul mulus saat scrub / play), dan membesar
 * + berhalo saat di-drag. Satu fungsi gambar, dua tempat pakai -> bahasa visual konsisten.
 * ===================================================================================== */

/** Jari-jari polar (0..1) untuk morph permata -> cookie. */
private fun kfRadius(a: Double, morph: Float): Float {
    val q = a - PI / 4
    val gem = 1.0 / (abs(cos(q)).pow(3.0) + abs(sin(q)).pow(3.0)).pow(1.0 / 3.0) / 1.122
    val cookie = .92 + .08 * cos(8 * a)
    return (gem + (cookie - gem) * morph).toFloat()
}

private const val KF_N = 44
private const val KF_STEPS = 24
private val KF_COS = FloatArray(KF_N) { cos(it.toDouble() / KF_N * PI * 2).toFloat() }
private val KF_SIN = FloatArray(KF_N) { sin(it.toDouble() / KF_N * PI * 2).toFloat() }
/** tabel jari-jari: pow() tidak dihitung ulang per titik per frame */
private val KF_UNIT = Array(KF_STEPS + 1) { s -> FloatArray(KF_N) { kfRadius(it.toDouble() / KF_N * PI * 2, s / KF_STEPS.toFloat()) } }

private fun kfPath(c: Offset, r: Float, morph: Float): Path {
    val p = Path(); val unit = KF_UNIT[(morph.coerceIn(0f, 1f) * KF_STEPS + .5f).toInt()]
    for (i in 0 until KF_N) {
        val rr = unit[i] * r
        val x = c.x + KF_COS[i] * rr; val y = c.y + KF_SIN[i] * rr
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close(); return p
}

/**
 * Gambar satu titik keyframe.
 * @param r      jari-jari dasar (px)
 * @param morph  0 = permata, 1 = cookie (playhead tepat di atasnya)
 * @param lift   0..1 efek "terangkat" saat di-drag (membesar + halo)
 */
fun DrawScope.drawKfMarker(c: Offset, r: Float, morph: Float, lift: Float, fill: Color, ring: Color, core: Color) {
    val m = morph.coerceIn(0f, 1f); val l = lift.coerceIn(0f, 1.2f)
    val rr = r * (1f + .22f * m + .55f * l)
    if (l > .01f) drawCircle(fill.copy(alpha = .20f * l.coerceAtMost(1f)), rr * 2.1f, c)
    drawPath(kfPath(c, rr * 1.3f, m), ring)
    drawPath(kfPath(c, rr, m), fill)
    // lubang kecil di tengah saat "aktif": penanda bahwa posisi playhead = key ini
    if (m > .03f) drawCircle(core, rr * .26f * m, c)
}

private val GEMS = HashMap<Triple<Int, Color, Color>, ImageBitmap>()

/** Titik keyframe diam: digambar sekali ke bitmap, lalu ditempel (jauh lebih murah daripada dua Path per titik). */
fun DrawScope.drawKfGem(c: Offset, r: Float, fill: Color, ring: Color) {
    val half = ceil(r * 1.6f).toInt() + 1
    val key = Triple((r * 4f).toInt(), fill, ring)
    if (GEMS.size > 48) GEMS.clear()
    val img = GEMS.getOrPut(key) {
        ImageBitmap(half * 2, half * 2).also { bmp ->
            CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(bmp), Size(half * 2f, half * 2f)) {
                drawKfMarker(Offset(half.toFloat(), half.toFloat()), r, 0f, 0f, fill, ring, ring)
            }
        }
    }
    drawImage(img, Offset(c.x - half, c.y - half))
}

/** 0..1: seberapa dekat x ke playhead (px). Dipakai untuk morph kontinu. */
fun kfProximity(x: Float, playheadX: Float, reach: Float): Float {
    val d = abs(x - playheadX) / reach.coerceAtLeast(1f)
    val u = (1f - d).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

/** Gelembung waktu mengambang saat key di-drag (muncul membal, hilang mengecil). */
@Composable
fun KfTip(text: String, visible: Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current
    val a by animateFloatAsState(if (visible) 1f else 0f, m.bounce(2), label = "kftip")
    if (a < .01f) return
    Box(
        modifier.graphicsLayer { scaleX = .6f + .4f * a; scaleY = .6f + .4f * a; alpha = a.coerceIn(0f, 1f) }
            .clip(androidx.compose.foundation.shape.CircleShape).background(cs.tertiary)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        Alignment.Center,
    ) {
        Text(
            text, color = cs.onTertiary, fontSize = 12.sp, fontWeight = FontWeight(800),
            style = TextStyle(fontFamily = UiFont, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false,
        )
    }
}

fun fmtKfTime(t: Double): String = String.format(java.util.Locale.US, "%.2fs", t)
