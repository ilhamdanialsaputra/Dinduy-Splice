package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

/** Keyframe: toleransi & grid frame tidak boleh bergantung pada zoom, dan drag selalu mendarat di grid frame. */
class KfAccuracyTest {
    @Before fun fps30() { KfTol.setFps(30) }

    private fun clip(vararg ts: Double): Clip =
        T.shape("a", 0.0, 4.0).copy(kf = mapOf("x" to ts.map { Kf(it, it * 10) }))

    @Test fun zoomDoesNotChangeTolerance() {
        KfTol.setFps(30)
        val before = KfTol.eps
        KfTol.forPps(14f); assertEquals(before, KfTol.eps, 0.0)
        KfTol.forPps(6000f); assertEquals(before, KfTol.eps, 0.0)
    }

    @Test fun toleranceIsHalfAFrame() {
        KfTol.setFps(30); assertEquals(0.5 / 30, KfTol.eps, 1e-12)
        KfTol.setFps(60); assertEquals(0.5 / 60, KfTol.eps, 1e-12)
    }

    @Test fun keysOneFrameApartStaySeparate() {
        KfTol.setFps(30)
        val c = clip(1.0)
        val r = upsertKf(c, "x", 1.0 + 1.0 / 30, 5.0)
        assertEquals(2, r.kf["x"]!!.size)
    }

    @Test fun keyWithinHalfFrameUpdatesExisting() {
        KfTol.setFps(30)
        val c = clip(1.0)
        val r = upsertKf(c, "x", 1.0 + 0.004, 5.0)
        assertEquals(1, r.kf["x"]!!.size)
    }

    @Test fun dragSnapsToFrameGridInsideBounds() {
        KfTol.setFps(30)
        val c = clip(1.0, 2.0)                       // key 1.0 s digeser; tetangga di 2.0 s
        for (raw in listOf(0.0, 0.017, 0.5, 0.9871, 1.2, 5.0, -3.0)) {
            val d = snapKfDeltaToFrame(c, listOf(1.0), raw, 30)
            val t = 1.0 + d
            assertTrue("t=$t di dalam klip", t >= -1e-9 && t <= 4.0 + 1e-9)
            assertTrue("t=$t tidak menimpa tetangga", t <= 2.0 - KfTol.gap + 1e-9)
            val frames = t * 30
            assertEquals("t=$t di grid frame", frames.roundToLong().toDouble(), frames, 1e-6)
        }
    }

    @Test fun dragNeverLeavesTheSafeRangeEvenForOffGridNeighbours() {
        KfTol.setFps(30)
        val c = clip(1.0, 2.013)                     // tetangga di luar grid
        for (raw in listOf(0.2, 0.98, 1.0, 1.1)) {
            val d = snapKfDeltaToFrame(c, listOf(1.0), raw, 30)
            assertTrue(1.0 + d <= 2.013 - KfTol.gap + 1e-9)
        }
    }

    @Test fun roundTripKeepsKeysOnGrid() {
        KfTol.setFps(60)
        val c = clip(0.5)
        val d = snapKfDeltaToFrame(c, listOf(0.5), 0.0123, 60)
        val moved = moveKfGroup(c, listOf(0.5), d)
        val t = moved.kf["x"]!!.first().t
        assertTrue(abs(t * 60 - (t * 60).roundToLong()) < 0.07)   // r3 = pembulatan 1 ms
    }
}
