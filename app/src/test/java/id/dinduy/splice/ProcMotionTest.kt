package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class ProcMotionTest {
    private fun with(type: String) = addEfx(T.shape("a", 0.0, 4.0), type, "w")
    private fun pose(c: Clip, t: Double) = procPose(c, t, 1000.0, 1000.0, 30)!!

    @Test fun swingGoesFromAngle1ToAngle2() {
        val c = with(EFX_PSWING)
        assertEquals(-20.0, pose(c, 0.0).rot, 1e-9)
        assertEquals(20.0, pose(c, 1.0 / 3).rot, 1e-9)   // setengah siklus pada 1,5 Hz
    }

    @Test fun oscillateFollowsAngleAndFrequency() {
        val c = with(EFX_OSC)
        assertEquals(60.0, pose(c, .125).dx, 1e-9)
        assertEquals(0.0, pose(c, .125).dy, 1e-9)
    }

    @Test fun blinkTurnsOffEveryOtherHalfCycle() {
        val c = with(EFX_BLINK)
        assertEquals(1.0, pose(c, 0.0).alpha, 0.0)
        assertEquals(0.0, pose(c, .07).alpha, 0.0)
    }

    @Test fun randomDisplacementIsStablePerFrameAndBounded() {
        val c = with(EFX_RSHAKE)
        assertEquals(pose(c, 1.0).dx, pose(c, 1.01).dx, 0.0)
        assertNotEquals(pose(c, 1.0).dx, pose(c, 1.04).dx, 1e-6)
        for (i in 0..60) assertTrue(kotlin.math.abs(pose(c, i / 30.0).dx) <= 40.0)
    }

    @Test fun childInheritsProceduralMotionOfNullParent() {
        val parent = addEfx(T.shape("n", 0.0, 4.0).copy(sh = ShapeSpec(NULL_SHAPE, 0)), EFX_OSC, "w")
        val child = T.shape("c", 0.0, 4.0, x = 10.0).copy(par = ParentLink("n", 0.0, 0.0, 1.0, 0.0))
        val layers = renderFrame(T.project(T.track("t1", child), T.track("t2", parent)), .125)
        assertEquals(70.0, layers.first { it.c.id == "c" }.x, 1e-9)
        assertEquals(0.0, layers.first { it.c.id == "n" }.o, 0.0)
    }

    @Test fun elasticOvershootsAndSettles() {
        val e = Ease("elastic")
        assertEquals(0.0, evalEase(e, 0.0), 0.0)
        assertEquals(1.0, evalEase(e, 1.0), 0.0)
        assertTrue((1..99).maxOf { evalEase(e, it / 100.0) } > 1.2)
    }
}
