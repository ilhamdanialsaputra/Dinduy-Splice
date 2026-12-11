package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/* =====================================================================================
 * Transport.kt — baris transport di atas rel properti (menggantikan "kotak" KeyStrip lama).
 *
 *   [ play ]  [ lane waktu (scrub + keyframe) ........ ]  [ ‹ › ◇ ]
 *
 * Satu baris, tanpa kartu pembungkus:
 *  - Play  : bulat primer; morph play <-> pause (glyph yang sama dengan tombol play utama editor) + bentuk bulat <-> squircle.
 *  - Lane  : KeyScrub (film / penggaris / gelombang + titik keyframe); wadah tonalnya = pasangan morph "strip" (timeline idle menyusut jadi lane ini).
 *  - Pill  : tombol keyframe. Awalnya hanya satu bulatan ◇. Begitu klip punya titik (keyframe / penanda), pill MEMEKAR ke kiri
 *            memunculkan ‹ › untuk lompat antar-titik. Tombol ◇ tidak pernah berpindah tempat (jangkar di tepi kanan).
 * ===================================================================================== */

/** Tinggi lane waktu (dp). */
internal const val LANE_H = 68f

/* ---------- play / pause ---------- */

private val PLAY_Q = arrayOf(
    arrayOf(floatArrayOf(8f, 5f), floatArrayOf(12.5f, 7.7f), floatArrayOf(12.5f, 16.3f), floatArrayOf(8f, 19f)),
    arrayOf(floatArrayOf(12.5f, 7.7f), floatArrayOf(19f, 12f), floatArrayOf(19f, 12f), floatArrayOf(12.5f, 16.3f)),
)
private val PAUSE_Q = arrayOf(
    arrayOf(floatArrayOf(7f, 5f), floatArrayOf(10.5f, 5f), floatArrayOf(10.5f, 19f), floatArrayOf(7f, 19f)),
    arrayOf(floatArrayOf(13.5f, 5f), floatArrayOf(17f, 5f), floatArrayOf(17f, 19f), floatArrayOf(13.5f, 19f)),
)

/** Glyph play <-> pause: dua segi empat yang bermorph (sama dengan PlayButton utama), plus "pop" kecil tiap berganti. */
@Composable
internal fun PlayGlyph(on: Boolean, tint: Color, size: Dp) {
    val mp = remember { Animatable(if (on) 1f else 0f) }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(on) {
        launch { mp.animateTo(if (on) 1f else 0f, spring(.45f, 340f)) }
        pop.snapTo(.62f); pop.animateTo(1f, spring(.32f, 480f))
    }
    Canvas(Modifier.size(size).graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = (1f - pop.value) * -25f }) {
        val k = this.size.width / 24f; val mm = mp.value.coerceIn(-.2f, 1.2f)
        for (i in 0..1) {
            val path = Path()
            for (j in 0..3) {
                val x = (PLAY_Q[i][j][0] + (PAUSE_Q[i][j][0] - PLAY_Q[i][j][0]) * mm) * k
                val y = (PLAY_Q[i][j][1] + (PAUSE_Q[i][j][1] - PLAY_Q[i][j][1]) * mm) * k
                if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close(); drawPath(path, tint); drawPath(path, tint, style = Stroke(1.8f * k, join = StrokeJoin.Round))
        }
    }
}

/** Tombol play: bulat primer saat diam, squircle tertiary saat memutar. Ditekan = mengecil dengan pegas. */
@Composable
internal fun PlayToggle(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 48.dp) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) 12.dp else if (playing) 16.dp else size / 2, spring(.45f, 380f), label = "pt-r")
    val sc by animateFloatAsState(if (pr) .9f else 1f, spring(.5f, 700f), label = "pt-s")
    val bg by animateColorAsState(if (playing) cs.tertiary else cs.primary, tween(300), label = "pt-bg")
    Box(
        modifier.size(size).graphicsLayer { scaleX = sc; scaleY = sc }.clip(RoundedCornerShape(r.coerceAtLeast(0.dp))).background(bg)
            .clickable(src, null) { hap.click(); onClick() },
        Alignment.Center,
    ) { PlayGlyph(playing, if (playing) cs.surface else cs.onPrimary, 26.dp) }
}

/* ---------- pill keyframe ---------- */

@Composable
private fun NavBtn(icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pr) .76f else 1f, spring(.5f, 700f), label = "nb-s")
    val a by animateFloatAsState(if (enabled) 1f else .32f, tween(160), label = "nb-a")
    Box(
        Modifier.width(32.dp).fillMaxHeight().graphicsLayer { scaleX = sc; scaleY = sc; alpha = a }
            .clickable(src, null, enabled = enabled) { hap.tick(); onClick() },
        Alignment.Center,
    ) { Ic(icon, tint = cs.onSurface, size = 22.dp) }
}

/**
 * Tombol keyframe bulat 40dp: ◇ berongga + tanda plus saat belum ada key di playhead; saat ada, jadi squircle tertiary dengan "cookie" penuh
 * (bahasa yang sama dengan titik di lane: playhead tepat di atas key = cookie). Diketuk: pop kecil + ledakan 8 kepingan keluar
 * (menambah) atau tersedot masuk (menghapus).
 * [onTap] mengembalikan true bila setelah ketukan ada key di playhead.
 */
@Composable
private fun KeyToggle(want: Boolean, onTap: () -> Boolean) {
    val cs = MaterialTheme.colorScheme; val m = LocalMotion.current; val hap = LocalHaptics.current
    var on by remember { mutableStateOf(want) }
    LaunchedEffect(want) { if (want != on) { delay(110); on = want } }
    val prog = remember { Animatable(if (want) 1f else 0f) }
    LaunchedEffect(on) { prog.animateTo(if (on) 1f else 0f, spring(.55f, 320f)) }
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) 10.dp else if (on) 14.dp else 20.dp, spring(.5f, 460f), label = "kt-r")
    val bg by animateColorAsState(if (on) cs.tertiary else Color.Transparent, tween(220), label = "kt-bg")
    val burst = remember { Animatable(1f) }
    var burstOn by remember { mutableStateOf(true) }
    val pop = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val offCol = cs.onSurface; val onCol = cs.onTertiary; val core = cs.tertiary; val spark = cs.tertiary
    Box(
        Modifier.size(40.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }
            .background(bg, RoundedCornerShape(r.coerceAtLeast(0.dp)))
            .clickable(src, null) {
                hap.confirm(); val v = onTap(); on = v
                if (!m.reduced) scope.launch {
                    burstOn = v; burst.snapTo(0f)
                    launch { burst.animateTo(1f, tween(m.d3)) }
                    pop.snapTo(.78f); pop.animateTo(1f, spring(.35f, 420f))
                }
            },
        Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) {
            val x = prog.value.coerceIn(0f, 1f)
            val c = Offset(size.width / 2f, size.height / 2f); val rr = 10.dp.toPx()
            rotate(x * 90f, c) {
                if (x < .999f) drawPath(kfPath(c, rr, x), offCol, alpha = 1f - x, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                if (x > .001f) { drawPath(kfPath(c, rr, x), onCol, alpha = x); drawCircle(core, rr * .28f * x, c) }
            }
            val a = (1f - x).coerceIn(0f, 1f)
            if (a > .01f) {
                val pl = 3.5.dp.toPx(); val sw = 2.dp.toPx()
                drawLine(offCol, Offset(c.x - pl, c.y), Offset(c.x + pl, c.y), sw, StrokeCap.Round, alpha = a)
                drawLine(offCol, Offset(c.x, c.y - pl), Offset(c.x, c.y + pl), sw, StrokeCap.Round, alpha = a)
            }
        }
        Canvas(Modifier.size(40.dp)) {
            val b = burst.value
            if (b < 1f) {
                val q = if (burstOn) b else 1f - b
                for (i in 0 until 8) {
                    val a = i / 8f * (PI * 2).toFloat(); val dst = 30.dp.toPx() * q
                    withTransform({ translate(size.width / 2f + cos(a) * dst, size.height / 2f + sin(a) * dst); rotate(180f * q, Offset.Zero) }) {
                        val sz = 9.dp.toPx() * (1.2f * (1f - q))
                        drawRoundRect(spark.copy(alpha = 1f - q * .4f), Offset(-sz / 2f, -sz / 2f), Size(sz, sz), CornerRadius(3.dp.toPx()))
                    }
                }
            }
        }
    }
}

/**
 * Pill keyframe: [‹ ›] (tumbuh ke kiri begitu ada titik untuk dituju) + [◇] (jangkar kanan, tidak pernah bergeser).
 * Lebar pill = pegas: 48dp (hanya ◇) -> 112dp; lane di sebelah kirinya menyesuaikan.
 */
@Composable
internal fun KeyPillBody(hasNav: Boolean, canPrev: Boolean, canNext: Boolean, at: Boolean, onPrev: () -> Unit, onNext: () -> Unit, onToggle: () -> Boolean, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val navW by animateDpAsState(if (hasNav) 64.dp else 0.dp, spring(.66f, 380f), label = "kp-w")
    val q = (navW / 64.dp).coerceIn(0f, 1f)
    Row(
        modifier.height(48.dp).background(cs.surfaceContainerHigh, RoundedCornerShape(24.dp)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(navW).fillMaxHeight().clipToBounds().graphicsLayer { alpha = q }, Alignment.CenterEnd) {
            Row(Modifier.requiredWidth(64.dp).fillMaxHeight()) {
                NavBtn(Icons.Rounded.ChevronLeft, canPrev, onPrev)
                NavBtn(Icons.Rounded.ChevronRight, canNext, onNext)
            }
        }
        KeyToggle(at, onToggle)
    }
}

/** Pill keyframe untuk SATU klip: ‹ › melompat antar keyframe / penanda, ◇ menambah / menghapus key di playhead. */
@Composable
internal fun KeyPill(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    val times = ed.navPoints(c)
    val prevT = times.lastOrNull { it < ed.tc - .03 }; val nextT = times.firstOrNull { it > ed.tc + .03 }
    val at = !ed.playing && ed.allKf(c).any { abs(it - ed.tc) < .04 }   // hanya keyframe, bukan penanda
    KeyPillBody(times.isNotEmpty(), prevT != null, nextT != null, at, { prevT?.let { ed.animC(it) } }, { nextT?.let { ed.animC(it) } }, {
        if (ed.playing) ed.pause(); ed.keyNow(id)
        val cc = ed.clipOf(id); cc != null && ed.allKf(cc).any { abs(it - ed.tc) < .04 }
    })
}

/**
 * Baris transport untuk satu klip: [play] [lane] [pill]. Menggantikan kartu "KeyStrip" lama (kartu > scrub + kartu > 4 tombol).
 * Pasangan morph: play <- tombol play idle ("tile"), lane <- timeline idle ("strip", wadah ikut menyusut), pill tumbuh dari bawah ("kpill").
 * Pada halaman Motion curve (kanal sub) lane = wadah asal grafik kurva; play & pill memudar.
 */
@Composable
internal fun KeyStrip(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val sch = LocalSheetMorph.current; val bch = LocalSubMorph.current
    val laneBg = { cs.surfaceContainerHigh }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp).height(sdp(LANE_H)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MorphPart(sch, "tile", true) { MorphPart(bch, "play", false) { PlayToggle(ed.playing, { ed.toggle() }) } }
        Spacer(Modifier.width(10.dp))
        MorphPart(sch, "strip", true, Modifier.weight(1f).fillMaxHeight(), bg = laneBg, hasBg = true, radius = 22.dp) {
            MorphPart(bch, "strip", false, bg = laneBg, radius = 22.dp) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).morphBg(laneBg, 22.dp, MorphRole(sch, "strip", true), MorphRole(bch, "strip", false))) {
                    KeyScrub(ed, id)
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        MorphPart(sch, "kpill", true) { MorphPart(bch, "kpill", false) { KeyPill(ed, id) } }
    }
}
