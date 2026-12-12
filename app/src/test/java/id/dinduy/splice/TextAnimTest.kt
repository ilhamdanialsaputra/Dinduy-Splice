package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class TextAnimTest {
    private val lin = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
    private fun a(style: String, o: TextAnim.() -> TextAnim = { this }) = TextAnim(style = style, dur = 1.0, stagger = .5, ease = lin).o()

    @Test fun ranksForwardReverseMiddle() {
        assertArrayEquals(intArrayOf(0, 1, 2, 3), orderRanks("fwd", 4))
        assertArrayEquals(intArrayOf(3, 2, 1, 0), orderRanks("rev", 4))
        val mid = orderRanks("mid", 5)
        assertEquals(0, mid[2])               // tengah muncul pertama
        assertEquals(5, mid.toSet().size)
        assertEquals(5, orderRanks("rand", 5).toSet().size)
    }

    @Test fun fadeFollowsStagger() {
        val an = a("fade")
        assertEquals(0f, unitAnim(an, 0, 3, 0.0, 10.0, 50f).alpha, 1e-4f)
        assertEquals(.5f, unitAnim(an, 0, 3, .5, 10.0, 50f).alpha, 1e-3f)
        assertEquals(0f, unitAnim(an, 2, 3, .5, 10.0, 50f).alpha, 1e-4f)   // unit ke-3 baru mulai di t = 1.0
        assertEquals(1f, unitAnim(an, 0, 3, 5.0, 10.0, 50f).alpha, 1e-4f)
    }

    @Test fun typewriterIsAStep() {
        val an = a("type") { copy(dur = .01, stagger = .1) }
        assertFalse(unitAnim(an, 3, 5, .25, 10.0, 40f).show)
        assertTrue(unitAnim(an, 3, 5, .31, 10.0, 40f).show)
    }

    @Test fun slideStartsOffsetAndEndsAtRest() {
        val an = a("slide") { copy(dir = "up", dist = 1.0) }
        val s = unitAnim(an, 0, 1, 0.0, 10.0, 40f)
        assertEquals(40f, s.dy, 1e-3f); assertEquals(0f, s.dx, 1e-3f)
        val e = unitAnim(an, 0, 1, 2.0, 10.0, 40f)
        assertEquals(0f, e.dy, 1e-3f); assertTrue(e.identity)
    }

    @Test fun popScalesFromZero() {
        val an = a("pop")
        assertEquals(0f, unitAnim(an, 0, 1, 0.0, 10.0, 40f).scale, 1e-4f)
        assertEquals(1f, unitAnim(an, 0, 1, 3.0, 10.0, 40f).scale, 1e-3f)
    }

    @Test fun outAnimationFinishesAtClipEnd() {
        val an = a("fade") { copy(out = true) }
        // 2 unit: span = 1*0.5 + 1.0 = 1.5 -> unit terakhir selesai tepat di ujung klip
        assertEquals(0f, unitAnim(an, 1, 2, 10.0, 10.0, 40f).alpha, 1e-3f)
        assertEquals(1f, unitAnim(an, 1, 2, 5.0, 10.0, 40f).alpha, 1e-3f)
    }
}
