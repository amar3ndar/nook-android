package dev.nezha.nook.sidebar

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.nezha.nook.components
import mozilla.components.lib.state.ext.observeAsComposableState

/** Marks a tab that has its own cookies. */
@Composable
fun IsolatedMark(modifier: Modifier = Modifier) {
    Text("❄", modifier.semantics { contentDescription = "Isolated tab" }, color = MaterialTheme.colorScheme.primary)
}

/** "Isolated tab closed · Undo", shown for the few seconds before its data is wiped. */
@Composable
fun UndoCloseBar() {
    val c = LocalContext.current.components
    val show by c.store.observeAsComposableState { c.undoableIsolatedTab(it) }
    if (!show) return
    Surface(
        Modifier.fillMaxWidth().padding(8.dp), RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Isolated tab closed", Modifier.weight(1f))
            TextButton({ c.undoCloseTab() }) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}
