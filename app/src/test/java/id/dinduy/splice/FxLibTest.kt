package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FxLibTest {
    @Test fun catalogIsConsistent() {
        assertEquals(EFX_DEFS.size, EFX_DEFS.map { it.type }.toSet().size)
        for (f in FX_CATALOG) {
            assertTrue(f.type, f.params.size in 1..12)
            assertTrue(f.type, f.cat in FX_CATEGORIES)
            assertEquals(f.type, f.params.size, f.params.map { it.k }.toSet().size)
            if (f.shader.isNotEmpty()) {
                assertEquals(f.type, "amt", f.params[0].k)
                assertTrue("shader ${f.shader}", File("src/main/assets/fx/${f.shader}.glsl").isFile)
            }
            for (p in f.params) assertTrue("${f.type}.${p.k}", p.def in p.min..p.max && p.init in p.min..p.max)
        }
    }

    @Test fun transitionParamsAreReadFromComments() {
        val p = parseTrParams("uniform float a; // = 0.5\nuniform vec2 b /* = vec2(1.0, 2.0) */;\nuniform bool c; // = true\n")
        assertEquals(listOf("a", "b", "c"), p.map { it.name })
        assertEquals(.5, p[0].def[0], 1e-9)
        assertEquals(2.0, p[1].def[1], 1e-9)
        assertEquals(1.0, p[2].def[0], 1e-9)
    }

    @Test fun transitionTypesAreRecognised() {
        assertTrue(isKnownTrans("slide"))
        assertTrue(isKnownTrans(GL_TR + "cube"))
        assertFalse(isKnownTrans(GL_TR))
        assertFalse(isKnownTrans("nope"))
        assertEquals("Zoom Wipe Left", spacedName("ZoomWipeLeft"))
    }

    @Test fun builtInAndLibraryTransitionsShareTheCategories() {
        val all = listOf("fade", "wipeLeft", "cube", "ZoomWipe")
        val tabs = TR_CATEGORIES.associateWith { trTypesIn(all, it) }
        // setiap transisi bawaan ada di tepat satu kategori, dan kategorinya bisa dicari balik
        for ((id, _) in TRANS) {
            val inTabs = tabs.filterValues { id in it }.keys
            assertEquals(id, 1, inTabs.size)
            assertEquals(inTabs.first(), trCategoryOfType(id))
        }
        for (n in all) assertTrue(n, GL_TR + n in tabs.getValue(trCategoryOfType(GL_TR + n)!!))
        assertEquals("slide", tabs.getValue("Slide & push").first())
        assertNull(trCategoryOfType("none"))
        assertEquals("Slide", trShortName("Slide & push"))
        assertEquals("3D", trShortName("3D & spin"))
    }

    @Test fun spriteInfoComesFromTheFileName() {
        assertArrayEquals(intArrayOf(4, 4, 16, 12), spriteOf("/x/a__spr_4_4_16_12.png"))
        assertNull(spriteOf("/x/a.png"))
        assertNull(spriteOf(null))
        assertNull(spriteOf("/x/a__spr_2_2_9_12.png"))
        assertEquals(1, spriteFrame(intArrayOf(4, 4, 16, 10), 1.7))
    }

    @Test fun motionPresetsStartHiddenAndEndAtRest() {
        assertNull(motionPose(null, 0.0, 3.0, 1000.0, 1000.0))
        val m = MotionSpec(enter = "fade", inDur = 1.0)
        assertEquals(0.0, motionPose(m, 0.0, 3.0, 1000.0, 1000.0)!!.alpha, 1e-9)
        assertEquals(1.0, motionPose(m, 2.0, 3.0, 1000.0, 1000.0)!!.alpha, 1e-9)
    }
}
