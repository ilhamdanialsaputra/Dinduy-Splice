package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class VecPathTest {
    private val lin = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
    private fun pathClip(): Clip = convertToPath(T.shape("s", 0.0, 4.0))

    @Test fun convertMakesEditablePath() {
        val c = pathClip()
        assertEquals("path", c.sh!!.shape)
        assertEquals(4, c.sh!!.ext!!.vp.size)   // circle -> 4 titik
        assertTrue(styleKeys(c).contains(nodeKey(c.sh!!.ext!!.vp[0].id, "x")))
    }

    @Test fun nodesAtInterpolatesKeys() {
        var c = pathClip()
        val n0 = c.sh!!.ext!!.vp[0]
        c = c.copy(kf = c.kf + (nodeKey(n0.id, "x") to listOf(Kf(0.0, 0.0, lin), Kf(2.0, 1.0, lin))))
        val at = vecAt(c, false, 1.0)
        assertEquals(.5, at[0].x, 1e-6)
        assertEquals(n0.y, at[0].y, 1e-9)
    }

    @Test fun insertKeepsShapeAtEveryKeyTime() {
        var c = pathClip()
        for (n in c.sh!!.ext!!.vp) c = c.copy(kf = c.kf + (nodeKey(n.id, "x") to listOf(Kf(0.0, n.x), Kf(2.0, n.x * 2))))
        val before = vecAt(c, false, 2.0)
        val c2 = vecInsert(c, false, 0, .5)
        assertEquals(5, vecNodes(c2, false).size)
        // titik baru punya key di semua waktu, dan key lama dibuang bila pemiliknya hilang
        val newId = vecNodes(c2, false)[1].id
        assertEquals(2, c2.kf[nodeKey(newId, "x")]!!.size)
        // posisi titik asal pada t=2 tidak berubah
        val after = vecAt(c2, false, 2.0)
        assertEquals(before[0].x, after[0].x, 1e-9)
        assertEquals(before[1].x, after[2].x, 1e-9)
    }

    @Test fun deleteRemovesNodeAndItsKeys() {
        var c = pathClip()
        val victim = c.sh!!.ext!!.vp[1]
        c = c.copy(kf = c.kf + (nodeKey(victim.id, "y") to listOf(Kf(0.0, 0.0), Kf(1.0, 1.0))))
        val d = vecDelete(c, false, 1)
        assertEquals(3, vecNodes(d, false).size)
        assertTrue(d.kf.keys.none { it.startsWith("n:${victim.id}:") })
    }

    @Test fun appendAddsStaticNode() {
        val c = vecAppend(pathClip(), false, .2, .3)
        val n = vecNodes(c, false).last()
        assertEquals(.2, n.x, 1e-9); assertEquals(.3, n.y, 1e-9)
    }

    @Test fun smoothAtGivesCollinearHandles() {
        val nodes = listOf(PenNode(0.0, 0.0), PenNode(1.0, 0.0), PenNode(1.0, 1.0))
        val n = vecSmoothAt(nodes, 1, true)
        assertTrue(abs(n.ix * n.oy - n.iy * n.ox) < 1e-9)
        assertTrue(penIsSmooth(n))
    }

    @Test fun textPathIsStaticAndOpen() {
        val c = setTextExt(Clip("t", "text", "t", 0.0, 3.0, tx = TextSpec("x", 40.0, 400.0, -1))) { it.copy(onPath = true, path = defaultTextPath()) }
        assertEquals(2, vecNodes(c, true).size)
        val st = styleAt(c, 0.0)!!.text!!
        assertNotNull(st.path)
        // jalur teks tidak ikut daftar key animasi
        assertTrue(styleKeys(c).none { it.startsWith("n:") })
    }
}
