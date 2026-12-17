package id.dinduy.splice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* =====================================================================================
 * Flash.kt — umpan balik BESAR untuk aksi yang hasilnya tidak terlihat sendiri (Copy, Paste, ...).
 *
 * Toast kecil di atas layar terlalu mudah terlewat; aksi salin / tempel butuh konfirmasi yang jelas. Flash = cakram ikon besar
 * (88 dp) membal di tengah layar + cincin yang melebar + label pendek, lalu memudar sendiri (~0,9 dtk). Tidak menangkap sentuhan,
 * jadi tidak pernah menghalangi kerja berikutnya. Getaran (Haptics) dipanggil oleh aksinya, bukan di sini.
 * Aturan proyek: tanpa gradient / blur / bayangan / emoji.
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
    val pop = remember { Animatable(0f) }    // 0 = tersembunyi, 1 = penuh (pegas sedikit melewati 1 = membal)
    val ring = remember { Animatable(0f) }   // 0..1: cincin melebar lalu hilang
    var live by remember { mutableStateOf(false) }
    LaunchedEffect(Flash.seq) {
        if (Flash.seq == 0) return@LaunchedEffect
        live = true
        pop.snapTo(0f); ring.snapTo(0f)
        launch { ring.animateTo(1f, tween(520)) }
        pop.animateTo(1f, spring(.5f, 520f))
        delay(560)
        pop.animateTo(0f, tween(220))
        live = false
    }
    if (!live) return
    Box(modifier.fillMaxSize().padding(bottom = 96.dp), Alignment.Center) {
        Column(Modifier.graphicsLayer { val p = pop.value; alpha = p.coerceIn(0f, 1f); val k = .55f + .45f * p; scaleX = k; scaleY = k }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(88.dp), Alignment.Center) {
                Box(Modifier.matchParentSize().graphicsLayer { val r = ring.value; val k = 1f + .6f * r; scaleX = k; scaleY = k; alpha = (1f - r) * .6f }.border(3.dp, cs.primary, CircleShape))
                Box(Modifier.matchParentSize().clip(CircleShape).background(cs.primaryContainer), Alignment.Center) {
                    Flash.icon?.let { Ic(it, tint = cs.onPrimaryContainer, size = 42.dp) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                Flash.text, Modifier.background(cs.surfaceContainerHighest, RoundedCornerShape(22.dp)).padding(horizontal = 18.dp, vertical = 9.dp),
                color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(750), textAlign = TextAlign.Center, maxLines = 2,
            )
        }
    }
}
