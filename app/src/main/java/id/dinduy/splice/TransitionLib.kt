package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.max

/* =====================================================================================
 * TransitionLib.kt — pustaka transisi gl-transitions (assets/transitions, lisensi MIT / BSD).
 * PURE: pengelompokan nama dan pembacaan parameter dari komentar `uniform tipe nama; // = nilai`.
 * ===================================================================================== */

class TrParam(val name: String, val type: String, val def: DoubleArray) {
    val isColor: Boolean get() = (type == "vec3" || type == "vec4") && (name.contains("color", true) || name.endsWith("Col") || name == "hole")
    val isBool: Boolean get() = type == "bool"
    val isInt: Boolean get() = type == "int" || type == "ivec2"
    /** warna bawaan sebagai ARGB */
    fun defColor(): Int {
        fun b(i: Int) = (def.getOrElse(i) { 1.0 }.coerceIn(0.0, 1.0) * 255).toInt()
        return (b(3) shl 24) or (b(0) shl 16) or (b(1) shl 8) or b(2)
    }
    /** kunci penyimpanan di Trans.p untuk komponen ke-i */
    fun key(i: Int) = if (def.size == 1) name else "$name.$i"
    /** rentang slider yang masuk akal di sekitar nilai bawaan */
    fun range(i: Int): Pair<Double, Double> {
        val d = def[i]; val m = abs(d)
        return when {
            isInt -> (if (d < 0) -max(4.0, m * 3) else 0.0) to max(4.0, m * 3)
            d < 0 -> -max(1.0, m * 3) to max(1.0, m * 3)
            type.startsWith("vec") && m <= 1.0 -> (if (name.contains("dir", true)) -1.0 else 0.0) to 1.0
            m <= 1.0 -> 0.0 to if (m <= .5) 1.0 else 2.0
            else -> 0.0 to m * 3
        }
    }
}

private val TR_UNIFORM = Regex(
    """^[ \t]*uniform[ \t]+(float|int|bool|vec2|vec3|vec4|ivec2)[ \t]+(\w+)[ \t]*(?:/\*[ \t]*=[ \t]*(.*?)[ \t]*\*/)?[ \t]*;(?:[ \t]*(?://[ \t]*=[ \t]*([^\n]*)|/\*[ \t]*=[ \t]*(.*?)\*/))?""",
    RegexOption.MULTILINE,
)
private val TR_VEC = Regex("""^i?vec\d\s*\((.*)\)""")

private fun trValues(raw: String, n: Int): DoubleArray {
    val v = raw.substringBefore("//").trim().trimEnd(';').trim()
    if (v.startsWith("true")) return DoubleArray(n) { 1.0 }
    if (v.startsWith("false")) return DoubleArray(n)
    val body = TR_VEC.find(v)?.groupValues?.get(1) ?: v
    val xs = body.split(',').mapNotNull { it.trim().toDoubleOrNull() }
    return when {
        xs.isEmpty() -> DoubleArray(n)
        xs.size == 1 -> DoubleArray(n) { xs[0] }
        else -> DoubleArray(n) { xs.getOrElse(it) { 0.0 } }
    }
}

fun parseTrParams(src: String): List<TrParam> = TR_UNIFORM.findAll(src.replace("\r", "")).map { m ->
    val (type, name) = m.groupValues[1] to m.groupValues[2]
    val raw = listOf(3, 4, 5).map { m.groupValues[it] }.firstOrNull { it.isNotBlank() } ?: "0"
    val n = when (type) { "vec2", "ivec2" -> 2; "vec3" -> 3; "vec4" -> 4; else -> 1 }
    TrParam(name, type, trValues(raw, n))
}.toList()

val TR_CATEGORIES: List<String> = listOf("Popular", "Wipe", "Slide & push", "Zoom", "3D & spin", "Glitch", "Light", "Dissolve", "Nature", "Shapes", "More")

private val TR_POPULAR = setOf(
    "fade", "cube", "doorway", "Swirl", "CrossZoom", "Dreamy", "dreamyzoom", "GlitchMemories", "GlitchDisplace", "WaterDrop", "windowslice",
    "crosswarp", "directionalwarp", "SimpleZoom", "Radial", "pinwheel", "LinearBlur", "Mosaic", "burn", "colorphase", "ripple", "wind", "squeeze", "morph",
)
private val TR_RULES: List<Pair<String, List<String>>> = listOf(
    "Glitch" to listOf("glitch", "badbytes", "captcha", "static", "pixel", "mosaic", "ascii", "buffering", "scan", "vhs", "crt", "signal", "data"),
    "Wipe" to listOf("wipe"),
    "Slide & push" to listOf("slide", "push", "swipe", "scroll", "pan", "translation", "directional", "cover", "reveal"),
    "Zoom" to listOf("zoom", "scale", "lens"),
    "3D & spin" to listOf("spin", "rotat", "flip", "cube", "fold", "page", "book", "card", "door", "swivel", "tumble", "roll", "swirl", "cylinder", "origami", "carousel", "vortex", "twist"),
    "Light" to listOf("light", "flash", "flare", "glow", "laser", "neon", "prism", "glare", "beam", "lamp", "sun"),
    "Dissolve" to listOf("fade", "dissolve", "melt", "burn", "smoke", "morph", "blur", "bloom", "bokeh", "warp", "mix"),
    "Nature" to listOf("water", "ripple", "wave", "rain", "snow", "fire", "cloud", "sand", "wind", "leaf", "flower", "blossom", "butterfly", "ink", "liquid", "bubble", "drop", "ice", "star"),
    "Shapes" to listOf("circle", "square", "diamond", "heart", "triangle", "hex", "iris", "block", "checker", "grid", "stripe", "bar", "dot", "tie", "shape", "box", "ring"),
)

fun trCategory(name: String): String {
    val n = name.lowercase()
    return TR_RULES.firstOrNull { (_, keys) -> keys.any { it in n } }?.first ?: "More"
}

/** Nama-nama transisi satu kategori ("Popular" = pilihan tetap, sisanya dari nama). */
fun trNamesIn(all: List<String>, cat: String): List<String> =
    if (cat == "Popular") all.filter { n -> TR_POPULAR.any { it.equals(n, true) } } else all.filter { trCategory(it) == cat }

/* ---------- isi sheet: bawaan dan pustaka jadi satu, dikelompokkan per kategori ---------- */

/** Transisi bawaan (lihat TRANS) di kategorinya; ditaruh paling depan. */
private val TR_BUILTIN: Map<String, List<String>> = mapOf(
    "Wipe" to listOf("wipe"), "Slide & push" to listOf("slide", "push"), "Zoom" to listOf("zoom", "expand"),
    "3D & spin" to listOf("spin"), "Shapes" to listOf("iris"),
)

/** Nama kategori yang muat di tab. */
fun trShortName(cat: String): String = when (cat) { "Slide & push" -> "Slide"; "3D & spin" -> "3D"; "Dissolve" -> "Fade"; else -> cat }

/** Isi satu kategori sebagai nilai Trans.type: bawaan dulu, lalu pustaka ("gl:nama"). */
fun trTypesIn(all: List<String>, cat: String): List<String> = TR_BUILTIN[cat].orEmpty() + trNamesIn(all, cat).map { GL_TR + it }

/** Kategori asal sebuah Trans.type (bukan "Popular"). null = None / tipe tak dikenal. */
fun trCategoryOfType(type: String): String? =
    if (type.startsWith(GL_TR)) trCategory(type.removePrefix(GL_TR)) else TR_BUILTIN.entries.firstOrNull { type in it.value }?.key
