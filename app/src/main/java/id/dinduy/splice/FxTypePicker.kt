package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** Pilihan jenis Mask / Key: tiap kotak foto contoh dengan animasi hasilnya. */
@Composable
internal fun FxTypePicker(types: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    val img = ImageBitmap.imageResource(R.drawable.fx_model)
    val t by rememberInfiniteTransition(label = "fxp").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, 250), RepeatMode.Reverse), label = "t")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        types.forEachIndexed { i, (key, name) ->
            Box(Modifier.size(104.dp).popIn(i).melar().clip(RoundedCornerShape(20.dp)).clickable { onPick(key) }) {
                Canvas(Modifier.fillMaxSize()) { preview(img, key, t) }
                PhotoLabel(name, Modifier.align(Alignment.BottomStart))
                if (key == selected && key != "none" && key != "off") {
                    Box(Modifier.fillMaxSize().border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(20.dp)))
                    Text("Edit", Modifier.align(Alignment.TopEnd).padding(7.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary).padding(10.dp, 3.dp),
                        color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun DrawScope.preview(img: ImageBitmap, key: String, t: Float) {
    val side = minOf(img.width, img.height)
    fun photo(alpha: Float = 1f, f: ColorFilter? = null) = drawImage(img, IntOffset((img.width - side) / 2, 0), IntSize(side, side),
        dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = alpha, colorFilter = f)
    fun keyOut(r: Float, g: Float, b: Float, add: Float) {
        val c = size.width / 6
        drawRect(Color(0xFFBDBDBD))
        for (x in 0..5) for (y in 0..5) if ((x + y) % 2 == 0) drawRect(Color.White, Offset(x * c, y * c), Size(c, c))
        photo(f = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, r, g, b, 1f, add))))
    }
    when (key) {
        "none", "off" -> photo()
        "luma" -> keyOut(-.9f * t, -1.8f * t, -.3f * t, 400f * t)
        "color", "range", "chroma" -> keyOut(5f * t, 0f, -5f * t, 0f)
        else -> {
            val c = Offset(size.width / 2, size.height * .45f); val r = size.width * (.28f + .1f * t)
            val box = Rect(c, r)
            val p = Path().apply {
                when (key) {
                    "rect" -> addRect(box)
                    "ellipse" -> addOval(box)
                    "pen" -> { moveTo(c.x, box.top); cubicTo(box.right + r * .4f, box.top, box.right, box.bottom, c.x, box.bottom); cubicTo(box.left - r * .2f, c.y + r * .6f, box.left, box.top, c.x, box.top) }
                    else -> {
                        val n = if (key == "star") 10 else 6
                        for (i in 0 until n) {
                            val a = i * 2 * PI.toFloat() / n - PI.toFloat() / 2; val d = if (key == "star" && i % 2 == 1) r * .5f else r * 1.1f
                            val x = c.x + cos(a) * d; val y = c.y + sin(a) * d
                            if (i == 0) moveTo(x, y) else lineTo(x, y)
                        }
                        close()
                    }
                }
            }
            photo(.3f); clipPath(p) { photo() }
            drawPath(p, Color.White, style = Stroke(1.5.dp.toPx()))
        }
    }
}
