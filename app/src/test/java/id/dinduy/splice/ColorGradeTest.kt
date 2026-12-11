package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class ColorGradeTest {
    private val flatLight = listOf(0f, 0f, 1f, 0f, 0f)
    private val flatColor = listOf(1f, 0f, 0f, 0f, 0f)
    private fun rgb(r: Float, g: Float, b: Float, f: (FloatArray) -> Unit) = floatArrayOf(r, g, b).also(f)
    private fun same(a: FloatArray, b: FloatArray, tol: Float = .005f) = assertArrayEquals(a, b, tol)
    private val sample = floatArrayOf(.8f, .4f, .2f)

    @Test fun neutralValuesChangeNothing() {
        same(sample, sample.copyOf().also { gradeLight(it, flatLight) })
        same(sample, sample.copyOf().also { gradeColor(it, flatColor) })
        val v = effectsDefaults()
        val t = curveTable(v)
        for (i in 0..255) assertEquals(i / 255f, t[i * 3], .002f)
    }

    private val even = listOf(0f, .25f, .5f, .75f, 1f)
    private fun effectsDefaults() = efxDef(EFX_CURVE)!!.params.map { it.def.toFloat() }

    @Test fun zeroSaturationIsGray() {
        val c = sample.copyOf().also { gradeColor(it, listOf(0f, 0f, 0f, 0f, 0f)) }
        assertEquals(c[0], c[1], .001f); assertEquals(c[1], c[2], .001f)
    }

    @Test fun toneControlsStayMonotonic() {
        for (hi in listOf(-1f, 1f)) for (sd in listOf(-1f, 1f)) {
            var prev = -1f
            for (i in 0..100) {
                val x = rgb(i / 100f, i / 100f, i / 100f) { gradeLight(it, listOf(0f, 0f, 1f, hi, sd)) }[0]
                assertTrue("hi=$hi sd=$sd i=$i", x >= prev - .002f); prev = x
            }
        }
    }

    @Test fun curvePassesThroughPointsWithoutOvershoot() {
        val y = listOf(0f, 0f, 1f, 1f, 1f)
        assertEquals(1f, curveAt(even, y, .5f), .001f)
        for (i in 0..50) assertTrue(curveAt(even, y, i / 50f) in 0f..1f)
    }

    @Test fun movedPointsShiftTheCurve() {
        val x = listOf(.2f, .3f, .4f, .9f, .95f); val y = listOf(0f, .6f, .7f, .8f, 1f)
        for (i in 0..4) assertEquals(y[i], curveAt(x, y, x[i]), .001f)
        assertEquals(0f, curveAt(x, y, 0f), .001f)
        assertEquals(1f, curveAt(x, y, 1f), .001f)
    }

    @Test fun pointCannotCrossNeighbour() {
        val c = moveCurvePoint(addEfx(T.shape("a", 0.0, 4.0), EFX_CURVE, "v"), "v", "m", 1, .9, .4, 0.0)
        assertEquals(.5 - CURVE_GAP, evalProp(c, efxKey("v", "mx1"), 0.0), 1e-9)
        assertEquals(.4, evalProp(c, efxKey("v", "m1"), 0.0), 1e-9)
        assertTrue(c.kf.isEmpty())
    }

    @Test fun armedChannelSharesKeyTimes() {
        var c = addEfx(T.shape("a", 0.0, 4.0), EFX_CURVE, "v")
        c = keyAll(c, 0.0)
        c = moveCurvePoint(c, "v", "r", 2, .6, .8, 2.0)
        for (k in curveKeys("v", "r")) assertEquals(listOf(0.0, 2.0), c.kf[k]!!.map { it.t })
        assertEquals(curveKeys("v", "r"), curveSiblings(c, efxKey("v", "rx3")))
    }

    @Test fun cubeParsesAndInterpolates() {
        // LUT 2x2x2 yang membalik warna
        val rows = buildString { for (b in 0..1) for (g in 0..1) for (r in 0..1) appendLine("${1 - r} ${1 - g} ${1 - b}") }
        val lut = parseCube("TITLE \"invert\"\n# komentar\nLUT_3D_SIZE 2\n$rows")
        same(floatArrayOf(.2f, .6f, .8f), sample.copyOf().also { lut.apply(it) })
    }

    @Test fun badCubeIsRejected() {
        for (bad in listOf("", "LUT_1D_SIZE 4", "LUT_3D_SIZE 2\n0 0 0", "LUT_3D_SIZE 999"))
            assertThrows(IllegalArgumentException::class.java) { parseCube(bad) }
    }

    @Test fun everyPresetBakesInRange() {
        for (p in COLOR_PRESETS) assertTrue(p.id, LutStore.get(presetRef(p.id))!!.data.all { it in 0f..1f })
    }

    @Test fun filterAndColorEffectsRenderOnlyWhenNotNeutral() {
        val s = T.shape("a", 0.0, 4.0)
        assertNull(effectsAt(addEfx(addEfx(s, EFX_COLOR, "c"), EFX_CURVE, "v"), 0.0))
        val f = addEfx(s, EFX_FILTER, "f")
        assertEquals(presetRef("bw"), effectsAt(f, 0.0)!![0].ref)
        assertNull(effectsAt(setBase(f, efxKey("f", "amt"), 0.0), 0.0))
        assertNull(effectsAt(addEfx(s, EFX_LUT, "l"), 0.0))
    }

    @Test fun oldBrightnessContrastLooksTheSame() {
        val c = sample.copyOf().also { gradeLight(it, listOf(0f, .1f, 1.2f, 0f, 0f)) }
        for (i in 0..2) assertEquals(((sample[i] - .5f) * 1.2f + .6f).coerceIn(0f, 1f), c[i], .001f)
    }
}
