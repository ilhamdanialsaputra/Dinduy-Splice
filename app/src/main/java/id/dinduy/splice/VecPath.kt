package id.dinduy.splice

import kotlinx.serialization.Serializable
import kotlin.math.*

/* =====================================================================================
 * VecPath.kt — titik vektor shape (dan jalur teks lengkung). PURE (tanpa Android).
 *
 * Titik = [PenNode] (sama dengan jalur pen mask, jadi editor pen dipakai ulang) + id tetap [VNode]. Koordinat = pecahan kotak dari pusat
 * (shape: x selebar kotak, y setinggi kotak; teks: pecahan [TEXT_PATH_REF] px). Gagang masuk / keluar RELATIF ke titik.
 *
 * Titik shape bisa di-keyframe (morph): tiap titik punya enam properti "n:<id>:x|y|ix|iy|ox|oy". Jumlah titik sama di semua waktu:
 * tambah / hapus titik menulis ulang SEMUA key (bentuk di tiap key time dihitung, lalu titik disisipkan / dibuang) lewat [vecRewrite].
 * ===================================================================================== */

/** Titik vektor dengan id tetap (id = pemilik key animasi). */
@Serializable data class VNode(val id: String, val x: Double, val y: Double, val ix: Double = 0.0, val iy: Double = 0.0, val ox: Double = 0.0, val oy: Double = 0.0)

/** Ukuran acuan jalur teks (px): koordinat titik jalur teks = px / TEXT_PATH_REF. */
const val TEXT_PATH_REF = 400.0

val NODE_P = listOf("x", "y", "ix", "iy", "ox", "oy")
fun nodeKey(id: String, p: String) = "n:$id:$p"
fun nodeKeys(n: VNode): List<String> = NODE_P.map { nodeKey(n.id, it) }

private fun toVNode(id: String, p: PenNode) = VNode(id, p.x, p.y, p.ix, p.iy, p.ox, p.oy)
private fun toPen(n: VNode) = PenNode(n.x, n.y, n.ix, n.iy, n.ox, n.oy)

/** Titik vektor klip: shape -> ext.vp, teks (text = true) -> ext.path. */
fun vecNodes(c: Clip, text: Boolean): List<VNode> = if (text) c.tx?.ext?.path ?: emptyList() else c.sh?.ext?.vp ?: emptyList()

fun findNode(c: Clip, id: String): VNode? =
    c.sh?.ext?.vp?.firstOrNull { it.id == id } ?: c.tx?.ext?.path?.firstOrNull { it.id == id }

fun mapNode(c: Clip, id: String, f: (VNode) -> VNode): Clip {
    var out = c
    val sh = out.sh; val x = sh?.ext
    if (sh != null && x != null && x.vp.any { it.id == id }) out = out.copy(sh = sh.copy(ext = x.copy(vp = x.vp.map { if (it.id == id) f(it) else it })))
    val tx = out.tx; val e = tx?.ext
    if (tx != null && e != null && e.path.any { it.id == id }) out = out.copy(tx = tx.copy(ext = e.copy(path = e.path.map { if (it.id == id) f(it) else it })))
    return out
}

private fun setList(c: Clip, text: Boolean, list: List<VNode>): Clip =
    if (text) c.copy(tx = c.tx?.let { t -> t.copy(ext = (t.ext ?: TextExt()).copy(path = list)) })
    else c.copy(sh = c.sh?.let { s -> s.copy(ext = (s.ext ?: ShapeExt()).copy(vp = list)) })

/** Nilai titik pada waktu lokal tl (key bila ada, nilai dasar bila tidak). */
fun nodesAtList(c: Clip, list: List<VNode>, tl: Double): List<PenNode> = list.map { n ->
    fun v(p: String, b: Double): Double { val k = nodeKey(n.id, p); return if (c.kf[k].isNullOrEmpty()) b else evalProp(c, k, tl) }
    PenNode(v("x", n.x), v("y", n.y), v("ix", n.ix), v("iy", n.iy), v("ox", n.ox), v("oy", n.oy))
}

fun vecAt(c: Clip, text: Boolean, tl: Double): List<PenNode> = nodesAtList(c, vecNodes(c, text), tl)

private fun nodeTimes(c: Clip, ids: List<String>): List<Double> {
    val s = java.util.TreeSet<Double>()
    for (id in ids) for (p in NODE_P) c.kf[nodeKey(id, p)]?.forEach { s.add(r3(it.t)) }
    return s.toList()
}

private fun penVal(n: PenNode, i: Int): Double = when (i) { 0 -> n.x; 1 -> n.y; 2 -> n.ix; 3 -> n.iy; 4 -> n.ox; else -> n.oy }

/**
 * Terapkan perubahan STRUKTURAL pada daftar titik di nilai dasar DAN di setiap key time. `f` menerima daftar titik (di waktu itu) dan
 * mengembalikan daftar baru yang urutannya cocok dengan `outIds` (id titik hasil; id baru untuk titik baru). Easing key dipertahankan per waktu.
 * Semua titik hasil mendapat key di semua key time (jumlah titik sama di seluruh animasi).
 */
fun vecRewrite(c: Clip, text: Boolean, outIds: List<String>, at: Double? = null, atF: ((List<PenNode>) -> List<PenNode>)? = null, f: (List<PenNode>) -> List<PenNode>): Clip {
    // [at] + [atF]: khusus di waktu yang sedang diedit dipakai atF; keyframe lain (dan selainnya) memakai f
    val old = vecNodes(c, text)
    val had = nodeTimes(c, old.map { it.id })
    val times = if (at != null && had.isNotEmpty() && had.none { abs(it - at) < KfTol.eps }) (had + r3(at)).sorted() else had
    val baseNew = (if (times.isEmpty() && atF != null) atF else f)(old.map { toPen(it) })
    if (baseNew.size != outIds.size) return c
    val perTime = times.map { t -> (if (atF != null && at != null && abs(t - at) < KfTol.eps) atF else f)(nodesAtList(c, old, t)) }
    fun easeAt(t: Double): Ease {
        for (n in old) for (p in NODE_P) c.kf[nodeKey(n.id, p)]?.firstOrNull { abs(it.t - t) < .0015 }?.let { return it.ease }
        return Ease()
    }
    var kf = c.kf.filterKeys { k -> old.none { n -> k.startsWith("n:${n.id}:") } }
    if (times.isNotEmpty()) {
        val add = HashMap<String, MutableList<Kf>>()
        times.forEachIndexed { ti, t ->
            val e = easeAt(t)
            outIds.forEachIndexed { i, id ->
                val n = perTime[ti][i]
                NODE_P.forEachIndexed { pi, p -> add.getOrPut(nodeKey(id, p)) { ArrayList() }.add(Kf(t, penVal(n, pi), e)) }
            }
        }
        kf = kf + add
    }
    val list = outIds.mapIndexed { i, id -> toVNode(id, baseNew[i]) }
    return pruneStyle(setList(c.copy(kf = kf), text, list))
}

/** Sisipkan titik di segmen seg (parameter t) tanpa mengubah bentuk. Titik baru = indeks seg + 1. */
fun vecInsert(c: Clip, text: Boolean, seg: Int, t: Double): Clip {
    val old = vecNodes(c, text); if (old.size < 2) return c
    val ia = seg.coerceIn(0, old.size - 1)
    val ids = old.map { it.id }.toMutableList().also { it.add(ia + 1, uid("n")) }
    return vecRewrite(c, text, ids) { nodes -> penSplit(nodes, ia, t) }
}

fun vecAppend(c: Clip, text: Boolean, x: Double, y: Double, at: Double? = null, closed: Boolean = true): Clip {
    val old = vecNodes(c, text)
    val ids = old.map { it.id } + uid("n")
    val put = { nodes: List<PenNode> -> nodes + PenNode(x, y) }
    if (at == null || old.size < 2 || nodeTimes(c, old.map { it.id }).isEmpty()) return vecRewrite(c, text, ids, f = put)
    // keyframe lain: titik baru ditaruh di garisnya sendiri (bentuk tidak berubah), bukan di posisi ketukan
    return vecRewrite(c, text, ids, at, put) { n ->
        if (closed) penSplit(n, n.size - 1, .5)
        else n.dropLast(1) + n.last().copy(ox = 0.0, oy = 0.0) + PenNode(n.last().x, n.last().y)
    }
}

/** Bentuk titik vektor di tiap key time. */
fun vecShapes(c: Clip, text: Boolean): List<List<PenNode>> {
    val list = vecNodes(c, text)
    return nodeTimes(c, list.map { it.id }).map { nodesAtList(c, list, it) }
}

fun vecDelete(c: Clip, text: Boolean, idx: Int): Clip {
    val old = vecNodes(c, text); if (idx !in old.indices) return c
    return vecRewrite(c, text, old.filterIndexed { i, _ -> i != idx }.map { it.id }) { nodes -> nodes.filterIndexed { i, _ -> i != idx } }
}

fun vecClear(c: Clip, text: Boolean): Clip = vecRewrite(c, text, emptyList()) { emptyList() }

/** Gagang otomatis halus untuk titik i. Jalur terbuka: ujung memakai satu tetangga. */
fun vecSmoothAt(nodes: List<PenNode>, i: Int, closed: Boolean): PenNode {
    val n = nodes.size; val a = nodes[i]; if (n < 2) return a
    val p = if (closed) nodes[(i + n - 1) % n] else nodes[max(i - 1, 0)]
    val q = if (closed) nodes[(i + 1) % n] else nodes[min(i + 1, n - 1)]
    val dx = (q.x - p.x) / 6.0; val dy = (q.y - p.y) / 6.0
    return a.copy(ix = -dx, iy = -dy, ox = dx, oy = dy)
}

fun vecSetSmooth(c: Clip, text: Boolean, idx: Int, smooth: Boolean, closed: Boolean): Clip {
    val old = vecNodes(c, text); if (idx !in old.indices) return c
    return vecRewrite(c, text, old.map { it.id }) { nodes ->
        nodes.mapIndexed { i, n -> if (i != idx) n else if (smooth) vecSmoothAt(nodes, i, closed) else penSharpAt(nodes, i) }
    }
}

fun vecSmoothAll(c: Clip, text: Boolean, closed: Boolean): Clip {
    val old = vecNodes(c, text)
    return vecRewrite(c, text, old.map { it.id }) { nodes -> nodes.indices.map { vecSmoothAt(nodes, it, closed) } }
}

fun vecSetClosed(c: Clip, closed: Boolean): Clip {
    val sh = c.sh ?: return c; val x = sh.ext ?: return c
    return c.copy(sh = sh.copy(ext = x.copy(closed = closed)))
}

/* ================= preset -> titik ================= */

private const val KAPPA = 0.5522847498

private fun roundRect(l: Double, t: Double, r: Double, b: Double, rad: Double): List<PenNode> {
    val k = KAPPA * rad
    return listOf(
        PenNode(l + rad, t, ix = -k), PenNode(r - rad, t, ox = k),
        PenNode(r, t + rad, iy = -k), PenNode(r, b - rad, oy = k),
        PenNode(r - rad, b, ix = k), PenNode(l + rad, b, ox = -k),
        PenNode(l, b - rad, iy = k), PenNode(l, t + rad, oy = -k),
    )
}

private fun circleNodes(r: Double): List<PenNode> {
    val k = KAPPA * r
    return listOf(
        PenNode(0.0, -r, -k, 0.0, k, 0.0), PenNode(r, 0.0, 0.0, -k, 0.0, k),
        PenNode(0.0, r, k, 0.0, -k, 0.0), PenNode(-r, 0.0, 0.0, k, 0.0, -k),
    )
}

private fun smoothClosed(pts: List<Pair<Double, Double>>): List<PenNode> {
    val n = pts.size
    return pts.indices.map { i ->
        val p = pts[(i + n - 1) % n]; val q = pts[(i + 1) % n]
        val dx = (q.first - p.first) / 6.0; val dy = (q.second - p.second) / 6.0
        PenNode(pts[i].first, pts[i].second, -dx, -dy, dx, dy)
    }
}

private fun polarNodes(n: Int, fn: (Double) -> Double): List<PenNode> =
    smoothClosed((0 until n).map { i -> val a = i.toDouble() / n * PI * 2; val r = fn(a) / 100.0; (cos(a) * r) to (sin(a) * r) })

/** Titik awal untuk shape preset (aproksimasi bentuknya; pecahan kotak, pusat 0,0). */
fun presetNodes(key: String): List<PenNode> = when (key) {
    "square" -> roundRect(-.42, -.42, .42, .42, .14)
    "pill" -> roundRect(-.46, -.24, .46, .24, .24)
    "circle" -> circleNodes(.44)
    "cookie" -> polarNodes(36) { a -> 38 + 5 * cos(9 * a) }
    "sunny" -> polarNodes(32) { a -> 35 + 9 * abs(cos(4 * a)).pow(.55) }
    "flower" -> polarNodes(24) { a -> 26 + 19 * abs(cos(2.5 * a)) }
    "heart" -> smoothClosed((0 until 20).map { i ->
        val t = i / 20.0 * PI * 2
        (16 * sin(t).pow(3) * 2.7 / 100.0) to ((-(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) * 2.7 + 4) / 100.0)
    })
    "star" -> (0 until 10).map { i -> val a = -PI / 2 + i * PI / 5; val r = (if (i % 2 == 1) 19.0 else 44.0) / 100.0; PenNode(cos(a) * r, sin(a) * r) }
    else -> circleNodes(.44)
}

fun presetVNodes(key: String): List<VNode> = presetNodes(key).map { toVNode(uid("n"), it) }

/** Ubah shape preset jadi shape "path" yang titiknya bisa diedit (bentuk awal = aproksimasi preset). Sudah path -> apa adanya. */
fun convertToPath(c0: Clip): Clip {
    val c = richShape(c0); val sh = c.sh ?: return c; val x = sh.ext ?: return c
    if (sh.shape == "path") return c
    return pruneStyle(c.copy(name = "Path", sh = sh.copy(shape = "path", ext = x.copy(vp = presetVNodes(sh.shape), closed = true))))
}

/** Jalur lengkung bawaan untuk teks: busur landai (pecahan TEXT_PATH_REF). */
fun defaultTextPath(): List<VNode> = listOf(
    VNode(uid("n"), -.42, .12, 0.0, 0.0, .12, -.30),
    VNode(uid("n"), .42, .12, -.12, -.30, 0.0, 0.0),
)
