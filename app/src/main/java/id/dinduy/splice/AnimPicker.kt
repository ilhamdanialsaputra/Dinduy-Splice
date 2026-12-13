package id.dinduy.splice

import androidx.compose.animation.core.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pilihan animasi teks: tiap kotak memainkan contoh geraknya per huruf. */
@Composable
internal fun AnimPicker(selected: String, modifier: Modifier, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val t by rememberInfiniteTransition(label = "anim").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "t")
    Box(modifier, Alignment.Center) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("none" to "None", "fade" to "Fade", "slide" to "Slide", "pop" to "Pop", "type" to "Type").forEachIndexed { n, (key, name) ->
                val on = key == selected
                val rad by animateDpAsState(if (on) 40.dp else 20.dp, spring(.45f, 450f), label = "an-r")
                val fg = if (on) cs.onPrimaryContainer else cs.onSurface
                Column(
                    Modifier.width(96.dp).popIn(n).melar().clip(RoundedCornerShape(rad.coerceAtLeast(0.dp)))
                        .background(if (on) cs.primaryContainer else cs.surfaceContainerHighest).clickable { onPick(key) }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(Modifier.height(56.dp).clipToBounds(), verticalAlignment = Alignment.CenterVertically) {
                        "Text".forEachIndexed { i, ch ->
                            Text(ch.toString(), Modifier.graphicsLayer {
                                val q = ((t * 1.8f) - i * .16f).coerceIn(0f, 1f)   // huruf bergiliran, lalu ditahan
                                when (key) {
                                    "fade" -> alpha = q
                                    "slide" -> { alpha = q; translationY = (1f - q) * (1f - q) * 40.dp.toPx() }
                                    "pop" -> { val k = if (q < .7f) q / .7f * 1.35f else 1.35f - (q - .7f) / .3f * .35f; scaleX = k; scaleY = k }
                                    "type" -> alpha = if (t * 1.5f > (i + 1) * .22f) 1f else 0f
                                }
                            }, color = fg, fontSize = 26.sp, fontWeight = FontWeight(800))
                        }
                    }
                    Text(if (on && key != "none") "Edit" else name, color = fg, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
