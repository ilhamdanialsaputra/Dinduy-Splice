package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.launch

/** Tombol melar: ditekan jadi gepeng-lebar, dilepas membal. Hanya mengamati sentuhan (tidak mengonsumsi). */
internal fun Modifier.melar(): Modifier = composed {
    val a = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val press = scope.launch { a.animateTo(1f, spring(.9f, 1500f)) }
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Final)
                if (e.changes.none { it.pressed }) break
                if (e.changes.any { it.isConsumed && it.positionChange() != Offset.Zero }) break   // jadi scroll / geser
            }
            scope.launch { press.join(); a.animateTo(0f, spring(.28f, 450f)) }
        }
    }.graphicsLayer { val q = a.value; scaleX = 1f + .08f * q; scaleY = 1f - .11f * q }
}
