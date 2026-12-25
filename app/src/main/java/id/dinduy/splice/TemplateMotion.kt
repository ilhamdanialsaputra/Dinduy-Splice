package id.dinduy.splice

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit

/** Angka bergulir per karakter: nilai naik masuk dari bawah, turun dari atas. */
@Composable
internal fun RollText(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier) {
    val m = LocalMotion.current
    Row(modifier) {
        text.forEachIndexed { i, ch ->
            key(text.length - i) {
                AnimatedContent(ch, transitionSpec = {
                    val d = if (targetState > initialState) 1 else -1
                    (slideInVertically(m.spatial(1)) { it * d } + fadeIn(m.eff(1))) togetherWith
                        (slideOutVertically(m.spatial(1)) { -it * d } + fadeOut(m.eff(1)))
                }, label = "roll") { Text(it.toString(), fontSize = size, color = color, fontWeight = FontWeight(800)) }
            }
        }
    }
}

/** Gepeng lalu membal setiap [on] menjadi true. */
@Composable
internal fun Modifier.jelly(on: Boolean): Modifier {
    val k = remember { Animatable(1f) }
    LaunchedEffect(on) { if (on) { k.snapTo(.84f); k.animateTo(1f, spring(.32f, 420f)) } else k.snapTo(1f) }
    return graphicsLayer { scaleX = 1f + (1f - k.value) * .5f; scaleY = k.value }
}
