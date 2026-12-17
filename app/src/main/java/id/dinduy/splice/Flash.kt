package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* =====================================================================================
 * Flash.kt — umpan balik untuk aksi yang hasilnya tidak terlihat sendiri (Copy, Paste, ...).
 *
 * SATU kapsul padat (ikon dalam cakram + satu label pendek): naik dari bawah dengan pegas yang sedikit membal, cakram ikon menyusul
 * dengan putaran kecil + membal sendiri, bertahan sebentar, lalu mengecil dan lenyap. Tanpa cincin / lapisan tambahan. Tidak menangkap
 * sentuhan. Getaran dipanggil oleh aksinya, bukan di sini. Aturan proyek: tanpa gradient / blur / bayangan / emoji.
 * ===================================================================================== */
object Flash {
    var icon by mutableStateOf<ImageVector?>(null)
    var text by mutableStateOf("")
    var seq by mutableIntStateOf(0)
    fun show(icon: ImageVector, text: String) { this.icon = icon; this.text = text; seq++ }
}

@Composable
fun FlashOverlay(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val pop = remember { Animatable(0f) }     // kapsul: 0 = tersembunyi, 1 = penuh (pegas melewati 1 = membal)
    val badge = remember { Animatable(0f) }   // cakram ikon, menyusul sedikit di belakang kapsul
    var live by remember { mutableStateOf(false) }
    LaunchedEffect(Flash.seq) {
        if (Flash.seq == 0) return@LaunchedEffect
        live = true
        pop.snapTo(0f); badge.snapTo(0f)
        launch { delay(70); badge.animateTo(1f, spring(.36f, 520f)) }
        pop.animateTo(1f, spring(.58f, 460f))
        delay(760)
        pop.animateTo(0f, tween(180))
        live = false
    }
    if (!live) return
    Box(modifier.fillMaxSize().padding(bottom = 120.dp), Alignment.Center) {
        Row(
            Modifier.graphicsLayer { val p = pop.value; alpha = p.coerceIn(0f, 1f); val k = .72f + .28f * p; scaleX = k; scaleY = k; translationY = (1f - p) * 22.dp.toPx() }
                .clip(RoundedCornerShape(32.dp)).background(cs.inverseSurface).padding(start = 10.dp, end = 22.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).graphicsLayer { val b = badge.value; scaleX = b; scaleY = b; rotationZ = (1f - b) * -40f }.clip(CircleShape).background(cs.primary), Alignment.Center) {
                Flash.icon?.let { Ic(it, tint = cs.onPrimary, size = 24.dp) }
            }
            Spacer(Modifier.width(12.dp))
            Text(Flash.text, color = cs.inverseOnSurface, fontSize = 16.sp, fontWeight = FontWeight(700), maxLines = 1)
        }
    }
}
