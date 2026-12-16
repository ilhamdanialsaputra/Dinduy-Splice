package id.dinduy.splice

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class BlendTest {
    private val eps = 1e-5f
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val grid = floatArrayOf(0f, .1f, .25f, .4f, .5f, .6f, .75f, .9f, 1f)

    private fun ch(mode: Int, cb: Float, cs: Float) = blendChannel(mode, cb, cs)

    /* ---------------- rumus per kanal ---------------- */

    @Test fun multiplyAndScreen() {
        assertEquals(.25f, ch(BM_MULTIPLY, .5f, .5f), eps)
        assertEquals(.75f, ch(BM_SCREEN, .5f, .5f), eps)
        // elemen netral: putih untuk multiply, hitam untuk screen
        for (v in grid) { assertEquals(v, ch(BM_MULTIPLY, v, 1f), eps); assertEquals(v, ch(BM_SCREEN, v, 0f), eps) }
    }

    @Test fun overlayIsHardLightWithRolesSwapped() {
        for (a in grid) for (b in grid) assertEquals(ch(BM_HARD_LIGHT, b, a), ch(BM_OVERLAY, a, b), eps)
        assertEquals(.25f, ch(BM_OVERLAY, .25f, .5f), eps)
    }

    @Test fun hardLightHalves() {
        assertEquals(.3f, ch(BM_HARD_LIGHT, .6f, .25f), eps)   // cs <= .5 : multiply(cb, 2cs)
        assertEquals(1f, ch(BM_HARD_LIGHT, .3f, 1f), eps)      // cs = 1 : putih
        assertEquals(0f, ch(BM_HARD_LIGHT, .3f, 0f), eps)      // cs = 0 : hitam
    }

    @Test fun softLightKnownValues() {
        for (v in grid) assertEquals(v, ch(BM_SOFT_LIGHT, v, .5f), eps)   // abu-abu 50% tidak mengubah apa pun
        assertEquals(.25f, ch(BM_SOFT_LIGHT, .5f, 0f), eps)
        assertEquals(sqrt(.5f), ch(BM_SOFT_LIGHT, .5f, 1f), eps)
        // cabang cb <= .25 memakai polinomial: cb = .25 -> D = .5 (sambung dengan sqrt)
        assertEquals(.25f + (2f * .75f - 1f) * (.5f - .25f), ch(BM_SOFT_LIGHT, .25f, .75f), eps)
    }

    @Test fun addDarkenLightenDifference() {
        assertEquals(1f, ch(BM_ADD, .7f, .6f), eps)
        assertEquals(.5f, ch(BM_ADD, .2f, .3f), eps)
        assertEquals(.2f, ch(BM_DARKEN, .2f, .9f), eps)
        assertEquals(.9f, ch(BM_LIGHTEN, .2f, .9f), eps)
        assertEquals(.7f, ch(BM_DIFFERENCE, .2f, .9f), eps)
        assertEquals(.7f, ch(BM_DIFFERENCE, .9f, .2f), eps)
    }

    @Test fun colorDodgeEdges() {
        assertEquals(0f, ch(BM_COLOR_DODGE, 0f, 1f), eps)      // backdrop hitam menang, bahkan atas source putih
        assertEquals(1f, ch(BM_COLOR_DODGE, .3f, 1f), eps)
        assertEquals(.5f, ch(BM_COLOR_DODGE, .25f, .5f), eps)
        assertEquals(1f, ch(BM_COLOR_DODGE, .8f, .5f), eps)    // dijepit
        for (v in grid) assertEquals(v, ch(BM_COLOR_DODGE, v, 0f), eps)
    }

    @Test fun colorBurnEdges() {
        assertEquals(1f, ch(BM_COLOR_BURN, 1f, 0f), eps)       // backdrop putih menang, bahkan atas source hitam
        assertEquals(0f, ch(BM_COLOR_BURN, .3f, 0f), eps)
        assertEquals(.5f, ch(BM_COLOR_BURN, .75f, .5f), eps)
        assertEquals(0f, ch(BM_COLOR_BURN, .2f, .5f), eps)     // dijepit
        for (v in grid) assertEquals(v, ch(BM_COLOR_BURN, v, 1f), eps)
    }

    @Test fun everyModeStaysInRange() {
        for (d in BLEND_MODES.filter { it.code < BM_MATTE }) for (a in grid) for (b in grid) {
            val v = ch(d.code, a, b)
            assertTrue("${d.id}($a,$b)=$v", v >= -eps && v <= 1f + eps)
        }
    }

    @Test fun normalReturnsSource() {
        for (a in grid) for (b in grid) assertEquals(b, ch(BM_NORMAL, a, b), 0f)
    }

    /* ---------------- komposit premultiplied ---------------- */

    private fun px(r: Float, g: Float, b: Float, a: Float) = floatArrayOf(r, g, b, a)
    private fun assertPx(want: FloatArray, got: FloatArray) { for (i in 0..3) assertEquals("kanal $i", want[i], got[i], eps) }

    @Test fun opaqueOverOpaqueIsPlainBlendFunction() {
        for (d in BLEND_MODES.filter { it.code < BM_MATTE }) for (a in grid) for (b in grid) {
            val out = blendOver(d.code, px(b, b, b, 1f), px(a, a, a, 1f))
            val want = if (d.code == BM_NORMAL) b else ch(d.code, a, b)
            assertPx(px(want, want, want, 1f), out)
        }
    }

    @Test fun transparentBackdropKeepsSourceForEveryMode() {
        val s = px(.2f, .1f, .3f, .5f)   // premultiplied
        for (d in BLEND_MODES.filter { it.code < BM_MATTE }) assertPx(s, blendOver(d.code, s, px(0f, 0f, 0f, 0f)))
    }

    @Test fun transparentSourceKeepsBackdropForEveryMode() {
        val d0 = px(.5f, .25f, .1f, .8f)
        for (d in BLEND_MODES.filter { it.code < BM_MATTE }) assertPx(d0, blendOver(d.code, px(0f, 0f, 0f, 0f), d0))
    }

    @Test fun normalIsSourceOver() {
        val s = px(.4f, 0f, .2f, .5f); val d = px(.3f, .3f, .3f, .6f)
        val out = blendOver(BM_NORMAL, s, d)
        for (i in 0..2) assertEquals(s[i] + (1f - .5f) * d[i], out[i], eps)
        assertEquals(.5f + .6f * .5f, out[3], eps)
    }

    @Test fun halfAlphaRedMultipliedOverWhite() {
        // merah 50% (premultiplied .5,0,0,.5) x putih: B = (1,0,0) -> co = .5·B + .5·putih = (1, .5, .5)
        assertPx(px(1f, .5f, .5f, 1f), blendOver(BM_MULTIPLY, px(.5f, 0f, 0f, .5f), px(1f, 1f, 1f, 1f)))
    }

    @Test fun opacityInterpolatesBetweenBackdropAndBlend() {
        val cb = .8f; val cs = .5f
        val full = ch(BM_MULTIPLY, cb, cs)
        for (o in floatArrayOf(0f, .25f, .5f, 1f)) {
            val out = blendOver(BM_MULTIPLY, px(cs, cs, cs, 1f), px(cb, cb, cb, 1f), o)
            assertEquals(cb + (full - cb) * o, out[0], eps)
            assertEquals(1f, out[3], eps)
        }
    }

    /* ---------------- model dan proyek lama ---------------- */

    @Test fun unknownIdFallsBackToNormal() {
        assertEquals(BM_NORMAL, blendCode("nope")); assertEquals("normal", blendDef("nope").id)
        assertEquals("normal", setBlend(T.shape("a", 0.0, 1.0), "nope").bm)
    }

    @Test fun idsAndCodesAreUniqueAndCodesAreSequential() {
        assertEquals(BLEND_MODES.size, BLEND_MODES.map { it.id }.toSet().size)
        assertEquals(BLEND_MODES.indices.toList(), BLEND_MODES.map { it.code })
    }

    @Test fun audioClipIsAlwaysNormal() {
        val a = T.media("a", 0.0, 2.0, "audio").copy(bm = "multiply")
        assertEquals(BM_NORMAL, a.bmCode)
    }

    @Test fun oldClipWithoutBlendDecodesAsNormal() {
        val c = json.decodeFromString<Clip>("""{"id":"c","type":"shape","name":"S","start":0,"dur":1}""")
        assertEquals("normal", c.bm); assertEquals(BM_NORMAL, c.bmCode)
    }

    @Test fun blendSurvivesRoundTrip() {
        val c = setBlend(T.shape("a", 0.0, 1.0), "softlight")
        val back = json.decodeFromString<Clip>(json.encodeToString(Clip.serializer(), c))
        assertEquals("softlight", back.bm); assertEquals(BM_SOFT_LIGHT, back.bmCode)
    }

    /* ---------------- render dan group ---------------- */

    @Test fun layerCarriesItsMode() {
        val p = T.project(T.track("t", setBlend(T.shape("A", 0.0, 4.0), "multiply")))
        assertEquals(BM_MULTIPLY, renderFrame(p, 1.0).single().bm)
        assertEquals(BM_NORMAL, renderFrame(T.project(T.track("t", T.shape("A", 0.0, 4.0))), 1.0).single().bm)
    }

    private fun grouped(): Pair<Project, String> {
        val p = T.project(T.track("t1", T.shape("A", 1.0, 3.0)), T.track("t2", T.shape("B", 1.0, 3.0)))
        return groupObjects(p, listOf("A", "B"), 0.0)!!
    }

    @Test fun plainGroupStaysFlat() {
        val (p, _) = grouped()
        assertTrue(renderFrame(p, 2.0).all { it.gfx.isEmpty() })
    }

    @Test fun blendedGroupIsRenderedAsOneObject() {
        val (p, gid) = grouped()
        val q = p.mapClip(gid) { setBlend(it, "screen") }
        val ls = renderFrame(q, 2.0)
        assertEquals(2, ls.size)
        for (l in ls) { assertEquals(1, l.gfx.size); assertEquals(gid, l.gfx[0].id); assertEquals(BM_SCREEN, l.gfx[0].bm) }
    }

    @Test fun ungroupPassesGroupModeToNormalChildrenOnly() {
        val (p, gid) = grouped()
        val q = p.mapClip(gid) { setBlend(it, "multiply") }.mapClip("B") { setBlend(it, "screen") }
        val all = ungroup(q, gid)!!.first.tracks.flatMap { it.clips }.associateBy { it.id }
        assertEquals("multiply", all["A"]!!.bm)
        assertEquals("screen", all["B"]!!.bm)
    }
}
