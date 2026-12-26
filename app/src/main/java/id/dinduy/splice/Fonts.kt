package id.dinduy.splice

import android.content.res.Resources
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontStyle
import java.util.concurrent.ConcurrentHashMap

/**
 * Katalog font teks. Semuanya offline: font sistem Android + variasi Google Sans Flex yang sudah dibundel (satu file variabel,
 * dibedakan lewat sumbu lebar / kebulatan / miring). [axes] != null = varian Google Sans Flex.
 * Menambah font = satu baris di [FONTS]; [BUILTIN_FONTS] (template) otomatis ikut.
 */
internal class FontDef(val key: String, val name: String, val tags: String, val family: String = "sans-serif", val axes: String? = null)

internal val FONTS = listOf(
    FontDef("sans", "Sans", "clean default roboto"),
    FontDef("serif", "Serif", "classic book elegant", "serif"),
    FontDef("mono", "Mono", "code typewriter", "monospace"),
    FontDef("flex", "Google Sans", "flex modern", axes = "'wdth' 100, 'ROND' 0, 'slnt' 0"),
    FontDef("flex-round", "Rounded", "google sans soft friendly", axes = "'wdth' 100, 'ROND' 100, 'slnt' 0"),
    FontDef("flex-narrow", "Narrow", "google sans condensed", axes = "'wdth' 62, 'ROND' 0, 'slnt' 0"),
    FontDef("flex-tall", "Compressed", "google sans tall poster", axes = "'wdth' 30, 'ROND' 0, 'slnt' 0"),
    FontDef("flex-wide", "Wide", "google sans expanded title", axes = "'wdth' 148, 'ROND' 0, 'slnt' 0"),
    FontDef("flex-slant", "Slanted", "google sans italic", axes = "'wdth' 100, 'ROND' 0, 'slnt' -10"),
    FontDef("condensed", "Condensed", "sans narrow roboto", "sans-serif-condensed"),
    FontDef("smallcaps", "Small caps", "capital", "sans-serif-smallcaps"),
    FontDef("slab", "Typewriter", "serif mono courier", "serif-monospace"),
    FontDef("casual", "Casual", "comic handwritten fun", "casual"),
    FontDef("cursive", "Script", "cursive handwriting", "cursive"),
)

internal fun searchFonts(q: String): List<FontDef> {
    val s = q.trim()
    return if (s.isEmpty()) FONTS else FONTS.filter { it.name.contains(s, true) || it.tags.contains(s, true) }
}

internal object AppFonts {
    /** diisi App.onCreate; null (uji JVM) = varian Google Sans jatuh ke sans */
    var res: Resources? = null
    private val cache = ConcurrentHashMap<String, Typeface>()

    fun face(key: String, weight: Int): Typeface {
        // berat dibulatkan per 10: animasi berat tidak membuat ratusan typeface
        val w = ((weight + 5) / 10 * 10).coerceIn(10, 1000)
        return cache.getOrPut("$key/$w") { build(key, w) }
    }

    private fun build(key: String, w: Int): Typeface {
        // font dari paket template = path file absolut; file hilang / rusak -> sans, tidak pernah crash
        if (key.startsWith("/")) return Typeface.create(runCatching { Typeface.createFromFile(key) }.getOrNull() ?: Typeface.SANS_SERIF, w, false)
        val d = FONTS.firstOrNull { it.key == key } ?: FONTS[0]
        val r = res
        if (d.axes != null && r != null) runCatching {
            val f = Font.Builder(r, R.font.google_sans_flex).setFontVariationSettings("'wght' $w, 'opsz' 72, ${d.axes}").setWeight(w).build()
            Typeface.CustomFallbackBuilder(android.graphics.fonts.FontFamily.Builder(f).build())
                .setStyle(FontStyle(w, FontStyle.FONT_SLANT_UPRIGHT)).setSystemFallback("sans-serif").build()
        }.getOrNull()?.let { return it }
        return Typeface.create(Typeface.create(d.family, Typeface.NORMAL), w, false)
    }
}
