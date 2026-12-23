package id.dinduy.splice

import kotlin.math.abs
import kotlin.math.hypot

/* =====================================================================================
 * PenShare.kt — jumlah titik boleh TAMPAK berbeda tiap keyframe. PURE.
 *
 * Di data, semua keyframe tetap punya titik yang sama banyak (interpolasi, GPU, export tidak berubah).
 * Titik yang ditambahkan di keyframe B disimpan di keyframe A sebagai belahan persis (de Casteljau) di
 * garis A: bentuk A tidak berubah. Di A titik itu disembunyikan, dan ikut menempel bila titik A diedit.
 * ===================================================================================== */

/** [idx] tersembunyi, terletak di parameter [u] pada segmen [left] -> [right]. */
class PenCut(val idx: Int, val left: Int, val right: Int, val u: Double)

private fun same(a: PenNode, b: PenNode, e: Double = 2e-4) = abs(a.x - b.x) < e && abs(a.y - b.y) < e &&
    abs(a.ix - b.ix) < e && abs(a.iy - b.iy) < e && abs(a.ox - b.ox) < e && abs(a.oy - b.oy) < e

private fun join(a: PenNode, b: PenNode, u: Double): Pair<PenNode, PenNode> =
    a.copy(ox = a.ox / u, oy = a.oy / u) to b.copy(ix = b.ix / (1 - u), iy = b.iy / (1 - u))

/** u bila m adalah belahan persis segmen a -> b (bisa dibuang tanpa mengubah bentuk); null bila bukan. */
fun penSplitParam(a: PenNode, m: PenNode, b: PenNode): Double? {
    val li = hypot(m.ix, m.iy); val lo = hypot(m.ox, m.oy)
    if (li < 1e-9 || lo < 1e-9) return null
    val u = li / (li + lo)
    if (u < .005 || u > .995) return null
    val (p, q) = join(a, b, u)
    return if (same(penSplit(listOf(p, q), 0, u)[1], m)) u else null
}

private fun redundant(s: List<PenNode>, i: Int, closed: Boolean): Boolean {
    val n = s.size
    if (n < 3 || i !in 0 until n || (!closed && (i == 0 || i == n - 1))) return false
    return penSplitParam(s[(i + n - 1) % n], s[i], s[(i + 1) % n]) != null
}

/** Titik yang disembunyikan di bentuk [now]: belahan persis di sini, tetapi punya bentuk sendiri di keyframe lain ([keys]). */
fun penCuts(now: List<PenNode>, keys: List<List<PenNode>>, closed: Boolean): List<PenCut> {
    if (keys.size < 2) return emptyList()
    val cur = now.toMutableList(); val alive = now.indices.toMutableList(); val out = ArrayList<PenCut>()
    val min = if (closed) 3 else 2
    var found = true
    while (found && alive.size > min) {
        found = false
        for (pos in alive.indices) {
            if (!closed && (pos == 0 || pos == alive.lastIndex)) continue
            val i = alive[pos]
            if (keys.none { it.size == now.size && !redundant(it, i, closed) }) continue
            val l = alive[(pos + alive.size - 1) % alive.size]; val r = alive[(pos + 1) % alive.size]
            val u = penSplitParam(cur[l], cur[i], cur[r]) ?: continue
            val (a, b) = join(cur[l], cur[r], u); cur[l] = a; cur[r] = b
            out.add(PenCut(i, l, r, u)); alive.removeAt(pos); found = true
            break
        }
    }
    return out
}

/** Setelah titik yang tampak diedit ([next]), taruh lagi titik tersembunyi tepat di garis yang baru. */
fun penExpand(next: List<PenNode>, cuts: List<PenCut>): List<PenNode> {
    if (cuts.isEmpty()) return next
    val cur = next.toMutableList()
    for (c in cuts) { val (a, b) = join(cur[c.left], cur[c.right], c.u); cur[c.left] = a; cur[c.right] = b }
    for (c in cuts.asReversed()) {
        val s = penSplit(listOf(cur[c.left], cur[c.right]), 0, c.u)
        cur[c.left] = s[0]; cur[c.idx] = s[1]; cur[c.right] = s[2]
    }
    return cur
}
