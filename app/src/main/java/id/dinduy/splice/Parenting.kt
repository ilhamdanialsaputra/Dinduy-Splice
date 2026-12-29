package id.dinduy.splice

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import kotlinx.serialization.Serializable
import kotlin.math.*

/** Tautan ke parent. x,y,s,r = pose parent saat ditautkan, sehingga anak tidak melompat. */
@Serializable data class ParentLink(val id: String, val x: Double, val y: Double, val s: Double, val r: Double)

private fun find(rows: List<Track>, id: String) = rows.firstNotNullOfOrNull { t -> t.clips.firstOrNull { it.id == id } }

/** Ukuran kanvas dan fps: diisi saat RENDER supaya gerak prosedural parent (dock Motion, Oscillate, Swing...) ikut diwarisi anak. */
class ParentMotion(val cw: Double, val ch: Double, val fps: Int)

/**
 * Pose dunia klip pada waktu timeline t, termasuk seluruh rantai parent. [q] = pose klip itu sendiri.
 * [live] null = hanya keyframe (dipakai saat menautkan dan mengonversi geseran jari, supaya guncangan sesaat tidak ikut terekam).
 */
fun parented(rows: List<Track>, c: Clip, t: Double, q: Props = anchorFold(c, propsAt(c, (t - c.start).coerceIn(0.0, c.dur))),
             seen: Set<String> = emptySet(), live: ParentMotion? = null): Props {
    val l = c.par ?: return q
    val p = find(rows, l.id) ?: return q
    if (p.id in seen || p.id == c.id) return q
    val ptl = (t - p.start).coerceIn(0.0, p.dur)
    var own = anchorFold(p, propsAt(p, ptl))
    if (live != null) own = applyPose(own, procPose(p, animTimeIn(rows, p, t), live.cw, live.ch, live.fps))
    val w = parented(rows, p, t, own, seen + c.id, live)
    val k = w.s / l.s.coerceAtLeast(1e-6); val a = Math.toRadians(w.r - l.r)
    val dx = q.x - l.x; val dy = q.y - l.y
    return q.copy(x = w.x + (dx * cos(a) - dy * sin(a)) * k, y = w.y + (dx * sin(a) + dy * cos(a)) * k, s = q.s * k, r = q.r + w.r - l.r)
}

/** true bila `id` adalah c sendiri atau salah satu leluhurnya (dipakai mencegah loop). */
private fun descends(rows: List<Track>, c: Clip, id: String): Boolean {
    var n: Clip? = c; val seen = HashSet<String>()
    while (n != null && seen.add(n.id)) { if (n.id == id) return true; n = n.par?.let { find(rows, it.id) } }
    return false
}

/** Baris dan waktu pada level tempat klip `id` berada (menembus group). */
private fun levelOf(rows: List<Track>, id: String, t: Double): Pair<List<Track>, Double>? {
    if (find(rows, id) != null) return rows to t
    for (tr in rows) for (g in tr.clips) if (g.isGroup) levelOf(g.children, id, t - g.start + g.inn)?.let { return it }
    return null
}

/** Ubah geseran di kanvas jadi geseran properti anak (kebalikan rotasi & skala dari parent). */
fun parentDelta(p: Project, id: String, t: Double, d: Pair<Double, Double>): Pair<Double, Double> {
    val (rows, tau) = levelOf(p.tracks, id, t) ?: return d
    val c = find(rows, id) ?: return d
    val l = c.par ?: return d
    val w = parented(rows, find(rows, l.id) ?: return d, tau)
    val k = (w.s / l.s.coerceAtLeast(1e-6)).coerceAtLeast(1e-6); val a = Math.toRadians(l.r - w.r)
    return (d.first * cos(a) - d.second * sin(a)) / k to (d.first * sin(a) + d.second * cos(a)) / k
}

@Composable
fun ParentTool(ed: EditorState, c: Clip) {
    var open by remember { mutableStateOf(false) }
    Box {
        DockTool(Sym.AccountTree, "Parent") { open = true }
        DropdownMenu(open, { open = false }) {
            val (rows, t) = levelOf(ed.project.tracks, c.id, ed.t) ?: return@DropdownMenu
            fun set(l: ParentLink?) { ed.modify(c.id) { it.copy(par = l) }; open = false }
            // null object = induk kosong: tambahkan gerak / efek di sana, semua anaknya ikut
            if (c.par == null) DropdownMenuItem({ Text("New null object") }, { ed.parentToNull(c.id); open = false })
            // lepas: anak kembali ke pose miliknya sendiri
            if (c.par != null) DropdownMenuItem({ Text("Unparent") }, { set(null) })
            val list = rows.flatMap { it.clips }.filter { !it.isAudioOnly && !it.isGroup && !descends(rows, it, c.id) }
            if (list.isEmpty()) DropdownMenuItem({ Text("No other layers") }, {}, enabled = false)
            list.forEach { p ->
                DropdownMenuItem({ Text((if (c.par?.id == p.id) "✓ " else "") + p.name, maxLines = 1) }, {
                    val w = parented(rows, p, t); set(ParentLink(p.id, w.x, w.y, w.s, w.r))
                })
            }
        }
    }
}
