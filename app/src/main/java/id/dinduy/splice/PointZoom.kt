package id.dinduy.splice

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/* Kontrol jari untuk SEMUA editor titik: zoom + geser tampilan stage, kaca pembesar, alat (Move / Add / Delete) dan gembok.
 * Aturan gestur & hit-test ada di PointEdit.kt. Editor titik baru: panggil pointZoom() saat jari kedua turun (awaitIntent -> Zoom),
 * isi PointView.loupe saat menyeret, dan daftarkan di pointOps(). */
object PointView {
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var loupe by mutableStateOf(Offset.Unspecified)
    var vw = 0f; var vh = 0f
    /** Dipanggil SEKARANG (di thread gestur) tiap zoom / geser berubah: StageView mendorong geometri baru ke mesin GL saat itu juga,
     *  jadi kanvas GL dan overlay titik / garis (yang membaca zoom + pan langsung saat menggambar) berganti di frame yang sama, tidak tertinggal. */
    var onView: (() -> Unit)? = null
    /** jari memegang zoom (true) / dilepas (false): mesin menahan raster ulang shape / teks selama true */
    var onBusy: ((Boolean) -> Unit)? = null
    /** alat aktif + gembok titik terpilih (lihat PointEdit.kt); hanya hidup selama satu sesi edit titik */
    var tool by mutableStateOf(PtTool.Idle)
    var locked by mutableStateOf(false)
    fun reset() { zoom = 1f; pan = Offset.Zero; loupe = Offset.Unspecified; onView?.invoke() }
    /** sesi edit titik baru / berakhir: tampilan, alat, dan gembok kembali ke awal. Awalnya SEMUA alat mati (Idle): user memilih sendiri Move / Add / Delete.
     *  Editor dengan satu alat saja (warp: hanya Move) tidak punya pilihan, jadi memulai dengan alat itu. */
    fun newSession(start: PtTool = PtTool.Idle) { reset(); tool = start; locked = false }
    /** geser tampilan sebesar [d] px (hanya bermakna saat zoom > 1) */
    fun panBy(d: Offset) {
        val mx = vw / 2 * (zoom - 1f); val my = vh / 2 * (zoom - 1f)
        pan = Offset((pan.x + d.x).coerceIn(-mx, mx), (pan.y + d.y).coerceIn(-my, my))
        onView?.invoke()
    }
    /** hanya tampilan yang berubah, proyek tidak disentuh */
    fun geo(g: StageGeo, w: Float, h: Float): StageGeo {
        vw = w; vh = h
        val z = zoom; val p = pan
        return if (z == 1f && p == Offset.Zero) g else StageGeo(g.k * z, w / 2 + (g.cx - w / 2) * z + p.x, h / 2 + (g.cy - h / 2) * z + p.y)
    }
}

/** Dua jari: cubit = zoom (1x-8x) di titik cubitan, geser = pindah tampilan. Selesai saat semua jari diangkat. */
internal suspend fun AwaitPointerEventScope.pointZoom() {
    PointView.loupe = Offset.Unspecified
    var prevMid = Offset.Unspecified; var prevD = 1f
    PointView.onBusy?.invoke(true)
    try {
        while (true) {
            val ev = awaitPointerEvent(); val p = ev.changes.filter { it.pressed }
            ev.changes.forEach { it.consume() }
            if (p.isEmpty()) break
            if (p.size < 2) { prevMid = Offset.Unspecified; continue }
            val mid = (p[0].position + p[1].position) / 2f
            val d = (p[0].position - p[1].position).getDistance().coerceAtLeast(1f)
            if (prevMid.isSpecified) {
                val z0 = PointView.zoom; val z = (z0 * d / prevD).coerceIn(1f, 8f)
                val c = Offset(PointView.vw / 2, PointView.vh / 2)
                val n = mid - c - (prevMid - c - PointView.pan) * (z / z0)
                val mx = c.x * (z - 1f); val my = c.y * (z - 1f)
                PointView.zoom = z; PointView.pan = Offset(n.x.coerceIn(-mx, mx), n.y.coerceIn(-my, my))
                PointView.onView?.invoke()
            }
            prevMid = mid; prevD = d
        }
    } finally { PointView.onBusy?.invoke(false) }
}

/** Kaca pembesar bawaan Android di kanan atas (pindah ke kiri bila jari ada di bawahnya). [y] negatif = di atas komponen. */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.pointLoupe(y: Float = 66f, at: () -> Offset): Modifier = composed {
    var w by remember { mutableIntStateOf(0) }
    onSizeChanged { w = it.width }.magnifier(
        sourceCenter = { at() },
        magnifierCenter = {
            val o = at(); val r = 64.dp.toPx()
            val under = o.isSpecified && o.x > w - 2 * r && o.y < y.dp.toPx() + r
            Offset(if (under) r else w - r, y.dp.toPx())
        },
        zoom = 2.2f, size = DpSize(112.dp, 112.dp), cornerRadius = 56.dp,
    )
}
