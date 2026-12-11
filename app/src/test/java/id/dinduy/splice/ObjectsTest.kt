package id.dinduy.splice

import org.junit.Assert.*
import org.junit.Test

class ObjectsTest {
    private fun two(): Project = T.project(
        T.track("t1", T.shape("A", 1.0, 2.0, x = 100.0)),
        T.track("t2", T.shape("B", 2.0, 3.0, x = -100.0)),
    )

    @Test fun groupNeedsTwoMembers() {
        assertNull(groupObjects(two(), listOf("A"), 0.0))
    }

    @Test fun groupBuildsRelativeChildrenAndWindow() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        assertEquals(1, p.tracks.size)
        val g = p.tracks[0].clips.single()
        assertEquals(gid, g.id); assertTrue(g.isGroup)
        assertEquals(1.0, g.start, 1e-9); assertEquals(4.0, g.dur, 1e-9)
        val kids = g.children.flatMap { it.clips }.associateBy { it.id }
        assertEquals(0.0, kids["A"]!!.start, 1e-9)
        assertEquals(1.0, kids["B"]!!.start, 1e-9)
        assertEquals(2, g.leafCount())
        assertEquals(0.0, g.ax, 1e-9)
    }

    @Test fun leafClipsAreAbsolute() {
        val (p, _) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val leaves = p.leafClips().associateBy { it.id }
        assertEquals(1.0, leaves["A"]!!.start, 1e-9); assertEquals(2.0, leaves["A"]!!.dur, 1e-9)
        assertEquals(2.0, leaves["B"]!!.start, 1e-9); assertEquals(3.0, leaves["B"]!!.dur, 1e-9)
    }

    @Test fun ungroupRestoresPositionsAndTimes() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val (q, ids) = ungroup(p, gid)!!
        assertEquals(setOf("A", "B"), ids.toSet())
        val all = q.tracks.flatMap { it.clips }.associateBy { it.id }
        assertEquals(2, all.size)
        assertEquals(100.0, all["A"]!!.base.x, 1e-6); assertEquals(-100.0, all["B"]!!.base.x, 1e-6)
        assertEquals(1.0, all["A"]!!.start, 1e-9); assertEquals(2.0, all["A"]!!.dur, 1e-9)
        assertEquals(2.0, all["B"]!!.start, 1e-9); assertEquals(3.0, all["B"]!!.dur, 1e-9)
        assertTrue(all.values.none { it.isGroup })
    }

    @Test fun ungroupBakesGroupTranslation() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val moved = p.mapClip(gid) { it.copy(base = it.base.copy(x = 40.0)) }
        val q = ungroup(moved, gid)!!.first
        val all = q.tracks.flatMap { it.clips }.associateBy { it.id }
        assertEquals(140.0, all["A"]!!.base.x, 1e-6)
        assertEquals(-60.0, all["B"]!!.base.x, 1e-6)
    }

    @Test fun ungroupBakesGroupScale() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val scaled = p.mapClip(gid) { it.copy(base = it.base.copy(s = 2.0)) }
        val all = ungroup(scaled, gid)!!.first.tracks.flatMap { it.clips }.associateBy { it.id }
        assertEquals(2.0, all["A"]!!.base.s, 1e-6)
        assertEquals(200.0, all["A"]!!.base.x, 1e-6)
    }

    @Test fun ungroupUnknownIdIsNull() {
        assertNull(ungroup(two(), "nope"))
    }

    @Test fun deleteGroupRemovesChildren() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val q = deleteObjects(p, listOf(gid))
        assertTrue(q.tracks.isEmpty())
        assertTrue(q.leafClips().isEmpty())
    }

    @Test fun deleteChildInsideGroup() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val q = deleteObjects(p, listOf("A"))
        assertEquals(1, q.find(gid)!!.c.leafCount())
        assertNull(q.find("A"))
    }

    @Test fun moveLayerToFrontMakesRowAtTopWhenOverlapping() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 2.0)), T.track("t2", T.shape("B", 0.0, 2.0)))
        val q = moveLayer(p, listOf("B"), "front")
        assertEquals(listOf(listOf("B"), listOf("A")), T.ids(q.tracks))
        assertEquals(1, layerRank(q, "B")); assertEquals(2, layerRank(q, "A"))
    }

    @Test fun duplicateAddsOffsetCopyInFront() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 2.0, x = 10.0)))
        val (q, ids) = duplicateObjects(p, listOf("A"))!!
        assertEquals(2, q.tracks.size)
        val copy = q.find(ids.single())!!.c
        assertNotEquals("A", copy.id)
        assertEquals(46.0, copy.base.x, 1e-9)
        assertEquals(q.tracks[0].clips.single().id, copy.id)
    }

    @Test fun clipDurationHasFloor() {
        val p = T.project(T.track("t1", T.shape("A", 0.0, 2.0)))
        assertEquals(0.2, setClipDuration(p, "A", 0.01).find("A")!!.c.dur, 1e-9)
    }

    @Test fun lockedAndHiddenAreInherited() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val q = setLocked(setHidden(p, listOf(gid), true), listOf(gid), true)
        assertTrue(q.isLockedId("A")); assertTrue(q.isHiddenId("B"))
        assertFalse(p.isLockedId("A"))
    }

    @Test fun legacyGroupsMigrateToGroupClip() {
        val a = T.shape("A", 0.0, 2.0).copy(gid = "g1")
        val b = T.shape("B", 1.0, 2.0).copy(gid = "g1")
        val old = T.project(T.track("t1", a), T.track("t2", b)).copy(groups = listOf(Grp("g1", "G")))
        assertTrue(needsMigration(old))
        val p = migrateLegacyGroups(old)
        assertFalse(needsMigration(p))
        val g = p.tracks.flatMap { it.clips }.single()
        assertTrue(g.isGroup); assertEquals("g1", g.id); assertEquals(2, g.leafCount())
    }

    @Test fun scopeTimeRoundTrips() {
        val (p, gid) = groupObjects(two(), listOf("A", "B"), 0.0)!!
        val tc = scopeTime(p, listOf(gid), 3.0)
        assertEquals(3.0, scopeToGlobal(p, listOf(gid), tc), 1e-9)
    }
}
