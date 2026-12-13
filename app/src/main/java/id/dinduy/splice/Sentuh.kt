package id.dinduy.splice

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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

/* =====================================================================================
 * Zona geser bersama: area KOSONG di sekitar rel (judul sheet, teks petunjuk) ikut menggeser rel yang sama,
 * jadi jempol tidak perlu tepat di atas deretan ikon / ubin. Zona hanya dipasang di area yang tidak punya tombol
 * (tidak menabrak hitbox lain), dan memakai ScrollState + fling yang SAMA dengan rel, jadi snap / pilihan / haptik identik.
 * ===================================================================================== */

internal class RailSwipeTarget(val sc: ScrollState, val fling: androidx.compose.foundation.gestures.FlingBehavior?, val src: androidx.compose.foundation.interaction.MutableInteractionSource?)

internal object RailSwipeHub {
    /** tumpukan: sheet induk & anak bisa hidup bersamaan saat transisi; yang terakhir terdaftar (paling atas) yang dipakai, yang di bawahnya kembali dipakai saat anak ditutup */
    private val stack = androidx.compose.runtime.mutableStateListOf<RailSwipeTarget>()
    val cur: RailSwipeTarget? get() = stack.lastOrNull()
    fun register(t: RailSwipeTarget) { stack.remove(t); stack.add(t) }
    fun unregister(t: RailSwipeTarget) { stack.remove(t) }
}

/** Daftarkan rel (dial / strip) sebagai tujuan zona geser selama komposisinya hidup. */
@androidx.compose.runtime.Composable
internal fun RegisterRailSwipe(sc: ScrollState, fling: androidx.compose.foundation.gestures.FlingBehavior? = null, src: androidx.compose.foundation.interaction.MutableInteractionSource? = null) {
    val t = androidx.compose.runtime.remember(sc, fling, src) { RailSwipeTarget(sc, fling, src) }
    androidx.compose.runtime.DisposableEffect(t) { RailSwipeHub.register(t); onDispose { RailSwipeHub.unregister(t) } }
}

/** Pasang di area kosong: geser horizontal di sini = menggeser rel yang terdaftar. Tanpa rel terdaftar = tidak berbuat apa-apa. */
internal fun Modifier.railSwipeZone(): Modifier = composed {
    val t = RailSwipeHub.cur
    if (t == null) Modifier else Modifier.scrollable(
        state = t.sc, orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
        flingBehavior = t.fling ?: androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior(),
        interactionSource = t.src,
    )
}
