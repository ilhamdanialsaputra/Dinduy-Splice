package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class ResolveDropTest {
    private val a = T.shape("A", 0.0, 2.0)

    @Test fun rowWithFreeSpaceIsFree() {
        val rows = listOf(T.track("t1", a), T.track("t2", T.shape("B", 4.0, 2.0)))
        assertEquals(Free(1, 0.0), resolveDrop(rows, a, 0, DRow(1, false), 0.0))
    }

    @Test fun occupiedRowSwapsWhenDisplacedClipFitsAtSource() {
        val b = T.shape("B", 0.0, 2.0)
        val rows = listOf(T.track("t1", a), T.track("t2", b))
        assertEquals(Swap(1, 0.0), resolveDrop(rows, a, 0, DRow(1, false), 0.0))
    }

    @Test fun occupiedRowMakesNewRowWhenSwapDoesNotFit() {
        val x = T.shape("X", 1.0, 2.0)
        val b = T.shape("B", 0.0, 2.0)
        val rows = listOf(T.track("t1", a, x), T.track("t2", b))
        assertEquals(NewRow(1, 0.0), resolveDrop(rows, a, 0, DRow(1, false), 0.0))
        assertEquals(NewRow(2, 0.0), resolveDrop(rows, a, 0, DRow(1, true), 0.0))
    }

    @Test fun gapOnOwnSingleClipRowStaysFree() {
        val rows = listOf(T.track("t1", a))
        assertEquals(Free(0, 1.5), resolveDrop(rows, a, 0, DGap(0), 1.5))
        assertEquals(Free(0, 1.5), resolveDrop(rows, a, 0, DGap(1), 1.5))
    }

    @Test fun gapBetweenRowsMakesNewRow() {
        val rows = listOf(T.track("t1", a, T.shape("X", 3.0, 1.0)))
        assertEquals(NewRow(1, 2.0), resolveDrop(rows, a, 0, DGap(1), 2.0))
    }

    @Test fun negativeStartClampsToZero() {
        val rows = listOf(T.track("t1", a), T.track("t2"))
        assertEquals(0.0, resolveDrop(rows, a, 0, DRow(1, false), -3.0).start, 1e-9)
    }

    @Test fun applyDropNewRowCreatesRowAndRemovesSource() {
        val rows = listOf(T.track("t1", a), T.track("t2", T.shape("B", 0.0, 2.0)))
        val out = applyDrop(rows, "A", NewRow(0, 3.0))
        assertEquals(3, out.size)
        assertEquals(listOf("A"), out[0].clips.map { it.id })
        assertEquals(3.0, out[0].clips[0].start, 1e-9)
        assertTrue(out[1].clips.isEmpty())
        assertEquals(listOf("B"), out[2].clips.map { it.id })
    }

    @Test fun applyDropSwapExchangesRows() {
        val b = T.shape("B", 0.0, 2.0)
        val rows = listOf(T.track("t1", a), T.track("t2", b))
        val out = applyDrop(rows, "A", Swap(1, 0.0))
        assertEquals(listOf("B"), out[0].clips.map { it.id })
        assertEquals(listOf("A"), out[1].clips.map { it.id })
    }

    @Test fun applyDropFreeMovesClip() {
        val rows = listOf(T.track("t1", a), T.track("t2", T.shape("B", 5.0, 1.0)))
        val out = applyDrop(rows, "A", Free(1, 1.0))
        assertTrue(out[0].clips.isEmpty())
        assertEquals(setOf("A", "B"), out[1].clips.map { it.id }.toSet())
    }

    @Test fun dropHitsListsOverlappingOnly() {
        val rows = listOf(T.track("t1", a), T.track("t2", T.shape("B", 1.0, 2.0), T.shape("C", 5.0, 1.0)))
        assertEquals(listOf("B"), dropHits(rows, a, 1, 0.0).map { it.id })
    }

    @Test fun dropZoneTopAndEmpty() {
        assertEquals(DGap(0), dropZone(-5f, 2, 60f, null))
        assertEquals(DGap(0), dropZone(10f, 0, 60f, null))
    }

    @Test fun slotKeyIgnoresStart() {
        assertEquals(Free(1, 0.0).slotKey(), Free(1, 9.0).slotKey())
        assertNotEquals(Free(1, 0.0).slotKey(), Swap(1, 0.0).slotKey())
    }
}
