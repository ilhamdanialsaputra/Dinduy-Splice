package app.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    projects: List<Project>,
    shared: @Composable (String) -> Modifier,
    onOpen: (Project) -> Unit,
    onNew: () -> Unit,
    onDelete: (Project) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var armed by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(cs.surface).systemBarsPadding()) {
        Text("Proyek", style = MaterialTheme.typography.displaySmall, color = cs.onSurface,
            modifier = Modifier.padding(start = 24.dp, top = 28.dp, bottom = 8.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { armed = null } }
        ) {
            item(key = "new") { NewTile(shared("new"), onNew) }
            if (projects.isEmpty()) item(key = "empty", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                LottieSlot("lottie/empty.json", Modifier.fillMaxWidth().height(200.dp))
            }
            items(projects, key = { it.id }) { p ->
                ProjectCard(p, projects.indexOf(p), armed == p.id, shared(p.id),
                    onClick = { if (armed == p.id) { armed = null; onDelete(p) } else if (armed != null) armed = null else onOpen(p) },
                    onLong = { armed = p.id })
            }
        }
    }
}

@Composable
private fun NewTile(mod: Modifier, onNew: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val rot by animateFloatAsState(if (pressed) 90f else 0f, androidx.compose.animation.core.spring(0.4f, 300f), label = "rot")
    val r by animateDpAsState(if (pressed) 72.dp else 36.dp, androidx.compose.animation.core.spring(0.5f, 400f), label = "r")
    Box(
        mod.aspectRatio(0.8f).clip(RoundedCornerShape(r)).background(cs.primaryContainer)
            .bounceClick(onClick = onNew),
        contentAlignment = Alignment.Center
    ) {
        val c = cs.onPrimaryContainer
        Canvas(Modifier.size(44.dp).graphicsLayer { rotationZ = rot }) {
            val w = 6.dp.toPx()
            drawLine(c, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, StrokeCap.Round)
            drawLine(c, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), w, StrokeCap.Round)
        }
    }
}

@Composable
private fun ProjectCard(p: Project, index: Int, armed: Boolean, mod: Modifier, onClick: () -> Unit, onLong: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val pairs = listOf(cs.secondaryContainer to cs.onSecondaryContainer, cs.tertiaryContainer to cs.onTertiaryContainer,
        cs.surfaceContainerHigh to cs.onSurface, cs.primaryContainer to cs.onPrimaryContainer)
    val (bgIdle, fgIdle) = pairs[(index + 1) % pairs.size]
    val bg by animateColorAsState(if (armed) cs.errorContainer else bgIdle, androidx.compose.animation.core.spring(1f, 400f), label = "bg")
    val fg = if (armed) cs.onErrorContainer else fgIdle
    val idle = if (index % 2 == 0) 28.dp else 44.dp
    val r by animateDpAsState(if (armed) 80.dp else idle, androidx.compose.animation.core.spring(0.5f, 380f), label = "r")
    Box(
        mod.aspectRatio(0.8f).clip(RoundedCornerShape(r)).background(bg).bounceClick(onLong = onLong, onClick = onClick)
    ) {
        if (armed) {
            Text("Hapus?", color = fg, style = MaterialTheme.typography.titleLarge, modifier = Modifier.align(Alignment.Center))
        } else {
            val dur = p.dur.coerceAtLeast(1)
            Canvas(Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                val lane = 10.dp.toPx(); val cr = CornerRadius(lane / 2)
                p.clips.forEach {
                    drawRoundRect(fg.copy(alpha = 0.35f),
                        Offset(size.width * it.start / dur, (it.track % 4) * (lane + 3.dp.toPx())),
                        Size((size.width * it.dur / dur).coerceAtLeast(lane), lane), cr)
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                Text(p.name, color = fg, style = MaterialTheme.typography.titleMedium)
                Text("${p.clips.size} klip · ${fmt(p.dur)}", color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
