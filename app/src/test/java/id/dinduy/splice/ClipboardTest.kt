package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class ClipboardTest {
    private fun two(): Project = T.project(
        T.track("t1", T.shape("A", 0.0, 4.0)),
        T.track("t2", T.shape("B", 0.0, 4.0)),
    )

    /* ---------------- klip ---------------- */

    @Test fun captureKeepsOrderRowAndClampsLocalTime() {
        val p = two()
        val c = captureClips(p, listOf("B", "A", "zz"), 9.0)
        assertEquals(listOf("B", "A"), c.map { it.clip.id })
        assertEquals(1, c[0].row); assertEquals(0, c[1].row)
        assertEquals(4.0, c[0].tl, 1e-9)                       // playhead di luar klip: dijepit ke ujung
        assertEquals(1.0, captureClips(p, listOf("A"), 1.0)[0].tl, 1e-9)
    }

    @Test fun pasteGoesToFirstFrontRowThatFits() {
        val p = two(); val items = captureClips(p, listOf("A"), 0.0)
        val r = insertClips(p, items, 5.0)!!
        assertEquals(2, r.project.tracks.size)
        val n = r.project.find(r.ids.single())!!
        assertEquals(0, n.ti); assertEquals(5.0, n.c.start, 1e-9); assertEquals(4.0, n.c.dur, 1e-9)
        assertNotEquals("A", n.c.id)
    }

    @Test fun pasteOnOccupiedPreferredRowMakesNewRowRightInFrontOfIt() {
        val p = two(); val items = captureClips(p, listOf("A"), 0.0)
        val r = insertClips(p, items, 1.0, prefer = 1)!!
        assertEquals(3, r.project.tracks.size)
        assertEquals(1, r.project.find(r.ids.single())!!.ti)
        assertEquals(0, r.project.find("A")!!.ti); assertEquals(2, r.project.find("B")!!.ti)
    }

    @Test fun pasteIntoPreferredRowWhenItFits() {
        val p = two(); val items = captureClips(p, listOf("A"), 0.0)
        val r = insertClips(p, items, 6.0, prefer = 1)!!
        assertEquals(2, r.project.tracks.size)
        assertEquals(1, r.project.find(r.ids.single())!!.ti)
    }

    @Test fun pasteWithEveryRowBusyAddsFrontRow() {
        val p = two(); val items = captureClips(p, listOf("A"), 0.0)
        val r = insertClips(p, items, 1.0)!!
        assertEquals(3, r.project.tracks.size)
        assertEquals(0, r.project.find(r.ids.single())!!.ti)
    }

    @Test fun pastedCopyIsUnlockedWithoutTransition() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 2.0).copy(locked = true, trans = Trans("fade", .5))))
        val r = insertClips(p, captureClips(p, listOf("A"), 0.0), 3.0)!!
        val n = r.project.find(r.ids.single())!!.c
        assertFalse(n.locked); assertNull(n.trans)
    }

    @Test fun multiKeepsRelativeTimeAndRowStructure() {
        val p = T.project(
            T.track("t1", T.shape("A", 1.0, 2.0)),
            T.track("t2", T.shape("B", 2.0, 3.0)),
        )
        val items = captureClips(p, listOf("A", "B"), 0.0)
        val r = insertClips(p, items, 10.0)!!
        val a = r.project.find(r.ids[0])!!; val b = r.project.find(r.ids[1])!!
        assertEquals(10.0, a.c.start, 1e-9); assertEquals(11.0, b.c.start, 1e-9)
        assertEquals(2, r.project.tracks.size)                 // kedua baris asal muat: tidak ada baris baru
        assertEquals(0, a.ti); assertEquals(1, b.ti)
    }

    @Test fun multiOnSameRowStaysOnSameRow() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 1.0), T.shape("B", 2.0, 1.0)))
        val r = insertClips(p, captureClips(p, listOf("A", "B"), 0.0), 5.0)!!
        assertEquals(1, r.project.tracks.size)
        assertEquals(4, r.project.tracks[0].clips.size)
        assertEquals(setOf(5.0, 7.0), r.ids.map { r.project.find(it)!!.c.start }.toSet())
    }

    @Test fun audioGoesToAudioRowOrNewBottomRow() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 4.0)), T.track("t2", T.media("S", 0.0, 3.0, "audio")))
        val items = captureClips(p, listOf("S"), 0.0)
        val free = insertClips(p, items, 5.0)!!
        assertEquals(2, free.project.tracks.size); assertEquals(1, free.project.find(free.ids.single())!!.ti)
        val busy = insertClips(p, items, 1.0)!!
        assertEquals(3, busy.project.tracks.size); assertEquals(2, busy.project.find(busy.ids.single())!!.ti)
    }

    @Test fun groupGetsFreshIdsAndInnerParentLinksFollow() {
        val a = T.shape("a", 0.0, 2.0)
        val b = T.shape("b", 0.0, 2.0).copy(par = ParentLink("a", 0.0, 0.0, 1.0, 0.0))
        val g = Clip("g", GROUP, "g", 0.0, 2.0, children = listOf(Track("ct", listOf(a, b))))
        val p = T.project(Track("t1", listOf(g)))
        val r = insertClips(p, captureClips(p, listOf("g"), 0.0), 5.0)!!
        val ng = r.project.find(r.ids.single())!!.c
        val kids = ng.children.flatMap { it.clips }.associateBy { it.name }
        assertNotEquals("a", kids.getValue("a").id); assertNotEquals("b", kids.getValue("b").id)
        assertEquals(kids.getValue("a").id, kids.getValue("b").par!!.id)
        // aslinya tidak berubah
        assertEquals("a", g.children[0].clips[1].par!!.id)
    }

    @Test fun parentOutsideTheCopyIsKeptOnlyWhereItExists() {
        val par = T.shape("P", 0.0, 4.0)
        val kid = T.shape("C", 0.0, 4.0).copy(par = ParentLink("P", 0.0, 0.0, 1.0, 0.0))
        val p = T.project(T.track("t1", par), T.track("t2", kid))
        val items = captureClips(p, listOf("C"), 0.0)
        val same = insertClips(p, items, 9.0)!!
        assertEquals("P", same.project.find(same.ids.single())!!.c.par!!.id)
        val other = T.project(T.track("x", T.shape("Z", 0.0, 1.0)))
        val moved = insertClips(other, items, 9.0)!!
        assertNull(moved.project.find(moved.ids.single())!!.c.par)
    }

    @Test fun nestingLimitIsChecked() {
        var g = Clip("g0", GROUP, "g", 0.0, 1.0, children = listOf(Track("t", listOf(T.shape("s", 0.0, 1.0)))))
        for (i in 1 until MAX_DEPTH) g = Clip("g$i", GROUP, "g", 0.0, 1.0, children = listOf(Track("t$i", listOf(g))))
        val item = listOf(ClipCopy(g, 0, 0.0))
        assertEquals(MAX_DEPTH, nestDepth(g))
        assertFalse(pasteTooDeep(item, emptyList()))
        assertTrue(pasteTooDeep(item, listOf("x")))
    }

    /* ---------------- atribut ---------------- */

    private fun video(id: String, dur: Double = 4.0) = T.media(id, 0.0, dur, "video")
    private fun txt(id: String, text: String, size: Double = 120.0) = Clip(id, "text", id, 0.0, 2.0, tx = TextSpec(text, size = size))

    @Test fun positionCarriesItsKeyframesTogetherWithItsValue() {
        val src = T.shape("S", 0.0, 4.0, y = 7.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 100.0))))
        val r = pasteAttrs(T.shape("D", 0.0, 4.0), src, 1.0, 0.0, setOf(AT_POS), true)!!
        assertEquals(listOf(AT_POS), r.done)
        assertEquals(listOf(0.0, 2.0), r.clip.kf["x"]!!.map { it.t })      // animasi ikut, tanpa kategori "Keyframes" terpisah
        assertEquals(7.0, r.clip.base.y, 1e-9); assertNull(r.clip.kf["y"])   // y diam di sumber: tujuan ikut diam
    }

    @Test fun staticSourceMakesAnimatedDestStaticOnThatAttribute() {
        val src = T.shape("S", 0.0, 4.0, x = 50.0)
        val dest = T.shape("D", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(1.0, 10.0))))
        val out = pasteAttrs(dest, src, 0.0, 0.0, setOf(AT_POS), true)!!.clip
        assertNull(out.kf["x"]); assertEquals(50.0, out.base.x, 1e-9)
    }

    @Test fun valuesOnlyKeepsDestAnimationAndKeysAtPlayhead() {
        val src = T.shape("S", 0.0, 4.0, x = 120.0)
        val dest = T.shape("D", 2.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(1.0, 10.0))))
        val out = pasteAttrs(dest, src, 0.0, 3.0, setOf(AT_POS), false)!!.clip
        assertEquals(120.0, out.kf["x"]!!.single { Math.abs(it.t - 1.0) < 1e-6 }.v, 1e-9)
        assertEquals(0.0, out.base.x, 1e-9)                                    // klip beranimasi: key yang berubah, bukan nilai dasar
        val blocked = pasteAttrs(dest, src, 0.0, 20.0, setOf(AT_POS), false)!!
        assertEquals(listOf(AT_POS), blocked.blocked); assertTrue(blocked.done.isEmpty())
        val free = pasteAttrs(T.shape("U", 2.0, 4.0), src, 0.0, 20.0, setOf(AT_POS), false)!!   // klip tanpa key tidak pernah diblokir
        assertEquals(listOf(AT_POS), free.done); assertEquals(120.0, free.clip.base.x, 1e-9)
    }

    @Test fun onlyTheChosenAttributeIsTouched() {
        val src = T.shape("S", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 50.0)), "o" to listOf(Kf(0.0, 1.0), Kf(2.0, 0.0))))
        val out = pasteAttrs(T.shape("D", 0.0, 4.0), src, 0.0, 0.0, setOf(AT_OPA), true)!!.clip
        assertEquals(setOf("o"), out.kf.keys)
    }

    @Test fun keysPastTheEndAreSkippedAndCounted() {
        val src = T.shape("S", 0.0, 8.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 50.0), Kf(6.0, 90.0))))
        val r = pasteAttrs(T.shape("D", 0.0, 3.0), src, 0.0, 0.0, setOf(AT_POS), true)!!
        assertEquals(listOf(0.0, 2.0), r.clip.kf["x"]!!.map { it.t }); assertEquals(1, r.skipped)
    }

    @Test fun effectsReplaceStackWithFreshIdsAndOnlyTheirKeyframesFollow() {
        val src = video("S").copy(
            efx = listOf(Effect("e1", EFX_BLUR, true, mapOf("rad" to 20.0))), bm = "multiply",
            kf = mapOf("e:e1:rad" to listOf(Kf(0.0, 0.0), Kf(1.0, 20.0))),
        )
        val dest = video("D").copy(efx = listOf(Effect("old", EFX_BC)), kf = mapOf("e:old:ex" to listOf(Kf(0.0, 0.0)), "x" to listOf(Kf(0.0, 5.0))))
        val out = pasteAttrs(dest, src, 0.0, 0.0, setOf(AT_EFX), true)!!.clip
        val nid = out.efx.single().id
        assertNotEquals("e1", nid); assertEquals(EFX_BLUR, out.efx.single().type)
        assertEquals(setOf("x", "e:$nid:rad"), out.kf.keys)     // key efek lama hilang, key efek baru ikut, key lain utuh
        assertEquals("normal", out.bm)                          // Blend atribut sendiri: tidak ikut
        assertEquals("e1", src.efx[0].id)                       // sumber tidak berubah
    }

    @Test fun blendIsItsOwnAttribute() {
        val src = video("S").copy(bm = "multiply", efx = listOf(Effect("e1", EFX_BLUR)))
        val out = pasteAttrs(video("D"), src, 0.0, 0.0, setOf(AT_BLEND), true)!!.clip
        assertEquals("multiply", out.bm); assertTrue(out.efx.isEmpty())
    }

    @Test fun maskKeyAndWarpAreIndependent() {
        val src = video("S").copy(fx = FxSpec(mk = MaskSpec(kind = "rect"), ky = KeySpec(mode = "luma")))
        val dest = video("D").copy(fx = FxSpec(ky = KeySpec(mode = "chroma")))
        val m = pasteAttrs(dest, src, 0.0, 0.0, setOf(AT_MASK), true)!!.clip
        assertEquals("rect", m.fx!!.mk.kind); assertEquals("chroma", m.fx!!.ky.mode)     // key tujuan tidak tersentuh
        val k = pasteAttrs(dest, src, 0.0, 0.0, setOf(AT_KEY), true)!!.clip
        assertEquals("luma", k.fx!!.ky.mode); assertEquals("none", k.fx!!.mk.kind)
        assertNull(pasteAttrs(T.shape("X", 0.0, 1.0), src, 0.0, 0.0, setOf(AT_MASK), true))   // shape tidak bisa punya mask
    }

    @Test fun textStyleKeepsTheDestText() {
        val out = pasteAttrs(txt("D", "world", 10.0), txt("S", "hello", 50.0), 0.0, 0.0, setOf(AT_TEXT), true)!!.clip
        assertEquals("world", out.tx!!.text); assertEquals(50.0, out.tx!!.size, 1e-9)
    }

    @Test fun shapeStyleCopiesPaintNotGeometry() {
        val src = T.shape("S", 0.0, 2.0).let { it.copy(sh = it.sh!!.copy(fill = 0x112233)) }
        val out = pasteAttrs(T.shape("D", 0.0, 2.0), src, 0.0, 0.0, setOf(AT_SHAPE), true)!!.clip
        assertEquals(0x112233, out.sh!!.ext!!.fills.single().color)
        assertEquals("circle", out.sh!!.shape)
    }

    @Test fun audioAttributeNeedsSoundOnBothSides() {
        val src = video("S").copy(au = AudioSpec(vol = .5, mute = true))
        val out = pasteAttrs(video("D"), src, 0.0, 0.0, setOf(AT_AUDIO), true)!!.clip
        assertEquals(.5, out.au.vol, 1e-9); assertTrue(out.au.mute)
        assertNull(pasteAttrs(T.shape("X", 0.0, 1.0), src, 0.0, 0.0, setOf(AT_AUDIO), true))
        assertTrue(attrFits(T.media("AU", 0.0, 2.0, "audio"), AT_AUDIO)); assertFalse(attrFits(T.media("AU", 0.0, 2.0, "audio"), AT_POS))
    }

    @Test fun rowsShowOnlyWhatTheSourceHas() {
        assertEquals(listOf(AT_POS, AT_SIZE, AT_ROT, AT_SKEW, AT_OPA, AT_ANCHOR, AT_CROP, AT_AUDIO), attrRows(video("S")).map { it.def.id })
        assertEquals(listOf(AT_POS, AT_SIZE, AT_ROT, AT_SKEW, AT_OPA, AT_ANCHOR, AT_TEXT), attrRows(txt("T", "hi")).map { it.def.id })
        assertEquals(listOf(AT_AUDIO), attrRows(T.media("AU", 0.0, 2.0, "audio")).map { it.def.id })
        val withFx = video("S").copy(efx = listOf(Effect("a", EFX_BLUR)), bm = "screen", fx = FxSpec(ky = KeySpec(mode = "luma")))
        val ids = attrRows(withFx).map { it.def.id }
        assertTrue(AT_EFX in ids && AT_BLEND in ids && AT_KEY in ids && AT_MASK !in ids && AT_WARP !in ids)
    }

    @Test fun rowHintShowsAnimationOrValue() {
        val still = attrRows(T.shape("S", 0.0, 4.0, x = 120.0, y = -40.0)).first { it.def.id == AT_POS }
        assertEquals("X 120 · Y -40", still.hint); assertFalse(still.animated)
        val moving = attrRows(T.shape("S", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 9.0))))).first { it.def.id == AT_POS }
        assertEquals("Animated · 2 keyframes", moving.hint); assertTrue(moving.animated)
    }

    @Test fun everyKeyBelongsToExactlyOneAttribute() {
        val s = T.shape("S", 0.0, 1.0); val t = txt("T", "x")
        assertEquals(AT_POS, attrOf("x", s)); assertEquals(AT_SIZE, attrOf("ar", s)); assertEquals(AT_OPA, attrOf("o", s))
        assertEquals(AT_EFX, attrOf("e:a:rad", s)); assertEquals(AT_MASK, attrOf("mx", s)); assertEquals(AT_KEY, attrOf("kt", s))
        assertEquals(AT_WARP, attrOf("w0x", s)); assertEquals(AT_CROP, attrOf("cl", s)); assertEquals(AT_AUDIO, attrOf("v", s))
        assertEquals(AT_TEXT, attrOf("ts", t)); assertEquals(AT_TEXT, attrOf("f:a:r", t)); assertEquals(AT_SHAPE, attrOf("f:a:r", s))
        assertNull(attrOf("n:p:x", s))                                          // titik vektor = bentuk, bukan gaya
    }

    @Test fun sourceLabelNamesTheClip() {
        assertEquals("Text (blabla)", clipLabel(cText("blabla", 0.0, 2.0)))
        assertEquals("Text (abcdefghijklmnopqrstu…)", clipLabel(cText("abcdefghijklmnopqrstuvwxyz", 0.0, 2.0)))
        assertEquals("Text (a b)", clipLabel(cText("a\n b", 0.0, 2.0)))
        assertEquals("Video (clip.mp4)", clipLabel(T.media("clip.mp4", 0.0, 2.0, "video")))
        assertEquals("Text", clipLabel(cText("", 0.0, 2.0)))
    }

    /* ---------------- titik keyframe ---------------- */

    private fun keyed() = T.shape("S", 0.0, 10.0).copy(kf = mapOf(
        "x" to listOf(Kf(1.0, 10.0), Kf(2.0, 20.0, Ease(t = "linear")), Kf(4.0, 40.0)),
        "y" to listOf(Kf(1.0, 1.0), Kf(2.0, 2.0), Kf(4.0, 4.0)),
    ))

    @Test fun captureKeysKeepsOffsetsAllPropertiesAndEase() {
        val kc = captureKeys(keyed(), listOf(2.0, 1.0))!!
        assertEquals(2, kc.count); assertEquals(4, kc.items.size)
        assertEquals(setOf(0.0, 1.0), kc.items.map { it.dt }.toSet())
        assertEquals("linear", kc.items.first { it.k == "x" && it.dt == 1.0 }.ease.t)
        assertNull(captureKeys(keyed(), listOf(3.0)))           // tidak ada key di 3.0
        assertNull(captureKeys(keyed(), emptyList()))
    }

    @Test fun insertKeysLandsFirstKeyOnPlayheadAndKeepsSpacing() {
        val kc = captureKeys(keyed(), listOf(1.0, 2.0))!!
        val r = insertKeys(T.shape("D", 0.0, 10.0), kc, 6.0)!!
        assertEquals(listOf(6.0, 7.0), r.times)
        assertEquals(listOf(10.0, 20.0), r.clip.kf["x"]!!.map { it.v })
        assertEquals("linear", r.clip.kf["x"]!![1].ease.t)
        assertEquals(0, r.skipped)
    }

    @Test fun insertKeysReplacesKeyAlreadyThere() {
        val kc = captureKeys(keyed(), listOf(1.0))!!
        val dest = T.shape("D", 0.0, 10.0).copy(kf = mapOf("x" to listOf(Kf(5.0, 999.0))))
        val r = insertKeys(dest, kc, 5.0)!!
        assertEquals(1, r.clip.kf["x"]!!.size); assertEquals(10.0, r.clip.kf["x"]!![0].v, 1e-9)
    }

    @Test fun insertKeysSeedsPropertiesTheAnimatedDestDidNotHave() {
        val kc = captureKeys(keyed(), listOf(1.0, 2.0))!!
        val dest = T.shape("D", 0.0, 10.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0))))
        val r = insertKeys(dest, kc, 5.0)!!
        assertEquals(listOf(0.0, 5.0, 6.0), r.clip.kf["y"]!!.map { it.t })    // key bernilai dasar di waktu key yang sudah ada, supaya animasi y utuh
        assertEquals(listOf(0.0, 1.0, 2.0), r.clip.kf["y"]!!.map { it.v })
    }

    @Test fun insertKeysSkipsPastTheEndAndUnanimatableProperties() {
        val kc = captureKeys(keyed(), listOf(1.0, 2.0))!!
        val r = insertKeys(T.shape("D", 0.0, 5.5), kc, 5.0)!!
        assertEquals(listOf(5.0), r.times); assertEquals(1, r.skipped)
        val onlyShapeSize = captureKeys(T.shape("S", 0.0, 4.0).copy(kf = mapOf("ss" to listOf(Kf(0.0, 1.0)))), listOf(0.0))!!
        assertNull(insertKeys(video("D"), onlyShapeSize, 0.0))
    }

    @Test fun capturedKeysKnowTheirAttributeAndCanBeFiltered() {
        val src = T.shape("S", 0.0, 10.0).copy(kf = mapOf(
            "x" to listOf(Kf(1.0, 10.0), Kf(2.0, 20.0)), "o" to listOf(Kf(1.0, 1.0), Kf(2.0, 0.0)),
        ))
        val kc = captureKeys(src, listOf(1.0, 2.0))!!
        assertEquals(listOf(AT_POS, AT_OPA), kc.groups); assertEquals(2, kc.times(AT_POS))
        val onlyOpacity = insertKeys(T.shape("D", 0.0, 10.0), kc, 5.0, setOf(AT_OPA))!!
        assertEquals(setOf("o"), onlyOpacity.clip.kf.keys)
        assertEquals(setOf("x", "o"), insertKeys(T.shape("D", 0.0, 10.0), kc, 5.0)!!.clip.kf.keys)
        assertEquals("Shape (S)", kc.from)
    }

    @Test fun keyNearFindsKeyUnderPlayhead() {
        val c = keyed()
        assertEquals(2.0, keyNear(c, 2.01)!!, 1e-9)
        assertNull(keyNear(c, 3.0))
    }
}
