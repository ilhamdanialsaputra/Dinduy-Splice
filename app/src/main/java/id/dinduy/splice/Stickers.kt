package id.dinduy.splice

import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.OpenableColumns
import com.airbnb.lottie.LottieComposition
import com.airbnb.lottie.LottieCompositionFactory
import com.airbnb.lottie.RenderMode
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

/* Stiker gambar sendiri (bisa diwarnai). Ruang 100x100, t = 0..1, loop 2 detik. */
class StickerDef(val id: String, val name: String, val draw: (Canvas, Float, Int) -> Unit)

private fun fillP(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
private fun lineP(color: Int, width: Float = 9f) = fillP(color).apply { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
private fun onColor(c: Int) = if ((Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 > 150) 0xFF111111.toInt() else Color.WHITE
private fun Canvas.label(s: String, size: Float, color: Int) = drawText(s, 50f, 50f + size * .36f, fillP(color).apply { textSize = size; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD) })
/** ease-out biasa, tanpa memantul */
private fun spring(x: Float) = 1f - (1f - x.coerceIn(0f, 1f)).pow(3)
private fun wob(t: Float) = sin((t - .4f) * 30f) * exp(-(t - .4f).coerceAtLeast(0f) * 9f) * if (t > .4f) 1f else 0f
private fun path(vararg v: Float) = Path().apply { moveTo(v[0], v[1]); for (i in 2 until v.size step 2) lineTo(v[i], v[i + 1]) }
private fun Canvas.drawOn(p: Path, t: Float, paint: Paint) { val m = PathMeasure(p, false); val out = Path(); m.getSegment(0f, m.length * spring((t - .08f) * 1.6f).coerceIn(0f, 1f), out, true); drawPath(out, paint) }
private fun Canvas.disc(c: Int) = drawCircle(50f, 50f, 36f, fillP(c))
private fun Canvas.pill(c: Int) = drawRoundRect(6f, 33f, 94f, 67f, 17f, 17f, fillP(c))
private fun def(id: String, name: String, d: (Canvas, Float, Int) -> Unit) = StickerDef("a2_$id", name, d)

val STICKER_DRAWN: List<StickerDef> = listOf(
    def("subscribe", "Subscribe") { v, t, c -> val s = 1f - .12f * exp(-((t - .55f) * 18f).pow(2)); v.scale(s, s, 50f, 50f); v.pill(c); v.label("SUBSCRIBE", 16f, onColor(c)) },
    def("like", "Like") { v, t, c -> v.rotate(14f * wob(t), 50f, 70f); v.drawPath(Path().apply { moveTo(50f, 80f); cubicTo(0f, 48f, 22f, 8f, 50f, 34f); cubicTo(78f, 8f, 100f, 48f, 50f, 80f) }, fillP(c)) },
    def("arrow", "Arrow") { v, t, c -> v.translate(sin(t * 6f * PI.toFloat()) * 7f, 0f); v.drawPath(path(16f, 50f, 78f, 50f), lineP(c, 13f)); v.drawPath(path(57f, 28f, 80f, 50f, 57f, 72f), lineP(c, 13f)) },
    def("circle", "Circle") { v, t, c -> v.drawOn(Path().apply { moveTo(62f, 16f); cubicTo(16f, 8f, 4f, 56f, 24f, 74f); cubicTo(48f, 94f, 90f, 76f, 87f, 45f); cubicTo(84f, 20f, 60f, 12f, 38f, 20f) }, t, lineP(c, 6f)) },
    def("underline", "Underline") { v, t, c -> v.drawOn(path(10f, 56f, 90f, 46f, 26f, 68f, 76f, 62f), t, lineP(c, 7f)) },
    def("check", "Check") { v, t, c -> v.disc(c); v.drawOn(path(32f, 52f, 45f, 65f, 70f, 38f), t - .1f, lineP(onColor(c))) },
    def("cross", "Cross") { v, t, c -> v.rotate(10f * wob(t), 50f, 50f); v.disc(c); v.drawPath(path(36f, 36f, 64f, 64f), lineP(onColor(c))); v.drawPath(path(64f, 36f, 36f, 64f), lineP(onColor(c))) },
    def("alert", "Alert") { v, t, c -> v.rotate(18f * wob(t), 50f, 80f); v.disc(c); v.label("!", 52f, onColor(c)) },
    def("question", "Question") { v, t, c -> v.rotate(12f * sin(t * 4f * PI.toFloat()), 50f, 80f); v.disc(c); v.label("?", 48f, onColor(c)) },
    def("burst", "Burst") { v, t, c -> val e = spring(t * 1.5f); for (i in 0 until 10) { v.save(); v.rotate(i * 36f, 50f, 50f); v.drawLine(50f, 50f - 16f - 14f * e, 50f, 50f - 24f - 18f * e, lineP(c, 7f)); v.restore() } },
    def("tap", "Tap") { v, t, c -> for (k in 0..1) { val f = (t * 2f + k * .5f) % 1f; v.drawCircle(50f, 50f, 10f + 30f * f, lineP(c, 7f * (1f - f) + .5f)) }; v.drawCircle(50f, 50f, 10f, fillP(c)) },
    def("focus", "Focus") { v, t, c -> val s = 1f - .12f * sin(t * 4f * PI.toFloat()); v.scale(s, s, 50f, 50f); for (i in 0..3) { v.save(); v.rotate(i * 90f, 50f, 50f); v.drawPath(path(16f, 34f, 16f, 16f, 34f, 16f), lineP(c)); v.restore() } },
    def("rec", "REC") { v, t, c -> v.pill(0xFF111111.toInt()); v.drawCircle(27f, 50f, 8f + 2f * sin(t * 8f * PI.toFloat()), fillP(c)); v.drawText("REC", 42f, 58f, fillP(Color.WHITE).apply { textSize = 22f; isFakeBoldText = true }) },
    def("live", "LIVE") { v, t, c -> val s = 1f + .07f * sin(t * 6f * PI.toFloat()); v.scale(s, s, 50f, 50f); v.pill(c); v.label("LIVE", 24f, onColor(c)) },
)

/** kode Noto + nama, dari aset yang dibuat Gradle (app/stickers.txt) */
fun notoList(ctx: Context): List<Pair<String, String>> = ctx.assets.open("noto/index.txt").bufferedReader().readLines().map { it.substringBefore('|') to it.substringAfter('|') }
fun notoComp(ctx: Context, code: String) = LottieCompositionFactory.fromJsonInputStreamSync(ctx.assets.open("noto/$code.json"), "noto_$code").value ?: throw IOException("Sticker asset is broken")

/** Jalur "software" Lottie (dipakai emoji ber-mask banyak) salah posisi di kanvas yang digeser: paksa gambar langsung. */
@Suppress("DEPRECATION")
fun lottieOf(comp: LottieComposition) = LottieDrawable().apply { enableMergePathsForKitKatAndAbove(true); setRenderMode(RenderMode.HARDWARE); setComposition(comp) }

fun drawSticker(cv: Canvas, d: StickerDef, color: Int, t: Float, w: Float) {
    cv.save(); cv.scale(w / 100f, w / 100f); d.draw(cv, t, color); cv.restore()
}

private fun stickerDir(ctx: Context) = File(ctx.filesDir, "stickers").apply { mkdirs() }
private fun readable(f: File): Boolean = f.length() > 0 && BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(f.path, it) }.outWidth > 0
private fun savePng(b: Bitmap, f: File) { val tmp = File(f.path + ".tmp"); val ok = tmp.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; if (!ok || !tmp.renameTo(f) || !readable(f)) throw IOException("Cannot save sticker") }

/** Stiker bawaan: [id] = StickerDef.id atau kode Noto. */
suspend fun makeSticker(ctx: Context, id: String, name: String, color: Int): Asset = withContext(Dispatchers.Default) {
    val d = STICKER_DRAWN.firstOrNull { it.id == id }
    if (d != null) bakeSheet(ctx, name, 100, 100, 2.0, "v3_${id}_${Integer.toHexString(color)}") { cv, p, fw, _ -> drawSticker(cv, d, color, p, fw.toFloat()) }
    else {
        val comp = notoComp(ctx, id); val drawable = lottieOf(comp)
        bakeSheet(ctx, name, comp.bounds.width(), comp.bounds.height(), min(3.0, comp.duration / 1000.0), "v3_noto_$id") { cv, p, fw, fh ->
            drawable.setProgress(p); drawable.setBounds(0, 0, fw, fh); drawable.draw(cv)
        }
    }
}

/** Panggang animasi (dipakai Lottie / GIF) menjadi lembar sprite + thumbnail. */
private fun bakeSheet(ctx: Context, name: String, srcW: Int, srcH: Int, durSec: Double, key: String? = null, frame: (Canvas, Float, Int, Int) -> Unit): Asset {
    val n = (durSec * 24).roundToInt().coerceIn(1, 64)
    val cols = ceil(sqrt(n.toDouble())).toInt(); val rows = (n + cols - 1) / cols
    // sisi lembar maks 2048 px (aman untuk decoder dan tekstur GPU)
    val side = min(256, 2048 / max(cols, rows))
    val k = side.toFloat() / max(1, max(srcW, srcH))
    val fw = max(8, (srcW * k).roundToInt()); val fh = max(8, (srcH * k).roundToInt())
    if (key != null) stickerDir(ctx).listFiles()?.firstOrNull { it.name.startsWith("${key}__spr_") && it.name.endsWith(".png") }?.takeIf { readable(it) && readable(File(it.parentFile, "${key}_t.png")) }?.let {
        return Asset(uid("a"), name, "image", it.path, File(it.parentFile, "${key}_t.png").path, 3.0, fw, fh)
    }
    val sheet = Bitmap.createBitmap(fw * cols, fh * rows, Bitmap.Config.ARGB_8888)
    val cv = Canvas(sheet)
    val one = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888); val oc = Canvas(one)
    val inner = Rect(1, 1, fw - 1, fh - 1)   // tepi 1 px kosong: bingkai tetangga tidak merembes
    for (i in 0 until n) {
        one.eraseColor(0); oc.save(); frame(oc, i / n.toFloat(), fw, fh); oc.restore()
        val x = (i % cols) * fw; val y = (i / cols) * fh
        cv.drawBitmap(one, inner, Rect(x + 1, y + 1, x + fw - 1, y + fh - 1), null)
    }
    one.recycle()
    val dir = stickerDir(ctx); val id = key ?: uid("a")
    val fps = (n / max(durSec, .05)).roundToInt().coerceIn(1, 60)
    val f = File(dir, "${id}__spr_${cols}_${rows}_${n}_$fps.png")
    val thumb = File(dir, "${id}_t.png")
    val first = Bitmap.createBitmap(sheet, (n / 2 % cols) * fw, (n / 2 / cols) * fh, fw, fh)
    savePng(first, thumb)
    if (first !== sheet) first.recycle()
    savePng(sheet, f)
    sheet.recycle()
    return Asset(uid("a"), name, "image", f.path, thumb.path, max(3.0, durSec), fw, fh)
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
        val drawable = lottieOf(comp)
        bakeSheet(ctx, title, comp.bounds.width(), comp.bounds.height(), comp.duration / 1000.0) { cv, p, fw, fh ->
            drawable.setProgress(p); drawable.setBounds(0, 0, fw, fh); drawable.draw(cv)
        }
    }
}
