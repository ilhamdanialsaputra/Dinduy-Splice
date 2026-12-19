package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** Daftar waktu key: hasil cache + pencarian biner harus SAMA dengan implementasi lama (flatten + distinct + sort + filter). */
class KfTimesTest {
    private fun oldTimes(c: Clip) = c.kf.values.flatten().map { r3(it.t) }.distinct().sorted()
    private fun oldVisible(c: Clip) = oldTimes(c).filter { it >= -.0015 && it <= c.dur + .0015 }

    private fun clip(): Clip = T.shape("a", 0.0, 10.0).copy(kf = mapOf(
        "x" to listOf(Kf(0.0, 0.0), Kf(1.0, 1.0), Kf(2.5, 2.0)),
        "y" to listOf(Kf(1.0, 0.0), Kf(2.0, 1.0), Kf(12.0, 3.0)),
    ))

    @Test fun sortedUniqueIncludingOutOfRange() {
        assertEquals(listOf(0.0, 1.0, 2.0, 2.5, 12.0), kfTimes(clip()))
    }

    @Test fun visibleExcludesOutOfRange() {
        assertEquals(listOf(0.0, 1.0, 2.0, 2.5), kfTimesVisible(clip()))
    }

    @Test fun betweenIsInclusiveAndHandlesEmptyWindows() {
        val c = clip()
        assertEquals(listOf(1.0, 2.0, 2.5), kfTimesBetween(c, 1.0, 2.5))
        assertEquals(emptyList<Double>(), kfTimesBetween(c, 2.6, 11.0))
        assertEquals(emptyList<Double>(), kfTimesBetween(c, 5.0, 1.0))
        assertEquals(listOf(12.0), kfTimesBetween(c, 11.0, 99.0))
    }

    @Test fun emptyKfIsEmpty() {
        assertTrue(kfTimes(T.shape("a", 0.0, 3.0)).isEmpty())
        assertTrue(kfTimesVisible(T.shape("a", 0.0, 3.0)).isEmpty())
    }

    @Test fun changedKfMapIsNotServedFromStaleCache() {
        val c = clip()
        assertEquals(5, kfTimes(c).size)
        val c2 = c.copy(kf = c.kf + ("z" to listOf(Kf(5.0, 0.0))))
        assertTrue(5.0 in kfTimes(c2))
        assertEquals(listOf(0.0, 1.0, 2.0, 2.5, 12.0), kfTimes(c))   // yang lama tetap utuh
    }

    @Test fun copyThatKeepsKfSharesResult() {
        val c = clip()
        val a = kfTimes(c); val b = kfTimes(c.copy(start = 3.0))
        assertSame(a, b)
    }

    @Test fun matchesOldImplementationOnRandomData() {
        val r = Random(7)
        repeat(40) {
            val props = (0 until 1 + r.nextInt(6)).associate { "p$it" to List(r.nextInt(400)) { _ -> Kf(r3(r.nextDouble() * 14.0 - 2.0), r.nextDouble()) }.sortedBy { k -> k.t } }
            val c = T.shape("a", 0.0, 10.0).copy(kf = props)
            assertEquals(oldTimes(c), kfTimes(c))
            assertEquals(oldVisible(c), kfTimesVisible(c))
            val lo = r.nextDouble() * 8.0 - 1.0; val hi = lo + r.nextDouble() * 4.0
            assertEquals(oldTimes(c).filter { it >= lo && it <= hi }, kfTimesBetween(c, lo, hi))
        }
    }
}
