package app.dinduy.splice

import android.os.SystemClock
import androidx.compose.runtime.*
import java.util.UUID
import kotlin.math.abs

class EditorState(initial: Project) {
    var project by mutableStateOf(initial)
    var playhead by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    var pxPerSec by mutableFloatStateOf(90f)
    var undoCount by mutableIntStateOf(0)
    private val undo = ArrayList<Project>()
    private var lastLive = 0L

    val sel get() = project.clips.firstOrNull { it.id == selected }

    fun checkpoint() {
        undo.add(project); if (undo.size > 60) undo.removeAt(0); undoCount = undo.size
    }
    fun undo() {
        if (undo.isEmpty()) return
        project = undo.removeAt(undo.lastIndex); undoCount = undo.size
        if (sel == null) selected = null
    }
    /** Edit beruntun (drag/slider/ketik) digabung jadi satu langkah undo. */
    private fun live(f: () -> Unit) {
        val n = SystemClock.uptimeMillis()
        if (n - lastLive > 600) checkpoint()
        lastLive = n; f()
    }
    fun edit(id: String, f: (Clip) -> Clip) {
        project = project.copy(clips = project.clips.map { if (it.id == id) f(it) else it })
    }
    fun liveEdit(id: String, f: (Clip) -> Clip) = live { edit(id, f) }

    fun freeTrack(min: Int, start: Long, dur: Long, ignore: String? = null): Int {
        var t = min
        while (project.clips.any { it.id != ignore && it.track == t && it.start < start + dur && it.end > start }) t++
        return t
    }

    fun add(c: Clip) {
        checkpoint()
        project = project.copy(clips = project.clips + c); selected = c.id
    }
    fun addText() = add(Clip(kind = Kind.TEXT, track = freeTrack(1, playhead, 3000), start = playhead, dur = 3000, text = "Teks"))
    fun addShape() = add(Clip(kind = Kind.SHAPE, track = freeTrack(1, playhead, 3000), start = playhead, dur = 3000,
        color = 0xFFFF6E40.toInt()))
    fun addMedia(path: String, video: Boolean, srcDur: Long) {
        val d = if (video) srcDur else 3000L
        add(Clip(kind = if (video) Kind.VIDEO else Kind.IMAGE, track = freeTrack(0, playhead, d), start = playhead,
            dur = d, src = path, srcDur = srcDur))
    }

    fun delete() { val c = sel ?: return; checkpoint(); project = project.copy(clips = project.clips - c); selected = null }

    fun duplicate() {
        val c = sel ?: return
        val n = c.copy(id = UUID.randomUUID().toString(), start = c.end, track = freeTrack(c.track, c.end, c.dur))
        add(n)
    }

    fun split() {
        val c = sel ?: return; val t = playhead
        if (t <= c.start + 150 || t >= c.end - 150) return
        checkpoint()
        val l = t - c.start; val at = c.raw(t); val video = c.kind == Kind.VIDEO
        val left = c.copy(dur = l, keys = if (c.keys.isEmpty()) emptyList() else c.keys.filter { it.t < l } + Key(l, at))
        val right = c.copy(
            id = UUID.randomUUID().toString(), start = t, dur = c.dur - l, inMs = if (video) c.inMs + l else c.inMs,
            base = at, intro = Intro.NONE,
            keys = if (c.keys.isEmpty()) emptyList() else listOf(Key(0, at)) + c.keys.filter { it.t > l }.map { it.copy(t = it.t - l) }
        )
        project = project.copy(clips = project.clips.flatMap { if (it.id == c.id) listOf(left, right) else listOf(it) })
        selected = right.id
    }

    /** Ubah transform di posisi playhead. Kalau klip punya keyframe -> otomatis membuat/mengubah keyframe. */
    fun liveXf(id: String, f: (Xf) -> Xf) = liveEdit(id) { c ->
        val local = playhead - c.start
        if (c.keys.isEmpty()) c.copy(base = f(c.base)) else {
            val near = c.keys.firstOrNull { abs(it.t - local) < 50 }
            if (near != null) c.copy(keys = c.keys.map { if (it === near) it.copy(xf = f(it.xf)) else it })
            else c.copy(keys = (c.keys + Key(local, f(c.raw(playhead)))).sortedBy { it.t })
        }
    }

    fun toggleKey() {
        val c = sel ?: return
        if (playhead !in c.start until c.end) return
        checkpoint()
        val local = playhead - c.start
        val near = c.keys.firstOrNull { abs(it.t - local) < 50 }
        edit(c.id) { cl ->
            if (near != null) cl.copy(keys = cl.keys - near)
            else cl.copy(keys = (cl.keys + Key(local, cl.raw(playhead))).sortedBy { it.t })
        }
    }

    /** Magnet ke playhead dan tepi klip lain. */
    fun snap(c: Clip, start: Long, thresholdMs: Long): Long {
        val cands = project.clips.filter { it.id != c.id }.flatMap { listOf(it.start, it.end) } + playhead
        var best = start; var bd = thresholdMs + 1
        for (x in cands) {
            val d1 = abs(x - start); if (d1 < bd) { bd = d1; best = x }
            val d2 = abs(x - (start + c.dur)); if (d2 < bd) { bd = d2; best = x - c.dur }
        }
        return best.coerceAtLeast(0)
    }

    fun move(id: String, start: Long, track: Int): Boolean {
        val c = project.clips.first { it.id == id }
        val s = start.coerceAtLeast(0); val t = track.coerceAtLeast(0)
        if (project.clips.any { it.id != id && it.track == t && it.start < s + c.dur && it.end > s }) return false
        if (s == c.start && t == c.track) return true
        checkpoint(); edit(id) { it.copy(start = s, track = t) }; return true
    }

    /** delta ms: positif = tepi bergeser ke kanan. */
    fun trim(id: String, left: Boolean, delta: Long) {
        val c = project.clips.first { it.id == id }; val video = c.kind == Kind.VIDEO
        val others = project.clips.filter { it.id != id && it.track == c.track }
        if (left) {
            var d = delta.coerceAtLeast(-c.start).coerceAtMost(c.dur - 300)
            if (video) d = d.coerceAtLeast(-c.inMs)
            val prevEnd = others.filter { it.end <= c.start }.maxOfOrNull { it.end } ?: 0L
            d = d.coerceAtLeast(prevEnd - c.start)
            edit(id) { it.copy(start = it.start + d, dur = it.dur - d, inMs = if (video) it.inMs + d else it.inMs,
                keys = it.keys.map { k -> k.copy(t = k.t - d) }) }
        } else {
            var d = delta.coerceAtLeast(-(c.dur - 300))
            if (video) d = d.coerceAtMost(c.srcDur - c.inMs - c.dur)
            val nextStart = others.filter { it.start >= c.end }.minOfOrNull { it.start }
            if (nextStart != null) d = d.coerceAtMost(nextStart - c.end)
            edit(id) { it.copy(dur = it.dur + d) }
        }
    }
}
