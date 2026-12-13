package id.dinduy.splice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

/** Ketik teks langsung dari preview: layar redup + kursor + keyboard, preview ikut berubah tiap huruf. */
@Composable
internal fun TextEditOverlay(ed: EditorState) {
    val id = ed.textEditId ?: return
    val start = remember(id) { ed.clipOf(id)?.tx?.text } ?: return
    var tf by remember(id) { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    fun done() { ed.commit(); ed.textEditId = null }
    Dialog(::done, DialogProperties(usePlatformDefaultWidth = false)) {
        // di dalam Dialog supaya focus & keyboard milik window dialog
        val fr = remember { FocusRequester() }
        val kb = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) { delay(150); runCatching { fr.requestFocus() }; kb?.show() }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.45f)).imePadding()) {
            TextButton(::done, Modifier.align(Alignment.TopEnd).padding(8.dp)) { Text("Done", color = Color.White, fontSize = 16.sp) }
            BasicTextField(
                tf,
                { v -> tf = v; ed.modify(id) { it.copy(tx = it.tx!!.copy(text = v.text)) } },
                Modifier.align(Alignment.Center).fillMaxWidth().padding(24.dp).focusRequester(fr),
                textStyle = TextStyle(color = Color.White, fontSize = 28.sp, fontWeight = FontWeight(700), textAlign = TextAlign.Center),
                cursorBrush = SolidColor(Color.White),
            )
        }
    }
}
