package id.dinduy.splice

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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

/** Pilihan bentuk: warna polos. */
@Composable
internal fun ShapePicker(selected: String, modifier: Modifier, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val keys = if (selected == "path") listOf("path") + PRESET_SHAPES else PRESET_SHAPES
    Box(modifier.fillMaxWidth(), Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            keys.forEachIndexed { i, k ->
                val on = k == selected
                val rad by animateDpAsState(if (on) 40.dp else 20.dp, spring(.45f, 450f), label = "sp-r")
                Column(
                    Modifier.width(96.dp).popIn(i).melar().clip(RoundedCornerShape(rad.coerceAtLeast(0.dp))).background(if (on) cs.primaryContainer else cs.surfaceContainerHighest)
                        .clickable { onPick(k) }.padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(80.dp), Alignment.Center) {
                        ShapeIcon(k, if (on) cs.primary else cs.onSurfaceVariant, Modifier.size(56.dp))
                    }
                    Text(if (on) "Edit" else SHAPES[k]?.name ?: "Custom", Modifier.padding(top = 4.dp), color = cs.onSurface, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
