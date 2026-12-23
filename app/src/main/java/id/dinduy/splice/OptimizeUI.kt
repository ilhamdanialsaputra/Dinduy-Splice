package id.dinduy.splice

import kotlinx.coroutines.launch
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Teks fase export: "Rendering · about 12 s left". */
fun exportPhaseText(r: ExportState.Run?): String {
    if (r == null) return "Preparing"
    val ph = when (r.phase) {
        ExportPhase.Queued -> "Waiting to start"
        ExportPhase.Preparing -> "Preparing"
        ExportPhase.Rendering -> "Rendering"
        ExportPhase.Finalizing -> "Finalizing"
        ExportPhase.Saving -> "Saving to gallery"
    }
    val eta = if (r.etaMs > 0L) " · about " + max(1L, (r.etaMs + 500L) / 1000L) + " s left" else ""
    return ph + eta
}

/** Status kecil "Preparing" di atas stage selama prime-then-play. */
@Composable
fun PreparingPill(ed: EditorState, modifier: Modifier = Modifier) {
    val m = LocalMotion.current; val c = MaterialTheme.colorScheme
    Box(modifier) {
        AnimatedVisibility(ed.preparing && !ed.gateShow, enter = fadeIn(m.spatial()) + scaleIn(m.bounce(2), .8f), exit = fadeOut(m.spatial()) + scaleOut(m.spatial(), .9f)) {
            Row(
                Modifier.clip(RoundedCornerShape(20.dp)).background(c.inverseSurface).padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Loader(Modifier.size(20.dp), c.inverseOnSurface)
                Text("Preparing", color = c.inverseOnSurface, fontSize = 14.sp, fontWeight = FontWeight(650))
            }
        }
    }
}

/* ---------- Halaman "Optimizing media": bahasa awam + gaya Material 3 Expressive ---------- */

/** Alasan teknis ("3840x2160", "HEVC", "60 fps"…) diterjemahkan jadi kata sehari-hari. */
private fun friendlyReasons(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val out = LinkedHashSet<String>()
    for (p in raw.split(", ")) {
        val s = p.trim().lowercase()
        out.add(when {
            s.startsWith("resolution") -> "very high resolution"
            s.endsWith("fps") -> "high frame rate"
            s.contains("layers decoded") || s.contains("combined load") -> "several videos playing at once"
            s == "hdr" || s == "10-bit" -> "HDR / rich color"
            s.startsWith("keyframes") -> "hard to scrub"
            s.startsWith("variable frame") -> "unstable frame rate"
            else -> "uncommon video format"
        })
    }
    return "Why it's heavy: " + out.joinToString(" · ")
}

internal fun etaText(ms: Long): String {
    val s = max(1L, (ms + 500L) / 1000L)
    return when { s <= 5L -> "Just a few seconds left"; s < 90L -> "About $s seconds left"; else -> "About ${(s + 30L) / 60L} minutes left" }
}

/** Muncul berurutan (fade + naik + membesar) supaya halaman terasa hidup. */
@Composable
private fun Stagger(i: Int, content: @Composable () -> Unit) {
    val m = LocalMotion.current
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(70L * i); on = true }
    AnimatedVisibility(on, enter = fadeIn(m.spatial()) + slideInVertically(m.bounce(2)) { it / 3 } + scaleIn(m.bounce(2), .92f)) { content() }
}

/** Full-screen "Optimizing media" gate inside the editor (shown while playing / stacking heavy clips). */
@Composable
fun OptimizingOverlay(ed: EditorState) {
    val m = LocalMotion.current
    AnimatedVisibility(
        ed.gateShow,
        enter = fadeIn(m.spatial()) + scaleIn(m.bounce(2), .94f),
        exit = fadeOut(m.spatial()) + scaleOut(m.spatial(), .97f),
    ) { OptimizingPage(ed.gate, ed.gateForPlay, null, "Preview now", { ed.previewAnyway() }, { ed.cancelGate() }) }
}

/**
 * Cookie 9 lobus untuk bentuk besar di halaman ini. Bentuk "cookie" milik editor hanya 110 titik (cukup untuk ikon kecil, tapi pada ukuran
 * layar penuh sisinya terlihat bersegi), jadi di sini permukaannya dibuat dari 720 titik: mulus.
 */
@Composable
private fun SmoothCookie(color: Color, modifier: Modifier, rotation: Float) {
    val path = remember {
        androidx.compose.ui.graphics.Path().apply {
            val n = 720
            for (i in 0 until n) {
                val a = i.toDouble() / n * PI * 2; val r = 38.0 + 5.0 * cos(9 * a)
                val x = (cos(a) * r).toFloat(); val y = (sin(a) * r).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
    }
    androidx.compose.foundation.Canvas(modifier) {
        val k = size.minDimension / 100f
        translate(size.width / 2, size.height / 2) { rotate(rotation, Offset.Zero) { scale(k, k, Offset.Zero) { drawPath(path, color) } } }
    }
}

/**
 * The optimize screen. [importing] = (done, total) while the picked files are still being copied (new project flow),
 * null once only the lightweight-copy work is left. Progress is real: copy phase fills the first 30 %, proxies the rest.
 *
 * Tata letak: murni teks (tanpa kartu / bingkai), rata kiri. Satu bentuk Material 3 Expressive besar terpotong di pojok kanan atas,
 * label kecil, judul, angka persen raksasa, lalu satu gelombang loading untuk SEMUA file sekaligus (bukan per video).
 */
@Composable
fun OptimizingPage(need: ProxyNeed?, canCancel: Boolean, importing: Pair<Int, Int>?, skipLabel: String, onSkip: () -> Unit, onCancel: () -> Unit, copyPhase: Boolean = false) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val tick by ProxyStore.tick.collectAsState()
    val paths = need?.all ?: emptyList()
    // Total tetap: ProxyNeed hanya berisi file yang BELUM siap, jadi tiap file selesai ia hilang dari daftar. Kalau persen dihitung dari
    // daftar itu saja, angkanya mulai dari 0 lagi untuk video berikutnya. Maka semua file yang pernah terlihat dihitung, yang sudah hilang = selesai.
    val seen = remember { LinkedHashSet<String>() }
    seen.addAll(paths)
    val pending = paths.toHashSet()
    tick // dibaca supaya recompose tiap progres berubah
    var sum = 0f; var eta = 0L; var anyFail = false
    for (path in seen) {
        if (path !in pending) { sum += 1f; continue }
        val i = ProxyStore.infoOf(path) ?: continue
        sum += if (i.allDone) 1f else i.progress
        if (i.etaMs > 0) eta += i.etaMs
        if (i.v == ProxyStore.VSt.FAILED || i.a == ProxyStore.ASt.FAILED) anyFail = true
    }
    val optFrac = if (seen.isEmpty()) 1f else (sum / seen.size).coerceIn(0f, 1f)
    val frac = if (importing != null) .3f * importing.first / importing.second.coerceAtLeast(1) else if (!copyPhase) optFrac else if (need == null) .3f else .3f + .7f * optFrac
    val shown by animateFloatAsState(frac, m.spatial(), label = "frac")
    val none = remember { MutableInteractionSource() }

    val spin by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(32000, easing = LinearEasing)), label = "spin")

    val note = when {
        anyFail -> "Some files couldn't be optimized. You can still preview them, but playback may be less smooth."
        importing != null -> "${importing.first} of ${importing.second} files"
        eta > 0 -> etaText(eta)
        seen.isEmpty() -> "Opening the editor…"
        else -> "Estimating time…"
    }
    val ui = remember { TextStyle(fontFamily = UiFont) }

    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface).clickable(none, null) { }) {
        // ukuran tipografi mengikuti lebar layar; TETAP selama proses (tidak melompat saat angka berubah)
        val bigSp = ((maxWidth.value - 56f) / 2.6f).coerceIn(72f, 150f)
        val headSp = (maxWidth.value * .105f).coerceIn(34f, 46f)

        // ---- bentuk besar terpotong di pojok kanan atas ----
        Box(Modifier.align(Alignment.TopEnd).offset(x = 140.dp, y = (-96).dp)) {
            Stagger(0) { SmoothCookie(c.primary, Modifier.size(380.dp), spin) }
        }

        Column(Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(bottom = 28.dp + navBottom())) {
            Spacer(Modifier.weight(.8f))
            Stagger(1) {
                Column {
                    Text(if (importing != null) "Importing media" else "Optimizing media", style = ui, color = c.onSurfaceVariant, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight(500))
                    Text(if (anyFail) "Something went wrong" else "Getting your media ready", style = ui, color = c.onSurface, fontSize = headSp.sp, lineHeight = (headSp * 1.14f).sp, letterSpacing = (-.4).sp, fontWeight = FontWeight(600))
                }
            }
            Stagger(2) {
                Row {
                    Text(
                        (shown * 100).toInt().toString(), Modifier.alignByBaseline(), style = ui, color = c.onSurface,
                        fontSize = bigSp.sp, lineHeight = (bigSp * .95f).sp, letterSpacing = (-bigSp * .02f).sp, fontWeight = FontWeight(600),
                        softWrap = false, maxLines = 1,
                    )
                    Text("%", Modifier.alignByBaseline().padding(start = 4.dp), style = ui, color = c.onSurface, fontSize = (bigSp * .45f).sp, fontWeight = FontWeight(600), softWrap = false, maxLines = 1)
                }
            }
            Stagger(3) { Text(note, style = ui, color = if (anyFail) c.error else c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight(500)) }

            Spacer(Modifier.weight(.2f))
            // ---- satu gelombang loading untuk semua file ----
            Stagger(4) { Wavy({ shown }, Modifier.fillMaxWidth().height(36.dp), stroke = 8.dp, amplitude = 10.dp, wavelength = 36.dp) }
            Spacer(Modifier.height(20.dp))
            Stagger(5) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Btn("Cancel", if (canCancel) onCancel else onSkip, Modifier.weight(1f), kind = BK.Tonal)
                    if (anyFail && importing == null) Btn("Continue", onSkip, Modifier.weight(1f), kind = BK.Primary)
                }
            }
        }
    }
}

/** Halaman penuh Diagnostics (Settings): satu-satunya jalur data balik dari perangkat. */
@Composable
fun DiagnosticsPage(onClose: () -> Unit) {
    val c = MaterialTheme.colorScheme; val ctx = LocalContext.current
    val stats by Diag.stats.collectAsState()
    val tick by ProxyStore.tick.collectAsState()
    var log by remember { mutableStateOf(Diag.lines()) }
    var exp by remember { mutableStateOf(Diag.exportLines()) }
    var budget by remember { mutableStateOf(CodecBudget.describe()) }
    LaunchedEffect(Unit) { while (true) { log = Diag.lines(); exp = Diag.exportLines(); budget = CodecBudget.describe(); delay(1000) } }
    val mono = FontFamily.Monospace
    val small = @Composable { t: String -> Text(t, fontSize = 11.sp, fontFamily = mono, color = c.onSurfaceVariant) }
    val benchScope = androidx.compose.runtime.rememberCoroutineScope()
    PageScaffold("Diagnostics", onClose) {
        Btn("Load benchmark project", {
            benchScope.launch {
                runCatching { installBenchmark(ctx) }
                    .onSuccess { Toasts.show("BENCHMARK v1 is ready on Home") }
                    .onFailure { Toasts.show("Benchmark failed: ${it.message}") }
            }
        }, Modifier.fillMaxWidth(), icon = Sym.Speed)
        Btn("Copy report", {
            runCatching {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Dinduy Splice report", Diag.report(ctx)))
            }
            Toasts.show("Report copied")
        }, Modifier.fillMaxWidth(), icon = Sym.ContentCopy)
        Cap("Preview")
        Text(
            "${stats.fps} fps · ${stats.drops} dropped/s · decoders ${stats.decActive}/${stats.decBudget}\n" +
                "clock ${stats.clockMode} · audio ${stats.audioMode} · underruns ${stats.underruns}\n" +
                "A/V drift ${stats.driftMs} ms · thermal ${stats.thermal} · last prepare ${stats.prepareMs} ms\n" +
                "decode capacity ${String.format("%.1f", DeviceCaps.decodeUnits)} × 1080p30",
            fontSize = 13.sp, fontFamily = mono,
        )
        Cap("Sources")
        if (stats.sources.isEmpty()) small("none active") else for (s in stats.sources) small(s)
        Cap("Codec budget")
        for (l in budget) small(l)
        Cap("Proxy media")
        val lines = remember(tick) { ProxyStore.describe() }
        for (l in lines) small(l)
        Cap("Export log")
        if (exp.isEmpty()) small("no export yet") else for (l in exp.takeLast(60)) small(l)
        Cap("Log")
        for (l in log.takeLast(120)) small(l)
    }
}
