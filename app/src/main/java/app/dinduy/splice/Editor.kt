@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.dinduy.splice

import android.view.LayoutInflater
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class Dock { Main, Intro, Curve, Opacity, Text, Color }
private sealed interface Exp { data object Idle : Exp; data class Run(val p: Float) : Exp; data object Done : Exp }

@Composable
fun EditorScreen(initial: Project, store: Store, modifier: Modifier, onBack: (Project) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember { EditorState(initial) }
    var dock by remember { mutableStateOf(Dock.Main) }
    var exp by remember { mutableStateOf<Exp>(Exp.Idle) }
    LaunchedEffect(st.selected) { dock = Dock.Main }
    BackHandler { if (st.selected != null) st.selected = null else onBack(st.project) }
    LaunchedEffect(st.project) { delay(500); store.save(st.project.copy(modified = System.currentTimeMillis())) }

    LaunchedEffect(st.playing) {
        if (st.playing) {
            if (st.playhead >= st.project.dur) st.playhead = 0
            var last = withFrameNanos { it }; var rem = 0.0
            while (st.playing) {
                val n = withFrameNanos { it }
                rem += (n - last) / 1_000_000.0; last = n
                val whole = rem.toLong(); rem -= whole
                st.playhead += whole
                if (st.playhead >= st.project.dur) { st.playhead = st.project.dur; st.playing = false }
            }
        }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val video = ctx.contentResolver.getType(uri)?.startsWith("video") == true
            val (f, d) = withContext(Dispatchers.IO) {
                val f = store.importMedia(uri, video); f to (if (video) Media.duration(f.absolutePath) else 3000L)
            }
            st.addMedia(f.absolutePath, video, d)
        }
    }

    fun export() {
        if (st.project.clips.isEmpty() || exp != Exp.Idle) return
        st.playing = false; st.selected = null; exp = Exp.Run(0f)
        Exporter.run(ctx, st.project, { exp = Exp.Run(it) }) { r ->
            r.onSuccess { exp = Exp.Done; scope.launch { delay(2500); exp = Exp.Idle } }
            r.onFailure { exp = Exp.Idle; Toast.makeText(ctx, "Ekspor gagal: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    Column(modifier.fillMaxSize().background(cs.surface).systemBarsPadding().imePadding()) {
        // bar atas: hanya 3 kontrol
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(onClick = { onBack(st.project) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp)) }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(st.undoCount > 0, enter = scaleIn(spring(0.5f, 400f)), exit = scaleOut(spring(0.8f, 600f))) {
                Pill(onClick = { st.undo() }) { Text("Urung") }
            }
            Row(Modifier.animateContentSize(spring(0.6f, 380f))) {
                AnimatedContent(exp, transitionSpec = { scaleIn(spring(0.5f, 400f)) togetherWith scaleOut(spring(0.8f, 600f)) }, label = "exp") { e ->
                    when (e) {
                        Exp.Idle -> Pill(onClick = ::export, selected = true) { Text("Ekspor") }
                        is Exp.Run -> Pill(onClick = {}) {
                            LinearWavyProgressIndicator(progress = { e.p }, modifier = Modifier.width(110.dp))
                            Text("${(e.p * 100).toInt()}%")
                        }
                        Exp.Done -> Pill(onClick = {}, selected = true) { Text("Tersimpan di Movies") }
                    }
                }
            }
        }

        Preview(st, Modifier.weight(1f).fillMaxWidth())
        Transport(st)
        Timeline(st)

        Surface(color = cs.surfaceContainer, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            AnimatedContent(
                targetState = (st.selected != null) to dock,
                transitionSpec = {
                    (slideInVertically(spring(0.7f, 500f)) { it / 2 } + scaleIn(spring(0.6f, 500f), 0.92f)) togetherWith
                        (slideOutVertically(spring(0.8f, 700f)) { -it / 2 } + scaleOut(spring(0.8f, 700f), 0.92f)) using
                        SizeTransform { _, _ -> spring(0.7f, 420f) }
                }, label = "dock"
            ) { (has, mode) ->
                val c = st.sel
                if (!has || c == null) {
                    Row(Modifier.padding(10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) { Text("Video / Foto") }
                        Pill(onClick = { st.addText() }) { Text("Teks") }
                        Pill(onClick = { st.addShape() }) { Text("Bentuk") }
                    }
                } else if (mode == Dock.Main) {
                    Row(Modifier.padding(10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(onClick = { st.split() }) { Text("Potong") }
                        Pill(onClick = { st.duplicate() }) { Text("Salin") }
                        Pill(onClick = { dock = Dock.Intro }) { Text("Transisi") }
                        Pill(onClick = { dock = Dock.Curve }) { Text("Kurva") }
                        Pill(onClick = { dock = Dock.Opacity }) { Text("Opasitas") }
                        if (c.kind == Kind.TEXT) Pill(onClick = { dock = Dock.Text }) { Text("Teks") }
                        if (c.kind == Kind.TEXT || c.kind == Kind.SHAPE) Pill(onClick = { dock = Dock.Color }) { Text("Warna") }
                        Pill(onClick = { st.delete() }, danger = true) { Text("Hapus") }
                    }
                } else {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(onClick = { dock = Dock.Main }, selected = true) { Text("Selesai") }
                        Box(Modifier.weight(1f)) {
                            when (mode) {
                                Dock.Intro -> IntroPanel(st, c)
                                Dock.Curve -> CurvePanel(st, c)
                                Dock.Opacity -> OpacityPanel(st, c)
                                Dock.Text -> TextPanel(st, c)
                                else -> ColorPanel(st, c)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Preview(st: EditorState, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        var size by remember { mutableStateOf(IntSize(1, 1)) }
        Box(
            Modifier.fillMaxHeight().aspectRatio(CW / CH.toFloat(), matchHeightConstraintsFirst = true)
                .clip(RoundedCornerShape(28.dp)).background(Color.Black).onSizeChanged { size = it }
        ) {
            val t = st.playhead
            val active = st.project.clips.filter { t >= it.start && t < it.end }.sortedBy { it.track }
            active.forEach { c -> key(c.id) { Layer(c, st) } }
            if (st.project.clips.isEmpty()) Text("Tambah video, foto, teks, atau bentuk", color = Color.White.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.Center).padding(24.dp))
            val sel = active.firstOrNull { it.id == st.selected }
            if (sel != null) Box(Modifier.fillMaxSize().graphicsLayer {
                val xf = sel.at(st.playhead)
                translationX = xf.x * this.size.width / 2; translationY = xf.y * this.size.height / 2
                scaleX = xf.s; scaleY = xf.s; rotationZ = xf.r
            }.border(2.dp, cs.primary, RoundedCornerShape(6.dp)))
            // gestur: seret = pindah, cubit = skala, putar dua jari = rotasi. Ketuk = pilih layer (bergilir).
            Box(Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures {
                        val a = st.project.clips.filter { c -> st.playhead >= c.start && st.playhead < c.end }.sortedByDescending { c -> c.track }
                        if (a.isEmpty()) { st.selected = null } else {
                            val i = a.indexOfFirst { c -> c.id == st.selected }
                            st.selected = a[(i + 1) % a.size].id
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, rot ->
                        val c = st.sel ?: return@detectTransformGestures
                        if (st.playhead !in c.start until c.end) return@detectTransformGestures
                        st.playing = false
                        st.liveXf(c.id) { xf ->
                            xf.copy(x = xf.x + pan.x / (size.width / 2f), y = xf.y + pan.y / (size.height / 2f),
                                s = (xf.s * zoom).coerceIn(0.05f, 8f), r = xf.r + rot)
                        }
                    }
                })
        }
    }
}

@Composable
private fun Layer(c: Clip, st: EditorState) {
    Box(Modifier.fillMaxSize().graphicsLayer {
        val xf = c.at(st.playhead)
        translationX = xf.x * size.width / 2; translationY = xf.y * size.height / 2
        scaleX = xf.s; scaleY = xf.s; rotationZ = xf.r; alpha = xf.a.coerceIn(0f, 1f)
    }) {
        when (c.kind) {
            Kind.VIDEO -> VideoLayer(c, st)
            Kind.IMAGE -> {
                val bmp = remember(c.src) { Media.image(c.src, 1280)?.asImageBitmap() }
                if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
            else -> Canvas(Modifier.fillMaxSize()) { drawIntoCanvas { drawContent(it.nativeCanvas, c, size.width, size.height) } }
        }
    }
}

@Composable
private fun VideoLayer(c: Clip, st: EditorState) {
    val ctx = LocalContext.current
    val player = remember(c.id, c.src) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(java.io.File(c.src)))); prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, c.start, c.inMs) {
        snapshotFlow { st.playhead to st.playing }.collect { (ph, playing) ->
            val target = c.inMs + (ph - c.start).coerceAtLeast(0)
            if (playing) {
                if (abs(player.currentPosition - target) > 300) player.seekTo(target)
                player.playWhenReady = true
            } else { player.playWhenReady = false; player.seekTo(target) }
        }
    }
    AndroidView(factory = { LayoutInflater.from(it).inflate(R.layout.player_texture, null) as PlayerView }, update = { it.player = player },
        modifier = Modifier.fillMaxSize())
}

@Composable
private fun Transport(st: EditorState) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val r by animateDpAsState(if (st.playing) 18.dp else 28.dp, spring(0.5f, 400f), label = "r")
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(r)).background(cs.primaryContainer)
            .bounceClick { st.playing = !st.playing }, contentAlignment = Alignment.Center) {
            PlayGlyph(st.playing, cs.onPrimaryContainer)
        }
        Spacer(Modifier.width(14.dp))
        Text("${fmt(st.playhead)} / ${fmt(st.project.dur)}", color = cs.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.weight(1f))
        val c = st.sel
        val on = c != null && st.playhead in c.start until c.end
        val has = on && c!!.keys.any { abs(it.t - (st.playhead - c.start)) < 50 }
        AnimatedVisibility(on, enter = scaleIn(spring(0.4f, 400f)), exit = scaleOut(spring(0.8f, 700f))) {
            val fill by animateFloatAsState(if (has) 1f else 0f, spring(0.4f, 500f), label = "fill")
            val sc by animateFloatAsState(if (has) 1.15f else 1f, spring(0.3f, 500f), label = "sc")
            val col = cs.tertiary
            Box(Modifier.size(56.dp).clip(CircleShape).background(cs.tertiaryContainer).bounceClick { st.toggleKey() }, contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(24.dp).graphicsLayer { scaleX = sc; scaleY = sc }) {
                    val m = size.width / 2
                    val p = Path().apply { moveTo(m, 0f); lineTo(size.width, m); lineTo(m, size.height); lineTo(0f, m); close() }
                    drawPath(p, col.copy(alpha = fill)); drawPath(p, col, style = Stroke(2.5.dp.toPx()))
                }
            }
        }
    }
}

/** Ikon play <-> pause yang morph lewat interpolasi titik. */
@Composable
private fun PlayGlyph(playing: Boolean, color: Color) {
    val p by animateFloatAsState(if (playing) 1f else 0f, spring(0.55f, 450f), label = "glyph")
    Canvas(Modifier.size(26.dp)) {
        fun l(a: Float, b: Float) = a + (b - a) * p
        val w = size.width; val h = size.height
        fun quad(pts: List<Pair<Float, Float>>) = Path().apply {
            pts.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * w, y * h) else lineTo(x * w, y * h) }; close()
        }
        drawPath(quad(listOf(l(.30f, .22f) to .15f, l(.52f, .42f) to l(.34f, .15f), l(.52f, .42f) to l(.66f, .85f), l(.30f, .22f) to .85f)), color)
        drawPath(quad(listOf(l(.52f, .58f) to l(.34f, .15f), l(.80f, .78f) to l(.5f, .15f), l(.80f, .78f) to l(.5f, .85f), l(.52f, .58f) to l(.66f, .85f))), color)
    }
}

@Composable
private fun IntroPanel(st: EditorState, c: Clip) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Intro.entries.forEach { i ->
            Pill(onClick = { st.checkpoint(); st.edit(c.id) { it.copy(intro = i) }; st.playing = false; st.playhead = c.start; st.playing = true },
                selected = c.intro == i) { Text(i.label) }
        }
    }
}

@Composable
private fun OpacityPanel(st: EditorState, c: Clip) {
    val a = c.raw(st.playhead).a
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(a, { v -> st.liveXf(c.id) { it.copy(a = v) } }, Modifier.weight(1f), valueRange = 0f..1f)
        Text("${(a * 100).toInt()}%", Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun TextPanel(st: EditorState, c: Clip) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(c.text, { v -> st.liveEdit(c.id) { it.copy(text = v) } },
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest).padding(14.dp),
        textStyle = TextStyle(color = cs.onSurface, fontSize = MaterialTheme.typography.bodyLarge.fontSize),
        cursorBrush = SolidColor(cs.primary))
}

private val Swatches = listOf(0xFFFFFFFF, 0xFF111111, 0xFFFF6E40, 0xFFFFD54F, 0xFF69F0AE, 0xFF40C4FF, 0xFF7C4DFF, 0xFFFF4081)

@Composable
private fun ColorPanel(st: EditorState, c: Clip) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Swatches.forEach { s ->
            val picked = c.color == s.toInt()
            val size by animateDpAsState(if (picked) 44.dp else 34.dp, spring(0.4f, 450f), label = "sw")
            val r by animateDpAsState(if (picked) 14.dp else 22.dp, spring(0.5f, 450f), label = "swr")
            Box(Modifier.size(size).clip(RoundedCornerShape(r)).background(Color(s))
                .bounceClick { st.checkpoint(); st.edit(c.id) { it.copy(color = s.toInt()) } })
        }
        if (c.kind == Kind.SHAPE) listOf("Kotak", "Bulat", "Segitiga").forEachIndexed { i, n ->
            Pill(onClick = { st.checkpoint(); st.edit(c.id) { it.copy(shape = i) } }, selected = c.shape == i) { Text(n) }
        }
    }
}

@Composable
private fun CurvePanel(st: EditorState, c: Clip) {
    val cs = MaterialTheme.colorScheme
    if (c.keys.size < 2) {
        Text("Tambah minimal 2 keyframe dengan tombol berlian, lalu atur kurva di sini.", color = cs.onSurfaceVariant)
        return
    }
    val local = st.playhead - c.start
    val k = c.keys[c.keys.indexOfLast { it.t <= local }.coerceIn(0, c.keys.size - 2)]
    fun set(e: List<Float>) = st.liveEdit(c.id) { cl -> cl.copy(keys = cl.keys.map { if (it.t == k.t) it.copy(ease = e) else it }) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        BezierEditor(k.ease, ::set)
        Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Ease.presets.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (n, e) -> Pill(onClick = { st.checkpoint(); set(e) }, selected = k.ease == e) { Text(n) } }
                }
            }
        }
    }
}

@Composable
private fun BezierEditor(ease: List<Float>, onChange: (List<Float>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val cur by rememberUpdatedState(ease); val cb by rememberUpdatedState(onChange)
    Canvas(Modifier.size(132.dp).clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHighest)
        .pointerInput(Unit) {
            var which = 0
            fun px(x: Float, y: Float) = Offset(x * size.width, (1.25f - y) / 1.5f * size.height)
            detectDragGestures(onDragStart = { o ->
                which = if ((o - px(cur[0], cur[1])).getDistance() <= (o - px(cur[2], cur[3])).getDistance()) 0 else 2
            }) { ch, _ ->
                ch.consume()
                val x = (ch.position.x / size.width).coerceIn(0f, 1f); val y = 1.25f - ch.position.y / size.height * 1.5f
                val e = cur.toMutableList(); e[which] = x; e[which + 1] = y.coerceIn(-0.25f, 1.25f); cb(e)
            }
        }) {
        fun px(x: Float, y: Float) = Offset(x * size.width, (1.25f - y) / 1.5f * size.height)
        val a = px(0f, 0f); val b = px(1f, 1f); val p1 = px(ease[0], ease[1]); val p2 = px(ease[2], ease[3])
        drawLine(cs.outline, a, p1, 2.dp.toPx()); drawLine(cs.outline, b, p2, 2.dp.toPx())
        drawPath(Path().apply { moveTo(a.x, a.y); cubicTo(p1.x, p1.y, p2.x, p2.y, b.x, b.y) }, cs.primary, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(cs.tertiary, 9.dp.toPx(), p1); drawCircle(cs.tertiary, 9.dp.toPx(), p2)
    }
}
