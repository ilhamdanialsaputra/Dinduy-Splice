package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Hitung murni jalur shape kaya di GPU: geometri gradien harus sama dengan fillShader, panjang busur, dan gerbang fitur. */
class GlVecPaintTest {
    private fun fill(kind: Int, ang: Float = 0f, cx: Float = .5f, cy: Float = .5f, rad: Float = .5f, op: Float = 1f, n: Int = 2) =
        FillNow(kind, IntArray(n) { 0xFF000000.toInt() or (it * 0x40) }, FloatArray(n) { it / (n - 1f) }, ang, cx, cy, rad, op)

    @Test fun linearGradientMatchesFillShaderGeometry() {
        val p = GPaint()
        // 0 derajat: dari tepi kiri ke tepi kanan di tengah vertikal
        assertTrue(fillToGPaint(fill(1, ang = 0f), 0f, 0f, 100f, 50f, 1.0, 0f, 0f, 1.0, p))
        assertEquals(0f, p.g0, 1e-3f); assertEquals(25f, p.g1, 1e-3f); assertEquals(100f, p.g2, 1e-3f); assertEquals(25f, p.g3, 1e-3f)
        // 90 derajat: dari atas ke bawah di tengah horizontal
        fillToGPaint(fill(1, ang = 90f), 0f, 0f, 100f, 50f, 1.0, 0f, 0f, 1.0, p)
        assertEquals(50f, p.g0, 1e-3f); assertEquals(0f, p.g1, 1e-3f); assertEquals(50f, p.g2, 1e-3f); assertEquals(50f, p.g3, 1e-3f)
        // 45 derajat pada kotak bukan persegi: setengah panjang = (|dx| w + |dy| h) / 2
        fillToGPaint(fill(1, ang = 45f), 0f, 0f, 100f, 50f, 1.0, 0f, 0f, 1.0, p)
        val half = (Math.cos(Math.PI / 4) * 100 + Math.sin(Math.PI / 4) * 50).toFloat() / 2f
        val d = Math.cos(Math.PI / 4).toFloat()
        assertEquals(50f - d * half, p.g0, 1e-2f); assertEquals(25f - d * half, p.g1, 1e-2f)
        assertEquals(50f + d * half, p.g2, 1e-2f); assertEquals(25f + d * half, p.g3, 1e-2f)
    }

    @Test fun pathUnitsMapToRasterPixels() {
        val p = GPaint()
        // piksel = (x * sc - o) * rs
        fillToGPaint(fill(1, ang = 0f), 0f, 0f, 100f, 50f, 2.0, 10f, 5f, 0.5, p)
        assertEquals((0f * 2 - 10f) * .5f, p.g0, 1e-3f); assertEquals((25f * 2 - 5f) * .5f, p.g1, 1e-3f)
        assertEquals((100f * 2 - 10f) * .5f, p.g2, 1e-3f)
    }

    @Test fun radialCenterAndRadius() {
        val p = GPaint()
        fillToGPaint(fill(2, cx = .25f, cy = .75f, rad = .5f), 10f, 20f, 110f, 70f, 1.0, 0f, 0f, 1.0, p)
        assertEquals(10f + .25f * 100f, p.g0, 1e-3f); assertEquals(20f + .75f * 50f, p.g1, 1e-3f)
        assertEquals(.5f * 100f, p.g2, 1e-3f)                       // rad * max(w, h)
        fillToGPaint(fill(2, rad = .5f), 10f, 20f, 110f, 70f, 2.0, 0f, 0f, 3.0, p)
        assertEquals(.5f * 100f * 2f * 3f, p.g2, 1e-3f)             // skala path -> raster
    }

    @Test fun solidAndStopsAndLimits() {
        val p = GPaint()
        assertTrue(fillToGPaint(fill(0, n = 1), 0f, 0f, 1f, 1f, 1.0, 0f, 0f, 1.0, p)); assertEquals(0, p.kind); assertEquals(1, p.n)
        assertTrue(fillToGPaint(fill(1, n = 3, op = .5f), 0f, 0f, 1f, 1f, 1.0, 0f, 0f, 1.0, p))
        assertEquals(3, p.n); assertEquals(.5f, p.op, 0f); assertEquals(.5f, p.pos[1], 1e-6f)
        assertFalse(fillToGPaint(fill(1, n = RICH_MAX_STOPS + 1), 0f, 0f, 1f, 1f, 1.0, 0f, 0f, 1.0, p))
        // satu warna untuk gradien = solid (sama dengan fillShader)
        fillToGPaint(fill(1, n = 1), 0f, 0f, 1f, 1f, 1.0, 0f, 0f, 1.0, p); assertEquals(0, p.kind)
    }

    @Test fun colorChannelsAreUnpremultiplied() {
        val p = GPaint()
        val f = FillNow(0, intArrayOf(0x80FF8000.toInt()), floatArrayOf(0f), 0f, .5f, .5f, .5f, 1f)
        fillToGPaint(f, 0f, 0f, 1f, 1f, 1.0, 0f, 0f, 1.0, p)
        assertEquals(1f, p.col[0], 1e-3f); assertEquals(128 / 255f, p.col[1], 1e-3f); assertEquals(0f, p.col[2], 1e-3f); assertEquals(128 / 255f, p.col[3], 1e-3f)
    }

    @Test fun arcLengthOpenAndClosed() {
        val sq = floatArrayOf(0f, 0f, 10f, 0f, 10f, 10f, 0f, 10f)
        val cum = FloatArray(4)
        assertEquals(40f, cumLen(sq, 4, true, cum), 1e-4f)
        assertArrayEquals(floatArrayOf(0f, 10f, 20f, 30f), cum, 1e-4f)
        assertEquals(30f, cumLen(sq, 4, false, cum), 1e-4f)
    }

    private fun style(fills: List<FillNow> = emptyList(), strokes: List<StrokeNow> = emptyList(), nodes: List<PenNode>? = null, closed: Boolean = true) =
        ShapeStyleNow(fills, strokes, nodes, closed)
    private fun stroke(fill: FillNow = fill(0, n = 1), dash: Float = 0f) = StrokeNow(fill, 4f, 1, 1, 4f, dash, 0f, 0f, 1f)

    @Test fun featureGate() {
        assertEquals(RF_BASE, richNeedBits(style(listOf(fill(0, n = 1)), listOf(stroke()))))
        assertEquals(RF_BASE or RF_GRAD, richNeedBits(style(listOf(fill(1)), emptyList())))
        assertEquals(RF_BASE or RF_GRAD, richNeedBits(style(emptyList(), listOf(stroke(fill(2))))))     // gradien pada isi stroke
        assertEquals(RF_BASE or RF_DASH, richNeedBits(style(emptyList(), listOf(stroke(dash = 6f)))))
        val nodes = listOf(PenNode(0.0, 0.0), PenNode(50.0, 0.0), PenNode(50.0, 50.0))
        assertEquals(RF_BASE or RF_OPEN, richNeedBits(style(nodes = nodes, closed = false)))
        assertEquals(RF_BASE, richNeedBits(style(nodes = nodes, closed = true)))
        assertEquals(RF_BASE or RF_OPEN, richNeedBits(style(nodes = nodes.take(2), closed = true)))   // < 3 titik = terbuka
    }

    @Test fun gateRejectsOverLimits() {
        assertEquals(-1, richNeedBits(style(List(RICH_MAX_PAINTS + 1) { fill(0, n = 1) })))
        assertEquals(-1, richNeedBits(style(listOf(fill(1, n = RICH_MAX_STOPS + 1)))))
        // total titik warna melewati larik uniform di shader
        assertEquals(-1, richNeedBits(style(List(4) { fill(1, n = 8) }, List(1) { stroke(fill(1, n = 8)) })))
    }
}
