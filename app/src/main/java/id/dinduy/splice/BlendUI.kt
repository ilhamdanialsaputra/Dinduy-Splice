package id.dinduy.splice

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt

/* =====================================================================================
 * BlendUI.kt — sheet Blend: deretan ubin mode (Normal, Multiply, Screen, ...) untuk klip atau group.
 * Tiap ubin menampilkan contoh kecil (lingkaran abu-abu bergradasi di atas latar berwarna) yang digambar
 * dengan BlendMode Compose, jadi gambarannya cocok dengan hasil di preview. Rumus render: Blend.kt + GlBlend.kt.
 * Mode bukan properti keyframe: ketuk ubin = langsung berlaku (satu langkah undo).
 * ===================================================================================== */

private val BLEND_HINT = mapOf(
    BM_NORMAL to "Sits on top as usual",
    BM_MULTIPLY to "Darkens: white vanishes, black stays",
    BM_SCREEN to "Lightens: black vanishes, white stays",
    BM_OVERLAY to "More contrast, keeps the base's shadows and highlights",
    BM_SOFT_LIGHT to "Gentle contrast, like diffused light",
    BM_HARD_LIGHT to "Strong contrast, like a harsh spotlight",
    BM_ADD to "Adds brightness together: glows and light leaks",
    BM_DARKEN to "Keeps whichever pixel is darker",
    BM_LIGHTEN to "Keeps whichever pixel is lighter",
    BM_DIFFERENCE to "Subtracts colors: black is unchanged, white inverts",
    BM_COLOR_DODGE to "Brightens the base and burns out highlights",
    BM_COLOR_BURN to "Deepens the base with richer shadows",
)

private fun composeBlend(code: Int): BlendMode = when (code) {
    BM_MULTIPLY -> BlendMode.Multiply; BM_SCREEN -> BlendMode.Screen; BM_OVERLAY -> BlendMode.Overlay
    BM_SOFT_LIGHT -> BlendMode.Softlight; BM_HARD_LIGHT -> BlendMode.Hardlight; BM_ADD -> BlendMode.Plus
    BM_DARKEN -> BlendMode.Darken; BM_LIGHTEN -> BlendMode.Lighten; BM_DIFFERENCE -> BlendMode.Difference
    BM_COLOR_DODGE -> BlendMode.ColorDodge; BM_COLOR_BURN -> BlendMode.ColorBurn
    else -> BlendMode.SrcOver
}

/** Satu ubin mode. Terpilih = sudut membulat (morph) + lencana centang yang meletup, sama dengan ubin Filters. */
@Composable
private fun BlendTile(def: BlendDef, selected: Boolean, mod: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pr by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pr) 12.dp else if (selected) 30.dp else 18.dp, spring(.55f, 480f), label = "bt-r")
    val k by animateFloatAsState(if (selected) 1f else 0f, spring(.5f, 520f), label = "bt-k")
    val press by animateFloatAsState(if (pr) .92f else 1f, spring(.5f, 700f), label = "bt-p")
    val mode = remember(def.code) { composeBlend(def.code) }
    Column(mod.width(sdp(78f)).melar().clickable(src, null, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(sdp(70f)).graphicsLayer { val s = press * (1f + .05f * k.coerceAtLeast(0f)); scaleX = s; scaleY = s }
                .clip(RoundedCornerShape(r)).background(cs.surfaceContainerHigh),
        ) {
            // Offscreen: contoh hanya berinteraksi dengan isinya sendiri, bukan dengan latar sheet
            Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF2563EB), Color(0xFFFACC15), Color(0xFFEC4899))))
                drawCircle(
                    Brush.verticalGradient(listOf(Color.White, Color(0xFF8A8A8A), Color.Black)),
                    radius = size.minDimension * .34f, center = Offset(size.width / 2f, size.height / 2f), blendMode = mode,
                )
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).size(22.dp).graphicsLayer { val q = k.coerceAtLeast(0f); scaleX = q; scaleY = q }
                    .clip(CircleShape).background(cs.primary),
                Alignment.Center,
            ) { Ic(Icons.Rounded.Check, tint = cs.onPrimary, size = 16.dp) }
        }
        Text(
            def.name, Modifier.padding(top = 6.dp).fillMaxWidth(), fontSize = ssp(12f), fontWeight = FontWeight(if (selected) 800 else 600),
            color = if (selected) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}

/** Deretan semua mode. Ubin terpilih selalu digeser ke tengah. */
@Composable
private fun BlendStrip(selected: String, onPick: (String) -> Unit) {
    val sc = rememberScrollState()
    val first = remember { BooleanArray(1) { true } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dn = LocalDensity.current.density
        val vw = constraints.maxWidth.toFloat()
        val cellW = 78f * LocalSheetScale.current * dn; val gap = 6f * dn; val lead = 12f * dn
        val idx = BLEND_MODES.indexOfFirst { it.id == selected }.coerceAtLeast(0)
        RegisterRailSwipe(sc)   // teks petunjuk di bawah strip ikut menggeser strip
        LaunchedEffect(idx, vw) {
            val t = (lead + idx * (cellW + gap) + cellW / 2f - vw / 2f).roundToInt().coerceAtLeast(0)
            if (first[0]) { first[0] = false; sc.scrollTo(t) } else sc.animateScrollTo(t, spring(1f, 320f))
        }
        Row(Modifier.horizontalScroll(sc).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BLEND_MODES.forEach { d -> key(d.id) { BlendTile(d, d.id == selected, Modifier.tapWhileScrolling(sc) { onPick(d.id) }) { onPick(d.id) } } }
        }
    }
}

/** Buka sheet Blend untuk klip media / teks / shape / group. */
fun openBlend(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.isAudioOnly) return
    if (ed.playing) ed.pause()
    if (ed.tc < c.start || ed.tc > c.start + c.dur) ed.seekC(c.start + min(.5, c.dur / 2))
    if (!c.isGroup) ed.sel = ClipSel(id)
    ed.railOpen = false
    // tinggi: atas 8 + header 52 + ubin 92 + petunjuk 54 + bawah 18 (sama dengan sheet Filters)
    ed.openPanel(PanelSpec(.34f, onClose = { ed.lockId = null; ed.commit() }, fromDock = true, dp = SHEET_TOOL_DP, flat = true, morph = true) { BlendPanel(ed, id) })
    if (!c.isGroup) ed.lockId = id
}

@Composable
fun BlendPanel(ed: EditorState, id: String) {
    val cs = MaterialTheme.colorScheme
    val c = ed.clipOf(id)
    if (c == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    val def = blendDef(c.bm)
    Column(Modifier.fillMaxSize()) {
        SheetHeader(ed, "Blend") { StatusLine(def.name, def.code != BM_NORMAL, false) }
        Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = 0.dp), Alignment.Center) {
            MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    BlendStrip(def.id) { pid -> if (pid != def.id) efxEdit(ed, id) { setBlend(it, pid) } }
                    Box(Modifier.fillMaxWidth().height(sdp(54f)).railSwipeZone().padding(horizontal = 18.dp), Alignment.Center) {
                        Text(
                            BLEND_HINT[def.code].orEmpty() + if (c.isGroup && def.code != BM_NORMAL) "\nThe whole group is combined first, then blended" else "",
                            color = cs.onSurfaceVariant, fontSize = ssp(13f), fontWeight = FontWeight(650), textAlign = TextAlign.Center, maxLines = 2,
                        )
                    }
                }
            }
        }
    }
}
