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
            (TEXT_ANIM_STYLES + ("loop" to "Loop only")).forEachIndexed { n, (key, name) ->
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
                                // contoh = rumus yang sama dengan render (TextAnim.kt), jadi yang terlihat di sini = hasilnya
                                if (key != "none") {
                                    val demo = if (key == "loop") TextAnim(style = "none", loop = "wave") else TextAnim(style = key, dur = if (key == "type") .02 else .55, stagger = if (key == "type") .22 else .12)
                                    val ua = unitAnim(demo, i, 4, t * 1.7, 10.0, 26.sp.toPx())
                                    alpha = if (ua.show) ua.alpha.coerceIn(0f, 1f) else 0f
                                    translationX = ua.dx; translationY = ua.dy
                                    scaleX = ua.scale * ua.sx; scaleY = ua.scale * ua.sy; rotationZ = ua.rot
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
