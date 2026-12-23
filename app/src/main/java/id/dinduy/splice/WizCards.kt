package id.dinduy.splice

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp

/** Satu kartu wizard: [key] = sheet anak yang dibuka, [items] = isinya. */
internal class HubCard(val key: String, val title: String, val items: List<RailItem>, val swatch: Brush? = null)

/** Sheet induk berisi kartu, sama persis dengan wizard Transform / Time (tinggi dan animasi ikut sheet). */
@Composable
internal fun ColumnScope.CardHub(cards: List<HubCard>, columns: Boolean = false, onOpen: (HubCard, Int) -> Unit) {
    MorphPart(LocalSheetMorph.current, "rail", true, Modifier.pageBody().weight(1f).fillMaxWidth().padding(bottom = SHEET_BOTTOM_DP.dp + navBottom())) {
        WizardHub(cards.mapIndexed { i, c -> WizGroup(i, c.title, c.items, c.swatch) }, columns) { g -> onOpen(cards[g.index], g.index) }
    }
}

/** Kartu "Type": hanya untuk ikon + nama jenis yang sedang dipakai. */
internal fun typeCard(name: String, few: Boolean, swatch: Brush? = null) = HubCard("type", if (few) "Type" else "Type: $name", listOf(RailItem("kind", name, Sym.Category)), swatch)
