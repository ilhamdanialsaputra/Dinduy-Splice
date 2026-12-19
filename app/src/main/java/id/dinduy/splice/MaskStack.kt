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

/** Poligon satu mask dalam piksel kotak media (pusat = pusat kotak), x y berselang-seling. Satu sumber untuk pembangun CPU dan GPU (GlMask). */
fun maskPolyPts(m: MaskNow, bw: Float, bh: Float): FloatArray {
    val pen = m.kind == "pen"
    val raw = if (pen) penPolyline(m.pen, 14, true) else maskOutline(m, bw, bh)
    val n = raw.size / 2
    val cs = cos(Math.toRadians(m.r.toDouble())).toFloat(); val sn = sin(Math.toRadians(m.r.toDouble())).toFloat()
    val out = FloatArray(n * 2)
    for (i in 0 until n) {
        val x = if (pen) raw[2 * i] * bw * m.w else raw[2 * i]
        val y = if (pen) raw[2 * i + 1] * bh * m.w else raw[2 * i + 1]
        out[2 * i] = m.x * bw + x * cs - y * sn; out[2 * i + 1] = m.y * bh + x * sn + y * cs
    }
    return out
}

/**
 * Cakupan gabungan (0..1) pada kisi yang menutup [-0.75, 0.75] kotak media.
 * Hasil BIT-SAMA dengan versi brute force lama (diuji pada poligon acak), tapi ~10x lebih cepat: di luar jarak soft/2 dari tepi, cakupan pasti 0 / 1,
 * jadi jarak persis hanya dihitung di pita sekitar tiap segmen, dan sisi dalam / luar ditentukan per baris (garis pindai), bukan per texel x per segmen.
 * Ini jalur yang dilewati setiap frame saat mask bertumpuk / pen dianimasikan.
 */
fun buildCoverage(stack: List<Triple<MaskNow, String, Float>>, tw: Int, th: Int, bw: Float, bh: Float): FloatArray {
    val out = FloatArray(tw * th) { if (stack.firstOrNull()?.second == "add") 0f else 1f }
    val sx = 1.5f * bw / tw; val sy = 1.5f * bh / th
    val best = FloatArray(tw * th)
    for ((m, op, o) in stack) {
        val pts = maskPolyPts(m, bw, bh); val n = pts.size / 2
        val px = FloatArray(n) { pts[2 * it] }; val py = FloatArray(n) { pts[2 * it + 1] }
        val soft = max(m.f * .3f * min(bw, bh), max(sx, sy))
        // pita jarak persis: di luar soft/2 dari semua tepi, v jenuh (0 di luar, 1 di dalam)
        val mx = ceil(soft * .5f / sx).toInt() + 2; val my = ceil(soft * .5f / sy).toInt() + 2
        java.util.Arrays.fill(best, Float.MAX_VALUE)
        var b = n - 1
        for (a in 0 until n) {
            val ex = px[a] - px[b]; val ey = py[a] - py[b]; val l2 = max(ex * ex + ey * ey, 1e-6f)
            val i0 = max(0, floor((min(px[a], px[b]) + .75f * bw) / sx - .5f).toInt() - mx); val i1 = min(tw - 1, ceil((max(px[a], px[b]) + .75f * bw) / sx - .5f).toInt() + mx)
            val j0 = max(0, floor((min(py[a], py[b]) + .75f * bh) / sy - .5f).toInt() - my); val j1 = min(th - 1, ceil((max(py[a], py[b]) + .75f * bh) / sy - .5f).toInt() + my)
            for (j in j0..j1) {
                val wy = (j + .5f) * sy - .75f * bh - py[b]
                for (i in i0..i1) {
                    val wx = (i + .5f) * sx - .75f * bw - px[b]
                    val t = ((wx * ex + wy * ey) / l2).coerceIn(0f, 1f)
                    val dx = wx - ex * t; val dy = wy - ey * t
                    val d2 = dx * dx + dy * dy
                    val k = j * tw + i
                    if (d2 < best[k]) best[k] = d2
                }
            }
            b = a
        }
        val cx = FloatArray(n)
        for (j in 0 until th) {
            val y = (j + .5f) * sy - .75f * bh
            var c = 0; var bb = n - 1
            for (a in 0 until n) {
                if ((py[a] > y) != (py[bb] > y)) { val ex = px[a] - px[bb]; val ey = py[a] - py[bb]; val wy = y - py[bb]; cx[c++] = px[bb] + ex * wy / ey }
                bb = a
            }
            for (i in 0 until tw) {
                val x = (i + .5f) * sx - .75f * bw
                var cnt = 0
                for (q in 0 until c) if (x < cx[q]) cnt++
                val inside = (cnt and 1) != 0
                val b2 = best[j * tw + i]
                var v = if (b2 == Float.MAX_VALUE) (if (inside) 1f else 0f) else (.5f - (if (inside) -sqrt(b2) else sqrt(b2)) / soft).coerceIn(0f, 1f)
                if (m.inv) v = 1f - v
                v *= o
                val k = j * tw + i; val acc = out[k]
                out[k] = when (op) { "sub" -> acc * (1f - v); "int" -> acc * v; else -> acc + v - acc * v }
            }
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
        val g = GroupFx("matte:" + m.c.id, 0.0, 0.0, 0.0, 1.0, null, 1.0, bm = if (single) below.bm else BM_NORMAL)
        if (single) below.bm = BM_NORMAL
        for (k in a..i) ls[k].gfx = ls[k].gfx.take(d) + g + ls[k].gfx.drop(d)
    }
}
