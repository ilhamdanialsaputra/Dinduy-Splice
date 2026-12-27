package id.dinduy.splice

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.OpenableColumns
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.LottieDrawable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlin.math.*

/* =====================================================================================
 * Stickers.kt — stiker = klip gambar biasa (PNG di penyimpanan app), jadi transform, keyframe,
 * mask, efek, transisi, export, dan paket template bekerja tanpa jalur baru.
 * Stiker beranimasi = lembar sprite; info bingkainya ada di NAMA FILE:  xxx__spr_<kolom>_<baris>_<jumlah>_<fps>.png
 * ===================================================================================== */

private val SPRITE_RX = Regex("""__spr_(\d+)_(\d+)_(\d+)_(\d+)\.png$""")

/** [kolom, baris, jumlah bingkai, fps] bila [path] adalah lembar sprite stiker. */
fun spriteOf(path: String?): IntArray? {
    if (path == null || !path.contains("__spr_")) return null
    val m = SPRITE_RX.find(path) ?: return null
    val v = IntArray(4) { m.groupValues[it + 1].toIntOrNull() ?: 0 }
    return if (v.all { it in 1..240 } && v[2] <= v[0] * v[1]) v else null
}

fun spriteFrame(sp: IntArray, t: Double): Int = (floor(t.coerceAtLeast(0.0) * sp[3] + 1e-6).toLong() % sp[2]).toInt()

/** Matriks UV (kolom-mayor) untuk bingkai [f], dengan konvensi yang sama seperti GL_FLIP. */
fun spriteMatrix(sp: IntArray, f: Int, out: FloatArray) {
    out.fill(0f)
    out[0] = 1f / sp[0]; out[5] = -1f / sp[1]; out[10] = 1f; out[15] = 1f
    out[12] = (f % sp[0]).toFloat() / sp[0]; out[13] = (f / sp[0] + 1).toFloat() / sp[1]
}

/* ---------------- gambar bawaan ---------------- */

/** Menggambar di ruang lebar 100 (tinggi mengikuti rasio). t = 0..1 (bingkai animasi), c = warna utama, a = warna aksen. */
typealias StickerDraw = (Canvas, Float, Int, Int) -> Unit

class StickerDef(val id: String, val name: String, val cat: String, val draw: StickerDraw, val w: Int = 384, val h: Int = 384, val anim: Boolean = false)

private fun fillP(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
private fun lineP(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color; style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
}
private fun textP(color: Int, size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color; textSize = size; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
}
private fun Canvas.center(s: String, x: Float, y: Float, p: Paint) { val fm = p.fontMetrics; drawText(s, x, y - (fm.ascent + fm.descent) / 2f, p) }
/** bentuk dengan pinggiran putih ala stiker */
private fun Canvas.die(path: Path, c: Int, border: Int = Color.WHITE, width: Float = 8f) { drawPath(path, lineP(border, width)); drawPath(path, fillP(c)) }
private fun onColor(c: Int) = if ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 150) 0xFF111111.toInt() else Color.WHITE

private fun heartPath(cx: Float, cy: Float, r: Float) = Path().apply {
    moveTo(cx, cy + r * .9f)
    cubicTo(cx - r * 1.5f, cy - r * .1f, cx - r * .8f, cy - r * 1.15f, cx, cy - r * .42f)
    cubicTo(cx + r * .8f, cy - r * 1.15f, cx + r * 1.5f, cy - r * .1f, cx, cy + r * .9f); close()
}
private fun starPath(cx: Float, cy: Float, r: Float, inner: Float, n: Int, rot: Float = -90f) = Path().apply {
    for (i in 0 until n * 2) {
        val a = Math.toRadians((rot + i * 180f / n).toDouble()); val rr = if (i % 2 == 0) r else r * inner
        val x = cx + (cos(a) * rr).toFloat(); val y = cy + (sin(a) * rr).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
private fun sparklePath(cx: Float, cy: Float, r: Float) = Path().apply {
    moveTo(cx, cy - r); quadTo(cx + r * .12f, cy - r * .12f, cx + r, cy); quadTo(cx + r * .12f, cy + r * .12f, cx, cy + r)
    quadTo(cx - r * .12f, cy + r * .12f, cx - r, cy); quadTo(cx - r * .12f, cy - r * .12f, cx, cy - r); close()
}
private fun arrowPath() = Path().apply {
    moveTo(10f, 40f); lineTo(55f, 40f); lineTo(55f, 22f); lineTo(92f, 50f); lineTo(55f, 78f); lineTo(55f, 60f); lineTo(10f, 60f); close()
}
/** bagian awal path sepanjang pecahan [f] (untuk animasi "digambar") */
private fun partial(p: Path, f: Float): Path { val out = Path(); val pm = PathMeasure(p, false); pm.getSegment(0f, pm.length * f.coerceIn(0f, 1f), out, true); return out }
private fun drawT(t: Float) = (t * 1.6f).coerceAtMost(1f)
private fun scribbleCircle() = Path().apply {
    moveTo(62f, 14f); cubicTo(20f, 8f, 4f, 40f, 12f, 62f); cubicTo(24f, 92f, 80f, 94f, 90f, 60f); cubicTo(98f, 30f, 70f, 10f, 40f, 18f)
}
private fun scribbleLine() = Path().apply { moveTo(8f, 56f); cubicTo(35f, 46f, 62f, 46f, 92f, 50f); cubicTo(70f, 55f, 48f, 58f, 28f, 66f); cubicTo(48f, 62f, 66f, 62f, 80f, 66f) }
private fun curvedArrow() = Path().apply { moveTo(14f, 22f); cubicTo(62f, 12f, 82f, 40f, 72f, 76f); moveTo(56f, 64f); lineTo(72f, 80f); lineTo(86f, 62f) }

private fun emojiDraw(e: String): StickerDraw = { cv, _, _, _ -> cv.center(e, 50f, 50f, textP(Color.BLACK, 76f).apply { typeface = Typeface.DEFAULT }) }
private fun emojiAnim(e: String, f: (Canvas, Float) -> Unit): StickerDraw = { cv, t, _, _ -> f(cv, t); cv.center(e, 50f, 52f, textP(Color.BLACK, 66f).apply { typeface = Typeface.DEFAULT }) }

val EMOJI_GROUPS: List<Pair<String, String>> = listOf(
    "Faces" to "😀 😂 🤣 😊 😍 🥰 😘 😎 🤩 🥳 😏 😜 🤪 🤔 🤫 😴 🥺 😭 😡 🤬 😱 🤯 🥶 🥵 😳 🙄 😬 🤡 💀 👻 👽 🤖",
    "Hands" to "👍 👎 👏 🙌 🙏 🤝 ✌️ 🤞 🤟 🤘 👌 👈 👉 👆 👇 ✋ 👋 💪 🫶 🫵",
    "Love" to "❤️ 🧡 💛 💚 💙 💜 🖤 🤍 💔 ❣️ 💕 💖 💘 💝 💯 💋",
    "Party" to "🎉 🎊 🎈 🎁 🎂 🏆 🥇 👑 💎 ✨ ⭐ 🌟 💫 🔥 ⚡ 💥 💢 💦 💨 🚀",
    "Animals" to "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🐔 🐧 🦄 🐝 🦋",
    "Food" to "🍎 🍓 🍉 🍌 🍔 🍟 🍕 🌭 🍿 🍩 🍪 🍫 🍦 🍜 🍣 ☕ 🧋 🥤",
    "Nature" to "🌸 🌺 🌻 🌹 🌷 🍀 🍁 🌴 🌵 🌈 ☀️ 🌙 ⛅ 🌧️ ❄️ ⛄ 🌊 🌍",
    "Objects" to "📸 🎥 🎬 🎤 🎧 🎵 🎶 🎸 📱 💻 💡 🔔 📌 📍 ✅ ❌ ❓ ❗ ⚠️ 🔴 💬 💭 🕐 💰",
)

val BADGE_STYLES: List<String> = listOf("Pill", "Burst", "Ribbon", "Stamp", "Bubble", "Neon", "Brush", "Tag")
val BADGE_WORDS: List<String> = listOf("SUBSCRIBE", "LIKE", "FOLLOW", "NEW!", "SALE", "WOW", "OMG", "LOL", "BOOM", "POV", "BEFORE", "AFTER", "LIVE",
    "PART 1", "PART 2", "THE END", "WAIT FOR IT", "SWIPE UP", "BREAKING", "SPOILER", "HOT", "FREE", "VS", "TIPS", "VIRAL", "MOOD")

/** Label teks bergaya: dipakai daftar badge dan "teks sendiri". Ruang gambar 100 x 46. */
fun badgeDraw(word: String, style: String): StickerDraw = { cv, _, c, a ->
    val cx = 50f; val cy = 23f
    val tp = textP(onColor(c), 17f)
    val tw = tp.measureText(word); if (tw > 72f) tp.textSize = 17f * 72f / tw
    val r = RectF(8f, 9f, 92f, 37f)
    when (style) {
        "Burst" -> {
            cv.save(); cv.scale(2f, 1f, cx, cy); cv.die(starPath(cx, cy, 21f, .8f, 18), c, width = 3f); cv.restore(); cv.center(word, cx, cy, tp)
        }
        "Ribbon" -> {
            val tail = Path().apply { moveTo(2f, 13f); lineTo(20f, 13f); lineTo(20f, 41f); lineTo(2f, 41f); lineTo(8f, 27f); close(); moveTo(98f, 13f); lineTo(80f, 13f); lineTo(80f, 41f); lineTo(98f, 41f); lineTo(92f, 27f); close() }
            cv.drawPath(tail, fillP(a)); cv.drawRect(11f, 8f, 89f, 36f, fillP(c)); cv.center(word, cx, 22f, tp)
        }
        "Stamp" -> {
            val col = lineP(c, 2.6f)
            cv.save(); cv.rotate(-7f, cx, cy); cv.drawRoundRect(r, 4f, 4f, col); cv.drawRoundRect(RectF(11f, 12f, 89f, 34f), 2f, 2f, lineP(c, 1f))
            cv.center(word, cx, cy, tp.apply { color = c }); cv.restore()
        }
        "Bubble" -> {
            val p = Path().apply { addRoundRect(RectF(7f, 5f, 93f, 34f), 14f, 14f, Path.Direction.CW) }
            val tail = Path().apply { moveTo(24f, 32f); lineTo(19f, 43f); lineTo(38f, 33f); close() }
            p.op(tail, Path.Op.UNION); cv.die(p, c, a, 4f); cv.center(word, cx, 19.5f, tp)
        }
        "Neon" -> {
            cv.drawRoundRect(r, 8f, 8f, fillP(0xDD101018.toInt()))
            cv.drawRoundRect(r, 8f, 8f, lineP(c, 2f).apply { maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL); strokeWidth = 5f })
            cv.drawRoundRect(r, 8f, 8f, lineP(c, 1.6f))
            tp.color = c; tp.setShadowLayer(4f, 0f, 0f, c); cv.center(word, cx, cy, tp); tp.clearShadowLayer(); tp.color = Color.WHITE; tp.alpha = 190; cv.center(word, cx, cy, tp)
        }
        "Brush" -> {
            val p = Path().apply { moveTo(6f, 14f); cubicTo(30f, 4f, 66f, 10f, 96f, 7f); lineTo(90f, 17f); lineTo(95f, 26f); lineTo(90f, 36f); cubicTo(62f, 34f, 36f, 43f, 4f, 37f); lineTo(10f, 28f); lineTo(5f, 21f); close() }
            cv.drawPath(p, fillP(c)); cv.save(); cv.rotate(-2f, cx, cy); cv.center(word, cx, cy, tp); cv.restore()
        }
        "Tag" -> {
            val p = Path().apply { moveTo(5f, 23f); lineTo(19f, 8f); lineTo(94f, 8f); lineTo(94f, 38f); lineTo(19f, 38f); close() }
            cv.die(p, c, a, 3f); cv.drawCircle(18f, 23f, 3f, fillP(Color.WHITE)); cv.center(word, 56f, cy, tp)
        }
        else -> { cv.drawRoundRect(r, 14f, 14f, lineP(a, 4f)); cv.drawRoundRect(r, 14f, 14f, fillP(c)); cv.center(word, cx, cy, tp) }
    }
}

private fun shape(id: String, name: String, d: StickerDraw) = StickerDef("s_$id", name, "Shapes", d)
private fun anim(id: String, name: String, d: StickerDraw) = StickerDef("a_$id", name, "Animated", d, anim = true)

val STICKER_SHAPES: List<StickerDef> = listOf(
    shape("heart", "Heart") { cv, _, c, _ -> cv.die(heartPath(50f, 50f, 36f), c) },
    shape("star", "Star") { cv, _, c, _ -> cv.die(starPath(50f, 53f, 42f, .46f, 5), c) },
    shape("burst", "Burst") { cv, _, c, _ -> cv.die(starPath(50f, 50f, 44f, .72f, 14), c, width = 6f) },
    shape("sparkle", "Sparkles") { cv, _, c, a -> cv.die(sparklePath(42f, 56f, 36f), c, width = 5f); cv.die(sparklePath(76f, 26f, 20f), a, width = 4f) },
    shape("crown", "Crown") { cv, _, c, a ->
        val p = Path().apply { moveTo(12f, 74f); lineTo(10f, 30f); lineTo(32f, 50f); lineTo(50f, 20f); lineTo(68f, 50f); lineTo(90f, 30f); lineTo(88f, 74f); close() }
        cv.die(p, c); cv.drawRect(14f, 76f, 86f, 84f, fillP(a))
    },
    shape("bolt", "Lightning") { cv, _, c, _ -> cv.die(Path().apply { moveTo(58f, 6f); lineTo(22f, 56f); lineTo(46f, 56f); lineTo(38f, 94f); lineTo(80f, 40f); lineTo(54f, 40f); close() }, c) },
    shape("arrow", "Arrow") { cv, _, c, _ -> cv.die(arrowPath(), c) },
    shape("curve", "Curved arrow") { cv, _, c, _ -> cv.drawPath(curvedArrow(), lineP(Color.WHITE, 13f)); cv.drawPath(curvedArrow(), lineP(c, 7f)) },
    shape("circle", "Scribble circle") { cv, _, c, _ -> cv.drawPath(scribbleCircle(), lineP(c, 5f)) },
    shape("underline", "Scribble line") { cv, _, c, _ -> cv.drawPath(scribbleLine(), lineP(c, 5f)) },
    shape("marker", "Highlighter") { cv, _, c, _ -> cv.drawPath(Path().apply { moveTo(4f, 40f); lineTo(95f, 36f); lineTo(97f, 62f); lineTo(6f, 66f); close() }, fillP(c).apply { alpha = 130 }) },
    shape("check", "Check") { cv, _, c, _ -> cv.drawCircle(50f, 50f, 40f, lineP(Color.WHITE, 8f)); cv.drawCircle(50f, 50f, 40f, fillP(c)); cv.drawPath(Path().apply { moveTo(30f, 52f); lineTo(44f, 66f); lineTo(72f, 36f) }, lineP(onColor(c), 9f)) },
    shape("cross", "Cross") { cv, _, c, _ -> cv.drawCircle(50f, 50f, 40f, lineP(Color.WHITE, 8f)); cv.drawCircle(50f, 50f, 40f, fillP(c)); val p = lineP(onColor(c), 9f); cv.drawLine(35f, 35f, 65f, 65f, p); cv.drawLine(65f, 35f, 35f, 65f, p) },
    shape("question", "Question") { cv, _, c, _ -> cv.center("?", 50f, 50f, textP(Color.WHITE, 92f).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeJoin = Paint.Join.ROUND }); cv.center("?", 50f, 50f, textP(c, 92f)) },
    shape("exclaim", "Exclaim") { cv, _, c, _ -> cv.center("!!", 50f, 50f, textP(Color.WHITE, 90f).apply { style = Paint.Style.STROKE; strokeWidth = 9f; strokeJoin = Paint.Join.ROUND }); cv.center("!!", 50f, 50f, textP(c, 90f)) },
    shape("speech", "Speech bubble") { cv, _, c, _ ->
        val p = Path().apply { addOval(RectF(8f, 12f, 92f, 74f), Path.Direction.CW) }; p.op(Path().apply { moveTo(24f, 62f); lineTo(16f, 92f); lineTo(48f, 72f); close() }, Path.Op.UNION)
        cv.die(p, Color.WHITE, c, 7f)
    },
    shape("thought", "Thought") { cv, _, c, _ ->
        val p = Path().apply { addOval(RectF(20f, 14f, 80f, 68f), Path.Direction.CW) }
        for ((x, y, r) in listOf(Triple(28f, 34f, 18f), Triple(50f, 24f, 20f), Triple(72f, 36f, 19f), Triple(68f, 56f, 18f), Triple(44f, 60f, 20f), Triple(26f, 52f, 17f)))
            p.op(Path().apply { addCircle(x, y, r, Path.Direction.CW) }, Path.Op.UNION)
        cv.die(p, Color.WHITE, c, 6f); cv.drawCircle(24f, 82f, 7f, fillP(Color.WHITE)); cv.drawCircle(14f, 93f, 4f, fillP(Color.WHITE))
    },
    shape("target", "Target") { cv, _, c, _ -> val p = lineP(c, 5f); cv.drawCircle(50f, 50f, 34f, p); cv.drawCircle(50f, 50f, 16f, p); for ((x, y) in listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)) cv.drawLine(50f + x * 26f, 50f + y * 26f, 50f + x * 46f, 50f + y * 46f, p) },
    shape("focus", "Focus frame") { cv, _, c, _ ->
        val p = lineP(c, 6f)
        for ((x, y) in listOf(10f to 10f, 90f to 10f, 10f to 90f, 90f to 90f)) { val dx = if (x < 50f) 22f else -22f; val dy = if (y < 50f) 22f else -22f; cv.drawLine(x, y, x + dx, y, p); cv.drawLine(x, y, x, y + dy, p) }
    },
    shape("tape", "Tape") { cv, _, c, _ -> val p = Path().apply { moveTo(8f, 38f); for (i in 0..6) lineTo(if (i % 2 == 0) 8f else 14f, 38f + i * 4f); lineTo(92f, 62f); for (i in 0..6) lineTo(if (i % 2 == 0) 92f else 86f, 62f - i * 4f); close() }; cv.drawPath(p, fillP(c).apply { alpha = 190 }) },
    shape("polaroid", "Polaroid frame") { cv, _, _, _ -> val p = Path().apply { addRect(8f, 4f, 92f, 96f, Path.Direction.CW); addRect(14f, 10f, 86f, 78f, Path.Direction.CCW) }; cv.drawPath(p, fillP(0xFFF7F4EC.toInt())) },
)

val STICKER_ANIMATED: List<StickerDef> = listOf(
    anim("heartbeat", "Heart beat") { cv, t, c, _ -> val s = 1f + .18f * (exp(-((t - .15f) * 9f).pow(2)) + .7f * exp(-((t - .42f) * 9f).pow(2))); cv.die(heartPath(50f, 50f, 32f * s), c) },
    anim("starspin", "Spinning star") { cv, t, c, _ -> cv.die(starPath(50f, 50f, 40f, .46f, 5, -90f + t * 72f), c) },
    anim("arrow", "Bouncing arrow") { cv, t, c, _ -> cv.translate(sin(t * 2f * PI.toFloat()) * 6f, 0f); cv.scale(.86f, .86f, 50f, 50f); cv.die(arrowPath(), c) },
    anim("twinkle", "Twinkle") { cv, t, c, a ->
        fun s(ph: Float) = .35f + .65f * abs(sin((t + ph) * PI.toFloat()))
        cv.die(sparklePath(38f, 58f, 30f * s(0f)), c, width = 4f); cv.die(sparklePath(72f, 28f, 22f * s(.35f)), a, width = 3f); cv.die(sparklePath(74f, 74f, 14f * s(.66f)), c, width = 3f)
    },
    anim("burst", "Pulsing burst") { cv, t, c, a -> cv.die(starPath(50f, 50f, 40f + 5f * sin(t * 2f * PI.toFloat()), .72f, 14, t * 360f / 14f), c, a, 5f) },
    anim("check", "Check draw") { cv, t, c, _ ->
        cv.drawCircle(50f, 50f, 40f * (t * 4f).coerceAtMost(1f), fillP(c))
        cv.drawPath(partial(Path().apply { moveTo(30f, 52f); lineTo(44f, 66f); lineTo(72f, 36f) }, ((t - .2f) * 2.4f)), lineP(onColor(c), 9f))
    },
    anim("circle", "Circle draw") { cv, t, c, _ -> cv.drawPath(partial(scribbleCircle(), drawT(t)), lineP(c, 5f)) },
    anim("underline", "Line draw") { cv, t, c, _ -> cv.drawPath(partial(scribbleLine(), drawT(t)), lineP(c, 5f)) },
    anim("curve", "Arrow draw") { cv, t, c, _ ->
        cv.drawPath(partial(Path().apply { moveTo(14f, 22f); cubicTo(62f, 12f, 82f, 40f, 72f, 76f) }, drawT(t)), lineP(c, 7f))
        if (t > .62f) cv.drawPath(Path().apply { moveTo(56f, 64f); lineTo(72f, 80f); lineTo(86f, 62f) }, lineP(c, 7f))
    },
    anim("spinner", "Loading") { cv, t, c, _ -> for (i in 0 until 8) { val a = i * PI / 4; val p = fillP(c); p.alpha = (255 * (((i / 8f - t) % 1f + 1f) % 1f)).toInt().coerceIn(25, 255); cv.drawCircle(50f + (cos(a) * 30).toFloat(), 50f + (sin(a) * 30).toFloat(), 8f, p) } },
    anim("bars", "Sound bars") { cv, t, c, _ -> for (i in 0 until 6) { val h = 14f + 56f * abs(sin((t + i * .17f) * PI.toFloat() * (1 + i % 2))); cv.drawRoundRect(RectF(12f + i * 13.5f, 50f - h / 2, 20f + i * 13.5f, 50f + h / 2), 4f, 4f, fillP(c)) } },
    anim("rec", "REC blink") { cv, t, _, _ -> cv.drawRoundRect(RectF(8f, 34f, 92f, 66f), 16f, 16f, fillP(0xCC000000.toInt())); if (t < .6f) cv.drawCircle(28f, 50f, 9f, fillP(0xFFFF2D20.toInt())); cv.center("REC", 62f, 50f, textP(Color.WHITE, 21f)) },
    anim("live", "LIVE pulse") { cv, t, c, _ -> val ring = fillP(c); ring.alpha = ((1f - t) * 110).toInt(); cv.drawRoundRect(RectF(14f - t * 10f, 34f - t * 8f, 86f + t * 10f, 66f + t * 8f), 12f + t * 6f, 12f + t * 6f, ring); cv.drawRoundRect(RectF(14f, 34f, 86f, 66f), 9f, 9f, fillP(c)); cv.center("LIVE", 50f, 50f, textP(onColor(c), 23f)) },
    anim("typing", "Typing dots") { cv, t, c, _ -> cv.drawRoundRect(RectF(10f, 30f, 90f, 70f), 20f, 20f, fillP(Color.WHITE)); for (i in 0 until 3) { val y = max(0f, sin((t - i * .14f) * 2f * PI.toFloat())) * 9f; cv.drawCircle(32f + i * 18f, 52f - y, 6f, fillP(c)) } },
    anim("confetti", "Confetti pop") { cv, t, c, a ->
        val cols = intArrayOf(c, a, 0xFF2EC4FF.toInt(), 0xFFFFC928.toInt(), 0xFF35D07F.toInt())
        for (i in 0 until 46) {
            val an = i * 2.39996f; val sp = 20f + (i * 37 % 30); val e = 1f - (1f - t) * (1f - t)
            val x = 50f + cos(an) * sp * e; val y = 50f + sin(an) * sp * e + 22f * t * t
            val p = fillP(cols[i % cols.size]); p.alpha = (255 * (1f - ((t - .7f) / .3f).coerceAtLeast(0f))).toInt().coerceIn(0, 255)
            cv.save(); cv.rotate(t * 540f + i * 40f, x, y); cv.drawRect(x - 2f, y - 3.4f, x + 2f, y + 3.4f, p); cv.restore()
        }
    },
    anim("ripple", "Tap ripple") { cv, t, c, _ -> for (k in 0..2) { val f = (t + k / 3f) % 1f; val p = lineP(c, 4f); p.alpha = ((1f - f) * 255).toInt(); cv.drawCircle(50f, 50f, 8f + f * 38f, p) }; cv.drawCircle(50f, 50f, 8f, fillP(c)) },
    anim("like", "Like pop", emojiAnim("👍") { cv, t -> val s = 1f + .28f * sin((t * 2f).coerceAtMost(1f) * PI.toFloat()); cv.scale(s * .82f, s * .82f, 50f, 50f); cv.rotate(-14f * sin((t * 2f).coerceAtMost(1f) * PI.toFloat()), 50f, 50f) }),
    anim("bell", "Bell ring", emojiAnim("🔔") { cv, t -> cv.rotate(sin(t * 6f * PI.toFloat()) * 20f * (1f - t), 50f, 20f) }),
    anim("fire", "Fire flicker", emojiAnim("🔥") { cv, t -> cv.scale(1f - .05f * sin(t * 4f * PI.toFloat()), 1f + .1f * abs(sin(t * 3f * PI.toFloat())), 50f, 88f) }),
    anim("laugh", "Laugh", emojiAnim("😂") { cv, t -> cv.rotate(sin(t * 4f * PI.toFloat()) * 13f, 50f, 50f) }),
    anim("loveeyes", "Love eyes", emojiAnim("😍") { cv, t -> val s = 1f + .12f * sin(t * 4f * PI.toFloat()); cv.scale(s, s, 50f, 50f) }),
    anim("rocket", "Rocket", emojiAnim("🚀") { cv, t -> cv.translate(sin(t * 8f * PI.toFloat()) * 2f, sin(t * 2f * PI.toFloat()) * 7f) }),
    anim("party", "Party", emojiAnim("🎉") { cv, t -> cv.rotate(sin(t * 2f * PI.toFloat()) * 16f, 30f, 75f) }),
    anim("eyes", "Looking", emojiAnim("👀") { cv, t -> cv.translate(sin(t * 2f * PI.toFloat()) * 9f, 0f) }),
    anim("point", "Point down", emojiAnim("👇") { cv, t -> cv.translate(0f, abs(sin(t * 2f * PI.toFloat())) * 9f - 4f) }),
)

fun emojiSticker(e: String) = StickerDef("e_" + e.codePointAt(0).toString(16), e, "Emoji", emojiDraw(e))
fun badgeSticker(word: String, style: String) = StickerDef("b_" + style.lowercase() + "_" + (word.hashCode().toLong() and 0xffffffffL).toString(16), word, "Badges", badgeDraw(word, style), 512, 236)

/** Satu bingkai stiker ke bitmap selebar [w]. */
fun stickerBitmap(d: StickerDef, color: Int, accent: Int, t: Float, w: Int): Bitmap {
    val h = max(1, (w.toFloat() * d.h / d.w).roundToInt())
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cv = Canvas(b); cv.scale(w / 100f, w / 100f)
    d.draw(cv, t, color, accent)
    return b
}

private fun stickerDir(ctx: Context) = File(ctx.filesDir, "stickers").apply { mkdirs() }
private fun savePng(b: Bitmap, f: File) { val tmp = File(f.path + ".tmp"); tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; if (!tmp.renameTo(f)) throw IOException("Cannot save sticker") }

private const val ANIM_FRAMES = 16
private const val ANIM_FPS = 12

/** Tulis stiker bawaan ke file (sekali per kombinasi warna) dan kembalikan sebagai aset gambar. */
suspend fun makeSticker(ctx: Context, d: StickerDef, color: Int, accent: Int): Asset = withContext(Dispatchers.Default) {
    val dir = stickerDir(ctx)
    val key = d.id + "_" + Integer.toHexString(31 * color + accent)
    val f = File(dir, if (d.anim) "${key}__spr_4_4_${ANIM_FRAMES}_$ANIM_FPS.png" else "$key.png")
    val thumb = File(dir, "${key}_t.png")
    val fw = if (d.anim) 384 else d.w
    val fh = max(1, (fw.toFloat() * d.h / d.w).roundToInt())
    if (!f.isFile) {
        val out = if (!d.anim) stickerBitmap(d, color, accent, 1f, fw) else {
            val sheet = Bitmap.createBitmap(fw * 4, fh * 4, Bitmap.Config.ARGB_8888)
            val cv = Canvas(sheet)
            for (i in 0 until ANIM_FRAMES) {
                cv.save(); cv.translate((i % 4) * fw.toFloat(), (i / 4) * fh.toFloat()); cv.clipRect(2f, 2f, fw - 2f, fh - 2f)
                cv.scale(fw / 100f, fw / 100f); d.draw(cv, i / ANIM_FRAMES.toFloat(), color, accent); cv.restore()
            }
            sheet
        }
        savePng(out, f); out.recycle()
    }
    if (!thumb.isFile) stickerBitmap(d, color, accent, .65f, 192).let { savePng(it, thumb); it.recycle() }
    Asset(uid("a"), d.name, "image", f.path, thumb.path, 3.0, fw, fh)
}

/** Panggang animasi (dipakai Lottie / GIF) menjadi lembar sprite + thumbnail. */
private fun bakeSheet(ctx: Context, name: String, srcW: Int, srcH: Int, durSec: Double, frame: (Canvas, Float, Int, Int) -> Unit): Asset {
    val n = (durSec * 15).roundToInt().coerceIn(1, 36)
    val cols = min(n, 6); val rows = (n + cols - 1) / cols
    val side = if (n <= 16) 384 else 256
    val k = side.toFloat() / max(1, max(srcW, srcH))
    val fw = max(8, (srcW * k).roundToInt()); val fh = max(8, (srcH * k).roundToInt())
    val sheet = Bitmap.createBitmap(fw * cols, fh * rows, Bitmap.Config.ARGB_8888)
    val cv = Canvas(sheet)
    for (i in 0 until n) {
        cv.save(); cv.translate((i % cols) * fw.toFloat(), (i / cols) * fh.toFloat()); cv.clipRect(0, 0, fw, fh)
        frame(cv, i / n.toFloat(), fw, fh); cv.restore()
    }
    val dir = stickerDir(ctx); val id = uid("a")
    val fps = (n / max(durSec, .05)).roundToInt().coerceIn(1, 60)
    val f = File(dir, "${id}__spr_${cols}_${rows}_${n}_$fps.png")
    savePng(sheet, f)
    val thumb = File(dir, "${id}_t.png")
    val first = Bitmap.createBitmap(sheet, (n / 2 % cols) * fw, (n / 2 / cols) * fh, fw, fh)
    savePng(first, thumb)
    if (first !== sheet) first.recycle()
    sheet.recycle()
    return Asset(id, name, "image", f.path, thumb.path, max(3.0, durSec), fw, fh)
}

/** Impor animasi Lottie (.json / .lottie) atau GIF sebagai stiker beranimasi. */
suspend fun importAnimatedSticker(ctx: Context, uri: Uri): Asset = withContext(Dispatchers.IO) {
    var name = "Sticker"
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) }
    val bytes = (ctx.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")).use { it.readBytes() }
    if (bytes.size > 20 * 1024 * 1024) throw IOException("File is too large for a sticker")
    val title = name.substringBeforeLast('.')
    if (bytes.size > 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
        @Suppress("DEPRECATION") val movie = Movie.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Could not read that GIF")
        @Suppress("DEPRECATION") val dur = movie.duration().coerceAtLeast(100)
        @Suppress("DEPRECATION")
        bakeSheet(ctx, title, movie.width(), movie.height(), dur / 1000.0) { cv, p, fw, _ ->
            movie.setTime((p * dur).toInt()); val k = fw.toFloat() / movie.width(); cv.scale(k, k); movie.draw(cv, 0f, 0f)
        }
    } else {
        val zipped = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val result = if (zipped) LottieCompositionFactory.fromZipStreamSync(ZipInputStream(bytes.inputStream()), null)
                     else LottieCompositionFactory.fromJsonInputStreamSync(bytes.inputStream(), null)
        val comp = result.value ?: throw IOException("Not a Lottie animation")
        val drawable = LottieDrawable()
        drawable.setComposition(comp)
        bakeSheet(ctx, title, comp.bounds.width(), comp.bounds.height(), comp.duration / 1000.0) { cv, p, fw, fh ->
            drawable.setProgress(p); drawable.setBounds(0, 0, fw, fh); drawable.draw(cv)
        }
    }
}
