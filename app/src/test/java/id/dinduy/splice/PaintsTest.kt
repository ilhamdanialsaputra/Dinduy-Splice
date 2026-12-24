package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class PaintsTest {
    private val lin = Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))
    private fun text(): Clip = Clip("t", "text", "t", 0.0, 4.0, tx = TextSpec("Halo", 80.0, 700.0, -1))

    @Test fun legacyClipsHaveNoStyle() {
        assertNull(styleAt(text(), 1.0))
        assertNull(styleAt(T.shape("s", 0.0, 4.0), 1.0))
    }

    @Test fun richShapeKeepsLookAndMovesStrokeKeys() {
        val c = T.shape("s", 0.0, 4.0).copy(
            sh = ShapeSpec("circle", 0xFFFF0000.toInt(), stroke = 0xFF00FF00.toInt(), sw = 5.0),
            kf = mapOf("sw" to listOf(Kf(0.0, 2.0), Kf(2.0, 8.0))),
        )
        val r = richShape(c)
        val x = r.sh!!.ext!!
        assertEquals(1, x.fills.size); assertEquals(1, x.strokes.size)
        assertFalse(r.kf.containsKey("sw"))
        assertTrue(r.kf.containsKey("k:${x.strokes[0].id}:w"))
        assertEquals(8.0, evalProp(r, "k:${x.strokes[0].id}:w", 2.0), 1e-9)   // animasi lebar lama tetap hidup
        assertSame(r, richShape(r))
    }

    @Test fun gradientStopColorsAreKeyable() {
        var c = richShape(T.shape("s", 0.0, 4.0))
        val fid = c.sh!!.ext!!.fills[0].id
        c = setFillKind(c, fid, "linear")
        val f = findFill(c, fid)!!
        assertEquals(2, f.stops.size)
        val s0 = f.stops[0].id
        assertTrue(styleKeys(c).contains("f:$fid:$s0:r"))
        c = c.copy(kf = c.kf + ("f:$fid:$s0:r" to listOf(Kf(0.0, 0.0, lin), Kf(2.0, 1.0, lin))))
        val mid = fillNow(c, findFill(c, fid)!!, 1.0)!!
        val red = (mid.colors[0] shr 16) and 255
        assertTrue(red in 125..130)
    }

    @Test fun switchingKindPrunesOrphanKeys() {
        var c = richShape(T.shape("s", 0.0, 4.0))
        val fid = c.sh!!.ext!!.fills[0].id
        c = c.copy(kf = c.kf + ("f:$fid:r" to listOf(Kf(0.0, 0.0), Kf(1.0, 1.0))))
        c = setFillKind(c, fid, "radial")
        assertFalse(c.kf.containsKey("f:$fid:r"))
    }

    @Test fun removeStopKeepsAtLeastTwo() {
        var c = richShape(T.shape("s", 0.0, 4.0))
        val fid = c.sh!!.ext!!.fills[0].id
        c = setFillKind(c, fid, "linear")
        val first = findFill(c, fid)!!.stops[0].id
        assertEquals(2, findFill(removeStop(c, fid, first), fid)!!.stops.size)
        val (c2, nid) = addStop(c, fid, .5)
        assertNotNull(nid)
        assertEquals(3, findFill(c2, fid)!!.stops.size)
        assertEquals(2, findFill(removeStop(c2, fid, nid!!), fid)!!.stops.size)
    }

    @Test fun styleSetBaseWritesColorChannels() {
        var c = richShape(T.shape("s", 0.0, 4.0))
        val fid = c.sh!!.ext!!.fills[0].id
        c = styleSetBase(c, "f:$fid:r", 1.0)
        c = styleSetBase(c, "f:$fid:g", 0.0)
        c = styleSetBase(c, "f:$fid:b", 0.0)
        val col = findFill(c, fid)!!.color
        assertEquals(255, (col shr 16) and 255); assertEquals(0, (col shr 8) and 255); assertEquals(0, col and 255)
    }

    @Test fun textStyleFrameReflectsExtAndKeys() {
        val c0 = richText(text())
        val c = setTextExt(c0) { it.copy(ls = .1, align = "right") }.let { cc -> cc.copy(kf = cc.kf + ("t:ls" to listOf(Kf(0.0, 0.0, lin), Kf(2.0, .4, lin)))) }
        val s = styleAt(c, 1.0)!!.text!!
        assertEquals(2, s.align)
        assertEquals(.2f, s.ls, 1e-3f)
    }

    @Test fun sigChangesWhenStyleChanges() {
        val a = styleAt(setTextExt(text()) { it.copy(ls = .1) }, 0.0)!!
        val b = styleAt(setTextExt(text()) { it.copy(ls = .2) }, 0.0)!!
        assertNotEquals(a.sig, b.sig)
        assertEquals(a.sig, styleAt(setTextExt(text()) { it.copy(ls = .1) }, 0.0)!!.sig)
    }

    @Test fun textStrokeAndShadowCreateKeys() {
        var c = setTextStroke(text(), StrokeSpec("k1", solidFill(-1, "kf1"), w = 4.0))
        c = setTextShadow(c, ShadowSpec("d1"))
        val keys = styleKeys(c)
        assertTrue(keys.contains("k:k1:w")); assertTrue(keys.contains("d:d1:b"))
        assertNull(styleAt(c.copy(tx = c.tx!!.copy(ext = c.tx!!.ext!!.copy(stroke = null, shadow = null))), 0.0)!!.text!!.stroke)
    }

    @Test fun pruneRemovesKeysOfDeletedPaints() {
        var c = richShape(T.shape("s", 0.0, 4.0))
        val (c1, nid) = addShapeFill(c, 0xFF0000FF.toInt())
        c = c1.copy(kf = c1.kf + ("f:$nid:o" to listOf(Kf(0.0, 1.0), Kf(1.0, 0.0))))
        assertTrue(c.kf.containsKey("f:$nid:o"))
        assertFalse(removeShapeFill(c, nid).kf.containsKey("f:$nid:o"))
    }
}
