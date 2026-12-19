package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Editor titik (pen / mask / teks-path): sesi baru mulai TANPA alat aktif; warp (satu alat) mulai dengan Move. */
class PointViewToolTest {
    @Test fun newSessionStartsIdle() {
        PointView.tool = PtTool.Move; PointView.locked = true
        PointView.newSession()
        assertEquals(PtTool.Idle, PointView.tool)
        assertFalse(PointView.locked)
    }
    @Test fun warpSessionStartsWithItsOnlyTool() {
        PointView.newSession(PtTool.Move)
        assertEquals(PtTool.Move, PointView.tool)
    }
    @Test fun defaultToolIsIdle() {
        PointView.newSession()
        assertEquals(PtTool.Idle, PointView.tool)
    }
}
