package id.dinduy.splice

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pilihan bentuk: foto contoh yang dipotong sesuai bentuknya. */
@Composable
internal fun ShapePicker(selected: String, modifier: Modifier, onPick: (String) -> Unit) {
    val img = ImageBitmap.imageResource(R.drawable.fx_model)
    val cs = MaterialTheme.colorScheme
    val keys = if (selected == "path") listOf("path") + PRESET_SHAPES else PRESET_SHAPES
    Box(modifier.fillMaxWidth(), Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            keys.forEach { k ->
                val on = k == selected
                Column(
                    Modifier.width(96.dp).clip(RoundedCornerShape(20.dp)).background(if (on) cs.primaryContainer else cs.surfaceContainerHighest)
                        .clickable { onPick(k) }.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // bentuk digambar dulu, lalu foto hanya mengisi piksel bentuk (SrcIn)
                    Box(Modifier.size(80.dp).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
                        ShapeIcon(k, Color.White, Modifier.fillMaxSize())
                        Canvas(Modifier.fillMaxSize()) {
                            val side = minOf(img.width, img.height)
                            drawImage(img, IntOffset((img.width - side) / 2, 0), IntSize(side, side),
                                dstSize = IntSize(size.width.toInt(), size.height.toInt()), blendMode = BlendMode.SrcIn)
                        }
                    }
                    Text(if (on) "Edit" else SHAPES[k]?.name ?: "Custom", Modifier.padding(top = 4.dp), color = cs.onSurface, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
