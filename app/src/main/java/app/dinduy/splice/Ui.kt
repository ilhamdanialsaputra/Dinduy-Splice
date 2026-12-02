package app.dinduy.splice

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DinduyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}

/** Semua gerak pakai spring bouncy. */
fun <T> bounce() = spring<T>(dampingRatio = 0.55f, stiffness = 420f)
fun <T> soft() = spring<T>(dampingRatio = 0.75f, stiffness = 380f)

/** Tekan = mengecil mantul, lepas = membal balik. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bounceClick(onLong: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) 0.93f else 1f, spring(0.4f, 450f), label = "press")
    this.graphicsLayer { scaleX = sc; scaleY = sc }
        .combinedClickable(interactionSource = src, indication = null, onLongClick = onLong, onClick = onClick)
}

/** Tombol pil: sudut berubah (morph) saat ditekan, warna beranimasi saat dipilih. */
@Composable
fun Pill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    danger: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val r by animateDpAsState(if (pressed) 10.dp else 22.dp, spring(0.5f, 500f), label = "r")
    val bg by animateColorAsState(
        when { selected -> cs.primary; danger -> cs.errorContainer; else -> cs.surfaceContainerHighest },
        spring(1f, 500f), label = "bg"
    )
    val fg by animateColorAsState(
        when { selected -> cs.onPrimary; danger -> cs.onErrorContainer; else -> cs.onSurface },
        spring(1f, 500f), label = "fg"
    )
    val sc by animateFloatAsState(if (pressed) 0.92f else 1f, spring(0.4f, 450f), label = "s")
    CompositionLocalProvider(LocalContentColor provides fg) {
        Row(
            modifier.graphicsLayer { scaleX = sc; scaleY = sc }
                .clip(RoundedCornerShape(r)).background(bg)
                .combinedClickable(interactionSource = src, indication = null, onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content
        )
    }
}

fun fmt(ms: Long): String {
    val t = ms.coerceAtLeast(0); val s = t / 1000
    return "%d:%02d.%d".format(s / 60, s % 60, (t % 1000) / 100)
}

/** Animasi Lottie opsional: kalau file asset-nya ada, diputar. Kalau tidak ada, tidak menampilkan apa-apa. */
@Composable
fun LottieSlot(asset: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val exists = remember(asset) { runCatching { ctx.assets.open(asset).close(); true }.getOrDefault(false) }
    if (exists) {
        val comp by com.airbnb.lottie.compose.rememberLottieComposition(com.airbnb.lottie.compose.LottieCompositionSpec.Asset(asset))
        com.airbnb.lottie.compose.LottieAnimation(comp, modifier, iterations = com.airbnb.lottie.compose.LottieConstants.IterateForever)
    }
}
