package dev.nezha.nook.sidebar

import android.util.Log
import androidx.core.util.AtomicFile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.lib.state.Middleware

/**
 * Owns spaces, folders and per-tab Zen metadata. Persisted to sidebar.json
 * (atomic write, 1 s debounce) with sidebar.json.prev holding the previous good version.
 */
class SidebarStore(dir: File, private val scope: CoroutineScope) {
    private val file = AtomicFile(File(dir, "sidebar.json"))
    private val backup = File(dir, "sidebar.json.prev") // not .bak: AtomicFile uses and deletes that name
    private val writeLock = Any()
    private var pendingSave: Job? = null

    private val _state = MutableStateFlow(load().withValidSpaces())
    val state: StateFlow<Sidebar> = _state.asStateFlow()

    /** Metadata of the last removed tabs, so undoing the close can put pins back where they were. */
    var lastRemoved: Map<String, TabMeta> = emptyMap()
        private set

    fun update(transform: (Sidebar) -> Sidebar) {
        val before = _state.value
        _state.update(transform)
        if (_state.value != before) scheduleSave()
    }

    /** Write now; call when the app goes to the background so a pending debounce isn't lost. */
    fun flush() {
        pendingSave?.cancel()
        write(_state.value)
    }

    private fun scheduleSave() {
        pendingSave?.cancel()
        pendingSave = scope.launch(Dispatchers.IO) {
            delay(1_000)
            write(_state.value)
        }
    }

    private fun write(sidebar: Sidebar) = synchronized(writeLock) {
        if (file.baseFile.exists()) file.baseFile.copyTo(backup, overwrite = true)
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(Sidebar.serializer(), sidebar).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            Log.e(TAG, "sidebar save failed", e)
        }
    }

    private fun load(): Sidebar {
        for (source in listOf({ file.readFully() }, { backup.readBytes() })) {
            try {
                return json.decodeFromString(Sidebar.serializer(), source().decodeToString())
            } catch (_: java.io.FileNotFoundException) {
                // first run, or no backup yet
            } catch (e: Exception) {
                Log.e(TAG, "sidebar load failed, trying backup", e)
            }
        }
        return Sidebar()
    }

    /** Mirrors tab additions/removals from the BrowserStore into tabMeta, in the same dispatch. */
    fun middleware(): Middleware<BrowserState, BrowserAction> = { store, next, action ->
        val before = store.state.tabs
        next(action)
        val after = store.state.tabs
        if (before !== after) {
            val afterIds = after.map { it.id }
            val beforeIds = before.mapTo(HashSet()) { it.id }
            val removed = beforeIds - afterIds.toSet()
            val added = afterIds.filter { it !in beforeIds }
            if (removed.isNotEmpty()) lastRemoved = _state.value.tabMeta.filterKeys { it in removed }
            if (removed.isNotEmpty() || added.isNotEmpty()) {
                val contexts = after.associate { it.id to it.contextId }
                update { it.onTabsChanged(removed, added, contexts) }
            }
        }
    }

    private companion object {
        const val TAG = "SidebarStore"
        val json = Json { ignoreUnknownKeys = true }
    }
}
