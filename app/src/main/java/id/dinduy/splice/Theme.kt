package id.dinduy.splice

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
import androidx.core.view.WindowCompat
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
    fun snap() = go(HapticFeedbackConstants.LONG_PRESS)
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

/** Font UI, untuk TextStyle buatan sendiri (tidak otomatis ikut Typography). Teks di kanvas / hasil video tidak memakai ini. */
var UiFont: FontFamily = FontFamily.Default
    private set

/** AMOLED: latar hitam murni, panel tetap berjenjang dengan sedikit rona wallpaper. */
private fun ColorScheme.amoled() = copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
    surfaceContainerLow = lerp(Color.Black, surfaceContainerLow, .45f),
    surfaceContainer = lerp(Color.Black, surfaceContainer, .6f),
    surfaceContainerHigh = lerp(Color.Black, surfaceContainerHigh, .72f),
    surfaceContainerHighest = lerp(Color.Black, surfaceContainerHighest, .82f),
    surfaceBright = lerp(Color.Black, surfaceBright, .82f),
)

/** Dark biasa (bukan AMOLED): latar abu gelap, tiap panel satu tingkat lebih terang dari skema wallpaper. */
private fun ColorScheme.dim() = copy(
    background = surfaceContainer, surface = surfaceContainer, surfaceDim = surfaceContainer,
    surfaceContainerLowest = surfaceContainerLow,
    surfaceContainerLow = lerp(surfaceContainer, surfaceContainerHigh, .5f),
    surfaceContainer = surfaceContainerHigh,
    surfaceContainerHigh = surfaceContainerHighest,
    surfaceContainerHighest = surfaceBright,
    surfaceBright = lerp(surfaceBright, onSurface, .08f),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun appFont(): FontFamily {
    return FontFamily(listOf(300, 400, 500, 600, 650, 700, 750, 800, 850).map { w ->
        Font(R.font.google_sans_flex, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w), FontVariation.Setting("ROND", 100f)))
    })
}

private fun Typography.withFont(f: FontFamily) = Typography(
    displayLarge.copy(fontFamily = f), displayMedium.copy(fontFamily = f), displaySmall.copy(fontFamily = f),
    headlineLarge.copy(fontFamily = f), headlineMedium.copy(fontFamily = f), headlineSmall.copy(fontFamily = f),
    titleLarge.copy(fontFamily = f), titleMedium.copy(fontFamily = f), titleSmall.copy(fontFamily = f),
    bodyLarge.copy(fontFamily = f), bodyMedium.copy(fontFamily = f), bodySmall.copy(fontFamily = f),
    labelLarge.copy(fontFamily = f), labelMedium.copy(fontFamily = f), labelSmall.copy(fontFamily = f),
)

/** Material You: skema warna dari wallpaper. Tema: system (gelap = AMOLED), light, dim (dark abu), amoled. */
@Composable
fun DinduyTheme(s: Settings, content: @Composable () -> Unit) {
    val ctx = LocalContext.current; val view = LocalView.current
    val dark = when (s.theme) { "light" -> false; "dim", "amoled" -> true; else -> isSystemInDarkTheme() }
    val soft = s.theme == "dim"
    val cs = remember(dark, soft, ctx) { if (!dark) dynamicLightColorScheme(ctx) else dynamicDarkColorScheme(ctx).let { if (soft) it.dim() else it.amoled() } }
    // ikon status / navigation bar mengikuti tema APLIKASI (enableEdgeToEdge hanya melihat tema sistem)
    SideEffect {
        findComponentActivity(view.context)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    val font = remember { appFont().also { UiFont = it } }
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

/* Toast: pil kecil di bawah bar atas, jauh dari timeline & dock. Hanya untuk hal yang tidak terlihat sendiri di layar. */
object Toasts {
    var msg by mutableStateOf<String?>(null); var seq by mutableIntStateOf(0)
    fun show(s: String) { msg = s; seq++ }
}

@Composable
fun ToastOverlay(modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    // lama tampil mengikuti panjang pesan supaya pesan error sempat terbaca
    LaunchedEffect(Toasts.seq) { if (Toasts.seq > 0) { on = true; delay((900L + (Toasts.msg?.length ?: 0) * 40L).coerceIn(1400L, 3600L)); on = false } }
    Box(modifier.fillMaxSize().padding(top = statusTop() + 58.dp, start = 32.dp, end = 32.dp), Alignment.TopCenter) {
        AnimatedVisibility(on, enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 }, exit = fadeOut(tween(260))) {
            Text(Toasts.msg ?: "", Modifier.background(cs.surfaceContainerHighest.copy(alpha = .94f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 7.dp),
                color = cs.onSurfaceVariant, fontSize = 12.sp, fontWeight = FontWeight(600), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
