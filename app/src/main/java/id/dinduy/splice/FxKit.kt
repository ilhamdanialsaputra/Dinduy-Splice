package id.dinduy.splice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* =====================================================================================
 * FxKit.kt — komponen kecil bersama untuk sheet efek, transisi, motion, stiker, dan preset teks
 * (bergaya sama dengan sheet wizard yang sudah ada).
 * ===================================================================================== */

/** Deretan chip pilihan yang bisa digulir, muat di capsule rel. */
@Composable
internal fun ChipStrip(items: List<Pair<String, String>>, sel: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((k, name) in items) Chip(name, { onPick(k) }, on = k == sel, height = 36.dp)
    }
}

/** Deretan bulatan warna. */
@Composable
internal fun SwatchStrip(colors: List<Int>, sel: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (c in colors) Box(Modifier.size(32.dp).melar().clip(CircleShape).background(Color(c))
            .border(if (c == sel) 3.dp else 1.dp, if (c == sel) cs.primary else cs.outlineVariant, CircleShape).clickable { onPick(c) })
    }
}

val FX_SWATCHES: List<Int> = listOf(
    0xFFFFFFFF, 0xFF111111, 0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF32ADE6, 0xFF007AFF, 0xFF5856D6, 0xFFAF52DE, 0xFFFF2D92,
).map { it.toInt() }

/** Badan halaman rel: tumbuh dari dock bersama sheet, sama seperti sheet alat lain. */
@Composable
internal fun ColumnScope.RailPage(content: @Composable () -> Unit) {
    Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom()), Alignment.Center) {
        MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().fillMaxSize()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { content() }
        }
    }
}

/** PropRail dengan tombol terpilih yang diingat per halaman. */
@Composable
internal fun RailOf(ed: EditorState, memo: String, items: List<RailItem>, splits: List<Int> = emptyList()) {
    if (items.isEmpty()) return
    var selKey by remember(memo) { mutableStateOf(ed.inspSel[memo] ?: items.first().key) }
    val idx = items.indexOfFirst { it.key == selKey }.coerceAtLeast(0)
    PropRail(items, idx, 0, ed.railOpen, { ed.railOpen = it }, splits) { selKey = items[it].key; ed.inspSel[memo] = selKey }
}

/** Slider untuk nilai yang bukan keyframe (disimpan langsung di klip). */
internal fun dataSlider(ed: EditorState, key: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                        min: Double, max: Double, step: Double, def: Double, get: () -> Double, set: (Double) -> Unit, fmt: (Double) -> String): RailItem =
    RailItem(key, label, icon, kotlin.math.abs(get() - def) > 1e-6, RailSlider({ get() }, min, max, step, def, { set(it) }, { ed.commit() }, { fmt(get()) }))

/** Kisi 3 kolom yang hanya menyusun ubin yang terlihat (pustaka bisa ratusan). */
@Composable
internal fun ThumbGrid(count: Int, key: (Int) -> String, columns: Int = 3, tile: @Composable (Int) -> Unit) {
    val idx = remember(count) { (0 until count).toList() }
    LazyVerticalGrid(
        GridCells.Fixed(columns), Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { items(idx, key = { key(it) }) { tile(it) } }
}

@Composable
internal fun ThumbTile(name: String, selected: Boolean, onClick: () -> Unit, thumb: @Composable BoxScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (selected) 34.dp else 18.dp)
    Column(Modifier.fillMaxWidth().melar().clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(cs.surfaceContainerHigh)
            .border(if (selected) 3.dp else 0.dp, if (selected) cs.primary else Color.Transparent, shape), content = thumb)
        Text(name, Modifier.fillMaxWidth().padding(top = 4.dp), color = if (selected) cs.onSurface else cs.onSurfaceVariant, fontSize = 11.sp,
            fontWeight = FontWeight(if (selected) 800 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
