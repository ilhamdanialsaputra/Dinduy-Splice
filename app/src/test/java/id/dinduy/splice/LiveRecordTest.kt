package id.dinduy.splice

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** Merekam gerak saat playback: satu key per frame di grid proyek, segmen linear, dan rapikan otomatis tanpa mengubah gerak. */
class LiveRecordTest {
    @Before fun setUp() { KfTol.setFps(30); KfTol.live = true; KfTol.touched.clear() }
    @After fun tearDown() { KfTol.live = false; KfTol.touched.clear() }

    private fun armed(): Clip = T.shape("a", 0.0, 6.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0))))

    /** gestur jari ~143 Hz (7 ms) selama 2 dtk: gerak sinus */
    private fun record(c0: Clip, from: Double = 1.0, secs: Double = 2.0): Clip {
        var c = c0; var t = from
        while (t < from + secs) { c = setPropAt(c, "x", 100.0 * sin((t - from) * 3.0), t); t += 0.007 }
        return c
    }

    @Test fun oneKeyPerFrameOnTheProjectGrid() {
        val c = record(armed())
        val ks = c.kf["x"]!!.filter { it.t >= 1.0 - 1e-9 }
        assertTrue("jumlah key ${ks.size}", ks.size in 58..62)           // 2 dtk x 30 fps
        for (q in ks.zipWithNext()) assertEquals(1.0 / 30, q.second.t - q.first.t, 0.0015)
        for (k in ks) { val f = k.t * 30; assertEquals(Math.round(f).toDouble(), f, 0.03) }
    }

    @Test fun recordedSegmentsAreLinear() {
        val c = record(armed())
        val ks = c.kf["x"]!!.filter { it.t >= 1.0 - 1e-9 }
        for (k in ks.dropLast(1)) assertEquals(LIVE_EASE, k.ease)
        val a = ks[10]; val b = ks[11]; val mid = (a.t + b.t) / 2
        assertEquals((a.v + b.v) / 2, evalProp(c, "x", mid), 1e-6)       // tengah segmen = rata-rata: tanpa ease-in/out
    }

    @Test fun simplifyKeepsMotionWithinTolerance() {
        KfTol.setFps(KEY_GRID_MIN_FPS)   // grid yang dipakai editor; di 30 fps toleransi ini tidak menyisakan ruang untuk memangkas separuh
        val c = record(armed())
        val s = simplifyLive(c)
        val before = c.kf["x"]!!.size; val after = s.kf["x"]!!.size
        assertTrue("key $before -> $after", after < before / 2)
        var worst = 0.0; var t = 1.0
        while (t < 3.0) { worst = maxOf(worst, abs(evalProp(c, "x", t) - evalProp(s, "x", t))); t += 0.004 }
        assertTrue("selisih gerak $worst", worst <= 100.0 * 2 * 0.002 + 1e-6)   // toleransi 0,2% rentang nilai (rentang <= 200)
    }

    @Test fun collinearRunCollapsesToEndpoints() {
        val ks = (0..60).map { Kf(1.0 + it / 30.0, it * 2.0, LIVE_EASE) }
        val c = armed().copy(kf = mapOf("x" to ks))
        val s = simplifyLive(c)
        assertEquals(2, s.kf["x"]!!.size)
    }

    @Test fun handMadeSparseKeysAreNeverTouched() {
        val ks = (0..9).map { Kf(it * 0.5, it * 3.0) }                   // jarang + ease bawaan
        val c = armed().copy(kf = mapOf("x" to ks))
        assertSame(c, simplifyLive(c))
    }

    @Test fun notLiveKeepsDefaultEaseForNewKeys() {
        KfTol.live = false
        val c = setPropAt(armed(), "x", 5.0, 1.0)
        assertEquals(Ease(), c.kf["x"]!!.last().ease)
    }
}
