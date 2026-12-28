package id.dinduy.splice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Sheet yang isinya cuma SATU slider: angka besar di tengah diapit - / +, lalu trek tebal. Ukurannya mengikuti ruang. */
@Composable
internal fun HeroSlider(label: String, sl: RailSlider, modifier: Modifier = Modifier, onCurve: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current
    val v = sl.value(); val def = sl.def
    val changed = def != null && abs(v - def) > 1e-6
    fun nudge(dir: Int) {
        val s = if (sl.step > 0) sl.step else (sl.max - sl.min) / 100
        val n = (Math.round((sl.value() + dir * s) * 1e6) / 1e6).coerceIn(sl.min, sl.max)
        if (n != sl.value()) { hap.tick(); sl.onChange(n); sl.onEnd() }
    }
    BoxWithConstraints(modifier) {
        val tier = if (maxHeight >= 188.dp) 2 else if (maxHeight >= 136.dp) 1 else 0
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            if (tier > 0) Text(label, color = cs.onSurfaceVariant, fontSize = 14.sp, fontWeight = FontWeight(750), maxLines = 1)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val btn = if (tier == 2) 48.dp else 36.dp
                IBtn(Sym.Remove, { nudge(-1) }, tonal = true, enabled = v > sl.min + 1e-9, size = btn)
                Box(Modifier.weight(1f), Alignment.Center) {
                    Text(
                        sl.text(),
                        Modifier.clip(CircleShape).clickable(enabled = changed) { hap.click(); sl.onChange(def!!); sl.onEnd() }.padding(horizontal = 12.dp),
                        color = if (changed) cs.primary else cs.onSurface, maxLines = 1,
                        style = TextStyle(fontFamily = UiFont, fontSize = if (tier == 2) 60.sp else if (tier == 1) 42.sp else 28.sp,
                            fontWeight = FontWeight(850), fontFeatureSettings = "tnum"),
                    )
                }
                if (onCurve != null) IBtn(Sym.ShowChart, onCurve, tonal = true, size = 36.dp)
                IBtn(Sym.Add, { nudge(1) }, tonal = true, enabled = v < sl.max - 1e-9, size = btn)
            }
            FxSlider(sl, Modifier.fillMaxWidth().height(if (tier == 2) 80.dp else if (tier == 1) 62.dp else 46.dp),
                if (tier == 2) 56.dp else if (tier == 1) 44.dp else 34.dp)
        }
    }
}
