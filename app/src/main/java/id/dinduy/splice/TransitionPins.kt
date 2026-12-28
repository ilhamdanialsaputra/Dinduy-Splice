package id.dinduy.splice

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal const val TR_PINNED = "Pinned"

/** Transisi yang di-pin (tersimpan) + kategori tempat terakhir sebuah transisi dipilih. */
internal object TrPins {
    val list = mutableStateListOf<String>()
    private var prefs: SharedPreferences? = null
    fun load(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences("tr_pins", 0); prefs = p
        list.addAll(p.getString("list", "").orEmpty().split('\n').filter { it.isNotEmpty() })
    }
    fun toggle(type: String) {
        if (!list.remove(type)) list.add(0, type)
        prefs?.edit()?.putString("list", list.joinToString("\n"))?.apply()
    }
    fun remember(type: String, cat: String) { prefs?.edit()?.putString("cat:$type", cat)?.apply() }
    fun lastCat(type: String): String? = prefs?.getString("cat:$type", null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrPinSheet(type: String, pics: TrPics, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val pinned = remember(type) { type in TrPins.list }
    fun close() { scope.launch { state.hide(); onClose() } }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = state, containerColor = cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            TrCard(type, transName(type), false, pics, Modifier.width(184.dp)) {}
            Text(if (pinned) "Lepas pin transisi ini?" else "Pin transisi ini?", Modifier.padding(top = 18.dp),
                color = cs.onSurface, fontSize = 24.sp, fontWeight = FontWeight(800), textAlign = TextAlign.Center)
            Text(if (pinned) "Transisi akan hilang dari kategori Pinned." else "Transisi akan muncul di kategori Pinned, di samping Popular.",
                Modifier.padding(top = 6.dp), color = cs.onSurfaceVariant, fontSize = 14.sp, textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth().padding(top = 22.dp).height(56.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                @Composable fun RowScope.half(label: String, main: Boolean, shape: Shape, onClick: () -> Unit) = Box(
                    Modifier.weight(if (main) 1.4f else 1f).fillMaxHeight().clip(shape).background(if (main) cs.primary else cs.secondaryContainer)
                        .clickable(onClick = onClick),
                    Alignment.Center,
                ) { Text(label, color = if (main) cs.onPrimary else cs.onSecondaryContainer, fontSize = 16.sp, fontWeight = FontWeight(750)) }
                half("Batal", false, RoundedCornerShape(28.dp, 8.dp, 8.dp, 28.dp)) { close() }
                half(if (pinned) "Lepas pin" else "Pin transisi", true, RoundedCornerShape(8.dp, 28.dp, 28.dp, 8.dp)) { TrPins.toggle(type); close() }
            }
        }
    }
}
