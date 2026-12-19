package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** evalProp memakai pencarian biner; hasilnya harus sama dengan pemindaian linear lama untuk sembarang jumlah / susunan key. */
class EvalPropSearchTest {
    private fun ref(a: List<Kf>, tl: Double): Double {
        if (tl <= a[0].t) return a[0].v
        val last = a.last(); if (tl >= last.t) return last.v
        var i = 0; while (i < a.size - 2 && tl >= a[i + 1].t) i++
        val p = a[i]; val q = a[i + 1]; val u = (tl - p.t) / (q.t - p.t)
        return p.v + (q.v - p.v) * evalEase(p.ease, u)
    }

    @Test fun matchesLinearScan() {
        val r = Random(3)
        for (n in listOf(1, 2, 3, 4, 7, 50, 400)) {
            var t = 0.0
            val ks = List(n) { t += .02 + r.nextDouble() * .3; Kf(t, r.nextDouble() * 200 - 100, if (r.nextBoolean()) Ease() else LIVE_EASE) }
            val c = T.shape("a", 0.0, t + 1).copy(kf = mapOf("x" to ks))
            var q = -.2
            while (q < t + .5) { assertEquals("n=$n t=$q", ref(ks, q), evalProp(c, "x", q), 0.0); q += .0137 }
            for (k in ks) assertEquals(ref(ks, k.t), evalProp(c, "x", k.t), 0.0)   // tepat di key
        }
    }

    @Test fun keyGridNeverCoarserThanSixty() {
        KfTol.setFps(maxOf(24, KEY_GRID_MIN_FPS))
        assertEquals(60, KfTol.fps)
        assertEquals(1.0 / 60, KfTol.gap, 1e-12)
        KfTol.setFps(30)   // kembalikan untuk tes lain
    }
}
