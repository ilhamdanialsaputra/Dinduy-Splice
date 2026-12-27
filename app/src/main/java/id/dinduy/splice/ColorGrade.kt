package id.dinduy.splice

import java.io.File
import kotlin.math.*

/* =====================================================================================
 * ColorGrade.kt — matematika color adjustment, preset filter, kurva, dan LUT .cube. PURE.
 *
 * gradeLight / gradeColor adalah kembaran shader di GlEffects (mode 2 dan 3): ubah
 * keduanya bersamaan. Preset filter di-bake jadi LUT 3D, jadi memakai shader LUT yang sama.
 * Semua bekerja pada RGB 0..1 yang TIDAK premultiplied.
 * ===================================================================================== */

private fun c01(v: Float) = v.coerceIn(0f, 1f)
private fun luma(c: FloatArray) = .2126f * c[0] + .7152f * c[1] + .0722f * c[2]
private fun smooth(a: Float, b: Float, x: Float): Float { val t = c01((x - a) / (b - a)); return t * t * (3f - 2f * t) }

/** v = [exposure (EV), brightness, contrast, highlights, shadows] */
fun gradeLight(c: FloatArray, v: List<Float>) {
    val gain = 2f.pow(v[0])
    for (i in 0..2) c[i] = c01(c[i] * gain)
    val l = luma(c)
    val ws = 1f - smooth(0f, .6f, l); val wh = smooth(.4f, 1f, l)
    for (i in 0..2) {
        var x = c[i]
        x += v[4] * ws * (if (v[4] > 0f) 1f - x else x) * .35f
        x += v[3] * wh * (if (v[3] > 0f) 1f - x else x) * .35f
        c[i] = c01((x - .5f) * v[2] + .5f + v[1])
    }
}

/** v = [saturation, vibrance, hue (derajat), temperature, tint] */
fun gradeColor(c: FloatArray, v: List<Float>) {
    val r = c01(c[0] * (1f + .2f * v[3])); val g = c01(c[1] * (1f - .2f * v[4])); val b = c01(c[2] * (1f - .2f * v[3]))
    // rotasi hue yang menjaga luminans (matriks yang sama dengan SVG feColorMatrix)
    val a = (v[2] * PI / 180.0).toFloat(); val co = cos(a); val si = sin(a)
    c[0] = c01(r * (.213f + co * .787f - si * .213f) + g * (.715f - co * .715f - si * .715f) + b * (.072f - co * .072f + si * .928f))
    c[1] = c01(r * (.213f - co * .213f + si * .143f) + g * (.715f + co * .285f + si * .140f) + b * (.072f - co * .072f - si * .283f))
    c[2] = c01(r * (.213f - co * .213f - si * .787f) + g * (.715f - co * .715f + si * .715f) + b * (.072f + co * .928f + si * .072f))
    var l = luma(c)
    for (i in 0..2) c[i] = c01(l + (c[i] - l) * v[0])
    // vibrance: warna yang masih pucat terdorong lebih kuat daripada yang sudah pekat
    l = luma(c)
    val f = 1f + v[1] * (1f - (maxOf(c[0], c[1], c[2]) - minOf(c[0], c[1], c[2])))
    for (i in 0..2) c[i] = c01(l + (c[i] - l) * f)
}

/* ---------------- preset filter ---------------- */

class ColorPreset(val id: String, val name: String, val apply: (FloatArray) -> Unit)

private fun grade(c: FloatArray, light: List<Float>? = null, color: List<Float>? = null) {
    if (color != null) gradeColor(c, color)
    if (light != null) gradeLight(c, light)
}
/** Angkat hitam dan redam putih. */
private fun fade(c: FloatArray, lo: Float, hi: Float) { for (i in 0..2) c[i] = lo + c[i] * (hi - lo) }

/**
 * Resep "look": mono -> Light/Color (rumus yang sama dengan efek Light & Color) -> kurva S -> fade -> warna bayangan / terang.
 * Di-bake jadi LUT seperti preset lain, jadi preview = export.
 */
private fun look(id: String, name: String, exp: Float, bright: Float, contrast: Float, hi: Float, sh: Float, sat: Float, vib: Float, hue: Float, temp: Float, tint: Float,
                 lift: Float, white: Float, sr: Float, sg: Float, sb: Float, hr: Float, hg: Float, hb: Float, curve: Float, mono: Boolean = false) = ColorPreset(id, name) { c ->
    if (mono) { val l = luma(c); c.fill(l) }
    grade(c, light = listOf(exp, bright, contrast, hi, sh))
    if (!mono) grade(c, color = listOf(sat, vib, hue, temp, tint))
    if (curve > 0f) for (i in 0..2) { val v = c[i]; c[i] = c01(v + (v * v * (3f - 2f * v) - v) * curve * 2f) }
    if (lift != 0f || white != 1f) fade(c, lift, white)
    val l = luma(c); val s = 1f - smooth(0f, .6f, l); val h = smooth(.4f, 1f, l)
    c[0] = c01(c[0] + sr * s + hr * h); c[1] = c01(c[1] + sg * s + hg * h); c[2] = c01(c[2] + sb * s + hb * h)
}

val COLOR_PRESETS: List<ColorPreset> = listOf(
    ColorPreset("bw", "B&W") { c -> val l = luma(c); c.fill(l) },
    ColorPreset("noir", "Noir") { c -> val l = luma(c); c.fill(l); grade(c, light = listOf(0f, -.02f, 1.35f, 0f, -.25f)) },
    ColorPreset("sepia", "Sepia") { c ->
        val (r, g, b) = Triple(c[0], c[1], c[2])
        c[0] = c01(.393f * r + .769f * g + .189f * b); c[1] = c01(.349f * r + .686f * g + .168f * b); c[2] = c01(.272f * r + .534f * g + .131f * b)
    },
    ColorPreset("vintage", "Vintage") { c -> grade(c, color = listOf(.7f, 0f, 0f, .35f, .08f)); fade(c, .09f, .92f) },
    ColorPreset("warm", "Warm") { c -> grade(c, color = listOf(1.08f, 0f, 0f, .45f, 0f)) },
    ColorPreset("cool", "Cool") { c -> grade(c, color = listOf(1.03f, 0f, 0f, -.45f, 0f)) },
    ColorPreset("vivid", "Vivid") { c -> grade(c, light = listOf(0f, 0f, 1.12f, 0f, 0f), color = listOf(1.2f, .35f, 0f, 0f, 0f)) },
    ColorPreset("fade", "Fade") { c -> grade(c, color = listOf(.82f, 0f, 0f, 0f, 0f)); fade(c, .13f, .94f) },
    ColorPreset("cinema", "Cinematic") { c ->
        // bayangan ke teal, terang ke oranye
        val l = luma(c); val s = 1f - smooth(0f, .55f, l); val h = smooth(.45f, 1f, l)
        c[0] = c01(c[0] - .07f * s + .08f * h); c[1] = c01(c[1] + .02f * s + .02f * h); c[2] = c01(c[2] + .08f * s - .08f * h)
        grade(c, light = listOf(0f, 0f, 1.1f, 0f, 0f))
    },
    look("film_gold", "Film Gold", 0f, 0f, 1.05f, 0f, 0f, 1.08f, 0f, 0f, 0.28f, 0f, 0.04f, 0.97f, 0.01f, 0f, -0.02f, 0.05f, 0.02f, -0.05f, 0f),
    look("film_400", "Film 400", 0f, 0f, 1.08f, 0f, 0f, 0.92f, 0f, 0f, 0.08f, 0f, 0.06f, 0.95f, -0.02f, 0.01f, 0.02f, 0.03f, 0.01f, -0.02f, 0f),
    look("portra", "Portrait Film", 0.08f, 0f, 0.95f, 0f, 0f, 0.94f, 0f, 0f, 0.16f, 0.04f, 0.05f, 0.98f, 0f, 0f, 0f, 0.03f, 0.01f, -0.01f, 0f),
    look("fuji", "Green Film", 0f, 0f, 1.04f, 0f, 0f, 0.98f, 0f, 0f, -0.08f, -0.08f, 0.03f, 1f, -0.02f, 0.03f, 0.01f, 0.01f, 0.02f, -0.01f, 0f),
    look("kodachrome", "Chrome 64", 0f, 0f, 1.18f, 0f, -0.1f, 1.15f, 0f, 0f, 0.12f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.15f),
    look("polaroid", "Instant", 0.05f, 0f, 0.9f, 0f, 0f, 0.86f, 0f, 0f, 0.2f, 0.06f, 0.11f, 0.93f, 0f, 0f, 0.04f, 0.04f, 0.02f, -0.05f, 0f),
    look("expired", "Expired Film", 0f, 0f, 0.92f, 0f, 0f, 0.8f, 0f, 0f, 0.18f, -0.12f, 0.1f, 0.92f, -0.01f, 0.05f, 0.02f, 0.06f, 0.01f, -0.07f, 0f),
    look("lomo", "Lomo", 0f, 0f, 1.25f, 0f, -0.2f, 1.22f, 0f, 0f, 0.1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.2f),
    look("retro70", "Retro 70s", 0f, 0f, 0.95f, 0f, 0f, 0.9f, 0f, 0f, 0.35f, 0.05f, 0.08f, 0.92f, 0.04f, -0.01f, -0.04f, 0.06f, 0.03f, -0.09f, 0f),
    look("retro90", "Retro 90s", 0f, 0f, 1.06f, 0f, 0f, 1.1f, 0f, 0f, -0.05f, 0.12f, 0.05f, 1f, 0.02f, -0.02f, 0.06f, 0.03f, 0f, 0.01f, 0f),
    look("tealorange", "Teal Orange", 0f, 0f, 1.1f, 0f, 0f, 1.08f, 0f, 0f, 0f, 0f, 0f, 1f, -0.08f, 0.02f, 0.09f, 0.09f, 0.01f, -0.08f, 0f),
    look("blockbuster", "Blockbuster", 0f, 0f, 1.2f, 0f, -0.15f, 0.95f, 0f, 0f, 0f, 0f, 0f, 1f, -0.1f, 0.01f, 0.1f, 0.11f, 0.02f, -0.11f, 0f),
    look("moody", "Moody", -0.18f, 0f, 1.14f, -0.2f, -0.12f, 0.78f, 0f, 0f, -0.1f, 0f, 0.03f, 1f, -0.02f, 0.01f, 0.03f, 0f, 0f, 0f, 0f),
    look("dark_green", "Dark Forest", -0.12f, 0f, 1.1f, 0f, 0f, 0.8f, 0f, 0f, 0f, -0.18f, 0.02f, 1f, -0.04f, 0.03f, 0f, 0.02f, 0.01f, -0.04f, 0f),
    look("matrix", "Matrix", 0f, 0f, 1.15f, 0f, 0f, 0.6f, 0f, 0f, 0f, -0.35f, 0f, 1f, -0.05f, 0.06f, -0.03f, -0.04f, 0.08f, -0.04f, 0f),
    look("cyberpunk", "Cyberpunk", 0f, 0f, 1.15f, 0f, 0f, 1.3f, 0f, 0f, -0.2f, 0.2f, 0f, 1f, 0.02f, -0.05f, 0.14f, 0.12f, -0.04f, 0.04f, 0f),
    look("neon_night", "Neon Night", -0.05f, 0f, 1.2f, 0f, 0f, 1.35f, 0f, 0f, -0.25f, 0f, 0f, 1f, 0.05f, -0.03f, 0.12f, -0.05f, 0.05f, 0.08f, 0f),
    look("vaporwave", "Vaporwave", 0f, 0f, 0.95f, 0f, 0f, 1.1f, 0f, 0f, 0f, 0f, 0.08f, 1f, 0.08f, -0.02f, 0.14f, 0.1f, -0.02f, 0.05f, 0f),
    look("sunset", "Sunset", 0.05f, 0f, 1.08f, 0f, 0f, 1.18f, 0f, 0f, 0.42f, 0.14f, 0f, 1f, 0.05f, -0.02f, 0f, 0.08f, 0.02f, -0.07f, 0f),
    look("golden", "Golden Hour", 0.1f, 0f, 1.02f, 0f, 0f, 1.1f, 0f, 0f, 0.5f, 0f, 0.03f, 1f, 0f, 0f, 0f, 0.06f, 0.04f, -0.08f, 0f),
    look("blue_hour", "Blue Hour", -0.05f, 0f, 1.05f, 0f, 0f, 1.02f, 0f, 0f, -0.5f, 0.08f, 0f, 1f, -0.03f, 0f, 0.07f, 0f, 0f, 0f, 0f),
    look("arctic", "Arctic", 0.12f, 0f, 1.06f, 0f, 0f, 0.82f, 0f, 0f, -0.6f, 0f, 0.04f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("summer", "Summer", 0.1f, 0f, 1.08f, 0f, 0f, 1.2f, 0.3f, 0f, 0.18f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("spring", "Spring", 0.14f, 0f, 0.96f, 0f, 0f, 1.08f, 0.35f, 0f, 0f, 0.06f, 0.05f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("autumn", "Autumn", 0f, 0f, 1.1f, 0f, 0f, 1.05f, 0f, -8f, 0.35f, 0f, 0f, 1f, 0.02f, -0.01f, -0.04f, 0.06f, 0f, -0.08f, 0f),
    look("winter", "Winter", 0f, 0f, 1.04f, 0f, 0f, 0.75f, 0f, 0f, -0.35f, 0f, 0.08f, 0.97f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("pastel", "Pastel", 0.16f, 0f, 0.86f, 0f, 0f, 0.86f, 0.2f, 0f, 0f, 0f, 0.12f, 1f, 0f, 0f, 0f, 0.02f, 0f, 0.03f, 0f),
    look("dreamy", "Dreamy", 0.18f, 0f, 0.85f, 0f, 0f, 1.05f, 0f, 0f, 0.1f, 0.12f, 0.1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("cream", "Creamy", 0.1f, 0f, 0.92f, 0f, 0f, 0.88f, 0f, 0f, 0.22f, 0f, 0.09f, 0.96f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("peach", "Peach", 0.08f, 0f, 0.96f, 0f, 0f, 1.02f, 0f, 0f, 0.2f, 0.16f, 0.05f, 1f, 0f, 0f, 0f, 0.05f, 0.01f, -0.01f, 0f),
    look("clean", "Clean Bright", 0.22f, 0f, 1.06f, -0.08f, 0.22f, 1.04f, 0.2f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("crisp", "Crisp", 0f, 0f, 1.22f, -0.1f, 0.1f, 1.1f, 0.2f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.1f),
    look("hdr", "HDR Pop", 0f, 0f, 1.12f, -0.45f, 0.5f, 1.15f, 0.35f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("punch", "Punch", 0f, 0f, 1.3f, 0f, 0f, 1.25f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.15f),
    look("matte", "Matte", 0f, 0f, 0.9f, 0f, 0f, 0.92f, 0f, 0f, 0f, 0f, 0.14f, 0.92f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("bleach_look", "Silver Retain", 0f, 0f, 1.35f, 0f, 0f, 0.45f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.2f),
    look("food", "Tasty", 0.1f, 0f, 1.1f, 0f, 0f, 1.2f, 0.3f, 0f, 0.2f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("skin", "Soft Skin", 0.12f, 0f, 0.93f, -0.1f, 0.15f, 1f, 0f, 0f, 0.08f, 0.05f, 0.03f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("infrared", "Infrared", 0f, 0f, 1.1f, 0f, 0f, 1.25f, 0f, -110f, 0.1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("acid", "Acid", 0f, 0f, 1.2f, 0f, 0f, 1.5f, 0f, 65f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    look("purple_haze", "Purple Haze", 0f, 0f, 1.02f, 0f, 0f, 0.95f, 0f, 0f, -0.15f, 0.45f, 0.06f, 1f, 0.04f, -0.03f, 0.09f, 0f, 0f, 0f, 0f),
    look("red_room", "Red Room", 0f, 0f, 1.2f, 0f, 0f, 0.7f, 0f, 0f, 0f, 0f, 0f, 1f, 0.1f, -0.04f, -0.04f, 0.16f, -0.05f, -0.06f, 0f),
    look("silver", "Silver B&W", 0f, 0f, 1.08f, 0f, 0.08f, 1f, 0f, 0f, 0f, 0f, 0.03f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, mono = true),
    look("ink", "Ink B&W", 0f, 0f, 1.55f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0.25f, mono = true),
    look("soft_bw", "Soft B&W", 0.08f, 0f, 0.88f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0.1f, 0.95f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, mono = true),
    look("selenium", "Selenium", 0f, 0f, 1.12f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0.01f, -0.01f, 0.05f, 0.02f, 0f, 0f, 0f, mono = true),
    look("coffee", "Coffee", 0f, 0f, 1.05f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0.04f, 1f, 0.07f, 0.02f, -0.03f, 0.08f, 0.04f, -0.04f, 0f, mono = true),
    look("cyanotype", "Cyanotype", 0f, 0f, 1.1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, -0.08f, 0.02f, 0.18f, -0.04f, 0.03f, 0.06f, 0f, mono = true),
)
fun colorPreset(id: String) = COLOR_PRESETS.firstOrNull { it.id == id }

/* ---------------- kurva warna ---------------- */

const val CURVE_PTS = 5
val CURVE_CHANNELS = listOf("m", "r", "g", "b")

/**
 * Spline kubik monoton (Fritsch-Butland) lewat titik (xs, ys): tidak melewati nilai titiknya.
 * Di luar titik pertama / terakhir nilainya datar. xs dipaksa menaik (easing pegas bisa membuatnya bersilangan).
 */
fun curveAt(xs: List<Float>, ys: List<Float>, x: Float): Float {
    val n = ys.size
    val px = FloatArray(n)
    for (i in 0 until n) px[i] = if (i == 0) xs[0] else maxOf(xs[i], px[i - 1] + .001f)
    if (x <= px[0]) return c01(ys[0])
    if (x >= px[n - 1]) return c01(ys[n - 1])
    var i = 0; while (i < n - 2 && x >= px[i + 1]) i++
    fun h(j: Int) = px[j + 1] - px[j]
    fun d(j: Int) = (ys[j + 1] - ys[j]) / h(j)
    fun slope(j: Int): Float = when {
        j == 0 -> d(0); j == n - 1 -> d(n - 2)
        d(j - 1) * d(j) <= 0f -> 0f
        else -> { val a = 2 * h(j) + h(j - 1); val b = h(j) + 2 * h(j - 1); (a + b) / (a / d(j - 1) + b / d(j)) }
    }
    val w = h(i); val t = (x - px[i]) / w; val t2 = t * t; val t3 = t2 * t
    return c01((2 * t3 - 3 * t2 + 1) * ys[i] + (t3 - 2 * t2 + t) * w * slope(i) + (-2 * t3 + 3 * t2) * ys[i + 1] + (t3 - t2) * w * slope(i + 1))
}

/** Tabel 256 entri x 3 kanal. v = 40 nilai: per kanal (master, merah, hijau, biru) 5 nilai y lalu 5 posisi x. */
fun curveTable(v: List<Float>): FloatArray {
    val ys = List(4) { v.subList(it * 2 * CURVE_PTS, (it * 2 + 1) * CURVE_PTS) }
    val xs = List(4) { v.subList((it * 2 + 1) * CURVE_PTS, (it * 2 + 2) * CURVE_PTS) }
    return FloatArray(256 * 3) { i -> val k = 1 + i % 3; curveAt(xs[k], ys[k], curveAt(xs[0], ys[0], (i / 3) / 255f)) }
}

/* ---------------- LUT 3D (.cube) ---------------- */

/** data: size^3 triplet RGB, indeks merah berubah paling cepat (urutan file .cube). */
class Lut3d(val size: Int, val data: FloatArray, val min: FloatArray = floatArrayOf(0f, 0f, 0f), val max: FloatArray = floatArrayOf(1f, 1f, 1f)) {
    /** Interpolasi trilinear (padanan sampler3D linear). */
    fun apply(c: FloatArray) {
        val i0 = IntArray(3); val i1 = IntArray(3); val f = FloatArray(3)
        for (k in 0..2) {
            val p = c01((c[k] - min[k]) / (max[k] - min[k])) * (size - 1)
            i0[k] = p.toInt(); i1[k] = minOf(i0[k] + 1, size - 1); f[k] = p - i0[k]
        }
        for (k in 0..2) {
            fun at(r: Int, g: Int, b: Int) = data[((b * size + g) * size + r) * 3 + k]
            fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
            fun plane(b: Int) = mix(mix(at(i0[0], i0[1], b), at(i1[0], i0[1], b), f[0]), mix(at(i0[0], i1[1], b), at(i1[0], i1[1], b), f[0]), f[1])
            c[k] = c01(mix(plane(i0[2]), plane(i1[2]), f[2]))
        }
    }
}

const val LUT_MAX_SIZE = 65

/** Baca teks .cube (LUT 3D). Melempar IllegalArgumentException berisi alasan bila tidak valid. */
fun parseCube(text: String): Lut3d {
    var size = 0; var data = FloatArray(0); var n = 0
    val lo = floatArrayOf(0f, 0f, 0f); val hi = floatArrayOf(1f, 1f, 1f)
    val space = Regex("\\s+")
    for (raw in text.lineSequence()) {
        val line = raw.trim().removePrefix("\uFEFF")
        if (line.isEmpty() || line.startsWith("#")) continue
        val p = line.split(space)
        fun num(i: Int) = p.getOrNull(i)?.toFloatOrNull() ?: throw IllegalArgumentException("Bad number in LUT")
        when {
            p[0] == "LUT_1D_SIZE" -> throw IllegalArgumentException("1D LUTs are not supported")
            p[0] == "LUT_3D_SIZE" -> {
                size = p.getOrNull(1)?.toIntOrNull() ?: 0
                require(size in 2..LUT_MAX_SIZE) { "LUT size must be 2 to $LUT_MAX_SIZE" }
                data = FloatArray(size * size * size * 3)
            }
            p[0] == "DOMAIN_MIN" -> for (k in 0..2) lo[k] = num(k + 1)
            p[0] == "DOMAIN_MAX" -> for (k in 0..2) hi[k] = num(k + 1)
            p[0][0].isLetter() -> {}   // TITLE dan kata kunci lain diabaikan
            else -> {
                require(size > 0 && n + 3 <= data.size) { "LUT data does not match its size" }
                for (k in 0..2) data[n++] = num(k)
            }
        }
    }
    require(size > 0 && n == data.size) { "Incomplete 3D LUT" }
    require((0..2).all { hi[it] > lo[it] }) { "Bad LUT domain" }
    return Lut3d(size, data, lo, hi)
}

fun bakeLut(size: Int = 17, f: (FloatArray) -> Unit): Lut3d {
    val data = FloatArray(size * size * size * 3); var n = 0
    val c = FloatArray(3); val d = (size - 1).toFloat()
    for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
        c[0] = r / d; c[1] = g / d; c[2] = b / d; f(c)
        for (k in 0..2) data[n++] = c[k]
    }
    return Lut3d(size, data)
}

private const val PRESET_REF = "p:"
fun presetRef(id: String) = PRESET_REF + id

/** LUT per referensi: "p:<preset>" di-bake dari kode, selain itu nama file di [dir]. Aman dipakai lintas thread. */
object LutStore {
    @Volatile var dir: File? = null
    private val cache = HashMap<String, Lut3d?>()

    @Synchronized fun get(ref: String): Lut3d? {
        if (ref.isEmpty()) return null
        cache[ref]?.let { return it }
        if (cache.containsKey(ref)) return null   // sudah pernah gagal: jangan baca ulang tiap frame
        val lut = if (ref.startsWith(PRESET_REF)) colorPreset(ref.removePrefix(PRESET_REF))?.let { bakeLut(f = it.apply) }
        else dir?.let { d -> runCatching { parseCube(File(d, ref).readText()) }.getOrNull() }
        cache[ref] = lut
        return lut
    }

    /** Validasi lalu simpan ke [dir]. Mengembalikan referensinya. */
    @Synchronized fun import(name: String, text: String): String {
        val lut = parseCube(text)
        val d = checkNotNull(dir) { "LUT storage is not ready" }.apply { mkdirs() }
        val base = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_").take(32).ifBlank { "LUT" }
        val ref = "$base~${Integer.toHexString(text.hashCode())}.cube"
        File(d, ref).writeText(text)
        cache[ref] = lut
        return ref
    }

    fun list(): List<String> = dir?.list()?.filter { it.endsWith(".cube") }?.sorted().orEmpty()
    fun label(ref: String) = ref.substringBeforeLast('~')
}

/* ---------------- penerapan di CPU (thumbnail / frame gerak) ---------------- */

/** Fungsi warna untuk satu langkah efek, atau null bila bukan efek warna / LUT-nya hilang. */
fun colorFnOf(p: FxPass): ((FloatArray) -> Unit)? = when (p.type) {
    EFX_BC -> { c -> gradeLight(c, p.v) }
    EFX_COLOR -> { c -> gradeColor(c, p.v) }
    EFX_CURVE -> {
        val t = curveTable(p.v)
        ({ c -> for (k in 0..2) c[k] = t[(c01(c[k]) * 255f).roundToInt() * 3 + k] })
    }
    EFX_FILTER, EFX_LUT -> LutStore.get(p.ref)?.let { lut ->
        val o = FloatArray(3)
        ({ c -> c.copyInto(o); lut.apply(o); for (k in 0..2) c[k] += (o[k] - c[k]) * p.a })
    }
    else -> null
}

/** Piksel premultiplied dengan susunan int 0xAABBGGRR (hasil Bitmap.copyPixelsToBuffer ARGB_8888). */
fun gradePixels(px: IntArray, f: (FloatArray) -> Unit) {
    val c = FloatArray(3)
    for (i in px.indices) {
        val p = px[i]; val a = p ushr 24
        if (a == 0) continue
        c[0] = c01((p and 255) / a.toFloat()); c[1] = c01((p shr 8 and 255) / a.toFloat()); c[2] = c01((p shr 16 and 255) / a.toFloat())
        f(c)
        px[i] = (a shl 24) or ((c[2] * a).roundToInt() shl 16) or ((c[1] * a).roundToInt() shl 8) or (c[0] * a).roundToInt()
    }
}

/** Pendekatan linear sebagai matriks warna Android 4x5 (canvas hardware tidak bisa menjalankan fungsi per piksel). */
fun colorMatrixApprox(f: (FloatArray) -> Unit): FloatArray {
    fun at(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b).also(f)
    val mid = at(.5f, .5f, .5f)
    val cols = Array(3) { j ->
        fun s(d: Float) = at(.5f + if (j == 0) d else 0f, .5f + if (j == 1) d else 0f, .5f + if (j == 2) d else 0f)
        val a = s(.25f); val b = s(-.25f)
        FloatArray(3) { (a[it] - b[it]) / .5f }
    }
    val m = FloatArray(20); m[18] = 1f
    for (i in 0..2) {
        for (j in 0..2) m[i * 5 + j] = cols[j][i]
        m[i * 5 + 4] = 255f * (mid[i] - .5f * (cols[0][i] + cols[1][i] + cols[2][i]))
    }
    return m
}
