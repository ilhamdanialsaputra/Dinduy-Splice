package id.dinduy.splice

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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Warning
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.max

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

/** Status satu file, ditulis untuk orang awam (detail teknis tetap ada di Diagnostics). */
private fun friendlyStatus(i: ProxyStore.Info?): String {
    if (i == null) return "Waiting in line"
    val pct = (i.progress * 100).toInt()
    if (i.v == ProxyStore.VSt.FAILED || i.a == ProxyStore.ASt.FAILED) return "This one couldn't be optimized. You can still play it, but playback may be less smooth."
    if (i.msg == "Source file missing") return "This file can't be found. It may have been moved or deleted."
    if (i.msg.startsWith("Paused")) return "Taking a short break to keep your phone cool. Back in a moment."
    if (i.msg.startsWith("Interrupted")) return "Interrupted. Trying again…"
    if (i.fBuilding) return "Preparing timeline thumbnails · $pct%"
    if (i.v == ProxyStore.VSt.BUILDING || i.a == ProxyStore.ASt.BUILDING)
        return (if (i.a == ProxyStore.ASt.BUILDING) "Preparing the audio" else "Creating a lightweight copy") + " · $pct%"
    if (i.allDone) return "Ready to use"
    return "Waiting in line"
}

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

private fun etaText(ms: Long): String {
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
 * The optimize screen. [importing] = (done, total) while the picked files are still being copied (new project flow),
 * null once only the lightweight-copy work is left. Progress is real: copy phase fills the first 30 %, proxies the rest.
 */
@Composable
fun OptimizingPage(need: ProxyNeed?, canCancel: Boolean, importing: Pair<Int, Int>?, skipLabel: String, onSkip: () -> Unit, onCancel: () -> Unit, copyPhase: Boolean = false) {
    val c = MaterialTheme.colorScheme; val m = LocalMotion.current
    val tick by ProxyStore.tick.collectAsState()
    val paths = need?.all ?: emptyList()
    // tick is read so we recompose whenever progress changes
    val infos = remember(tick, paths) { paths.map { it to ProxyStore.infoOf(it) } }
    var sum = 0f; var eta = 0L; var anyFail = false
    for ((_, i) in infos) {
        if (i == null) continue
        sum += if (i.allDone) 1f else i.progress
        if (i.etaMs > 0) eta += i.etaMs
        if (i.v == ProxyStore.VSt.FAILED || i.a == ProxyStore.ASt.FAILED) anyFail = true
    }
    val optFrac = if (infos.isEmpty()) 1f else (sum / infos.size).coerceIn(0f, 1f)
    val frac = if (importing != null) .3f * importing.first / importing.second.coerceAtLeast(1) else if (!copyPhase) optFrac else if (need == null) .3f else .3f + .7f * optFrac
    val shown by animateFloatAsState(frac, m.spatial(), label = "frac")
    val none = remember { MutableInteractionSource() }

    val spin by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "spin")

    val mood = when {
        anyFail -> "Some files had trouble"
        importing != null -> "Copying files"
        frac < .5f -> "Just getting started"
        frac < .8f -> "Making progress"
        frac < .98f -> "Almost done"
        else -> "All set"
    }
    val timeLeft = when {
        anyFail -> "You can still preview"
        importing != null -> "${importing.first} of ${importing.second} files"
        eta > 0 -> etaText(eta)
        infos.isEmpty() -> "Opening the editor…"
        else -> "Estimating time…"
    }

    Box(Modifier.fillMaxSize().background(c.surface).clickable(none, null) { }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = statusTop() + 32.dp, bottom = 24.dp + navBottom()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            // ---- Hero: spinning shapes + morphing loader ----
            Stagger(0) {
                Box(Modifier.size(190.dp), Alignment.Center) {
                    ShapeIcon("cookie", c.primaryContainer, Modifier.size(168.dp), rotation = spin)
                    ShapeIcon("flower", c.tertiaryContainer, Modifier.size(64.dp).align(Alignment.TopEnd), rotation = -spin * 1.5f)
                    ShapeIcon("sunny", c.secondaryContainer, Modifier.size(48.dp).align(Alignment.BottomStart), rotation = spin * 2f)
                    Loader(Modifier.size(76.dp), c.onPrimaryContainer)
                }
            }
            Spacer(Modifier.height(20.dp))
            Stagger(1) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (importing != null) "IMPORTING MEDIA" else "OPTIMIZING MEDIA", color = c.primary, fontSize = 12.sp, fontWeight = FontWeight(750), letterSpacing = 1.2.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Getting your media ready", fontSize = 32.sp, lineHeight = 36.sp, fontWeight = FontWeight(800), letterSpacing = (-.8).sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Large videos can make playback stutter, so we create a lightweight copy just for previewing. Editing stays smooth.",
                        color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))

            // ---- Big progress card ----
            Stagger(2) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.surfaceContainerHigh).padding(horizontal = 22.dp, vertical = 20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text((shown * 100).toInt().toString() + "%", fontSize = 52.sp, lineHeight = 52.sp, fontWeight = FontWeight(800), letterSpacing = (-1.5).sp, color = c.primary)
                        Column(horizontalAlignment = Alignment.End) {
                            Text(mood, fontSize = 15.sp, fontWeight = FontWeight(700), textAlign = TextAlign.End)
                            Text(timeLeft, color = c.onSurfaceVariant, fontSize = 13.sp, textAlign = TextAlign.End)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Wavy({ shown })
                }
            }
            Spacer(Modifier.height(10.dp))

            // ---- Reassurance: originals are safe ----
            Stagger(3) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(if (anyFail) c.errorContainer else c.tertiaryContainer).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fg = if (anyFail) c.onErrorContainer else c.onTertiaryContainer
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(fg.copy(alpha = .12f)), Alignment.Center) {
                        Ic(if (anyFail) Icons.Rounded.Warning else Icons.Rounded.Info, tint = fg)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (anyFail) "Something didn't go smoothly" else "Your originals are safe", color = fg, fontSize = 15.sp, fontWeight = FontWeight(700))
                        Text(
                            if (anyFail) "Tap \"$skipLabel\" to keep editing. Playback may be less smooth."
                            else "This copy is only used for previewing. Exports always use your original files at full quality.",
                            color = fg, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))

            // ---- File list ----
            if (importing != null || infos.isNotEmpty()) Text(
                if (importing != null) "Importing ${importing.second} ${if (importing.second == 1) "file" else "files"}"
                else if (infos.size == 1) "1 file is being prepared" else "${infos.size} files are being prepared",
                Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 8.dp), color = c.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight(700), letterSpacing = .3.sp,
            )
            val shapes = listOf("cookie", "flower", "sunny", "heart")
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((idx, pair) in infos.withIndex()) {
                    val (path, info) = pair
                    Stagger(minOf(idx, 5) + 4) {
                        val top = if (idx == 0) 28.dp else 10.dp; val bot = if (idx == infos.lastIndex) 28.dp else 10.dp
                        val done = info?.allDone == true
                        val failed = info != null && (info.v == ProxyStore.VSt.FAILED || info.a == ProxyStore.ASt.FAILED)
                        val own by animateFloatAsState(if (done) 1f else (info?.progress ?: 0f).coerceIn(0f, 1f), m.spatial(), label = "own")
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bot, bot)).background(c.surfaceContainer).padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(48.dp), Alignment.Center) {
                                ShapeIcon(shapes[idx % shapes.size], if (failed) c.errorContainer else if (done) c.primary else c.secondaryContainer, Modifier.size(48.dp), rotation = if (done) 0f else spin * (if (idx % 2 == 0) 3f else -3f))
                                if (done) Ic(Icons.Rounded.Check, tint = c.onPrimary, size = 22.dp)
                                if (failed) Ic(Icons.Rounded.Warning, tint = c.onErrorContainer, size = 20.dp)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(File(path).name, fontWeight = FontWeight(700), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(friendlyStatus(info), color = if (failed) c.error else c.onSurfaceVariant, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                if (!done && !failed) {
                                    Box(Modifier.fillMaxWidth().padding(top = 3.dp).height(6.dp).clip(RoundedCornerShape(50)).background(c.primaryContainer)) {
                                        Box(Modifier.fillMaxWidth(own).height(6.dp).clip(RoundedCornerShape(50)).background(c.primary))
                                    }
                                }
                                val why = friendlyReasons(need?.reasons?.get(path))
                                if (why != null && !done) Text(why, color = c.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))

            // ---- Buttons ----
            Stagger(6) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (canCancel) Btn("Cancel", onCancel, Modifier.weight(1f), kind = BK.Tonal)
                        if (importing == null) Btn(skipLabel, onSkip, Modifier.weight(1f), kind = if (anyFail) BK.Primary else BK.Pc)
                    }
                    if (!anyFail && importing == null && infos.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text("Don't want to wait? \"$skipLabel\" works, but playback may stutter until this finishes.", color = c.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp, textAlign = TextAlign.Center)
                    }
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
    PageScaffold("Diagnostics", onClose) {
        Btn("Copy report", {
            runCatching {
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm.setPrimaryClip(ClipData.newPlainText("Dinduy Splice report", Diag.report(ctx)))
            }
            Toasts.show("Report copied")
        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.ContentCopy)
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
