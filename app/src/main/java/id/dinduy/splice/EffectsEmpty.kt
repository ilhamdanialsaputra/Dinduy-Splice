package id.dinduy.splice

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/* =====================================================================================
 * EffectsEmpty.kt — tampilan sheet Effects saat klip belum punya efek.
 * Sebuah kartu pratinjau di atas tumpukan lapisan (efek = lapisan di atas klip) dan tiga chip efek di bawahnya.
 * Bergiliran: chip aktif melebar jadi pil, lapisan terangkat, efeknya menyapu kartu dari kiri, ditahan, lalu kembali.
 * ===================================================================================== */

private const val STEP = 2.8f                                   // detik per efek
private val EMPHASIZED = CubicBezierEasing(.2f, 0f, 0f, 1f)     // easing "emphasized" Material 3
private val CHIP_NAMES = listOf("Color", "Blur", "Pixel")

@Composable
internal fun EffectsHero(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val art = rememberSamples()
    val soft = remember(art) { blurredCopy(art.bmpA, 96, 4).asImageBitmap() }
    val blocks = remember(art) { android.graphics.Bitmap.createScaledBitmap(art.bmpA, 22, 22, true).asImageBitmap() }
    val clock = rememberClock()
    val still = LocalMotion.current.reduced
    val active by remember(still) { derivedStateOf { if (still) 0 else (floor(clock() / STEP).toInt() % 3) } }
    val path = remember { Path() }

    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val chips = maxHeight >= 150.dp
        val used = 24.dp + if (chips) 56.dp else 0.dp           // lapisan + baris chip
        val cardH = minOf(maxHeight - used - 8.dp, maxWidth * .44f, 176.dp)
        if (cardH < 40.dp) return@BoxWithConstraints
        val cardW = cardH * 1.4f
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(cardW, cardH + 24.dp)) {
                // jam dibaca di fase gambar: tanpa recompose tiap frame
                val local = if (still) STEP * .25f else clock() % STEP
                val wipe = if (still) .5f else EMPHASIZED.transform(((local - .25f) / .9f).coerceIn(0f, 1f))
                val fade = if (still) 0f else EMPHASIZED.transform(((local - 2.3f) / .45f).coerceIn(0f, 1f))
                val lift = if (still) 0f else sin(((local - .1f) / .8f).coerceIn(0f, 1f) * PI.toFloat())
                val u = 8.dp.toPx()
                val top = 3 * u
                val h = size.height - top
                fun layer(inset: Float, y: Float, color: Color) =
                    drawRoundRect(color, Offset(size.width * inset, y), Size(size.width * (1f - 2 * inset), 7 * u), CornerRadius(3 * u))
                layer(.16f, u - u * lift, cs.secondaryContainer)
                layer(.08f, 2 * u - .5f * u * lift, cs.primaryContainer)
                path.reset()
                path.addRoundRect(RoundRect(0f, top, size.width, size.height, CornerRadius(28.dp.toPx())))
                clipPath(path) {
                    artLayer(art.a, top, h)
                    val a = 1f - fade
                    if (wipe > 0f && a > 0f) clipRect(0f, top, size.width * wipe, size.height) {
                        when (active) {
                            0 -> artLayer(art.a, top, h, a, ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                                0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))))
                            1 -> artLayer(soft, top, h, a)
                            else -> artLayer(blocks, top, h, a, quality = FilterQuality.None)
                        }
                    }
                }
                // garis pembatas sebelum / sesudah dengan gagang bulat
                if (wipe > .001f && wipe < .999f) {
                    val x = size.width * wipe
                    drawLine(Color.White, Offset(x, top), Offset(x, size.height), 3.dp.toPx())
                    drawCircle(Color.White, 9.dp.toPx(), Offset(x, top + h / 2))
                    drawCircle(cs.primary, 4.dp.toPx(), Offset(x, top + h / 2))
                }
            }
            if (chips) Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val icons = listOf(Sym.Palette, Sym.BlurOn, Sym.AutoAwesome)
                icons.forEachIndexed { i, icon ->
                    val on = i == active
                    val w by animateDpAsState(if (on) 104.dp else 40.dp, spring(.7f, 380f), label = "fxe-w")
                    val bg by animateColorAsState(if (on) cs.primary else cs.surfaceContainerHighest, tween(200), label = "fxe-bg")
                    val fg by animateColorAsState(if (on) cs.onPrimary else cs.onSurfaceVariant, tween(200), label = "fxe-fg")
                    Row(
                        Modifier.size(w.coerceAtLeast(40.dp), 40.dp).clip(CircleShape).background(bg),
                        Arrangement.Center, Alignment.CenterVertically,
                    ) {
                        Ic(icon, tint = fg, size = 20.dp)
                        if (on) Text(CHIP_NAMES[i], Modifier.padding(start = 6.dp), color = fg, fontSize = 13.sp, fontWeight = FontWeight(700), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** Gambar contoh (persegi) dipotong tengah mengisi kartu. */
private fun DrawScope.artLayer(img: ImageBitmap, top: Float, h: Float, alpha: Float = 1f, filter: ColorFilter? = null, quality: FilterQuality = FilterQuality.Medium) {
    val sh = (img.width * h / size.width).roundToInt().coerceIn(1, img.height)
    drawImage(
        img, IntOffset(0, (img.height - sh) / 2), IntSize(img.width, sh), IntOffset(0, top.roundToInt()),
        IntSize(size.width.roundToInt(), h.roundToInt()), alpha = alpha, colorFilter = filter, filterQuality = quality,
    )
}
