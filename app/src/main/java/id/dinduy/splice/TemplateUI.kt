package id.dinduy.splice

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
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

    /** Simpan proyek preview (pertama kali: commit paket; sesudahnya: perbarui). */
    fun save(s: TemplateSession, onFail: () -> Unit = {}, onSaved: (Project) -> Unit) {
        if (saving) return
        saving = true
        val app = s.app
        scope.launch {
            try {
                val p = if (!s.saved) {
                    val t = TemplateInstall(s.project, s.install.dir, s.install.warnings)
                    TemplatePackageManager.commit(app.ctx, t, app.repo).also { s.saved = true; if (pending === s.install) pending = null }
                } else s.project.copy(ts = System.currentTimeMillis()).also { app.repo.save(it) }
                app.noteEdited(p)
                onSaved(p)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Toasts.show("Could not save this template"); onFail() }
            finally { saving = false }
        }
    }

    /** Aman dipanggil setelah [save]: folder yang sudah disimpan tidak punya penanda pending. */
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
