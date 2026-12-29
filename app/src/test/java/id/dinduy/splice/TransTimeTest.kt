package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Selama transisi kedua klip harus tetap berjalan, dengan atau tanpa sisa footage. */
class TransTimeTest {
    private fun video(id: String, start: Double, dur: Double, inn: Double = 0.0, src: Double = 30.0, trans: Trans? = null): Clip =
        Clip(id, "media", id, start, dur, inn = inn, trans = trans, m = MediaRef("video", path = "/$id.mp4", srcDur = src, w = 1920, h = 1080))

    @Test fun withoutTransitionTimeIsClampedAsBefore() {
        val c = video("a", 0.0, 5.0)
        assertEquals(0.0, transLocal(c, -1.0, TransPad()), 1e-9)
        assertEquals(5.0, transLocal(c, 9.0, TransPad()), 1e-9)
    }

    @Test fun spareFootagePlaysAtNormalSpeed() {
        val c = video("a", 0.0, 5.0, inn = 2.0)
        for (x in listOf(-.5, -.2, 0.0, .3, 2.5, 4.8, 5.0, 5.5)) assertEquals(x, transLocal(c, x, TransPad(.5, .5)), 1e-9)
    }

    @Test fun withoutSpareFootageNothingEverFreezes() {
        val c = video("a", 0.0, 5.0, src = 5.0)
        var prev = transLocal(c, -.5, TransPad(.5, .5))
        assertEquals(0.0, prev, 1e-9)
        for (i in 1..300) {
            val v = transLocal(c, -.5 + i * .02, TransPad(.5, .5))
            assertTrue("diam di langkah $i", v > prev)
            prev = v
        }
        assertEquals(5.0, prev, 1e-6)
    }

    @Test fun bothSidesMoveInRenderAndPreviewAgrees() {
        val a = video("a", 0.0, 4.0, src = 4.0)
        val b = video("b", 4.0, 4.0, src = 4.0, trans = Trans("slide", 1.0))
        val p = T.project(T.track("t", a, b))
        fun src(id: String, t: Double) = renderFrame(p, t).first { it.c.id == id }.srcT
        assertTrue(src("a", 4.3) > src("a", 4.1))
        assertTrue(src("b", 3.9) > src("b", 3.7))
        val chains = buildChains(p)
        for (t in listOf(3.6, 3.9, 4.0, 4.2, 4.4)) {
            assertEquals(src("a", t), chains.getValue("a").srcAt(t), 1e-9)
            assertEquals(src("b", t), chains.getValue("b").srcAt(t), 1e-9)
        }
    }

    private fun pair(innB: Double = 0.0, src: Double = 4.0) = T.project(T.track("t",
        video("a", 0.0, 4.0, src = src),
        video("b", 4.0, 4.0, inn = innB, src = if (src > 4.0) src else 4.0 + innB, trans = Trans("slide", 1.0))))

    @Test fun animationTimeKeepsMovingWithoutLeavingTheClip() {
        val c = video("a", 0.0, 4.0, inn = 2.0)
        val pad = TransPad(.5, .5)
        assertEquals(0.0, transLocal(c, -.5, pad, footage = false), 1e-9)
        assertTrue(transLocal(c, -.2, pad, footage = false) > 0.0)
        assertEquals(4.0, transLocal(c, 4.5, pad, footage = false), 1e-9)
    }

    @Test fun audioCrossesAtEqualPowerWhenThereIsSpareFootage() {
        val x = audioCrosses(pair(innB = 2.0, src = 30.0))
        val half = kotlin.math.sqrt(.5)
        assertEquals(half, crossGain(x.getValue("a"), 4.0), 1e-9)
        assertEquals(half, crossGain(x.getValue("b"), 4.0), 1e-9)
    }

    @Test fun audioFadesInsideTheClipWithoutSpareFootage() {
        val x = audioCrosses(pair())
        assertEquals(1.0, crossGain(x.getValue("a"), 3.5), 1e-9)
        assertEquals(0.0, crossGain(x.getValue("a"), 4.0), 1e-9)
        assertEquals(0.0, crossGain(x.getValue("b"), 4.0), 1e-9)
        assertEquals(1.0, crossGain(x.getValue("b"), 4.5), 1e-9)
    }

    @Test fun overlapTrimsMissingFootageAndClosesTheGap() {
        val p = pair()
        assertEquals(1.0, transShort(p, "b", emptyList()), 1e-9)
        val q = p.overlapTransition("b", emptyList())!!
        val a = q.tracks[0].clips[0]; val b = q.tracks[0].clips[1]
        assertEquals(3.5, a.dur, 1e-9)
        assertEquals(3.5, b.start, 1e-9)
        assertEquals(.5, b.inn, 1e-9)
        assertEquals(7.0, q.dur(), 1e-9)
        assertEquals(0.0, transShort(q, "b", emptyList()), 1e-9)
    }
}
