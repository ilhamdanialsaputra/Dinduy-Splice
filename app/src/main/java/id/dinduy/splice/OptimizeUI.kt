package id.dinduy.splice

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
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

private fun statusOf(i: ProxyStore.Info?): String {
    if (i == null) return "Waiting"
    if (i.v == ProxyStore.VSt.FAILED || i.a == ProxyStore.ASt.FAILED) return "Problem: " + i.msg
    if (i.v == ProxyStore.VSt.BUILDING || i.a == ProxyStore.ASt.BUILDING) return (if (i.a == ProxyStore.ASt.BUILDING) "Extracting audio " else "Optimizing ") + (i.progress * 100).toInt() + "%"
    if (i.v == ProxyStore.VSt.READY && (i.a == ProxyStore.ASt.READY || i.a == ProxyStore.ASt.ABSENT)) return "Ready"
    if (i.msg.isNotEmpty()) return i.msg
    return "Waiting"
}

/** Layar penuh "Optimizing media": progres nyata + ETA; "Preview anyway" supaya tidak terjebak. */
@Composable
fun OptimizingOverlay(ed: EditorState) {
    val m = LocalMotion.current
    AnimatedVisibility(
        ed.gateShow,
        enter = fadeIn(m.spatial()) + scaleIn(m.bounce(2), .94f),
        exit = fadeOut(m.spatial()) + scaleOut(m.spatial(), .97f),
    ) { OptimizingPage(ed) }
}

@Composable
private fun OptimizingPage(ed: EditorState) {
    val c = MaterialTheme.colorScheme
    val tick by ProxyStore.tick.collectAsState()
    val need = ed.gate
    val paths = need?.all ?: emptyList()
    // tick dibaca supaya recompose saat progres berubah
    val infos = remember(tick, paths) { paths.map { it to ProxyStore.infoOf(it) } }
    var sum = 0f; var eta = 0L; var anyFail = false
    for ((_, i) in infos) {
        if (i == null) continue
        val done = i.v == ProxyStore.VSt.READY && (i.a == ProxyStore.ASt.READY || i.a == ProxyStore.ASt.ABSENT)
        sum += if (done) 1f else i.progress
        if (i.etaMs > 0) eta += i.etaMs
        if (i.v == ProxyStore.VSt.FAILED || i.a == ProxyStore.ASt.FAILED) anyFail = true
    }
    val frac = if (infos.isEmpty()) 0f else (sum / infos.size).coerceIn(0f, 1f)
    val none = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().background(c.surface).clickable(none, null) { }) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = statusTop() + 40.dp, bottom = 24.dp + navBottom()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Loader(Modifier.size(72.dp))
            Spacer(Modifier.height(20.dp))
            Text("Optimizing media", fontSize = 28.sp, fontWeight = FontWeight(800), letterSpacing = (-.6).sp)
            Spacer(Modifier.height(8.dp))
            Text(
                "Heavy clips are converted to a light preview copy so playback stays smooth. Your export always uses the original files at full quality.",
                color = c.onSurfaceVariant, fontSize = 14.sp,
            )
            Spacer(Modifier.height(24.dp))
            Wavy({ frac })
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text((frac * 100).toInt().toString() + "%", fontSize = 16.sp, fontWeight = FontWeight(750))
                Text(if (anyFail) "Something went wrong" else if (eta > 0) "About " + max(1L, (eta + 500L) / 1000L) + " s left" else "Estimating…", color = c.onSurfaceVariant, fontSize = 14.sp)
            }
            Spacer(Modifier.height(20.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for ((idx, pair) in infos.withIndex()) {
                    val (path, info) = pair
                    val top = if (idx == 0) 24.dp else 8.dp; val bot = if (idx == infos.lastIndex) 24.dp else 8.dp
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bot, bot)).background(c.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(File(path).name, fontWeight = FontWeight(650), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(statusOf(info), color = c.onSurfaceVariant, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val why = need?.reasons?.get(path)
                        if (why != null) Text(why, color = c.onSurfaceVariant, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (ed.gateForPlay) Btn("Cancel", { ed.cancelGate() }, Modifier.weight(1f), kind = BK.Tonal)
                Btn("Preview anyway", { ed.previewAnyway() }, Modifier.weight(1f), kind = if (anyFail) BK.Primary else BK.Out)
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
