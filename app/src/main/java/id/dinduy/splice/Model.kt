package id.dinduy.splice

import android.content.Context
import android.graphics.Path
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.*

/* ================= model (immutable) ================= */

val E_STD = listOf(.4, 0.0, .2, 1.0)

@Serializable data class Ease(val t: String = "bezier", val p: List<Double> = E_STD, val z: Double = .45)
/**
 * Easing bawaan TIDAK ditulis ke JSON (decode mengembalikannya dari default). Tiap key dulu membawa objek ease lengkap (~80 byte), dan proyek dengan
 * ribuan key (gerakan rapat, titik mask beranimasi, klip disalin berkali-kali) membengkak sampai melewati batas 2 MB CursorWindow SQLite.
 */
@kotlin.OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable data class Kf(val t: Double, val v: Double, @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val ease: Ease = Ease())
/** Transform dasar. `s` = skala X; skala Y = s · ar (ar = rasio, 1 = proporsional); skx/sky = skew (derajat). Field baru punya default, proyek lama tetap terbaca. */
@Serializable data class Base(val x: Double = 0.0, val y: Double = 0.0, val s: Double = 1.0, val r: Double = 0.0, val o: Double = 1.0, val ar: Double = 1.0, val skx: Double = 0.0, val sky: Double = 0.0)
@kotlin.OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable data class Trans(val type: String, val dur: Double,
    /** parameter transisi pustaka (type "gl:..."): nama uniform -> nilai (vektor: "nama.0", "nama.1"; warna: ARGB di "nama"), plus "_ease". Kosong = bawaan. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val p: Map<String, Double> = emptyMap())
@Serializable data class MediaRef(
    val kind: String, val path: String? = null, val thumb: String? = null, val hue: Int = 0, val label: String = "",
    val srcDur: Double = 3600.0, val w: Int = 0, val h: Int = 0,
    /** "native" = kotak media berasio ASLI (independen dari rasio kanvas). "cover"/"contain" = format lama (kotak = kanvas); dimigrasi saat proyek dibuka. */
    val fit: String = "cover",
    /** Crop bingkai: inset tiap sisi sbg pecahan kotak media (0..1) + kebulatan sudut (0..1). Semuanya keyable ("cl","ct","cr","cb","cq"). */
    val cl: Double = 0.0, val ct: Double = 0.0, val cr: Double = 0.0, val cb: Double = 0.0, val cq: Double = 0.0,
)
@Serializable data class TextSpec(val text: String, val size: Double = 120.0, val weight: Double = 800.0, val color: Int = -1, val font: String = "sans", val bg: Boolean = false,
    /** teks kaya (align, spacing, gradient, outline, shadow, animasi, jalur). null = proyek lama (lihat Paints.kt) */ val ext: TextExt? = null)
@Serializable data class ShapeSpec(val shape: String, val fill: Int, val stroke: Int? = null, val sw: Double = 0.0, val size: Double = 300.0, val asp: Double = 1.0,
    /** fill / stroke berlapis + titik vektor. null = proyek lama (lihat Paints.kt, VecPath.kt) */ val ext: ShapeExt? = null)
/**
 * Pengaturan suara satu klip (media video / audio). Semua default = perilaku lama, jadi proyek lama tetap terbaca.
 * vol = volume dasar (keyable lewat properti "v"); fi/fo = fade in/out (detik); pit = geser nada (semiton);
 * keep = nada dijaga saat speed berubah (true) atau nada ikut speed ala kaset (false); mute = bisu.
 */
@Serializable data class AudioSpec(
    val vol: Double = 1.0, val fi: Double = 0.0, val fo: Double = 0.0,
    val pit: Double = 0.0, val keep: Boolean = true, val mute: Boolean = false,
)
@kotlin.OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable data class Clip(
    val id: String, val type: String, val name: String, val start: Double, val dur: Double,
    val inn: Double = 0.0, val speed: Double = 1.0, val base: Base = Base(),
    val kf: Map<String, List<Kf>> = emptyMap(), val trans: Trans? = null,
    val m: MediaRef? = null, val tx: TextSpec? = null, val sh: ShapeSpec? = null,
    /** LEGACY (format lama, hanya dibaca saat migrasi): id group induk. Selalu null di model hidup. */
    val gid: String? = null,
    val hidden: Boolean = false, val locked: Boolean = false,
    /** anchor point (px, ruang lokal konten dari pusat): pusat rotasi & skala. Statis, tidak di-keyframe. Untuk group: pivot transform group. */
    val ax: Double = 0.0, val ay: Double = 0.0,
    /** type == "group": timeline dalam. Waktu anak RELATIF ke awal timeline dalam; jendela group = [inn, inn + dur). Kosong untuk klip biasa. */
    val children: List<Track> = emptyList(),
    /** suara klip (volume, fade, nada, mute). Hanya bermakna untuk media video / audio. */
    val au: AudioSpec = AudioSpec(),
    /** efek gambar non-destruktif (mask, key warna, mesh warp). null = tidak ada efek (lihat Fx.kt). Hanya bermakna untuk media gambar / video. */
    val fx: FxSpec? = null,
    /** tumpukan efek (lihat Effects.kt): klip media / teks / shape / group. Proyek lama: kosong. */
    val efx: List<Effect> = emptyList(),
    /** blend mode (id dari BLEND_MODES, lihat Blend.kt). Klip / group dirender dulu, baru di-blend dengan isi di bawahnya. Proyek lama: "normal". */
    val bm: String = "normal",
    /** reverse / freeze / kurva kecepatan (lihat TimeMap.kt). null = klip lama: sumber = inn + tl * speed. */
    val tm: TimeSpec? = null,
    /** parenting antar layer (lihat Parenting.kt). null = berdiri sendiri. */
    val par: ParentLink? = null,
    /* ---- Template System (lihat Template.kt). Default TIDAK ditulis ke JSON, jadi proyek lama identik. ---- */
    /** klip media (foto / video): potongan-potongan dari SATU sumber media berbagi slotId, dan diganti bersamaan. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val slotId: String? = null,
    /** layer teks / shape: layer bertumpuk (isi, outline, bayangan) berbagi textSlotId, dan teksnya diganti sekaligus. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val textSlotId: String? = null,
    /** pan / zoom manual user di dalam bingkai media; tidak menyentuh animasi ([base] + [kf]). */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val baseOffset: MediaOffset? = null,
    /** preset gerak masuk / keluar / ulang (lihat MotionFx.kt). null = tidak ada. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val mo: MotionSpec? = null,
)
/** LEGACY (format lama): group struktur. Hanya dibaca oleh migrasi ([migrateLegacyGroups]); selalu kosong di model hidup. */
@Serializable data class Grp(
    val id: String, val name: String, val parent: String? = null, val base: Base = Base(),
    val kf: Map<String, List<Kf>> = emptyMap(), val ax: Double = 0.0, val ay: Double = 0.0,
    val hidden: Boolean = false, val locked: Boolean = false,
)
@Serializable data class Track(val id: String, val clips: List<Clip>)
@Serializable data class CanvasSpec(val w: Int, val h: Int, val rid: String, val rw: Int, val rh: Int, val bg: Int = 0xFF101010.toInt())
@kotlin.OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable data class Project(val id: String, val name: String, val canvas: CanvasSpec, val fps: Int = 30, val tracks: List<Track> = emptyList(), val ts: Long, /** LEGACY: selalu kosong setelah migrasi */ val groups: List<Grp> = emptyList(),
    /** penanda timeline (waktu GLOBAL, dtk, terurut; selalu jatuh di batas frame). Tidak memengaruhi render / export. */
    val markers: List<Double> = emptyList(),
    /** macro slider template: pengali amplitudo keyframe / intensitas efek, diterapkan saat render (lihat Template.kt). null = tidak ada. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val controls: List<MacroControl>? = null)
@Serializable data class Asset(val id: String, val name: String, val kind: String, val path: String? = null, val thumb: String? = null, val dur: Double = 3.0, val w: Int = 0, val h: Int = 0, val hue: Int = 0)

data class Settings(
    val theme: String = "system" /* system | light | dim (dark, bukan hitam pekat) | amoled */, val motion: String = "expressive", val snap: Boolean = true,
    val guides: Boolean = true, val haptics: Boolean = true, val fps: Int = 60, val loop: Boolean = false,
)

fun uid(p: String) = p + UUID.randomUUID().toString().take(6)

const val GROUP = "group"
/** guard kedalaman group bersarang */
const val MAX_DEPTH = 16
val Clip.isGroup: Boolean get() = type == GROUP
/** panjang timeline dalam sebuah group = ujung anak terjauh */
fun Clip.innerDur(): Double = children.maxOfOrNull { t -> t.clips.maxOfOrNull { it.start + it.dur } ?: 0.0 } ?: 0.0

/* ================= audio: klip hanya-suara, gain, nada ================= */

/** Klip audio murni (file audio, rekaman suara, atau audio hasil ekstrak): tidak punya gambar, tidak dirender di stage. */
val Clip.isAudioOnly: Boolean get() = type == "media" && m?.kind == "audio"
/** Klip yang menghasilkan suara (video atau audio). */
val Clip.hasSound: Boolean get() = type == "media" && (m?.kind == "video" || m?.kind == "audio")

private fun fadeShape(u: Double): Double = sin(u.coerceIn(0.0, 1.0) * PI / 2)   // daya sama: tidak ada "lubang" volume di tengah fade

/** Gain akhir (0..2) klip di waktu lokal tl: volume dasar / keyframe x fade in x fade out; mute = 0. Dipakai mixer, export, dan gambar gelombang. */
fun clipGain(c: Clip, tl: Double): Double {
    if (c.au.mute) return 0.0
    var g = evalProp(c, "v", tl).coerceAtLeast(0.0)
    val d = c.dur
    val fi = c.au.fi.coerceIn(0.0, d); val fo = c.au.fo.coerceIn(0.0, d)
    if (fi > 1e-3 && tl < fi) g *= fadeShape(tl / fi)
    if (fo > 1e-3 && tl > d - fo) g *= fadeShape((d - tl) / fo)
    return g
}

/** Rasio nada akhir terhadap sumber: semiton, dan (mode kaset, keep = false) ikut speed. */
fun pitchRatio(c: Clip): Double {
    val semi = 2.0.pow(c.au.pit.coerceIn(-12.0, 12.0) / 12.0)
    return if (c.au.keep) semi else semi * c.speed
}

/* ================= colors (hanya untuk palet konten/sample, BUKAN tema) ================= */

fun oklch(l: Double, c: Double, hDeg: Double): Int {
    val hr = Math.toRadians(hDeg); val a = c * cos(hr); val b = c * sin(hr)
    val l_ = l + .3963377774 * a + .2158037573 * b
    val m_ = l - .1055613458 * a - .0638541728 * b
    val s_ = l - .0894841775 * a - 1.2914855480 * b
    val l3 = l_ * l_ * l_; val m3 = m_ * m_ * m_; val s3 = s_ * s_ * s_
    val r = 4.0767416621 * l3 - 3.3077115913 * m3 + .2309699292 * s3
    val g = -1.2684380046 * l3 + 2.6097574011 * m3 - .3413193965 * s3
    val bl = -.0041960863 * l3 - .7034186147 * m3 + 1.7076147010 * s3
    fun gm(x: Double): Int { val v = if (x <= .0031308) 12.92 * x else 1.055 * x.coerceAtLeast(0.0).pow(1 / 2.4) - .055; return (v.coerceIn(0.0, 1.0) * 255).roundToInt() }
    return (0xFF shl 24) or (gm(r) shl 16) or (gm(g) shl 8) or gm(bl)
}

val PAL: List<Int> = listOf(
    oklch(.72, .19, 25.0), oklch(.82, .16, 75.0), oklch(.88, .17, 110.0), oklch(.78, .17, 150.0), oklch(.78, .12, 200.0),
    oklch(.68, .17, 255.0), oklch(.66, .2, 295.0), oklch(.76, .19, 345.0), 0xFFFFFFFF.toInt(), 0xFF141414.toInt(),
)

/* ================= shapes (rumus polar dari JS) ================= */

class ShapeDef(val name: String, val build: (Path) -> Unit, val starStroke: Boolean = false)

const val NULL_SHAPE = "null"

private fun polar(n: Int, fn: (Double) -> Double): (Path) -> Unit = { p ->
    for (i in 0 until n) {
        val a = i.toDouble() / n * PI * 2; val r = fn(a)
        val x = (cos(a) * r).toFloat(); val y = (sin(a) * r).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
}
private val heartFn: (Path) -> Unit = { p ->
    for (i in 0 until 90) {
        val t = i / 90.0 * PI * 2
        val x = (16 * sin(t).pow(3) * 2.7).toFloat()
        val y = (-(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) * 2.7 + 4).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
}
private val starFn: (Path) -> Unit = { p ->
    for (i in 0 until 10) {
        val a = -PI / 2 + i * PI / 5; val r = if (i % 2 == 1) 19.0 else 44.0
        val x = (cos(a) * r).toFloat(); val y = (sin(a) * r).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
}
val SHAPES: Map<String, ShapeDef> = linkedMapOf(
    "square" to ShapeDef("Square", { it.addRoundRect(-42f, -42f, 42f, 42f, 14f, 14f, Path.Direction.CW) }),
    "circle" to ShapeDef("Circle", { it.addCircle(0f, 0f, 44f, Path.Direction.CW) }),
    "cookie" to ShapeDef("Cookie", polar(110) { a -> 38 + 5 * cos(9 * a) }),
    "sunny" to ShapeDef("Sunny", polar(110) { a -> 35 + 9 * abs(cos(4 * a)).pow(.55) }),
    "flower" to ShapeDef("Flower", polar(110) { a -> 26 + 19 * abs(cos(2.5 * a)) }),
    "heart" to ShapeDef("Heart", heartFn),
    "star" to ShapeDef("Star", starFn, starStroke = true),
    "pill" to ShapeDef("Pill", { it.addRoundRect(-46f, -24f, 46f, 24f, 24f, 24f, Path.Direction.CW) }),
    // shape titik vektor (diedit user): bentuknya dibangun dari ShapeExt.vp, bukan dari builder ini (hanya penampung supaya SHAPES[k] tidak null)
    "path" to ShapeDef("Path", { it.addCircle(0f, 0f, 44f, Path.Direction.CW) }),
    // null object: opasitas dipaksa 0 di renderFrame; bentuk ini hanya memberi kotak seleksi di stage
    NULL_SHAPE to ShapeDef("Null object", { it.addRect(-40f, -40f, 40f, 40f, Path.Direction.CW) }),
)
/** Shape preset yang boleh dipilih user di picker (tanpa "path": itu hasil Edit points). */
val PRESET_SHAPES: List<String> = SHAPES.keys.filter { it != "path" && it != NULL_SHAPE }
val LOADER_FNS: List<(Double) -> Double> = listOf(
    { a -> 38 + 5 * cos(9 * a) }, { a -> 26 + 19 * abs(cos(2.5 * a)) },
    { a -> 35 + 9 * abs(cos(4 * a)).pow(.55) }, { a -> 37 + 7 * cos(6 * a) },
)

/* ================= ratios & canvas ================= */

data class Ratio(val id: String, val w: Int, val h: Int, val n: String, val u: String)
val RATIOS = listOf(
    Ratio("9:16", 9, 16, "Vertical", "Reels"), Ratio("16:9", 16, 9, "Landscape", "YouTube"), Ratio("1:1", 1, 1, "Square", "Posts"),
    Ratio("4:5", 4, 5, "Portrait", "Feed"), Ratio("3:4", 3, 4, "Classic", "Photos"), Ratio("4:3", 4, 3, "Standard", "Slides"),
    Ratio("21:9", 21, 9, "Cinema", "Wide"), Ratio("2:3", 2, 3, "Tall", "Pins"),
)
fun canvasSize(rw: Int, rh: Int) = if (rw >= rh) 1000 to (1000.0 * rh / rw).roundToInt() else (1000.0 * rw / rh).roundToInt() to 1000
fun pxDims(rw: Int, rh: Int, s: Int = 1080): Pair<Int, Int> {
    fun ev(n: Double) = ((n / 2).roundToInt() * 2)
    return if (rw >= rh) ev(s.toDouble() * rw / rh) to s else s to ev(s.toDouble() * rh / rw)
}

/* ================= easing / eval (port apa adanya) ================= */

fun bez(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
    if (x <= 0) return 0.0; if (x >= 1) return 1.0
    // titik kontrol di diagonal (mis. Linear 0,0,1,1) = identitas: eksak (solver di bawah berhenti di 1e-5) dan tanpa iterasi, penting untuk key rapat hasil rekaman
    if (x1 == y1 && x2 == y2) return x
    var lo = 0.0; var hi = 1.0; var t = x
    for (i in 0 until 22) {
        val cx = 3 * (1 - t) * (1 - t) * t * x1 + 3 * (1 - t) * t * t * x2 + t * t * t
        if (abs(cx - x) < 1e-5) break
        if (cx < x) lo = t else hi = t
        t = (lo + hi) / 2
    }
    return 3 * (1 - t) * (1 - t) * t * y1 + 3 * (1 - t) * t * t * y2 + t * t * t
}

fun evalEase(e: Ease?, u0: Double): Double {
    val u = u0.coerceIn(0.0, 1.0)
    if (e == null || e.t == "bezier") { val p = e?.p ?: E_STD; return bez(p[0], p[1], p[2], p[3], u) }
    when (e.t) {
        "hold" -> return if (u >= 1) 1.0 else 0.0
        "elastic" -> {
            if (u <= 0) return 0.0; if (u >= 1) return 1.0
            return 2.0.pow(-10 * u) * sin((u * 10 - .75) * 2 * PI / 3) + 1
        }
        "elastic2" -> {
            if (u <= 0) return 0.0; if (u >= 1) return 1.0
            val per = .15 + e.z * .5
            return 2.0.pow(-10 * u) * sin((u - per / 4) * 2 * PI / per) + 1
        }
        "relastic" -> return 1 - evalEase(e.copy(t = "elastic2"), 1 - u)
        "bounce" -> {
            val n = 7.5625; val d = 2.75; var x = u
            if (x < 1 / d) return n * x * x
            if (x < 2 / d) { x -= 1.5 / d; return n * x * x + .75 }
            if (x < 2.5 / d) { x -= 2.25 / d; return n * x * x + .9375 }
            x -= 2.625 / d; return n * x * x + .984375
        }
        "spring" -> {
            val z = e.z.coerceIn(.12, .95); if (u >= 1) return 1.0
            val w = ln(1 / .004) / z; val wd = w * sqrt(1 - z * z)
            return 1 - exp(-z * w * u) * (cos(wd * u) + (z * w / wd) * sin(wd * u))
        }
    }
    return u
}

fun baseOf(c: Clip, k: String): Double = when (k) {
    "x" -> c.base.x; "y" -> c.base.y; "s" -> c.base.s; "r" -> c.base.r; "o" -> c.base.o
    "ar" -> c.base.ar; "skx" -> c.base.skx; "sky" -> c.base.sky
    "ts" -> c.tx?.size ?: 0.0; "tw" -> c.tx?.weight ?: 0.0; "ss" -> c.sh?.size ?: 0.0; "sw" -> c.sh?.sw ?: 0.0
    "cl" -> c.m?.cl ?: 0.0; "ct" -> c.m?.ct ?: 0.0; "cr" -> c.m?.cr ?: 0.0; "cb" -> c.m?.cb ?: 0.0; "cq" -> c.m?.cq ?: 0.0
    "v" -> c.au.vol
    else -> if (isEfxKey(k)) efxBase(c, k) else if (isStyleKey(k)) styleBase(c, k) else fxBase(c, k)
}

fun evalProp(c: Clip, k: String, tl: Double): Double {
    val a = c.kf[k]; if (a.isNullOrEmpty()) return if (isPenKey(k)) penBase(c, k) else baseOf(c, k)
    if (tl <= a[0].t) return a[0].v
    val last = a.last(); if (tl >= last.t) return last.v
    // key terakhir dengan t <= tl (pencarian biner): rekaman gerak bisa menghasilkan ribuan key per properti, dan ini dipanggil tiap properti tiap frame
    var lo = 0; var hi = a.size - 2
    while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (tl >= a[mid].t) lo = mid else hi = mid - 1 }
    val p = a[lo]; val q = a[lo + 1]; val u = (tl - p.t) / (q.t - p.t)
    return p.v + (q.v - p.v) * evalEase(p.ease, u)
}

data class Props(val x: Double, val y: Double, val s: Double, val r: Double, val o: Double, val ar: Double = 1.0, val skx: Double = 0.0, val sky: Double = 0.0)
fun propsAt(c: Clip, tl: Double) = Props(evalProp(c, "x", tl), evalProp(c, "y", tl), evalProp(c, "s", tl), evalProp(c, "r", tl), evalProp(c, "o", tl),
    evalProp(c, "ar", tl), evalProp(c, "skx", tl), evalProp(c, "sky", tl))

val KP = listOf("x", "y", "s", "r", "o")
/** Regangan & skew: keyable seperti KP, tetapi default-nya netral sehingga klip lama tidak punya key baru sampai disentuh. */
val KS = listOf("ar", "skx", "sky")
/** Properti crop (kiri, atas, kanan, bawah, sudut): keyable, jadi crop bisa dianimasikan seperti x/y/s/r/o. */
val CK = listOf("cl", "ct", "cr", "cb", "cq")
fun xpFor(c: Clip) = when (c.type) {
    "text" -> listOf("ts", "tw") + styleKeys(c)
    "shape" -> (if (c.sh?.ext == null) listOf("ss", "sw") else listOf("ss")) + styleKeys(c)
    "media" -> when (c.m?.kind) { null -> emptyList(); "audio" -> listOf("v"); "video" -> CK + fxKeys(c) + "v"; else -> CK + fxKeys(c) }
    else -> emptyList()
}
/** Klip audio murni hanya punya satu properti animasi: volume ("v"). Klip lain: transform + ekstra (+ volume untuk video). */
fun keyedProps(c: Clip) = if (c.isAudioOnly) xpFor(c) else KP + KS + xpFor(c) + efxKeys(c)
fun valOf(c: Clip, k: String, tl: Double) = evalProp(c, k, tl)

fun setBase(c: Clip, k: String, v: Double): Clip = if (isPenKey(k)) penSetBase(c, k, v) else when (k) {
    "x" -> c.copy(base = c.base.copy(x = v)); "y" -> c.copy(base = c.base.copy(y = v))
    "s" -> c.copy(base = c.base.copy(s = v)); "r" -> c.copy(base = c.base.copy(r = v)); "o" -> c.copy(base = c.base.copy(o = v))
    "ar" -> c.copy(base = c.base.copy(ar = v)); "skx" -> c.copy(base = c.base.copy(skx = v)); "sky" -> c.copy(base = c.base.copy(sky = v))
    "ts" -> c.copy(tx = c.tx?.copy(size = v)); "tw" -> c.copy(tx = c.tx?.copy(weight = v))
    "ss" -> c.copy(sh = c.sh?.copy(size = v)); "sw" -> c.copy(sh = c.sh?.copy(sw = v))
    "cl" -> c.copy(m = c.m?.copy(cl = v)); "ct" -> c.copy(m = c.m?.copy(ct = v)); "cr" -> c.copy(m = c.m?.copy(cr = v))
    "cb" -> c.copy(m = c.m?.copy(cb = v)); "cq" -> c.copy(m = c.m?.copy(cq = v))
    "v" -> c.copy(au = c.au.copy(vol = v))
    else -> if (isEfxKey(k)) efxSetBase(c, k, v) else if (isStyleKey(k)) styleSetBase(c, k, v) else fxSetBase(c, k, v)
}

fun r3(v: Double) = (v * 1000).roundToInt() / 1000.0

/**
 * Toleransi "satu keyframe" (detik): dua waktu yang selisihnya di bawah ini dianggap key yang sama (tambah/hapus/perbarui di playhead,
 * indikator "playhead di atas key", deteksi segmen kurva). Sama dengan SETENGAH FRAME proyek (setFps), tidak bergantung pada zoom timeline:
 * satu frame = satu key, jadi key yang berdekatan tetap terpisah di zoom berapa pun dan hasil edit selalu sama.
 */
object KfTol {
    @JvmField var eps = .04
    /** fps proyek yang sedang dibuka. Satuan "key yang sama" = satu frame, jadi hasil edit IDENTIK di semua zoom. */
    @JvmField var fps = 30
    /** jarak minimal antar-key (dtk) = satu frame (dulu .05 dtk tetap: key tidak bisa dirapatkan, drag terpental dari grid frame) */
    @JvmField var gap = 1.0 / 30
    /** Setengah frame: dua waktu dalam satu frame = key yang sama. Dua key yang berjarak >= 1 frame selalu terpisah (gap > 2 * eps tidak diperlukan: gap = 2 * eps). */
    fun setFps(f: Int) { val v = f.coerceIn(1, 240); fps = v; eps = (0.5 / v).coerceIn(.002, .04); gap = 1.0 / v }
    /**
     * Dulu eps mengecil/membesar mengikuti zoom (6 px): zoom-out membuat key sejauh 40 ms (1-2 frame) dianggap key yang sama, sehingga auto-keyframe
     * memperbarui key lama alih-alih membuat key di playhead (animasi "melenceng"), dan hasil yang sama berbeda tergantung zoom. Sekarang zoom tidak berpengaruh.
     */
    @Suppress("UNUSED_PARAMETER") fun forPps(ppsDp: Float) { }
    /** true selama playback: mengubah properti klip armed saat diputar = MEREKAM gerak (key di grid frame, segmen linear). Diatur EditorState.playing. */
    @JvmField var live = false
    /** klip yang disentuh saat merekam; dirapikan (simplifyLive) begitu playback berhenti */
    @JvmField val touched = HashSet<String>()
    /** sampel rekaman terakhir per "klipId/properti": (waktu global, nilai). Dikosongkan tiap playback mulai / berhenti. */
    @JvmField val samples = HashMap<String, Pair<Double, Double>>()
}

/** Kurva antar-key hasil rekaman gerak: linear murni (bezier 0,0,1,1 = identitas). */
val LIVE_EASE = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
/** key rekaman dianggap satu rangkaian bila berjarak <= ini (dtk) */
const val LIVE_GAP = 0.2
/**
 * Resolusi waktu keyframe (grid, toleransi, rekam gerak) tidak pernah lebih kasar dari ini, berapa pun fps proyek. Render & export memakai waktu kontinu,
 * jadi fps proyek hanya grid penyuntingan: proyek 30 fps yang diekspor 60 fps dulu bergerak dengan langkah 33 ms (terasa patah); sekarang 16,7 ms.
 */
const val KEY_GRID_MIN_FPS = 60

/** waktu key rekaman: titik terdekat di grid frame PROYEK (global, bukan relatif klip), lalu relatif ke klip. */
fun liveKeyTime(tNow: Double, start: Double, dur: Double): Double {
    val f = KfTol.fps.coerceAtLeast(1).toDouble()
    val g = Math.round(tNow * f) / f
    return r3((g - start).coerceIn(0.0, dur))
}

fun upsertKf(c: Clip, k: String, t: Double, v: Double, live: Boolean = false): Clip {
    val a = (c.kf[k] ?: emptyList()).toMutableList()
    val i = a.indexOfFirst { abs(it.t - t) < KfTol.eps }
    if (i >= 0) a[i] = a[i].copy(v = v) else {
        val eps = KfTol.eps; val li = a.indexOfLast { it.t < t - eps }; val left = a.getOrNull(li); val hasRight = a.any { it.t > t + eps }
        if (live) {
            // MEREKAM gerak: kurva bawaan (ease in-out, kecepatan nol di tiap key) pada key yang rapat membuat gerak berhenti-jalan tiap frame:
            // terlihat patah, tertinggal dari gerakan jari, dan di export (sampel tepat di grid waktu) berpola / berdenyut. Segmen rapat dibuat linear.
            if (left != null && t - left.t <= LIVE_GAP && left.ease != LIVE_EASE) a[li] = left.copy(ease = LIVE_EASE)
            a.add(Kf(r3(t), v, LIVE_EASE))
        } else {
            // key baru DI ANTARA dua key (membelah segmen) mewarisi kurva key kirinya, supaya separuh kanan tidak diam-diam kembali ke kurva bawaan
            a.add(Kf(r3(t), v, if (left != null && hasRight) left.ease else Ease()))
        }
        a.sortBy { it.t }
    }
    return c.copy(kf = c.kf + (k to a))
}

/** Tombol Keyframe (pemicu manual): pasang satu key di waktu ini untuk semua properti (tanpa key tersembunyi di detik 0). Setelah ada key, klip "armed" dan perubahan berikutnya auto-key (lihat setPropAt). */
fun keyAll(c0: Clip, tl2: Double): Clip {
    var c = c0; val t = r3(tl2.coerceIn(0.0, c.dur))
    keyedProps(c).forEach { k -> c = upsertKf(c, k, t, valOf(c, k, t)) }
    return c
}

/* ---------- auto-keyframe ---------- */

/** "Armed" = klip punya >= 1 keyframe di properti keyable mana pun. Diturunkan dari data (tanpa state tersimpan): hapus key terakhir -> otomatis tidak armed. */
fun isArmed(c: Clip): Boolean = keyedProps(c).any { !c.kf[it].isNullOrEmpty() }
fun isKeyable(c: Clip, k: String): Boolean = k in keyedProps(c)

/** true bila perubahan properti ini HARUS ditolak: klip armed, properti keyable, tetapi playhead di luar rentang klip. */
fun autoKeyBlocked(c: Clip, k: String, tNow: Double): Boolean {
    if (!isArmed(c) || !isKeyable(c, k)) return false
    val tl = tNow - c.start
    return tl < -.001 || tl > c.dur + .001
}

/** Pasang key "snapshot" di waktu lokal t untuk SEMUA properti yang belum punya key di t (nilai yang sedang berlaku). Key yang sudah ada tidak disentuh. */
private fun snapshotKeys(c0: Clip, t: Double, live: Boolean = false): Clip {
    var c = c0
    for (k in keyedProps(c0)) if (kfNear(c, k, t) < 0) c = upsertKf(c, k, t, valOf(c, k, t), live)
    return c
}

/**
 * SATU fungsi murni untuk semua jalur ubah-nilai (stage, inspektur, multi-select, group):
 *  - properti non-keyable, atau klip belum armed (belum punya key sama sekali) -> ubah nilai dasar (base), tidak ada key;
 *  - klip armed + properti keyable -> auto-keyframe di playhead:
 *      sudah ada key di t (toleransi KfTol.eps (default .04 dtk, mengecil saat zoom-in), sama dengan upsertKf) -> perbarui key itu;
 *      belum ada -> buat snapshot di t untuk semua keyedProps (nilai yang berlaku), lalu terapkan perubahan.
 *  - klip armed tapi playhead di luar rentang klip -> klip dikembalikan apa adanya (pemanggil memberi toast; lihat autoKeyBlocked).
 * Satu gestur = satu key: update berikutnya di playhead yang sama menemukan key tadi dan hanya memperbaruinya.
 */
fun setPropAt(c: Clip, k: String, v: Double, tNow: Double): Clip {
    if (!isKeyable(c, k) || !isArmed(c)) return setBase(c, k, v)
    val tl = tNow - c.start
    if (tl < -.001 || tl > c.dur + .001) return c
    val live = KfTol.live
    val t = if (live) liveKeyTime(tNow, c.start, c.dur) else r3(tl.coerceIn(0.0, c.dur))
    if (live) KfTol.touched.add(c.id)
    val seeded = seedKeys(c, k)
    val base = if (kfNear(seeded, k, t) >= 0) seeded else snapshotKeys(seeded, t, live)
    return upsertKf(base, k, t, if (live) liveValue(base, k, t, tNow, v) else v, live)
}

/**
 * Nilai key rekaman di titik grid: diinterpolasi dari dua sampel yang mengapitnya. Dulu "sampel terakhir menang": nilai diambil sampai setengah
 * frame SESUDAH waktu key, dengan selisih yang berubah-ubah, sehingga gerak rekaman bergetar dan key tidak bisa dipangkas.
 */
private fun liveValue(c: Clip, k: String, t: Double, tNow: Double, v: Double): Double {
    val (t0, v0) = KfTol.samples.put("${c.id}/$k", tNow to v) ?: return v
    val f = KfTol.fps.coerceAtLeast(1).toDouble()
    val g = Math.round(tNow * f) / f
    if (tNow <= t0 || tNow - t0 > .1 || g > tNow) return v   // sampel pertama, jeda, atau titik grid belum dilewati
    if (t0 <= g) return v0 + (v - v0) * (g - t0) / (tNow - t0)
    // titik grid ini sudah dilewati sampel sebelumnya: nilainya sudah tepat, jangan ditimpa
    return c.kf[k]?.firstOrNull { abs(it.t - t) < KfTol.eps }?.v ?: v
}

/**
 * Klip armed (mis. proyek lama, atau properti baru seperti crop) yang properti `k`-nya belum punya key sama sekali: pasang key bernilai base di
 * SEMUA waktu key yang sudah ada, supaya perubahan pertama di playhead menjadi animasi yang benar (bukan nilai tetap sejak detik 0).
 */
internal fun seedKeys(c0: Clip, k: String): Clip {
    if (!c0.kf[k].isNullOrEmpty()) return c0
    val b = baseOf(c0, k); var c = c0
    for (t in kfTimes(c0)) c = upsertKf(c, k, t, b)
    return c
}

/**
 * Rapikan hasil rekaman gerak: rangkaian key linear yang rapat (<= LIVE_GAP) dipangkas dengan Ramer-Douglas-Peucker. Segmennya linear, jadi
 * key yang jatuh di garis (dalam toleransi 0,2% rentang nilai) tidak mengubah gerak sama sekali; data turun 70-95% (proyek kecil, tidak
 * membengkak setiap ditempel) dan kurva lebih mudah disunting. Key buatan tangan (jarang / bukan linear) tidak disentuh.
 */
fun simplifyLive(c: Clip): Clip {
    var out = c.kf
    for ((k, a) in c.kf) {
        if (a.size < 6) continue
        val keep = BooleanArray(a.size) { true }
        var i = 0
        while (i < a.size - 1) {
            var j = i
            while (j < a.size - 1 && a[j].ease == LIVE_EASE && a[j + 1].t - a[j].t <= LIVE_GAP) j++
            if (j - i >= 5) {
                var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
                for (m in i..j) { lo = min(lo, a[m].v); hi = max(hi, a[m].v) }
                val fl = keyFloor(k)
                rdpKeep(a, i, j, max((hi - lo) * .002, fl), keep)
            }
            i = if (j == i) i + 1 else j
        }
        if (keep.any { !it }) out = out + (k to a.filterIndexed { idx, _ -> keep[idx] })
    }
    return if (out === c.kf) c else c.copy(kf = out)
}

private fun keyFloor(k: String): Double = when (k) { "r" -> .02; "s" -> .0002; "o" -> .001; else -> 1e-4 }

/** Jumlah key terbanyak pada satu properti klip (untuk menampilkan aksi "Tidy keys" hanya bila perlu). */
fun denseKeyCount(c: Clip): Int = c.kf.values.maxOfOrNull { it.size } ?: 0

/**
 * Rapikan key LAMA yang rapat dengan kurva bawaan (mis. hasil rekaman gerak sebelum key rekaman dibuat linear): tiap rangkaian rapat (jarak <= LIVE_GAP,
 * minimal 8 key) dicuplik dari KURVA ASLINYA di grid frame, dipangkas dengan RDP (toleransi 0,5% rentang nilai), dan hasilnya key linear. Gerak hampir sama,
 * key turun jauh, dan tidak ada lagi berhenti-jalan di tiap key. Titik awal / akhir rangkaian tetap key asli; key jarang (buatan tangan) tidak disentuh.
 */
fun tidyClipKeys(c: Clip): Clip {
    var out = c.kf
    val f = KfTol.fps.coerceAtLeast(1).toDouble()
    for ((k, a) in c.kf) {
        if (a.size < 8) continue
        val res = ArrayList<Kf>(a.size)
        var changed = false
        var i = 0
        while (i < a.size) {
            var j = i
            while (j < a.size - 1 && a[j + 1].t - a[j].t <= LIVE_GAP) j++
            if (j - i >= 7) {
                val t0 = a[i].t; val t1 = a[j].t
                val n = max(2, Math.ceil((t1 - t0) * f).toInt() + 1)
                val smp = ArrayList<Kf>(n)
                for (q in 0 until n) { val t = if (q == n - 1) t1 else t0 + q / f; smp.add(Kf(t, evalProp(c, k, t), LIVE_EASE)) }
                smp[0] = a[i].copy(ease = LIVE_EASE); smp[n - 1] = a[j]
                var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
                for (sm in smp) { lo = min(lo, sm.v); hi = max(hi, sm.v) }
                val keep = BooleanArray(n) { true }
                rdpKeep(smp, 0, n - 1, max((hi - lo) * .005, keyFloor(k)), keep)
                for (q in 0 until n) if (keep[q]) res.add(smp[q])
                changed = true
            } else for (q in i..j) res.add(a[q])
            i = j + 1
        }
        if (changed) out = out + (k to res)
    }
    return if (out === c.kf) c else c.copy(kf = out)
}

private fun rdpKeep(a: List<Kf>, lo: Int, hi: Int, tol: Double, keep: BooleanArray) {
    for (m in lo + 1 until hi) keep[m] = false
    val st = ArrayDeque<IntArray>(); st.addLast(intArrayOf(lo, hi))
    while (st.isNotEmpty()) {
        val seg = st.removeLast(); val s0 = seg[0]; val e0 = seg[1]
        if (e0 - s0 < 2) continue
        val p = a[s0]; val q = a[e0]; var worst = -1.0; var wi = -1
        for (m in s0 + 1 until e0) {
            val u = (a[m].t - p.t) / (q.t - p.t)
            val d = abs(a[m].v - (p.v + (q.v - p.v) * u))
            if (d > worst) { worst = d; wi = m }
        }
        if (worst > tol && wi >= 0) { keep[wi] = true; st.addLast(intArrayOf(s0, wi)); st.addLast(intArrayOf(wi, e0)) }
    }
}

fun kfNear(c: Clip, k: String, tl: Double) = (c.kf[k] ?: emptyList()).indexOfFirst { abs(it.t - tl) < KfTol.eps }

fun toggleKeyProp(c: Clip, k: String, tl2: Double): Clip {
    val a = (c.kf[k] ?: emptyList()).toMutableList(); val i = kfNear(c, k, tl2)
    return if (i >= 0) { val v = a[i].v; a.removeAt(i); val cc = c.copy(kf = c.kf + (k to a)); if (a.isEmpty()) setBase(cc, k, v) else cc }
    else upsertKf(c, k, tl2.coerceIn(0.0, c.dur), valOf(c, k, tl2))
}

fun keyHere(c0: Clip, tNow: Double): Clip {
    val t = (tNow - c0.start).coerceIn(0.0, c0.dur)
    val k0 = keyedProps(c0).first()
    if (!c0.kf[k0].isNullOrEmpty() && c0.kf[k0]!!.any { abs(it.t - t) < KfTol.eps }) {
        var c = c0
        keyedProps(c0).forEach { k ->
            val a = (c.kf[k] ?: emptyList()).toMutableList(); val i = a.indexOfFirst { abs(it.t - t) < KfTol.eps }
            if (i >= 0) { val v = a[i].v; a.removeAt(i); c = c.copy(kf = c.kf + (k to a)); if (a.isEmpty()) c = setBase(c, k, v) }
        }
        return c
    }
    return keyAll(c0, t)
}

/** Cache hasil [kfTimes] per IDENTITAS peta `kf` (Clip.copy yang tidak menyentuh kf memakai peta yang sama). Rekaman gerak = puluhan ribu key per klip; dulu daftar waktu
 *  dibangun ulang (flatten + distinct + sort kotak) tiap dock / navigasi / hit-test dirender. */
private class KfTimesEntry(val kf: Map<String, List<Kf>>, val ts: List<Double>)
private val kfTimesCache = arrayOfNulls<KfTimesEntry>(8)
private var kfTimesNext = 0

/** Semua waktu key (lokal klip), urut & unik, TERMASUK key yang jatuh di luar 0..dur (tersimpan setelah trim; muncul lagi bila klip dipanjangkan). Hasilnya dipakai bersama: jangan diubah. */
fun kfTimes(c: Clip): List<Double> {
    val kf = c.kf
    if (kf.isEmpty()) return emptyList()
    synchronized(kfTimesCache) { for (e in kfTimesCache) if (e != null && e.kf === kf) return e.ts }
    var n = 0
    for (l in kf.values) n += l.size
    val arr = DoubleArray(n); var i = 0
    for (l in kf.values) for (k in l) arr[i++] = r3(k.t)
    java.util.Arrays.sort(arr)   // primitif: jauh lebih cepat dari mengurutkan List<Double>
    var m = 0
    for (j in 0 until n) if (m == 0 || arr[j] != arr[m - 1]) arr[m++] = arr[j]
    val out = ArrayList<Double>(m)
    for (j in 0 until m) out.add(arr[j])
    synchronized(kfTimesCache) { kfTimesCache[kfTimesNext] = KfTimesEntry(kf, out); kfTimesNext = (kfTimesNext + 1) and 7 }
    return out
}

/** Waktu key dalam [lo, hi] (inklusif). Pencarian biner pada daftar urut: murah untuk jendela kecil walau key-nya puluhan ribu. */
fun kfTimesBetween(c: Clip, lo: Double, hi: Double): List<Double> {
    val ts = kfTimes(c)
    var a = 0; var b = ts.size
    while (a < b) { val mid = (a + b) ushr 1; if (ts[mid] < lo) a = mid + 1 else b = mid }
    val from = a
    b = ts.size
    while (a < b) { val mid = (a + b) ushr 1; if (ts[mid] <= hi) a = mid + 1 else b = mid }
    return if (from == 0 && a == ts.size) ts else if (from >= a) emptyList() else ts.subList(from, a)
}

/** Hanya key yang terlihat (0..dur): untuk tampilan, hit-test, navigasi prev/next, dan drag. */
fun kfTimesVisible(c: Clip): List<Double> = kfTimesBetween(c, -.0015, c.dur + .0015)

/** Geser waktu lokal semua key sebesar d detik (urutan terjaga). Dipakai trim kiri: d = startLama - startBaru -> waktu ABSOLUT key tidak berubah. */
fun shiftKf(kf: Map<String, List<Kf>>, d: Double): Map<String, List<Kf>> =
    if (abs(d) < 1e-9) kf else kf.mapValues { (_, l) -> l.map { it.copy(t = r3(it.t + d)) } }

/**
 * Batas geser aman untuk sekelompok key (waktu `ts`): tetap di dalam klip dan TIDAK melewati / menimpa key lain
 * (jarak minimal = satu frame, KfTol.gap), jadi urutan key di semua properti selalu terjaga.
 */
fun clampKfDelta(c: Clip, ts: List<Double>, d: Double): Double {
    if (ts.isEmpty()) return 0.0
    val a = ts.min(); val z = ts.max()
    val others = kfTimesVisible(c).filter { o -> ts.none { abs(it - o) < .0015 } }
    val prev = others.lastOrNull { it < a - .0015 }; val next = others.firstOrNull { it > z + .0015 }
    val g = KfTol.gap
    val lo = (prev?.let { it + g } ?: 0.0) - a; val hi = (next?.let { it - g } ?: c.dur) - z
    return if (lo > hi) 0.0 else d.coerceIn(lo, hi)
}

/**
 * Geser `d` yang membuat key pertama (`ts.first()`) mendarat TEPAT di grid frame dan tetap di dalam batas aman [clampKfDelta].
 * Dulu pembulatan ke grid dikerjakan sebelum clamp, jadi clamp (jarak .05 dtk dari key tetangga) memindahkan key keluar dari grid frame.
 */
fun snapKfDeltaToFrame(c: Clip, ts: List<Double>, d: Double, fps: Int): Double {
    if (ts.isEmpty()) return 0.0
    val f = fps.coerceAtLeast(1).toDouble(); val k0 = ts.first()
    val lo = clampKfDelta(c, ts, -1e9); val hi = clampKfDelta(c, ts, 1e9)
    var s = Math.round((k0 + clampKfDelta(c, ts, d)) * f) / f - k0
    if (s < lo - 1e-9) s += Math.ceil((lo - s) * f - 1e-9) / f      // pembulatan keluar batas bawah: maju ke frame berikutnya
    if (s > hi + 1e-9) s -= Math.ceil((s - hi) * f - 1e-9) / f      // keluar batas atas: mundur ke frame sebelumnya
    return if (lo > hi) 0.0 else s.coerceIn(lo, hi)
}

/** Geser semua key yang waktunya ada di `ts` (di semua properti) sebesar `d` detik. Nilai & easing key ikut pindah apa adanya. */
fun moveKfGroup(c: Clip, ts: List<Double>, d: Double): Clip {
    if (abs(d) < 1e-6 || ts.isEmpty()) return c
    return c.copy(kf = c.kf.mapValues { (_, list) ->
        list.map { k -> if (ts.any { abs(it - k.t) < .0015 }) k.copy(t = r3(k.t + d)) else k }.sortedBy { it.t }
    })
}

/* ================= transitions ================= */

sealed interface TrClip
data class Circ(val pct: Double) : TrClip
data class Inset(val top: Double, val right: Double, val bottom: Double, val left: Double, val roundPct: Double) : TrClip
class Fx(var dx: Double = 0.0, var dy: Double = 0.0, var dr: Double = 0.0, var sm: Double = 1.0, var clip: TrClip? = null)

val TRANS = listOf("slide" to "Slide", "push" to "Push", "expand" to "Expand", "iris" to "Iris", "wipe" to "Wipe", "spin" to "Spin", "zoom" to "Zoom")
/** Awalan transisi pustaka gl-transitions (assets/transitions/<nama>.glsl). */
const val GL_TR = "gl:"
fun isKnownTrans(type: String): Boolean = TRANS.any { it.first == type } || (type.startsWith(GL_TR) && type.length > GL_TR.length)
fun transName(type: String?): String = if (type == null) "" else if (type.startsWith(GL_TR)) spacedName(type.removePrefix(GL_TR)) else TRANS.firstOrNull { it.first == type }?.second ?: ""
/** "ZoomWipeLeft" -> "Zoom Wipe Left" */
fun spacedName(s: String): String = s.replace(Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])"), " ")
private fun lerpD(a: Double, b: Double, t: Double) = a + (b - a) * t

fun trFx(type: String, p: Double, role: String, cw: Double): Fx {
    val q = p.coerceIn(0.0, 1.0); val e = bez(.2, 0.0, 0.0, 1.0, q); val o = Fx()
    if (role == "in") when (type) {
        "slide", "push" -> o.dx = (1 - e) * cw
        "iris" -> o.clip = Circ(e * 75)
        "wipe" -> o.clip = Inset(0.0, (1 - e) * 100, 0.0, 0.0, 0.0)
        "expand" -> { val ee = bez(.34, 1.35, .64, 1.0, q); val i = max(0.0, (1 - ee) * 42); o.clip = Inset(i, i, i, i, max(0.0, (1 - ee) * 50)) }
        "spin" -> { o.dr = (1 - e) * -100; o.sm = max(.001, e); o.clip = Circ(e * 75) }
        "zoom" -> { o.sm = lerpD(.3, 1.0, e); o.clip = Circ(e * 75) }
    } else when (type) {
        "slide" -> o.dx = -e * cw * .3
        "push" -> o.dx = -e * cw
        "spin" -> { o.dr = e * 100; o.sm = max(.001, 1 - e * .7) }
        "zoom" -> o.sm = 1 + e * .2
    }
    return o
}

/* ================= project ops (pure) ================= */

fun Project.dur(): Double = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.start + it.dur } ?: 0.0 } ?: 0.0
/** `ti`/`ci` = indeks di baris container; `path` = id group dari akar ke container klip ini (kosong = akar). */
data class Found(val ti: Int, val ci: Int, val c: Clip, val path: List<String> = emptyList())

private fun findIn(rows: List<Track>, id: String, path: List<String>): Found? {
    for (ti in rows.indices) { val cl = rows[ti].clips; for (ci in cl.indices) if (cl[ci].id == id) return Found(ti, ci, cl[ci], path) }
    if (path.size >= MAX_DEPTH) return null
    for (t in rows) for (c in t.clips) if (c.type == GROUP) { val r = findIn(c.children, id, path + c.id); if (r != null) return r }
    return null
}
/** Cari klip (atau group) di level mana pun. */
fun Project.find(id: String): Found? = findIn(tracks, id, emptyList())

/** Baris container untuk scope (daftar id group dari akar). null bila ada group di scope yang sudah tidak ada. */
fun Project.rowsAtOrNull(scope: List<String>): List<Track>? {
    var rows = tracks
    for (id in scope) { rows = rows.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id && it.type == GROUP } }?.children ?: return null }
    return rows
}
fun Project.rowsAt(scope: List<String>): List<Track> = rowsAtOrNull(scope) ?: emptyList()
/** Ganti baris container scope. Scope tak valid -> project apa adanya. */
fun Project.withRowsAt(scope: List<String>, rows: List<Track>): Project {
    if (scope.isEmpty()) return copy(tracks = rows)
    fun go(cur: List<Track>, i: Int): List<Track> = cur.map { t -> t.copy(clips = t.clips.map { c ->
        if (c.id == scope[i] && c.type == GROUP) (if (i == scope.size - 1) c.copy(children = rows) else c.copy(children = go(c.children, i + 1))) else c }) }
    return copy(tracks = go(tracks, 0))
}
/** Group di scope (yang terdalam), atau null untuk akar. */
fun Project.groupAt(scope: List<String>): Clip? = scope.lastOrNull()?.let { find(it)?.c }

private fun mapRows(rows: List<Track>, id: String, f: (Clip) -> Clip): List<Track> = rows.map { t -> t.copy(clips = t.clips.map { c0 ->
    val c = if (c0.id == id) f(c0) else c0
    if (c.type == GROUP && c.children.isNotEmpty()) c.copy(children = mapRows(c.children, id, f)) else c
}) }
/** Ubah satu klip / group di level mana pun. */
fun Project.mapClip(id: String, f: (Clip) -> Clip) = copy(tracks = mapRows(tracks, id, f))
fun adj(a: Clip, b: Clip) = abs(a.start + a.dur - b.start) < .02

/**
 * Posisi baru klip-klip sesudah klip yang ujungnya pindah dari [oldEnd] ke [newEnd] (satu baris, urut start).
 * Rantai yang MENEMPEL ikut maju / mundur; klip yang sudah berjarak tetap di tempat, kecuali tertabrak.
 */
fun rippleStarts(follow: List<Clip>, oldEnd: Double, newEnd: Double): List<Double> {
    var was = oldEnd; var end = newEnd; var attached = true
    return follow.map { o ->
        attached = attached && abs(o.start - was) < .02
        val s = r3(if (attached) end else max(o.start, end))
        was = o.start + o.dur; end = s + o.dur
        s
    }
}

/** Normalisasi satu level (rekursif ke dalam group): urut start, transisi hanya pada sambungan, buang baris kosong & group tanpa anak. */
fun normRows(rows: List<Track>, depth: Int = 0): List<Track> = rows.map { t ->
    val cl0 = t.clips.map { c -> if (c.type == GROUP && depth < MAX_DEPTH) c.copy(children = normRows(c.children, depth + 1)) else c }
        .filter { !(it.type == GROUP && it.children.isEmpty()) }.sortedBy { it.start }
    t.copy(clips = cl0.mapIndexed { i, c ->
        val tr = c.trans
        if (tr == null) c else if (!(i > 0 && adj(cl0[i - 1], c))) c.copy(trans = null)
        else { val mx = min(cl0[i - 1].dur, c.dur); if (tr.dur > mx) c.copy(trans = tr.copy(dur = r3(mx))) else c }
    })
}.filter { it.clips.isNotEmpty() }

fun sortNorm(p: Project): Project = p.copy(tracks = normRows(p.tracks))

/* ================= media: kotak berasio asli + crop ================= */

/** Media berasio ASLI: kotak lokal = rasio file (bukan rasio kanvas). */
fun isNative(m: MediaRef) = m.fit == "native" && m.w > 0 && m.h > 0

/** Kotak lokal media (sebelum skala klip). Native: rasio asli, muat (contain) di kanvas pada skala 100%. Lainnya (sample / format lama): seukuran kanvas. */
fun mediaBox(m: MediaRef, W: Float, H: Float): Pair<Float, Float> {
    if (!isNative(m)) return W to H
    val k = min(W / m.w, H / m.h); return (m.w * k) to (m.h * k)
}

/** Lebar / tinggi minimum bingkai crop (pecahan kotak media). */
const val CROP_MIN = .04

/** Jepit crop supaya bingkai selalu punya luas (kiri+kanan, atas+bawah <= 1 - CROP_MIN). Hasil: [l, t, r, b, q]. */
fun normCrop(l: Double, t: Double, r: Double, b: Double, q: Double): DoubleArray {
    var a = l.coerceIn(0.0, 1 - CROP_MIN); var c = r.coerceIn(0.0, 1 - CROP_MIN)
    if (a + c > 1 - CROP_MIN) { val f = (1 - CROP_MIN) / (a + c); a *= f; c *= f }
    var d = t.coerceIn(0.0, 1 - CROP_MIN); var e = b.coerceIn(0.0, 1 - CROP_MIN)
    if (d + e > 1 - CROP_MIN) { val f = (1 - CROP_MIN) / (d + e); d *= f; e *= f }
    return doubleArrayOf(a, d, c, e, q.coerceIn(0.0, 1.0))
}

/** Crop klip media di waktu lokal tl: [l, t, r, b, q], atau null bila tidak ada crop sama sekali (jalur cepat). */
fun cropAt(c: Clip, tl: Double): DoubleArray? {
    val m = c.m ?: return null; if (m.kind == "audio") return null
    val l = evalProp(c, "cl", tl); val t = evalProp(c, "ct", tl); val r = evalProp(c, "cr", tl); val b = evalProp(c, "cb", tl); val q = evalProp(c, "cq", tl)
    if (l < 1e-4 && t < 1e-4 && r < 1e-4 && b < 1e-4 && q < 1e-4) return null
    return normCrop(l, t, r, b, q)
}

/** Bingkai crop di ruang lokal layer (pusat kotak = 0,0): out = [kiri, atas, kanan, bawah, radius sudut]. cp null = kotak penuh. */
fun cropLocalInto(cp: DoubleArray?, bw: Float, bh: Float, out: FloatArray) {
    if (cp == null) { out[0] = -bw / 2; out[1] = -bh / 2; out[2] = bw / 2; out[3] = bh / 2; out[4] = 0f; return }
    out[0] = -bw / 2 + (cp[0] * bw).toFloat(); out[1] = -bh / 2 + (cp[1] * bh).toFloat()
    out[2] = bw / 2 - (cp[2] * bw).toFloat(); out[3] = bh / 2 - (cp[3] * bh).toFloat()
    out[4] = (cp[4] * min(out[2] - out[0], out[3] - out[1]) / 2).toFloat().coerceAtLeast(0f)
}

private fun anyClip(rows: List<Track>, f: (Clip) -> Boolean): Boolean = rows.any { t -> t.clips.any { c -> f(c) || (c.type == GROUP && anyClip(c.children, f)) } }
private fun legacyMedia(c: Clip): Boolean { val m = c.m; return c.type == "media" && m != null && (m.fit == "cover" || m.fit == "contain") && m.w > 0 && m.h > 0 && m.kind != "sample" }
fun needsMediaMigration(p: Project): Boolean = anyClip(p.tracks, ::legacyMedia)

/**
 * Migrasi sekali: media format lama (kotak = kanvas, fit cover / contain) jadi media berasio asli. Tampilan IDENTIK pada kanvas saat migrasi:
 *  - contain: kotak native = isi, tanpa perubahan lain;
 *  - cover: skala dikali f = kmax/kmin (base + semua key), bagian yang tadinya terpotong kanvas jadi crop simetris, anchor dibagi f.
 */
fun migrateMediaNative(p: Project): Project {
    if (!needsMediaMigration(p)) return p
    val W = p.canvas.w.toDouble(); val H = p.canvas.h.toDouble()
    fun mig(c: Clip): Clip {
        if (c.type == GROUP) return c.copy(children = c.children.map { t -> t.copy(clips = t.clips.map { mig(it) }) })
        if (!legacyMedia(c)) return c
        val m = c.m!!; val kx = W / m.w; val ky = H / m.h; val kmin = min(kx, ky); val kmax = max(kx, ky)
        var out = c.copy(m = m.copy(fit = "native"))
        if (m.fit == "cover" && kmax > kmin * 1.0005) {
            val f = kmax / kmin
            val cw = (1 - W / (m.w * kmax)).coerceAtLeast(0.0) / 2; val ch = (1 - H / (m.h * kmax)).coerceAtLeast(0.0) / 2
            out = out.copy(
                base = out.base.copy(s = out.base.s * f), ax = out.ax / f, ay = out.ay / f,
                kf = if (out.kf.containsKey("s")) out.kf + ("s" to out.kf["s"]!!.map { it.copy(v = it.v * f) }) else out.kf,
                m = out.m!!.copy(cl = cw, cr = cw, ct = ch, cb = ch),
            )
        }
        return out
    }
    return p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.map { mig(it) }) })
}

fun fitsIn(t: Track, c: Clip, s: Double) = t.clips.all { it.id == c.id || s + c.dur <= it.start + .001 || s >= it.start + it.dur - .001 }

fun placeNew(p: Project, c: Clip, mode: String, scope: List<String> = emptyList()): Project {
    val rows = p.rowsAt(scope)
    val idx = rows.indices.toList(); val order = if (mode == "overlay") idx else idx.reversed()
    for (i in order) if (fitsIn(rows[i], c, c.start)) {
        return p.withRowsAt(scope, rows.mapIndexed { j, t -> if (j == i) t.copy(clips = t.clips + c) else t })
    }
    return p.withRowsAt(scope, listOf(Track(uid("t"), listOf(c))) + rows)
}

/* ================= drop klip antar-baris (murni, bekerja pada daftar baris generik) ================= */

/** Zona vertikal jari: tengah sebuah baris (`below` = jari di separuh bawah, menentukan sisi baris baru bila tidak muat) atau batas antar baris (sisipkan di indeks `at`, 0..n). */
sealed interface DZone
data class DRow(val ti: Int, val below: Boolean = false) : DZone
data class DGap(val at: Int) : DZone

/** Keputusan drop. Pratinjau (DropSlot, Lane) dan [dropClip] memakai keputusan yang SAMA. */
sealed interface Drop { val start: Double }
/** mendarat di baris `ti` pada `start` (rentang kosong) */
data class Free(val ti: Int, override val start: Double) : Drop
/** tukar: klip yang tertimpa di baris `ti` pindah ke baris asal pada waktunya sendiri */
data class Swap(val ti: Int, override val start: Double) : Drop
/** baris baru, disisipkan di indeks `at` (sebelum baris yang sekarang berindeks `at`), berisi klip ini saja */
data class NewRow(val at: Int, override val start: Double) : Drop

/** kunci target (jenis + baris) untuk haptik tick saat target pindah; waktu `start` sengaja tidak ikut */
fun Drop.slotKey(): Int = when (this) { is Free -> ti * 4; is Swap -> ti * 4 + 1; is NewRow -> at * 4 + 2 }

/**
 * Jari (`ry` dp, 0 = tepi atas baris pertama; baris i menempati ry in [i*pitch, i*pitch+2*mid]) -> zona. `mid` = setengah tinggi klip.
 * Zona batas antar-baris sempit di antara baris; di atas baris pertama dan di bawah baris terakhir lebih lapang.
 * Histeresis: zona yang sedang aktif sedikit melebar, jadi tidak berkedip di perbatasan.
 */
fun dropZone(ry: Float, n: Int, pitch: Float, prev: DZone?, mid: Float = 26f): DZone {
    if (n <= 0) return DGap(0)
    val sc = (pitch / 60f).coerceIn(.65f, 1f)   // baris pendek: zona sisip ikut menyempit supaya tengah baris tetap mudah dibidik
    val hys = 5f * sc
    fun half(k: Int): Float {
        val base = (if (k == 0 || k == n) 14f else 10f) * sc
        return when {
            prev is DGap && prev.at == k -> base + hys
            prev is DRow && (prev.ti == k || prev.ti == k - 1) -> base - hys
            else -> base
        }
    }
    for (k in 0..n) {
        val b = k * pitch - (pitch / 2f - mid); val h = half(k)   // tengah celah antar baris
        val inside = if (k == 0) ry < b + h else if (k == n) ry > b - h else abs(ry - b) < h
        if (inside) return DGap(k)
    }
    val i = floor(ry / pitch).toInt().coerceIn(0, n - 1)
    val c = i * pitch + mid
    val below = if (prev is DRow && prev.ti == i) (if (prev.below) ry > c - 6f else ry > c + 6f) else ry > c
    return DRow(i, below)
}

private fun overlapsSpan(o: Clip, s: Double, e: Double) = !(e <= o.start + .001 || s >= o.start + o.dur - .001)

/** klip di baris `ti` yang akan tertimpa `clip` bila diletakkan di `start` (tanpa klip itu sendiri) */
fun dropHits(rows: List<Track>, clip: Clip, ti: Int, start: Double): List<Clip> =
    rows.getOrNull(ti)?.clips?.filter { it.id != clip.id && overlapsSpan(it, start, start + clip.dur) } ?: emptyList()

private fun resolveRowDrop(rows: List<Track>, clip: Clip, src: Int, zone: DRow, start: Double): Drop {
    val ti = zone.ti.coerceIn(0, max(0, rows.size - 1))
    val tr = rows.getOrNull(ti) ?: return NewRow(0, start)
    if (fitsIn(tr, clip, start)) return Free(ti, start)
    val beside = NewRow(if (zone.below) ti + 1 else ti, start)
    if (src !in rows.indices || src == ti) return beside
    val hit = dropHits(rows, clip, ti, start)
    val rest = rows[src].clips.filter { it.id != clip.id }
    val fits = hit.all { o -> rest.all { x -> o.start + o.dur <= x.start + .001 || o.start >= x.start + x.dur - .001 } }
    return if (hit.isNotEmpty() && fits) Swap(ti, start) else beside
}

/**
 * SATU-satunya pengambil keputusan drop. `src` = indeks baris asal klip di `rows` (-1 bila klip datang dari luar daftar ini).
 *  - zona batas        -> NewRow (kecuali klip sendirian di baris asal dan batasnya menempel baris itu: tetap Free di sana);
 *  - tengah, kosong    -> Free;
 *  - tengah, terisi    -> Swap bila yang tertimpa muat di baris asal, kalau tidak NewRow di sebelah baris tujuan (tidak pernah menukar seluruh baris).
 */
fun resolveDrop(rows: List<Track>, clip: Clip, src: Int, zone: DZone, start0: Double): Drop {
    val start = r3(max(0.0, start0))
    return when (zone) {
        is DGap -> {
            val alone = src in rows.indices && rows[src].clips.all { it.id == clip.id }
            if (alone && (zone.at == src || zone.at == src + 1)) Free(src, start) else NewRow(zone.at.coerceIn(0, rows.size), start)
        }
        is DRow -> resolveRowDrop(rows, clip, src, zone, start)
    }
}

/** Terapkan keputusan ke daftar baris. Baris asal yang kosong dibiarkan (dibuang sortNorm saat commit); indeks NewRow = indeks SEBELUM klip dicabut. */
fun applyDrop(rows: List<Track>, id: String, d: Drop): List<Track> {
    val src = rows.indexOfFirst { r -> r.clips.any { it.id == id } }
    val c0 = rows.getOrNull(src)?.clips?.firstOrNull { it.id == id } ?: return rows
    val c = c0.copy(start = r3(d.start))
    return when (d) {
        is Free -> rows.mapIndexed { i, t ->
            if (i == d.ti) t.copy(clips = t.clips.filter { it.id != id } + c)
            else if (i == src) t.copy(clips = t.clips.filter { it.id != id }) else t
        }
        is Swap -> {
            val hit = dropHits(rows, c0, d.ti, c.start)
            rows.mapIndexed { i, t ->
                if (i == d.ti) t.copy(clips = t.clips.filter { o -> hit.none { it.id == o.id } } + c)
                else if (i == src) t.copy(clips = t.clips.filter { it.id != id } + hit) else t
            }
        }
        is NewRow -> {
            val nt = Track(uid("t"), listOf(c)); val at = d.at.coerceIn(0, rows.size)
            val ins = rows.toMutableList(); ins.add(at, nt)
            ins.map { t -> if (t.id == nt.id) t else t.copy(clips = t.clips.filter { it.id != id }) }
        }
    }
}

fun dropClip(p: Project, id: String, d: Drop, scope: List<String> = emptyList()): Project {
    // transisi milik SAMBUNGAN, bukan klip: bila klip di depannya berganti, transisinya tidak ikut terbawa ke pasangan baru
    fun partners(rows: List<Track>): Map<String, String> = buildMap {
        for (r in rows) { val cl = r.clips.sortedBy { it.start }; for (i in 1 until cl.size) if (adj(cl[i - 1], cl[i])) put(cl[i].id, cl[i - 1].id) }
    }
    val rows = p.rowsAt(scope); val next = applyDrop(rows, id, d); val a = partners(rows); val b = partners(next)
    return p.withRowsAt(scope, next.map { t -> t.copy(clips = t.clips.map { if (it.trans != null && a[it.id] != b[it.id]) it.copy(trans = null) else it }) })
}

/** Salinan dalam: id baru untuk klip dan semua anak di semua level (baris dalam juga dapat id baru). */
fun deepCopy(c: Clip): Clip = c.copy(id = uid("c"), children = c.children.map { t -> Track(uid("t"), t.clips.map { deepCopy(it) }) })

/** `t` = waktu container (scope), bukan waktu global. */
fun splitClip(p: Project, t: Double, selId: String?, scope: List<String> = emptyList()): Pair<Project, String>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    fun ok(c: Clip) = t > c.start + .1 && t < c.start + c.dur - .1
    // HANYA klip yang dipilih (dicari lewat id di baris scope ini) dan hanya bila playhead di dalam rentangnya.
    // Tidak ada fallback ke klip lain di bawah playhead: itulah yang dulu memotong klip panjang yang bukan pilihan.
    if (selId == null) return null
    var fti = -1; var fci = -1
    for (ti in rows.indices) { val ci = rows[ti].clips.indexOfFirst { it.id == selId }; if (ci >= 0) { if (ok(rows[ti].clips[ci])) { fti = ti; fci = ci }; break } }
    if (fti < 0) return null
    val c = rows[fti].clips[fci]; val cut = t - c.start
    val lk = mutableMapOf<String, List<Kf>>(); val rk = mutableMapOf<String, List<Kf>>()
    for ((k, arr) in c.kf) {
        if (arr.isEmpty()) { lk[k] = arr; rk[k] = arr; continue }
        val v = evalProp(c, k, cut); val seg = arr.filter { it.t <= cut + .001 }; val eC = seg.lastOrNull()?.ease ?: Ease()
        lk[k] = arr.filter { it.t < cut - .001 } + Kf(r3(cut), v)
        rk[k] = listOf(Kf(0.0, v, eC)) + arr.filter { it.t > cut + .001 }.map { it.copy(t = r3(it.t - cut)) }
    }
    // inn kedua belahan sadar waktu: klip mundur (reverse) / berkurva menyambung tepat di sumber (lihat TimeMap.kt)
    val isMed = c.type == "media"
    val (leftInn, rightInn) = if (isMed) splitInns(c, cut) else (c.inn to (if (c.type == GROUP) c.inn + cut * c.speed else c.inn))
    // preset gerak: "Out" tinggal di belahan kanan, "In" di belahan kiri (tidak muncul di titik potong)
    val left = c.copy(dur = r3(cut), inn = leftInn, kf = lk, au = c.au.copy(fo = 0.0), mo = c.mo?.copy(exit = "none"))
    val base = if (c.type == GROUP) deepCopy(c) else c.copy(id = uid("c"))
    val right = base.copy(trans = null, start = r3(t), dur = r3(c.dur - cut), inn = rightInn, kf = rk, au = c.au.copy(fi = 0.0), mo = c.mo?.copy(enter = "none"))
    val nr = rows.mapIndexed { i, tk -> if (i != fti) tk else tk.copy(clips = tk.clips.flatMap { if (it.id == c.id) listOf(left, right) else listOf(it) }) }
    return p.withRowsAt(scope, nr).aliasControlTargets(idPairs(c, right)) to right.id
}

/**
 * Tambah media di playhead (waktu container `t0`).
 *  - `targetId` null (tidak ada klip yang sengaja dipilih): media masuk ke BARIS BARU PALING ATAS, klip lain tidak disentuh.
 *  - `targetId` = klip media yang dipilih user: media DISISIPKAN di baris klip itu. Playhead di dalam klip -> klip dibelah dua, media masuk di tengah;
 *    playhead di tepi klip -> media masuk tepat di tepi itu. Klip sesudahnya bergeser (ripple) bila bertabrakan.
 */
fun insertAtPlayhead(p: Project, list: List<Asset>, t0: Double, scope: List<String> = emptyList(), targetId: String? = null): Pair<Project, String?> {
    if (list.isEmpty()) return p to null
    var t = r3(max(0.0, t0)); val clips = list.map { cMedia(it, 0.0) }; val total = clips.sumOf { it.dur }
    val rows0 = p.rowsAt(scope)
    val ti0 = if (targetId == null) -1 else rows0.indexOfFirst { r -> r.clips.any { it.id == targetId } }
    val target = if (ti0 >= 0) rows0[ti0].clips.first { it.id == targetId } else null
    if (target == null) {
        var cursor = t
        val placed = clips.map { c -> c.copy(start = r3(cursor)).also { cursor += c.dur } }
        return p.withRowsAt(scope, listOf(Track(uid("t"), placed)) + rows0) to placed.last().id
    }
    var pr = p
    val end = target.start + target.dur
    if (t > target.start + .1 && t < end - .1) { val r = splitClip(pr, t, target.id, scope); if (r != null) pr = r.first }
    else t = r3(if (abs(t - target.start) <= abs(t - end)) target.start else end)
    val rows = pr.rowsAt(scope); val ti = rows.indexOfFirst { r -> r.clips.any { it.id == target.id } }.takeIf { it >= 0 } ?: ti0
    val tr = rows[ti]
    val shift = tr.clips.any { it.start + it.dur > t + .001 && it.start < t + total - .001 }
    val moved = tr.clips.map { if (shift && it.start >= t - .001) it.copy(start = r3(it.start + total)) else it }
    var cursor = t; val placed = clips.map { c -> c.copy(start = r3(cursor)).also { cursor += c.dur } }
    return sortNorm(pr.withRowsAt(scope, rows.mapIndexed { i, k -> if (i == ti) k.copy(clips = moved + placed) else k })) to placed.last().id
}

fun fmtTc(t0: Double, fps: Int): String {
    val f = fps.coerceAtLeast(1); val n = Math.round(max(0.0, t0) * f).toInt(); val s = n / f
    return pad2(s / 60) + ":" + pad2(s % 60) + ":" + pad2(n % f)
}

fun dupClip(p: Project, id: String, scope: List<String> = emptyList()): Pair<Project, String>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    val ti = rows.indexOfFirst { r -> r.clips.any { it.id == id } }; if (ti < 0) return null
    val src = rows[ti].clips.first { it.id == id }; val end = src.start + src.dur
    val c = deepCopy(src).copy(trans = null, start = end)
    val nr = if (!fitsIn(rows[ti], c, end)) listOf(Track(uid("t"), listOf(c.copy(start = src.start)))) + rows
    else rows.mapIndexed { i, t -> if (i == ti) t.copy(clips = t.clips + c) else t }
    return sortNorm(p.withRowsAt(scope, nr)).aliasControlTargets(idPairs(src, c)) to c.id
}

/* ================= audio: tempat, ekstrak, rekam ================= */

/** Klip audio: baris yang seluruhnya audio dan muat; bila tidak ada, baris baru PALING BAWAH (urutan layer visual tidak berubah). */
fun placeAudio(p: Project, c: Clip, scope: List<String> = emptyList()): Project {
    val rows = p.rowsAt(scope)
    val i = rows.indexOfLast { r -> r.clips.isNotEmpty() && r.clips.all { it.isAudioOnly } && fitsIn(r, c, c.start) }
    val nr = if (i >= 0) rows.mapIndexed { j, t -> if (j == i) t.copy(clips = t.clips + c) else t } else rows + Track(uid("t"), listOf(c))
    return sortNorm(p.withRowsAt(scope, nr))
}

/** Aset audio baru di waktu container `start`. */
fun cAudio(a: Asset, start: Double): Clip = cMedia(a, start)

/**
 * Ekstrak suara dari klip video: klip audio baru (sumber, waktu, speed, volume, fade, nada sama) di baris audio, klip video dibisukan
 * supaya suara tidak ganda. null bila klip bukan video / sumbernya hilang.
 */
fun extractAudio(p: Project, id: String): Pair<Project, String>? {
    val f = p.find(id) ?: return null; val src = f.c; val m = src.m ?: return null
    if (src.type != "media" || m.kind != "video" || m.path == null || src.isFrozen) return null
    val a = src.copy(
        id = uid("c"), name = src.name.ifBlank { "Clip" } + " · Audio", trans = null, base = Base(), ax = 0.0, ay = 0.0, hidden = false, locked = false, slotId = null, baseOffset = null,
        kf = src.kf.filterKeys { it == "v" }, au = src.au.copy(mute = false), fx = null, efx = emptyList(), bm = "normal",
        m = m.copy(kind = "audio", thumb = null, w = 0, h = 0, fit = "cover", cl = 0.0, ct = 0.0, cr = 0.0, cb = 0.0, cq = 0.0),
    )
    val q = p.mapClip(id) { it.copy(au = it.au.copy(mute = true)) }
    return placeAudio(q, a, f.path) to a.id
}

/* ================= factories & seeds ================= */

fun baseClip(type: String, name: String, start: Double, dur: Double) = Clip(uid("c"), type, name, start, dur)
fun mediaOf(a: Asset) = MediaRef(a.kind, a.path, a.thumb, a.hue, a.name, if (a.kind == "image") 3600.0 else a.dur, a.w, a.h,
    fit = if (a.w > 0 && a.h > 0 && a.kind != "sample") "native" else "cover")
fun cMedia(a: Asset, start: Double, dur: Double? = null) = baseClip("media", a.name, start, dur ?: a.dur).copy(m = mediaOf(a))
fun cText(text: String, start: Double, dur: Double) = baseClip("text", "Text", start, dur).copy(tx = TextSpec(text))
fun cShape(shape: String, start: Double, dur: Double) = baseClip("shape", SHAPES[shape]!!.name, start, dur).copy(sh = ShapeSpec(shape, PAL[5]))
fun withKf(c: Clip, k: String, pts: List<Pair<Double, Double>>, ease: Ease = Ease()) = c.copy(kf = c.kf + (k to pts.map { Kf(it.first, it.second, ease) }))

val SAMPLES: List<Asset> = listOf(
    Triple("Sunrise", 55, 6), Triple("Lagoon", 205, 6), Triple("Orchard", 140, 5), Triple("Neon", 335, 5),
    Triple("Dusk", 285, 7), Triple("Ember", 28, 4), Triple("Citrus", 100, 6), Triple("Glacier", 235, 5),
).mapIndexed { i, (n, h, d) -> Asset("sm${i + 1}", n, "sample", hue = h, dur = d.toDouble()) }

fun mkProj(name: String, rid: String, rw: Int, rh: Int, ago: Long, fps: Int = 30): Project {
    val (w, h) = canvasSize(rw, rh)
    return Project(uid("p"), name, CanvasSpec(w, h, rid, rw, rh), fps, emptyList(), System.currentTimeMillis() - ago)
}
fun mkTrack(vararg c: Clip) = Track(uid("t"), c.toList())

fun seedProjects(): List<Project> {
    val A = SAMPLES
    val overshoot = Ease("bezier", listOf(.34, 1.56, .64, 1.0))
    val p1 = run {
        val m1 = cMedia(A[0], 0.0, 5.0); val m2 = cMedia(A[1], 5.0, 5.0).copy(trans = Trans("slide", .8))
        var tx = cText("Hello,\nsummer", .6, 4.0); tx = tx.copy(tx = tx.tx!!.copy(size = 130.0))
        tx = withKf(tx, "s", listOf(0.0 to .4, .8 to 1.0), overshoot); tx = withKf(tx, "y", listOf(0.0 to 140.0, .8 to -210.0))
        var sh = cShape("cookie", 1.2, 3.6); sh = sh.copy(sh = sh.sh!!.copy(fill = PAL[1], size = 340.0), base = sh.base.copy(y = 300.0))
        sh = withKf(sh, "r", listOf(0.0 to 0.0, 3.6 to 200.0)); sh = withKf(sh, "s", listOf(0.0 to .2, .9 to 1.0), Ease("spring", z = .45))
        mkProj("Summer trip", "9:16", 9, 16, 300000).copy(tracks = listOf(mkTrack(tx), mkTrack(sh), mkTrack(m1, m2)))
    }
    val p2 = run {
        val m1 = cMedia(A[6], 0.0, 6.0); val m2 = cMedia(A[7], 6.0, 5.0).copy(trans = Trans("iris", 1.0))
        var tx = cText("New\nSeason", .8, 5.0); tx = tx.copy(tx = tx.tx!!.copy(size = 150.0), base = tx.base.copy(x = -250.0))
        tx = withKf(tx, "x", listOf(0.0 to -700.0, .9 to -250.0), Ease("spring", z = .5))
        var sh = cShape("circle", 2.0, 4.0); sh = sh.copy(sh = sh.sh!!.copy(fill = PAL[8], size = 260.0), base = sh.base.copy(x = 300.0))
        sh = withKf(sh, "s", listOf(0.0 to 0.0, .6 to 1.0, 3.4 to 1.0, 4.0 to 0.0), Ease("bounce"))
        mkProj("Product teaser", "16:9", 16, 9, 2600000).copy(tracks = listOf(mkTrack(tx), mkTrack(sh), mkTrack(m1, m2)))
    }
    val p3 = run {
        val m1 = cMedia(A[3], 0.0, 5.0)
        var s1 = cShape("sunny", .5, 4.0); s1 = s1.copy(sh = s1.sh!!.copy(fill = PAL[7], size = 420.0)); s1 = withKf(s1, "r", listOf(0.0 to 0.0, 4.0 to 360.0), Ease("bezier", listOf(.3, 0.0, .7, 1.0)))
        var s2 = cShape("heart", 1.5, 3.0); s2 = s2.copy(sh = s2.sh!!.copy(fill = PAL[8], size = 200.0)); s2 = withKf(s2, "y", listOf(0.0 to 300.0, 1.2 to -40.0), overshoot)
        mkProj("Loop test", "1:1", 1, 1, 9000000).copy(tracks = listOf(mkTrack(s2), mkTrack(s1), mkTrack(m1)))
    }
    return listOf(p1, p2, p3)
}

/* ================= undo / redo (snapshot stack) ================= */

class History(first: Project) {
    private val undo = ArrayDeque<Project>(); private val redo = ArrayDeque<Project>()
    var last: Project = first; private set
    val canUndo get() = undo.isNotEmpty(); val canRedo get() = redo.isNotEmpty()
    fun push(p: Project) { undo.addLast(last); if (undo.size > 80) undo.removeFirst(); last = p; redo.clear() }
    fun undo(): Project? { val p = undo.removeLastOrNull() ?: return null; redo.addLast(last); last = p; return p }
    fun redo(): Project? { val p = redo.removeLastOrNull() ?: return null; undo.addLast(last); last = p; return p }
}

/* ================= Room + DataStore ================= */

@Entity(tableName = "projects") data class ProjectEntity(@PrimaryKey val id: String, val json: String, val ts: Long)
@Entity(tableName = "assets") data class AssetEntity(@PrimaryKey val id: String, val json: String, val ts: Long)

/** Kunci ringan proyek (tanpa JSON): daftar proyek tidak pernah membaca kolom JSON lewat Cursor, jadi tidak terkena batas CursorWindow. */
data class ProjKey(val id: String, val ts: Long)

@androidx.room.Dao interface AppDao {
    @Query("SELECT id, ts FROM projects ORDER BY ts DESC") fun projectKeys(): Flow<List<ProjKey>>
    /** JSON proyek dibaca per potongan: satu baris > 2 MB (SQLiteBlobTooBigException) tidak bisa dimuat sekaligus ke CursorWindow. */
    @Query("SELECT length(json) FROM projects WHERE id = :id") suspend fun projectJsonLen(id: String): Int?
    @Query("SELECT substr(json, :pos, :n) FROM projects WHERE id = :id") suspend fun projectJsonChunk(id: String, pos: Int, n: Int): String?
    @Upsert suspend fun upsert(e: ProjectEntity)
    @Query("DELETE FROM projects WHERE id IN (:ids)") suspend fun deleteProjects(ids: List<String>)
    @Query("DELETE FROM projects") suspend fun clearProjects()
    @Query("SELECT * FROM assets ORDER BY ts DESC") fun assets(): Flow<List<AssetEntity>>
    @Upsert suspend fun upsertAsset(e: AssetEntity)
    @Query("DELETE FROM assets WHERE id IN (:ids)") suspend fun deleteAssets(ids: List<String>)
}

@Database(entities = [ProjectEntity::class, AssetEntity::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() { abstract fun dao(): AppDao }

val Context.dataStore by preferencesDataStore("settings")

/** panjang potongan JSON (karakter). Terburuk 4 byte / karakter = 1 MB per baris, aman di bawah CursorWindow 2 MB. */
private const val JSON_CHUNK = 262_144

class Repo(val ctx: Context) {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val db = Room.databaseBuilder(ctx, Db::class.java, "ds.db").build()
    private val dao = db.dao()

    /**
     * JSON satu proyek, dibaca per potongan di dalam satu transaksi (gambaran konsisten). `SELECT *` dulu memuat seluruh kolom lewat CursorWindow (2 MB):
     * proyek dengan banyak key / klip salinan melewati batas itu, daftar proyek melempar SQLiteBlobTooBigException, dan aplikasi crash TIAP dibuka.
     */
    private suspend fun readJson(id: String): String? = db.withTransaction {
        val n = dao.projectJsonLen(id) ?: return@withTransaction null
        if (n <= 0) return@withTransaction ""
        val sb = StringBuilder(n)
        var pos = 1
        while (pos <= n) {
            val part = dao.projectJsonChunk(id, pos, JSON_CHUNK)
            if (part.isNullOrEmpty()) break
            sb.append(part); pos += JSON_CHUNK
        }
        sb.toString()
    }

    val projects: Flow<List<Project>> = dao.projectKeys().map { keys ->
        // satu proyek yang gagal dibaca / didekode dilewati, tidak menjatuhkan seluruh daftar (dan aplikasi)
        keys.mapNotNull { k -> runCatching { readJson(k.id)?.let { migrateMediaNative(migrateLegacyGroups(json.decodeFromString<Project>(it))) } }.getOrNull() }
    }.flowOn(Dispatchers.Default)
    val assets: Flow<List<Asset>> = dao.assets().map { l -> l.mapNotNull { runCatching { json.decodeFromString<Asset>(it.json) }.getOrNull() } }.flowOn(Dispatchers.Default)

    /** Muat proyek. Proyek format lama (Grp + gid) dimigrasi SEKALI ke klip group, diverifikasi lewat renderFrame, lalu disimpan dalam format baru. */
    suspend fun load(id: String): Project? {
        val p = runCatching { readJson(id)?.let { json.decodeFromString<Project>(it) } }.getOrNull() ?: return null
        if (!needsMigration(p) && !needsMediaMigration(p)) return p
        val g = withContext(Dispatchers.Default) { migrateLegacyGroups(p) }
        if (needsMigration(p)) {
            val drift = runCatching { migrationDrift(p, g) }.getOrDefault(0)
            if (drift > 0) android.util.Log.w("Splice", "migrasi group: $drift sampel menyimpang dari tampilan lama")
        }
        val m = withContext(Dispatchers.Default) { migrateMediaNative(g) }
        runCatching { save(m) }
        return m
    }
    suspend fun save(p: Project) { val j = withContext(Dispatchers.Default) { json.encodeToString(Project.serializer(), p) }; dao.upsert(ProjectEntity(p.id, j, p.ts)) }
    suspend fun delete(ids: List<String>) = dao.deleteProjects(ids)
    suspend fun deleteAssets(ids: List<String>) = dao.deleteAssets(ids)
    suspend fun saveAsset(a: Asset) = dao.upsertAsset(AssetEntity(a.id, json.encodeToString(Asset.serializer(), a), System.currentTimeMillis()))
    suspend fun resetDemo() { dao.clearProjects(); seedProjects().forEach { save(it) } }

    private val SEEDED = booleanPreferencesKey("seeded")
    suspend fun seedOnce() {
        val seeded = ctx.dataStore.data.first()[SEEDED] ?: false
        if (!seeded) { seedProjects().forEach { save(it) }; ctx.dataStore.edit { it[SEEDED] = true } }
    }

    val settings: Flow<Settings> = ctx.dataStore.data.map { p ->
        // nilai lama "dark" dulu berarti hitam pekat: dipetakan ke "amoled" supaya tampilan pengguna lama tidak berubah
        Settings((p[stringPreferencesKey("theme")] ?: "system").let { if (it == "dark") "amoled" else it }, p[stringPreferencesKey("motion")] ?: "expressive",
            p[booleanPreferencesKey("snap")] ?: true, p[booleanPreferencesKey("guides")] ?: true,
            p[booleanPreferencesKey("haptics")] ?: true, p[intPreferencesKey("fps")] ?: 60, p[booleanPreferencesKey("loop")] ?: false)
    }
    suspend fun setSettings(s: Settings) = ctx.dataStore.edit {
        it[stringPreferencesKey("theme")] = s.theme; it[stringPreferencesKey("motion")] = s.motion
        it[booleanPreferencesKey("snap")] = s.snap; it[booleanPreferencesKey("guides")] = s.guides
        it[booleanPreferencesKey("haptics")] = s.haptics; it[intPreferencesKey("fps")] = s.fps; it[booleanPreferencesKey("loop")] = s.loop
    }
}

/* ================= format helpers ================= */

fun pad2(n: Int) = n.toString().padStart(2, '0')
fun fmt(t0: Double): String { val t = max(0.0, t0); return pad2((t / 60).toInt()) + ":" + pad2((t % 60).toInt()) + "." + ((t * 10) % 10).toInt() }
fun fmtS(t0: Double): String { val t = t0.roundToInt(); return "${t / 60}:${pad2(t % 60)}" }
fun rel(ts: Long): String {
    val s = (System.currentTimeMillis() - ts) / 1000
    return when { s < 60 -> "Just now"; s < 3600 -> "${s / 60} min ago"; s < 86400 -> "${s / 3600} h ago"; else -> "${s / 86400} d ago" }
}

