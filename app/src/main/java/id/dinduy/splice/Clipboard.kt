package id.dinduy.splice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/* =====================================================================================
 * Clipboard.kt — Fase 5: copy / paste klip, paste atribut, copy / paste titik keyframe.
 *
 * Tiga hal yang berbeda, satu wadah ([Pasteboard]):
 *  1. KLIP         Copy di dock -> Paste di playhead. Klip masuk ke baris yang dipilih (baris klip terpilih); bila tidak muat,
 *                  baris baru TEPAT di atasnya (di depan). Tanpa seleksi: baris depan pertama yang muat (aturan yang sama dengan klip baru).
 *  2. ATRIBUT      Klip yang sama di clipboard dipakai lagi. Atribut = KELOMPOK PROPERTI (Position, Size, Rotation, Skew, Opacity, Anchor,
 *                  Effects, Blend, Mask, Color key, Warp, Crop, Text style, Shape style, Audio). Setiap atribut membawa nilai DAN keyframe-nya
 *                  sekaligus, jadi tidak ada kategori "Keyframes" yang tumpang tindih dengan Transform. Beberapa atribut dipilih sekaligus =
 *                  satu langkah undo. Bila yang disalin lebih dari satu klip, user memilih dulu klip sumbernya ([Pasteboard.src]).
 *  3. TITIK KEY    Mode Keys di dock: pilih satu atau banyak titik, Copy, Paste di playhead (waktu antar titik terjaga). Tiap key tahu
 *                  atributnya ([KeyItem.g]); bila salinan memuat lebih dari satu atribut, user memilih mana yang ikut ditempel.
 *
 * Semua fungsi di sini MURNI (tanpa Android) supaya bisa diuji; EditorState hanya memanggilnya.
 * ===================================================================================== */

/** Satu klip yang disalin. [clip] apa adanya (id lama), [row] = indeks baris di containernya (0 = depan), [tl] = waktu LOKAL klip saat disalin (dijepit 0..dur). */
class ClipCopy(val clip: Clip, val row: Int, val tl: Double)

/** Satu key yang disalin: [dt] = jarak dari key paling awal yang disalin, lalu properti, nilai, kurva easing-nya, dan [g] = atribut pemilik ("" = tanpa kelompok). */
class KeyItem(val dt: Double, val k: String, val v: Double, val ease: Ease, val g: String = "")

/** Kumpulan key yang disalin. [count] = jumlah TITIK waktu (bukan jumlah properti), [from] = label klip asal (lihat [clipLabel]). */
class KeyCopy(val items: List<KeyItem>, val count: Int, val from: String) {
    /** Atribut yang terbawa di salinan ini, urut seperti [ATTR_DEFS]. */
    val groups: List<String> get() = ATTR_DEFS.map { it.id }.filter { id -> items.any { it.g == id } }
    /** Jumlah titik waktu milik atribut [g]. */
    fun times(g: String): Int = items.filter { it.g == g }.map { it.dt }.distinct().size
}

/**
 * Clipboard editor (satu untuk seluruh aplikasi, jadi bisa tempel lintas proyek). Hanya di memori: hilang saat proses mati.
 * [src] = indeks klip sumber atribut di [clips] (dipilih user bila yang disalin lebih dari satu), [attrPick] = atribut yang tercentang,
 * [anim] = ikut bawa keyframe, [keyPick] = atribut yang ikut ditempel pada paste titik key (null = semua). Semua dikembalikan ke awal tiap Copy baru.
 */
object Pasteboard {
    var clips by mutableStateOf<List<ClipCopy>>(emptyList())
    var keys by mutableStateOf<KeyCopy?>(null)
    var src by mutableIntStateOf(0)
    var attrPick by mutableStateOf<Set<String>>(emptySet())
    var anim by mutableStateOf(true)
    var keyPick by mutableStateOf<Set<String>?>(null)
}

/** Jenis klip untuk manusia. */
fun clipKindLabel(c: Clip): String = when {
    c.isGroup -> "Group"
    c.type == "text" -> "Text"
    c.type == "shape" -> "Shape"
    c.m?.kind == "video" -> "Video"
    c.m?.kind == "audio" -> "Audio"
    c.m?.kind == "image" -> "Image"
    else -> "Clip"
}

/** "Text (isi teksnya)", "Video (nama file)", ...: label sumber yang menjelaskan KLIP MANA yang disalin, bukan sekadar jenisnya. */
fun clipLabel(c: Clip): String {
    val kind = clipKindLabel(c)
    val raw = (if (c.type == "text") c.tx?.text.orEmpty() else c.name).replace(Regex("\\s+"), " ").trim()
    val d = if (raw.length > 22) raw.take(21).trimEnd() + "…" else raw
    return if (d.isBlank() || d.equals(kind, ignoreCase = true)) kind else "$kind ($d)"
}

/* ================= klip ================= */

/** Salin klip [ids] dari container [scope]. Urutan hasil = urutan [ids] (klip pertama = sumber atribut). Klip yang tidak ada dilewati. */
fun captureClips(p: Project, ids: List<String>, tNow: Double, scope: List<String> = emptyList()): List<ClipCopy> {
    val rows = p.rowsAtOrNull(scope) ?: return emptyList()
    return ids.distinct().mapNotNull { id ->
        val ti = rows.indexOfFirst { r -> r.clips.any { it.id == id } }
        if (ti < 0) null else {
            val c = rows[ti].clips.first { it.id == id }
            ClipCopy(c, ti, (tNow - c.start).coerceIn(0.0, c.dur))
        }
    }
}

/** Kedalaman group bersarang di bawah klip ini (klip biasa = 0, group berisi klip biasa = 1, ...). */
fun nestDepth(c: Clip): Int = if (!c.isGroup) 0 else 1 + (c.children.maxOfOrNull { t -> t.clips.maxOfOrNull { nestDepth(it) } ?: 0 } ?: 0)

/** Menempel di [scope] akan melewati batas group bersarang ([MAX_DEPTH])? */
fun pasteTooDeep(items: List<ClipCopy>, scope: List<String>): Boolean = items.any { scope.size + nestDepth(it.clip) > MAX_DEPTH }

/** Salinan dalam dengan id baru di semua level; [ids] mencatat id lama -> id baru. */
private fun cloneTree(c: Clip, ids: MutableMap<String, String>): Clip {
    val nid = uid("c"); ids[c.id] = nid
    return c.copy(id = nid, children = c.children.map { t -> Track(uid("t"), t.clips.map { cloneTree(it, ids) }) })
}

/**
 * Tautan parent salinan: parent yang ikut tersalin diarahkan ke salinannya; parent lain dipertahankan hanya bila [keep] (ada di level tujuan),
 * selain itu dilepas. Di dalam group, parent di luar group tidak mungkin (parent selalu satu level), jadi dilepas.
 */
private fun relink(c: Clip, ids: Map<String, String>, keep: (String) -> Boolean): Clip {
    val l = c.par
    val par = if (l == null) null else ids[l.id]?.let { l.copy(id = it) } ?: if (keep(l.id)) l else null
    return c.copy(par = par, children = c.children.map { t -> t.copy(clips = t.clips.map { relink(it, ids) { false } }) })
}

class Pasted(val project: Project, val ids: List<String>)

private fun fitsAll(t: Track, g: List<Clip>) = g.all { fitsIn(t, it, it.start) }
private fun visualRow(t: Track) = t.clips.none { it.isAudioOnly }
private fun audioRow(t: Track) = t.clips.isNotEmpty() && t.clips.all { it.isAudioOnly }

/**
 * Taruh satu kelompok klip (satu baris sumber, bukan audio). [cursor] = baris yang diinginkan (null = bebas).
 *  - cursor muat -> di situ;
 *  - cursor tidak muat -> baris BARU di indeks cursor (di depan baris itu);
 *  - tanpa cursor -> baris depan pertama yang muat, atau baris baru paling depan (sama seperti klip baru, lihat [placeNew]).
 * Mengembalikan cursor untuk kelompok berikutnya (baris tepat di belakang yang barusan dipakai).
 */
private fun putVisual(rows: MutableList<Track>, g: List<Clip>, cursor: Int?): Int {
    val at = if (cursor != null) cursor.takeIf { it in rows.indices && visualRow(rows[it]) && fitsAll(rows[it], g) }
             else rows.indices.firstOrNull { visualRow(rows[it]) && fitsAll(rows[it], g) }
    if (at != null) { rows[at] = rows[at].copy(clips = rows[at].clips + g); return at + 1 }
    val ins = (cursor ?: 0).coerceIn(0, rows.size)
    rows.add(ins, Track(uid("t"), g))
    return ins + 1
}

/** Klip audio: baris yang seluruhnya audio dan muat (cursor dulu, lalu yang paling bawah); bila tidak ada, baris baru PALING BAWAH (lihat [placeAudio]). */
private fun putAudio(rows: MutableList<Track>, g: List<Clip>, cursor: Int?) {
    val at = cursor?.takeIf { it in rows.indices && audioRow(rows[it]) && fitsAll(rows[it], g) }
        ?: rows.indices.lastOrNull { audioRow(rows[it]) && fitsAll(rows[it], g) }
    if (at != null) rows[at] = rows[at].copy(clips = rows[at].clips + g) else rows.add(Track(uid("t"), g))
}

/**
 * Tempel [items] di container [scope]: klip tertua jatuh di waktu [at], jarak waktu antar klip dan susunan barisnya terjaga
 * (klip yang dulu satu baris tetap satu baris). [prefer] = indeks baris yang diinginkan untuk kelompok depan (null = bebas).
 * Salinan: id baru, tanpa transisi, tidak terkunci; group ikut beserta isinya.
 */
fun insertClips(p: Project, items: List<ClipCopy>, at: Double, scope: List<String> = emptyList(), prefer: Int? = null): Pasted? {
    val rows0 = p.rowsAtOrNull(scope) ?: return null
    if (items.isEmpty()) return null
    val t0 = items.minOf { it.clip.start }
    val map = HashMap<String, String>()
    val fresh = items.map { cloneTree(it.clip, map) }
    val level = rows0.flatMap { r -> r.clips.map { it.id } }.toSet()
    val placed = items.indices.map { i ->
        relink(fresh[i], map) { it in level }.copy(trans = null, locked = false, start = r3(max(0.0, items[i].clip.start - t0 + at)))
    }
    val rows = rows0.toMutableList()
    var cursor: Int? = prefer?.takeIf { it in rows.indices }
    for ((_, idx) in items.indices.groupBy { items[it].row }.entries.sortedBy { it.key }) {
        val vis = idx.map { placed[it] }.filter { !it.isAudioOnly }.sortedBy { it.start }
        val aud = idx.map { placed[it] }.filter { it.isAudioOnly }.sortedBy { it.start }
        if (vis.isNotEmpty()) cursor = putVisual(rows, vis, cursor)
        if (aud.isNotEmpty()) putAudio(rows, aud, cursor)
    }
    return Pasted(sortNorm(p.withRowsAt(scope, rows)), placed.map { it.id })
}

/* ================= atribut ================= */

const val AT_POS = "pos"
const val AT_SIZE = "size"
const val AT_ROT = "rot"
const val AT_SKEW = "skew"
const val AT_OPA = "opa"
const val AT_ANCHOR = "anchor"
const val AT_EFX = "efx"
const val AT_BLEND = "blend"
const val AT_MASK = "mask"
const val AT_KEY = "key"
const val AT_WARP = "warp"
const val AT_CROP = "crop"
const val AT_TEXT = "text"
const val AT_SHAPE = "shape"
const val AT_AUDIO = "audio"

/** Satu atribut = satu kelompok properti yang SELALU berjalan bersama nilai dasar + keyframe-nya. [section] = judul kelompok di sheet. */
class AttrDef(val id: String, val section: String, val title: String)

/** Urutan di sini = urutan tampil di sheet. Kelompok TIDAK tumpang tindih: satu properti hanya milik satu atribut. */
val ATTR_DEFS: List<AttrDef> = listOf(
    AttrDef(AT_POS, "Transform", "Position"),
    AttrDef(AT_SIZE, "Transform", "Size"),
    AttrDef(AT_ROT, "Transform", "Rotation"),
    AttrDef(AT_SKEW, "Transform", "Skew"),
    AttrDef(AT_OPA, "Transform", "Opacity"),
    AttrDef(AT_ANCHOR, "Transform", "Anchor point"),
    AttrDef(AT_EFX, "Look", "Effects"),
    AttrDef(AT_BLEND, "Look", "Blend mode"),
    AttrDef(AT_MASK, "Look", "Mask"),
    AttrDef(AT_KEY, "Look", "Color key"),
    AttrDef(AT_WARP, "Look", "Warp"),
    AttrDef(AT_CROP, "Look", "Crop"),
    AttrDef(AT_TEXT, "Content", "Text style"),
    AttrDef(AT_SHAPE, "Content", "Shape style"),
    AttrDef(AT_AUDIO, "Content", "Audio"),
)

fun attrTitle(id: String): String = ATTR_DEFS.firstOrNull { it.id == id }?.title ?: id

/** Atribut dengan daftar properti TETAP (nilai dasarnya ada di Clip, bukan di struktur bersarang). */
private val SIMPLE_KEYS: Map<String, List<String>> = mapOf(
    AT_POS to listOf("x", "y"), AT_SIZE to listOf("s", "ar"), AT_ROT to listOf("r"), AT_SKEW to listOf("skx", "sky"), AT_OPA to listOf("o"),
    AT_CROP to CK, AT_AUDIO to listOf("v"),
)

/** Atribut pemilik kunci keyframe [k] di klip [c] (jenis klip menentukan gaya teks vs shape), atau null bila tidak termasuk atribut mana pun. */
fun attrOf(k: String, c: Clip): String? = when {
    k == "x" || k == "y" -> AT_POS
    k == "s" || k == "ar" || k == "ss" -> AT_SIZE
    k == "r" -> AT_ROT
    k == "skx" || k == "sky" -> AT_SKEW
    k == "o" -> AT_OPA
    k in CK -> AT_CROP
    k == "v" -> AT_AUDIO
    isEfxKey(k) -> AT_EFX
    k in MASK_KEYS || isPenKey(k) -> AT_MASK
    k in KEY_KEYS -> AT_KEY
    isWarpKey(k) -> AT_WARP
    k == "ts" || k == "tw" -> AT_TEXT
    k == "sw" -> AT_SHAPE
    isStyleKey(k) -> if (k[0] == 'n') null else if (c.type == "text") AT_TEXT else AT_SHAPE   // titik vektor ("n:") = bentuk, bukan gaya
    else -> null
}

private fun fxCapable(c: Clip) = c.type == "media" && c.m?.kind != "audio"

/** Atribut [id] bisa menempel di klip [c]? */
fun attrFits(c: Clip, id: String): Boolean = when (id) {
    AT_AUDIO -> c.hasSound
    AT_TEXT -> c.type == "text" && c.tx != null
    AT_SHAPE -> c.type == "shape" && c.sh != null
    AT_MASK, AT_KEY, AT_WARP, AT_CROP -> fxCapable(c) && c.m != null
    else -> !c.isAudioOnly
}

/** Klip [c] punya sesuatu untuk atribut [id]? (Transform / Crop / Audio / gaya: selalu ada nilainya; efek, blend, mask, key, warp: hanya bila menyala.) */
fun attrHas(c: Clip, id: String): Boolean = when (id) {
    AT_EFX -> c.efx.isNotEmpty()
    AT_BLEND -> blendCode(c.bm) != BM_NORMAL
    AT_MASK -> maskActive(c)
    AT_KEY -> keyActive(c)
    AT_WARP -> warpActive(c)
    AT_TEXT -> c.tx != null
    AT_SHAPE -> c.sh != null
    else -> true
}

/** Kunci keyframe milik atribut [id] yang BENAR-BENAR punya key di [c]. */
fun attrKeys(c: Clip, id: String): List<String> {
    val fixed = SIMPLE_KEYS[id]
    return if (fixed != null) fixed.filter { !c.kf[it].isNullOrEmpty() } else c.kf.keys.filter { !c.kf[it].isNullOrEmpty() && attrOf(it, c) == id }
}

/** Jumlah titik waktu keyframe atribut [id] yang terlihat (di dalam klip). 0 = atribut ini tidak beranimasi. */
fun attrKeyCount(c: Clip, id: String): Int =
    attrKeys(c, id).flatMap { c.kf.getValue(it) }.filter { it.t >= -.0015 && it.t <= c.dur + .0015 }.map { r3(it.t) }.distinct().size

private fun cbNum(v: Double): String { val r = (v * 10).roundToInt() / 10.0; return if (r == r.toLong().toDouble()) r.toLong().toString() else r.toString() }
private fun cbPct(v: Double) = "${(v * 100).roundToInt()}%"

/** Ringkasan NILAI statis atribut [id] di [c] (yang akan ditempel bila tidak beranimasi). */
fun attrValueText(c: Clip, id: String): String = when (id) {
    AT_POS -> "X ${cbNum(c.base.x)} · Y ${cbNum(c.base.y)}"
    AT_SIZE -> if (abs(c.base.ar - 1.0) < .001) cbPct(c.base.s) else "${cbPct(c.base.s)} × ${cbPct(c.base.s * c.base.ar)}"
    AT_ROT -> "${cbNum(c.base.r)}°"
    AT_SKEW -> "X ${cbNum(c.base.skx)}° · Y ${cbNum(c.base.sky)}°"
    AT_OPA -> cbPct(c.base.o)
    AT_ANCHOR -> if (c.ax == 0.0 && c.ay == 0.0) "Center" else "X ${cbNum(c.ax)} · Y ${cbNum(c.ay)}"
    AT_EFX -> c.efx.mapNotNull { efxDef(it.type)?.name }.distinct().joinToString(" · ").ifBlank { "${c.efx.size} effects" }
    AT_BLEND -> BLEND_MODES.firstOrNull { it.id == c.bm }?.name ?: c.bm
    AT_MASK -> {
        val f = c.fx
        val k = when (f?.mk?.kind) { "rect" -> "Rectangle"; "ellipse" -> "Ellipse"; "poly" -> "Polygon"; "star" -> "Star"; "pen" -> "Pen path"; else -> "Mask" }
        if (f != null && f.more.isNotEmpty()) "$k + ${f.more.size} more" else k
    }
    AT_KEY -> when (c.fx?.ky?.mode) { "color" -> "Color"; "range" -> "Hue range"; "chroma" -> "Chroma"; "luma" -> "Luma"; else -> "On" }
    AT_WARP -> c.fx?.wp?.let { "${it.c} × ${it.c} grid" } ?: "On"
    AT_CROP -> {
        val m = c.m
        val parts = if (m == null) emptyList<String>() else listOf("Left" to m.cl, "Top" to m.ct, "Right" to m.cr, "Bottom" to m.cb).filter { it.second > .0005 }.map { "${it.first} ${cbPct(it.second)}" }
        if (parts.isEmpty()) "No crop" else parts.joinToString(" · ")
    }
    AT_TEXT -> {
        val t = c.tx; val e = t?.ext
        listOfNotNull(t?.let { "Size ${cbNum(it.size)}" }, t?.let { "Weight ${cbNum(it.weight)}" }, if (e?.stroke != null) "Outline" else null, if (e?.shadow != null) "Shadow" else null).joinToString(" · ")
    }
    AT_SHAPE -> {
        val x = richShape(c).sh?.ext
        val f = x?.fills?.size ?: 0; val s = x?.strokes?.size ?: 0
        "$f ${if (f == 1) "fill" else "fills"} · $s ${if (s == 1) "stroke" else "strokes"}"
    }
    AT_AUDIO -> listOfNotNull("Volume ${cbPct(c.au.vol)}", if (c.au.fi > 0.0 || c.au.fo > 0.0) "Fades" else null, if (c.au.pit != 0.0) "Pitch ${cbNum(c.au.pit)}" else null, if (c.au.mute) "Muted" else null).joinToString(" · ")
    else -> ""
}

/** Satu baris di sheet: atribut + keterangan (animasi bila ada, kalau tidak nilainya) + penanda beranimasi. */
class AttrRow(val def: AttrDef, val hint: String, val animated: Boolean)

/** Atribut yang BISA ditawarkan dari sumber [src], urut seperti [ATTR_DEFS]. */
fun attrRows(src: Clip): List<AttrRow> {
    val out = ArrayList<AttrRow>()
    for (d in ATTR_DEFS) {
        if (!attrFits(src, d.id) || !attrHas(src, d.id)) continue
        val s = if (d.id == AT_SHAPE) richShape(src) else src
        val n = attrKeyCount(s, d.id)
        out += AttrRow(d, if (n == 0) attrValueText(src, d.id) else if (n == 1) "Animated · 1 keyframe" else "Animated · $n keyframes", n > 0)
    }
    return out
}

/** "e:<idEfek>:<param>" -> kunci dengan id efek baru; null bila efeknya tidak ada di [ids]. */
private fun remapEfxKey(k: String, ids: Map<String, String>): String? {
    val cut = k.lastIndexOf(':'); if (cut < 2) return null
    val nid = ids[k.substring(2, cut)] ?: return null
    return efxKey(nid, k.substring(cut + 1))
}

/** Key sesudah ujung klip dilewati (waktunya dicatat di [dropped]); sisanya dijepit ke 0..dur. */
private fun clampKeys(list: List<Kf>, dur: Double, dropped: MutableSet<Double>): List<Kf> {
    list.forEach { if (it.t > dur + .0015) dropped += r3(it.t) }
    return list.filter { it.t >= -.0015 && it.t <= dur + .0015 }.map { it.copy(t = r3(it.t.coerceIn(0.0, dur))) }
}

/**
 * Tempel SATU atribut. [anim] true = atribut menjadi SAMA dengan sumber: bila sumber beranimasi, keyframe-nya ikut (menggantikan keyframe atribut
 * itu di [dest]); bila sumber diam, [dest] ikut diam di nilai itu. [anim] false = hanya NILAI sumber pada waktu salin ([tlSrc]); atribut Transform / Crop /
 * Volume lewat jalur ubah-nilai biasa ([setPropAt]: klip beranimasi mendapat auto-keyframe di playhead [tNow]).
 * null = tidak ada yang bisa ditempel.
 */
private fun pasteOne(dest: Clip, src: Clip, id: String, tlSrc: Double, tNow: Double, anim: Boolean, dropped: MutableSet<Double>): Clip? {
    val fixed = SIMPLE_KEYS[id]
    if (fixed != null) {
        var c = dest
        if (id == AT_AUDIO) c = c.copy(au = src.au.copy(vol = c.au.vol))
        for (k in fixed) {
            if (!anim) { c = setPropAt(c, k, evalProp(src, k, tlSrc), tNow); continue }
            c = c.copy(kf = c.kf - k)
            val list = src.kf[k]
            val keep = if (list.isNullOrEmpty() || !isKeyable(c, k)) emptyList() else clampKeys(list, c.dur, dropped)
            c = if (keep.isEmpty()) setBase(c, k, evalProp(src, k, tlSrc)) else c.copy(kf = c.kf + (k to keep))
        }
        return c
    }
    // atribut bersusun: struktur disalin utuh, keyframe lama atribut ini di tujuan dibuang
    var c = dest.copy(kf = dest.kf.filterKeys { attrOf(it, dest) != id })
    val ren = HashMap<String, String>()
    when (id) {
        AT_ANCHOR -> return dest.copy(ax = src.ax, ay = src.ay)
        AT_BLEND -> return dest.copy(bm = src.bm)
        AT_EFX -> { src.efx.forEach { ren[it.id] = uid("e") }; c = c.copy(efx = src.efx.map { it.copy(id = ren.getValue(it.id)) }) }
        AT_MASK -> { val f = src.fx; c = c.fxMap { it.copy(mk = f?.mk ?: MaskSpec(), more = f?.more ?: emptyList(), at = f?.at ?: 0) } }
        AT_KEY -> { val ky = src.fx?.ky ?: KeySpec(); c = c.fxMap { it.copy(ky = ky) } }
        AT_WARP -> { val wp = src.fx?.wp ?: WarpSpec(); c = c.fxMap { it.copy(wp = wp) } }
        AT_TEXT -> { val st = src.tx ?: return null; val dt = c.tx ?: return null; c = c.copy(tx = st.copy(text = dt.text)) }
        AT_SHAPE -> {
            val d = richShape(c); val ds = d.sh ?: return null
            val ss = src.sh ?: return null; val sx = ss.ext ?: return null
            c = d.copy(sh = ds.copy(fill = ss.fill, stroke = ss.stroke, sw = ss.sw, ext = (ds.ext ?: ShapeExt()).copy(fills = sx.fills, strokes = sx.strokes)))
        }
        else -> return null
    }
    val ok = keyedProps(c).toHashSet()
    for (k in attrKeys(src, id)) {
        val list = src.kf[k] ?: continue
        val nk: String = if (id == AT_EFX) (remapEfxKey(k, ren) ?: continue) else k
        val keep = if (!anim || nk !in ok) emptyList() else clampKeys(list, c.dur, dropped)
        c = if (keep.isEmpty()) setBase(c, nk, evalProp(src, k, tlSrc)) else c.copy(kf = c.kf + (nk to keep))
    }
    return if (id == AT_TEXT || id == AT_SHAPE) pruneStyle(c) else c
}

/** [done] = atribut yang tertempel, [blocked] = atribut yang ditolak (mode nilai saja pada klip beranimasi saat playhead di luar klip), [skipped] = jumlah titik waktu key yang jatuh sesudah ujung klip. */
class AttrPaste(val clip: Clip, val done: List<String>, val blocked: List<String>, val skipped: Int)

/** Tempel atribut [ids] dari [src] ke [dest] (satu klip; pemanggil mengulang untuk banyak klip). null = tidak ada yang berlaku sama sekali. */
fun pasteAttrs(dest: Clip, src: Clip, tlSrc: Double, tNow: Double, ids: Set<String>, anim: Boolean): AttrPaste? {
    var c = dest; val done = ArrayList<String>(); val blocked = ArrayList<String>(); val dropped = HashSet<Double>()
    for (d in ATTR_DEFS) {
        if (d.id !in ids || !attrFits(dest, d.id) || !attrFits(src, d.id)) continue
        val s = if (d.id == AT_SHAPE) richShape(src) else src
        if (!attrHas(s, d.id)) continue
        val fixed = SIMPLE_KEYS[d.id]
        if (!anim && fixed != null && fixed.any { autoKeyBlocked(c, it, tNow) }) { blocked += d.id; continue }
        c = pasteOne(c, s, d.id, tlSrc, tNow, anim, dropped) ?: continue
        done += d.id
    }
    if (done.isEmpty() && blocked.isEmpty()) return null
    return AttrPaste(c, done, blocked, dropped.size)
}

/* ================= titik keyframe ================= */

/** Titik key di waktu lokal [tl] (dalam toleransi [KfTol.eps]) di antara key yang terlihat, atau null. */
fun keyNear(c: Clip, tl: Double): Double? = kfTimesVisible(c).firstOrNull { abs(it - tl) < KfTol.eps }

/** Salin semua key (semua properti) pada waktu lokal [ts]. null bila tidak ada satu pun. */
fun captureKeys(c: Clip, ts: List<Double>): KeyCopy? {
    val times = ts.distinct().sorted(); if (times.isEmpty()) return null
    val t0 = times.first(); val items = ArrayList<KeyItem>(); var n = 0
    for (t in times) {
        var any = false
        for ((k, list) in c.kf) {
            val q = list.firstOrNull { abs(it.t - t) < .0015 } ?: continue
            items += KeyItem(r3(t - t0), k, q.v, q.ease, attrOf(k, c) ?: ""); any = true
        }
        if (any) n++
    }
    return if (items.isEmpty()) null else KeyCopy(items, n, clipLabel(c))
}

private fun putKf(c: Clip, k: String, t: Double, v: Double, e: Ease): Clip {
    val a = (c.kf[k] ?: emptyList()).toMutableList()
    val i = a.indexOfFirst { abs(it.t - t) < KfTol.eps }
    if (i >= 0) a[i] = a[i].copy(v = v, ease = e) else { a.add(Kf(t, v, e)); a.sortBy { it.t } }
    return c.copy(kf = c.kf + (k to a))
}

class KeysPasted(val clip: Clip, val times: List<Double>, val skipped: Int)

/**
 * Tempel key di waktu lokal [tl]: key pertama jatuh di [tl], key lain menjaga jaraknya. Hanya properti yang bisa di-keyframe di [c0];
 * [only] != null = hanya key milik atribut-atribut itu (key tanpa kelompok ikut hanya bila [only] null). Key yang sudah ada di waktu itu
 * (dalam [KfTol.eps]) diganti nilai + kurvanya. Properti yang belum punya key di klip yang sudah beranimasi diberi key bernilai dasar di semua
 * waktu key yang ada ([seedKeys]) supaya animasinya tetap utuh. Key sesudah ujung klip dilewati.
 */
fun insertKeys(c0: Clip, kc: KeyCopy, tl: Double, only: Set<String>? = null): KeysPasted? {
    var c = c0; val put = LinkedHashSet<Double>(); val skip = LinkedHashSet<Double>()
    for (q in kc.items) {
        if (only != null && q.g !in only) continue
        if (!isKeyable(c0, q.k)) continue
        val t = r3(tl + q.dt)
        if (t > c0.dur + .0015) { skip += t; continue }
        val tt = t.coerceIn(0.0, c0.dur)
        if (c.kf[q.k].isNullOrEmpty()) c = seedKeys(c, q.k)
        c = putKf(c, q.k, tt, q.v, q.ease)
        put += tt
    }
    if (put.isEmpty()) return null
    return KeysPasted(c, put.sorted(), skip.size)
}
