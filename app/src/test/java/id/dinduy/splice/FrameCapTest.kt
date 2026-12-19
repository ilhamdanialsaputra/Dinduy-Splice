package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** Batas frame preview: layar lebih cepat dari fps proyek menggambar tepat sekali per frame proyek, tanpa melompati / mengulang frame. */
class FrameCapTest {
    /** Simulasi: vsync pada refreshHz dengan jitter, proyek pada fps; mengembalikan indeks frame yang digambar. */
    private fun simulate(refreshHz: Double, fps: Int, seconds: Double, phase: Double, jitterMs: Double, seed: Long = 1): List<Long> {
        val r = Random(seed); val out = ArrayList<Long>(); var last = Long.MIN_VALUE
        var k = 0
        while (true) {
            val t = phase + k / refreshHz + (r.nextDouble() - .5) * 2 * jitterMs / 1000.0
            if (t > seconds) break
            val idx = frameCapIdx(t * fps, last)
            if (idx != null) { out.add(idx); last = idx }
            k++
        }
        return out
    }

    private fun assertNoGaps(idx: List<Long>) { for (i in 1 until idx.size) assertEquals("loncat di $i", idx[i - 1] + 1, idx[i]) }

    @Test fun refresh120Fps60DrawsHalfOfVsyncs() {
        for (ph in listOf(0.0, .001, .004, .0083, .0125, .0166)) {
            val d = simulate(120.0, 60, 4.0, ph, 0.0)
            assertNoGaps(d); assertEquals(240.0, d.size.toDouble(), 2.0)
        }
    }

    @Test fun refresh120Fps30DrawsQuarter() {
        val d = simulate(120.0, 30, 4.0, .002, 0.0)
        assertNoGaps(d); assertEquals(120.0, d.size.toDouble(), 2.0)
    }

    @Test fun refresh90Fps60DoesNotSkipFrames() {
        val d = simulate(90.0, 60, 4.0, .003, 0.0)
        assertNoGaps(d); assertEquals(240.0, d.size.toDouble(), 3.0)
    }

    @Test fun jitterNeverSkipsOrRepeatsAFrame() {
        for (seed in 1L..20L) {
            val d = simulate(120.0, 60, 10.0, seed * .0007, 1.2, seed)
            assertNoGaps(d); assertEquals(600.0, d.size.toDouble(), 4.0)
        }
    }

    @Test fun drawnFrameStaysCloseToClock() {
        var last = Long.MIN_VALUE
        for (k in 0..1200) {
            val x = (k / 120.0) * 60
            val i = frameCapIdx(x, last) ?: continue
            assertTrue("frame $i terlalu jauh dari jam $x", i - x <= CAP_EARLY + 1e-9 && x - i < 1.0 + 1e-9)
            last = i
        }
    }

    @Test fun firstDrawAndSeeksJumpDirectly() {
        assertEquals(10L, frameCapIdx(10.2, Long.MIN_VALUE))
        assertEquals(11L, frameCapIdx(10.7, Long.MIN_VALUE))
        assertEquals(5L, frameCapIdx(5.1, 50L))        // loop / seek mundur
        assertEquals(300L, frameCapIdx(300.0, 20L))    // seek maju jauh
        assertNull(frameCapIdx(20.3, 20L))             // belum jatuh tempo
        assertEquals(21L, frameCapIdx(20.7, 20L))
    }
}
