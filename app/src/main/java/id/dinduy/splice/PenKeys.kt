package id.dinduy.splice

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

/** Titik ditambah/dihapus saat beranimasi: geser nomor key supaya animasi titik lain tetap utuh. */
private fun penRemap(c: Clip, old: List<PenNode>, new: List<PenNode>): Clip {
    if (c.kf.keys.none(::isPenKey)) return c
    val kf = c.kf.filterKeys { !isPenKey(it) }.toMutableMap()
    val d = new.size - old.size
    if (d != 1 && d != -1) return c.copy(kf = kf)
    val n = minOf(old.size, new.size)
    val at = (0 until n).firstOrNull { old[it].x != new[it].x || old[it].y != new[it].y } ?: n
    for ((k, l) in c.kf) if (isPenKey(k)) {
        val (i, j) = idx(k)
        if (d < 0 && i == at) continue
        kf["pp${if (i >= at) i + d else i}_$j"] = l
    }
    if (d > 0) for (j in 0..5) {
        val next = "pp${at % old.size}_$j"
        c.kf["pp${(at + old.size - 1) % old.size}_$j"]?.let { a ->
            kf["pp${at}_$j"] = a.map { q -> q.copy(v = if (j < 2) (q.v + evalProp(c, next, q.t)) / 2 else new[at].coord(j)) }
        }
    }
    return c.copy(kf = kf)
}

/** Tulis bentuk baru. Bila klip sudah punya keyframe di timeline, perubahan direkam di playhead. */
fun penApply(c0: Clip, nodes: List<PenNode>, tl: Double): Clip {
    val t = tl.coerceIn(0.0, c0.dur)
    val old = penNow(c0, t)
    var c = if (nodes.size != old.size) penRemap(c0, old, nodes) else c0
    val live = c.kf.keys.any(::isPenKey)
    val times = kfTimes(c0)
    c = c.fxMap { it.copy(mk = it.mk.copy(kind = "pen", pen = nodes)) }
    if (nodes.size < 3 || times.isEmpty() || (!live && old.size != nodes.size)) return c
    for (i in nodes.indices) for (j in 0..5) {
        val k = "pp${i}_$j"
        if (!live) times.forEach { c = upsertKf(c, k, it, old[i].coord(j)) }
        c = upsertKf(c, k, t, nodes[i].coord(j))
    }
    return c
}
