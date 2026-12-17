package id.dinduy.splice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.max

/* =====================================================================================
 * Clipboard.kt — Fase 5: copy / paste klip, paste atribut, copy / paste titik keyframe.
 *
 * Tiga hal yang berbeda, satu wadah ([Pasteboard]):
 *  1. KLIP         Copy di dock -> Paste di playhead. Klip masuk ke baris yang dipilih (baris klip terpilih); bila tidak muat,
 *                  baris baru TEPAT di atasnya (di depan). Tanpa seleksi: baris depan pertama yang muat (aturan yang sama dengan klip baru).
 *  2. ATRIBUT      Klip yang sama di clipboard dipakai lagi: Effects (tumpukan efek + blend + mask / key / warp), Transform (posisi,
 *                  ukuran, putar, miring, opacity, anchor), atau Keyframes (animasinya). Satu kategori = satu langkah undo.
 *  3. TITIK KEY    Mode Keys di dock: pilih satu atau banyak titik, Copy, Paste di playhead (waktu antar titik terjaga).
 *
 * Semua fungsi di sini MURNI (tanpa Android) supaya bisa diuji; EditorState hanya memanggilnya.
 * ===================================================================================== */

/** Satu klip yang disalin. [clip] apa adanya (id lama), [row] = indeks baris di containernya (0 = depan), [tl] = waktu LOKAL klip saat disalin (dijepit 0..dur). */
class ClipCopy(val clip: Clip, val row: Int, val tl: Double)

/** Satu key yang disalin: [dt] = jarak dari key paling awal yang disalin, lalu properti, nilai, dan kurva easing-nya. */
class KeyItem(val dt: Double, val k: String, val v: Double, val ease: Ease)

/** Kumpulan key yang disalin. [count] = jumlah TITIK waktu (bukan jumlah properti), [from] = nama klip asal. */
class KeyCopy(val items: List<KeyItem>, val count: Int, val from: String)

/** Clipboard editor (satu untuk seluruh aplikasi, jadi bisa tempel lintas proyek). Hanya di memori: hilang saat proses mati. */
object Pasteboard {
    var clips by mutableStateOf<List<ClipCopy>>(emptyList())
    var keys by mutableStateOf<KeyCopy?>(null)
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

const val ATTR_EFFECTS = "effects"
const val ATTR_TRANSFORM = "transform"
const val ATTR_KEYFRAMES = "keyframes"

private fun fxCapable(c: Clip) = c.type == "media" && c.m?.kind != "audio"

/** Nama efek yang dibawa klip ini: tumpukan efek, Mask / Key / Warp yang menyala, dan Blend bila bukan Normal. Kosong = tidak ada yang bisa ditempel. */
fun effectNames(c: Clip): List<String> {
    if (c.isAudioOnly) return emptyList()
    val out = ArrayList<String>()
    for (e in c.efx) { val n = efxDef(e.type)?.name ?: continue; if (n !in out) out += n }
    if (maskActive(c)) out += "Mask"
    if (keyActive(c)) out += "Key"
    if (warpActive(c)) out += "Warp"
    if (blendCode(c.bm) != BM_NORMAL) out += "Blend"
    return out
}

/** "e:<idEfek>:<param>" -> kunci dengan id efek baru; null bila efeknya tidak ada di [ids]. */
private fun remapEfxKey(k: String, ids: Map<String, String>): String? {
    val cut = k.lastIndexOf(':'); if (cut < 2) return null
    val nid = ids[k.substring(2, cut)] ?: return null
    return efxKey(nid, k.substring(cut + 1))
}

/**
 * Effects: tumpukan efek sumber MENGGANTIKAN tumpukan [dest] (id efek baru, keyframe parameter efek ikut), beserta Blend dan, bila keduanya klip
 * media bergambar, Mask / Key / Warp. Yang tidak bisa dimiliki sumber (mis. mask dari klip teks) tidak menyentuh [dest]. null = tidak berlaku (klip audio).
 */
fun pasteEffects(dest: Clip, src: Clip): Clip? {
    if (dest.isAudioOnly || src.isAudioOnly) return null
    val ids = src.efx.associate { it.id to uid("e") }
    var kf = dest.kf.filterKeys { !isEfxKey(it) }
    for ((k, list) in src.kf) { if (!isEfxKey(k)) continue; val nk = remapEfxKey(k, ids) ?: continue; kf = kf + (nk to list) }
    var out = dest.copy(efx = src.efx.map { it.copy(id = ids.getValue(it.id)) }, bm = src.bm)
    if (fxCapable(dest) && fxCapable(src)) {
        val old = fxKeys(dest).toSet(); val now = fxKeys(src).toSet()
        kf = kf.filterKeys { it !in old } + src.kf.filterKeys { it in now }
        out = out.copy(fx = src.fx)
    }
    return out.copy(kf = kf)
}

/** Properti Transform: posisi, ukuran (+ rasio), putar, opacity, miring (semua keyable). Anchor ikut, tetapi statis. */
val XF_KEYS: List<String> = KP + KS

/** Transform di [dest] akan ditolak karena klip sudah beranimasi (armed) dan playhead di luar klip? (lihat [autoKeyBlocked]) */
fun transformBlocked(dest: Clip, tNow: Double): Boolean = XF_KEYS.any { autoKeyBlocked(dest, it, tNow) }

/**
 * Transform: NILAI sumber di waktu lokal [tlSrc] (saat disalin) dipasang ke [dest] lewat jalur yang sama dengan mengubah nilai dengan tangan
 * ([setPropAt]): klip tanpa key = nilai dasar berubah; klip beranimasi = auto-keyframe di playhead [tNow]. Anchor disalin apa adanya.
 * null = tidak berlaku (klip audio).
 */
fun pasteTransform(dest: Clip, src: Clip, tlSrc: Double, tNow: Double): Clip? {
    if (dest.isAudioOnly || src.isAudioOnly) return null
    var c = dest
    for (k in XF_KEYS) c = setPropAt(c, k, evalProp(src, k, tlSrc), tNow)
    return c.copy(ax = src.ax, ay = src.ay)
}

/** Jumlah titik waktu keyframe sumber yang terlihat (di dalam klip) dan BUKAN milik efek (key efek terikat ke efeknya, lihat [pasteEffects]). */
fun keyframeCount(c: Clip): Int =
    c.kf.filterKeys { !isEfxKey(it) }.values.flatten().filter { it.t >= -.0015 && it.t <= c.dur + .0015 }.map { r3(it.t) }.distinct().size

class KfPaste(val clip: Clip, val times: Int, val skipped: Int)

/**
 * Keyframes: animasi sumber MENGGANTIKAN animasi properti yang sama di [dest] (hanya properti yang bisa di-keyframe di [dest]; properti lain
 * dan animasi dest yang tidak ada di sumber dibiarkan). Waktu relatif ke awal klip; key sesudah ujung [dest] dilewati ([KfPaste.skipped] = jumlah titiknya).
 * null = tidak ada yang bisa dipakai.
 */
fun pasteKeyframes(dest: Clip, src: Clip): KfPaste? {
    val ok = keyedProps(dest).toSet()
    var kf = dest.kf; val put = HashSet<Double>(); val dropped = HashSet<Double>()
    for ((k, list) in src.kf) {
        if (k !in ok || list.isEmpty()) continue
        val keep = list.filter { it.t >= -.0015 && it.t <= dest.dur + .0015 }
        list.filter { it.t > dest.dur + .0015 }.forEach { dropped += r3(it.t) }
        if (keep.isEmpty()) continue
        val fixed = keep.map { it.copy(t = r3(it.t.coerceIn(0.0, dest.dur))) }
        kf = kf + (k to fixed); fixed.forEach { put += it.t }
    }
    if (put.isEmpty()) return null
    return KfPaste(dest.copy(kf = kf), put.size, dropped.size)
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
            items += KeyItem(r3(t - t0), k, q.v, q.ease); any = true
        }
        if (any) n++
    }
    return if (items.isEmpty()) null else KeyCopy(items, n, c.name)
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
 * key yang sudah ada di waktu itu (dalam [KfTol.eps]) diganti nilai + kurvanya. Properti yang belum punya key di klip yang sudah beranimasi
 * diberi key bernilai dasar di semua waktu key yang ada ([seedKeys]) supaya animasinya tetap utuh. Key sesudah ujung klip dilewati.
 */
fun insertKeys(c0: Clip, kc: KeyCopy, tl: Double): KeysPasted? {
    var c = c0; val put = LinkedHashSet<Double>(); val skip = LinkedHashSet<Double>()
    for (q in kc.items) {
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
