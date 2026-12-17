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
        assertEquals("P", p.find(insertClips(p, items, 9.0)!!.ids.single())!!.c.par!!.id)
        val other = T.project(T.track("x", T.shape("Z", 0.0, 1.0)))
        assertNull(other.find(insertClips(other, items, 9.0)!!.ids.single())!!.c.par)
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

    @Test fun effectsReplaceStackWithFreshIdsAndKeyframesFollow() {
        val src = video("S").copy(
            efx = listOf(Effect("e1", EFX_BLUR, true, mapOf("rad" to 20.0))), bm = "multiply",
            kf = mapOf("e:e1:rad" to listOf(Kf(0.0, 0.0), Kf(1.0, 20.0))),
        )
        val dest = video("D").copy(efx = listOf(Effect("old", EFX_BC)), kf = mapOf("e:old:ex" to listOf(Kf(0.0, 0.0)), "x" to listOf(Kf(0.0, 5.0))))
        val out = pasteEffects(dest, src)!!
        val nid = out.efx.single().id
        assertNotEquals("e1", nid); assertEquals(EFX_BLUR, out.efx.single().type)
        assertEquals(setOf("x", "e:$nid:rad"), out.kf.keys)    // key efek lama hilang, key efek baru ikut, key lain utuh
        assertEquals("multiply", out.bm)
        assertEquals(1, src.efx.size); assertEquals("e1", src.efx[0].id)   // sumber tidak berubah
    }

    @Test fun effectsCopyMaskOnlyBetweenPictureClips() {
        val mask = FxSpec(mk = MaskSpec(kind = "rect"))
        val src = video("S").copy(fx = mask, efx = listOf(Effect("e1", EFX_BLUR)))
        assertEquals(mask, pasteEffects(video("D"), src)!!.fx)
        val txt = Clip("T", "text", "T", 0.0, 2.0, tx = TextSpec("hi"))
        val out = pasteEffects(txt, src)!!
        assertNull(out.fx); assertEquals(1, out.efx.size)       // teks tidak bisa punya mask: hanya tumpukan efek
        assertNull(pasteEffects(T.media("AU", 0.0, 2.0, "audio"), src))
        assertNull(pasteEffects(video("D"), T.media("AU", 0.0, 2.0, "audio")))
    }

    @Test fun effectNamesListWhatWillBePasted() {
        assertTrue(effectNames(video("S")).isEmpty())
        val c = video("S").copy(efx = listOf(Effect("a", EFX_BLUR), Effect("b", EFX_BLUR)), bm = "screen", fx = FxSpec(ky = KeySpec(mode = "luma")))
        assertEquals(listOf("Blur", "Key", "Blend"), effectNames(c))
        assertTrue(effectNames(T.media("AU", 0.0, 2.0, "audio").copy(bm = "screen")).isEmpty())
    }

    @Test fun transformCopiesPoseValuesAndAnchor() {
        val src = T.shape("S", 0.0, 4.0).copy(base = Base(x = 120.0, y = -40.0, s = 2.0, r = 30.0, o = .5), ax = 10.0, ay = 5.0)
        val out = pasteTransform(T.shape("D", 2.0, 4.0), src, 1.0, 3.0)!!
        assertEquals(120.0, out.base.x, 1e-9); assertEquals(-40.0, out.base.y, 1e-9); assertEquals(2.0, out.base.s, 1e-9)
        assertEquals(30.0, out.base.r, 1e-9); assertEquals(.5, out.base.o, 1e-9)
        assertEquals(10.0, out.ax, 1e-9); assertEquals(5.0, out.ay, 1e-9)
        assertTrue(out.kf.isEmpty())                            // dest belum beranimasi: tidak ada key baru
    }

    @Test fun transformTakesSourceValueAtCopyTimeWhenSourceIsAnimated() {
        val src = T.shape("S", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(2.0, 100.0))))
        val out = pasteTransform(T.shape("D", 0.0, 4.0), src, 1.0, 0.0)!!
        assertEquals(evalProp(src, "x", 1.0), out.base.x, 1e-9)
    }

    @Test fun transformOnAnimatedDestKeysAtPlayheadAndIsBlockedOutside() {
        val src = T.shape("S", 0.0, 4.0).copy(base = Base(x = 120.0))
        val dest = T.shape("D", 2.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0), Kf(1.0, 10.0))))
        assertFalse(transformBlocked(dest, 3.0)); assertTrue(transformBlocked(dest, 20.0))
        val out = pasteTransform(dest, src, 0.0, 3.0)!!
        assertEquals(120.0, out.kf["x"]!!.single { Math.abs(it.t - 1.0) < 1e-6 }.v, 1e-9)
        assertEquals(0.0, out.base.x, 1e-9)                     // klip beranimasi: nilai dasar tidak berubah, key yang berubah
        assertFalse(transformBlocked(T.shape("U", 2.0, 4.0), 20.0))   // klip tanpa key tidak pernah diblokir
    }

    @Test fun transformNeedsPictureClips() {
        val au = T.media("AU", 0.0, 2.0, "audio")
        assertNull(pasteTransform(au, T.shape("S", 0.0, 1.0), 0.0, 0.0))
        assertNull(pasteTransform(T.shape("S", 0.0, 1.0), au, 0.0, 0.0))
    }

    @Test fun keyframesReplaceSameTracksAndSkipPastTheEnd() {
        val src = T.shape("S", 0.0, 8.0).copy(kf = mapOf(
            "x" to listOf(Kf(0.0, 0.0), Kf(2.0, 50.0), Kf(6.0, 90.0)),
            "e:zz:rad" to listOf(Kf(0.0, 1.0)),
        ))
        val dest = T.shape("D", 0.0, 3.0).copy(kf = mapOf("y" to listOf(Kf(1.0, 7.0))))
        assertEquals(3, keyframeCount(src))                     // 0, 2, 6 terlihat di klip 8 dtk; key efek tidak dihitung
        val r = pasteKeyframes(dest, src)!!
        assertEquals(listOf(0.0, 2.0), r.clip.kf["x"]!!.map { it.t })
        assertEquals(2, r.times); assertEquals(1, r.skipped)
        assertEquals(7.0, r.clip.kf["y"]!!.single().v, 1e-9)    // animasi dest yang tidak ada di sumber dibiarkan
        assertFalse(r.clip.kf.keys.any { isEfxKey(it) })
        assertNull(pasteKeyframes(dest, T.shape("N", 0.0, 3.0)))
    }

    @Test fun keyframesSkipPropertiesTheDestCannotAnimate() {
        val src = T.shape("S", 0.0, 4.0).copy(kf = mapOf("ss" to listOf(Kf(0.0, 10.0), Kf(1.0, 20.0))))   // ukuran shape
        assertNull(pasteKeyframes(video("D"), src))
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

    @Test fun keyNearFindsKeyUnderPlayhead() {
        val c = keyed()
        assertEquals(2.0, keyNear(c, 2.01)!!, 1e-9)
        assertNull(keyNear(c, 3.0))
    }
}
