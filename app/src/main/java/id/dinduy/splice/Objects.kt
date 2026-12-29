package id.dinduy.splice

import kotlin.math.*

/* =====================================================================================
 * Objects.kt — group sebagai klip sungguhan (PURE, tanpa Android/Compose).
 *
 * Model: group = Clip(type = "group") dengan `children` (timeline dalam, waktu anak RELATIF ke awal timeline dalam).
 * Jendela: Clip.start/dur di timeline induk, Clip.inn = offset ke timeline dalam; tau = (t - start) + inn.
 * Transform group = base/kf/ax/ay milik klip group itu sendiri, waktu LOKAL klip. Pivot (ax, ay) di ruang anak:
 *   dunia = a + g.xy + s·R(r)·(q − a). Klip daun: anchor dilipat ke posisi (lihat [anchorFold]).
 * ===================================================================================== */

/* ================= klip daun (waktu ABSOLUT, terpangkas jendela group leluhur) ================= */

private fun collectLeafRows(rows: List<Track>, offset: Double, lo: Double, hi: Double, hid: Boolean, lck: Boolean, depth: Int, out: ArrayList<List<Clip>>) {
    for (tr in rows) {
        val mine = ArrayList<Clip>()
        for (c in tr.clips) {
            val aS = offset + c.start; val aE = aS + c.dur
            val hh = hid || c.hidden; val ll = lck || c.locked
            if (c.type == GROUP) {
                if (depth >= MAX_DEPTH) continue
                val nlo = max(lo, aS); val nhi = min(hi, aE)
                if (nhi - nlo <= 1e-6) continue
                collectLeafRows(c.children, aS - c.inn, nlo, nhi, hh, ll, depth + 1, out)
            } else {
                val s = max(lo, aS); val e = min(hi, aE)
                if (e - s <= 1e-6) continue
                val d = s - aS
                val same = d <= 1e-9 && abs(e - aE) < 1e-9 && offset == 0.0 && hh == c.hidden && ll == c.locked
                mine.add(if (same) c else c.copy(start = s, dur = e - s, inn = if (c.type == "media") windowInn(c, d, e - s) else c.inn,
                    kf = if (d > 1e-9) shiftKf(c.kf, -d) else c.kf, hidden = hh, locked = ll))
            }
        }
        if (mine.isNotEmpty()) out.add(mine.sortedBy { it.start })
    }
}

private class LeafCache(val p: Project, val rows: List<List<Clip>>, val flat: List<Clip>)
@Volatile private var leafCache: LeafCache? = null

private fun leafCacheOf(p: Project): LeafCache {
    val c = leafCache; if (c != null && c.p === p) return c
    val out = ArrayList<List<Clip>>()
    collectLeafRows(p.tracks, 0.0, 0.0, Double.POSITIVE_INFINITY, false, false, 0, out)
    val n = LeafCache(p, out, out.flatten()); leafCache = n; return n
}

/** SATU helper untuk semua kode yang butuh "semua klip": klip daun, start/dur ABSOLUT, inn & dur sudah dipangkas jendela semua group leluhur, hidden/locked terwarisi. Di-cache per instance Project. */
fun Project.leafClips(): List<Clip> = leafCacheOf(this).flat
/** Klip daun dikelompokkan per baris container (urut start) — untuk rantai decoder yang menyambung klip berurutan. */
fun Project.leafRows(): List<List<Clip>> = leafCacheOf(this).rows

/* ================= komposisi transform ================= */

/** Anchor klip daun dilipat ke posisi: (x, y) = posisi pusat konten. */
fun anchorFold(c: Clip, pr: Props): Props {
    if (c.type == GROUP || (c.ax == 0.0 && c.ay == 0.0)) return pr
    val (ox, oy) = linApply(linOf(pr), c.ax, c.ay)
    return pr.copy(x = pr.x - ox, y = pr.y - oy)
}

/** Terapkan transform group `g` (props `gp` pada waktu lokal group) ke node: dunia = a + g.xy + s·R(r)·(q − a). Opacity DIKALIKAN. */
fun composeGroup(g: Clip, gp: Props, x: Double, y: Double, s: Double, r: Double, o: Double): Props {
    val a = Math.toRadians(gp.r); val cs = cos(a) * gp.s; val sn = sin(a) * gp.s
    val dx = x - g.ax; val dy = y - g.ay
    return Props(g.ax + gp.x + cs * dx - sn * dy, g.ay + gp.y + sn * dx + cs * dy, s * gp.s, r + gp.r, o * gp.o)
}

/** Titik (x, y) di ruang container group `g` -> ruang induknya: a + g.xy + L·(q − a), L = transform group (skala X/Y, skew, rotasi). */
fun groupPoint(g: Clip, gp: Props, x: Double, y: Double): Pair<Double, Double> {
    val (ox, oy) = linApply(linOf(gp), x - g.ax, y - g.ay)
    return (g.ax + gp.x + ox) to (g.ay + gp.y + oy)
}

/**
 * Terapkan transform group `g` ke props node `q` (opacity TIDAK dikalikan; pemanggil yang mengurus). Transform seragam memakai jalur lama (eksak);
 * bila group atau node diregangkan / di-skew, matriks digabung lalu diuraikan kembali (R · K(skx) · S) tanpa mengubah tampilan.
 */
fun composeGroupP(g: Clip, gp: Props, q: Props): Props {
    val (nx, ny) = groupPoint(g, gp, q.x, q.y)
    if (gp.isUniform() && q.isUniform()) return Props(nx, ny, q.s * gp.s, q.r + gp.r, q.o)
    val d = linDecompose(linMul(linOf(gp), linOf(q)), q.r + gp.r)
    return Props(nx, ny, d.s, d.r, q.o, d.ar, d.skx, 0.0)
}

/** Matriks dunia isi group [a, b, c, d, tx, ty]: titik di ruang group terdalam -> kanvas. [chain] = group terluar dulu; setara dengan [composeGroupP]. */
fun groupSpace(chain: List<Pair<Clip, Props>>): DoubleArray {
    var m = doubleArrayOf(1.0, 0.0, 0.0, 1.0); var tx = 0.0; var ty = 0.0
    for (k in chain.indices.reversed()) {
        val (g, gp) = chain[k]
        val (nx, ny) = groupPoint(g, gp, tx, ty)
        m = linMul(linOf(gp), m); tx = nx; ty = ny
    }
    return doubleArrayOf(m[0], m[1], m[2], m[3], tx, ty)
}

/** Group-group di scope (terluar -> terdalam) beserta props-nya pada waktu GLOBAL t. */
fun scopeFrames(p: Project, scope: List<String>, t: Double): List<Pair<Clip, Props>> {
    val out = ArrayList<Pair<Clip, Props>>(); var rows = p.tracks; var tau = t
    for (id in scope) {
        val g = rows.firstNotNullOfOrNull { tr -> tr.clips.firstOrNull { it.id == id && it.type == GROUP } } ?: break
        val local = tau - g.start
        out.add(g to propsAt(g, local.coerceIn(0.0, g.dur)))
        tau = local + g.inn; rows = g.children
    }
    return out
}

/** Waktu container (timeline dalam scope) untuk waktu global t. Scope kosong -> t. */
fun scopeTime(p: Project, scope: List<String>, t: Double): Double {
    var rows = p.tracks; var tau = t
    for (id in scope) {
        val g = rows.firstNotNullOfOrNull { tr -> tr.clips.firstOrNull { it.id == id && it.type == GROUP } } ?: break
        tau = (tau - g.start) + g.inn; rows = g.children
    }
    return tau
}

/** Kebalikan [scopeTime]: waktu container -> waktu global (offset kumulatif). */
fun scopeToGlobal(p: Project, scope: List<String>, tc: Double): Double {
    val off = scopeTime(p, scope, 0.0)   // tc = t + off  (linear)
    return tc - off
}

/** (skala total, rotasi total derajat) group di scope pada waktu global t. */
fun parentScaleRot(p: Project, scope: List<String>, t: Double): Pair<Double, Double> {
    var s = 1.0; var r = 0.0
    for ((_, gp) in scopeFrames(p, scope, t)) { s *= gp.s; r += gp.r }
    return s to r
}

/** Geseran di ruang dunia (px kanvas) -> geseran di ruang container scope. */
fun worldDeltaToLocal(p: Project, scope: List<String>, t: Double, dx: Double, dy: Double): Pair<Double, Double> {
    val inv = linInv(parentLin(p, scope, t)) ?: return 0.0 to 0.0
    return linApply(inv, dx, dy)
}

/** Matriks linear gabungan semua group di scope (terluar · ... · terdalam) pada waktu global t. */
fun parentLin(p: Project, scope: List<String>, t: Double): DoubleArray {
    var m = linId()
    for ((_, gp) in scopeFrames(p, scope, t)) m = linMul(m, linOf(gp))
    return m
}

/** Titik (x, y) di ruang container scope -> ruang dunia (kanvas) pada waktu global t. */
fun worldPoint(p: Project, scope: List<String>, t: Double, x0: Double, y0: Double): Pair<Double, Double> {
    var x = x0; var y = y0
    for ((g, gp) in scopeFrames(p, scope, t).reversed()) { val q = groupPoint(g, gp, x, y); x = q.first; y = q.second }
    return x to y
}

/** Pivot dunia sebuah group (di container `scope`) pada waktu global t. */
fun groupPivotWorld(p: Project, scope: List<String>, id: String, t: Double): Pair<Double, Double>? {
    val g = p.rowsAt(scope).firstNotNullOfOrNull { tr -> tr.clips.firstOrNull { it.id == id && it.type == GROUP } } ?: return null
    val tc = scopeTime(p, scope, t); val gp = propsAt(g, (tc - g.start).coerceIn(0.0, g.dur))
    return worldPoint(p, scope, t, g.ax + gp.x, g.ay + gp.y)
}

/* ================= nilai properti objek (klip ATAU group — keduanya Clip) ================= */

/** Nilai properti x/y/s/r/o sebuah objek pada waktu container `tc`. */
fun objValue(p: Project, id: String, k: String, tc: Double): Double {
    val c = p.find(id)?.c ?: return 0.0
    return evalProp(c, k, (tc - c.start).coerceIn(0.0, c.dur))
}
/** Ubah properti objek lewat setPropAt (base bila belum armed, auto-keyframe di playhead container bila armed). */
fun setObjProp(p: Project, id: String, k: String, v: Double, tc: Double): Project = p.mapClip(id) { setPropAt(it, k, v, tc) }
fun keyObject(p: Project, id: String, tc: Double): Project = p.mapClip(id) { keyHere(it, tc) }
fun objKfTimes(p: Project, id: String): List<Double> {
    val c = p.find(id)?.c ?: return emptyList()
    return kfTimesVisible(c).map { r3(c.start + it) }
}

/** Locked / hidden EFEKTIF: termasuk yang diwarisi dari group leluhur. */
fun Project.isLockedId(id: String): Boolean { val f = find(id) ?: return false; return f.c.locked || f.path.any { find(it)?.c?.locked == true } }
fun Project.isHiddenId(id: String): Boolean { val f = find(id) ?: return false; return f.c.hidden || f.path.any { find(it)?.c?.hidden == true } }

fun setHidden(p: Project, ids: List<String>, v: Boolean): Project { var q = p; for (id in ids) q = q.mapClip(id) { it.copy(hidden = v) }; return q }
fun setLocked(p: Project, ids: List<String>, v: Boolean): Project { var q = p; for (id in ids) q = q.mapClip(id) { it.copy(locked = v) }; return q }

/**
 * Ubah anchor klip TANPA menggeser tampilannya: posisi dikompensasi bila properti posisi tidak beranimasi.
 * Untuk group: pindahkan pivot (offset dikompensasi: T2 = T + (A − A2) + M(A2 − A)).
 */
fun setAnchor(c: Clip, ax: Double, ay: Double, tl: Double): Clip {
    val animated = listOf("x", "y", "s", "r", "ar", "skx", "sky").any { !c.kf[it].isNullOrEmpty() }
    if (animated) return c.copy(ax = ax, ay = ay)
    val dx = ax - c.ax; val dy = ay - c.ay
    val (mx, my) = linApply(linOf(Props(0.0, 0.0, c.base.s, c.base.r, 1.0, c.base.ar, c.base.skx, c.base.sky)), dx, dy)
    if (c.type == GROUP) return c.copy(ax = ax, ay = ay, base = c.base.copy(x = c.base.x - dx + mx, y = c.base.y - dy + my))
    return c.copy(ax = ax, ay = ay, base = c.base.copy(x = c.base.x + mx, y = c.base.y + my))
}

/** Durasi klip (batas aman): minimal .2 dtk, maksimal sisa sumber media & tidak menabrak klip berikutnya di baris container yang sama. */
fun setClipDuration(p: Project, id: String, d: Double): Project {
    val f = p.find(id) ?: return p; val c = f.c
    val follow = p.rowsAt(f.path).getOrNull(f.ti)?.clips?.drop(f.ci + 1) ?: emptyList()
    val mx = maxDurOf(c)
    val nd = r3(d.coerceAtLeast(.2).coerceAtMost(max(.2, mx)))
    val starts = rippleStarts(follow, c.start + c.dur, c.start + nd)
    var out = p.mapClip(id) { withTailDur(it, nd) }
    follow.forEachIndexed { i, o -> out = out.mapClip(o.id) { it.copy(start = starts[i]) } }
    return out
}

/* ================= group / ungroup ================= */

private fun nodePos(c: Clip, tc: Double): Pair<Double, Double> {
    val t = (tc - c.start).coerceIn(0.0, c.dur)
    val pr = anchorFold(c, propsAt(c, t))
    return if (c.type == GROUP) (c.ax + pr.x) to (c.ay + pr.y) else pr.x to pr.y
}

/**
 * Kelompokkan objek di container `scope` (waktu container `tc`) jadi SATU klip group: start = awal rentang, dur = panjang rentang,
 * anak dengan start relatif, baris relatif terjaga. Klip group menempati baris anggota terdepan bila muat, jika tidak baris baru di posisi itu.
 */
fun groupObjects(p: Project, ids: List<String>, tc: Double, scope: List<String> = emptyList()): Pair<Project, String>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    val want = ids.toSet()
    val members = rows.flatMap { it.clips }.filter { it.id in want }
    if (members.size < 2) return null
    val s0 = members.minOf { it.start }; val e0 = members.maxOf { it.start + it.dur }
    val rowIdx = rows.indices.filter { i -> rows[i].clips.any { it.id in want } }
    val childRows = rowIdx.map { i -> Track(uid("t"), rows[i].clips.filter { it.id in want }.map { it.copy(start = r3(it.start - s0), gid = null) }.sortedBy { it.start }) }
    val pos = members.map { nodePos(it, tc) }
    val gid = uid("g")
    val nameN = 1 + rows.flatMap { it.clips }.count { it.type == GROUP }
    val g = Clip(gid, GROUP, "Group $nameN", r3(s0), r3(e0 - s0), ax = r3(pos.map { it.first }.average()), ay = r3(pos.map { it.second }.average()), children = childRows)
    val front = rowIdx.first()
    val stripped = rows.map { t -> t.copy(clips = t.clips.filter { it.id !in want }) }
    val nr = if (fitsIn(stripped[front], g, g.start)) stripped.mapIndexed { i, t -> if (i == front) t.copy(clips = t.clips + g) else t }
             else stripped.toMutableList().also { it.add(front, Track(uid("t"), listOf(g))) }
    return sortNorm(p.withRowsAt(scope, nr)) to gid
}

private val LINEAR = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
private fun easeAt(list: List<Kf>?, t: Double): Ease? = list?.firstOrNull { abs(it.t - t) < .0015 }?.ease

/**
 * Panggang transform group `g` ke node anak `n` (waktu anak: container induk, sudah start absolut). `shift` = (n.start − g.start):
 * waktu lokal group u = (waktu lokal anak) + shift. Tampilan TIDAK berubah. Anchor klip daun dihitung (lipat -> transform -> buka lipat).
 * Group statis: waktu & easing key anak terjaga; group beranimasi: disampel (antar-sampel linear), animasi anak tetap hidup.
 */
private fun bakeNode(n: Clip, g: Clip, shift: Double): Clip {
    val isG = n.type == GROUP
    fun real(pr: Props): Pair<Double, Double> { val f = anchorFold(n, pr); return if (isG) (n.ax + f.x) to (n.ay + f.y) else f.x to f.y }
    /** posisi dasar baru dari posisi-nyata baru (balik dari [real]); `lin` = matriks akhir node */
    fun back(qx: Double, qy: Double, lin: DoubleArray): Pair<Double, Double> {
        if (isG) return (qx - n.ax) to (qy - n.ay)
        val (ox, oy) = linApply(lin, n.ax, n.ay)
        return (qx + ox) to (qy + oy)
    }
    /** Props akhir node (di ruang induk group) untuk props node `pr` dan props group `gp`; opacity dikalikan. */
    fun baked(pr: Props, gp: Props): Props {
        val rl = real(pr); val q = groupPoint(g, gp, rl.first, rl.second)
        val d = linDecompose(linMul(linOf(gp), linOf(pr)), pr.r + gp.r)
        val lin = linOf(d.s, d.s * d.ar, d.skx, 0.0, d.r)
        val b = back(q.first, q.second, lin)
        return Props(b.first, b.second, d.s, d.r, pr.o * gp.o, d.ar, d.skx, 0.0)
    }
    val static = g.kf.values.all { it.isEmpty() }
    val kf = n.kf.toMutableMap()
    val gp0 = propsAt(g, 0.0)
    if (static && gp0.isUniform()) {
        // group statis & seragam: s dikali, r ditambah, ar / skew tidak berubah; waktu & easing key anak terjaga
        val gp = gp0
        fun mapK(k: String, f: (Double) -> Double) { val l = kf[k]; if (!l.isNullOrEmpty()) kf[k] = l.map { it.copy(v = f(it.v)) } }
        mapK("s") { it * gp.s }; mapK("r") { it + gp.r }; mapK("o") { it * gp.o }
        val times = listOf("x", "y", "s", "r", "ar", "skx", "sky").flatMap { k -> (n.kf[k] ?: emptyList()).map { it.t } }.distinct().sorted()
        fun posAt(t: Double): Pair<Double, Double> { val b = baked(propsAt(n, t), gp); return b.x to b.y }
        if (times.isNotEmpty()) {
            val xl = n.kf["x"]; val yl = n.kf["y"]
            kf["x"] = times.map { Kf(it, posAt(it).first, easeAt(xl, it) ?: easeAt(yl, it) ?: Ease()) }
            kf["y"] = times.map { Kf(it, posAt(it).second, easeAt(yl, it) ?: easeAt(xl, it) ?: Ease()) }
        }
        val b0 = posAt(0.0)
        return n.copy(base = n.base.copy(x = b0.first, y = b0.second, s = n.base.s * gp.s, r = n.base.r + gp.r, o = n.base.o * gp.o), kf = kf)
    }
    // group beranimasi ATAU diregangkan / di-skew: sampel gabungan (antar-sampel linear), animasi anak tetap hidup
    val ts = java.util.TreeSet<Double>()
    n.kf.values.forEach { l -> l.forEach { ts.add(r3(it.t)) } }
    ts.add(0.0); ts.add(r3(n.dur))
    val gks = g.kf.values.flatten().map { it.t - shift }
    var lo = max(0.0, (gks.minOrNull() ?: 0.0)); var hi = min(n.dur, (gks.maxOrNull() ?: 0.0))
    if (gks.isEmpty()) {
        // group statis tetapi tidak seragam: matriks gabungan tidak linear terhadap key anak, jadi sampel rapat sepanjang animasi anak
        val nk = n.kf.values.flatten().map { it.t }
        if (nk.isNotEmpty()) { lo = max(0.0, nk.min()); hi = min(n.dur, nk.max()) }
    }
    if (hi > lo && (gks.isNotEmpty() || n.kf.values.any { it.isNotEmpty() })) {
        val step = max(1.0 / 15, (hi - lo) / 400); var t = lo; while (t < hi) { ts.add(r3(t)); t += step }; ts.add(r3(hi))
    }
    val times = ts.filter { it >= -1e-9 && it <= n.dur + 1e-9 }
    val keys = listOf("x", "y", "s", "r", "o", "ar", "skx", "sky")
    val outs = HashMap<String, MutableList<Kf>>(); keys.forEach { outs[it] = ArrayList() }
    for (t in times) {
        val b = baked(propsAt(n, t), propsAt(g, t + shift))
        val vals = mapOf("x" to b.x, "y" to b.y, "s" to b.s, "r" to b.r, "o" to b.o, "ar" to b.ar, "skx" to b.skx, "sky" to b.sky)
        for (k in keys) outs[k]!!.add(Kf(t, vals[k]!!, easeAt(n.kf[k], t) ?: LINEAR))
    }
    for (k in keys) kf[k] = outs[k]!!
    val first = times.firstOrNull() ?: 0.0
    val b0 = baked(propsAt(n, first), propsAt(g, first + shift))
    return n.copy(base = Base(b0.x, b0.y, b0.s, b0.r, b0.o, b0.ar, b0.skx, b0.sky), kf = kf)
}

/**
 * Bubarkan group di container `scope`: anak kembali ke container induk pada waktu absolut, dipangkas jendela group (anak di luar dibuang;
 * yang terpotong memakai logika trim kiri: key digeser, inn maju), lalu transform group dipanggang ke anak. Transisi group hilang.
 * Baris anak disisipkan di posisi baris group (urutan z terjaga).
 */
fun ungroup(p: Project, gid: String, scope: List<String> = emptyList()): Pair<Project, List<String>>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    val ti = rows.indexOfFirst { r -> r.clips.any { it.id == gid && it.type == GROUP } }; if (ti < 0) return null
    val g = rows[ti].clips.first { it.id == gid }
    val wLo = g.start; val wHi = g.start + g.dur; val ids = ArrayList<String>()
    val newRows = ArrayList<Track>()
    for (tr in g.children) {
        val out = ArrayList<Clip>()
        for (c in tr.clips) {
            val aS = g.start - g.inn + c.start; val aE = aS + c.dur
            val s = max(wLo, aS); val e = min(wHi, aE)
            if (e - s <= 1e-6) continue
            val d = s - aS
            val trimmed = c.copy(start = r3(s), dur = r3(e - s), trans = null,
                inn = if (c.type == "media") windowInn(c, d, r3(e - s)) else if (c.type == GROUP) c.inn + d * c.speed else c.inn, kf = if (d > 1e-9) shiftKf(c.kf, -d) else c.kf)
            // efek group diwariskan ke tiap anak; key efek group tidak ikut memicu sampling transform
            val plain = g.copy(kf = g.kf.filterKeys { !isEfxKey(it) }, efx = emptyList())
            val shift = trimmed.start - g.start
            val baked = inheritEfx(bakeNode(trimmed, plain, shift), g, shift).copy(gid = null)
                .let { n -> if (n.bm == "normal" && g.bm != "normal") n.copy(bm = g.bm) else n }   // mode group diwariskan bila anak masih Normal
            out.add(baked); ids.add(baked.id)
        }
        if (out.isNotEmpty()) newRows.add(Track(uid("t"), out.sortedBy { it.start }))
    }
    val kept = rows.mapIndexed { i, t -> if (i == ti) t.copy(clips = t.clips.filter { it.id != gid }) else t }
    val merged = kept.subList(0, ti) + newRows + kept.subList(ti, kept.size)
    return sortNorm(p.withRowsAt(scope, merged)) to ids
}

/* ================= urutan layer (baris container = z-order; baris 0 = paling depan) ================= */

private fun moveOne(rows0: List<Track>, id: String, mode: String): List<Track> {
    val ti = rows0.indexOfFirst { r -> r.clips.any { it.id == id } }; if (ti < 0) return rows0
    val c = rows0[ti].clips.first { it.id == id }; val n = rows0.size
    val target = when (mode) { "front" -> 0; "forward" -> ti - 1; "backward" -> ti + 1; else -> n - 1 }
    if (target < 0 || target >= n || target == ti) return rows0
    val tracks = rows0.toMutableList()
    val src = tracks[ti]; tracks[ti] = src.copy(clips = src.clips.filter { it.id != id })
    val dst = tracks[target]
    if (fitsIn(dst, c, c.start)) tracks[target] = dst.copy(clips = dst.clips + c)
    else tracks.add(if (mode == "front" || mode == "forward") target else target + 1, Track(uid("t"), listOf(c)))
    return tracks
}

/** mode: front | forward | backward | back. Hanya objek di container `scope`; group bergerak sebagai satu klip. */
fun moveLayer(p: Project, ids: List<String>, mode: String, scope: List<String> = emptyList()): Project {
    var rows = p.rowsAtOrNull(scope) ?: return p
    val have = ids.distinct().filter { id -> rows.any { r -> r.clips.any { it.id == id } } }; if (have.isEmpty()) return p
    val order = have.sortedBy { id -> rows.indexOfFirst { r -> r.clips.any { it.id == id } } }
    val seq = if (mode == "front" || mode == "forward") order.reversed() else order
    for (id in seq) rows = moveOne(rows, id, mode)
    return sortNorm(p.withRowsAt(scope, rows))
}

/** Peringkat baris (1-based, depan = 1) objek di container `scope` — untuk label "Layer 2 of 5". */
fun layerRank(p: Project, id: String, scope: List<String> = emptyList()): Int? {
    val rows = p.rowsAt(scope); val i = rows.indexOfFirst { r -> r.clips.any { it.id == id } }; return if (i < 0) null else i + 1
}

/* ================= hapus & duplikat ================= */

private fun removeIds(rows: List<Track>, gone: Set<String>): List<Track> = rows.map { t -> t.copy(clips = t.clips.filter { it.id !in gone }.map { c -> if (c.type == GROUP) c.copy(children = removeIds(c.children, gone)) else c }) }

/** Hapus objek (klip / group beserta isinya) di level mana pun. */
fun deleteObjects(p: Project, ids: List<String>): Project = sortNorm(p.copy(tracks = removeIds(p.tracks, ids.toSet())))

/**
 * Duplikat banyak objek di container `scope` (salinan dalam, id baru di semua level, key & properti ikut). Salinan ditaruh di baris baru di
 * depan pada waktu yang sama, digeser (off, off) px. Mengembalikan id salinan.
 */
fun duplicateObjects(p: Project, ids: List<String>, off: Double = 36.0, scope: List<String> = emptyList()): Pair<Project, List<String>>? {
    val rows = p.rowsAtOrNull(scope) ?: return null
    val want = ids.toSet()
    val srcs = rows.indices.flatMap { i -> rows[i].clips.filter { it.id in want }.map { i to it } }
    if (srcs.isEmpty()) return null
    val order = srcs.sortedBy { it.first }
    val copies = order.map { (_, c) -> deepCopy(c).copy(trans = null, base = c.base.copy(x = c.base.x + off, y = c.base.y + off)) }
    val newRows = copies.map { Track(uid("t"), listOf(it)) }
    return sortNorm(p.withRowsAt(scope, newRows + rows)) to copies.map { it.id }
}

/* ================= migrasi group lama (Grp + gid) -> klip group ================= */

private fun legacyAsClip(g: Grp): Clip = Clip(g.id, GROUP, g.name, 0.0, 1.0e9, base = g.base, kf = g.kf)
private fun legacyChain(p: Project, gid: String?): List<Grp> {
    val out = ArrayList<Grp>(); var cur = gid; var guard = 0
    while (cur != null && guard++ < 32) { val g = p.groups.firstOrNull { it.id == cur } ?: break; out.add(g); cur = g.parent }
    return out
}

fun needsMigration(p: Project): Boolean = p.groups.isNotEmpty() || p.tracks.any { t -> t.clips.any { it.gid != null } }

/** Migrasi sekali: tiap group lama (dari yang terdalam) jadi klip group. Tampilan identik (lihat [migrationDrift]). */
fun migrateLegacyGroups(p0: Project): Project {
    if (!needsMigration(p0)) return p0
    val gs = p0.groups
    fun depth(g: Grp): Int { var d = 0; var cur = g.parent; var guard = 0; while (cur != null && guard++ < 32) { d++; cur = gs.firstOrNull { it.id == cur }?.parent }; return d }
    var rows: List<Track> = p0.tracks
    for (g in gs.sortedByDescending { depth(it) }) {
        val members = rows.flatMap { it.clips }.filter { it.gid == g.id }
        if (members.isEmpty()) continue
        val s0 = members.minOf { it.start }; val e0 = members.maxOf { it.start + it.dur }
        val idx = rows.indices.filter { i -> rows[i].clips.any { it.gid == g.id } }
        val childRows = idx.map { i -> Track(uid("t"), rows[i].clips.filter { it.gid == g.id }.map { it.copy(start = r3(it.start - s0), gid = null) }.sortedBy { it.start }) }
        val gc = Clip(g.id, GROUP, g.name, r3(s0), r3(e0 - s0), base = g.base, kf = shiftKf(g.kf, -s0), hidden = g.hidden, locked = g.locked,
            ax = g.ax, ay = g.ay, children = childRows, gid = g.parent)
        val stripped = rows.map { t -> t.copy(clips = t.clips.filter { it.gid != g.id }) }
        val front = idx.first()
        rows = if (fitsIn(stripped[front], gc, gc.start)) stripped.mapIndexed { i, t -> if (i == front) t.copy(clips = t.clips + gc) else t }
               else stripped.toMutableList().also { it.add(front, Track(uid("t"), listOf(gc))) }
    }
    val clean = rows.map { t -> t.copy(clips = t.clips.map { if (it.gid != null) it.copy(gid = null) else it }) }
    return sortNorm(p0.copy(tracks = clean, groups = emptyList()))
}

/** Posisi/skala/rotasi/opacity klip daun menurut aturan LAMA (rantai Grp, waktu group absolut). */
private fun legacyWorld(p: Project, c: Clip, tl: Double): Props {
    var pr = anchorFold(c, propsAt(c, tl)); var x = pr.x; var y = pr.y; var s = pr.s; var r = pr.r; var o = pr.o
    if (c.gid != null) {
        val tAbs = c.start + tl
        for (g in legacyChain(p, c.gid)) {
            val gp = propsAt(legacyAsClip(g), tAbs); val a = Math.toRadians(gp.r); val cs = cos(a) * gp.s; val sn = sin(a) * gp.s
            val dx = x - g.ax; val dy = y - g.ay
            x = g.ax + gp.x + cs * dx - sn * dy; y = g.ay + gp.y + sn * dx + cs * dy; s *= gp.s; r += gp.r; o *= gp.o
        }
    }
    return Props(x, y, s, r, o)
}

/** Verifikasi migrasi lewat renderFrame: jumlah sampel yang menyimpang (0 = identik). `old` = proyek SEBELUM migrasi. */
fun migrationDrift(old: Project, new: Project): Int {
    val d = new.dur(); if (d <= 0.0) return 0
    var bad = 0
    for (f in doubleArrayOf(0.02, .25, .5, .75, .98)) {
        val t = d * f; val got = renderFrame(new, t).associateBy { it.c.id }
        for (c in old.tracks.flatMap { it.clips }) {
            if (c.hidden || t < c.start || t >= c.start + c.dur) continue
            if (c.gid != null && legacyChain(old, c.gid).any { it.hidden }) continue
            val l = got[c.id] ?: continue
            val e = legacyWorld(old, c, (t - c.start).coerceIn(0.0, c.dur))
            if (abs(l.x - e.x) > .6 || abs(l.y - e.y) > .6 || abs(l.s - e.s) > .005 || abs(l.o - e.o) > .01 ||
                abs(((l.r - e.r) % 360.0 + 540.0) % 360.0 - 180.0) > .5) bad++
        }
    }
    return bad
}

/** Jumlah klip daun di bawah sebuah klip / group. */
fun Clip.leafCount(): Int = if (type != GROUP) 1 else children.sumOf { t -> t.clips.sumOf { it.leafCount() } }

/** Mode Isolate: proyek yang hanya memuat rantai group scope + isi group terdalam (transform & jendela waktu tetap sama persis). */
fun isolatedProject(p: Project, scope: List<String>): Project {
    fun go(rows: List<Track>, i: Int): List<Track> {
        if (i >= scope.size) return rows
        val g = rows.flatMap { it.clips }.firstOrNull { it.id == scope[i] && it.type == GROUP } ?: return emptyList()
        return listOf(Track("iso$i", listOf(g.copy(trans = null, children = go(g.children, i + 1)))))
    }
    return p.copy(tracks = go(p.tracks, 0))
}
