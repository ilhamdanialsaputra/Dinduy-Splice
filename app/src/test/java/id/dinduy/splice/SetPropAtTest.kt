package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class SetPropAtTest {
    private fun armed(): Clip = T.shape("a", 0.0, 4.0).copy(
        kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 100.0)))
    )

    @Test fun unarmedChangesBaseOnly() {
        val c = T.shape("a", 0.0, 4.0)
        val r = setPropAt(c, "x", 50.0, 1.0)
        assertEquals(50.0, r.base.x, 1e-9)
        assertTrue(r.kf.isEmpty())
    }

    @Test fun unarmedIgnoresPlayheadOutsideClip() {
        val c = T.shape("a", 0.0, 4.0)
        val r = setPropAt(c, "y", 9.0, 99.0)
        assertEquals(9.0, r.base.y, 1e-9)
    }

    @Test fun isArmedFollowsKeys() {
        assertFalse(isArmed(T.shape("a", 0.0, 4.0)))
        assertTrue(isArmed(armed()))
    }

    @Test fun armedUpdatesExistingKeyAtPlayhead() {
        val r = setPropAt(armed(), "x", 77.0, 2.0)
        val list = r.kf["x"]!!
        assertEquals(2, list.size)
        assertEquals(77.0, list.last().v, 1e-9)
        assertEquals(setOf("x"), r.kf.keys)
    }

    @Test fun armedCreatesKeyAndSnapshotsOtherProps() {
        val r = setPropAt(armed(), "y", 30.0, 1.0)
        val y = r.kf["y"]!!.first { abs(it.t - 1.0) < .01 }
        assertEquals(30.0, y.v, 1e-9)
        assertTrue(r.kf["x"]!!.any { abs(it.t - 1.0) < .01 })
        assertEquals(0.0, r.base.y, 1e-9)
    }

    @Test fun oneGestureMakesOneKey() {
        var c = armed()
        c = setPropAt(c, "y", 30.0, 1.0)
        c = setPropAt(c, "x", 10.0, 1.0)
        c = setPropAt(c, "y", 35.0, 1.0)
        assertEquals(1, c.kf["y"]!!.count { abs(it.t - 1.0) < .01 })
        assertEquals(1, c.kf["x"]!!.count { abs(it.t - 1.0) < .01 })
        assertEquals(35.0, c.kf["y"]!!.first { abs(it.t - 1.0) < .01 }.v, 1e-9)
        assertEquals(10.0, c.kf["x"]!!.first { abs(it.t - 1.0) < .01 }.v, 1e-9)
    }

    @Test fun armedOutsideClipReturnsClipUntouched() {
        val c = armed()
        assertEquals(c, setPropAt(c, "x", 5.0, 10.0))
        assertTrue(autoKeyBlocked(c, "x", 10.0))
        assertFalse(autoKeyBlocked(c, "x", 1.0))
    }

    @Test fun keysStaySorted() {
        var c = armed()
        c = setPropAt(c, "x", 1.0, 3.0)
        c = setPropAt(c, "x", 2.0, 1.0)
        val ts = c.kf["x"]!!.map { it.t }
        assertEquals(ts.sorted(), ts)
    }

    @Test fun nonKeyablePropFallsBackToBase() {
        // properti crop hanya keyable untuk media; shape -> tidak keyable
        val c = armed()
        assertFalse(isKeyable(c, "cl"))
    }

    @Test fun toggleKeyPropRemovesLastKeyAndKeepsValue() {
        val c = T.shape("a", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(1.0, 42.0))))
        val r = toggleKeyProp(c, "x", 1.0)
        assertEquals(42.0, r.base.x, 1e-9)
        assertTrue(r.kf["x"].isNullOrEmpty())
    }

    @Test fun shiftKfMovesAllKeys() {
        val m = shiftKf(mapOf("x" to listOf(Kf(1.0, 0.0), Kf(2.0, 1.0))), -0.5)
        assertEquals(listOf(0.5, 1.5), m["x"]!!.map { it.t })
    }

    @Test fun clampKfDeltaKeepsOrderAndBounds() {
        val c = armed()
        assertEquals(0.0, clampKfDelta(c, listOf(0.0), -1.0), 1e-9)
        assertTrue(clampKfDelta(c, listOf(0.0), 5.0) <= 2.0 - KfTol.gap + 1e-9)   // jarak minimal antar-key = satu frame
    }
}
