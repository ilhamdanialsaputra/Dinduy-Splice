package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

/** Klip duplikat (pemetaan waktu identik) berbagi satu PvChain = satu decoder; yang beda pemetaannya tidak. */
class ChainShareTest {
    private fun video(id: String, start: Double, dur: Double, inn: Double = 0.0, speed: Double = 1.0): Clip =
        Clip(id, "media", id, start, dur, m = MediaRef("video", path = "/v.mp4", srcDur = 30.0, w = 1920, h = 1080), inn = inn, speed = speed)

    private fun project(vararg rows: List<Clip>): Project =
        T.project(*rows.mapIndexed { i, r -> T.track("t$i", *r.toTypedArray()) }.toTypedArray())

    @Test fun identicalDuplicatesShareOneChain() {
        val p = project(listOf(video("a", 0.0, 10.0)), listOf(video("b", 0.0, 10.0)), listOf(video("c", 0.0, 10.0)), listOf(video("d", 0.0, 10.0)))
        val ch = buildChains(p)
        assertEquals(4, ch.size)
        assertSame(ch["a"], ch["b"]); assertSame(ch["a"], ch["c"]); assertSame(ch["a"], ch["d"])
    }

    @Test fun differentMappingsStaySeparate() {
        val p = project(listOf(video("a", 0.0, 10.0)), listOf(video("b", 1.0, 10.0)), listOf(video("c", 0.0, 10.0, inn = 2.0)), listOf(video("d", 0.0, 10.0, speed = 2.0)))
        val ch = buildChains(p)
        val distinct = ch.values.toSet().size
        assertEquals(4, distinct)
    }
}
