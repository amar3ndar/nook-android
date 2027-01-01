package dev.nezha.nook.sidebar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.nezha.nook.Components
import dev.nezha.nook.components
import dev.nezha.nook.addons.ExtensionsDialog
import dev.nezha.nook.importer.importDesktopSession
import dev.nezha.nook.ui.NookMenu
import dev.nezha.nook.ui.SpaceIcon
import dev.nezha.nook.ui.THEME_PRESETS
import dev.nezha.nook.ui.ZEN_ICON_PATHS
import dev.nezha.nook.ui.accent
import dev.nezha.nook.ui.spaceGradient
import dev.nezha.nook.ui.zenIconKey
import dev.nezha.nook.ui.zenIconName
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.lib.state.ext.observeAsComposableState

internal typealias ShowDialog = (@Composable () -> Unit) -> Unit

/**
 * Phone sidebar: space header, then per space (swipe to switch) essentials, pinned items & folders,
 * divider, "+ New tab", regular tabs. [onTabSelected] closes the drawer.
 */
@Composable
fun SidebarDrawerContent(onTabSelected: () -> Unit) {
    val c = LocalContext.current.components
    val sidebar by c.sidebar.state.collectAsState()
    val tabs by c.store.observeAsComposableState { it.tabs }
    val selectedId by c.store.observeAsComposableState { it.selectedTabId }
    val tabById = tabs.associateBy { it.id }
    val liveTabs = tabs.associate { it.id to it.contextId }

    var dialog by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val showDialog: ShowDialog = { dialog = it }
    dialog?.invoke()

    val spaces = sidebar.spaces.sortedBy { it.position }
    val activeIndex = spaces.indexOfFirst { it.uuid == sidebar.activeSpaceId }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = activeIndex) { spaces.size }
    // Swipe -> switch space; programmatic change (new/deleted space) -> move pager.
    // Compare against live state, not the composition snapshot: entering composition (e.g. cold start,
    // before tabs are restored) must not switch spaces or open tabs.
    LaunchedEffect(pager.settledPage) {
        val target = spaces.getOrNull(pager.settledPage)?.uuid
        if (target != null && target != c.sidebar.state.value.activeSpaceId) c.switchSpace(target)
    }
    LaunchedEffect(activeIndex) { if (pager.settledPage != activeIndex) pager.scrollToPage(activeIndex) }

    val selectTab = { id: String -> c.tabsUseCases.selectTab(id); onTabSelected() }
    // Edit mode: drag handles replace ✕ / chevrons; drags stay within a section (pins+folders, a folder's children, regular tabs).
    var editing by remember { mutableStateOf(false) }

    val active = spaces.getOrNull(activeIndex)
    val cs = MaterialTheme.colorScheme
    val accent = active?.theme.accent
    // Accent = first gradient stop; drives selection highlights. Other M3 surfaces stay neutral.
    MaterialTheme(colorScheme = if (accent == null) cs else cs.copy(primary = accent, secondaryContainer = accent.copy(alpha = 0.35f).compositeOver(cs.surface))) {
    Column(Modifier.fillMaxSize().spaceGradient(active?.theme, cs.surface).statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp)) {
        SpaceHeader(c, active, spaces.size, showDialog, onTabSelected, editing) { editing = !editing }
        HorizontalPager(pager, Modifier.weight(1f), key = { spaces[it].uuid }) { page ->
            val space = spaces[page]
            val view = sidebar.viewFor(space, liveTabs)
            val label = { id: String ->
                sidebar.tabMeta[id]?.zenStaticLabel ?: tabById[id]?.content?.let {
                    if (it.url == "about:blank") "New tab" else it.title.ifEmpty { android.net.Uri.parse(it.url).host ?: it.url }
                }.orEmpty()
            }
            // ✕ closes regular tabs; on pins it only shows while loaded, and unloads (Zen behavior).
            val closeFor = { id: String ->
                val persistent = sidebar.tabMeta[id]?.isPersistent == true
                val loaded = tabById[id]?.engineState?.engineSession != null
                if (!persistent || loaded) ({ c.closeTab(id) }) else null
            }
            val tabMenu = @Composable { id: String, expanded: Boolean, onDismiss: () -> Unit ->
                TabMenu(c, id, expanded, onDismiss, showDialog, label(id))
            }

            val listState = rememberLazyListState()
            val sections = listOf(view.pinned.map { it.key }, view.regular) +
                view.pinned.filterIsInstance<PinnedEntry.FolderEntry>().map { it.tabIds }
            val reorderState = rememberReorderableLazyListState(listState) { from, to ->
                val section = sections.firstOrNull { from.key in it && to.key in it } ?: return@rememberReorderableLazyListState
                val list = section.toMutableList()
                list.add(list.indexOf(to.key), list.removeAt(list.indexOf(from.key)))
                c.sidebar.update { it.reorder(list) }
            }

            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (view.essentials.isNotEmpty()) item {
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        view.essentials.take(6).forEach { id ->
                            Tile(tabById[id], label(id), id == selectedId, { selectTab(id) }) { e, d -> tabMenu(id, e, d) }
                        }
                    }
                }
                view.pinned.forEach { entry ->
                    when (entry) {
                        is PinnedEntry.Pin -> item(entry.tabId) {
                            ReorderableItem(reorderState, entry.tabId) {
                                TabRow(tabById[entry.tabId], label(entry.tabId), entry.tabId == selectedId, 0.dp,
                                    { selectTab(entry.tabId) }, closeFor(entry.tabId), handleIf(editing)) { e, d -> tabMenu(entry.tabId, e, d) }
                            }
                        }
                        is PinnedEntry.FolderEntry -> {
                            item(entry.folder.id) { ReorderableItem(reorderState, entry.folder.id) { FolderRow(c, entry.folder, showDialog, handleIf(editing)) } }
                            // Collapsed folders still show their active child (Zen behavior).
                            val visible = if (entry.folder.collapsed) entry.tabIds.filter { it == selectedId } else entry.tabIds
                            items(visible, key = { it }) { id ->
                                ReorderableItem(reorderState, id) {
                                    TabRow(tabById[id], label(id), id == selectedId, 20.dp, { selectTab(id) }, closeFor(id), handleIf(editing)) { e, d -> tabMenu(id, e, d) }
                                }
                            }
                        }
                    }
                }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                item {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { c.newTab(); c.searchFocusRequests++; onTabSelected() }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                    ) { Text("+   New tab", style = MaterialTheme.typography.bodyLarge) }
                }
                items(view.regular, key = { it }) { id ->
                    ReorderableItem(reorderState, id) {
                        TabRow(tabById[id], label(id), id == selectedId, 0.dp, { selectTab(id) }, closeFor(id), handleIf(editing)) { e, d -> tabMenu(id, e, d) }
                    }
                }
            }
        }
        UndoCloseBar()
        SpaceStrip(c, spaces, activeIndex)
    }
    }
}

private typealias Handle = @Composable () -> Unit

private fun ReorderableCollectionItemScope.handleIf(editing: Boolean): Handle? = if (!editing) null else {
    {
        Text("≡", Modifier.draggableHandle().padding(horizontal = 8.dp), style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Space icons along the bottom, like desktop Zen; tap to switch. */
@Composable
private fun SpaceStrip(c: Components, spaces: List<Space>, activeIndex: Int) {
    if (spaces.size < 2) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        spaces.forEachIndexed { i, s ->
            SpaceIcon(
                s.icon, s.name, 28.dp,
                Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (i == activeIndex) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { c.switchSpace(s.uuid) }.padding(8.dp),
            )
        }
    }
}

@Composable
private fun SpaceHeader(c: Components, space: Space?, count: Int, showDialog: ShowDialog, onTabOpened: () -> Unit, editing: Boolean, onToggleEdit: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val pickSession = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) c.importDesktopSession(ctx, uri) { msg -> android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (space != null) SpaceIcon(space.icon, space.name, 24.dp, Modifier.padding(start = 8.dp))
        Text(
            space?.let { if (it.containerTabId != 0) "${it.name} 🔒" else it.name }.orEmpty(),
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (editing) TextButton(onClick = onToggleEdit) { Text("Done") }
        Box {
            IconButton(onClick = { menu = true }) { Text("⋯") }
            NookMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("New space") }, {
                    menu = false
                    showDialog { TextInputDialog("New space", "", showDialog) { name -> c.sidebar.update { it.newSpace(name) } } }
                })
                DropdownMenuItem({ Text("Recently closed…") }, {
                    menu = false
                    val closed = c.store.state.closedTabs
                    val options = closed.map { t -> t.title.ifEmpty { t.url } to { c.restoreClosedTab(t) } }
                    showDialog { ChoiceDialog(if (closed.isEmpty()) "Nothing recently closed" else "Recently closed", options, showDialog) }
                })
                DropdownMenuItem({ Text(if (editing) "Done reordering" else "Reorder") }, { menu = false; onToggleEdit() })
                DropdownMenuItem({ Text("Extensions…") }, {
                    menu = false
                    showDialog { ExtensionsDialog(onDismiss = { showDialog {} }, onTabOpened = onTabOpened) }
                })
                DropdownMenuItem({ Text("Import from desktop Zen…") }, {
                    menu = false
                    pickSession.launch(arrayOf("*/*")) // .jsonlz4 has no registered MIME type
                })
                DropdownMenuItem({ Text("New folder") }, {
                    menu = false
                    showDialog { TextInputDialog("New folder", "", showDialog) { name -> c.sidebar.update { it.newFolder(name, it.activeSpaceId) } } }
                })
                if (space != null) {
                    DropdownMenuItem({ Text("Rename space") }, {
                        menu = false
                        showDialog { TextInputDialog("Rename space", space.name, showDialog) { name -> c.sidebar.update { it.updateSpace(space.uuid) { s -> s.copy(name = name) } } } }
                    })
                    DropdownMenuItem({ Text("Change icon") }, {
                        menu = false
                        showDialog { IconPickerDialog(space.icon, showDialog) { icon -> c.sidebar.update { it.updateSpace(space.uuid) { s -> s.copy(icon = icon.orEmpty()) } } } }
                    })
                    DropdownMenuItem({ Text("Change theme") }, {
                        menu = false
                        showDialog { ThemeDialog(showDialog) { theme -> c.sidebar.update { it.updateSpace(space.uuid) { s -> s.copy(theme = theme) } } } }
                    })
                    val isolated = space.containerTabId != 0
                    DropdownMenuItem({ Text(if (isolated) "Stop isolating cookies" else "Isolate cookies (container)") }, {
                        menu = false
                        showDialog {
                            ConfirmDialog(
                                if (isolated) "Stop isolating \"${space.name}\"?" else "Isolate \"${space.name}\"?",
                                (if (isolated) "Its tabs move back to shared cookies; the container's cookies and site data are deleted."
                                else "Its tabs get their own cookies and site data, separate from other spaces.") +
                                    " Open tabs reload in place and lose their back history.",
                                if (isolated) "Stop" else "Isolate", showDialog,
                            ) { c.setSpaceIsolated(space.uuid, !isolated) }
                        }
                    })
                    if (count > 1) DropdownMenuItem({ Text("Delete space") }, {
                        menu = false
                        showDialog {
                            ConfirmDialog("Delete \"${space.name}\"?", "Its tabs, pins and folders are closed.", "Delete", showDialog) { c.deleteSpace(space.uuid) }
                        }
                    })
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabRow(
    tab: TabSessionState?, label: String, selected: Boolean, indent: Dp,
    onClick: () -> Unit, onClose: (() -> Unit)?, handle: Handle?, menu: @Composable (Boolean, () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().padding(start = indent).clip(RoundedCornerShape(10.dp))
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .combinedClickable(onClick = onClick, onLongClick = { open = true })
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Favicon(tab, label, 20.dp)
            Spacer(Modifier.width(12.dp))
            if (isIsolatedContext(tab?.contextId)) IsolatedMark(Modifier.padding(end = 6.dp))
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (handle != null) handle()
            else if (onClose != null) {
                Text("✕", Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        menu(open) { open = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(
    tab: TabSessionState?, label: String, selected: Boolean,
    onClick: () -> Unit, menu: @Composable (Boolean, () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                .combinedClickable(onClick = onClick, onLongClick = { open = true }),
            contentAlignment = Alignment.Center,
        ) { Favicon(tab, label, 22.dp) }
        menu(open) { open = false }
    }
}

@Composable
private fun Favicon(tab: TabSessionState?, label: String, size: Dp) {
    val icon = tab?.content?.icon
    if (icon != null) {
        Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size).clip(RoundedCornerShape(4.dp)))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(label.removePrefix("https://").removePrefix("www.").take(1).uppercase(), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(c: Components, folder: Folder, showDialog: ShowDialog, handle: Handle?) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .combinedClickable(
                    onClick = { c.sidebar.update { it.updateFolder(folder.id) { f -> f.copy(collapsed = !f.collapsed) } } },
                    onLongClick = { open = true },
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (folder.userIcon.isNullOrBlank()) Text(if (folder.collapsed) "📁" else "📂", Modifier.width(20.dp))
            else SpaceIcon(folder.userIcon, folder.name, 20.dp)
            Spacer(Modifier.width(12.dp))
            Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (handle != null) handle() else Text(if (folder.collapsed) "›" else "⌄", style = MaterialTheme.typography.bodyLarge)
        }
        NookMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Rename folder") }, {
                open = false
                showDialog { TextInputDialog("Rename folder", folder.name, showDialog) { name -> c.sidebar.update { it.updateFolder(folder.id) { f -> f.copy(name = name) } } } }
            })
            DropdownMenuItem({ Text("Change icon") }, {
                open = false
                showDialog { IconPickerDialog(folder.userIcon, showDialog) { icon -> c.sidebar.update { it.updateFolder(folder.id) { f -> f.copy(userIcon = icon) } } } }
            })
            DropdownMenuItem({ Text("Delete folder (keep pins)") }, {
                open = false
                c.sidebar.update { it.deleteFolder(folder.id) }
            })
        }
    }
}

@Composable
private fun TabMenu(c: Components, id: String, expanded: Boolean, onDismiss: () -> Unit, showDialog: ShowDialog, label: String) {
    val meta = c.sidebar.state.value.tabMeta[id] ?: return
    val url = { c.store.state.tabs.find { it.id == id }?.content?.url.orEmpty() }
    NookMenu(expanded, onDismiss) {
        val item = @Composable { text: String, action: () -> Unit -> DropdownMenuItem({ Text(text) }, { onDismiss(); action() }) }
        item("Rename") {
            showDialog { TextInputDialog("Rename", meta.zenStaticLabel ?: label, showDialog) { name -> c.sidebar.update { it.renameTab(id, name) } } }
        }
        if (meta.pinned || meta.folderId != null) item("Unpin") { c.sidebar.update { it.unpin(id) } }
        else item("Pin") { c.sidebar.update { it.pin(id, url()) }; c.fixContainers() }
        if (meta.essential) item("Remove from Essentials") { c.sidebar.update { it.unpin(id) }; c.fixContainers() }
        else if (meta.isolatedContextId == null) item("Add to Essentials") { c.sidebar.update { it.makeEssential(id, url()) } }
        if (meta.isolatedContextId != null) item("Stop isolating") {
            showDialog {
                ConfirmDialog("Stop isolating this tab?", "It reloads with its space's cookies. Its separate logins are deleted unless another tab shares them.",
                    "Stop", showDialog) { c.setTabIsolated(id, false) }
            }
        } else if (!meta.essential) item("Isolate this tab") {
            showDialog {
                ConfirmDialog("Isolate this tab?", "It gets its own cookies and logins, so it reloads logged out and loses its back history. Its data is deleted when you close it.",
                    "Isolate", showDialog) { c.setTabIsolated(id, true) }
            }
        }
        item("Move to folder…") {
            val s = c.sidebar.state.value
            val options = s.folders.filter { it.workspaceId == s.activeSpaceId && it.id != meta.folderId }
                .map { f -> f.name to { c.sidebar.update { it.moveToFolder(id, f.id, url()) }; c.fixContainers() } } +
                ("+ New folder" to {
                    showDialog {
                        TextInputDialog("New folder", "", showDialog) { name ->
                            val folderId = java.util.UUID.randomUUID().toString()
                            c.sidebar.update { it.newFolder(name, it.activeSpaceId, folderId).moveToFolder(id, folderId, url()) }
                            c.fixContainers()
                        }
                    }
                })
            showDialog { ChoiceDialog("Move to folder", options, showDialog) }
        }
        val otherSpaces = c.sidebar.state.value.spaces.filter { it.uuid != meta.spaceId }
        if (otherSpaces.isNotEmpty()) item("Move to space…") {
            showDialog { ChoiceDialog("Move to space", otherSpaces.map { sp -> sp.name to {
                val wasSelected = c.store.state.selectedTabId == id
                c.sidebar.update { it.moveToSpace(id, sp.uuid) }
                c.fixContainers()
                if (wasSelected) c.switchSpace(sp.uuid) // follow the open tab to its new space
            } }, showDialog) }
        }
        if (meta.isPersistent) {
            val tab = c.store.state.tabs.find { it.id == id }
            if (meta.homeUrl != null && tab?.content?.url != meta.homeUrl) item("Reset to pinned page") {
                c.sessionUseCases.loadUrl(meta.homeUrl, id)
            }
            if (tab?.engineState?.engineSession != null) item("Unload") { c.unloadAndReset(id) }
            item("Delete") { c.tabsUseCases.removeTab(id) }
        } else {
            item("Close") { c.tabsUseCases.removeTab(id) }
        }
    }
}

@Composable
internal fun TextInputDialog(title: String, initial: String, showDialog: ShowDialog, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val dismiss = { showDialog {} }
    val confirm = { if (text.isNotBlank()) { onConfirm(text.trim()); dismiss() } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { confirm() }),
            )
        },
        confirmButton = { TextButton(onClick = confirm) { Text("OK") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChoiceDialog(title: String, options: List<Pair<String, () -> Unit>>, showDialog: ShowDialog) {
    AlertDialog(
        onDismissRequest = { showDialog {} },
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (label, action) ->
                    Text(
                        label,
                        Modifier.fillMaxWidth().clickable { showDialog {}; action() }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { showDialog {} }) { Text("Cancel") } },
    )
}

@Composable
private fun ConfirmDialog(title: String, body: String, confirmLabel: String, showDialog: ShowDialog, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = { showDialog {} },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = { showDialog {}; onConfirm() }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = { showDialog {} }) { Text("Cancel") } },
    )
}

/** Zen icon grid plus a free-text emoji field; [onPick] gets an icon key, an emoji, or null for none. */
@Composable
private fun IconPickerDialog(current: String?, showDialog: ShowDialog, onPick: (String?) -> Unit) {
    var emoji by remember { mutableStateOf(if (zenIconName(current) == null) current.orEmpty() else "") }
    val pick = { icon: String? -> onPick(icon); showDialog {} }
    AlertDialog(
        onDismissRequest = { showDialog {} },
        title = { Text("Icon") },
        text = {
            Column {
                OutlinedTextField(
                    emoji, { emoji = it.take(8) }, singleLine = true, label = { Text("Emoji") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (emoji.isNotBlank()) pick(emoji.trim()) }),
                )
                LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.heightIn(max = 320.dp).padding(top = 12.dp)) {
                    gridItems(ZEN_ICON_PATHS.keys.toList()) { name ->
                        val key = zenIconKey(name)
                        SpaceIcon(
                            key, name, 28.dp,
                            Modifier.clip(RoundedCornerShape(10.dp))
                                .background(if (key == current) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .clickable { pick(key) }.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (emoji.isNotBlank()) pick(emoji.trim()) }, enabled = emoji.isNotBlank()) { Text("Use emoji") } },
        dismissButton = { TextButton(onClick = { pick(null) }) { Text("None") } },
    )
}

@Composable
private fun ThemeDialog(showDialog: ShowDialog, onPick: (SpaceTheme?) -> Unit) {
    val pick = { t: SpaceTheme? -> onPick(t); showDialog {} }
    AlertDialog(
        onDismissRequest = { showDialog {} },
        title = { Text("Theme") },
        text = {
            Column {
                (listOf<Pair<String, SpaceTheme?>>("None" to null) + THEME_PRESETS).forEach { (name, theme) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { pick(theme) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(width = 56.dp, height = 28.dp).clip(RoundedCornerShape(8.dp)).spaceGradient(theme?.copy(opacity = 2f), MaterialTheme.colorScheme.surfaceVariant))
                        Spacer(Modifier.width(12.dp))
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showDialog {} }) { Text("Cancel") } },
    )
}
