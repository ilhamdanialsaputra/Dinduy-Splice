package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import java.util.Random
import kotlin.math.*

/**
 * buildPenSdf / buildCoverage dioptimalkan (pita jarak + garis pindai). Hasilnya harus sama dengan implementasi brute force lama,
 * yang disalin apa adanya di sini sebagai acuan.
 */
class MaskFastTest {
    private fun refSdf(nodes: List<PenNode>, tw: Int, th: Int): FloatArray {
        val poly = penPolyline(nodes); val m = poly.size / 2
        val out = FloatArray(tw * th); val lim = 60f
        if (m < 3) { java.util.Arrays.fill(out, lim); return out }
        val px = FloatArray(m); val py = FloatArray(m)
        for (i in 0 until m) { px[i] = (poly[2 * i] + .75f) / 1.5f * tw; py[i] = (poly[2 * i + 1] + .75f) / 1.5f * th }
        for (j in 0 until th) {
            val y = j + .5f
            for (i in 0 until tw) {
                val x = i + .5f
                var best = Float.MAX_VALUE; var wn = 0
                for (s in 0 until m) {
                    val x0 = px[s]; val y0 = py[s]; val s1 = if (s + 1 == m) 0 else s + 1; val x1 = px[s1]; val y1 = py[s1]
                    val ex = x1 - x0; val ey = y1 - y0; val wx = x - x0; val wy = y - y0
                    val l2 = ex * ex + ey * ey
                    var t = if (l2 > 1e-9f) (wx * ex + wy * ey) / l2 else 0f
                    t = if (t < 0f) 0f else if (t > 1f) 1f else t
                    val dx = wx - ex * t; val dy = wy - ey * t
                    val d2 = dx * dx + dy * dy
                    if (d2 < best) best = d2
                    if ((y0 <= y) != (y1 <= y)) { val xi = x0 + (y - y0) / (y1 - y0) * ex; if (xi > x) wn += if (y1 > y0) 1 else -1 }
                }
                val d = sqrt(best)
                out[j * tw + i] = (if (wn != 0) -d else d).coerceIn(-lim, lim)
            }
        }
        return out
    }

    private fun refCoverage(stack: List<Triple<MaskNow, String, Float>>, tw: Int, th: Int, bw: Float, bh: Float): FloatArray {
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

    private fun randomPen(r: Random, curvy: Boolean): List<PenNode> {
        val n = 3 + r.nextInt(8)
        return List(n) { i ->
            val a = 2 * PI * i / n; val rad = .15 + r.nextDouble() * .25
            val h = if (curvy) .05 + r.nextDouble() * .1 else 0.0
            PenNode(cos(a) * rad, sin(a) * rad, -sin(a) * h, cos(a) * h, sin(a) * h, -cos(a) * h)
        }
    }

    private fun maxDiff(a: FloatArray, b: FloatArray): Float { var w = 0f; for (i in a.indices) w = max(w, abs(a[i] - b[i])); return w }

    @Test fun penSdfMatchesBruteForceForCurvedAndStraightPaths() {
        val r = Random(11)
        for (it in 0 until 12) {
            val nodes = randomPen(r, it % 2 == 0)
            val dims = penSdfDims(.6f + r.nextFloat() * 1.5f)
            val a = refSdf(nodes, dims[0], dims[1]); val b = buildPenSdf(nodes, dims[0], dims[1])
            assertEquals(a.size, b.size)
            assertTrue("sdf selisih ${maxDiff(a, b)}", maxDiff(a, b) < 1e-3f)
        }
    }

    @Test fun coverageMatchesBruteForceForShapesAndPens() {
        val r = Random(5)
        val kinds = listOf("rect", "ellipse", "poly", "star", "pen")
        for (it in 0 until 10) {
            val bw = 800f + r.nextInt(400); val bh = 500f + r.nextInt(700)
            val d = penSdfDims(bw / bh).let { dd -> intArrayOf(dd[0] * 8 / 5, dd[1] * 8 / 5) }
            val stack = ArrayList<Triple<MaskNow, String, Float>>()
            for (q in 0 until 1 + r.nextInt(3)) {
                val kind = kinds[r.nextInt(kinds.size)]
                val m = MaskNow(kind, (r.nextFloat() - .5f) * .3f, (r.nextFloat() - .5f) * .3f, .3f + r.nextFloat() * .5f, .3f + r.nextFloat() * .5f,
                    r.nextFloat() * 90f, r.nextFloat() * .4f, if (r.nextBoolean()) 0f else r.nextFloat() * .5f, r.nextBoolean(), 3 + r.nextInt(6), .3f + r.nextFloat() * .4f,
                    if (kind == "pen") randomPen(r, r.nextBoolean()) else emptyList())
                stack.add(Triple(m, listOf("add", "sub", "int")[if (q == 0) 0 else r.nextInt(3)], .4f + r.nextFloat() * .6f))
            }
            val a = refCoverage(stack, d[0], d[1], bw, bh); val b = buildCoverage(stack, d[0], d[1], bw, bh)
            assertTrue("cakupan selisih ${maxDiff(a, b)}", maxDiff(a, b) < 1e-3f)
        }
    }

    @Test fun trimmedPolylineKeepsCurvedEdges() {
        val straight = listOf(PenNode(0.0, 0.0), PenNode(.5, 0.0), PenNode(.5, .5))
        assertEquals(3 * 2, penPolyline(straight, 14, true).size)
        assertEquals(3 * 14 * 2, penPolyline(straight).size)
        val curvy = listOf(PenNode(0.0, 0.0, 0.0, 0.0, .1, 0.0), PenNode(.5, 0.0, -.1, 0.0, 0.0, 0.0), PenNode(.5, .5))
        assertTrue(penPolyline(curvy, 14, true).size > 3 * 2)
    }
}
