package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Pusat animasi "melar": SATU sentuhan aktif pada satu waktu.
 *  - Tombol yang ditekan ([owner]) memuai (bulging) searah sisi panjangnya, jadi terlihat melar.
 *  - Komponen lain di sekitarnya (tombol, kartu, chip, ubin, di mana pun di layar) MENYINGKIR memberi ruang:
 *    makin dekat makin jauh bergeser, makin jauh makin tidak terpengaruh.
 *  - Ditahan (hold) = melarnya bertambah sedikit. Dilepas = kembali dengan pegas halus (tanpa efek "kental" yang membal berlebihan).
 * Geometri tetangga dibaca SEKALI saat jari menyentuh (foto posisi), bukan tiap frame, jadi tidak ada umpan balik antara posisi dan transformasi.
 */
private const val MELAR_INTENT_MS = 60L
private const val MELAR_HOLD_MS = 280L

internal object MelarHub {
    private val live = HashMap<Any, LayoutCoordinates>()
    private val shifts = HashMap<Any, Offset>()
    private var job: Job? = null
    /** jumlah melar: 0 = diam, 1 = ditekan, ~1.25 = ditahan */
    val amt = Animatable(0f)
    var owner by mutableStateOf<Any?>(null)
        private set
    /** tambahan ukuran tombol yang ditekan (px) */
    var gx = 0f
        private set
    var gy = 0f
        private set

    fun register(t: Any, lc: LayoutCoordinates) { live[t] = lc }
    fun unregister(t: Any) { live.remove(t); shifts.remove(t); if (owner === t) { job?.cancel(); owner = null } }
    fun shiftOf(t: Any): Offset? = shifts[t]

    private fun contains(a: Rect, b: Rect, tol: Float = 1.5f) =
        a.left <= b.left + tol && a.top <= b.top + tol && a.right >= b.right - tol && a.bottom >= b.bottom - tol

    fun press(t: Any, dn: Float, scope: CoroutineScope) {
        val me = live[t] ?: return
        if (!me.isAttached || me.size.width < 2 || me.size.height < 2) return
        val p = me.positionInRoot(); val ps = me.size
        val w = ps.width.toFloat(); val h = ps.height.toFloat()
        val pr = Rect(p.x, p.y, p.x + w, p.y + h)
        // sisi panjang tumbuh lebih banyak (melar), sisi pendek sedikit; tombol kecil tumbuh sama rata
        val longG = (.06f * max(w, h)).coerceIn(5f * dn, 16f * dn)
        val shortG = (.10f * min(w, h)).coerceIn(3f * dn, 7f * dn)
        if (w >= h) { gx = longG; gy = shortG } else { gx = shortG; gy = longG }
        shifts.clear()
        val reach = 40f * dn
        for ((k, lc) in live) {
            if (k === t || !lc.isAttached) continue
            val s = lc.size; if (s.width < 2 || s.height < 2) continue
            val o = lc.positionInRoot()
            val r = Rect(o.x, o.y, o.x + s.width, o.y + s.height)
            if (contains(r, pr) || contains(pr, r)) continue     // induk / anak dari tombol ini ikut bergerak bersamanya
            val dx = r.center.x - pr.center.x; val dy = r.center.y - pr.center.y
            val gapX = max(0f, abs(dx) - (r.width + pr.width) / 2f); val gapY = max(0f, abs(dy) - (r.height + pr.height) / 2f)
            val ovY = ((min(r.bottom, pr.bottom) - max(r.top, pr.top)) / min(r.height, pr.height)).coerceIn(0f, 1f)
            val ovX = ((min(r.right, pr.right) - max(r.left, pr.left)) / min(r.width, pr.width)).coerceIn(0f, 1f)
            val sx = if (abs(dx) < 2f) 0f else (if (dx > 0) 1f else -1f) * gx / 2f * exp(-gapX / reach) * (.25f + .75f * ovY)
            val sy = if (abs(dy) < 2f) 0f else (if (dy > 0) 1f else -1f) * gy / 2f * exp(-gapY / reach) * (.25f + .75f * ovX)
            if (abs(sx) > .15f || abs(sy) > .15f) shifts[k] = Offset(sx, sy)
        }
        owner = t
        job?.cancel()
        job = scope.launch { amt.animateTo(1f, spring(.8f, 900f)) }
    }

    fun hold(t: Any, scope: CoroutineScope) {
        if (owner !== t) return
        job?.cancel()
        job = scope.launch { amt.animateTo(1.25f, spring(.75f, 260f)) }
    }

    fun release(t: Any, scope: CoroutineScope) {
        if (owner !== t) return
        job?.cancel()
        job = scope.launch { amt.animateTo(0f, spring(.72f, 480f)); if (owner === t) owner = null }
    }
}

/**
 * Mengamati satu jari. false = jari diangkat (ketukan / tahanan selesai).
 * true = jari ini BERGESER: melewati ambang geser (touchSlop), atau gerakannya sudah diambil komponen lain (scroll, slider, drag).
 * Melar hanya untuk jari yang DIAM: begitu jari bergeser, melar tidak boleh ikut campur.
 */
private suspend fun AwaitPointerEventScope.melarWatch(id: PointerId, origin: Offset, slop: Float): Boolean {
    while (true) {
        val e = awaitPointerEvent(PointerEventPass.Final)
        val c = e.changes.firstOrNull { it.id == id } ?: return false
        if (!c.pressed) return false
        if (c.isConsumed && c.positionChange() != Offset.Zero) return true
        if ((c.position - origin).getDistance() > slop) return true
    }
}

/**
 * Tombol melar: ditekan / ditahan = tombol memuai (morphing melar) dan komponen lain di sekitarnya menyingkir memberi ruang.
 * Hanya mengamati sentuhan (tidak mengonsumsi), jadi aman dipasang bersama clickable / scroll / drag.
 */
internal fun Modifier.melar(): Modifier = composed {
    val token = remember { Any() }
    val scope = rememberCoroutineScope()
    val dn = LocalDensity.current.density
    DisposableEffect(token) { onDispose { MelarHub.unregister(token) } }
    Modifier
        .onGloballyPositioned { MelarHub.register(token, it) }
        .pointerInput(Unit) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val slop = viewConfiguration.touchSlop
                // Fase 1 (60 ms): baca niat jari. Bergeser = geseran (rel, strip filter, blend, dll): melar TIDAK menyala sama sekali,
                // jadi tidak ada kedip / tetangga bergeser di tengah geseran. Diangkat cepat = ketukan: tetap dapat denyut melar.
                val early = withTimeoutOrNull(MELAR_INTENT_MS) { melarWatch(d.id, d.position, slop) }
                if (early == true) return@awaitEachGesture
                MelarHub.press(token, dn, scope)
                if (early == false) { MelarHub.release(token, scope); return@awaitEachGesture }
                // Fase 2: jari masih diam. Tahan sampai 280 ms total = melar bertambah; bergeser kapan pun = lepas seketika, tidak bentrok dengan geseran.
                val finished = withTimeoutOrNull(MELAR_HOLD_MS - MELAR_INTENT_MS) { melarWatch(d.id, d.position, slop) }
                if (finished == null) { MelarHub.hold(token, scope); melarWatch(d.id, d.position, slop) }
                MelarHub.release(token, scope)
            }
        }
        .graphicsLayer {
            val o = MelarHub.owner
            if (o != null) {
                val q = MelarHub.amt.value
                if (o === token) {
                    scaleX = 1f + MelarHub.gx * q / size.width.coerceAtLeast(1f)
                    scaleY = 1f + MelarHub.gy * q / size.height.coerceAtLeast(1f)
                } else {
                    val s = MelarHub.shiftOf(token)
                    if (s != null) { translationX = s.x * q; translationY = s.y * q }
                }
            }
        }
}
