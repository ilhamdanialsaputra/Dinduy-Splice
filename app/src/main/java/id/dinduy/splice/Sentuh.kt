package id.dinduy.splice

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/** Ketukan cepat saat deretan masih meluncur: tanpa ini ketukannya cuma dianggap "rem" oleh scroll. */
internal fun Modifier.tapWhileScrolling(sc: ScrollState, onTap: () -> Unit): Modifier = composed {
    val tap by rememberUpdatedState(onTap)
    pointerInput(sc) {
        awaitEachGesture {
            val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!sc.isScrollInProgress) return@awaitEachGesture   // diam: clickable biasa yang urus
            while (true) {
                val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == d.id } ?: break
                if ((c.position - d.position).getDistance() > viewConfiguration.touchSlop * 1.5f) break
                if (!c.pressed) { if (c.uptimeMillis - d.uptimeMillis < 300) { c.consume(); tap() }; break }
            }
        }
    }
}

/** Selama sheet menutup: semua sentuhan di sisa sheet ditelan supaya tombolnya tidak ikut kepencet. */
internal fun Modifier.deadTouch(dead: Boolean): Modifier = if (!dead) this else pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
}
