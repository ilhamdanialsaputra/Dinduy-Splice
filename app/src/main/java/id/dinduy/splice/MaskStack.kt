package id.dinduy.splice

import kotlin.math.*

/* Multi-mask: mask aktif = fx.mk (dipakai semua editor lama), sisanya diparkir di fx.more beserta keyframe-nya. */

fun maskList(f: FxSpec): List<MaskSpec> = f.more.toMutableList().apply { add(f.at.coerceIn(0, size), f.mk) }

/** Ubah daftar mask; `f` mengembalikan indeks mask yang jadi aktif. */
fun maskEdit(c: Clip, f: (MutableList<MaskSpec>, Int) -> Int): Clip {
    val fx = c.fx ?: return c
    val cur = fx.at.coerceIn(0, fx.more.size)
    val list = maskList(fx).toMutableList()
    list[cur] = fx.mk.copy(kf = c.kf.filterKeys(::isMaskKey))
    val at = f(list, cur).coerceIn(0, list.lastIndex)
    val act = list.removeAt(at)
    return c.copy(fx = fx.copy(mk = act.copy(kf = emptyMap()), more = list, at = at), kf = c.kf.filterKeys { !isMaskKey(it) } + act.kf)
}

/** (bentuk saat ini, mode, opacity) */
fun maskStack(c: Clip, tl: Double): List<Triple<MaskNow, String, Float>>? {
    val fx = c.fx ?: return null
    if (fx.more.isEmpty() && fx.mk.a >= 1.0 && "mo" !in c.kf) return null
    return maskList(fx).mapNotNull { m ->
        val v = if (m === fx.mk) c else c.copy(fx = fx.copy(mk = m, more = emptyList()), kf = m.kf)
        val n = maskNow(v, tl)?.takeIf { it.kind != "pen" || it.pen.size >= 3 } ?: return@mapNotNull null
        Triple(n, m.op, evalProp(v, "mo", tl).toFloat().coerceIn(0f, 1f))
    }
}

/** Cakupan gabungan (0..1) pada kisi yang menutup [-0.75, 0.75] kotak media. */
fun buildCoverage(stack: List<Triple<MaskNow, String, Float>>, tw: Int, th: Int, bw: Float, bh: Float): FloatArray {
    val out = FloatArray(tw * th) { if (stack.firstOrNull()?.second == "add") 0f else 1f }
    val sx = 1.5f * bw / tw; val sy = 1.5f * bh / th
    for ((m, op, o) in stack) {
        val pen = m.kind == "pen"
        val raw = if (pen) penPolyline(m.pen) else maskOutline(m, bw, bh)
        val n = raw.size / 2
        val cs = cos(Math.toRadians(m.r.toDouble())).toFloat(); val sn = sin(Math.toRadians(m.r.toDouble())).toFloat()
        val px = FloatArray(n); val py = FloatArray(n)
        for (i in 0 until n) {
            val x = if (pen) raw[2 * i] * bw * m.w else raw[2 * i]
            val y = if (pen) raw[2 * i + 1] * bh * m.w else raw[2 * i + 1]
            px[i] = m.x * bw + x * cs - y * sn; py[i] = m.y * bh + x * sn + y * cs
        }
        val soft = max(m.f * .3f * min(bw, bh), max(sx, sy))
        for (j in 0 until th) for (i in 0 until tw) {
            val x = (i + .5f) * sx - .75f * bw; val y = (j + .5f) * sy - .75f * bh
            var best = Float.MAX_VALUE; var inside = false
            var b = n - 1
            for (a in 0 until n) {
                val ex = px[a] - px[b]; val ey = py[a] - py[b]; val wx = x - px[b]; val wy = y - py[b]
                val t = ((wx * ex + wy * ey) / max(ex * ex + ey * ey, 1e-6f)).coerceIn(0f, 1f)
                val dx = wx - ex * t; val dy = wy - ey * t
                best = min(best, dx * dx + dy * dy)
                if ((py[a] > y) != (py[b] > y) && x < px[b] + ex * wy / ey) inside = !inside
                b = a
            }
            var v = (.5f - (if (inside) -sqrt(best) else sqrt(best)) / soft).coerceIn(0f, 1f)
            if (m.inv) v = 1f - v
            v *= o
            val k = j * tw + i; val acc = out[k]
            out[k] = when (op) { "sub" -> acc * (1f - v); "int" -> acc * v; else -> acc + v - acc * v }
        }
    }
    return out
}

/** Mode mask hanya mengenai unit tepat di bawahnya: keduanya dibungkus group terisolasi. `ls` urut dari bawah. */
fun isolateMattes(ls: List<Layer>) {
    for (i in 1 until ls.size) {
        val m = ls[i]
        if (m.bm != BM_MATTE && m.bm != BM_CUT) continue
        val d = m.gfx.size
        val below = ls[i - 1]
        if (d > 0 && below.gfx.getOrNull(d - 1)?.id != m.gfx[d - 1].id) continue
        var a = i - 1
        val gid = below.gfx.getOrNull(d)?.id
        if (gid != null) while (a > 0 && ls[a - 1].gfx.getOrNull(d)?.id == gid) a--
        val single = gid == null
        val g = GroupFx("matte:" + m.c.id, 0.0, 0.0, 0.0, 0.0, null, 1.0, bm = if (single) below.bm else BM_NORMAL)
        if (single) below.bm = BM_NORMAL
        for (k in a..i) ls[k].gfx = ls[k].gfx.take(d) + g + ls[k].gfx.drop(d)
    }
}
