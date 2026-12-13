package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Navigasi cerdas playhead (TimelineNav): murni logika, tanpa Android. */
class NavTest {
    private val a = NavClip("a", 0.0, 4.0, doubleArrayOf(1.0, 2.5))
    private val b = NavClip("b", 4.0, 8.0, doubleArrayOf(6.0))
    private val c = NavClip("c", 2.0, 5.0, doubleArrayOf(3.0))
    private val d = NavData(listOf(a, b, c), doubleArrayOf(2.0, 7.0), 0.0, 8.0)

    private fun walk(d: NavData, sel: List<NavClip>, start: Double, dir: Int, far: Boolean): List<Double> {
        var from = start; val out = ArrayList<Double>()
        repeat(60) { val n = TimelineNav.find(d, sel, from, dir, far); if (n.isNaN()) return out; out.add(n); from = n }
        return out
    }

    @Test fun nearVisitsEveryPointInOrder() {
        assertEquals(listOf(1.0, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0), walk(d, emptyList(), 0.0, 1, false))
    }

    @Test fun nearLeftIsMirror() {
        assertEquals(listOf(7.0, 6.0, 5.0, 4.0, 3.0, 2.5, 2.0, 1.0, 0.0), walk(d, emptyList(), 8.0, -1, false))
    }

    @Test fun farSkipsKeyframesAndStopsAtLandmarks() {
        assertEquals(listOf(2.0, 4.0, 5.0, 7.0, 8.0), walk(d, emptyList(), 0.0, 1, true))
        assertEquals(listOf(7.0, 5.0, 4.0, 2.0, 0.0), walk(d, emptyList(), 8.0, -1, true))
    }

    @Test fun noTargetAtTimelineEnds() {
        assertTrue(TimelineNav.find(d, emptyList(), 0.0, -1, false).isNaN())
        assertTrue(TimelineNav.find(d, emptyList(), 0.0, -1, true).isNaN())
        assertTrue(TimelineNav.find(d, emptyList(), 8.0, 1, false).isNaN())
        assertTrue(TimelineNav.find(d, emptyList(), 8.0, 1, true).isNaN())
        assertEquals(4 or 8, TimelineNav.mask(d, emptyList(), 0.0))
        assertEquals(1 or 2, TimelineNav.mask(d, emptyList(), 8.0))
        assertEquals(15, TimelineNav.mask(d, emptyList(), 3.3))
    }

    @Test fun emptyTimelineHasNoTargets() {
        val e = NavData(emptyList(), DoubleArray(0), 0.0, 0.0)
        assertEquals(0, TimelineNav.mask(e, emptyList(), 0.0))
    }

    @Test fun markersAreTargetsWithoutClips() {
        val e = NavData(emptyList(), doubleArrayOf(1.5, 3.0), 0.0, 5.0)
        assertEquals(listOf(1.5, 3.0, 5.0), walk(e, emptyList(), 0.0, 1, false))
        assertEquals(listOf(1.5, 3.0, 5.0), walk(e, emptyList(), 0.0, 1, true))
    }

    @Test fun selectedClipFocusesItsOwnPoints() {
        // di dalam klip a: key klip c (3.0) tidak mengganggu, dan tidak pernah melewati ujung klip (4.0)
        assertEquals(listOf(1.0, 2.0, 2.5, 4.0), walk(d, listOf(a), 0.5, 1, false).take(4))
        assertEquals(4.0, TimelineNav.find(d, listOf(a), 3.9, 1, false), 1e-9)
        assertEquals(2.5, TimelineNav.find(d, listOf(a), 4.0, -1, false), 1e-9)
        assertEquals(2.0, TimelineNav.find(d, listOf(a), 0.5, 1, true), 1e-9)
    }

    @Test fun leavingSelectedClipReturnsToGeneralNavigation() {
        // di ujung akhir klip a bergerak keluar -> semua klip (5.0 = akhir klip c)
        assertEquals(5.0, TimelineNav.find(d, listOf(a), 4.0, 1, false), 1e-9)
        // di luar klip: titik terdekat umum
        assertEquals(6.0, TimelineNav.find(d, listOf(a), 5.0, 1, false), 1e-9)
    }

    @Test fun closePointsNeverRepeatOrStall() {
        val e = NavData(listOf(NavClip("x", 0.0, 3.0, doubleArrayOf(2.0005, 2.9999))), doubleArrayOf(2.0, 3.0), 0.0, 3.0)
        val w = walk(e, emptyList(), 0.0, 1, false)
        for (i in 1 until w.size) assertTrue(w[i] > w[i - 1] + TimelineNav.EPS)
        assertEquals(3.0, w.last(), 2 * TimelineNav.EPS)   // titik < EPS dari ujung dianggap sudah di ujung
        assertTrue(walk(e, emptyList(), 3.0, -1, false).size >= 2)
    }

    @Test fun groupScopeBoundsAreWindow() {
        // container group: jendela [10, 14]; titik di luar jendela diabaikan
        val g = NavData(listOf(NavClip("k", 8.0, 16.0, doubleArrayOf(9.0, 12.0, 15.0))), doubleArrayOf(11.0), 10.0, 14.0)
        assertEquals(listOf(11.0, 12.0, 14.0), walk(g, emptyList(), 10.0, 1, false))
        assertEquals(10.0, TimelineNav.edge(g, -1), 1e-9)
        assertEquals(14.0, TimelineNav.edge(g, 1), 1e-9)
    }

    @Test fun buttonGeometry() {
        assertEquals(-1, TimelineNav.btnAt(500f, 1000f, 1f))
        assertEquals(-1, TimelineNav.btnAt(530f, 1000f, 1f))      // zona kepala playhead
        assertEquals(1, TimelineNav.btnAt(455f, 1000f, 1f))       // Near kiri
        assertEquals(0, TimelineNav.btnAt(430f, 1000f, 1f))       // Far kiri
        assertEquals(2, TimelineNav.btnAt(545f, 1000f, 1f))       // Near kanan
        assertEquals(3, TimelineNav.btnAt(580f, 1000f, 1f))       // Far kanan
        assertEquals(-1, TimelineNav.btnAt(590f, 1000f, 1f))      // di luar kapsul
        assertEquals(2, TimelineNav.btnAt(1090f, 2000f, 2f))      // kerapatan 2x
        assertEquals(-1, TimelineNav.btnAt(100f, 200f, 1f))       // timeline terlalu sempit: tombol tidak ada
    }
}
