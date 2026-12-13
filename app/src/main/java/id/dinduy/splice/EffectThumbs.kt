package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Preview efek di atas foto contoh; bergerak bolak-balik antara asli (0) dan efek penuh (1). */
@Composable
internal fun EffectThumb(type: String, modifier: Modifier) {
    val img = ImageBitmap.imageResource(R.drawable.fx_model)
    val soft = remember(img) { android.graphics.Bitmap.createScaledBitmap(img.asAndroidBitmap(), 32, 23, true).asImageBitmap() }
    val t by rememberInfiniteTransition(label = "fx").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1500, 250), RepeatMode.Reverse), label = "t")
    Canvas(modifier) {
        // center-crop
        val k = maxOf(size.width / img.width, size.height / img.height)
        val sw = (size.width / k).toInt(); val sh = (size.height / k).toInt()
        val x = (img.width - sw) / 2; val y = (img.height - sh) / 2
        val dst = IntSize(size.width.toInt(), size.height.toInt())
        fun photo(f: ColorFilter? = null) = drawImage(img, srcOffset = androidx.compose.ui.unit.IntOffset(x, y), srcSize = IntSize(sw, sh), dstSize = dst, colorFilter = f)
        fun mat(r: Float, g: Float, b: Float, add: Float) = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            r, 0f, 0f, 0f, add, 0f, g, 0f, 0f, add, 0f, 0f, b, 0f, add, 0f, 0f, 0f, 1f, 0f)))
        photo()
        when (type) {
            EFX_BLUR -> drawImage(soft, dstSize = dst, alpha = t, filterQuality = FilterQuality.High)
            EFX_BC -> photo(mat(1f + .35f * t, 1f + .35f * t, 1f + .35f * t, -20f * t))
            EFX_COLOR -> photo(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(2f * t) }))
            EFX_FILTER -> clipRect(right = size.width * t) { photo(mat(1.15f, 1f, .8f, 8f)) }
            EFX_LUT -> clipRect(right = size.width * t) { photo(mat(1.2f, 1.02f, 1.15f, -18f)) }
            EFX_CURVE -> {
                val c = 1f + .4f * t
                photo(mat(c, c, c, 128f * (1f - c)))
                val w = size.width; val h = size.height; val b = w * .14f * t
                val p = Path().apply { moveTo(w * .62f, h * .6f); cubicTo(w * .72f + b, h * .58f, w * .82f - b, h * .12f, w * .92f, h * .1f) }
                drawPath(p, Color.White, style = Stroke(2.dp.toPx()))
                drawCircle(Color.White, 3.dp.toPx(), Offset(w * .62f, h * .6f)); drawCircle(Color.White, 3.dp.toPx(), Offset(w * .92f, h * .1f))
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

@Composable
internal fun AddEffectRow(modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick)) {
        Image(ImageBitmap.imageResource(R.drawable.fx_beach), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(.65f), Color.Transparent))))
        Row(Modifier.align(Alignment.CenterStart).padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(Icons.Rounded.Add, null, tint = Color.White)
            Spacer(Modifier.width(10.dp))
            Text("Add effect", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight(750))
        }
    }
}
