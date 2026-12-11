package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class EffectsTest {
    private fun shape() = T.shape("a", 0.0, 4.0)

    @Test fun neutralAndHiddenEffectsAreSkipped() {
        var c = addEfx(shape(), EFX_BC, "l")
        assertNull(effectsAt(c, 0.0))
        c = addEfx(c, EFX_BLUR, "b")
        assertEquals(listOf(EFX_BLUR), effectsAt(c, 0.0)!!.map { it.type })
        assertNull(effectsAt(toggleEfx(c, "b"), 0.0))
    }

    @Test fun orderFollowsList() {
        var c = addEfx(addEfx(shape(), EFX_BLUR, "b"), EFX_BC, "l")
        c = setBase(c, efxKey("l", "br"), .5)
        assertEquals(listOf(EFX_BLUR, EFX_BC), effectsAt(c, 0.0)!!.map { it.type })
        assertEquals(listOf(EFX_BC, EFX_BLUR), effectsAt(moveEfx(c, "b", 1), 0.0)!!.map { it.type })
    }

    @Test fun paramsAreKeyable() {
        val k = efxKey("b", "rad")
        val c = withKf(addEfx(shape(), EFX_BLUR, "b"), k, listOf(0.0 to 0.0, 2.0 to 40.0), Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0)))
        assertTrue(k in keyedProps(c))
        assertEquals(20.0, evalProp(c, k, 1.0), .01)
        assertNull(effectsAt(c, 0.0))
    }

    @Test fun removeDropsKeyframes() {
        val k = efxKey("b", "rad")
        val c = removeEfx(withKf(addEfx(shape(), EFX_BLUR, "b"), k, listOf(0.0 to 1.0)), "b")
        assertTrue(c.efx.isEmpty())
        assertTrue(c.kf.isEmpty())
    }

    @Test fun boxBlurKeepsFlatColorAndSpreadsDot() {
        val flat = IntArray(25) { 0x40302010 }
        boxBlur(flat, 5, 5, 2)
        assertTrue(flat.all { it == 0x40302010 })
        val dot = IntArray(81).also { it[40] = -1 }
        boxBlur(dot, 9, 9, 1)
        assertTrue(dot[39] != 0 && dot[40] != -1)
    }

    @Test fun ordinaryKeysAreNotEffectKeys() {
        assertNull(efxParam(shape(), "ar"))
    }

    @Test fun inheritShiftsGroupKeys() {
        val g = withKf(addEfx(shape(), EFX_BLUR, "b"), efxKey("b", "rad"), listOf(2.0 to 10.0))
        val n = inheritEfx(T.shape("n", 0.0, 4.0), g, 1.0)
        assertEquals(1.0, n.kf[efxKey(n.efx[0].id, "rad")]!![0].t, 1e-9)
    }
}
