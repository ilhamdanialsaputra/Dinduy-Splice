package id.dinduy.splice

import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/**
 * New project flow (after the Android photo picker returns): copy the picked files into app storage, build the project,
 * then wait on the "optimizing media" screen until the lightweight preview copies are ready. Only then the editor opens.
 *
 * Nothing is added to the media library: the files belong to this project only. If the user backs out, every copied file is removed again.
 */
@Composable
fun PrepareScreen(app: AppState, uris: List<Uri>, isClosing: () -> Boolean, onCancel: () -> Unit, onReady: (Project) -> Unit) {
    var done by remember { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(true) }
    var need by remember { mutableStateOf<ProxyNeed?>(null) }
    var skip by remember { mutableStateOf(false) }
    val ready by rememberUpdatedState(onReady)
    val cancel by rememberUpdatedState(onCancel)

    LaunchedEffect(Unit) {
        val t0 = SystemClock.uptimeMillis()
        val got = ArrayList<Asset>(); var handed = false
        try {
            for (u in uris) {
                if (isClosing()) return@LaunchedEffect
                try { got += importUri(app.ctx, u) }
                catch (e: CancellationException) { throw e }
                catch (e: Throwable) { Toasts.show(if (e is java.io.IOException) friendly(e) else "Could not read that file") }
                done++
            }
            if (got.isEmpty()) { cancel(); return@LaunchedEffect }
            val proj = newProjectFrom(app, got)
            importing = false
            var n = withContext(Dispatchers.Default) { ProxyStore.pendingFor(app.ctx, proj) }
            need = n
            while (!isClosing() && !skip && !n.empty) {
                delay(250)
                n = withContext(Dispatchers.Default) { ProxyStore.pendingFor(app.ctx, proj) }
                need = n
            }
            // keep the screen up long enough to read, even when nothing needed optimizing
            val left = 1100L - (SystemClock.uptimeMillis() - t0)
            if (left > 0L) delay(left)
            if (isClosing()) return@LaunchedEffect
            app.repo.save(proj)
            handed = true
            ready(proj)
        } finally {
            if (!handed) withContext(NonCancellable + Dispatchers.IO) {
                for (a in got) { a.path?.let { ProxyStore.remove(app.ctx, it); runCatching { File(it).delete() } }; a.thumb?.let { runCatching { File(it).delete() } } }
            }
        }
    }

    OptimizingPage(need, true, if (importing) done to uris.size else null, "Open editor now", { skip = true }, { cancel() }, copyPhase = true)
}
