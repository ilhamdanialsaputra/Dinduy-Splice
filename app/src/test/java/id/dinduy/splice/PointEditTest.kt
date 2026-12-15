package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Hit-test titik & gain geser relatif (PointEdit.kt): logika murni, tanpa Android / Compose. */
class PointEditTest {
    private val nan = Float.NaN
    private fun xs(vararg v: Float) = floatArrayOf(*v)

    @Test fun nearestNodeWins() {
        val h = pickPoint(30f, 0f, xs(0f, 40f), xs(0f, 0f), -1, nan, nan, nan, nan, 72f, 54f, false)
        assertEquals(1, h.kind); assertEquals(1, h.idx)
    }

    @Test fun outsideRadiusHitsNothing() {
        val h = pickPoint(500f, 500f, xs(0f), xs(0f), -1, nan, nan, nan, nan, 72f, 54f, false)
        assertEquals(0, h.kind)
    }

    @Test fun collapsedHandleCannotStealTheNode() {
        // gagang keluar hanya 10px dari titik (dempet): menyentuh dekat gagang tetap memegang TITIK
        val h = pickPoint(108f, 100f, xs(100f), xs(100f), 0, 110f, 100f, 90f, 100f, 72f, 54f, false)
        assertEquals(1, h.kind); assertEquals(0, h.idx)
    }

    @Test fun farHandleIsGrabbable() {
        val h = pickPoint(195f, 100f, xs(100f), xs(100f), 0, 200f, 100f, 0f, 100f, 72f, 54f, false)
        assertEquals(2, h.kind)
        val hi = pickPoint(5f, 100f, xs(100f), xs(100f), 0, 200f, 100f, 0f, 100f, 72f, 54f, false)
        assertEquals(3, hi.kind)
    }

    @Test fun lockedOnlySeesTheSelectedPoint() {
        // titik 1 persis di bawah jari, tapi titik 0 digembok: hanya titik 0 yang dihitung (radius dilebarkan)
        val h = pickPoint(50f, 0f, xs(0f, 50f), xs(0f, 0f), 0, nan, nan, nan, nan, 72f, 54f, true)
        assertEquals(1, h.kind); assertEquals(0, h.idx)
        val far = pickPoint(500f, 0f, xs(0f, 500f), xs(0f, 0f), 0, nan, nan, nan, nan, 72f, 54f, true)
        assertEquals(0, far.kind)   // di luar radius: pemanggil memakai geser relatif, bukan memilih titik lain
    }

    @Test fun nudgeGainSlowIsFineFastIsFull() {
        assertEquals(.3f, nudgeGain(0f), 1e-6f)
        assertEquals(1f, nudgeGain(1000f), 1e-6f)
        var prev = nudgeGain(0f)
        for (v in 0..800 step 20) { val g = nudgeGain(v.toFloat()); assertTrue(g >= prev - 1e-6f); prev = g }
    }
}
