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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.min as dpMin
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * ExportPage.kt — halaman penuh export (menggantikan kartu progres di dalam sheet).
 *
 * Tata letak mengikuti halaman "Optimizing media": label kecil, persen raksasa, catatan, lalu kapsul panjang di bawah. Bedanya ada satu kotak
 * di atas: selama render ia menampilkan thumbnail proyek dengan garis tepi bergelombang (Material 3 Expressive) yang mengisi mengelilingi kotak
 * sesuai progres; setelah selesai gelombangnya merata, garis memudar, dan kotak menjadi pemutar hasil video. Video sudah otomatis tersimpan di
 * galeri (fase "Saving to gallery"), jadi tombol bawah hanya: Cancel (selama render) -> Share + Back (setelah selesai).
 *
 * Halaman TUMBUH dari tombol "Export" di bilah sheet (kotak asal = [ExportReq.from]): posisi, ukuran, sudut, dan warna berinterpolasi dengan
 * satu pegas; isi diukur sekali pada ukuran layar penuh dan hanya dipotong wadah, jadi teks tidak menata ulang selama tumbuh.
 */

/** Permintaan membuka halaman export. [from] = kotak tombol Export (koordinat root) sebagai asal morph; null = dari dasar layar. */
class ExportReq(val from: Rect?)

private fun xl(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Isi muncul berurutan mengikuti progres wadah: fade + naik + membesar sedikit. */
private fun Modifier.rise(rp: () -> Float, i: Int): Modifier = graphicsLayer {
    val a = sstep(.22f + .05f * i, .62f + .05f * i, rp())
    alpha = a; translationY = (1f - a) * 36.dp.toPx(); val k = .94f + .06f * a; scaleX = k; scaleY = k
}

@Composable
fun ExportPage(ed: EditorState) {
    val req = ed.exportReq
    val m = LocalMotion.current; val cs = MaterialTheme.colorScheme; val hap = LocalHaptics.current; val ctx = LocalContext.current
    val st by ExportBus.state.collectAsState()
    val rp = remember { Animatable(0f) }
    var live by remember { mutableStateOf(false) }
    var org by remember { mutableStateOf(Offset.Zero) }
    val lastReq = remember { arrayOfNulls<ExportReq>(1) }
    val hold = remember { arrayOfNulls<ExportState>(1) }
    if (req != null) lastReq[0] = req
    if (st is ExportState.Run || st is ExportState.Done) hold[0] = st

    LaunchedEffect(req) {
        if (req != null) {
            live = true; rp.snapTo(0f)
            rp.animateTo(1f, if (m.reduced) tween(200) else spring(.84f, 300f, .0005f))
        } else if (live) {
            rp.animateTo(0f, if (m.reduced) tween(160) else spring(1f, 420f, .0005f))
            live = false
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
            .background(bg)
            .layout { meas, _ ->
                val w = xl(s.width, W, q).roundToInt().coerceAtLeast(1); val h = xl(s.height, H, q).roundToInt().coerceAtLeast(1)
                val p = meas.measure(Constraints.fixed(W.roundToInt(), H.roundToInt()))
                layout(w, h) { p.place((w - p.width) / 2, (h - p.height) / 2) }
            }
            .clickable(none, null) { }
        ) {
            ExportBody(
                ed, bodySt, { rp.value },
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
private fun ExportBody(ed: EditorState, st: ExportState, rp: () -> Float, onCancel: () -> Unit, onBack: () -> Unit, onShare: () -> Unit) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val run = st as? ExportState.Run; val dn = st as? ExportState.Done
    val done = dn != null
    val frac = if (done) 1f else (run?.p ?: 0f).coerceIn(0f, 1f)
    val shownS = animateFloatAsState(frac, m.spatial(), label = "xp")
    val ui = remember { TextStyle(fontFamily = UiFont) }
    val p = ed.project

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val W = maxWidth; val Hh = maxHeight
        // tipografi mengikuti lebar layar dan TETAP selama proses (sama dengan halaman Optimizing media)
        val bigSp = ((W.value - 56f) / 2.6f).coerceIn(72f, 150f)
        val ratio = (p.canvas.w.toFloat() / p.canvas.h.coerceAtLeast(1).toFloat()).coerceIn(.8f, 1.8f)
        val gutter = 18.dp
        val availW = W - 32.dp - gutter * 2
        val boxH = dpMin(availW / ratio, Hh * .34f)
        val boxW = boxH * ratio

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

        Column(Modifier.fillMaxSize().padding(top = statusTop() + 12.dp, bottom = 20.dp + navBottom()), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.rise(rp, 0)) { ExportStage(ed, boxW, boxH, 30.dp, gutter, { shownS.value }, done, dn?.uri, ratio) }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)) {
                Box(Modifier.rise(rp, 1)) {
                    AnimatedContent(label, transitionSpec = { roll() }, label = "xl") { t ->
                        Text(t, style = ui, color = c.onSurfaceVariant, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight(500), maxLines = 1)
                    }
                }
                Box(Modifier.rise(rp, 2).fillMaxWidth().height((bigSp * .98f).dp)) {
                    AnimatedContent(
                        done,
                        transitionSpec = { (slideInVertically(m.bounce(2)) { it / 2 } + fadeIn(tween(160, 40)) + scaleIn(m.bounce(2), .88f)) togetherWith (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(110))) },
                        label = "xbig",
                    ) { dd ->
                        if (!dd) Row {
                            Text(pct.toString(), Modifier.alignByBaseline(), style = ui, color = c.onSurface, fontSize = bigSp.sp, lineHeight = (bigSp * .95f).sp,
                                letterSpacing = (-bigSp * .02f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                            Text("%", Modifier.alignByBaseline().padding(start = 4.dp), style = ui, color = c.onSurface, fontSize = (bigSp * .45f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                        } else Text("Done", style = ui, color = c.primary, fontSize = (bigSp * .86f).sp, lineHeight = (bigSp * .95f).sp,
                            letterSpacing = (-bigSp * .02f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                    }
                }
                Box(Modifier.rise(rp, 3)) {
                    AnimatedContent(note, transitionSpec = { roll() }, label = "xn") { t ->
                        Text(t, style = ui, color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(500), maxLines = 4)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).rise(rp, 4)) {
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
 * Kotak hasil. Selama render: thumbnail proyek + garis tepi bergelombang yang mengisi mengelilingi kotak sesuai progres (gelombang bergerak;
 * ujung depan meruncing halus). Selesai: amplitudo menyusut jadi garis rata, lalu memudar dan kotak menjadi pemutar video hasil.
 */
@Composable
private fun ExportStage(ed: EditorState, boxW: Dp, boxH: Dp, boxR: Dp, gutter: Dp, prog: () -> Float, done: Boolean, uri: String?, ratio: Float) {
    val c = MaterialTheme.colorScheme
    val phase by rememberInfiniteTransition(label = "wv").animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "wv-p")
    val amp = remember { Animatable(1f) }; val fade = remember { Animatable(1f) }
    LaunchedEffect(done) {
        if (done) { amp.animateTo(0f, spring(1f, 220f)); delay(450); fade.animateTo(0f, tween(450)) }
        else { amp.snapTo(1f); fade.snapTo(1f) }
    }
    val trackC = c.secondaryContainer; val activeC = c.primary
    Box(Modifier.size(boxW + gutter * 2, boxH + gutter * 2)) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val inset = gutter.toPx() - 11.dp.toPx()
            val path = perimeterPath(inset, inset, size.width - inset, size.height - inset, boxR.toPx() + 11.dp.toPx())
            val pm = android.graphics.PathMeasure(path.asAndroidPath(), false)
            val len = pm.length
            val lam0 = 26.dp.toPx()
            val lam = len / max(1, (len / lam0).roundToInt()).toFloat()
            val stroke = Stroke(5.dp.toPx(), cap = StrokeCap.Round)
            val step = 3.dp.toPx(); val ampPx = 3.2.dp.toPx(); val ramp = 30.dp.toPx()
            val wave = Path(); val pos = FloatArray(2); val tan = FloatArray(2)
            onDrawBehind {
                val f = fade.value
                if (f <= .01f || len <= 1f) return@onDrawBehind
                val p = prog().coerceIn(0f, 1f); val a = amp.value; val ph = phase
                val head = len * p
                drawPath(path, trackC.copy(alpha = f), style = stroke)
                if (head > 1f) {
                    wave.reset()
                    var s = 0f; var first = true
                    while (true) {
                        val ss = if (s > head) head else s
                        pm.getPosTan(ss, pos, tan)
                        val env = if (p >= .999f) 1f else sstep(0f, ramp, head - ss)
                        val o = a * ampPx * env * sin((2.0 * PI * ss / lam).toFloat() - ph)
                        val x = pos[0] - tan[1] * o; val y = pos[1] + tan[0] * o
                        if (first) { wave.moveTo(x, y); first = false } else wave.lineTo(x, y)
                        if (ss >= head) break
                        s += step
                    }
                    drawPath(wave, activeC.copy(alpha = f), style = stroke)
                }
            }
        })
        Box(Modifier.align(Alignment.Center).size(boxW, boxH).clip(RoundedCornerShape(boxR)).background(c.surfaceContainerHigh)) {
            ProjectThumb(ed.app, ed.project, Modifier.fillMaxSize(), cover = false)
            if (done && uri != null) ResultVideo(uri, ratio)
        }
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
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onRenderedFirstFrame() { ready = true }
            override fun onPlaybackStateChanged(playbackState: Int) { if (playbackState == Player.STATE_ENDED) { player.pause(); player.seekTo(0L) } }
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
    Box(Modifier.fillMaxSize().clickable(none, null) { if (playing) player.pause() else player.play() }, Alignment.Center) {
        AndroidView(
            factory = { TextureView(it).also { tv -> player.setVideoTextureView(tv) } },
            modifier = Modifier.aspectRatio(ratio).graphicsLayer { alpha = vA },
        )
        Box(Modifier.size(72.dp).graphicsLayer { scaleX = btnK; scaleY = btnK; alpha = btnK.coerceIn(0f, 1f) }.clip(CircleShape).background(c.surface.copy(alpha = .9f)), Alignment.Center) {
            Ic(Sym.PlayArrow, tint = c.onSurface, size = 38.dp)
        }
        Canvas(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().height(4.dp).graphicsLayer { alpha = barA }) {
            val r = size.height / 2f
            drawRoundRect(Color.White.copy(alpha = .35f), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
            if (pos > 0f) drawRoundRect(Color.White, size = androidx.compose.ui.geometry.Size(size.width * pos, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        }
    }
}
