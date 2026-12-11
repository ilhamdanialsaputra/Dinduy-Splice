package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Skala X/Y terpisah + skew: model data, keyframe, anchor, komposisi group, dan bake saat ungroup. */
class StretchTest {
    private fun two(): Project = T.project(
        T.track("t1", T.shape("A", 1.0, 2.0, x = 100.0)),
        T.track("t2", T.shape("B", 2.0, 3.0, x = -100.0)),
    )

    private fun assertLin(exp: DoubleArray, act: DoubleArray, eps: Double = 1e-6) { for (i in 0..3) assertEquals("elemen $i", exp[i], act[i], eps) }

    @Test fun oldClipsAreProportionalByDefault() {
        val c = T.shape("a", 0.0, 1.0)
        val p = propsAt(c, 0.0)
        assertEquals(1.0, p.ar, 1e-12); assertEquals(0.0, p.skx, 1e-12); assertEquals(0.0, p.sky, 1e-12)
        assertTrue(p.isUniform())
    }

    @Test fun newPropsAreKeyable() {
        val c = T.shape("a", 0.0, 4.0)
        for (k in listOf("ar", "skx", "sky")) { assertTrue(k, isKeyable(c, k)); assertTrue(k in keyedProps(c)) }
        assertFalse(isKeyable(T.media("m", 0.0, 4.0, "audio").copy(m = MediaRef("audio", srcDur = 9.0)), "ar"))
    }

    @Test fun baseRoundTrip() {
        var c = T.shape("a", 0.0, 4.0)
        c = setBase(setBase(setBase(c, "ar", 2.5), "skx", 12.0), "sky", -7.0)
        assertEquals(2.5, baseOf(c, "ar"), 1e-12); assertEquals(12.0, baseOf(c, "skx"), 1e-12); assertEquals(-7.0, baseOf(c, "sky"), 1e-12)
    }

    @Test fun ratioKeyframesInterpolate() {
        val c = T.shape("a", 0.0, 4.0).copy(kf = mapOf("ar" to listOf(Kf(0.0, 1.0, Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))), Kf(2.0, 3.0))))
        assertEquals(2.0, evalProp(c, "ar", 1.0), 1e-6)
        assertEquals(3.0, evalProp(c, "ar", 3.0), 1e-9)
    }

    @Test fun armedEditOfRatioMakesKeyAtPlayhead() {
        val c = T.shape("a", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 100.0))))
        val r = setPropAt(c, "ar", 2.0, 1.0)
        assertEquals(2.0, r.kf["ar"]!!.first { abs(it.t - 1.0) < .01 }.v, 1e-9)
        assertEquals(1.0, r.base.ar, 1e-12)
    }

    @Test fun widthEqualsSHeightEqualsSTimesRatio() {
        val c = T.shape("a", 0.0, 1.0).copy(base = Base(s = 2.0, ar = 0.5))
        val m = linOf(propsAt(c, 0.0))
        assertEquals(2.0, linApply(m, 1.0, 0.0).first, 1e-9)   // lebar
        assertEquals(1.0, linApply(m, 0.0, 1.0).second, 1e-9)  // tinggi = s * ar
    }

    @Test fun anchorFoldUsesStretchedAxes() {
        val c = T.shape("a", 0.0, 1.0).copy(ax = 10.0, ay = 10.0, base = Base(s = 2.0, ar = 2.0))
        val f = anchorFold(c, propsAt(c, 0.0))
        assertEquals(-20.0, f.x, 1e-9)    // sx = 2
        assertEquals(-40.0, f.y, 1e-9)    // sy = s * ar = 4
        assertEquals(2.0, f.ar, 1e-12)
    }

    @Test fun setAnchorKeepsPictureStill() {
        val c = T.shape("a", 0.0, 1.0).copy(base = Base(x = 5.0, s = 2.0, ar = 0.5))
        val d = setAnchor(c, 0.0, 10.0, 0.0)
        // sy = 1, jadi pusat bergeser 10 ke bawah supaya gambar tetap
        assertEquals(5.0, d.base.x, 1e-9); assertEquals(10.0, d.base.y, 1e-9)
        // lipatan anchor mengembalikan posisi pusat semula
        assertEquals(0.0, anchorFold(d, propsAt(d, 0.0)).y, 1e-9)
    }

    @Test fun composeUniformKeepsLegacyMath() {
        val g = Clip("g", GROUP, "G", 0.0, 4.0, base = Base(x = 10.0, s = 2.0, r = 30.0))
        val q = composeGroupP(g, propsAt(g, 0.0), Props(5.0, 0.0, 1.5, 10.0, 0.7))
        assertEquals(3.0, q.s, 1e-9); assertEquals(40.0, q.r, 1e-9); assertEquals(0.7, q.o, 1e-12); assertTrue(q.isUniform())
    }

    @Test fun composeStretchedGroupMatchesMatrixProduct() {
        val g = Clip("g", GROUP, "G", 0.0, 4.0, ax = 3.0, ay = -4.0, base = Base(x = 15.0, y = 2.0, s = 1.2, r = 30.0, ar = 2.0, skx = 10.0))
        val gp = propsAt(g, 0.0); val child = Props(100.0, 20.0, 1.0, 45.0, 1.0)
        val q = composeGroupP(g, gp, child)
        assertLin(linMul(linOf(gp), linOf(child)), linOf(q))
        val pos = groupPoint(g, gp, child.x, child.y)
        assertEquals(pos.first, q.x, 1e-9); assertEquals(pos.second, q.y, 1e-9)
    }

    @Test fun groupPointOfPivotIsPivotPlusOffset() {
        val g = Clip("g", GROUP, "G", 0.0, 4.0, ax = 7.0, ay = 9.0, base = Base(x = 1.0, y = 2.0, s = 3.0, r = 80.0, ar = 0.3, skx = 20.0))
        val (x, y) = groupPoint(g, propsAt(g, 0.0), 7.0, 9.0)
        assertEquals(8.0, x, 1e-9); assertEquals(11.0, y, 1e-9)
    }

    @Test fun worldDeltaInvertsStretchedGroup() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val q = p.mapClip(gid) { it.copy(base = it.base.copy(r = 25.0, s = 1.5, ar = 3.0, skx = 15.0)) }
        val m = parentLin(q, listOf(gid), 1.0)
        val (lx, ly) = worldDeltaToLocal(q, listOf(gid), 1.0, 30.0, -20.0)
        val (wx, wy) = linApply(m, lx, ly)
        assertEquals(30.0, wx, 1e-9); assertEquals(-20.0, wy, 1e-9)
    }

    @Test fun ungroupBakesStretchWithoutChangingTheMatrix() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val st = p.mapClip(gid) { it.copy(base = it.base.copy(x = 15.0, y = -8.0, ar = 2.0, r = 30.0, skx = 10.0)) }
                  .mapClip("A") { it.copy(base = it.base.copy(r = 45.0, s = 1.3)) }
        val g = st.find(gid)!!.c; val gp = propsAt(g, 0.0)
        val childBefore = propsAt(g.children.flatMap { it.clips }.first { it.id == "A" }, 0.0)
        val expPos = groupPoint(g, gp, childBefore.x, childBefore.y)
        val expLin = linMul(linOf(gp), linOf(childBefore))
        val out = ungroup(st, gid)!!.first
        val a = out.tracks.flatMap { it.clips }.first { it.id == "A" }
        val pa = propsAt(a, 0.0)
        assertEquals(expPos.first, pa.x, 1e-6); assertEquals(expPos.second, pa.y, 1e-6)
        assertLin(expLin, linOf(pa), 1e-6)
    }

    @Test fun ungroupKeepsUniformFastPathForNeutralGroup() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val out = ungroup(p.mapClip(gid) { it.copy(base = it.base.copy(s = 2.0, r = 10.0)) }, gid)!!.first
        val a = out.tracks.flatMap { it.clips }.first { it.id == "A" }
        assertEquals(1.0, a.base.ar, 1e-9); assertEquals(0.0, a.base.skx, 1e-9); assertEquals(2.0, a.base.s, 1e-9); assertEquals(10.0, a.base.r, 1e-9)
    }

    @Test fun ungroupAnimatedChildUnderStretchedGroupKeepsKeys() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val st = p.mapClip(gid) { it.copy(base = it.base.copy(ar = 2.0)) }
                  .mapClip("A") { it.copy(kf = mapOf("r" to listOf(Kf(0.0, 0.0), Kf(1.0, 90.0)))) }
        val out = ungroup(st, gid)!!.first
        val a = out.tracks.flatMap { it.clips }.first { it.id == "A" }
        assertTrue(a.kf["r"]!!.size >= 2)
        assertTrue(a.kf["ar"]!!.isNotEmpty() && a.kf["skx"]!!.isNotEmpty())
        // di akhir animasi putar, matriks akhir tetap = matriks group · matriks anak
        val g = st.find(gid)!!.c; val gp = propsAt(g, 0.0)
        val ca = g.children.flatMap { it.clips }.first { it.id == "A" }
        val exp = linMul(linOf(gp), linOf(propsAt(ca, 1.0)))
        assertLin(exp, linOf(propsAt(a, 1.0)), 1e-5)
    }

    @Test fun oldProjectJsonWithoutNewFieldsDecodes() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val c = json.decodeFromString<Clip>("""{"id":"c","type":"shape","name":"S","start":0,"dur":1,"base":{"x":1,"y":2,"s":1.5,"r":10,"o":1}}""")
        assertEquals(1.0, c.base.ar, 1e-12); assertEquals(0.0, c.base.skx, 1e-12); assertEquals(1.5, c.base.s, 1e-12)
    }

    @Test fun stretchedProjectRoundTrips() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val p = T.project(T.track("t", T.shape("A", 0.0, 2.0).copy(base = Base(s = 1.2, ar = 0.4, skx = 12.0, sky = -5.0))))
        val back = json.decodeFromString<Project>(json.encodeToString(Project.serializer(), p))
        assertEquals(p, back)
    }
}
