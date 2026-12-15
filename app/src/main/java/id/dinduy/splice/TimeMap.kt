package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.*

/* =====================================================================================
 * TimeMap.kt — FASE 3: reverse, freeze frame, speed ramp (time remap). Logika murni (tanpa Android), diuji di TimeMapTest.
 *
 * Satu fungsi waktu untuk semua: [clipSrcAt] (waktu lokal klip -> waktu SUMBER). Preview, export, audio, filmstrip, dan gelombang
 * semuanya memakai fungsi ini, jadi tidak ada jalur yang bisa berbeda hasilnya.
 *
 * Model (field baru `Clip.tm`; null = klip lama, perilaku persis seperti dulu: sumber = inn + tl * speed):
 *  - Jendela sumber klip = [a, b]. a = `inn` (selalu ujung AWAL jendela di sumber). b TIDAK disimpan: diturunkan dari a + dur lewat profil
 *    kecepatan, jadi trim / split / ubah durasi tidak pernah membuat dua angka saling bertentangan.
 *  - Profil kecepatan v(s) = speed * g(s), s = waktu sumber ABSOLUT. g = kurva halus (PCHIP monoton, tidak pernah meleset di luar titik
 *    tetangganya, jadi kecepatan selalu positif) lewat titik-titik [RampPt]; di luar titik pertama / terakhir = ditahan.
 *  - T(s) = integral 1/v dari 0 sampai s = waktu timeline yang dibutuhkan untuk menempuh sumber 0..s. Maju: sumber(tl) = T^-1(T(a) + tl).
 *    Mundur (rev): sumber(tl) = T^-1(T(a) + dur - tl) (mulai dari b, turun ke a). dur = T(b) - T(a).
 *  - Titik kurva ada di koordinat sumber ABSOLUT, jadi membelah klip: kedua belahan mewarisi kurva yang sama dan menyambung mulus.
 *  - Freeze (frz): sumber diam di `inn`; dur bebas (klip hasil Freeze frame).
 * ===================================================================================== */

const val RAMP_MIN = 0.1
const val RAMP_MAX = 10.0
/** Panjang bawaan klip hasil Freeze frame (detik). */
const val FREEZE_DUR = 2.0

/** Titik kurva kecepatan: s = waktu sumber absolut (detik), v = kelipatan kecepatan (RAMP_MIN..RAMP_MAX). */
@Serializable data class RampPt(val s: Double, val v: Double)

@Serializable data class TimeSpec(
    val rev: Boolean = false,
    val frz: Boolean = false,
    val ramp: List<RampPt> = emptyList(),
) {
    @kotlinx.serialization.Transient @Volatile private var mp: TMapper? = null
    /** Pemeta waktu untuk speed dasar ini; dibuat sekali lalu dipakai ulang (thread render dan UI boleh memanggil bersamaan). */
    internal fun mapper(speed: Double): TMapper {
        val m = mp
        if (m != null && m.speed == speed) return m
        val n = TMapper(speed, ramp); mp = n; return n
    }
}

/** null bila semua default (klip kembali identik dengan klip lama). */
fun TimeSpec?.norm(): TimeSpec? = if (this == null || (!this.rev && !this.frz && this.ramp.isEmpty())) null else this

/* ---------------- pemeta waktu: integral kurva kecepatan ---------------- */

private const val RAMP_STEPS = 48

private fun pchipEnd(h0: Double, h1: Double, d0: Double, d1: Double): Double {
    var m = ((2 * h0 + h1) * d0 - h0 * d1) / (h0 + h1)
    if (sign(m) != sign(d0)) m = 0.0
    else if (sign(d0) != sign(d1) && abs(m) > 3 * abs(d0)) m = 3 * d0
    return m
}

/** Tangen Fritsch-Carlson: kurva monoton per segmen, tidak pernah melampaui nilai titik tetangganya. */
private fun pchipTangents(x: DoubleArray, y: DoubleArray): DoubleArray {
    val n = x.size; val m = DoubleArray(n)
    if (n < 2) return m
    val h = DoubleArray(n - 1) { x[it + 1] - x[it] }
    val d = DoubleArray(n - 1) { (y[it + 1] - y[it]) / h[it] }
    if (n == 2) { m[0] = d[0]; m[1] = d[0]; return m }
    for (i in 1 until n - 1) {
        if (d[i - 1] * d[i] <= 0.0) m[i] = 0.0
        else { val w1 = 2 * h[i] + h[i - 1]; val w2 = h[i] + 2 * h[i - 1]; m[i] = (w1 + w2) / (w1 / d[i - 1] + w2 / d[i]) }
    }
    m[0] = pchipEnd(h[0], h[1], d[0], d[1])
    m[n - 1] = pchipEnd(h[n - 2], h[n - 3], d[n - 2], d[n - 3])
    return m
}

private fun pchipEval(x: DoubleArray, y: DoubleArray, m: DoubleArray, s: Double): Double {
    val n = x.size
    if (n == 0) return 1.0
    if (n == 1 || s <= x[0]) return y[0]
    if (s >= x[n - 1]) return y[n - 1]
    var lo = 0; var hi = n - 1
    while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (x[mid] <= s) lo = mid else hi = mid }
    val h = x[lo + 1] - x[lo]; val u = (s - x[lo]) / h; val u2 = u * u; val u3 = u2 * u
    return (2 * u3 - 3 * u2 + 1) * y[lo] + (u3 - 2 * u2 + u) * h * m[lo] + (-2 * u3 + 3 * u2) * y[lo + 1] + (u3 - u2) * h * m[lo + 1]
}

/**
 * Pemeta kecepatan -> waktu untuk satu klip (speed dasar + titik kurva). Tabel kumulatif T(s) dibangun sekali;
 * T dan Tinv adalah pencarian biner + interpolasi linear (aman dipanggil tiap frame / tiap hop audio).
 */
internal class TMapper(val speed: Double, ramp: List<RampPt>) {
    private val sp = speed.coerceAtLeast(.01)
    private val xs: DoubleArray
    private val ys: DoubleArray
    private val ms: DoubleArray
    private val n: Int
    private val ts: DoubleArray
    private val tt: DoubleArray
    private val v0: Double
    private val v1: Double

    init {
        val sorted = ramp.sortedBy { it.s }
        val keep = ArrayList<RampPt>()
        for (p in sorted) if (keep.isEmpty() || p.s - keep[keep.size - 1].s > 1e-6) keep.add(p)
        n = keep.size
        xs = DoubleArray(n) { keep[it].s }
        ys = DoubleArray(n) { keep[it].v.coerceIn(RAMP_MIN, RAMP_MAX) }
        ms = pchipTangents(xs, ys)
        v0 = sp * (if (n > 0) ys[0] else 1.0)
        v1 = sp * (if (n > 0) ys[n - 1] else 1.0)
        if (n >= 2) {
            val total = (n - 1) * RAMP_STEPS + 1
            val a = DoubleArray(total); val b = DoubleArray(total)
            a[0] = xs[0]; b[0] = 0.0
            var k = 0; var acc = 0.0; var prevInv = 1.0 / (sp * pchipEval(xs, ys, ms, xs[0]).coerceIn(RAMP_MIN, RAMP_MAX))
            for (i in 0 until n - 1) {
                val h = xs[i + 1] - xs[i]
                for (j in 1..RAMP_STEPS) {
                    val s = xs[i] + h * j / RAMP_STEPS
                    val inv = 1.0 / (sp * pchipEval(xs, ys, ms, s).coerceIn(RAMP_MIN, RAMP_MAX))
                    k++; acc += (prevInv + inv) * .5 * (h / RAMP_STEPS)
                    a[k] = s; b[k] = acc; prevInv = inv
                }
            }
            ts = a; tt = b
        } else { ts = DoubleArray(0); tt = DoubleArray(0) }
    }

    /** Kelipatan kecepatan TOTAL (speed x kurva) di waktu sumber s. */
    fun speedAt(s: Double): Double = sp * pchipEval(xs, ys, ms, s).coerceIn(RAMP_MIN, RAMP_MAX)

    /** Waktu timeline (detik) untuk menempuh sumber dari 0 sampai s (hanya selisihnya yang bermakna). */
    fun T(s: Double): Double {
        if (n == 0) return s / sp
        if (n == 1) return s / v0
        if (s <= ts[0]) return (s - ts[0]) / v0
        val last = ts.size - 1
        if (s >= ts[last]) return tt[last] + (s - ts[last]) / v1
        var lo = 0; var hi = last
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (ts[mid] <= s) lo = mid else hi = mid }
        val f = (s - ts[lo]) / (ts[hi] - ts[lo])
        return tt[lo] + (tt[hi] - tt[lo]) * f
    }

    /** Kebalikan T: waktu sumber untuk waktu timeline x. */
    fun Tinv(x: Double): Double {
        if (n == 0) return x * sp
        if (n == 1) return x * v0
        if (x <= tt[0]) return ts[0] + (x - tt[0]) * v0
        val last = tt.size - 1
        if (x >= tt[last]) return ts[last] + (x - tt[last]) * v1
        var lo = 0; var hi = last
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (tt[mid] <= x) lo = mid else hi = mid }
        val f = (x - tt[lo]) / (tt[hi] - tt[lo])
        return ts[lo] + (ts[hi] - ts[lo]) * f
    }
}

/* ---------------- sifat klip ---------------- */

/** Klip punya pengaturan waktu khusus (mundur / beku / kurva). false = klip lama, jalur lama persis. */
val Clip.tmOn: Boolean get() { val t = tm ?: return false; return t.rev || t.frz || t.ramp.isNotEmpty() }
val Clip.isFrozen: Boolean get() = tm?.frz == true
val Clip.isReversed: Boolean get() { val t = tm ?: return false; return t.rev && !t.frz }
val Clip.hasRamp: Boolean get() { val t = tm ?: return false; return t.ramp.isNotEmpty() && !t.frz }

private fun mapperOf(c: Clip): TMapper? { val t = c.tm ?: return null; if (t.frz || t.ramp.isEmpty()) return null; return t.mapper(c.speed) }
private fun fT(c: Clip, s: Double): Double { val m = mapperOf(c); return if (m == null) s / c.speed else m.T(s) }
private fun fTi(c: Clip, x: Double): Double { val m = mapperOf(c); return if (m == null) x * c.speed else m.Tinv(x) }

/** Kelipatan kecepatan total klip di waktu sumber s (konstan bila tanpa kurva). */
fun clipSpeedAt(c: Clip, s: Double): Double { val m = mapperOf(c); return if (m == null) c.speed else m.speedAt(s) }

/** Waktu SUMBER (detik) untuk waktu lokal klip tl. Klip lama (tm null) = inn + tl * speed, persis seperti dulu. */
fun clipSrcAt(c: Clip, tl: Double): Double {
    val t = c.tm ?: return c.inn + tl * c.speed
    if (t.frz) return c.inn
    val a = fT(c, c.inn)
    return max(0.0, fTi(c, if (t.rev) a + c.dur - tl else a + tl))
}

/** Ujung jendela sumber (b). Klip beku: sama dengan inn. */
fun clipSrcEnd(c: Clip): Double {
    val t = c.tm ?: return c.inn + c.dur * c.speed
    if (t.frz) return c.inn
    return fTi(c, fT(c, c.inn) + c.dur)
}

/** Panjang sumber yang ditempuh klip (detik sumber). */
fun clipSrcSpan(c: Clip): Double = abs(clipSrcEnd(c) - c.inn)

/** Kecepatan rata-rata (detik sumber per detik timeline), dipakai untuk menentukan jarak frame filmstrip. */
fun clipAvgSpeed(c: Clip): Double = if (c.dur > 1e-6 && !c.isFrozen) (clipSrcSpan(c) / c.dur).coerceAtLeast(.02) else c.speed

/* ---------------- batas panjang / trim / split yang sadar waktu ---------------- */

/** Berapa detik lagi klip boleh MEMANJANG di ekor (kanan di timeline) sampai sumber habis. */
fun slackTail(c: Clip): Double {
    val m = c.m
    if (c.type != "media" || m == null) return 3600.0
    val t = c.tm ?: return max(0.0, (m.srcDur - c.inn) / c.speed - c.dur)
    if (t.frz) return 3600.0
    return max(0.0, if (!t.rev) fT(c, m.srcDur) - fT(c, clipSrcEnd(c)) else fT(c, c.inn) - fT(c, 0.0))
}

/** Berapa detik lagi klip boleh MEMANJANG di kepala (kiri di timeline). Selain media / group: tak terbatas. */
fun slackHead(c: Clip): Double {
    if (c.type == GROUP) return c.inn / c.speed
    val m = c.m
    if (c.type != "media" || m == null) return Double.POSITIVE_INFINITY
    if (m.kind == "image") return Double.POSITIVE_INFINITY   // gambar tidak punya "awal media": kepala bebas dipanjangkan
    val t = c.tm ?: return c.inn / c.speed
    if (t.frz) return Double.POSITIVE_INFINITY
    return max(0.0, if (!t.rev) fT(c, c.inn) - fT(c, 0.0) else fT(c, m.srcDur) - fT(c, clipSrcEnd(c)))
}

/** Durasi maksimum klip (ekor dipanjangkan sampai sumber habis). Klip lama: (srcDur - inn) / speed. */
fun maxDurOf(c: Clip): Double {
    val m = c.m
    if (c.type != "media" || m == null) return 3600.0
    if (c.tm == null) return (m.srcDur - c.inn) / c.speed
    return c.dur + slackTail(c)
}

/** `inn` baru bila kepala klip c0 dipotong (delta > 0) atau dipanjangkan (delta < 0) sebesar delta detik. dur diatur pemanggil. */
fun headInn(c0: Clip, delta: Double): Double {
    val t = c0.tm ?: return max(0.0, c0.inn + delta * c0.speed)
    if (t.frz || t.rev) return c0.inn
    return max(0.0, clipSrcAt(c0, delta))
}

/** `inn` baru bila ekor klip c0 dibuat sepanjang newDur. Hanya klip mundur yang berubah (jendelanya tumbuh ke awal sumber). */
fun tailInn(c0: Clip, newDur: Double): Double {
    val t = c0.tm ?: return c0.inn
    if (t.frz || !t.rev) return c0.inn
    return max(0.0, fTi(c0, fT(c0, clipSrcEnd(c0)) - newDur))
}

/** (inn belahan kiri, inn belahan kanan) saat klip dibelah di cut detik. Kedua belahan menyambung tepat di sumber. */
fun splitInns(c: Clip, cut: Double): Pair<Double, Double> {
    val t = c.tm ?: return c.inn to c.inn + cut * c.speed
    if (t.frz) return c.inn to c.inn
    val s = clipSrcAt(c, cut)
    return if (t.rev) s to c.inn else c.inn to s
}

/** `inn` klip yang dipangkas jendela group: kepala dipotong headCut detik, panjang akhir newDur (ekor ikut terpotong). */
fun windowInn(c: Clip, headCut: Double, newDur: Double): Double {
    val t = c.tm ?: return c.inn + headCut * c.speed
    if (t.frz) return c.inn
    if (!t.rev) return max(0.0, clipSrcAt(c, headCut))
    return max(0.0, fTi(c, fT(c, clipSrcAt(c, headCut)) - newDur))
}

/** Panjangkan / pendekkan ekor klip ke newDur dengan jendela sumber yang konsisten. */
fun withTailDur(c: Clip, newDur: Double): Clip = c.copy(dur = newDur, inn = tailInn(c, newDur))

/* ---------------- ubah profil waktu ---------------- */

/**
 * Ganti speed dasar / pengaturan waktu dengan JENDELA SUMBER tetap [a, b]; dur dihitung ulang (audio ikut karena mixer memakai profil yang sama).
 * [lim] = batas panjang (mis. jarak ke klip berikutnya); bila terlampaui jendela memendek di ekor. Klip beku: dur tidak berubah.
 */
fun retime(c: Clip, speed: Double, tm: TimeSpec?, lim: Double = Double.POSITIVE_INFINITY): Clip {
    val a = c.inn; val b = clipSrcEnd(c)
    val c2 = c.copy(speed = speed, tm = tm.norm())
    if (c2.isFrozen) return c2
    val d = fT(c2, b) - fT(c2, a)
    return c2.copy(dur = r3(min(d, lim).coerceAtLeast(.1)))
}

fun setReverse(c: Clip, on: Boolean, lim: Double = Double.POSITIVE_INFINITY): Clip =
    retime(c, c.speed, (c.tm ?: TimeSpec()).copy(rev = on), lim)

/** Titik kurva yang valid: urut, s unik, v dalam batas. */
fun cleanRamp(p: List<RampPt>): List<RampPt> {
    val out = ArrayList<RampPt>()
    for (q in p.sortedBy { it.s }) {
        if (out.isNotEmpty() && q.s - out[out.size - 1].s < 1e-4) continue
        out.add(RampPt(r3(q.s), (q.v * 1000).roundToInt() / 1000.0).let { it.copy(v = it.v.coerceIn(RAMP_MIN, RAMP_MAX)) })
    }
    return out
}

/** Pasang kurva kecepatan (titik kosong = hapus kurva). Jendela sumber tetap, dur menyesuaikan. */
fun withRamp(c: Clip, pts: List<RampPt>, lim: Double = Double.POSITIVE_INFINITY): Clip {
    val clean = cleanRamp(pts)
    return retime(c, c.speed, (c.tm ?: TimeSpec()).copy(ramp = clean), lim)
}

/** Kurva awal dari kecepatan konstan klip: dua titik datar di ujung jendela (durasi tidak berubah). speed dilebur ke titik supaya sumbu grafik = kecepatan sebenarnya. */
fun rampFromConstant(c: Clip): Clip {
    val a = c.inn; val b = max(clipSrcEnd(c), a + .1); val v = c.speed.coerceIn(RAMP_MIN, RAMP_MAX)
    return retime(c, 1.0, (c.tm ?: TimeSpec()).copy(ramp = listOf(RampPt(a, v), RampPt(b, v))))
}

val RAMP_PRESETS: List<Pair<String, String>> = listOf(
    "montage" to "Montage", "hero" to "Hero time", "bullet" to "Bullet time", "flashin" to "Flash in", "flashout" to "Flash out",
)

/** Titik preset untuk jendela sumber [a, b]. Posisi titik dinormalkan ke jendela, jadi preset pas di klip sepanjang apa pun. */
fun rampPreset(id: String, a: Double, b: Double): List<RampPt> {
    val u: List<Pair<Double, Double>> = when (id) {
        "montage" -> listOf(0.0 to .6, .3 to 2.5, .7 to 2.5, 1.0 to .6)
        "hero" -> listOf(0.0 to 1.6, .35 to .3, .65 to .3, 1.0 to 1.6)
        "bullet" -> listOf(0.0 to 3.0, .35 to .5, .5 to .1, .65 to .5, 1.0 to 3.0)
        "flashin" -> listOf(0.0 to 6.0, .3 to 1.0, 1.0 to 1.0)
        "flashout" -> listOf(0.0 to 1.0, .7 to 1.0, 1.0 to 6.0)
        else -> return emptyList()
    }
    val w = max(b - a, .1)
    return u.map { RampPt(a + it.first * w, it.second) }
}

/** Terapkan perubahan waktu ke satu klip dan dorong klip-klip sesudahnya di baris yang sama bila panjangnya berubah (seperti trim kanan). */
fun reTimeClip(p: Project, id: String, f: (Clip) -> Clip): Project {
    val fd = p.find(id) ?: return p; val c = fd.c
    val c2 = f(c)
    val follow = p.rowsAt(fd.path).getOrNull(fd.ti)?.clips?.drop(fd.ci + 1) ?: emptyList()
    var out = p.mapClip(id) { c2 }
    if (abs(c2.dur - c.dur) > 1e-9) {
        val starts = rippleStarts(follow, c.start + c.dur, c.start + c2.dur)
        follow.forEachIndexed { i, o -> out = out.mapClip(o.id) { it.copy(start = starts[i]) } }
    }
    return out
}

/* ---------------- freeze frame ---------------- */

/**
 * Freeze frame: tahan SATU frame di waktu t (waktu container) jadi klip baru sepanjang [dur].
 * Playhead di dalam klip = klip dibelah dan klip beku disisipkan di tengah; di tepi (<= 0,1 dtk) = disisipkan tepat sebelum / sesudah klip.
 * Klip sesudahnya di baris yang sama bergeser (ripple) sebesar dur. Klip beku mewarisi tampilan klip di detik itu (nilai keyframe dipanggang),
 * efek, blend, mask / key / warp, dan senyap. Mengembalikan (proyek baru, id klip beku) atau null bila tidak sah.
 */
fun freezeClipAt(p: Project, t: Double, selId: String, scope: List<String> = emptyList(), dur: Double = FREEZE_DUR): Pair<Project, String>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    var ti = -1; var ci = -1
    for (i in rows.indices) { val j = rows[i].clips.indexOfFirst { it.id == selId }; if (j >= 0) { ti = i; ci = j; break } }
    if (ti < 0) return null
    val c = rows[ti].clips[ci]
    val m = c.m ?: return null
    if (c.type != "media" || m.kind != "video" || c.isFrozen) return null
    if (t < c.start - 1e-6 || t > c.start + c.dur + 1e-6) return null
    val cut = (t - c.start).coerceIn(0.0, c.dur)
    val src = min(clipSrcAt(c, cut), max(0.0, m.srcDur - .05))
    var fz = c.copy(
        id = uid("c"), trans = null, speed = 1.0, inn = r3(src), dur = r3(dur.coerceAtLeast(.2)), kf = emptyMap(),
        tm = TimeSpec(frz = true), au = c.au.copy(mute = true, fi = 0.0, fo = 0.0),
    )
    for (k in keyedProps(c)) if (!c.kf[k].isNullOrEmpty()) fz = setBase(fz, k, evalProp(c, k, cut))
    val d = fz.dur
    val atHead = cut <= .1; val atTail = cut >= c.dur - .1
    var work = p
    val at: Double
    if (!atHead && !atTail) { val sp = splitClip(p, t, selId, scope) ?: return null; work = sp.first; at = r3(t) }
    else at = if (atHead) c.start else r3(c.start + c.dur)
    val rows2 = work.rowsAt(scope)
    if (ti >= rows2.size) return null
    val row = rows2[ti]
    val moved = row.clips.map { o ->
        if (o.start >= at - 1e-6) { val m2 = o.copy(start = r3(o.start + d)); if (o.start <= at + 1e-6) m2.copy(trans = null) else m2 } else o
    }
    val withFz = (moved + fz.copy(start = r3(at))).sortedBy { it.start }
    val out = work.withRowsAt(scope, rows2.mapIndexed { i, tk -> if (i == ti) tk.copy(clips = withFz) else tk })
    return out to fz.id
}

/** Keterangan pendek di label klip: " · freeze", " · reverse", " · curve" (kosong untuk klip lama). */
fun timeTag(c: Clip): String = when {
    c.isFrozen -> " · freeze"
    else -> (if (c.isReversed) " · reverse" else "") + (if (c.hasRamp) " · curve" else "")
}
