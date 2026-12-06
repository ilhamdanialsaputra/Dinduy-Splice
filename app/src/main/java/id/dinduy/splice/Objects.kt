package id.dinduy.splice

import kotlin.math.*

/* =====================================================================================
 * Objects.kt — sistem objek (PURE, tanpa Android/Compose): group bertingkat, komposisi transform,
 * anchor, visibility/lock, urutan layer, dan operasi multi-objek (group, ungroup, duplicate, delete).
 *
 * Model: klip tetap di baris timeline-nya. `Clip.gid` menunjuk group induk; `Grp.parent` untuk group bersarang.
 * Setiap node (klip / group) = posisi p, anchor a, skala s, rotasi r, opacity o:  dunia = p + s·R(r)·(q − a).
 * Group: p = (ax,ay) + base(x,y), a = (ax,ay)  -> base identitas = tidak mengubah apa pun.
 * ===================================================================================== */

/** Group dibungkus jadi "klip semu" supaya seluruh mesin keyframe (evalProp, setPropAt, keyHere, ...) dipakai ulang. Waktu group = ABSOLUT. */
fun Grp.asClip(): Clip = Clip(id, "group", name, 0.0, 1.0e9, base = base, kf = kf)
fun Grp.withProps(c: Clip): Grp = copy(base = c.base, kf = c.kf)

fun Project.group(id: String?): Grp? = if (id == null) null else groups.firstOrNull { it.id == id }
fun Project.isGroup(id: String) = groups.any { it.id == id }
fun Project.mapGroup(id: String, f: (Grp) -> Grp) = copy(groups = groups.map { if (it.id == id) f(it) else it })

/** Rantai group dari yang terdalam ke terluar (aman dari siklus). */
fun Project.chain(gid: String?): List<Grp> {
    val out = ArrayList<Grp>(); var cur = gid; var guard = 0
    while (cur != null && guard++ < 32) { val g = group(cur) ?: break; out.add(g); cur = g.parent }
    return out
}

fun Project.parentOf(id: String): String? = find(id)?.c?.gid ?: group(id)?.parent
fun Project.isLockedClip(c: Clip) = c.locked || chain(c.gid).any { it.locked }
fun Project.isHiddenClip(c: Clip) = c.hidden || chain(c.gid).any { it.hidden }
fun Project.isLockedId(id: String): Boolean = find(id)?.c?.let { isLockedClip(it) } ?: group(id)?.let { g -> g.locked || chain(g.parent).any { it.locked } } ?: false

/** Semua id klip di bawah sebuah group (rekursif). */
fun Project.clipsOf(gid: String): List<Clip> = tracks.flatMap { it.clips }.filter { c -> chain(c.gid).any { it.id == gid } }
fun Project.descendantGroups(gid: String): List<Grp> = groups.filter { g -> g.id != gid && chain(g.parent).any { it.id == gid } }
/** Anak langsung (klip + group) dari sebuah group, atau item level atas bila gid == null. */
fun Project.childIds(gid: String?): List<String> =
    groups.filter { it.parent == gid }.map { it.id } + tracks.flatMap { it.clips }.filter { it.gid == gid }.map { it.id }

/** Klip konkret dari daftar id campuran (klip / group). */
fun Project.expandClips(ids: List<String>): List<Clip> {
    val out = LinkedHashMap<String, Clip>()
    for (id in ids) { val c = find(id)?.c; if (c != null) out[c.id] = c else if (isGroup(id)) clipsOf(id).forEach { out[it.id] = it } }
    return out.values.toList()
}

/** Buang id yang leluhurnya juga ada di daftar (dipindah/diubah lewat induknya). */
fun Project.topLevel(ids: List<String>): List<String> {
    val set = ids.toSet()
    return ids.distinct().filter { id -> id.isNotEmpty() && (find(id) != null || isGroup(id)) && chain(parentOf(id)).none { it.id in set } }
}

/** Rentang waktu (abs) sebuah group = gabungan anggotanya. */
fun Project.span(gid: String): Pair<Double, Double>? {
    val cs = clipsOf(gid); if (cs.isEmpty()) return null
    return cs.minOf { it.start } to cs.maxOf { it.start + it.dur }
}

/**
 * Transform dunia sebuah klip pada waktu lokal `tl`: anchor dilipat ke posisi, lalu transform seluruh group induk dikomposisi
 * (dalam ke luar). Hasilnya tetap (x, y, s, r, o) -> renderer GL / Painter / export TIDAK perlu tahu soal group.
 */
fun worldProps(p: Project, c: Clip, tl: Double, pr: Props): Props {
    var x = pr.x; var y = pr.y; var s = pr.s; var r = pr.r; var o = pr.o
    if (c.ax != 0.0 || c.ay != 0.0) {
        val a = Math.toRadians(pr.r); val cs = cos(a); val sn = sin(a)
        x -= pr.s * (cs * c.ax - sn * c.ay); y -= pr.s * (sn * c.ax + cs * c.ay)
    }
    if (c.gid != null && p.groups.isNotEmpty()) {
        val tAbs = c.start + tl
        for (g in p.chain(c.gid)) {
            val gp = propsAt(g.asClip(), tAbs); val a = Math.toRadians(gp.r); val cs = cos(a) * gp.s; val sn = sin(a) * gp.s
            val dx = x - g.ax; val dy = y - g.ay
            x = g.ax + gp.x + cs * dx - sn * dy; y = g.ay + gp.y + sn * dx + cs * dy
            s *= gp.s; r += gp.r; o *= gp.o
        }
    }
    return Props(x, y, s, r, o)
}

/** (skala total, rotasi total derajat) group-group induk sebuah klip / group pada waktu abs t. Dipakai mengubah geseran layar -> geseran lokal. */
fun parentScaleRot(p: Project, gid: String?, tAbs: Double): Pair<Double, Double> {
    var s = 1.0; var r = 0.0
    for (g in p.chain(gid)) { val gp = propsAt(g.asClip(), tAbs); s *= gp.s; r += gp.r }
    return s to r
}

/** Geseran di ruang dunia (px kanvas) -> geseran di ruang lokal node yang diinduk oleh `gid`. */
fun worldDeltaToLocal(p: Project, gid: String?, tAbs: Double, dx: Double, dy: Double): Pair<Double, Double> {
    val (s, r) = parentScaleRot(p, gid, tAbs); val a = -Math.toRadians(r); val cs = cos(a); val sn = sin(a); val k = 1.0 / s.coerceAtLeast(1e-6)
    return k * (cs * dx - sn * dy) to k * (sn * dx + cs * dy)
}

/* ================= nilai properti objek (klip ATAU group) ================= */

/** Nilai properti x/y/s/r/o sebuah objek pada waktu abs t. */
fun objValue(p: Project, id: String, k: String, t: Double): Double {
    p.find(id)?.c?.let { return evalProp(it, k, (t - it.start).coerceIn(0.0, it.dur)) }
    p.group(id)?.let { return evalProp(it.asClip(), k, t) }
    return 0.0
}

/** Ubah properti objek (klip ATAU group) lewat setPropAt: base bila belum armed, auto-keyframe di playhead bila sudah armed. */
fun setObjProp(p: Project, id: String, k: String, v: Double, t: Double): Project {
    if (p.find(id) != null) return p.mapClip(id) { setPropAt(it, k, v, t) }
    val g = p.group(id) ?: return p
    return p.mapGroup(id) { it.withProps(setPropAt(it.asClip(), k, v, t)) }
}

/** Pasang / lepas keyframe di waktu t untuk SEMUA properti sebuah objek (sama dengan tombol Keyframe pada klip). */
fun keyObject(p: Project, id: String, t: Double): Project {
    if (p.find(id) != null) return p.mapClip(id) { keyHere(it, t) }
    return p.mapGroup(id) { it.withProps(keyHere(it.asClip(), t)) }
}

fun objKfTimes(p: Project, id: String): List<Double> {
    p.find(id)?.c?.let { c -> return kfTimesVisible(c).map { r3(c.start + it) } }
    p.group(id)?.let { return kfTimes(it.asClip()) }
    return emptyList()
}

fun setHidden(p: Project, ids: List<String>, v: Boolean): Project {
    var q = p
    for (id in ids) q = if (q.find(id) != null) q.mapClip(id) { it.copy(hidden = v) } else q.mapGroup(id) { it.copy(hidden = v) }
    return q
}
fun setLocked(p: Project, ids: List<String>, v: Boolean): Project {
    var q = p
    for (id in ids) q = if (q.find(id) != null) q.mapClip(id) { it.copy(locked = v) } else q.mapGroup(id) { it.copy(locked = v) }
    return q
}

/**
 * Ubah anchor klip TANPA menggeser tampilannya (seperti "pan behind"): posisi dikompensasi bila properti posisi tidak beranimasi.
 * Bila x/y/s/r beranimasi, kompensasi tidak bisa tunggal -> anchor berubah dan posisi dibiarkan (tampilan bergeser, itu perilaku yang diharapkan).
 */
fun setAnchor(c: Clip, ax: Double, ay: Double, tl: Double): Clip {
    val animated = listOf("x", "y", "s", "r").any { !c.kf[it].isNullOrEmpty() }
    if (animated) return c.copy(ax = ax, ay = ay)
    val a = Math.toRadians(c.base.r); val cs = cos(a); val sn = sin(a); val dx = ax - c.ax; val dy = ay - c.ay
    return c.copy(ax = ax, ay = ay, base = c.base.copy(x = c.base.x + c.base.s * (cs * dx - sn * dy), y = c.base.y + c.base.s * (sn * dx + cs * dy)))
}

/** Durasi klip (dengan batas aman): minimal .2 dtk, maksimal sisa sumber media & tidak menabrak klip berikutnya di baris yang sama. */
fun setClipDuration(p: Project, id: String, d: Double): Project {
    val f = p.find(id) ?: return p; val c = f.c
    val next = p.tracks[f.ti].clips.getOrNull(f.ci + 1)
    val mx = if (c.type == "media") (c.m!!.srcDur - c.inn) / c.speed else 3600.0
    val lim = next?.let { it.start - c.start } ?: Double.POSITIVE_INFINITY
    val nd = r3(d.coerceAtLeast(.2).coerceAtMost(max(.2, min(mx, lim))))
    return p.mapClip(id) { it.copy(dur = nd) }
}

/* ================= group / ungroup ================= */

/** Posisi pivot-nyata sebuah node (ruang induknya) pada waktu abs t — dipakai untuk menaruh pivot group baru di tengah anggotanya. */
private fun nodePos(p: Project, id: String, t: Double): Pair<Double, Double> {
    p.find(id)?.c?.let { return evalProp(it, "x", (t - it.start).coerceIn(0.0, it.dur)) to evalProp(it, "y", (t - it.start).coerceIn(0.0, it.dur)) }
    val g = p.group(id) ?: return 0.0 to 0.0; val gp = propsAt(g.asClip(), t)
    return g.ax + gp.x to g.ay + gp.y
}

/** Kelompokkan objek (klip / group) yang berada di level induk yang SAMA. null bila < 2 item atau beda level. */
fun groupObjects(p: Project, ids: List<String>, t: Double): Pair<Project, String>? {
    val top = p.topLevel(ids); if (top.size < 2) return null
    val par = p.parentOf(top[0]); if (top.any { p.parentOf(it) != par }) return null
    val pos = top.map { nodePos(p, it, t) }
    val gid = uid("g")
    val g = Grp(gid, "Group " + (p.groups.size + 1), par, ax = r3(pos.map { it.first }.average()), ay = r3(pos.map { it.second }.average()))
    var q = p.copy(groups = p.groups + g)
    for (id in top) q = if (q.find(id) != null) q.mapClip(id) { it.copy(gid = gid) } else q.mapGroup(id) { it.copy(parent = gid) }
    return q to gid
}

private val LINEAR = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
private fun easeAt(list: List<Kf>?, t: Double): Ease? = list?.firstOrNull { abs(it.t - t) < .0015 }?.ease

/**
 * Gabungkan transform group `g` ke node anak `n` (klip, atau group anak yang dibungkus asClip) supaya tampilan TIDAK berubah.
 * Posisi-nyata node = (offx, offy) + (x, y). Group statis: waktu & easing key anak terjaga persis. Group beranimasi: disampel pada
 * gabungan waktu key (easing antar-sampel baru = linear) — animasi anak tetap hidup, bentuk kurva group bisa sedikit disederhanakan.
 */
private fun bakeNode(n: Clip, offx: Double, offy: Double, g: Grp): Clip {
    val gc = g.asClip(); val A = g.ax; val B = g.ay
    fun place(px: Double, py: Double, gp: Props): Pair<Double, Double> {
        val a = Math.toRadians(gp.r); val cs = cos(a) * gp.s; val sn = sin(a) * gp.s; val dx = px - A; val dy = py - B
        return (A + gp.x + cs * dx - sn * dy) to (B + gp.y + sn * dx + cs * dy)
    }
    val static = g.kf.values.all { it.isEmpty() }
    if (static) {
        val gp = propsAt(gc, 0.0)
        var kf = n.kf.toMutableMap()
        fun mapK(k: String, f: (Double) -> Double) { val l = kf[k]; if (!l.isNullOrEmpty()) kf[k] = l.map { it.copy(v = f(it.v)) } }
        mapK("s") { it * gp.s }; mapK("r") { it + gp.r }; mapK("o") { it * gp.o }
        val xl = n.kf["x"]; val yl = n.kf["y"]
        val times = ((xl ?: emptyList()) + (yl ?: emptyList())).map { it.t }.distinct().sorted()
        fun posAt(t: Double): Pair<Double, Double> { val q = place(offx + evalProp(n, "x", t), offy + evalProp(n, "y", t), gp); return (q.first - offx) to (q.second - offy) }
        if (times.isNotEmpty()) {
            kf["x"] = times.map { Kf(it, posAt(it).first, easeAt(xl, it) ?: easeAt(yl, it) ?: Ease()) }
            kf["y"] = times.map { Kf(it, posAt(it).second, easeAt(yl, it) ?: easeAt(xl, it) ?: Ease()) }
        }
        val b0 = place(offx + n.base.x, offy + n.base.y, gp)
        return n.copy(base = n.base.copy(x = b0.first - offx, y = b0.second - offy, s = n.base.s * gp.s, r = n.base.r + gp.r, o = n.base.o * gp.o), kf = kf)
    }
    // group beranimasi: sampel gabungan
    val dur = if (n.type == "group") 0.0 else n.dur
    val ts = java.util.TreeSet<Double>()
    n.kf.values.forEach { l -> l.forEach { ts.add(r3(it.t)) } }
    g.kf.values.forEach { l -> l.forEach { k -> val lt = if (n.type == "group") k.t else k.t - n.start; if (n.type == "group" || (lt > .001 && lt < dur - .001)) ts.add(r3(lt)) } }
    if (n.type != "group") { ts.add(0.0); ts.add(r3(dur)) }
    // sampel rapat di rentang animasi group supaya kurva easing group tetap mendekati aslinya (interpolasi linear antar-sampel)
    val gks = g.kf.values.flatten().map { if (n.type == "group") it.t else it.t - n.start }
    if (gks.isNotEmpty()) {
        val lo = if (n.type == "group") gks.min() else max(0.0, gks.min()); val hi = if (n.type == "group") gks.max() else min(dur, gks.max())
        if (hi > lo) { val step = max(1.0 / 15, (hi - lo) / 400); var t = lo; while (t < hi) { ts.add(r3(t)); t += step }; ts.add(r3(hi)) }
    }
    val times = ts.toList(); val kf = n.kf.toMutableMap()
    val outs = HashMap<String, MutableList<Kf>>(); KP.forEach { outs[it] = ArrayList() }
    for (t in times) {
        val tAbs = n.start + t; val gp = propsAt(gc, tAbs); val pr = propsAt(n, t); val q = place(offx + pr.x, offy + pr.y, gp)
        val vals = mapOf("x" to (q.first - offx), "y" to (q.second - offy), "s" to pr.s * gp.s, "r" to pr.r + gp.r, "o" to pr.o * gp.o)
        for (k in KP) outs[k]!!.add(Kf(t, vals[k]!!, easeAt(n.kf[k], t) ?: LINEAR))
    }
    for (k in KP) kf[k] = outs[k]!!
    val first = times.firstOrNull() ?: 0.0
    val g0 = propsAt(gc, n.start + first); val p0 = propsAt(n, first); val q0 = place(offx + p0.x, offy + p0.y, g0)
    return n.copy(base = Base(q0.first - offx, q0.second - offy, p0.s * g0.s, p0.r + g0.r, p0.o * g0.o), kf = kf)
}

/** Bubarkan group: anak dikembalikan ke level induk group dengan transform group "dipanggang" -> posisi, rotasi, skala, opacity tidak berubah. */
fun ungroup(p: Project, gid: String): Pair<Project, List<String>>? {
    val g = p.group(gid) ?: return null
    val ids = ArrayList<String>()
    var q = p
    for (c in p.tracks.flatMap { it.clips }.filter { it.gid == gid }) {
        val nb = bakeNode(c, 0.0, 0.0, g).copy(gid = g.parent); ids.add(c.id)
        q = q.mapClip(c.id) { nb }
    }
    for (sub in p.groups.filter { it.parent == gid }) {
        val nc = bakeNode(sub.asClip(), sub.ax, sub.ay, g)
        ids.add(sub.id); q = q.mapGroup(sub.id) { it.withProps(nc).copy(parent = g.parent) }
    }
    return q.copy(groups = q.groups.filter { it.id != gid }) to ids
}

/* ================= urutan layer (baris timeline = z-order; baris 0 = paling depan) ================= */

private fun moveOne(p: Project, id: String, mode: String): Project {
    val f = p.find(id) ?: return p; val c = f.c; val n = p.tracks.size
    val target = when (mode) { "front" -> 0; "forward" -> f.ti - 1; "backward" -> f.ti + 1; else -> n - 1 }
    if (target < 0 || target >= n || target == f.ti) return p
    val tracks = p.tracks.toMutableList()
    val src = tracks[f.ti]; tracks[f.ti] = src.copy(clips = src.clips.filter { it.id != id })
    val dst = tracks[target]
    if (fitsIn(dst, c, c.start)) tracks[target] = dst.copy(clips = dst.clips + c)
    else tracks.add(if (mode == "front" || mode == "forward") target else target + 1, Track(uid("t"), listOf(c)))
    return sortNorm(p.copy(tracks = tracks))
}

/** mode: front | forward | backward | back. Mendukung banyak objek & group (semua anggota ikut, urutan relatif terjaga). */
fun moveLayer(p: Project, ids: List<String>, mode: String): Project {
    val cids = p.expandClips(ids).map { it.id }; if (cids.isEmpty()) return p
    val order = cids.sortedBy { p.find(it)?.ti ?: 0 }
    val seq = if (mode == "front" || mode == "forward") order.reversed() else order
    var q = p
    for (id in seq) q = moveOne(q, id, mode)
    return q
}

/** Rentang baris (1-based, depan = 1) yang ditempati objek — untuk label "Layer 2 of 5". */
fun layerRank(p: Project, id: String): Int? = p.expandClips(listOf(id)).minOfOrNull { p.find(it.id)!!.ti + 1 }

/* ================= hapus & duplikat ================= */

fun deleteObjects(p: Project, ids: List<String>): Project {
    val top = p.topLevel(ids)
    val dropClips = p.expandClips(top).map { it.id }.toSet()
    val dropGroups = top.filter { p.isGroup(it) }.flatMap { g -> listOf(g) + p.descendantGroups(g).map { it.id } }.toSet()
    return sortNorm(p.copy(tracks = p.tracks.map { t -> t.copy(clips = t.clips.filter { it.id !in dropClips }) }, groups = p.groups.filter { it.id !in dropGroups }))
}

/**
 * Duplikat banyak objek / group (struktur group, keyframe & properti ikut). Salinan ditaruh di baris baru di atas pada waktu yang sama,
 * digeser (off, off) px supaya terlihat. Mengembalikan id item level-atas yang baru.
 */
fun duplicateObjects(p: Project, ids: List<String>, off: Double = 36.0): Pair<Project, List<String>>? {
    val top = p.topLevel(ids); if (top.isEmpty()) return null
    val gmap = HashMap<String, String>(); val cmap = HashMap<String, String>()
    val srcGroups = top.filter { p.isGroup(it) }.flatMap { g -> listOf(p.group(g)!!) + p.descendantGroups(g) }
    srcGroups.forEach { gmap[it.id] = uid("g") }
    val srcClips = p.expandClips(top)
    srcClips.forEach { cmap[it.id] = uid("c") }
    val topSet = top.toSet()
    val newGroups = srcGroups.map { g -> g.copy(id = gmap[g.id]!!, parent = if (g.id in topSet) g.parent else g.parent?.let { gmap[it] ?: it },
        base = if (g.id in topSet) g.base.copy(x = g.base.x + off, y = g.base.y + off) else g.base) }
    val newClips = srcClips.map { c ->
        val top1 = c.id in topSet
        c.copy(id = cmap[c.id]!!, trans = null, gid = c.gid?.let { gmap[it] ?: it },
            base = if (top1) c.base.copy(x = c.base.x + off, y = c.base.y + off) else c.base)
    }
    var q = p.copy(groups = p.groups + newGroups)
    // satu baris baru per klip salinan, urutan relatif (z) terjaga: yang tadinya paling depan tetap paling depan
    val order = srcClips.indices.sortedBy { p.find(srcClips[it].id)!!.ti }
    val rows = order.map { Track(uid("t"), listOf(newClips[it])) }
    q = q.copy(tracks = rows + q.tracks)
    return sortNorm(q) to top.map { gmap[it] ?: cmap[it]!! }
}

/** Titik (x, y) di ruang anak dari `gid` -> ruang dunia (kanvas), pada waktu abs t. */
fun worldPoint(p: Project, gid: String?, tAbs: Double, x0: Double, y0: Double): Pair<Double, Double> {
    var x = x0; var y = y0
    for (g in p.chain(gid)) {
        val gp = propsAt(g.asClip(), tAbs); val a = Math.toRadians(gp.r); val cs = cos(a) * gp.s; val sn = sin(a) * gp.s
        val dx = x - g.ax; val dy = y - g.ay
        x = g.ax + gp.x + cs * dx - sn * dy; y = g.ay + gp.y + sn * dx + cs * dy
    }
    return x to y
}

/** Pivot dunia sebuah group pada waktu abs t. */
fun groupPivotWorld(p: Project, id: String, tAbs: Double): Pair<Double, Double>? {
    val g = p.group(id) ?: return null; val gp = propsAt(g.asClip(), tAbs)
    return worldPoint(p, g.parent, tAbs, g.ax + gp.x, g.ay + gp.y)
}

/** Ancestor path dari yang terluar ke klip itu sendiri: [G1, G2, ..., clipId]. */
fun clipPath(p: Project, c: Clip): List<String> = p.chain(c.gid).map { it.id }.reversed() + c.id

/** Pindahkan pivot group tanpa mengubah tampilan: T dikompensasi (hanya bila group tidak beranimasi di x/y/s/r). */
fun setGroupPivot(g: Grp, ax: Double, ay: Double): Grp {
    val animated = listOf("x", "y", "s", "r").any { !g.kf[it].isNullOrEmpty() }
    if (animated) return g.copy(ax = ax, ay = ay)
    val a = Math.toRadians(g.base.r); val m = g.base.s; val c = cos(a) * m; val sn = sin(a) * m
    val dx = ax - g.ax; val dy = ay - g.ay   // A2 - A
    // T2 = T + (A - A2) + M(A2 - A)
    val tx = g.base.x - dx + (c * dx - sn * dy); val ty = g.base.y - dy + (sn * dx + c * dy)
    return g.copy(ax = ax, ay = ay, base = g.base.copy(x = tx, y = ty))
}
