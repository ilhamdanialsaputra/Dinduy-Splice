package id.dinduy.splice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/* =====================================================================================
 * TransTime.kt — waktu SUMBER selama transisi (PURE). Dipakai renderFrame DAN decoder preview / export.
 *
 * Dulu: selama jendela transisi waktu lokal dijepit ke [0, dur], jadi klip keluar membeku di frame terakhir dan klip masuk
 * membeku di frame pertama sampai animasinya selesai. Sekarang kedua klip TETAP BERJALAN:
 *  - ada sisa footage (hasil trim / split): dipakai apa adanya, kecepatan normal;
 *  - tidak ada sisa: waktu di sekitar sambungan diregangkan halus (paling lambat ±0,5x), tidak pernah diam.
 * Durasi timeline tidak berubah (posisi beat tetap). Keyframe / efek tetap memakai waktu klip yang dijepit.
 * ===================================================================================== */

/** Setengah durasi transisi di kepala / ekor klip (0 = tidak ada transisi di sisi itu). */
data class TransPad(val head: Double = 0.0, val tail: Double = 0.0)

/** Satu tingkat jalur waktu: group leluhur atau klip daunnya sendiri. */
data class TimeStep(val c: Clip, val pad: TransPad)

/** Syaratnya sama persis dengan jendela transisi di renderFrame. */
fun transPad(prev: Clip?, c: Clip, next: Clip?): TransPad {
    val ct = c.trans
    val head = if (ct != null && ct.type != "none" && prev != null && adj(prev, c)) ct.dur / 2 else 0.0
    val nt = next?.trans
    val tail = if (next != null && nt != null && nt.type != "none" && adj(c, next)) nt.dur / 2 else 0.0
    return TransPad(head, tail)
}

/** Hermite kubik pada [0, len]: nilai p0 -> p1 dengan turunan m0 -> m1. */
private fun hermite(x: Double, len: Double, p0: Double, p1: Double, m0: Double, m1: Double): Double {
    val u = (x / len).coerceIn(0.0, 1.0); val u2 = u * u; val u3 = u2 * u
    return (2 * u3 - 3 * u2 + 1) * p0 + (u3 - 2 * u2 + u) * len * m0 + (-2 * u3 + 3 * u2) * p1 + (u3 - u2) * len * m1
}

/**
 * Waktu lokal yang dipakai untuk mengambil frame sumber. [x] = waktu timeline - start (boleh di luar [0, dur]).
 * Tanpa transisi hasilnya sama persis dengan x.coerceIn(0, dur). Monoton naik, menyambung dengan kecepatan 1x ke bagian tengah klip.
 */
fun transLocal(c: Clip, x: Double, pad: TransPad, footage: Boolean = true): Double {
    val d = c.dur
    if (pad.head <= 0.0 && pad.tail <= 0.0) return x.coerceIn(0.0, d)
    // klip pendek: zona kepala dan ekor di DALAM klip tidak boleh bertumpang tindih
    val sum = pad.head + pad.tail
    val h1 = if (sum > d) d * pad.head / sum else pad.head
    val t1 = if (sum > d) d * pad.tail / sum else pad.tail
    // hanya video yang punya sisa footage (group tidak: isi di luar jendelanya tidak ikut ditampilkan).
    // footage = false: waktu ANIMASI (stiker, teks, efek, dock Motion), selalu di dalam [0, dur] dan tidak pernah diam
    val handles = footage && c.type == "media" && c.m?.kind == "video"
    if (pad.head > 0.0 && x < h1) {
        val a = -min(pad.head, if (handles) slackHead(c) else 0.0)
        if (x <= -pad.head) return a
        val len = pad.head + h1; val rate = (h1 - a) / len
        return hermite(x + pad.head, len, a, h1, rate, min(1.0, 2.8 * rate))
    }
    if (pad.tail > 0.0 && x > d - t1) {
        val a = d - t1
        val b = d + min(pad.tail, if (handles) slackTail(c) else 0.0)
        if (x >= d + pad.tail) return b
        val len = pad.tail + t1; val rate = (b - a) / len
        return hermite(x - a, len, a, b, min(1.0, 2.8 * rate), rate)
    }
    return x.coerceIn(0.0, d)
}

/** Waktu sumber (detik) klip media pada waktu lokal timeline [x], sudah termasuk transisi. */
fun transSrc(c: Clip, x: Double, pad: TransPad): Double {
    val s = clipSrcAt(c, transLocal(c, x, pad))
    return min(c.m?.srcDur ?: s, max(0.0, s))
}

/** Waktu sumber di ujung jalur [path] (group terluar -> klip daun) untuk waktu global [t]; identik dengan renderFrame. */
fun srcOnPath(path: List<TimeStep>, t: Double): Double {
    var tau = t
    for (i in 0 until path.size - 1) {
        val s = path[i]
        tau = transLocal(s.c, tau - s.c.start, s.pad).coerceIn(0.0, max(0.0, s.c.dur - 1e-4)) + s.c.inn
    }
    val leaf = path[path.size - 1]
    return transSrc(leaf.c, tau - leaf.c.start, leaf.pad)
}

/** Jalur waktu tiap klip daun (id -> group leluhur + klipnya). */
fun timePaths(p: Project): HashMap<String, List<TimeStep>> {
    val out = HashMap<String, List<TimeStep>>()
    fun walk(rows: List<Track>, path: List<TimeStep>, depth: Int) {
        for (tr in rows) for (i in tr.clips.indices) {
            val c = tr.clips[i]
            val step = path + TimeStep(c, transPad(tr.clips.getOrNull(i - 1), c, tr.clips.getOrNull(i + 1)))
            if (c.type != GROUP) out[c.id] = step
            else if (depth < MAX_DEPTH) walk(c.children, step, depth + 1)
        }
    }
    walk(p.tracks, emptyList(), 0)
    return out
}

/** Waktu animasi klip [c] (di dalam [0, dur]) pada waktu global [t], dengan transisi tetangganya di baris [rows]. */
fun animTimeIn(rows: List<Track>, c: Clip, t: Double): Double {
    for (tr in rows) {
        val i = tr.clips.indexOfFirst { it.id == c.id }
        if (i >= 0) return transLocal(c, t - c.start, transPad(tr.clips.getOrNull(i - 1), c, tr.clips.getOrNull(i + 1)), false)
    }
    return (t - c.start).coerceIn(0.0, c.dur)
}

/* ---- silang suara di sambungan transisi ---- */

/** [inAt] / [outAt] = titik sambungan (waktu global); half = setengah durasi transisi (0 = tidak ada); ext = perpanjangan dari sisa footage. */
data class AudioCross(val inAt: Double, val inHalf: Double, val inExt: Double, val outAt: Double, val outHalf: Double, val outExt: Double,
                      /** transisi pada group leluhur: isinya ikut memudar (tanpa perpanjangan) */ val outer: List<AudioCross> = emptyList())

fun audioCrosses(p: Project): HashMap<String, AudioCross> {
    val out = HashMap<String, AudioCross>()
    for (row in p.leafRows()) row.forEachIndexed { i, c ->
        val pad = transPad(row.getOrNull(i - 1), c, row.getOrNull(i + 1))
        if (pad.head > 0.0 || pad.tail > 0.0) {
            val free = !c.tmOn   // klip reverse / ramp / beku: suaranya tidak diperpanjang
            out[c.id] = AudioCross(c.start, pad.head, if (free) min(pad.head, max(0.0, slackHead(c))) else 0.0,
                c.start + c.dur, pad.tail, if (free) min(pad.tail, max(0.0, slackTail(c))) else 0.0)
        }
    }
    // group bertransisi: semua klip di dalamnya ikut bersilang di sambungan group
    fun walk(rows: List<Track>, offset: Double, fades: List<AudioCross>, depth: Int) {
        for (tr in rows) for (i in tr.clips.indices) {
            val c = tr.clips[i]
            if (c.type != GROUP) {
                if (fades.isNotEmpty()) out[c.id] = (out[c.id] ?: AudioCross(0.0, 0.0, 0.0, 0.0, 0.0, 0.0)).copy(outer = fades)
            } else if (depth < MAX_DEPTH) {
                val pad = transPad(tr.clips.getOrNull(i - 1), c, tr.clips.getOrNull(i + 1))
                val at = offset + c.start
                val mine = if (pad.head > 0.0 || pad.tail > 0.0) fades + AudioCross(at, pad.head, 0.0, at + c.dur, pad.tail, 0.0) else fades
                walk(c.children, at - c.inn, mine, depth + 1)
            }
        }
    }
    walk(p.tracks, 0.0, emptyList(), 0)
    return out
}

/** Pengali volume equal-power pada waktu global [t]. */
fun crossGain(x: AudioCross, t: Double): Double {
    var g = 1.0
    if (x.inHalf > 0.0) {
        val a = x.inAt - x.inExt
        g *= sin(((t - a) / (x.inAt + x.inHalf - a)).coerceIn(0.0, 1.0) * PI / 2)
    }
    if (x.outHalf > 0.0) {
        val a = x.outAt - x.outHalf
        g *= cos(((t - a) / (x.outAt + x.outExt - a)).coerceIn(0.0, 1.0) * PI / 2)
    }
    for (o in x.outer) g *= crossGain(o, t)
    return g
}

/* ---- overlap seperti CapCut: untuk sambungan yang kurang sisa footage ---- */

private fun needCut(c: Clip, half: Double, slack: Double): Double =
    if (c.type == "media" && c.m?.kind == "video" && !c.isFrozen) max(0.0, half - slack) else 0.0

/** Detik footage yang kurang di sambungan transisi klip [id] (0 = kedua sisi bisa jalan normal). */
fun transShort(p: Project, id: String, scope: List<String>): Double {
    for (tr in p.rowsAt(scope)) {
        val i = tr.clips.indexOfFirst { it.id == id }
        if (i <= 0) continue
        val c = tr.clips[i]; val prev = tr.clips[i - 1]
        val t = c.trans ?: return 0.0
        if (t.type == "none" || !adj(prev, c)) return 0.0
        return needCut(prev, t.dur / 2, slackTail(prev)) + needCut(c, t.dur / 2, slackHead(c))
    }
    return 0.0
}

/**
 * Potong sisa yang kurang dari ekor klip sebelumnya dan kepala klip ini, lalu rapatkan klip sesudahnya di baris yang sama
 * (total durasi berkurang, seperti CapCut). null = tidak perlu, atau klipnya terlalu pendek.
 */
fun Project.overlapTransition(id: String, scope: List<String>): Project? {
    val rows = rowsAt(scope)
    for (tr in rows) {
        val i = tr.clips.indexOfFirst { it.id == id }
        if (i <= 0) continue
        val c = tr.clips[i]; val prev = tr.clips[i - 1]
        val t = c.trans ?: return null
        if (t.type == "none" || !adj(prev, c)) return null
        val cutPrev = needCut(prev, t.dur / 2, slackTail(prev))
        val cutHead = needCut(c, t.dur / 2, slackHead(c))
        if (cutPrev + cutHead < 1e-3) return null
        val prevDur = r3(prev.dur - cutPrev); val dur = r3(c.dur - cutHead)
        if (prevDur < t.dur - 1e-6 || dur < t.dur - 1e-6) return null
        val a = if (cutPrev > 0) withTailDur(prev, prevDur) else prev
        val start = r3(a.start + a.dur)
        val b = if (cutHead > 0) c.copy(start = start, dur = dur, inn = windowInn(c, cutHead, dur), kf = shiftKf(c.kf, -cutHead))
                else c.copy(start = start)
        val follow = tr.clips.drop(i + 1)
        val starts = rippleStarts(follow, c.start + c.dur, b.start + b.dur)
        val clips = tr.clips.take(i - 1) + a + b + follow.mapIndexed { k, o -> o.copy(start = starts[k]) }
        return withRowsAt(scope, rows.map { if (it.id == tr.id) it.copy(clips = clips) else it })
    }
    return null
}
