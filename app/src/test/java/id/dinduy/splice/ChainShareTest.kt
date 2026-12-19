package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Klip kembar (duplikat / salin-tempel) berbagi SATU decoder; klip yang pemetaan waktunya berbeda tidak boleh ikut berbagi. */
class ChainShareTest {
    private fun vid(id: String, path: String = "/a.mp4", start: Double = 0.0, dur: Double = 4.0, inn: Double = 0.0, speed: Double = 1.0, tm: TimeSpec? = null): Clip =
        T.media(id, start, dur, "video").let { it.copy(inn = inn, speed = speed, tm = tm, m = it.m!!.copy(path = path, w = 1920, h = 1080)) }

    private fun chains(vararg c: Clip): Map<String, PvChain> =
        buildChains(T.project(*c.mapIndexed { i, k -> T.track("t$i", k) }.toTypedArray()))

    private fun canons(m: Map<String, PvChain>) = m.values.map { it.canon }.toSet()

    @Test fun fourDuplicatesShareOneDecoder() {
        val m = chains(vid("a"), vid("b"), vid("c"), vid("d"))
        assertEquals(4, m.size)
        assertEquals(1, canons(m).size)
        assertTrue(canons(m).single() in setOf("a", "b", "c", "d"))
    }

    @Test fun differentTrimDoesNotShare() {
        val m = chains(vid("a"), vid("b", inn = 1.0))
        assertEquals(2, canons(m).size)
    }

    @Test fun differentTimelineStartDoesNotShare() {
        val m = chains(vid("a"), vid("b", start = 2.0))
        assertEquals(2, canons(m).size)
    }

    @Test fun differentSpeedDoesNotShare() {
        val m = chains(vid("a"), vid("b", speed = 2.0))
        assertEquals(2, canons(m).size)
    }

    @Test fun differentFileDoesNotShare() {
        val m = chains(vid("a"), vid("b", path = "/b.mp4"))
        assertEquals(2, canons(m).size)
    }

    @Test fun reverseDoesNotShareWithForward() {
        val m = chains(vid("a"), vid("b", tm = TimeSpec(rev = true)))
        assertEquals(2, canons(m).size)
    }

    @Test fun sharedChainsAgreeOnSourceTimeEverywhere() {
        val m = chains(vid("a", inn = 0.5, speed = 1.5), vid("b", inn = 0.5, speed = 1.5))
        val x = m["a"]!!; val y = m["b"]!!
        assertEquals(x.canon, y.canon)
        var t = 0.0
        while (t <= 4.0) { assertEquals(x.srcAt(t), y.srcAt(t), 0.0); assertEquals(x.backAt(t), y.backAt(t)); t += .125 }
    }

    @Test fun mixOfDuplicatesAndOthers() {
        val m = chains(vid("a"), vid("b", inn = 2.0), vid("c"), vid("d", inn = 2.0), vid("e", path = "/z.mp4"))
        assertEquals(3, canons(m).size)
        assertEquals(m["a"]!!.canon, m["c"]!!.canon)
        assertEquals(m["b"]!!.canon, m["d"]!!.canon)
        assertNotEquals(m["a"]!!.canon, m["b"]!!.canon)
    }
}
