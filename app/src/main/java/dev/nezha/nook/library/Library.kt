package dev.nezha.nook.library

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.nezha.nook.components
import dev.nezha.nook.sidebar.newTab
import dev.nezha.nook.ui.NookMenu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.appservices.places.BookmarkRoot
import mozilla.components.browser.state.action.RecentlyClosedAction
import mozilla.components.concept.storage.BookmarkInfo
import mozilla.components.concept.storage.BookmarkNode
import mozilla.components.concept.storage.BookmarkNodeType
import mozilla.components.concept.storage.VisitType
import mozilla.components.lib.state.ext.observeAsComposableState
import mozilla.components.support.ktx.kotlin.isUrl
import mozilla.components.support.ktx.kotlin.toNormalizedUrl

private const val PAGE = 200
private const val SEARCH_LIMIT = 100
private const val HOUR = 60 * 60 * 1000L

/** Visits that aren't pages the user went to. */
private val HIDDEN_VISITS = listOf(
    VisitType.EMBED, VisitType.FRAMED_LINK, VisitType.DOWNLOAD, VisitType.RELOAD,
    VisitType.REDIRECT_PERMANENT, VisitType.REDIRECT_TEMPORARY,
)

/** One history row; [time] is null for search results, which are pages rather than visits. */
private data class Page(val url: String, val title: String, val time: Long?)

/** Browsing history, newest first and grouped by day. Tap opens a new tab, ✕ forgets the page. */
@Composable
fun HistoryScreen(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.components
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var limit by remember { mutableIntStateOf(PAGE) }
    var version by remember { mutableIntStateOf(0) } // bumped after a delete to reload
    var pages by remember { mutableStateOf<List<Page>?>(null) }
    var more by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    LaunchedEffect(query, limit, version) {
        if (query.isBlank()) {
            val visits = c.history.getVisitsPaginated(0, limit.toLong(), HIDDEN_VISITS)
            more = visits.size == limit
            // A page visited several times in a day is listed once, at its latest visit.
            pages = visits.map { Page(it.url, it.title.orEmpty(), it.visitTime) }.distinctBy { dayLabel(it.time!!) to it.url }
        } else {
            delay(150) // typing
            more = false
            pages = withContext(Dispatchers.IO) { c.history.getSuggestions(query.trim(), SEARCH_LIMIT) }
                .map { Page(it.url, it.title.orEmpty(), null) }
        }
    }

    LibraryScaffold(
        "History", query, { query = it }, onDismiss,
        action = { TextButton({ clearing = true }) { Text("Clear…") } },
    ) {
        val list = pages ?: return@LibraryScaffold
        if (list.isEmpty()) {
            EmptyText(if (query.isBlank()) "No history yet." else "Nothing found.")
            return@LibraryScaffold
        }
        LazyColumn(Modifier.fillMaxSize()) {
            list.groupBy { p -> p.time?.let(::dayLabel) }.forEach { (day, dayPages) ->
                if (day != null) item(key = "day:$day") {
                    Text(
                        day, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(dayPages, key = { "$day ${it.url}" }) { p ->
                    val time = p.time?.let { DateUtils.formatDateTime(ctx, it, DateUtils.FORMAT_SHOW_TIME) + " · " }.orEmpty()
                    PageRow(p.title.ifBlank { p.url }, time + shortUrl(p.url), onClick = { c.newTab(p.url); onDismiss() }) {
                        GlyphButton("✕", "Remove from history") {
                            scope.launch { c.history.deleteVisitsFor(p.url); version++ }
                        }
                    }
                }
            }
            if (more) item(key = "more") { LaunchedEffect(limit) { limit += PAGE } }
        }
    }

    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Clear history") },
        text = {
            Column {
                Text("This can't be undone. Cookies and saved passwords are kept.")
                val option = @Composable { label: String, clear: suspend () -> Unit ->
                    Text(
                        label,
                        Modifier.fillMaxWidth().clickable { clearing = false; scope.launch { clear(); version++ } }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                option("Last hour") { c.history.deleteVisitsSince(System.currentTimeMillis() - HOUR) }
                option("Last 24 hours") { c.history.deleteVisitsSince(System.currentTimeMillis() - 24 * HOUR) }
                option("Everything, including recently closed tabs") {
                    c.history.deleteEverything()
                    c.store.dispatch(RecentlyClosedAction.RemoveAllClosedTabAction)
                }
            }
        },
        confirmButton = { TextButton({ clearing = false }) { Text("Cancel") } },
    )
}

/** Saved bookmarks, newest first. Added from ⋯. */
@Composable
fun BookmarksScreen(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = ctx.components
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var all by remember { mutableStateOf<List<BookmarkNode>?>(null) }
    var editing by remember { mutableStateOf<BookmarkNode?>(null) }

    // ponytail: one flat list; add folders if bookmark import or sync ever creates them.
    LaunchedEffect(version) {
        all = c.bookmarks.getTree(BookmarkRoot.Mobile.id, recursive = false)
            .onFailure { Toast.makeText(ctx, "Couldn't load bookmarks", Toast.LENGTH_SHORT).show() }
            .getOrNull()?.children.orEmpty().filter { it.type == BookmarkNodeType.ITEM }.sortedByDescending { it.dateAdded }
    }

    LibraryScaffold("Bookmarks", query, { query = it }, onDismiss) {
        val q = query.trim()
        val list = all?.filter { it.title.orEmpty().contains(q, true) || it.url.orEmpty().contains(q, true) } ?: return@LibraryScaffold
        if (list.isEmpty()) {
            EmptyText(if (q.isEmpty()) "No bookmarks yet. Add one with ⋯ → Bookmark this page." else "Nothing found.")
            return@LibraryScaffold
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.guid }) { b ->
                val url = b.url.orEmpty()
                PageRow(b.title?.ifBlank { null } ?: url, shortUrl(url), onClick = { c.newTab(url); onDismiss() }) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        GlyphButton("⋮", "Bookmark options") { menu = true }
                        NookMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Open in background") }, { menu = false; c.newTab(url, select = false) })
                            DropdownMenuItem({ Text("Edit…") }, { menu = false; editing = b })
                            DropdownMenuItem({ Text("Delete") }, {
                                menu = false
                                scope.launch { c.bookmarks.deleteNode(b.guid); version++ }
                            })
                        }
                    }
                }
            }
        }
    }

    editing?.let { b ->
        var title by remember(b) { mutableStateOf(b.title.orEmpty()) }
        var url by remember(b) { mutableStateOf(b.url.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Edit bookmark") },
            text = {
                Column {
                    OutlinedTextField(title, { title = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(url, { url = it }, label = { Text("Address") }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = url.trim().isUrl(), onClick = {
                    editing = null
                    scope.launch {
                        c.bookmarks.updateNode(b.guid, BookmarkInfo(b.parentGuid, b.position, title.trim(), url.trim().toNormalizedUrl()))
                            .onFailure { Toast.makeText(ctx, "Couldn't save bookmark", Toast.LENGTH_SHORT).show() }
                        version++
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
}

/** Full-screen page with a title, a search field and a list. */
@Composable
private fun LibraryScaffold(
    title: String, query: String, onQuery: (String) -> Unit, onDismiss: () -> Unit,
    action: @Composable () -> Unit = {}, content: @Composable () -> Unit,
) {
    // A link from another app selects its new tab: get out of the way so it's visible.
    val selected by LocalContext.current.components.store.observeAsComposableState { it.selectedTabId }
    val initial = remember { selected }
    LaunchedEffect(selected) { if (selected != initial) onDismiss() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    action()
                    TextButton(onDismiss) { Text("Done") }
                }
                OutlinedTextField(
                    query, onQuery, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text("Search ${title.lowercase()}") }, singleLine = true,
                )
                content()
            }
        }
    }
}

@Composable
private fun PageRow(title: String, subtitle: String, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        trailing()
    }
}

@Composable
private fun GlyphButton(glyph: String, label: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.semantics { contentDescription = label }) { Text(glyph) }

@Composable
private fun EmptyText(text: String) =
    Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun shortUrl(url: String) = url.substringAfter("://").removePrefix("www.").removeSuffix("/")

/** "Today", "Yesterday", then the date. */
private fun dayLabel(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
        .toString().takeIf { DateUtils.isToday(time) || DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) }
        ?: java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(time)
