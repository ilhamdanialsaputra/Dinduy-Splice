package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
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

/**
 * Deretan ubin foto bergulir (dipakai Mask, Key, dan rasio Crop). Ubin terpilih TIDAK diberi garis tepi / tulisan:
 * fotonya digelapkan (kontras) dan di tengahnya muncul ikon panel kontrol, tanda bahwa ketuk lagi = buka pengaturannya.
 */
@Composable
internal fun PhotoTilePicker(
    items: List<Pair<String, String>>, selected: String, isSet: (String) -> Boolean, onPick: (String) -> Unit,
    draw: DrawScope.(ImageBitmap, String, Float) -> Unit,
) {
    val img = ImageBitmap.imageResource(R.drawable.fx_model)
    val t by rememberInfiniteTransition(label = "fxp").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, 250), RepeatMode.Reverse), label = "t")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, (key, name) ->
            val on = key == selected && isSet(key)
            val k by animateFloatAsState(if (on) 1f else 0f, spring(.7f, 420f), label = "fxp-on")
            Box(Modifier.size(104.dp).popIn(i).melar().clip(RoundedCornerShape(20.dp)).clickable { onPick(key) }) {
                Canvas(Modifier.fillMaxSize()) { draw(img, key, t) }
                // terpilih: kontras (digelapkan) + ikon panel kontrol di tengah
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = k }.background(Color.Black.copy(alpha = .42f)))
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = k; scaleX = .6f + .4f * k; scaleY = .6f + .4f * k }, Alignment.Center) {
                    Icon(Icons.Rounded.Tune, null, Modifier.size(30.dp), Color.White)
                }
                PhotoLabel(name, Modifier.align(Alignment.BottomStart))
            }
        }
    }
}

/** Pilihan jenis Mask / Key: tiap kotak foto contoh dengan animasi hasilnya. */
@Composable
internal fun FxTypePicker(types: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    PhotoTilePicker(types, selected, { it != "none" && it != "off" }, onPick) { img, key, t -> preview(img, key, t) }
}

/**
 * Pilihan rasio Crop: foto contoh dengan bingkai crop berrasio itu (bagian di luar bingkai digelapkan).
 * [items] = (kunci, nama, rasio lebar/tinggi; null = bebas, kunci "orig" = seluruh foto).
 */
@Composable
internal fun CropRatioPicker(items: List<Triple<String, String, Double?>>, selected: String, onPick: (String) -> Unit) {
    val aspect = remember(items) { items.associate { it.first to it.third } }
    PhotoTilePicker(items.map { it.first to it.second }, selected, { true }, onPick) { img, key, t -> cropPreview(img, key, aspect[key], t) }
}

private fun DrawScope.cropPreview(img: ImageBitmap, key: String, ratio: Double?, t: Float) {
    val side = minOf(img.width, img.height)
    fun photo(alpha: Float = 1f) = drawImage(img, IntOffset((img.width - side) / 2, 0), IntSize(side, side),
        dstSize = IntSize(size.width.toInt(), size.height.toInt()), alpha = alpha)
    if (key == "orig") { photo(); return }
    // bingkai: rasio tertentu (muat di dalam kotak, sedikit "bernapas"), atau bebas (persegi panjang yang bergoyang)
    val pad = size.width * (.12f - .04f * t)
    val bw = size.width - 2 * pad; val bh = size.height - 2 * pad
    val fw: Float; val fh: Float
    if (ratio == null) { fw = bw * (1f - .25f * t); fh = bh * (.75f + .15f * t) }
    else { val r = ratio.toFloat(); if (r >= 1f) { fw = bw; fh = bw / r } else { fh = bh; fw = bh * r } }
    val box = Rect(Offset((size.width - fw) / 2, (size.height - fh) / 2), Size(fw, fh))
    photo(.35f)
    clipPath(Path().apply { addRect(box) }) { photo() }
    drawRect(Color.White, box.topLeft, box.size, style = Stroke(1.5.dp.toPx()))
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
