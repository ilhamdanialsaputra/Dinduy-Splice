package id.dinduy.splice

import kotlin.math.abs

/* Bentuk pen = properti keyframe biasa ("pp<titik>_<0..5>") di c.kf, jadi otomatis ikut diamond timeline, geser, split, dan trim. */

private fun PenNode.coord(j: Int) = when (j) { 0 -> x; 1 -> y; 2 -> ix; 3 -> iy; 4 -> ox; else -> oy }
private fun idx(k: String) = k.drop(2).split('_').let { it[0].toInt() to it[1].toInt() }
fun isPenKey(k: String) = k.startsWith("pp")
fun isMaskKey(k: String) = k in MASK_KEYS || isPenKey(k)

fun penKeys(c: Clip): List<String> = c.fx?.mk?.takeIf { it.kind == "pen" && it.pen.size >= 3 }
    ?.let { m -> m.pen.indices.flatMap { i -> (0..5).map { "pp${i}_$it" } } } ?: emptyList()

fun penBase(c: Clip, k: String): Double = idx(k).let { (i, j) -> c.fx?.mk?.pen?.getOrNull(i)?.coord(j) ?: 0.0 }

fun penSetBase(c: Clip, k: String, v: Double): Clip {
    val (i, j) = idx(k)
    return c.fxMap { f -> f.copy(mk = f.mk.copy(pen = f.mk.pen.mapIndexed { n, p ->
        if (n != i) p else { val a = DoubleArray(6) { p.coord(it) }; a[j] = v; PenNode(a[0], a[1], a[2], a[3], a[4], a[5]) }
    })) }
}

fun penNow(c: Clip, tl: Double): List<PenNode> {
    val pen = c.fx?.mk?.pen ?: return emptyList()
    if (c.kf.keys.none(::isPenKey)) return pen
    return pen.indices.map { i ->
        val v = DoubleArray(6) { j -> evalProp(c, "pp${i}_$j", tl) }
        PenNode(v[0], v[1], v[2], v[3], v[4], v[5])
    }
}

private fun penTimes(c: Clip): List<Double> = c.kf.filterKeys(::isPenKey).values.flatMap { l -> l.map { it.t } }.distinct().sorted()

/** Bentuk pen di tiap key time (untuk menentukan titik yang disembunyikan). */
fun penShapes(c: Clip): List<List<PenNode>> = penTimes(c).map { penNow(c, it) }

/**
 * Titik ditambah / dihapus saat beranimasi. Keyframe yang sedang diedit memakai [new]; keyframe lain dibelah di garisnya
 * sendiri, jadi bentuknya TIDAK berubah.
 */
private fun penRestructure(c0: Clip, base: Clip, old: List<PenNode>, new: List<PenNode>, t: Double): Clip {
    val rest = base.kf.filterKeys { !isPenKey(it) }
    val d = new.size - old.size
    if (d != 1 && d != -1) return base.copy(kf = rest)
    val at = (0 until minOf(old.size, new.size)).firstOrNull { old[it].x != new[it].x || old[it].y != new[it].y } ?: minOf(old.size, new.size)
    val m = new.size
    val u = if (d > 0 && m >= 3) penSplitParam(new[(at + m - 1) % m], new[at], new[(at + 1) % m]) ?: .5 else .5
    val had = penTimes(c0)
    val times = if (m >= 3 && had.none { abs(it - t) < KfTol.eps }) (had + r3(t)).sorted() else had
    val kf = rest.toMutableMap()
    val shapes = times.map { tk ->
        val s = if (abs(tk - t) < KfTol.eps) new else penNow(c0, tk).let { p -> if (d < 0) p.filterIndexed { i, _ -> i != at } else penSplit(p, at - 1, u) }
        if (s.size == m) s else new
    }
    val eases = times.map { tk -> c0.kf["pp0_0"]?.firstOrNull { abs(it.t - tk) < KfTol.eps }?.ease ?: Ease() }
    for (i in 0 until m) for (j in 0..5) kf["pp${i}_$j"] = times.indices.map { k -> Kf(times[k], shapes[k][i].coord(j), eases[k]) }
    return base.copy(kf = kf)
}

/** Tulis bentuk baru. Bila klip sudah punya keyframe di timeline, perubahan direkam di playhead. */
fun penApply(c0: Clip, nodes: List<PenNode>, tl: Double): Clip {
    val t = tl.coerceIn(0.0, c0.dur)
    val old = penNow(c0, t)
    val live = c0.kf.keys.any(::isPenKey)
    val times = kfTimes(c0)
    var c = c0.fxMap { it.copy(mk = it.mk.copy(kind = "pen", pen = nodes)) }
    if (live && nodes.size != old.size) return penRestructure(c0, c, old, nodes, t)
    if (nodes.size < 3 || times.isEmpty() || (!live && old.size != nodes.size)) return c
    for (i in nodes.indices) for (j in 0..5) {
        val k = "pp${i}_$j"
        if (!live) times.forEach { c = upsertKf(c, k, it, old[i].coord(j)) }
        c = upsertKf(c, k, t, nodes[i].coord(j))
    }
    return c
}
