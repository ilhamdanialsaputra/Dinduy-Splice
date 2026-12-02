package app.dinduy.splice

import androidx.compose.animation.core.CubicBezierEasing
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val CW = 1080
const val CH = 1920
const val INTRO_MS = 600L

enum class Kind { VIDEO, IMAGE, TEXT, SHAPE }

enum class Intro(val label: String) {
    NONE("Tanpa"), SLIDE_L("Geser kiri"), SLIDE_R("Geser kanan"),
    RISE("Naik"), POP("Pop"), SPIN("Putar"), ZOOM("Zoom")
}

object Ease {
    val presets = listOf(
        "Lurus" to listOf(0f, 0f, 1f, 1f),
        "Lembut" to listOf(0.4f, 0f, 0.2f, 1f),
        "Masuk" to listOf(0.5f, 0f, 1f, 1f),
        "Keluar" to listOf(0f, 0f, 0.2f, 1f),
        "Mantul" to listOf(0.3f, 1.6f, 0.6f, 1f),
        "Tarik" to listOf(0.6f, -0.5f, 0.7f, 1f),
    )
    fun at(c: List<Float>, f: Float): Float = CubicBezierEasing(c[0], c[1], c[2], c[3]).transform(f)
}

/** x,y: -1..1 (setengah kanvas), s: skala, r: derajat, a: opasitas */
data class Xf(val x: Float = 0f, val y: Float = 0f, val s: Float = 1f, val r: Float = 0f, val a: Float = 1f)

private fun mix(a: Xf, b: Xf, f: Float) = Xf(
    a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.s + (b.s - a.s) * f,
    a.r + (b.r - a.r) * f, a.a + (b.a - a.a) * f
)

/** t relatif terhadap awal klip. ease berlaku untuk segmen dari key ini ke key berikutnya. */
data class Key(val t: Long, val xf: Xf, val ease: List<Float> = Ease.presets[1].second)

private fun back(p: Float): Float {
    val c1 = 1.70158f; val c3 = c1 + 1f; val q = p - 1f
    return 1f + c3 * q * q * q + c1 * q * q
}

data class Clip(
    val id: String = UUID.randomUUID().toString(),
    val kind: Kind,
    val track: Int,
    val start: Long,
    val dur: Long,
    val src: String = "",
    val inMs: Long = 0,
    val srcDur: Long = 0,
    val text: String = "Teks",
    val color: Int = 0xFFFFFFFF.toInt(),
    val shape: Int = 0,
    val base: Xf = Xf(),
    val keys: List<Key> = emptyList(),
    val intro: Intro = Intro.NONE,
) {
    val end get() = start + dur

    /** Nilai tanpa animasi intro (dipakai saat edit). */
    fun raw(t: Long): Xf {
        if (keys.isEmpty()) return base
        val l = t - start
        if (l <= keys.first().t) return keys.first().xf
        if (l >= keys.last().t) return keys.last().xf
        val i = keys.indexOfLast { it.t <= l }
        val a = keys[i]; val b = keys[i + 1]
        val f = (l - a.t).toFloat() / (b.t - a.t).toFloat()
        return mix(a.xf, b.xf, Ease.at(a.ease, f))
    }

    /** Nilai final (keyframe + intro). Dipakai preview dan ekspor agar identik. */
    fun at(t: Long): Xf {
        val local = (t - start).coerceIn(0L, dur)
        var v = raw(t)
        if (intro != Intro.NONE && local < INTRO_MS) {
            val p = local / INTRO_MS.toFloat()
            val e = back(p); val o = 1f - e
            v = when (intro) {
                Intro.SLIDE_L -> v.copy(x = v.x - 1.6f * o)
                Intro.SLIDE_R -> v.copy(x = v.x + 1.6f * o)
                Intro.RISE -> v.copy(y = v.y + 1.6f * o)
                Intro.POP -> v.copy(s = v.s * e, a = v.a * minOf(1f, p * 5f))
                Intro.SPIN -> v.copy(r = v.r - 270f * o, s = v.s * e)
                Intro.ZOOM -> v.copy(s = v.s * (0.2f + 0.8f * e), a = v.a * minOf(1f, p * 4f))
                Intro.NONE -> v
            }
        }
        return v
    }
}

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val clips: List<Clip> = emptyList(),
    val modified: Long = System.currentTimeMillis(),
) {
    val dur get() = clips.maxOfOrNull { it.end } ?: 0L
    val lanes get() = maxOf(2, (clips.maxOfOrNull { it.track } ?: -1) + 2)

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("modified", modified)
        .put("clips", JSONArray().apply { clips.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Project {
            val arr = o.getJSONArray("clips")
            return Project(o.getString("id"), o.getString("name"),
                (0 until arr.length()).map { clipOf(arr.getJSONObject(it)) }, o.optLong("modified"))
        }
    }
}

private fun Xf.toJson() = JSONArray(listOf(x, y, s, r, a).map { it.toDouble() })
private fun xfOf(a: JSONArray) = Xf(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(),
    a.getDouble(2).toFloat(), a.getDouble(3).toFloat(), a.getDouble(4).toFloat())

private fun Clip.toJson() = JSONObject()
    .put("id", id).put("kind", kind.name).put("track", track).put("start", start).put("dur", dur)
    .put("src", src).put("inMs", inMs).put("srcDur", srcDur).put("text", text)
    .put("color", color).put("shape", shape).put("base", base.toJson()).put("intro", intro.name)
    .put("keys", JSONArray().apply {
        keys.forEach {
            put(JSONObject().put("t", it.t).put("xf", it.xf.toJson())
                .put("e", JSONArray(it.ease.map { e -> e.toDouble() })))
        }
    })

private fun clipOf(o: JSONObject): Clip {
    val ks = o.getJSONArray("keys")
    return Clip(
        id = o.getString("id"), kind = Kind.valueOf(o.getString("kind")), track = o.getInt("track"),
        start = o.getLong("start"), dur = o.getLong("dur"), src = o.getString("src"),
        inMs = o.getLong("inMs"), srcDur = o.getLong("srcDur"), text = o.getString("text"),
        color = o.getInt("color"), shape = o.getInt("shape"), base = xfOf(o.getJSONArray("base")),
        intro = Intro.valueOf(o.getString("intro")),
        keys = (0 until ks.length()).map {
            val k = ks.getJSONObject(it); val e = k.getJSONArray("e")
            Key(k.getLong("t"), xfOf(k.getJSONArray("xf")), (0 until 4).map { i -> e.getDouble(i).toFloat() })
        }
    )
}
