package id.dinduy.splice

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** "Tidy keys": key lama yang rapat berkurva bawaan menjadi sedikit key linear dengan gerak yang hampir sama. */
class TidyKeysTest {
    @Before fun fps() { KfTol.setFps(60) }
    @After fun back() { KfTol.setFps(30) }

    private fun clipWith(vararg props: Pair<String, List<Kf>>): Clip = T.shape("a", 0.0, 8.0).copy(kf = props.toMap())

    @Test fun denseDefaultEaseKeysBecomeFewLinearKeys() {
        val ks = (0..150).map { Kf(1.0 + it * .02, 100.0 * sin(it * .08), Ease()) }      // 50 Hz, kurva bawaan
        val c = clipWith("x" to ks)
        val t = tidyClipKeys(c)
        val after = t.kf["x"]!!
        assertTrue("key ${ks.size} -> ${after.size}", after.size < ks.size / 2)
        assertEquals(ks.first().t, after.first().t, 1e-9); assertEquals(ks.last().t, after.last().t, 1e-9)
        for (k in after.dropLast(1)) assertEquals(LIVE_EASE, k.ease)
        var worst = 0.0; var q = 1.0
        while (q < 4.0) { worst = maxOf(worst, abs(evalProp(c, "x", q) - evalProp(t, "x", q))); q += .003 }
        assertTrue("selisih gerak $worst", worst < 200.0 * .02)       // < 2% rentang nilai
    }

    @Test fun sparseKeysAreUntouched() {
        val c = clipWith("x" to (0..9).map { Kf(it * 0.6, it * 5.0) })
        assertSame(c, tidyClipKeys(c))
    }

    @Test fun mixedKeepsSparsePartAndTidiesDensePart() {
        val sparse = (0..3).map { Kf(it * 1.0, it * 10.0) }
        val dense = (0..60).map { Kf(10.0 + it * .02, 50.0 + 20.0 * sin(it * .1)) }
        val c = clipWith("x" to (sparse + dense))
        val t = tidyClipKeys(c).kf["x"]!!
        assertEquals(sparse, t.take(4))
        assertTrue(t.size < sparse.size + dense.size / 2)
    }

    @Test fun denseKeyCountReportsLargestProperty() {
        val c = clipWith("x" to (0..30).map { Kf(it * .1, 0.0) }, "y" to (0..3).map { Kf(it * 1.0, 0.0) })
        assertEquals(31, denseKeyCount(c))
        assertEquals(0, denseKeyCount(T.shape("b", 0.0, 1.0)))
    }
}
