package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Kotak pilihan mekar bergiliran setiap halamannya muncul. */
internal fun Modifier.popIn(i: Int): Modifier = composed {
    val a = remember { Animatable(0f) }
    val sheet = LocalSheetMorph.current
    LaunchedEffect(Unit) { delay(40L + 35L * minOf(i, 7)); a.animateTo(1f, spring(.7f, 380f)) }
    graphicsLayer {
        val g = sheet?.grow("rail") ?: 1f
        val d = minOf(i, 7) * .05f
        val q = a.value * if (g >= 1f) 1f else ((g - d) / (1f - d)).coerceIn(0f, 1f); val k = .7f + .3f * q
        scaleX = k; scaleY = k; alpha = q.coerceIn(0f, 1f); translationY = (1f - q) * 28.dp.toPx()
    }
}
