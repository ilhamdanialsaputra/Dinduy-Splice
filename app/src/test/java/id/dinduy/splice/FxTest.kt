package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class FxTest {
    private fun img(id: String = "m") = T.media(id, 0.0, 4.0)
    private fun withMask(c: Clip, kind: String = "rect") = c.fxMap { it.copy(mk = it.mk.copy(kind = kind)) }

    @Test fun defaultFxCollapsesToNull() {
        val c = withMask(img())
        assertNotNull(c.fx)
        assertNull(c.fxMap { it.copy(mk = MaskSpec()) }.fx)
    }

    @Test fun fxKeysFollowActiveEffects() {
        assertTrue(fxKeys(img()).isEmpty())
        assertTrue("mh" in fxKeys(withMask(img(), "rect")))
        assertFalse("mh" in fxKeys(withMask(img(), "pen")))
        val luma = img().fxMap { it.copy(ky = it.ky.copy(mode = "luma")) }
        assertEquals(listOf("ll", "lh", "lf"), fxKeys(luma))
        val edit = img().fxMap { it.copy(ky = it.ky.copy(mode = "color", act = "edit")) }
        assertTrue("ea" in fxKeys(edit) && "kt" in fxKeys(edit))
    }

    @Test fun baseRoundTripAndCollapse() {
        val c = fxSetBase(withMask(img()), "mx", .25)
        assertEquals(.25, fxBase(c, "mx"), 1e-9)
        val back = fxSetBase(fxSetBase(c, "mx", 0.0), "mx", 0.0).fxMap { it.copy(mk = it.mk.copy(kind = "none")) }
        assertNull(back.fx)
    }

    @Test fun unknownKeyIsNoOp() {
        val c = img()
        assertEquals(c, fxSetBase(c, "zzz", 1.0))
        assertEquals(0.0, fxBase(c, "zzz"), 1e-9)
    }

    @Test fun warpKeyIndexing() {
        assertEquals(6, warpIdx("w3x")); assertEquals(7, warpIdx("w3y")); assertEquals(25, warpIdx("w12y"))
        assertEquals(-1, warpIdx("x")); assertEquals(-1, warpIdx("wx")); assertEquals(-1, warpIdx("wax"))
        assertTrue(isWarpKey("w0x")); assertFalse(isWarpKey("mx"))
        assertEquals("w0x", WKEYS[0]); assertEquals("w0y", WKEYS[1])
    }

    @Test fun warpBaseStoredPerPoint() {
        val c = fxSetBase(img(), "w0x", .1)
        assertEquals(32, c.fx!!.wp.p.size)
        assertEquals(.1, fxBase(c, "w0x"), 1e-9)
        assertEquals(0.0, fxBase(c, "w0y"), 1e-9)
    }

    @Test fun maskActiveNeedsThreePenNodes() {
        val two = img().fxMap { it.copy(mk = it.mk.copy(kind = "pen", pen = listOf(PenNode(0.0, 0.0), PenNode(.1, .1)))) }
        val three = img().fxMap { it.copy(mk = it.mk.copy(kind = "pen", pen = listOf(PenNode(0.0, 0.0), PenNode(.1, .1), PenNode(.1, 0.0)))) }
        assertFalse(maskActive(two)); assertTrue(maskActive(three)); assertFalse(maskActive(img()))
    }

    @Test fun needsGlFxDetectsGlOnlyEffects() {
        assertFalse(needsGlFx(img()))
        assertTrue(needsGlFx(withMask(img())))
        assertFalse(needsGlFx(T.shape("s", 0.0, 1.0).copy(fx = FxSpec(mk = MaskSpec(kind = "rect")))))
        assertTrue(needsGlFx(img().fxMap { it.copy(ky = it.ky.copy(mode = "chroma")) }))
        assertFalse(needsGlFx(img().fxMap { it.copy(ky = it.ky.copy(mode = "off", act = "keep")) }))
    }

    @Test fun warpActiveNeedsOffsetOrKeys() {
        val zero = img().copy(fx = FxSpec(wp = WarpSpec(4, List(32) { 0.0 })))
        assertFalse(warpActive(zero))
        val moved = fxSetBase(zero, "w0x", .2)
        assertTrue(warpActive(moved))
        assertTrue(warpActive(zero.copy(kf = mapOf("w0x" to listOf(Kf(0.0, 0.0), Kf(1.0, .1))))))
    }

    @Test fun projectDetectsGlOnlyFxAndIgnoresHidden() {
        val m = withMask(img())
        assertTrue(T.project(T.track("t", m)).usesGlOnlyFx())
        assertFalse(T.project(T.track("t", m.copy(hidden = true))).usesGlOnlyFx())
        assertFalse(T.project(T.track("t", img())).usesGlOnlyFx())
    }

    @Test fun fxAtSkipsNeutralAndBuildsFrames() {
        assertNull(fxAt(img(), 0.0))
        val neutralWarp = img().copy(fx = FxSpec(wp = WarpSpec(4, List(32) { 0.0 })))
        assertNull(fxAt(neutralWarp, 0.0))
        assertEquals(1, fxAt(withMask(img()), 0.0)!!.mt)
        val w = fxSetBase(img(), "w0x", .1)
        val f = fxAt(w, 0.0)!!
        assertEquals(32, f.warp!!.size); assertEquals(4, f.wc)
    }

    @Test fun penSplitKeepsShape() {
        val sq = listOf(PenNode(-.25, -.25), PenNode(.25, -.25), PenNode(.25, .25), PenNode(-.25, .25))
        val out = penSplit(sq, 0, .5)
        assertEquals(5, out.size)
        assertEquals(0.0, out[1].x, 1e-9); assertEquals(-.25, out[1].y, 1e-9)
        assertEquals(sq[2], out[3])
    }

    @Test fun penSmoothAndSharp() {
        val sq = listOf(PenNode(-.25, -.25), PenNode(.25, -.25), PenNode(.25, .25), PenNode(-.25, .25))
        val s = penSmoothAt(sq, 1)
        assertTrue(penIsSmooth(s)); assertFalse(penIsSmooth(penSharpAt(listOf(s), 0)))
    }

    @Test fun polylineSize() {
        val sq = listOf(PenNode(-.25, -.25), PenNode(.25, -.25), PenNode(.25, .25))
        assertEquals(3 * 14 * 2, penPolyline(sq).size)
        assertEquals(0, penPolyline(listOf(PenNode(0.0, 0.0))).size)
    }

    @Test fun sdfInsideNegativeOutsidePositive() {
        val sq = listOf(PenNode(-.25, -.25), PenNode(.25, -.25), PenNode(.25, .25), PenNode(-.25, .25))
        val sdf = buildPenSdf(sq, 16, 16)
        assertTrue(sdf[8 * 16 + 8] < 0f)
        assertTrue(sdf[0] > 0f)
    }

    @Test fun warpPresetSizeAndBounds() {
        for (k in listOf("bulge", "pinch", "wave", "lean", "twist")) {
            val a = warpPreset(k, 4)
            assertEquals(32, a.size)
            assertTrue(a.all { it >= -.9 && it <= .9 })
        }
    }

    @Test fun warpResampleIdentityAndMismatch() {
        val old = List(32) { it / 100.0 }
        val same = warpResample(old, 4, 4)
        for (i in old.indices) assertEquals(old[i], same[i], 1e-9)
        assertEquals(List(50) { 0.0 }, warpResample(listOf(1.0), 5, 5))
        assertEquals(5 * 5 * 2, warpResample(old, 4, 5).size)
    }

    @Test fun warpMeshGridSize() {
        assertEquals(37, warpGridN(4, 12))
        val off = FloatArray(32)
        val out = FloatArray(warpGridN(4, 2) * warpGridN(4, 2) * 4)
        buildWarpMesh(off, 4, 2, out)
        assertEquals(0f, out[0], 1e-6f); assertEquals(1f, out[out.size - 4], 1e-6f)
    }
}
