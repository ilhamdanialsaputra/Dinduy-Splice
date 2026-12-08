package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.launch
import kotlin.math.*

/**
 * Denyut beat untuk playhead. 0 = bentuk biasa, 1 = cookie.
 * Saat play: meledak tiap kali playhead MELEWATI penanda lalu mengendap dengan pegas.
 * Saat diam: tetap cookie selama playhead tepat di atas penanda.
 */
@Composable
internal fun rememberBeat(ed: EditorState): () -> Float {
    val hit = remember(ed) { Animatable(0f) }
    LaunchedEffect(ed) {
        var prev = ed.t
        snapshotFlow { ed.t }.collect { now ->
            // lompatan besar = seek, bukan ketukan
            val crossed = ed.playing && now > prev && now - prev < .25 && ed.project.markers.any { it > prev && it <= now }
            prev = now
            if (crossed) launch { hit.snapTo(1f); hit.animateTo(0f, spring(.45f, 320f)) }
        }
    }
    val on by remember(ed) {
        derivedStateOf {
            val tol = .5 / ed.project.fps.coerceAtLeast(1) + 1e-6
            !ed.playing && ed.project.markers.any { abs(it - ed.t) <= tol }
        }
    }
    val hold = animateFloatAsState(if (on) 1f else 0f, LocalMotion.current.bounce(2), label = "beatHold")
    return remember(ed) { { if (abs(hit.value) > abs(hold.value)) hit.value else hold.value } }
}

/** Kepala playhead: pil/lingkaran (n = 2 bulat, 4 kotak membulat) yang morph jadi cookie 8 lekuk sambil memuai & berputar. */
internal fun DrawScope.drawBeatHead(center: Offset, hw: Float, hh: Float, n: Float, beat: Float, color: Color) {
    val l = beat.coerceIn(-.25f, 1.2f)
    val path = Path(); val steps = 72
    for (i in 0 until steps) {
        val a = i.toDouble() / steps * PI * 2
        val base = (abs(cos(a) / hw).pow(n.toDouble()) + abs(sin(a) / hh).pow(n.toDouble())).pow(-1.0 / n)
        val cookie = 1.45 * (.88 + .12 * cos(8 * a - l * PI))
        val r = base * (1.0 + l * (cookie - 1.0))
        val x = center.x + (cos(a) * r).toFloat(); val y = center.y + (sin(a) * r).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close(); drawPath(path, color)
}
