package id.dinduy.splice

import androidx.compose.foundation.layout.*
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

/* =====================================================================================
 * PointEdit.kt — otak BERSAMA semua editor titik (shape, garis teks, mask pen, warp, dan yang nanti ditambah).
 *
 * Prinsip: satu sentuhan hanya boleh berarti SATU hal, dan keputusannya diambil SEBELUM ada yang ditulis ke proyek.
 *  - Alat saling meniadakan (PtTool): Move hanya menggeser, Add hanya menambah, Delete hanya menghapus.
 *  - Jari turun = belum terjadi apa-apa. Baru setelah jelas (lepas = ketuk, lewat slop = geser, jari kedua = zoom) aksinya jalan.
 *  - Gembok (PointView.locked): hanya titik terpilih yang hidup; geser di MANA PUN di stage menggerakkan titik itu secara relatif
 *    (jari tidak menutupi titik, pelan = halus, cepat = jauh), searah layar walau layer diputar / diskala.
 *  - Satu aksi = satu langkah undo (commit di ujung aksi).
 *
 * Editor titik baru: buat PointOps di pointOps(), panggil awaitIntent() / dragUntilUp() di gestur, pakai pickPoint() untuk hit-test.
 * ===================================================================================== */

/** Alat jari. Saling meniadakan, jadi ketukan tidak pernah bentrok dengan geseran. */
enum class PtTool { Move, Add, Delete, Idle }

/* ---------------- hit-test (murni, tanpa Compose: bisa diuji) ---------------- */

/** kind: 0 = tidak kena apa-apa, 1 = titik, 2 = gagang keluar, 3 = gagang masuk. */
internal class PtHit(val kind: Int, val idx: Int)
internal val PT_NONE = PtHit(0, -1)

/**
 * Apa yang dipegang jari di (px, py). Satuan = px layar.
 *  [xs]/[ys] posisi layar semua titik. [sel] titik terpilih (-1 = tidak ada); gagangnya ([hox],[hoy]) keluar dan ([hix],[hiy]) masuk, NaN = tak ada.
 *  Aturan:
 *   1. Gagang yang jaraknya < [minHandle] dari titiknya (dempet) TIDAK bisa dipegang: titik menang. Zoom dulu untuk menariknya keluar.
 *   2. Selain itu pemenang = yang terdekat; titik diberi bobot .8 supaya menang di wilayah abu-abu, dan titik terpilih sedikit lebih.
 *   3. [locked]: hanya titik terpilih + gagangnya yang dihitung, radius dilebarkan 1.5x.
 */
internal fun pickPoint(
    px: Float, py: Float, xs: FloatArray, ys: FloatArray, sel: Int,
    hox: Float, hoy: Float, hix: Float, hiy: Float, r: Float, minHandle: Float, locked: Boolean,
): PtHit {
    val rr = if (locked) r * 1.5f else r
    var best = PT_NONE; var bs = Float.MAX_VALUE
    for (i in xs.indices) {
        if (locked && i != sel) continue
        val d = hypot(xs[i] - px, ys[i] - py); if (d > rr) continue
        val s = d * .8f - (if (i == sel) 3f else 0f)
        if (s < bs) { bs = s; best = PtHit(1, i) }
    }
    if (sel in xs.indices) {
        val nx = xs[sel]; val ny = ys[sel]
        if (!hox.isNaN() && hypot(hox - nx, hoy - ny) >= minHandle) { val d = hypot(hox - px, hoy - py); if (d <= rr && d < bs) { bs = d; best = PtHit(2, sel) } }
        if (!hix.isNaN() && hypot(hix - nx, hiy - ny) >= minHandle) { val d = hypot(hix - px, hiy - py); if (d <= rr && d < bs) { bs = d; best = PtHit(3, sel) } }
    }
    return best
}

/** Gain geser relatif mode gembok. [v] = kecepatan jari (dp/detik): diam / pelan = .3x (halus), >= 600 dp/s = 1x (jauh). Mulus (smoothstep). */
internal fun nudgeGain(v: Float): Float {
    val t = ((v - 40f) / 560f).coerceIn(0f, 1f)
    return .3f + .7f * t * t * (3f - 2f * t)
}

/* ---------------- arbitrase gestur ---------------- */

internal enum class Intent { Tap, Drag, Zoom, Gone }
internal class IntentResult(val intent: Intent, val ch: PointerInputChange?)

/**
 * Tunggu sampai jelas apa mau jari ini, TANPA menulis apa pun:
 *  lepas sebelum melewati [slop] = Tap; melewati [slop] = Drag (ch = perubahan yang melewatinya); jari kedua turun sebelum itu = Zoom.
 */
internal suspend fun AwaitPointerEventScope.awaitIntent(down: PointerInputChange, slop: Float): IntentResult {
    while (true) {
        val ev = awaitPointerEvent()
        if (ev.changes.count { it.pressed } >= 2) { ev.changes.forEach { it.consume() }; return IntentResult(Intent.Zoom, null) }
        val ch = ev.changes.firstOrNull { it.id == down.id } ?: return IntentResult(Intent.Gone, null)
        if (!ch.pressed) { ch.consume(); return IntentResult(Intent.Tap, ch) }
        if ((ch.position - down.position).getDistance() > slop) return IntentResult(Intent.Drag, ch)
    }
}

/**
 * Geser sampai jari diangkat. [onMove] (perubahan, posisi sebelumnya); panggilan pertama deltanya nol (garis dasar = [first], tanpa lompatan sebesar slop).
 * Jari kedua yang turun SESUDAH geseran jelas diabaikan (cubit tidak pernah menggeser titik). Kecuali geseran masih sangat awal (< 260 ms dan < 3x slop):
 * itu ternyata cubit, proyek dikembalikan ke [orig] dan fungsi mengembalikan true -> pemanggil memanggil pointZoom().
 * Mengembalikan false bila jari diangkat biasa.
 */
internal suspend fun AwaitPointerEventScope.dragUntilUp(
    ed: EditorState, down: PointerInputChange, first: PointerInputChange, slop: Float, orig: Project,
    onMove: (PointerInputChange, Offset) -> Unit,
): Boolean {
    var prev = first.position
    onMove(first, prev); first.consume()
    while (true) {
        val ev = awaitPointerEvent()
        if (ev.changes.count { it.pressed } >= 2) {
            val ch = ev.changes.firstOrNull { it.id == down.id }
            val early = ch != null && ch.uptimeMillis - down.uptimeMillis < 260 && (ch.position - down.position).getDistance() < 3f * slop
            ev.changes.forEach { it.consume() }
            if (early) { ed.live(orig); return true }
            continue
        }
        val ch = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
        if (!ch.pressed) return false
        onMove(ch, prev); prev = ch.position; ch.consume()
    }
}

/** Geser satu jari di tempat kosong: geser TAMPILAN bila sedang di-zoom, selain itu tidak melakukan apa-apa. */
internal suspend fun AwaitPointerEventScope.panOrIgnore(ed: EditorState, down: PointerInputChange, first: PointerInputChange, slop: Float, orig: Project): Boolean =
    dragUntilUp(ed, down, first, slop, orig) { ch, prev -> if (PointView.zoom > 1.01f) PointView.panBy(ch.position - prev) }

private val ptHinted = HashSet<String>()
internal fun ptHint(k: String, text: String) { if (ptHinted.add(k)) Toasts.show(text) }

/* ---------------- sheet ---------------- */

/** Ringkasan satu editor titik untuk sheet: jumlah, pilihan, alat yang boleh, halus/tajam, hapus. null di [smooth] = tidak berlaku (warp). */
internal class PointOps(
    val count: Int, val sel: Int, val tools: List<PtTool>,
    val select: (Int) -> Unit,
    val smooth: ((Int) -> Boolean)?, val setSmooth: (Int, Boolean) -> Unit,
    val delete: (Int) -> Unit,
    val addHint: String,
    val more: (() -> Unit)?,
)

/** kind: "vec" (titik shape), "tpath" (garis teks), "mask" (mask pen), "warp" (kisi warp). */
internal fun pointOps(ed: EditorState, id: String, kind: String): PointOps? {
    if (ed.clipOf(id) == null) return null
    fun ok(): Boolean { if (ed.project.isLockedId(id)) { ed.lockedToast(); return false }; return true }
    if (kind == "warp") {
        val wp = ed.clipOf(id)?.fx?.wp ?: return null
        return PointOps(wp.c * wp.c, ed.warpSel, listOf(PtTool.Move), { ed.warpSel = it }, null, { _, _ -> }, { }, "",
            { ed.openChild(pointMoreSpec { FxPanel(ed, id, "warp", true) }) })
    }
    val host: PenHost = if (kind == "mask") maskPenHost(ed, id) else vecHost(ed, id, kind == "tpath")
    val nodes = host.nodes()
    val text = kind == "tpath"
    return PointOps(nodes.size, ed.penSel, listOf(PtTool.Move, PtTool.Add, PtTool.Delete), { ed.penSel = it },
        { i -> host.nodes().getOrNull(i)?.let { penIsSmooth(it) } ?: false },
        { i, smooth ->
            if (ok()) {
                if (kind == "mask") {
                    val cur = host.nodes()
                    if (i in cur.indices) penWrite(ed, id, cur.toMutableList().also { it[i] = if (smooth) penSmoothAt(cur, i) else penSharpAt(cur, i) })
                } else ed.modify(id) { vecSetSmooth(it, text, i, smooth, host.closed) }
                ed.commit(); ed.hap.click()
            }
        },
        { i -> if (ok()) { host.delete(i); ed.penSel = -1; ed.commit(); ed.hap.click() } },
        if (kind == "tpath") "Tap the line to add · drag to curve" else "Tap to add · drag to curve",
        { if (kind == "mask") ed.sheetBack() else ed.openChild(pointMoreSpec { VecPanel(ed, id, text) }) })
}

/** Sheet utama editor titik: pendek (satu header baris + dua baris kontrol + bilah bawah), undo / redo satu rantai dengan halaman "More". */
internal fun pointSpec(onClose: () -> Unit = {}, content: @Composable () -> Unit): PanelSpec =
    PanelSpec(.40f, onClose = onClose, fromDock = true, dp = SHEET_POINT_DP, flat = true, morph = true, content = content)
        .also { it.compact = true; it.undoAlways = true; it.undoKey = it }

/** Halaman anak "More" (rel alat biasa, dipadatkan). Mewarisi rantai undo induknya (lihat EditorState.openChild). */
internal fun pointMoreSpec(content: @Composable () -> Unit): PanelSpec =
    PanelSpec(.40f, fromDock = true, dp = SHEET_POINT_MORE_DP, flat = true, morph = true, content = content).also { it.compact = true }

@Composable
internal fun PointPanel(ed: EditorState, id: String, kind: String) {
    val exists by remember(id) { derivedStateOf { ed.clipOf(id) != null } }
    if (!exists) { LaunchedEffect(Unit) { ed.closePanel() }; return }
    Column(Modifier.fillMaxSize()) {
        InspHeader(ed, id, if (kind == "tpath") "text" else if (kind == "vec") "shape" else "media",
            when (kind) { "tpath" -> "Curve"; "warp" -> "Warp"; "mask" -> "Mask"; else -> "Points" })
        PointBody(ed, id, kind)
    }
}

@Composable
private fun ColumnScope.PointBody(ed: EditorState, id: String, kind: String) {
    val cs = MaterialTheme.colorScheme
    val ops0 = pointOps(ed, id, kind)
    // Sheet sedang MENUTUP (ed.panel == null) tapi isinya masih tampil selama animasi: data bisa sudah hilang (mis. Warp tanpa perubahan dibersihkan saat ditutup).
    // Pakai potret terakhir supaya baris kontrol ikut menyusut bersama sheet, bukan lenyap seketika; tanpa potret ini sheet tampil kosong sampai habis.
    val lastOps = remember(id, kind) { arrayOfNulls<PointOps>(1) }
    if (ops0 != null) lastOps[0] = ops0
    val ops = ops0 ?: (if (ed.panel == null) lastOps[0] else null)
    if (ops == null) { LaunchedEffect(Unit) { ed.sheetBack() }; return }
    val sch = LocalSheetMorph.current
    // Saat ditutup, close() mereset alat ke Idle; tanpa dibekukan, teks "Pick a tool to edit points" sempat meluncur masuk
    val live = PointView.tool
    val lastTool = remember(id, kind) { arrayOf(live) }
    if (ed.panel != null) lastTool[0] = live
    val tool = if (ops.tools.size == 1) ops.tools[0] else lastTool[0]
    // editor dengan satu alat (warp) tidak menampilkan pilihan alat, jadi alatnya selalu aktif; editor titik biasa mulai dari Idle (user memilih sendiri)
    LaunchedEffect(ops.tools.size, live) { if (ed.panel != null && ops.tools.size == 1 && live != ops.tools[0]) PointView.tool = ops.tools[0] }
    val has = ops.sel in 0 until ops.count
    val lockOn = PointView.locked && tool == PtTool.Move && has
    // pilihan basi (habis undo / hapus) dirapikan; gembok ikut lepas bila tidak ada titik terpilih
    LaunchedEffect(ops.count) { if (ops.sel >= ops.count) ops.select(-1) }
    LaunchedEffect(has) { if (!has) PointView.locked = false }
    fun step(d: Int) {
        if (ops.count <= 0) return
        ops.select(if (ops.sel < 0) (if (d > 0) 0 else ops.count - 1) else (ops.sel + d + ops.count) % ops.count); ed.hap.tick()
    }
    fun toggleLock() {
        if (tool != PtTool.Move) return
        if (!has) { Toasts.show("Tap a point first"); ed.hap.tick(); return }
        PointView.locked = !PointView.locked; ed.hap.click()
        if (PointView.locked) ptHint("lock", "Locked · drag anywhere to move it · slow = fine")
    }
    val rowH = 50.dp
    // gaya sama dengan sheet alat lain: padding 12dp, baris 50dp, kartu tonal bersudut penuh; tiap baris TUMBUH bergiliran saat halaman datang (pageStagger)
    // menempel ke DASAR (bukan dipusatkan): saat tinggi sheet berubah (induk -> sheet titik) baris tidak meluncur naik-turun mengikuti pusat area yang menyusut,
    // mereka diam di tempat dan tumbuh / memudar di sana. Jarak bawah 9dp = posisi akhir yang sama dengan dipusatkan di tinggi POINT_BODY (128 = 110 + 2 x 9).
    Column(Modifier.weight(1f).fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
        // pageStagger = datang dari halaman induk; morphInAt = tumbuh bersama wadah sheet saat dibuka dari dock (Warp / Mask) dan menyusut saat ditutup
        Row(Modifier.fillMaxWidth().height(rowH).pageStagger(0).morphInAt(sch, 0), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ops.tools.size > 1) Seg(
                ops.tools.map { SegOpt(it, when (it) { PtTool.Move -> "Move"; PtTool.Add -> "Add"; else -> "Delete" }, when (it) { PtTool.Move -> Sym.OpenWith; PtTool.Add -> Sym.Add; else -> Sym.Delete }) },
                tool, { PointView.tool = if (PointView.tool == it) PtTool.Idle else it }, Modifier.weight(1f), height = rowH, reselect = true,
            ) else Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainer), Alignment.Center) {
                Text("Drag a point to bend the image", fontSize = 14.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1)
            }
            IBtn(if (lockOn) Sym.Lock else Sym.LockOpen, { toggleLock() }, tonal = true, sel = lockOn, enabled = tool == PtTool.Move, size = rowH)
        }
        Row(Modifier.fillMaxWidth().height(rowH).pageStagger(1).morphInAt(sch, 1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // kartu navigasi titik / petunjuk alat: satu wadah tonal, isinya bergantian dengan pegas (bukan fade)
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(cs.surfaceContainer)) {
                androidx.compose.animation.AnimatedContent(tool, transitionSpec = {
                    (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(.7f, 520f)) { it / 2 } + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(.7f, 520f), .9f)) togetherWith
                        (androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(140)) { -it / 2 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(100)))
                }, label = "ptTool") { t ->
                    Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        when (t) {
                            PtTool.Move -> {
                                IBtn(Sym.ChevronLeft, { step(-1) }, size = 42.dp)
                                Text(if (has) "${ops.sel + 1} / ${ops.count}" else "${ops.count} pts", Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight(750), maxLines = 1)
                                IBtn(Sym.ChevronRight, { step(1) }, size = 42.dp)
                            }
                            PtTool.Add -> Text(ops.addHint, Modifier.weight(1f).padding(horizontal = 14.dp), textAlign = TextAlign.Center, fontSize = 14.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1)
                            PtTool.Idle -> Text("Pick a tool to edit points", Modifier.weight(1f).padding(horizontal = 14.dp), textAlign = TextAlign.Center, fontSize = 14.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1)
                            PtTool.Delete -> Text("Tap a point to remove it", Modifier.weight(1f).padding(horizontal = 14.dp), textAlign = TextAlign.Center, fontSize = 14.sp, fontWeight = FontWeight(650), color = cs.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
            val sm = ops.smooth
            androidx.compose.animation.AnimatedVisibility(sm != null && has && tool == PtTool.Move,
                enter = androidx.compose.animation.expandHorizontally(androidx.compose.animation.core.spring(.8f, 480f)) + androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(.7f, 520f), .6f),
                exit = androidx.compose.animation.shrinkHorizontally(androidx.compose.animation.core.spring(.9f, 560f)) + androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(120), .6f)) {
                if (sm != null && ops.sel in 0 until ops.count) Chip(if (sm(ops.sel)) "Sharp" else "Smooth", { ops.setSmooth(ops.sel, !sm(ops.sel)) }, icon = Sym.Gesture, height = rowH)
            }
            if (ops.more != null) IBtn(Sym.Tune, { ed.hap.click(); ops.more?.invoke() }, tonal = true, size = rowH)
        }
    }
}
