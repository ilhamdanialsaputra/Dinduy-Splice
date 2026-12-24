package id.dinduy.splice

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as colorLerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * ExportPage.kt — halaman penuh export (menggantikan kartu progres di dalam sheet).
 *
 * Tata letak mengikuti halaman "Optimizing media": label, persen raksasa, catatan, lalu kapsul panjang di bawah. Bedanya ada satu kotak
 * di atas: selama render ia menampilkan preview BERGERAK proyek (klip yang sama dengan kartu Continue di dashboard, lihat Motion.kt) dengan garis
 * tepi bergelombang halus yang menempel di kotak dan mengisi mengelilinginya sesuai progres; setelah selesai gelombangnya merata, garis memudar,
 * dan kotak menjadi pemutar hasil video. Video sudah otomatis tersimpan di galeri (fase "Saving to gallery"), jadi tombol bawah hanya:
 * Cancel (selama render) -> Share + Back (setelah selesai).
 *
 * Kotak preview DINAMIS: rasio asli kanvas (9:16, 1:1, 16:9, ...) tanpa dipotong / digepengkan; ukurannya mengisi ruang kosong di atas teks.
 *
 * Halaman TUMBUH dari tombol "Export" di bilah sheet (kotak asal = [ExportReq.from]): posisi, ukuran, sudut, dan warna berinterpolasi dengan
 * satu pegas; isi diukur sekali pada ukuran layar penuh dan hanya dipotong wadah, jadi teks tidak menata ulang selama tumbuh.
 * Saat DITUTUP (Back / Cancel) kotak preview terbang mendarat tepat di kanvas editor (EditorState.stageCanvas) sementara latar & teks memudar,
 * jadi terasa menyambung kembali ke editor.
 */

/** Permintaan membuka halaman export. [from] = kotak tombol Export (koordinat root) sebagai asal morph; null = dari dasar layar. */
class ExportReq(val from: Rect?)

/** Yang dibutuhkan halaman export: editor atau preview template. */
interface ExportHost { val app: AppState; val project: Project; var exportReq: ExportReq?; val stageCanvas: Rect? }

private fun xl(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Ruang di sekeliling preview untuk garis gelombang; garis menempel di preview, jadi cukup tipis. */
private val STAGE_GUT = 10.dp
/** jarak garis tengah gelombang dari tepi preview */
private val WAVE_GAP = 5.2.dp
private val WAVE_AMP = 1.7.dp
private val WAVE_STROKE = 3.5.dp
private val WAVE_LEN = 30.dp

/**
 * Isi muncul berurutan mengikuti progres wadah: fade + naik + membesar sedikit.
 * Saat halaman ditutup ([shut] 0 -> 1) urutannya terbalik: tombol dulu, lalu teks; turun sedikit sambil memudar.
 */
private fun Modifier.rise(rp: () -> Float, i: Int, shut: () -> Float = { 0f }): Modifier = graphicsLayer {
    val a = sstep(.22f + .05f * i, .62f + .05f * i, rp())
    val u = shut()
    val x = if (u > 0f) sstep(.04f * (4 - i), .04f * (4 - i) + .5f, u) else 0f
    alpha = a * (1f - x); translationY = (1f - a) * 36.dp.toPx() + x * 28.dp.toPx(); val k = .94f + .06f * a; scaleX = k; scaleY = k
}

@Composable
fun ExportPage(ed: ExportHost) {
    val req = ed.exportReq
    val m = LocalMotion.current; val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val ctx = LocalContext.current
    val st by ExportBus.state.collectAsState()
    val rp = remember { Animatable(0f) }
    // progres penutupan: 0 = halaman terbuka, 1 = sudah mendarat di editor
    val shut = remember { Animatable(0f) }
    var live by remember { mutableStateOf(false) }
    var org by remember { mutableStateOf(Offset.Zero) }
    val lastReq = remember { arrayOfNulls<ExportReq>(1) }
    val hold = remember { arrayOfNulls<ExportState>(1) }
    if (req != null) lastReq[0] = req
    if (st is ExportState.Run || st is ExportState.Done) hold[0] = st

    LaunchedEffect(req) {
        if (req != null) {
            live = true; shut.snapTo(0f); rp.snapTo(0f)
            rp.animateTo(1f, if (m.reduced) tween(200) else spring(.84f, 300f, .0005f))
        } else if (live) {
            if (rp.value >= .98f) {
                // halaman sudah penuh: kotak preview mendarat di kanvas editor, latar & teks memudar (editor tampak di baliknya)
                shut.animateTo(1f, if (m.reduced) tween(160) else spring(1f, 380f, .0005f))
            } else {
                // ditutup selagi masih tumbuh: balik menyusut ke asalnya
                rp.animateTo(0f, if (m.reduced) tween(160) else spring(1f, 420f, .0005f))
            }
            live = false
            rp.snapTo(0f); shut.snapTo(0f)
        }
    }
    // gagal: pesan lewat toast, halaman menutup
    LaunchedEffect(st) {
        val s = st
        if (req != null && s is ExportState.Fail) { Toasts.show(s.msg); ExportBus.state.value = ExportState.Idle; ed.exportReq = null }
    }
    // dibatalkan dari luar (mis. tombol Cancel di notifikasi): status kembali Idle sementara halaman masih terbuka
    LaunchedEffect(st, req) {
        if (req != null && st is ExportState.Idle) { delay(300); if (ExportBus.state.value is ExportState.Idle) ed.exportReq = null }
    }
    LaunchedEffect(st is ExportState.Done) { if (st is ExportState.Done) hap.confirm() }

    val done = st is ExportState.Done
    BackHandler(enabled = live) {
        if (done) { ExportBus.state.value = ExportState.Idle; ed.exportReq = null }
        else Toasts.show("Tap Cancel to stop exporting")
    }
    if (!live) return

    val bodySt = hold[0] ?: ExportState.Run(0f)
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { org = it.boundsInRoot().topLeft }) {
        val d = LocalDensity.current.density
        val W = constraints.maxWidth.toFloat(); val H = constraints.maxHeight.toFloat()
        val s = lastReq[0]?.from?.translate(-org.x, -org.y) ?: Rect(W / 2f - 120f * d, H - 132f * d, W / 2f + 120f * d, H - 76f * d)
        val q = rp.value; val qc = q.coerceIn(0f, 1f)
        val bg = colorLerp(cs.primary, cs.surface, sstep(0f, .45f, qc))
        val none = remember { MutableInteractionSource() }
        Box(Modifier
            .offset { IntOffset(xl(s.left, 0f, q).roundToInt(), xl(s.top, 0f, q).roundToInt()) }
            .clip(RoundedCornerShape((24f * (1f - qc)).dp))
            // latar memudar saat menutup: editor yang sebenarnya tampak di baliknya (bukan lagi menyusut ke tombol yang sudah tidak ada)
            .drawBehind { drawRect(bg.copy(alpha = 1f - sstep(0f, .7f, shut.value))) }
            .layout { meas, _ ->
                val w = xl(s.width, W, q).roundToInt().coerceAtLeast(1); val h = xl(s.height, H, q).roundToInt().coerceAtLeast(1)
                val p = meas.measure(Constraints.fixed(W.roundToInt(), H.roundToInt()))
                layout(w, h) { p.place((w - p.width) / 2, (h - p.height) / 2) }
            }
            .clickable(none, null) { }
        ) {
            ExportBody(
                ed, bodySt, { rp.value }, { shut.value },
                onCancel = { hap.click(); ExportWorker.cancel(ctx); ed.exportReq = null },
                onBack = { hap.click(); ExportBus.state.value = ExportState.Idle; ed.exportReq = null },
                onShare = { hap.tick(); (bodySt as? ExportState.Done)?.let { shareVideo(ctx, it.uri) } },
            )
        }
    }
}

private fun shareVideo(ctx: Context, uri: String) {
    val u = Uri.parse(uri)
    val i = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri(null, u)
    runCatching { ctx.startActivity(Intent.createChooser(i, "Share video").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Toasts.show("Nothing to share with") }
}

@Composable
private fun ExportBody(ed: ExportHost, st: ExportState, rp: () -> Float, shut: () -> Float, onCancel: () -> Unit, onBack: () -> Unit, onShare: () -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val run = st as? ExportState.Run; val dn = st as? ExportState.Done
    val done = dn != null
    val frac = if (done) 1f else (run?.p ?: 0f).coerceIn(0f, 1f)
    val shownS = animateFloatAsState(frac, m.spatial(), label = "xp")
    val ui = remember { TextStyle(fontFamily = UiFont) }
    val p = ed.project
    // kotak preview (tanpa ring) dalam koordinat root saat halaman terbuka penuh: titik awal terbang menuju kanvas editor
    val rest = remember { arrayOfNulls<Rect>(1) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val W = maxWidth; val Hh = maxHeight
        // tipografi mengikuti lebar & tinggi layar dan TETAP selama proses
        val bigSp = minOf((W.value - 48f) / 1.75f, Hh.value * .27f).coerceIn(88f, 210f)
        val labelSp = (bigSp * .17f).coerceIn(24f, 32f)
        val noteSp = (bigSp * .095f).coerceIn(16f, 20f)
        // rasio ASLI kanvas (tanpa dibatasi ke rentang sempit): 9:16, 1:1, 16:9, ... semuanya tampil utuh
        val ratio = (p.canvas.w.toFloat() / p.canvas.h.coerceAtLeast(1).toFloat()).coerceIn(.2f, 5f)

        val label = when {
            done -> "Export complete"
            run == null -> "Preparing"
            else -> when (run.phase) {
                ExportPhase.Queued -> "Waiting to start"
                ExportPhase.Preparing -> "Preparing"
                ExportPhase.Rendering -> "Rendering"
                ExportPhase.Finalizing -> "Finalizing"
                ExportPhase.Saving -> "Saving to gallery"
            }
        }
        val note = when {
            dn != null -> if (dn.warn != null) "Saved to Movies/DinduySplice.\n" + dn.warn else "Saved to your gallery · Movies/DinduySplice"
            run == null -> "Getting things ready…"
            run.note != null -> run.note
            run.etaMs > 0L -> etaText(run.etaMs)
            else -> "Estimating time…"
        }
        val pct = if (done) 100 else (shownS.value * 100f).toInt().coerceIn(0, 99)
        val roll = { (slideInVertically(m.spatial(1)) { it / 2 } + fadeIn(tween(150, 50))) togetherWith (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(90))) }
        val gPx = with(LocalDensity.current) { STAGE_GUT.toPx() }

        Column(Modifier.fillMaxSize().padding(top = statusTop() + 12.dp, bottom = 20.dp + navBottom()), horizontalAlignment = Alignment.CenterHorizontally) {
            // ruang preview = SISA ruang di atas teks; kotak mengikuti rasio kanvas dan selalu muat utuh di dalamnya
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
                val aw = maxOf(maxWidth - STAGE_GUT * 2, 40.dp); val ah = maxOf(maxHeight - STAGE_GUT * 2, 40.dp)
                val bh = minOf(ah, aw / ratio); val bw = bh * ratio
                val boxR = minOf(30.dp, minOf(bw, bh) * .16f)
                Box(Modifier.align(Alignment.Center).onGloballyPositioned {
                    if (shut() == 0f) { val b = it.boundsInRoot(); rest[0] = Rect(b.left + gPx, b.top + gPx, b.right - gPx, b.bottom - gPx) }
                }) {
                    Box(Modifier.graphicsLayer {
                        val a = sstep(.22f, .62f, rp()); val u = shut()
                        val r = rest[0]; val tg = ed.stageCanvas
                        if (u > 0f && r != null && tg != null && r.width > 1f && r.height > 1f && tg.width > 1f && tg.height > 1f) {
                            // terbang: preview (tanpa ring) menyusut / bergeser sampai persis menutupi kanvas di editor
                            transformOrigin = TransformOrigin(gPx / size.width, gPx / size.height)
                            scaleX = 1f + (tg.width / r.width - 1f) * u; scaleY = 1f + (tg.height / r.height - 1f) * u
                            translationX = (tg.left - r.left) * u; translationY = (tg.top - r.top) * u
                            alpha = 1f - sstep(.82f, 1f, u)   // mendarat: memudar ke kanvas editor yang identik di bawahnya
                        } else {
                            val x = if (u > 0f) sstep(0f, .6f, u) else 0f
                            alpha = a * (1f - x); translationY = (1f - a) * 36.dp.toPx() + x * 28.dp.toPx(); val k = .94f + .06f * a; scaleX = k; scaleY = k
                        }
                    }) { ExportStage(ed, bw, bh, boxR, STAGE_GUT, { shownS.value }, shut, done, dn?.uri, ratio) }
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
                Box(Modifier.rise(rp, 1, shut)) {
                    AnimatedContent(label, transitionSpec = { roll() }, label = "xl") { t ->
                        Text(t, style = ui, color = c.onSurface, fontSize = labelSp.sp, lineHeight = (labelSp * 1.2f).sp, fontWeight = FontWeight(600), maxLines = 1)
                    }
                }
                Box(Modifier.rise(rp, 2, shut).fillMaxWidth().height((bigSp * .98f).dp)) {
                    AnimatedContent(
                        done,
                        transitionSpec = { (slideInVertically(m.bounce(2)) { it / 2 } + fadeIn(tween(160, 40)) + scaleIn(m.bounce(2), .88f)) togetherWith (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(110))) },
                        label = "xbig",
                    ) { dd ->
                        if (!dd) Row {
                            Text(pct.toString(), Modifier.alignByBaseline(), style = ui, color = c.onSurface, fontSize = bigSp.sp, lineHeight = (bigSp * .95f).sp,
                                letterSpacing = (-bigSp * .02f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                            Text("%", Modifier.alignByBaseline().padding(start = 4.dp), style = ui, color = c.onSurface, fontSize = (bigSp * .45f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                        } else Text("Done", style = ui, color = c.primary, fontSize = (bigSp * .68f).sp, lineHeight = (bigSp * .95f).sp,
                            letterSpacing = (-bigSp * .02f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                    }
                }
                // tinggi minimal dua baris: ruang preview tidak melompat tiap catatan berganti
                Box(Modifier.rise(rp, 3, shut).fillMaxWidth().heightIn(min = (noteSp * 1.35f * 2f).dp)) {
                    AnimatedContent(note, transitionSpec = { roll() }, label = "xn") { t ->
                        Text(t, style = ui, color = c.onSurfaceVariant, fontSize = noteSp.sp, lineHeight = (noteSp * 1.35f).sp, fontWeight = FontWeight(500), maxLines = 4)
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            // ruang untuk dua kapsul selalu disediakan: kapsul Share tumbuh di ATAS Cancel/Back tanpa mengubah ukuran preview
            Box(Modifier.fillMaxWidth().height(64.dp * 2 + 12.dp).padding(horizontal = 28.dp).rise(rp, 4, shut), Alignment.BottomCenter) {
                Column(Modifier.fillMaxWidth()) {
                    // selesai: kapsul Share tumbuh di ATAS kapsul yang tadinya Cancel (kini Back)
                    AnimatedVisibility(
                        done,
                        enter = expandVertically(m.bounce(2), expandFrom = Alignment.Bottom) + fadeIn(tween(200, 80)) + scaleIn(m.bounce(2), .9f),
                        exit = shrinkVertically(m.spatial()) + fadeOut(tween(120)),
                    ) {
                        Column {
                            ExportCapsule("Share", Sym.Share, true, onShare)
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    ExportCapsule(if (done) "Back" else "Cancel", if (done) Sym.ArrowBack else Sym.Close, false) { if (done) onBack() else onCancel() }
                }
            }
        }
    }
}

/** Kapsul panjang M3 Expressive: membulat penuh, mengerut sudutnya saat ditekan; label + ikon berganti dengan gulungan pendek. */
@Composable
private fun ExportCapsule(label: String, icon: ImageVector, primary: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val bg by animateColorAsState(if (primary) c.primary else c.secondaryContainer, tween(250), label = "cap-bg")
    val fg = if (primary) c.onPrimary else c.onSecondaryContainer
    CompositionLocalProvider(LocalContentColor provides fg) {
        MorphSurface(onClick, Modifier.fillMaxWidth().height(64.dp), rest = 32.dp, pressed = 20.dp, scale = .97f, color = bg) {
            AnimatedContent(
                label to icon,
                transitionSpec = { (slideInVertically(m.spatial(1)) { it / 2 } + fadeIn(tween(150, 50))) togetherWith (slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(90))) },
                label = "cap-l",
            ) { (t, ic) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ic(ic, size = 24.dp)
                    Text(t, fontSize = 20.sp, fontWeight = FontWeight(650), maxLines = 1)
                }
            }
        }
    }
}

/** Jalur tepi kotak bersudut bulat, mulai dari tengah sisi atas dan searah jarum jam (seperti CapCut). */
private fun perimeterPath(l: Float, t: Float, r: Float, b: Float, rad: Float): Path = Path().apply {
    val cx = (l + r) / 2f; val k = 2f * rad
    moveTo(cx, t)
    lineTo(r - rad, t); arcTo(Rect(r - k, t, r, t + k), -90f, 90f, false)
    lineTo(r, b - rad); arcTo(Rect(r - k, b - k, r, b), 0f, 90f, false)
    lineTo(l + rad, b); arcTo(Rect(l, b - k, l + k, b), 90f, 90f, false)
    lineTo(l, t + rad); arcTo(Rect(l, t, l + k, t + k), 180f, 90f, false)
    lineTo(cx, t); close()
}

/**
 * Kotak hasil. Selama render: preview bergerak proyek + garis tepi bergelombang halus yang MENEMPEL di kotak (selalu sejajar tepinya, berapa pun rasio)
 * dan mengisi mengelilinginya sesuai progres; ujung depan meruncing. Selesai: amplitudo menyusut jadi garis rata, lalu memudar dan kotak menjadi pemutar video hasil.
 */
@Composable
private fun ExportStage(ed: ExportHost, boxW: Dp, boxH: Dp, boxR: Dp, gutter: Dp, prog: () -> Float, shut: () -> Float, done: Boolean, uri: String?, ratio: Float) {
    val c = MaterialTheme.colorScheme
    val phase by rememberInfiniteTransition(label = "wv").animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "wv-p")
    val amp = remember { Animatable(1f) }; val fade = remember { Animatable(1f) }
    LaunchedEffect(done) {
        if (done) { amp.animateTo(0f, spring(1f, 220f)); delay(450); fade.animateTo(0f, tween(450)) }
        else { amp.snapTo(1f); fade.snapTo(1f) }
    }
    val trackC = c.secondaryContainer; val activeC = c.primary
    Box(Modifier.size(boxW + gutter * 2, boxH + gutter * 2)) {
        Box(Modifier.fillMaxSize().drawWithCache {
            // garis tengah gelombang = tepi preview digeser keluar sejauh WAVE_GAP (sudut membulat ikut membesar: selalu sejajar / konsentris)
            val inset = (gutter - WAVE_GAP).toPx()
            val path = perimeterPath(inset, inset, size.width - inset, size.height - inset, boxR.toPx() + WAVE_GAP.toPx())
            val pm = android.graphics.PathMeasure(path.asAndroidPath(), false)
            val len = pm.length
            val lam0 = WAVE_LEN.toPx()
            val lam = if (len > 1f) len / max(1, (len / lam0).roundToInt()).toFloat() else lam0
            val kk = (2.0 * PI / lam).toFloat()
            val trackStroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            val stroke = Stroke(WAVE_STROKE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val step = 2.dp.toPx(); val ampPx = WAVE_AMP.toPx(); val ramp = 36.dp.toPx()
            // titik & normal sepanjang jalur dihitung SEKALI (per ukuran); tiap frame hanya sin()
            val n = if (len > 1f) ceil(len / step).toInt() else 0
            val px = FloatArray(n + 1); val py = FloatArray(n + 1); val nx = FloatArray(n + 1); val ny = FloatArray(n + 1)
            val pos = FloatArray(2); val tan = FloatArray(2)
            if (len > 1f) for (i in 0..n) {
                pm.getPosTan(minOf(i * step, len), pos, tan)
                px[i] = pos[0]; py[i] = pos[1]; nx[i] = -tan[1]; ny[i] = tan[0]
            }
            val wave = Path()
            onDrawBehind {
                val f = fade.value * (1f - sstep(0f, .3f, shut()))
                if (f <= .01f || len <= 1f) return@onDrawBehind
                val p = prog().coerceIn(0f, 1f); val a = amp.value; val ph = phase
                drawPath(path, trackC.copy(alpha = f), style = trackStroke)
                val head = len * p
                if (head > 1f) {
                    wave.reset()
                    val full = p >= .999f
                    val last = if (full) n else minOf(n, floor(head / step).toInt())
                    for (i in 0..last) {
                        val d = minOf(i * step, len)
                        val env = if (full) 1f else sstep(0f, ramp, head - d)
                        val o = a * ampPx * env * sin(kk * d - ph)
                        val x = px[i] + nx[i] * o; val y = py[i] + ny[i] * o
                        if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
                    }
                    if (!full) { pm.getPosTan(head, pos, tan); wave.lineTo(pos[0], pos[1]) }
                    drawPath(wave, activeC.copy(alpha = f), style = stroke)
                }
            }
        })
        Box(Modifier.align(Alignment.Center).size(boxW, boxH).clip(RoundedCornerShape(boxR)).background(c.surfaceContainerHigh)) {
            // gambar diam (bingkai pertama) selalu ada di bawah; klip bergerak memudar masuk di atasnya begitu frame siap
            ProjectThumb(ed.app, ed.project, Modifier.fillMaxSize(), cover = true)
            LiveFrames(ed.project, !done)
            if (done && uri != null) ResultVideo(uri, ratio)
        }
    }
}

/**
 * Preview bergerak yang sama dengan kartu Continue di dashboard ([rememberMotion] / [MotionStore]): 10 dtk pertama komposisi sebagai deretan frame.
 * Mode eager: render tetap berjalan selama export (kalau tidak, klip yang belum jadi akan menunggu export selesai dan preview tidak pernah bergerak).
 * Kalau decoder direbut export dan render gagal, preview tetap tampil sebagai gambar diam.
 */
@Composable
private fun LiveFrames(p: Project, active: Boolean) {
    val motion = rememberMotion(p, play = active, warm = active, eager = true)
    val paint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
    Canvas(Modifier.fillMaxSize()) {
        val b = motion.frame.value ?: return@Canvas
        paint.alpha = (motion.alpha.floatValue * 255f).toInt().coerceIn(0, 255)
        // kotak memiliki rasio yang sama dengan kanvas, jadi frame memenuhi kotak persis
        drawIntoCanvas { it.nativeCanvas.drawBitmap(b, null, android.graphics.RectF(0f, 0f, size.width, size.height), paint) }
    }
}

/** Pemutar hasil: bingkai pertama langsung tampil (diam), ketuk untuk putar / jeda; selesai = kembali ke awal dan berhenti. */
@Composable
private fun ResultVideo(uri: String, ratio: Float) {
    val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(Uri.parse(uri))); repeatMode = Player.REPEAT_MODE_OFF; playWhenReady = false; prepare() }
    }
    var playing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var pos by remember { mutableFloatStateOf(0f) }
    // rasio video sebenarnya (ukuran export bisa dibulatkan genap): video tidak pernah digepengkan
    var vr by remember { mutableFloatStateOf(ratio) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onRenderedFirstFrame() { ready = true }
            override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED) { player.pause(); player.seekTo(0L) } }
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val w = videoSize.width * videoSize.pixelWidthHeightRatio; val h = videoSize.height.toFloat()
                    vr = if (videoSize.unappliedRotationDegrees % 180 != 0) h / w else w / h
                }
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    val hostCtx = LocalContext.current
    DisposableEffect(player) {
        val lc = findComponentActivity(hostCtx)?.lifecycle
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) player.pause() }
        lc?.addObserver(obs)
        onDispose { lc?.removeObserver(obs) }
    }
    LaunchedEffect(player, playing) {
        while (true) {
            val d = player.duration
            pos = if (d > 0L) (player.currentPosition.toFloat() / d.toFloat()).coerceIn(0f, 1f) else 0f
            if (!playing) break
            delay(60)
        }
    }
    val vA by animateFloatAsState(if (ready) 1f else 0f, tween(300), label = "rv-a")
    val btnK by animateFloatAsState(if (playing) 0f else 1f, m.bounce(2), label = "rv-b")
    val barA by animateFloatAsState(if (playing) 1f else 0f, tween(200), label = "rv-bar")
    val none = remember { MutableInteractionSource() }
    BoxWithConstraints(Modifier.fillMaxSize().clickable(none, null) { if (playing) player.pause() else player.play() }, Alignment.Center) {
        // tombol putar mengikuti ukuran kotak (kotak 9:16 yang kecil tidak ditutupi tombol raksasa)
        val btn = maxOf(44.dp, minOf(72.dp, minOf(maxWidth, maxHeight) * .32f))
        AndroidView(
            factory = { TextureView(it).also { tv -> player.setVideoTextureView(tv) } },
            modifier = (if (abs(vr - ratio) < .02f) Modifier.fillMaxSize() else Modifier.aspectRatio(vr)).graphicsLayer { alpha = vA },
        )
        Box(Modifier.size(btn).graphicsLayer { scaleX = btnK; scaleY = btnK; alpha = btnK.coerceIn(0f, 1f) }.clip(CircleShape).background(c.surface.copy(alpha = .9f)), Alignment.Center) {
            Ic(Sym.PlayArrow, tint = c.onSurface, size = btn * .53f)
        }
        Canvas(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().height(4.dp).graphicsLayer { alpha = barA }) {
            val r = size.height / 2f
            drawRoundRect(Color.White.copy(alpha = .35f), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
            if (pos > 0f) drawRoundRect(Color.White, size = androidx.compose.ui.geometry.Size(size.width * pos, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        }
    }
}
