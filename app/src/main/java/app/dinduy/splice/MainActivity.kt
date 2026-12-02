package app.dinduy.splice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DinduyTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { App() } } }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun App() {
    val appCtx = applicationContextOf()
    val store = remember { Store(appCtx) }
    var projects by remember { mutableStateOf(store.loadAll()) }
    var open by remember { mutableStateOf<Project?>(null) }
    var sharedKey by remember { mutableStateOf("") }

    SharedTransitionLayout {
        AnimatedContent(open, transitionSpec = { EnterTransition.None togetherWith ExitTransition.None }, label = "nav") { cur ->
            val scope = this
            val bounds = BoundsTransform { _, _ -> spring(0.78f, 330f) }
            fun mod(key: String): @Composable () -> Modifier = {
                Modifier.sharedBounds(
                    rememberSharedContentState("p-$key"), scope,
                    enter = EnterTransition.None, exit = ExitTransition.None, boundsTransform = bounds,
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                    clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(36.dp))
                )
            }
            if (cur == null) {
                HomeScreen(
                    projects, shared = { id -> mod(id)() },
                    onOpen = { sharedKey = it.id; open = it },
                    onNew = {
                        val p = Project(name = "Proyek ${projects.size + 1}")
                        store.save(p); projects = store.loadAll(); sharedKey = "new"; open = p
                    },
                    onDelete = { store.delete(it.id); projects = store.loadAll() }
                )
            } else {
                EditorScreen(cur, store, mod(sharedKey)()) { p ->
                    store.save(p.copy(modified = System.currentTimeMillis()))
                    projects = store.loadAll(); sharedKey = p.id; open = null
                }
            }
        }
    }
}

@Composable
private fun applicationContextOf() = LocalContext.current.applicationContext
