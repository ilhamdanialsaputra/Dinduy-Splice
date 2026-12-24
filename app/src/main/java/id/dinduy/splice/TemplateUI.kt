package id.dinduy.splice

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Satu pintu impor untuk file picker DAN "Buka dengan". Hidup selama proses (bukan selama Activity),
 * jadi ekstraksi tidak batal dan preview tidak hilang bila Activity dibuat ulang.
 */
object TemplateImport {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var busy by mutableStateOf(false); private set
    var saving by mutableStateOf(false); private set
    /** paket yang sudah diekstrak dan menunggu keputusan user di halaman preview */
    var pending by mutableStateOf<TemplateInstall?>(null); private set

    fun open(ctx: Context, uri: Uri) {
        if (busy) { Toasts.show("Another template is still importing"); return }
        busy = true
        val app = ctx.applicationContext
        scope.launch {
            try { pending = TemplatePackageManager.prepare(app, uri) }
            catch (e: CancellationException) { throw e }
            catch (e: TemplateException) { Toasts.show(e.message ?: "Could not read this template") }
            catch (e: Exception) { Toasts.show("Could not open that file") }
            finally { busy = false }
        }
    }

    fun accept(app: AppState, t: TemplateInstall, onSaved: (Project) -> Unit) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                val p = TemplatePackageManager.commit(app.ctx, t, app.repo)
                if (pending === t) pending = null
                app.noteEdited(p)
                onSaved(p)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toasts.show("Could not save this template") }
            finally { saving = false }
        }
    }

    /** Aman dipanggil setelah [accept]: folder yang sudah disimpan tidak punya penanda pending. */
    fun discard(t: TemplateInstall) {
        if (pending === t) pending = null
        scope.launch(Dispatchers.IO) { TemplatePackageManager.discard(t) }
    }
}

/** Storage Access Framework. File .dinduy biasanya dilaporkan sebagai octet-stream. */
@Composable
fun rememberTemplatePicker(): () -> Unit {
    val ctx = LocalContext.current
    val l = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { TemplateImport.open(ctx, it) } }
    return { l.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
}

@Composable
fun TemplatePreviewScreen(app: AppState, t: TemplateInstall, onClose: () -> Unit, onUse: () -> Unit) {
    val p = t.project; val c = MaterialTheme.colorScheme
    val media = remember(p) { p.mediaSlots() }; val texts = remember(p) { p.textSlots() }
    PageScaffold("Template preview", onClose, bottom = {
        Btn("Use template", onUse, Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 24.dp + navBottom()).fillMaxWidth(),
            enabled = !TemplateImport.saving)
    }) {
        ProjectThumb(app, p, Modifier.fillMaxWidth().height(360.dp))
        Text(p.name, Modifier.padding(top = 16.dp), fontSize = 24.sp, fontWeight = FontWeight(800))
        Text("${p.canvas.rw}:${p.canvas.rh}, ${fmtS(p.dur())}, ${p.fps} fps", color = c.onSurfaceVariant)
        @Composable fun section(title: String, lines: List<String>) {
            if (lines.isEmpty()) return
            Text(title, Modifier.padding(top = 20.dp, bottom = 4.dp), fontWeight = FontWeight(700))
            lines.forEach { Text(it, color = c.onSurfaceVariant) }
        }
        section("Photos and videos to replace", media.map { it.id })
        section("Editable text", texts.map { s -> s.clips.firstOrNull()?.tx?.text ?: s.id })
        section("Adjustable controls", p.controls.orEmpty().map { it.name })
        section("Replaced or skipped during import", t.warnings)
    }
}
