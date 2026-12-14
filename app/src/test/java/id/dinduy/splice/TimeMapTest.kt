package id.dinduy.splice

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** Fase 3: reverse, freeze frame, speed ramp. Semua logika murni di TimeMap.kt. */
class TimeMapTest {
    private fun vid(id: String = "v", start: Double = 0.0, dur: Double = 4.0, inn: Double = 0.0, speed: Double = 1.0, src: Double = 20.0): Clip =
        Clip(id, "media", id, start, dur, inn = inn, speed = speed, m = MediaRef("video", srcDur = src))

    private val ramp = listOf(RampPt(0.0, 4.0), RampPt(5.0, .5), RampPt(10.0, 4.0))

    @Test fun legacyClipsKeepOldFormula() {
        val c = vid(start = 1.0, dur = 4.0, inn = 2.0, speed = 2.0)
        assertFalse(c.tmOn)
        assertEquals(4.0, clipSrcAt(c, 1.0), 1e-12)
        assertEquals(10.0, clipSrcEnd(c), 1e-12)
        assertEquals(9.0, maxDurOf(c), 1e-12)
        assertEquals(5.0, slackTail(c), 1e-12)
        assertEquals(1.0, slackHead(c), 1e-12)
        assertEquals(2.0 + 3.0 * 2.0, headInn(c, 3.0), 1e-12)
        val (l, r) = splitInns(c, 1.5)
        assertEquals(2.0, l, 1e-12); assertEquals(5.0, r, 1e-12)
    }

    @Test fun normDropsDefaults() {
        assertNull(TimeSpec().norm())
        assertNull((null as TimeSpec?).norm())
        assertNotNull(TimeSpec(rev = true).norm())
        assertNotNull(TimeSpec(frz = true).norm())
        assertNotNull(TimeSpec(ramp = ramp).norm())
    }

    @Test fun reverseConstantSpeed() {
        val c = vid(dur = 4.0, inn = 2.0).copy(tm = TimeSpec(rev = true))
        assertTrue(c.isReversed)
        assertEquals(6.0, clipSrcAt(c, 0.0), 1e-9)
        assertEquals(5.0, clipSrcAt(c, 1.0), 1e-9)
        assertEquals(2.0, clipSrcAt(c, 4.0), 1e-9)
        assertEquals(6.0, clipSrcEnd(c), 1e-9)
        // memanjang di ekor = jendela tumbuh ke awal sumber; di kepala = ke akhir sumber
        assertEquals(2.0, slackTail(c), 1e-9)
        assertEquals(14.0, slackHead(c), 1e-9)
        assertEquals(2.0, headInn(c, 1.0), 1e-9)   // kepala dipotong: a tetap
        assertEquals(1.0, tailInn(c, 5.0), 1e-9)   // ekor +1 dtk: a turun 1
        assertEquals(3.0, tailInn(c, 3.0), 1e-9)   // ekor -1 dtk: a naik 1
    }

    @Test fun reverseSpeedTwo() {
        val c = vid(dur = 3.0, inn = 4.0, speed = 2.0).copy(tm = TimeSpec(rev = true))
        assertEquals(10.0, clipSrcAt(c, 0.0), 1e-9)
        assertEquals(8.0, clipSrcAt(c, 1.0), 1e-9)
        assertEquals(4.0, clipSrcAt(c, 3.0), 1e-9)
    }

    @Test fun flatRampEqualsConstantSpeed() {
        val base = vid(dur = 10.0, inn = 0.0)
        val c = withRamp(base, listOf(RampPt(0.0, 2.0), RampPt(10.0, 2.0)))
        assertTrue(c.hasRamp)
        assertEquals(5.0, c.dur, 1e-3)
        assertEquals(5.0, clipSrcAt(c, 2.5), 1e-3)
        assertEquals(10.0, clipSrcEnd(c), 1e-2)
    }

    @Test fun retimeKeepsSourceWindow() {
        val c = vid(dur = 10.0, inn = 3.0)
        val f = retime(c, 2.0, null)
        assertEquals(5.0, f.dur, 1e-9); assertEquals(3.0, f.inn, 1e-12); assertEquals(13.0, clipSrcEnd(f), 1e-9)
        val capped = retime(c, 2.0, null, lim = 2.0)
        assertEquals(2.0, capped.dur, 1e-9)
        val r = setReverse(c, true)
        assertTrue(r.isReversed); assertEquals(10.0, r.dur, 1e-9); assertEquals(3.0, r.inn, 1e-12)
        val back = setReverse(r, false)
        assertNull(back.tm)
    }

    @Test fun rampBoundedAndSmooth() {
        val c = withRamp(vid(dur = 10.0), ramp)
        var lo = 1e9; var hi = 0.0
        var s = 0.0
        while (s <= 10.0) { val v = clipSpeedAt(c, s); lo = minOf(lo, v); hi = maxOf(hi, v); s += .05 }
        assertTrue("min $lo", lo >= .5 - 1e-6)
        assertTrue("max $hi", hi <= 4.0 + 1e-6)
        assertEquals(4.0, clipSpeedAt(c, 0.0), 1e-9)
        assertEquals(.5, clipSpeedAt(c, 5.0), 1e-9)
        // durasi = integral 1/v: lebih panjang dari 10/4 dan lebih pendek dari 10/.5
        assertTrue(c.dur > 2.5 && c.dur < 20.0)
    }

    @Test fun rampIsMonotoneAndInvertible() {
        val c = withRamp(vid(dur = 10.0), ramp)
        var prev = -1.0
        var tl = 0.0
        while (tl <= c.dur) { val s = clipSrcAt(c, tl); assertTrue("tl=$tl", s >= prev - 1e-9); prev = s; tl += c.dur / 200 }
        assertEquals(0.0, clipSrcAt(c, 0.0), 1e-9)
        assertEquals(clipSrcEnd(c), clipSrcAt(c, c.dur), 1e-6)
    }

    private fun assertContinuous(c: Clip, cut: Double) {
        val (li, ri) = splitInns(c, cut)
        val left = c.copy(inn = li, dur = cut); val right = c.copy(inn = ri, dur = c.dur - cut)
        assertEquals("kepala kiri", clipSrcAt(c, 0.0), clipSrcAt(left, 0.0), 1e-6)
        assertEquals("sambungan", clipSrcAt(left, cut), clipSrcAt(right, 0.0), 1e-6)
        assertEquals("ekor kanan", clipSrcAt(c, c.dur), clipSrcAt(right, c.dur - cut), 1e-6)
        assertEquals("titik tengah kiri", clipSrcAt(c, cut / 2), clipSrcAt(left, cut / 2), 1e-6)
        assertEquals("titik tengah kanan", clipSrcAt(c, cut + (c.dur - cut) / 2), clipSrcAt(right, (c.dur - cut) / 2), 1e-6)
    }

    @Test fun splitIsContinuousForwardReverseAndRamp() {
        val plain = vid(dur = 6.0, inn = 1.0, speed = 1.5)
        assertContinuous(plain, 2.2)
        assertContinuous(plain.copy(tm = TimeSpec(rev = true)), 2.2)
        val ramped = withRamp(vid(dur = 9.0, inn = 1.0), ramp.map { RampPt(it.s + 1.0, it.v) })
        assertContinuous(ramped, ramped.dur * .37)
        assertContinuous(ramped.copy(tm = ramped.tm!!.copy(rev = true)), ramped.dur * .61)
    }

    @Test fun windowInnForGroupClipping() {
        val c = vid(dur = 6.0, inn = 1.0, speed = 2.0)
        assertEquals(1.0 + 1.5 * 2.0, windowInn(c, 1.5, 3.0), 1e-9)   // klip lama: kepala dipotong
        val r = c.copy(tm = TimeSpec(rev = true))
        assertEquals(1.0, windowInn(r, 1.5, 4.5), 1e-9)               // mundur: kepala dipotong, ekor utuh -> a tetap
        // mundur: ekor dipotong 1 dtk -> a naik sebesar 1 dtk * speed
        assertEquals(1.0 + 1.0 * 2.0, windowInn(r, 0.0, 5.0), 1e-9)
    }

    @Test fun freezeInMiddleSplitsAndRipples() {
        val a = vid("a", 0.0, 6.0)
        val after = vid("z", 8.0, 2.0)
        val p = T.project(T.track("t1", a, after))
        val (q, fid) = freezeClipAt(p, 2.5, "a")!!
        val cl = q.tracks[0].clips
        assertEquals(4, cl.size)
        assertEquals(listOf(0.0, 2.5, 4.5, 10.0), cl.map { it.start })
        assertEquals(2.5, cl[0].dur, 1e-9); assertEquals(FREEZE_DUR, cl[1].dur, 1e-9); assertEquals(3.5, cl[2].dur, 1e-9)
        val fz = cl[1]
        assertEquals(fid, fz.id); assertTrue(fz.isFrozen); assertTrue(fz.au.mute)
        assertEquals(2.5, fz.inn, 1e-9)
        assertEquals(2.5, clipSrcAt(fz, 1.0), 1e-9)
        assertEquals(2.5, cl[2].inn, 1e-9)   // belahan kanan lanjut dari frame yang sama
        assertEquals("z", cl[3].id)
    }

    @Test fun freezeAtHeadAndTail() {
        val a = vid("a", 1.0, 4.0, inn = 3.0)
        val p = T.project(T.track("t1", a))
        val head = freezeClipAt(p, 1.0, "a")!!.first.tracks[0].clips
        assertEquals(2, head.size)
        assertTrue(head[0].isFrozen); assertEquals(1.0, head[0].start, 1e-9); assertEquals(3.0, head[0].inn, 1e-9)
        assertEquals("a", head[1].id); assertEquals(1.0 + FREEZE_DUR, head[1].start, 1e-9)
        val tail = freezeClipAt(p, 5.0, "a")!!.first.tracks[0].clips
        assertEquals(2, tail.size)
        assertEquals("a", tail[0].id); assertTrue(tail[1].isFrozen); assertEquals(5.0, tail[1].start, 1e-9)
        assertEquals(7.0, tail[1].inn, 1e-9)
    }

    @Test fun freezeRejectsWrongClips() {
        val img = Clip("i", "media", "i", 0.0, 3.0, m = MediaRef("image"))
        assertNull(freezeClipAt(T.project(T.track("t", img)), 1.0, "i"))
        val v = vid("a", 0.0, 4.0)
        assertNull(freezeClipAt(T.project(T.track("t", v)), 9.0, "a"))
        assertNull(freezeClipAt(T.project(T.track("t", v)), 1.0, "nope"))
        val once = freezeClipAt(T.project(T.track("t", v)), 1.0, "a")!!
        assertNull(freezeClipAt(once.first, 2.0, once.second))   // klip beku tidak dibekukan lagi
    }

    @Test fun freezeBakesKeyframedValues() {
        val a = vid("a", 0.0, 4.0).copy(kf = mapOf("x" to listOf(Kf(0.0, 0.0, Ease("bezier", listOf(0.0, 0.0, 1.0, 1.0))), Kf(4.0, 100.0))))
        val (q, fid) = freezeClipAt(T.project(T.track("t", a)), 2.0, "a")!!
        val fz = q.find(fid)!!.c
        assertTrue(fz.kf.isEmpty())
        assertEquals(50.0, fz.base.x, 1e-3)
    }

    @Test fun trimExtensionOfFrozenClipIsFree() {
        val f = vid(dur = 2.0, inn = 5.0).copy(tm = TimeSpec(frz = true))
        assertEquals(5.0, clipSrcAt(f, 1.5), 1e-12)
        assertEquals(5.0, headInn(f, -3.0), 1e-12)
        assertEquals(5.0, tailInn(f, 9.0), 1e-12)
        assertEquals(3600.0, slackTail(f), 1e-9)
        assertTrue(slackHead(f).isInfinite())
    }

    @Test fun timeSpecSurvivesJsonAndOldJsonStillLoads() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val c = vid().copy(tm = TimeSpec(rev = true, ramp = ramp))
        val back = json.decodeFromString(Clip.serializer(), json.encodeToString(Clip.serializer(), c))
        assertEquals(c, back)
        assertEquals(c.tm, back.tm)
        val old = json.decodeFromString(Clip.serializer(), """{"id":"a","type":"media","name":"n","start":0.0,"dur":1.0}""")
        assertNull(old.tm)
        assertFalse(old.tmOn)
    }

    @Test fun maxDurTracksSourceLength() {
        val c = withRamp(vid(dur = 5.0, inn = 0.0, src = 20.0), listOf(RampPt(0.0, 2.0), RampPt(20.0, 2.0)))
        assertEquals(10.0, maxDurOf(c), .05)   // 20 dtk sumber / 2x
        val r = c.copy(tm = c.tm!!.copy(rev = true))
        assertTrue(abs(maxDurOf(r) - (r.dur + slackTail(r))) < 1e-9)
    }
}
