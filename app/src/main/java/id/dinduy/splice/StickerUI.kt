package id.dinduy.splice

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/* =====================================================================================
 * StickerUI.kt — dock "Sticker": wizard Emoji / Badges / Animated / Shapes / Text / Your own.
 * Warna dipilih dulu (berlaku untuk stiker yang ditambahkan), lalu ketuk = masuk di playhead.
 * ===================================================================================== */

private object StickerPrefs {
    var color by mutableIntStateOf(0xFFFF3B30.toInt())
    var accent by mutableIntStateOf(0xFFFFFFFF.toInt())
}

fun openStickers(ed: EditorState) {
    if (ed.playing) ed.pause()
    ed.railOpen = false
    ed.openPanel(PanelSpec(.46f, onClose = { ed.commit() }, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true) { StickerPanel(ed) })
}

private fun child(ed: EditorState, content: @Composable () -> Unit) =
    ed.openChild(PanelSpec(.46f, fromDock = true, dp = SHEET_EFFECTS_DP, flat = true, morph = true, doneBack = true, content = content))

/** Klip stiker baru di baris paling atas pada playhead, lalu sheet ditutup supaya bisa langsung digeser. */
private fun place(ed: EditorState, a: Asset, scale: Double) {
    ed.closePanel()
    ed.addClip(cMedia(a, r3(ed.tc)).copy(name = a.name, base = Base(s = scale)), "overlay")
}

private fun add(ed: EditorState, d: StickerDef, scale: Double) {
    ed.app.scope.launch {
        try { place(ed, makeSticker(ed.app.ctx, d, StickerPrefs.color, StickerPrefs.accent), scale) }
        catch (e: Throwable) { Diag.warn("stiker gagal", e); Toasts.show("Could not create that sticker") }
    }
}

@Composable
private fun Header(ed: EditorState, title: String) = SheetHeader(ed, title) { StatusLine("Tap to add at the playhead", false, false) }

@Composable
private fun StickerPanel(ed: EditorState) {
    fun info(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector) = listOf(RailItem("v", name, icon))
    val cards = listOf(
        HubCard("emoji", "Emoji", info("${EMOJI_GROUPS.size} groups", Sym.Mood)),
        HubCard("badge", "Badges", info("Labels + your text", Sym.Pill)),
        HubCard("anim", "Animated", info("${STICKER_ANIMATED.size} moving", Sym.Animation)),
        HubCard("shape", "Shapes", info("${STICKER_SHAPES.size} shapes", Sym.Category)),
        HubCard("text", "Text styles", info("${TEXT_PRESETS.size} presets", Sym.Title)),
        HubCard("own", "Your own", info("PNG, GIF, Lottie", Sym.UploadFile)),
    )
    Column(Modifier.fillMaxSize()) {
        Header(ed, "Stickers")
        CardHub(cards) { card, _ ->
            child(ed) {
                when (card.key) {
                    "emoji" -> EmojiPage(ed)
                    "badge" -> BadgePage(ed)
                    "anim" -> DrawnPage(ed, "Animated", STICKER_ANIMATED)
                    "shape" -> DrawnPage(ed, "Shapes", STICKER_SHAPES)
                    "text" -> TextPage(ed)
                    else -> OwnPage(ed)
                }
            }
        }
    }
}

/** Contoh stiker digambar langsung dengan fungsi gambarnya (beranimasi bila stikernya bergerak). */
@Composable
private fun StickerDemo(d: StickerDef, t: () -> Float) {
    val color = StickerPrefs.color; val accent = StickerPrefs.accent
    Canvas(Modifier.fillMaxSize().padding(6.dp)) {
        val tt = if (d.anim) t() else 1f
        val w = size.width; val h = w * d.h / d.w
        drawIntoCanvas { cv ->
            val n = cv.nativeCanvas
            n.save(); n.translate(0f, (size.height - h) / 2f); n.scale(w / 100f, w / 100f); d.draw(n, tt, color, accent); n.restore()
        }
    }
}

@Composable
private fun ColorRows(second: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SwatchStrip(FX_SWATCHES, StickerPrefs.color, { StickerPrefs.color = it }, Modifier.fillMaxWidth())
        if (second) SwatchStrip(FX_SWATCHES, StickerPrefs.accent, { StickerPrefs.accent = it }, Modifier.fillMaxWidth())
    }
}

@Composable
private fun PageColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize(), content = content)
}

@Composable
private fun DrawnPage(ed: EditorState, title: String, list: List<StickerDef>) {
    val t by rememberInfiniteTransition(label = "st").animateFloat(0f, 1f, infiniteRepeatable(tween(1333, easing = LinearEasing)), label = "st-t")
    PageColumn {
        Header(ed, title)
        RailPage {
            Column(Modifier.fillMaxSize()) {
                ColorRows(true)
                Box(Modifier.weight(1f)) {
                    ThumbGrid(list.size, { list[it].id }, columns = 4) { i ->
                        val d = list[i]
                        ThumbTile(d.name, false, { ed.hap.tick(); add(ed, d, .4) }) { StickerDemo(d) { t } }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmojiPage(ed: EditorState) {
    var group by remember { mutableStateOf(EMOJI_GROUPS.first().first) }
    val list = remember(group) { EMOJI_GROUPS.first { it.first == group }.second.split(' ').filter { it.isNotBlank() }.distinct() }
    PageColumn {
        Header(ed, "Emoji")
        RailPage {
            Column(Modifier.fillMaxSize()) {
                ChipStrip(EMOJI_GROUPS.map { it.first to it.first }, group, { group = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                Box(Modifier.weight(1f)) {
                    key(group) {
                        ThumbGrid(list.size, { list[it] }, columns = 5) { i ->
                            val e = list[i]
                            val cs = MaterialTheme.colorScheme
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).melar().clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHigh)
                                .clickable { ed.hap.tick(); add(ed, emojiSticker(e), .3) }, Alignment.Center) { Text(e, fontSize = 30.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BadgePage(ed: EditorState) {
    var style by remember { mutableStateOf(BADGE_STYLES.first()) }
    var custom by remember { mutableStateOf("") }
    val cs = MaterialTheme.colorScheme
    PageColumn {
        Header(ed, "Badges")
        RailPage {
            Column(Modifier.fillMaxSize()) {
                ColorRows(true)
                ChipStrip(BADGE_STYLES.map { it to it }, style, { style = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(22.dp)).background(cs.surfaceContainerHighest).padding(horizontal = 16.dp), Alignment.CenterStart) {
                        if (custom.isEmpty()) Text("Type your own label", color = cs.onSurfaceVariant, fontSize = 14.sp)
                        BasicTextField(custom, { custom = it.take(28) }, Modifier.fillMaxWidth(), singleLine = true,
                            textStyle = TextStyle(color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight(700)), cursorBrush = SolidColor(cs.primary))
                    }
                    Chip("Add", { if (custom.isNotBlank()) add(ed, badgeSticker(custom.trim(), style), .6) else Toasts.show("Type a label first") }, on = custom.isNotBlank(), height = 44.dp)
                }
                Box(Modifier.weight(1f)) {
                    val list = remember(style) { BADGE_WORDS.map { badgeSticker(it, style) } }
                    ThumbGrid(list.size, { list[it].id }) { i ->
                        val d = list[i]
                        ThumbTile(d.name, false, { ed.hap.tick(); add(ed, d, .55) }) { StickerDemo(d) { 1f } }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPage(ed: EditorState) {
    PageColumn {
        Header(ed, "Text styles")
        RailPage {
            TextPresetGrid(ed, null) { p ->
                ed.closePanel()
                ed.addClip(cText(p.sample, ed.tc, 3.0).copy(tx = presetSpec(p, p.sample)), "overlay")
            }
        }
    }
}

@Composable
private fun OwnPage(ed: EditorState) {
    var busy by remember { mutableStateOf(false) }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ed.app.scope.launch {
                try {
                    val a = importUri(ed.app.ctx, uri)
                    if (a.kind != "image") Toasts.show("Pick a PNG, WebP or JPG image") else place(ed, a, .4)
                } catch (e: Throwable) { Toasts.show("Could not read that file") } finally { busy = false }
            }
        }
    }
    val animated = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            ed.app.scope.launch {
                try { place(ed, importAnimatedSticker(ed.app.ctx, uri), .45) }
                catch (e: Throwable) { Diag.warn("impor stiker gagal", e); Toasts.show(e.message ?: "Could not read that animation") }
                finally { busy = false }
            }
        }
    }
    PageColumn {
        Header(ed, "Your own")
        RailPage {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Chip("Image sticker (PNG / WebP)", { if (!busy) image.launch(arrayOf("image/*")) }, Modifier.fillMaxWidth(), icon = Sym.Image, height = 56.dp)
                Chip("Animated (GIF / Lottie)", { if (!busy) animated.launch(arrayOf("image/gif", "application/json", "application/zip", "application/octet-stream")) }, Modifier.fillMaxWidth(), icon = Sym.Animation, height = 56.dp)
                Text(if (busy) "Preparing sticker…" else "Lottie (.json / .lottie) from LottieFiles works too",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
    }
}
