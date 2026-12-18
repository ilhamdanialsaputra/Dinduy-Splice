package id.dinduy.splice

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

/** Easing bawaan tidak ditulis (JSON proyek lebih kecil), tapi data lama dengan ease lengkap tetap terbaca. */
class KfJsonTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun defaultEaseIsNotWritten() {
        val s = json.encodeToString(Kf.serializer(), Kf(1.0, 2.0))
        assertFalse(s, s.contains("ease"))
        assertEquals(Kf(1.0, 2.0), json.decodeFromString(Kf.serializer(), s))
    }

    @Test fun customEaseRoundTrips() {
        val k = Kf(1.0, 2.0, Ease("hold"))
        val s = json.encodeToString(Kf.serializer(), k)
        assertTrue(s, s.contains("ease"))
        assertEquals(k, json.decodeFromString(Kf.serializer(), s))
    }

    @Test fun oldJsonWithFullEaseStillDecodes() {
        val old = """{"t":1.0,"v":2.0,"ease":{"t":"bezier","p":[0.42,0.0,0.58,1.0],"z":0.45}}"""
        val k = json.decodeFromString(Kf.serializer(), old)
        assertEquals(1.0, k.t, 0.0); assertEquals(2.0, k.v, 0.0); assertEquals("bezier", k.ease.t)
    }
}
