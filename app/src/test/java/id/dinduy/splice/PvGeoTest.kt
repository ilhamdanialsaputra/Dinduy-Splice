package id.dinduy.splice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Geometri pegangan preview: tinggi total monoton terhadap pv, dan inv() membalik disp() (jari menempel 1:1 dengan pegangan). */
class PvGeoTest {
    private fun geo() = PvGeo().apply { ctrl = 150f; crumb = 0f; dock = 260f; tl0 = 620f; tlC = 366f; extra = 360f; mini = 240f }

    @Test fun totalIsMonotone() {
        val g = geo(); var prev = g.total(-1f); var pv = -1f
        while (pv <= 1f) { val t = g.total(pv); assertTrue("pv=$pv", t <= prev + .01f); prev = t; pv += .01f }
    }

    @Test fun stopsHaveExpectedHeights() {
        val g = geo()
        assertEquals(g.ctrl + g.dock + g.tl0, g.total(0f), .01f)
        assertEquals(g.mini, g.total(1f), .01f)
        assertEquals(g.total(0f) + g.extra, g.total(-1f), .01f)
    }

    @Test fun invRoundTrips() {
        val g = geo()
        for (v in listOf(-1f, -.5f, -.1f, 0f, .1f, .3f, .5f, .7f, .9f, 1f)) assertEquals(v, g.inv(g.disp(v)), 1e-3f)
        assertTrue(g.inv(g.disp(1f) * 1.2f) > 1f)
    }
}
