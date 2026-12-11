package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class AffineTest {
    private fun assertLin(exp: DoubleArray, act: DoubleArray, eps: Double = 1e-9) {
        for (i in 0..3) assertEquals("elemen $i", exp[i], act[i], eps)
    }

    @Test fun identityAndScale() {
        assertLin(doubleArrayOf(1.0, 0.0, 0.0, 1.0), linOf(1.0, 1.0, 0.0, 0.0, 0.0))
        val (x, y) = linApply(linOf(2.0, 3.0, 0.0, 0.0, 0.0), 1.0, 1.0)
        assertEquals(2.0, x, 1e-9); assertEquals(3.0, y, 1e-9)
        assertEquals(6.0, linDet(linOf(2.0, 3.0, 0.0, 0.0, 0.0)), 1e-9)
    }

    @Test fun rotationQuarterTurn() {
        val (x, y) = linApply(linOf(1.0, 1.0, 0.0, 0.0, 90.0), 1.0, 0.0)
        assertEquals(0.0, x, 1e-9); assertEquals(1.0, y, 1e-9)
    }

    @Test fun skewAxes() {
        val (x, y) = linApply(linOf(1.0, 1.0, 45.0, 0.0, 0.0), 0.0, 1.0)
        assertEquals(1.0, x, 1e-9); assertEquals(1.0, y, 1e-9)
        val (a, b) = linApply(linOf(1.0, 1.0, 0.0, 45.0, 0.0), 1.0, 0.0)
        assertEquals(1.0, a, 1e-9); assertEquals(1.0, b, 1e-9)
    }

    @Test fun skewIsClampedSoItStaysFinite() {
        val m = linOf(1.0, 1.0, 90.0, 0.0, 0.0)
        assertTrue(m.all { it.isFinite() })
        assertEquals(tanDeg(SKEW_MAX), tanDeg(200.0), 1e-9)
    }

    @Test fun scaleIsAppliedBeforeSkew() {
        // skew X menggeser sumbu v sebesar tan(kx) · sy (bukan tan(kx) saja)
        val (x, _) = linApply(linOf(1.0, 3.0, 45.0, 0.0, 0.0), 0.0, 1.0)
        assertEquals(3.0, x, 1e-9)
    }

    @Test fun inverseMultipliesToIdentity() {
        val m = linOf(2.0, 3.0, 20.0, 10.0, 30.0)
        assertLin(linId(), linMul(linInv(m)!!, m), 1e-9)
        assertNull(linInv(doubleArrayOf(1.0, 2.0, 2.0, 4.0)))
    }

    @Test fun multiplyAppliesRightFirst() {
        val rot = linOf(1.0, 1.0, 0.0, 0.0, 90.0); val sc = linOf(2.0, 1.0, 0.0, 0.0, 0.0)
        val (x, y) = linApply(linMul(rot, sc), 1.0, 0.0)   // skala dulu (2,0) lalu putar -> (0,2)
        assertEquals(0.0, x, 1e-9); assertEquals(2.0, y, 1e-9)
    }

    @Test fun decomposeRoundTripsGeneralMatrices() {
        val cases = listOf(
            linOf(1.5, 0.8, 30.0, 0.0, 40.0),
            linOf(1.2, 0.9, 15.0, 20.0, -35.0),
            linOf(0.4, 2.5, -40.0, 10.0, 170.0),
            linMul(linOf(1.0, 2.0, 0.0, 0.0, 0.0), linOf(1.0, 1.0, 0.0, 0.0, 45.0)),
        )
        for (m in cases) {
            val d = linDecompose(m)
            assertLin(m, linOf(d.s, d.s * d.ar, d.skx, 0.0, d.r), 1e-7)
        }
    }

    @Test fun decomposeKeepsRotationNearHint() {
        val d = linDecompose(linOf(1.0, 1.0, 0.0, 0.0, 370.0), 370.0)
        assertEquals(370.0, d.r, 1e-6)
        val e = linDecompose(linOf(1.0, 1.0, 0.0, 0.0, -170.0), 190.0)
        assertEquals(190.0, e.r, 1e-6)
    }

    @Test fun decomposeUniformIsExact() {
        val d = linDecompose(linOf(2.0, 2.0, 0.0, 0.0, 25.0), 25.0)
        assertEquals(2.0, d.s, 1e-9); assertEquals(1.0, d.ar, 1e-9); assertEquals(0.0, d.skx, 1e-9); assertEquals(25.0, d.r, 1e-9)
    }

    @Test fun magnitudeIsLargestAxis() {
        assertEquals(3.0, linMag(linOf(2.0, 3.0, 0.0, 0.0, 33.0)), 1e-9)
    }

    @Test fun wrapAngles() {
        assertEquals(10.0, wrap180(370.0), 1e-9); assertEquals(-170.0, wrap180(190.0), 1e-9); assertEquals(180.0, wrap180(-180.0), 1e-9)
    }

    @Test fun uniformDetection() {
        assertTrue(Props(0.0, 0.0, 2.0, 30.0, 1.0).isUniform())
        assertFalse(Props(0.0, 0.0, 2.0, 30.0, 1.0, ar = 1.5).isUniform())
        assertFalse(Props(0.0, 0.0, 1.0, 0.0, 1.0, skx = 5.0).isUniform())
    }

    @Test fun layerDrawLinPutsTransitionOutsideTheLayerTransform() {
        val c = T.shape("a", 0.0, 1.0)
        val l = Layer(c, 0.0, 0.0, 2.0, 0.0, 1.0, 0.0, 0.0, 90.0, 1.0, null, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, ar = 0.5)
        // lebar 2, tinggi 1; putaran transisi 90° dikerjakan setelahnya: sumbu u (1,0) -> (0,2)
        val (x, y) = linApply(l.drawLin(), 1.0, 0.0)
        assertEquals(0.0, x, 1e-9); assertEquals(2.0, y, 1e-9)
        val (a, b) = linApply(l.drawLin(), 0.0, 1.0)
        assertEquals(-1.0, a, 1e-9); assertEquals(0.0, b, 1e-9)
    }
}
