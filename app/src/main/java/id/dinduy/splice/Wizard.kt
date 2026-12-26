package id.dinduy.splice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/* =====================================================================================
 * Wizard.kt — pola WIZARD untuk sheet beralat banyak (Transform, Text, Audio, Time, Adjust, Objek).
 *
 * Sebelumnya: satu rel panjang berisi belasan alat (awam bingung mau mulai dari mana).
 * Sekarang:   sheet INDUK = beberapa kartu bertema ("Position & size", "Rotate & skew", ...), tiap kartu menjelaskan isinya.
 *             Ketuk kartu = SHEET ANAK berisi rel khusus tema itu. Sheet anak hanya punya SATU tombol "Kembali" (otomatis tersimpan)
 *             dan boleh beranak lagi (mis. halaman Motion curve, editor titik) tanpa mengubah aturan itu.
 * Pembagian grup memakai titik pemisah ([grouped]) yang sudah ada, jadi isi alat tidak berubah, hanya cara menemukannya.
 * ===================================================================================== */

/** Satu tema = satu sheet anak. [index] = urutan grup di rel aslinya. */
internal class WizGroup(val index: Int, val title: String, val items: List<RailItem>, val swatch: androidx.compose.ui.graphics.Brush? = null) {
    val hint: String get() = items.joinToString(" · ") { it.label }
    val icon: ImageVector get() = items.first().icon
}

/** Sheet inspektur yang dipecah jadi wizard (bila punya >= 2 grup alat). */
internal val WIZ_SECTIONS = setOf("xform", "text", "audio", "time")

/** Judul tema, dicari lewat kunci alat PERTAMA di grup (grup kosong dilewati [grouped], jadi indeks tidak bisa dipakai). Tak ada = label alat pertama. */
private val WIZ_TITLES = mapOf(
    "x" to "Transform", "r" to "Angle", "o" to "Opacity", "ax" to "Anchor point", "pivx" to "Pivot point",
    "ts" to "Size", "align" to "Layout", "curve" to "Curve", "font" to "Font",
    "v" to "Volume", "pitch" to "Pitch", "fin" to "Fade", "mute" to "Mute",
    "speed" to "Speed", "time" to "Duration", "reverse" to "Playback", "ramp" to "Speed curve", "unfreeze" to "Frozen frame",
    "layer" to "Layer", "name" to "Name",
)

internal fun wizGroups(items: List<RailItem>, cuts: List<Int>, titles: List<String>? = null): List<WizGroup> {
    if (items.isEmpty()) return emptyList()
    val bounds = listOf(0) + cuts.filter { it in 1 until items.size }.distinct().sorted() + items.size
    return (0 until bounds.size - 1).map { i ->
        val sub = items.subList(bounds[i], bounds[i + 1])
        WizGroup(i, titles?.getOrNull(i) ?: WIZ_TITLES[sub.first().key] ?: sub.first().label, sub)
    }
}

/**
 * Halaman induk wizard: kartu tema. 2-3 tema = kolom memanjang sejajar (seperti sheet Shape); 4+ = kisi 2 kolom. Titik di kartu = ada nilai yang sudah diubah.
 * Mengisi seluruh area yang diberikan pemanggil (tinggi sama dengan rel biasa, jadi sheet tidak melompat).
 */
@Composable
internal fun WizardHub(groups: List<WizGroup>, columns: Boolean = false, onOpen: (WizGroup) -> Unit) {
    // columns: tombol sejajar, hanya ikon + judul (tanpa subjudul)
    if ((columns || groups.size >= 2) && groups.size <= 3) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groups.forEachIndexed { i, g -> WizCard(g, i, false, Modifier.weight(1f).fillMaxHeight(), onOpen) }
        }
        return
    }
    val wide = groups.size <= 3
    if (wide) Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.forEachIndexed { i, g -> WizCard(g, i, true, Modifier.weight(1f).fillMaxWidth(), onOpen) }
    } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.chunked(2).forEachIndexed { r, pair ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEachIndexed { k, g -> WizCard(g, r * 2 + k, false, Modifier.weight(1f).fillMaxHeight(), onOpen) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WizCard(g: WizGroup, i: Int, wide: Boolean, modifier: Modifier, onOpen: (WizGroup) -> Unit) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val changed = g.items.any { railModified(it) }
    // Kartu yang diketuk TIDAK diubah jadi bingkai rel (warna kartu dan latar sheet tidak nyambung, jadinya terbaca seperti fade):
    // ikon dan judulnya TERBANG ke ikon alat pertama di rel dan ke judul header sheet anak; latar kartu melepas isinya lalu surut. Kartu lain diserap.
    val role = LocalPage.current; val key = "wi${g.index}"
    val skipPop = remember { role != null && role.ch.p() < .999f }
    val outer = (if (skipPop) modifier else modifier.popIn(i)).pageUnpaired(key, i).melar()
    val iconTint = if (changed) cs.onPrimaryContainer else cs.onSurface
    // Kisi 2 kolom (4+ tema): sengaja polos, hanya ikon + judul di tengah (tanpa keterangan / panah) supaya tidak ramai
    if (!wide) {
        Column(
            outer.pageCardBg(key, cs.surfaceContainerHigh, 22.dp).clip(RoundedCornerShape(22.dp)).clickable { hap.tick(); onOpen(g) },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.size(38.dp), Alignment.Center) {
                // tombol Type: lingkaran berisi warna / gradient asli
                if (g.swatch != null) PagePart(key) { Box(Modifier.size(38.dp).clip(CircleShape).background(g.swatch)) } else {
                Box(Modifier.matchParentSize().pageContent().clip(CircleShape).background(if (changed) cs.primaryContainer else Color.Transparent))
                PagePart(key) { Ic(g.icon, tint = iconTint, size = 24.dp) }
                }
            }
            PagePart("wt${g.index}", Modifier.padding(top = 2.dp, start = 8.dp, end = 8.dp)) {
                Text(g.title, color = cs.onSurface, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight(700), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        return
    }
    Row(
        outer.pageCardBg(key, cs.surfaceContainerHigh, 22.dp).clip(RoundedCornerShape(22.dp))
            .clickable { hap.tick(); onOpen(g) }.padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), Alignment.Center) {
            Box(Modifier.matchParentSize().pageContent().clip(CircleShape).background(if (changed) cs.primaryContainer else cs.surfaceContainerHighest))
            PagePart(key) { Ic(g.icon, tint = iconTint, size = 22.dp) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            PagePart("wt${g.index}") { Text(g.title, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (g.items.first().key !in setOf("ts", "align", "curve")) Text(g.hint, Modifier.pageContent(), color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (changed) Box(Modifier.pageContent().size(8.dp).clip(CircleShape).background(cs.primary))
        Ic(Sym.ChevronRight, Modifier.pageContent(), tint = cs.onSurfaceVariant, size = 22.dp)
    }
}
