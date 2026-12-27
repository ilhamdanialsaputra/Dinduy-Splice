package id.dinduy.splice

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* =====================================================================================
 * TextPresets.kt — gaya teks sekali ketuk (warna, gradient, outline, shadow, font, animasi).
 * Hasilnya klip teks biasa: semua parameternya tetap bisa diubah di Style / Animate.
 * ===================================================================================== */

class TextPreset(val id: String, val name: String, val sample: String, val color: Int, val font: String = "sans", val weight: Double = 800.0,
                 val bg: Boolean = false, val ext: TextExt = TextExt())

private fun argb(v: Long) = v.toInt()
private fun solid(color: Long) = Fill("f0", color = argb(color))
private fun grad(a: Long, b: Long, ang: Double = 90.0) = Fill("f0", kind = "linear", stops = listOf(GStop("g0", 0.0, argb(a)), GStop("g1", 1.0, argb(b))), ang = ang)
private fun out(color: Long, w: Double) = StrokeSpec("s0", Fill("s0f", color = argb(color)), w = w)
private fun shadow(color: Long = 0xFF000000, dx: Double = 6.0, dy: Double = 6.0, blur: Double = 8.0, op: Double = .6) = ShadowSpec("d0", argb(color), dx, dy, blur, op)
private fun anim(style: String, unit: String = "char", loop: String = "none", stagger: Double = .05, dur: Double = .6) =
    TextAnim(unit = unit, style = style, loop = loop, stagger = stagger, dur = if (style == "type") .02 else dur)

val TEXT_PRESETS: List<TextPreset> = listOf(
    TextPreset("clean", "Clean", "Text", -1, ext = TextExt(shadow = shadow(dy = 4.0, dx = 0.0, blur = 14.0, op = .5))),
    TextPreset("caption", "Caption", "Caption", -1, weight = 700.0, bg = true),
    TextPreset("outline", "Bold outline", "BOLD", -1, weight = 900.0, ext = TextExt(stroke = out(0xFF000000, 10.0))),
    TextPreset("comic", "Comic pop", "WOW!", argb(0xFFFFE135), "casual", 900.0, ext = TextExt(stroke = out(0xFF111111, 12.0), shadow = shadow(dx = 10.0, dy = 10.0, blur = 0.0, op = 1.0), anim = anim("pop"))),
    TextPreset("neonpink", "Neon pink", "Neon", argb(0xFFFFE6F7), "cursive", 700.0, ext = TextExt(stroke = out(0xFFFF2BB5, 3.0), shadow = shadow(0xFFFF2BB5, 0.0, 0.0, 34.0, 1.0), anim = anim("fade", loop = "flicker"))),
    TextPreset("neonblue", "Neon blue", "NEON", argb(0xFFE8FBFF), weight = 500.0, ext = TextExt(ls = 8.0, stroke = out(0xFF00D5FF, 3.0), shadow = shadow(0xFF00D5FF, 0.0, 0.0, 34.0, 1.0))),
    TextPreset("gold", "Gold", "GOLD", argb(0xFFFFD45E), "serif", 900.0, ext = TextExt(fill = grad(0xFFFFF3B0, 0xFFC78A12), stroke = out(0xFF5A3A00, 4.0), shadow = shadow(dx = 0.0, dy = 8.0))),
    TextPreset("chrome", "Chrome", "CHROME", -1, weight = 900.0, ext = TextExt(fill = grad(0xFFF8FCFF, 0xFF6C7A92), stroke = out(0xFF1C2333, 5.0))),
    TextPreset("sunset", "Sunset", "Sunset", argb(0xFFFF7A45), weight = 900.0, ext = TextExt(fill = grad(0xFFFFD452, 0xFFFF3D77), shadow = shadow(dx = 0.0, dy = 6.0, op = .45), anim = anim("rise", "word", stagger = .12))),
    TextPreset("ocean", "Ocean", "Ocean", argb(0xFF39C6FF), weight = 900.0, ext = TextExt(fill = grad(0xFF7CF7FF, 0xFF2456FF), stroke = out(0xFFFFFFFF, 6.0), anim = anim("fade", loop = "wave"))),
    TextPreset("candy", "Candy", "Candy", argb(0xFFFF6FB5), "casual", 900.0, ext = TextExt(fill = grad(0xFFFF9AD5, 0xFF9B6BFF, 0.0), stroke = out(0xFFFFFFFF, 10.0), shadow = shadow(dx = 0.0, dy = 8.0, blur = 2.0, op = .35), anim = anim("elastic", loop = "bounce"))),
    TextPreset("retro3d", "Retro 3D", "RETRO", argb(0xFFFFF1C9), "condensed", 900.0, ext = TextExt(stroke = out(0xFFE4572E, 5.0), shadow = shadow(0xFF17455C, 14.0, 14.0, 0.0, 1.0), anim = anim("drop"))),
    TextPreset("glitch", "Glitch", "GLITCH", -1, "mono", 800.0, ext = TextExt(shadow = shadow(0xFFFF2BD6, 7.0, 0.0, 0.0, .9), anim = anim("glitch", loop = "glitch"))),
    TextPreset("terminal", "Typewriter", "typing...", argb(0xFF5CFF7A), "mono", 700.0, bg = true, ext = TextExt(anim = anim("type", stagger = .07))),
    TextPreset("cinema", "Cinema title", "CINEMA", argb(0xFFF4EFE6), "serif", 500.0, ext = TextExt(ls = 18.0, shadow = shadow(dx = 0.0, dy = 4.0, blur = 18.0), anim = anim("blur", stagger = .08, dur = 1.0))),
    TextPreset("handwrite", "Handwritten", "Hello", -1, "cursive", 700.0, ext = TextExt(shadow = shadow(dx = 3.0, dy = 3.0, blur = 6.0), anim = anim("fade", stagger = .12))),
    TextPreset("news", "Breaking", "BREAKING", -1, "condensed", 900.0, ext = TextExt(stroke = out(0xFFD60F1F, 14.0), anim = anim("slide", "word"))),
    TextPreset("sub", "Karaoke pop", "sing along", argb(0xFFFFFFFF), weight = 900.0, ext = TextExt(stroke = out(0xFF111111, 9.0), anim = anim("pop", "word", stagger = .28, dur = .35))),
    TextPreset("rainbow", "Rainbow", "Rainbow", -1, "casual", 900.0, ext = TextExt(stroke = out(0xFF111111, 8.0), anim = anim("pop", loop = "rainbow"))),
    TextPreset("scatter", "Scatter in", "SCATTER", -1, weight = 900.0, ext = TextExt(anim = anim("scatter", dur = .9, stagger = .03))),
    TextPreset("spin", "Spin in", "SPIN", argb(0xFFFFCC00), weight = 900.0, ext = TextExt(stroke = out(0xFF111111, 8.0), anim = anim("spin"))),
    TextPreset("horror", "Horror", "HORROR", argb(0xFFC1121F), "serif", 900.0, ext = TextExt(shadow = shadow(0xFF000000, 0.0, 10.0, 14.0, 1.0), anim = anim("fade", loop = "shake"))),
    TextPreset("soft", "Soft pastel", "lovely", argb(0xFFFFC2D6), "smallcaps", 700.0, ext = TextExt(shadow = shadow(0xFF7A3B55, 0.0, 5.0, 10.0, .55), anim = anim("rise", loop = "float"))),
    TextPreset("sticker", "Sticker label", "LABEL", argb(0xFF111111), weight = 900.0, ext = TextExt(stroke = out(0xFFFFFFFF, 18.0), shadow = shadow(dx = 0.0, dy = 8.0, blur = 10.0, op = .4), anim = anim("swing", "word"))),
)

fun presetSpec(p: TextPreset, text: String, size: Double = 120.0) =
    TextSpec(text, size = size, weight = p.weight, color = p.color, font = p.font, bg = p.bg, ext = p.ext)

/** Pratinjau preset dengan perender teks yang sama dengan export. */
private fun presetBitmap(p: TextPreset): Bitmap {
    val side = 240; val canvas = 600
    val size = (if (p.sample.length > 6) 100.0 else 160.0) * (if (p.ext.ls > 6) .7 else 1.0)
    val clip = cText(p.sample, 0.0, 5.0).copy(tx = presetSpec(p, p.sample, size).copy(ext = p.ext.copy(anim = null)))
    val proj = Project("tp", "tp", CanvasSpec(canvas, canvas, "1:1", 1, 1, 0), tracks = listOf(Track("t", listOf(clip))), ts = 0L)
    val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val cv = android.graphics.Canvas(b); cv.scale(side.toFloat() / canvas, side.toFloat() / canvas)
    Painter().draw(cv, proj, 1.0, NoFrames)
    return b
}

private val presetCache = HashMap<String, ImageBitmap>()

@Composable
internal fun TextPresetThumb(p: TextPreset, modifier: Modifier) {
    val img by produceState(presetCache[p.id], p.id) {
        if (value == null) value = withContext(Dispatchers.Default) { runCatching { presetBitmap(p).asImageBitmap() }.getOrNull() }?.also { presetCache[p.id] = it }
    }
    Box(modifier) { img?.let { Image(it, null, Modifier.matchParentSize()) } }
}

/** Kisi preset teks. */
@Composable
internal fun TextPresetGrid(ed: EditorState, selected: String?, onPick: (TextPreset) -> Unit) {
    ThumbGrid(TEXT_PRESETS.size, { TEXT_PRESETS[it].id }) { i ->
        val p = TEXT_PRESETS[i]
        ThumbTile(p.name, p.id == selected, { ed.hap.tick(); onPick(p) }) { TextPresetThumb(p, Modifier.fillMaxSize()) }
    }
}

/** Sheet preset untuk klip teks yang sudah ada: isi teks dan ukurannya dipertahankan. */
fun openTextPresets(ed: EditorState, id: String) {
    val c = ed.clipOf(id) ?: return
    if (c.tx == null) return
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { TextPresetPanel(ed, id) })
}

@Composable
private fun TextPresetPanel(ed: EditorState, id: String) {
    val c = ed.clipOf(id)
    if (c?.tx == null) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    var picked by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, c.type, "Text presets", Sym.Style)
        RailPage {
            TextPresetGrid(ed, picked) { p ->
                if (efxAllowed(ed, id)) {
                    ed.modify(id) { x -> x.tx?.let { t -> pruneStyle(x.copy(tx = presetSpec(p, t.text, t.size))) } ?: x }
                    ed.commit(); picked = p.id
                }
            }
        }
    }
}
