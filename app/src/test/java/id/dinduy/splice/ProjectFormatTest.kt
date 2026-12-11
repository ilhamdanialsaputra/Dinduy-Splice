package id.dinduy.splice

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Proyek lama harus tetap terbaca: field baru selalu punya default. */
class ProjectFormatTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun minimalOldProjectDecodes() {
        val p = json.decodeFromString<Project>("""{"id":"p","name":"n","canvas":{"w":1000,"h":562,"rid":"16:9","rw":16,"rh":9},"ts":1}""")
        assertEquals(30, p.fps); assertTrue(p.tracks.isEmpty()); assertTrue(p.markers.isEmpty())
    }

    @Test fun minimalOldClipDecodesWithDefaults() {
        val c = json.decodeFromString<Clip>("""{"id":"c","type":"shape","name":"S","start":0,"dur":1}""")
        assertEquals(1.0, c.base.s, 1e-9); assertNull(c.fx); assertEquals(1.0, c.speed, 1e-9)
    }

    @Test fun roundTripKeepsEverything() {
        val (g, _) = groupObjects(
            T.project(T.track("t1", T.shape("A", 0.0, 2.0)), T.track("t2", T.media("B", 0.0, 2.0).fxMap { it.copy(mk = it.mk.copy(kind = "rect")) })),
            listOf("A", "B"), 0.0)!!
        val back = json.decodeFromString<Project>(json.encodeToString(Project.serializer(), g))
        assertEquals(g, back)
    }
}
