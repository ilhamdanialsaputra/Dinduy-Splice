package id.dinduy.splice

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/* Motion: port springCurve(z) CSS -> spring Compose. w = ln(250)/z per durasi; stiffness = (w/d)^2 */
class Motion(val mode: String) {
    private val k = if (mode == "reduced") .5f else 1f
    val d1 = (260 * k).toInt(); val d2 = (360 * k).toInt(); val d3 = (480 * k).toInt()
    private val zb = when (mode) { "expressive" -> .5f; "standard" -> .82f; else -> .98f }
    private val zs = when (mode) { "expressive" -> .68f; "standard" -> .9f; else -> .98f }
    fun dur(n: Int) = when (n) { 1 -> d1; 2 -> d2; else -> d3 }
    private fun stiff(z: Float, ms: Int): Float { val w = 5.52f / z / (ms / 1000f); return w * w }
    fun <T> bounce(n: Int = 1): FiniteAnimationSpec<T> = spring(zb, stiff(zb, dur(n)))
    fun <T> spatial(n: Int = 2): FiniteAnimationSpec<T> = spring(zs, stiff(zs, dur(n)))
    fun <T> eff(n: Int = 1): FiniteAnimationSpec<T> = spring(.98f, stiff(.98f, dur(n)))
    val reduced get() = mode == "reduced"
}

class Haptics(private val view: View?) {
    var enabled = true
    private fun go(c: Int) { if (enabled) view?.performHapticFeedback(c) }
    fun tick() = go(HapticFeedbackConstants.CLOCK_TICK)
    fun click() = go(HapticFeedbackConstants.CONTEXT_CLICK)
    fun heavy() = go(HapticFeedbackConstants.LONG_PRESS)
    fun confirm() = go(HapticFeedbackConstants.CONFIRM)
}

val LocalMotion = staticCompositionLocalOf { Motion("expressive") }

/**
 * Faktor pembesaran isi sheet morph (inspektur, panel group/objek, crop). 1 = ukuran dasar.
 * Naik saat ruang di bawah kanvas longgar (mis. rasio 16:9): sheet jadi lebih tinggi DAN tiap tombol / kotak / teks di dalamnya ikut membesar,
 * bukan sekadar dipertinggi. Di luar sheet morph nilainya 1, jadi komponen bersama tidak berubah.
 */
val LocalSheetScale = staticCompositionLocalOf { 1f }
/** kotak / tombol: ikut penuh */
@Composable fun sdp(v: Float): androidx.compose.ui.unit.Dp = (v * LocalSheetScale.current).dp
/** ikon / glyph: membesar lebih pelan dari kotaknya */
@Composable fun sicon(v: Float): androidx.compose.ui.unit.Dp = (v * (1f + (LocalSheetScale.current - 1f) * .55f)).dp
/** teks: membesar paling pelan */
@Composable fun ssp(v: Float): androidx.compose.ui.unit.TextUnit = (v * (1f + (LocalSheetScale.current - 1f) * .4f)).sp
val LocalHaptics = staticCompositionLocalOf { Haptics(null) }
val LocalSettings = compositionLocalOf { Settings() }

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun appFont(ctx: Context): FontFamily {
    val id = ctx.resources.getIdentifier("google_sans_flex", "font", ctx.packageName).takeIf { it != 0 }
        ?: ctx.resources.getIdentifier("outfit", "font", ctx.packageName).takeIf { it != 0 } ?: return FontFamily.Default
    return FontFamily(listOf(300, 400, 500, 600, 650, 700, 750, 800, 850).map { w ->
        Font(id, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    })
}

private fun Typography.withFont(f: FontFamily) = Typography(
    displayLarge.copy(fontFamily = f), displayMedium.copy(fontFamily = f), displaySmall.copy(fontFamily = f),
    headlineLarge.copy(fontFamily = f), headlineMedium.copy(fontFamily = f), headlineSmall.copy(fontFamily = f),
    titleLarge.copy(fontFamily = f), titleMedium.copy(fontFamily = f), titleSmall.copy(fontFamily = f),
    bodyLarge.copy(fontFamily = f), bodyMedium.copy(fontFamily = f), bodySmall.copy(fontFamily = f),
    labelLarge.copy(fontFamily = f), labelMedium.copy(fontFamily = f), labelSmall.copy(fontFamily = f),
)

/** Material You murni: skema warna dari wallpaper. Tidak ada ColorScheme buatan. */
@Composable
fun DinduyTheme(s: Settings, content: @Composable () -> Unit) {
    val ctx = LocalContext.current; val view = LocalView.current
    val dark = when (s.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val cs = remember(dark, ctx) { if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) }
    val font = remember { appFont(ctx) }
    val typo = remember(font) { Typography().withFont(font) }
    val motion = remember { Motion("expressive") }
    val hap = remember(view) { Haptics(view) }.also { it.enabled = s.haptics }
    // ambang geser lebih kecil untuk SEMUA gestur di app (horizontalScroll capsule clip, preset curva, swatch, penggaris, dll.): geser terasa langsung, bukan "telat"
    val baseVc = LocalViewConfiguration.current
    val fastVc = remember(baseVc) { object : ViewConfiguration by baseVc { override val touchSlop: Float get() = baseVc.touchSlop * .6f } }
    CompositionLocalProvider(LocalViewConfiguration provides fastVc, LocalMotion provides motion, LocalHaptics provides hap, LocalSettings provides s) {
        MaterialTheme(colorScheme = cs, typography = typo) { CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides cs.onSurface) { content() } }
    }
}

/* Toast (posisi/animasi dari CSS .toast) */
object Toasts {
    var msg by mutableStateOf<String?>(null); var seq by mutableIntStateOf(0)
    fun show(s: String) { msg = s; seq++ }
}

@Composable
fun ToastOverlay(modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(false) }
    val m = LocalMotion.current
    LaunchedEffect(Toasts.seq) { if (Toasts.seq > 0) { on = true; delay(1900); on = false } }
    Box(modifier.fillMaxSize().padding(bottom = 112.dp), Alignment.BottomCenter) {
        AnimatedVisibility(on, enter = slideInVertically(m.bounce()) { it * 3 } + scaleIn(m.bounce(), .8f) + fadeIn(tween(80)),
            exit = slideOutVertically(m.bounce()) { it * 3 } + scaleOut(m.bounce(), .8f) + fadeOut(tween(120))) {
            Text(Toasts.msg ?: "", Modifier.background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(20.dp)).padding(horizontal = 22.dp, vertical = 13.dp),
                color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 14.sp, fontWeight = FontWeight(650))
        }
    }
}
