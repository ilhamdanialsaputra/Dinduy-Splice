package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Preview efek di atas foto contoh; bergerak bolak-balik antara asli (0) dan efek penuh (1). */
@Composable
internal fun EffectThumb(type: String, modifier: Modifier, res: Int = R.drawable.fx_model, on: Boolean = true) {
    val img = ImageBitmap.imageResource(res)
    val soft = remember(img) { android.graphics.Bitmap.createScaledBitmap(img.asAndroidBitmap(), 16, maxOf(1, 16 * img.height / img.width), true).asImageBitmap() }
    // asli (ditahan sebentar) -> efek penuh (ditahan) -> asli; satu putaran 1,1 detik
    val anim by rememberInfiniteTransition(label = "fx").animateFloat(0f, 0f, infiniteRepeatable(keyframes {
        durationMillis = 1100; 0f at 0; 0f at 180; 1f at 480; 1f at 920; 0f at 1100
    }), label = "t")
    Canvas(modifier) {
        val k = maxOf(size.width / img.width, size.height / img.height)
        val sw = (size.width / k).toInt(); val sh = (size.height / k).toInt()
        val dst = IntSize(size.width.toInt(), size.height.toInt())
        val src = androidx.compose.ui.unit.IntOffset((img.width - sw) / 2, (img.height - sh) / 2)
        fun photo(f: ColorFilter? = null) = drawImage(img, srcOffset = src, srcSize = IntSize(sw, sh), dstSize = dst, colorFilter = f)
        fun mat(r: Float, g: Float, b: Float, add: Float) = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            r, 0f, 0f, 0f, add, 0f, g, 0f, 0f, add, 0f, 0f, b, 0f, add, 0f, 0f, 0f, 1f, 0f)))
        fun sat(v: Float) = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(v) })
        photo()
        if (!on) return@Canvas
        val t = anim; val w = size.width; val h = size.height
        when (type) {
            EFX_BLUR -> drawImage(soft, dstSize = dst, alpha = t, filterQuality = FilterQuality.High)
            EFX_BC -> photo(mat(.45f + 1.35f * t, .45f + 1.35f * t, .45f + 1.35f * t, 10f * t))   // gelap <-> terang menyala
            EFX_COLOR -> photo(sat(3f * t))                                                        // hitam putih <-> pekat
            EFX_FILTER -> {   // tiga tampilan berjajar, turun bergiliran
                val looks = listOf(sat(0f), mat(1.4f, 1f, .55f, 10f), mat(.6f, .95f, 1.5f, 10f))
                looks.forEachIndexed { i, f -> clipRect(w * i / 3, 0f, w * (i + 1) / 3, h * (t * 1.5f - i * .25f).coerceIn(0f, 1f)) { photo(f) } }
            }
            EFX_LUT -> {      // sapuan miring teal-orange
                val x = (w + h) * t
                val p = Path().apply { moveTo(0f, 0f); lineTo(x, 0f); lineTo(x - h, h); lineTo(0f, h); close() }
                clipPath(p) { photo(mat(1.6f, 1.05f, 1.35f, -45f)) }
                drawLine(Color.White, Offset(x, 0f), Offset(x - h, h), 2.dp.toPx())
            }
            EFX_CURVE -> {    // garis lurus melengkung jadi kurva S, kontras ikut naik
                val c = 1f + .9f * t
                photo(mat(c, c, c, 128f * (1f - c)))
                val l = w * .5f - h * .35f; val s = h * .7f; val top = h * .15f
                val p = Path().apply { moveTo(l, top + s); cubicTo(l + s * (.33f + .35f * t), top + s * (.67f + .33f * t), l + s * (.67f - .35f * t), top + s * (.33f - .33f * t), l + s, top) }
                drawPath(p, Color.Black.copy(.5f), style = Stroke(6.dp.toPx()))
                drawPath(p, Color.White, style = Stroke(3.dp.toPx()))
                drawCircle(Color.White, 4.dp.toPx(), Offset(l, top + s)); drawCircle(Color.White, 4.dp.toPx(), Offset(l + s, top))
            }
        }
    }
}

@Composable
internal fun PhotoLabel(text: String, modifier: Modifier) {
    Box(modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.75f)))).padding(12.dp, 16.dp, 12.dp, 9.dp)) {
        Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight(750), maxLines = 1)
    }
}
