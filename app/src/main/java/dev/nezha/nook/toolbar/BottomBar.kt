package dev.nezha.nook.toolbar

import dev.nezha.nook.sidebar.IsolatedMark
import dev.nezha.nook.sidebar.isIsolatedContext
import dev.nezha.nook.sidebar.newIsolatedTab
import dev.nezha.nook.sidebar.newSpace
import dev.nezha.nook.sidebar.switchSpace
import dev.nezha.nook.ui.accent
import dev.nezha.nook.ui.SpaceIcon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.appservices.places.BookmarkRoot
import dev.nezha.nook.library.BookmarksScreen
import dev.nezha.nook.library.HistoryScreen
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.os.Build
import android.provider.Settings
import android.content.Intent
import android.graphics.Bitmap
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nezha.nook.sidebar.newTab
import dev.nezha.nook.Components
import dev.nezha.nook.addons.ExtensionsDialog
import dev.nezha.nook.components
import dev.nezha.nook.ui.NookMenu
import dev.nezha.nook.ui.pathIcon
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.lib.state.ext.observeAsComposableState
import mozilla.components.support.ktx.util.URLStringUtils

// Material Design icons (Apache 2.0), 24-unit viewport.
private val MicIcon = pathIcon(
    "M12,14c1.66,0 2.99,-1.34 2.99,-3L15,5c0,-1.66 -1.34,-3 -3,-3S9,3.34 9,5v6c0,1.66 1.34,3 3,3zM17.3,11c0,3 -2.54,5.1 -5.3,5.1S6.7,14 6.7,11L5,11c0,3.41 2.72,6.23 6,6.72L11,21h2v-3.28c3.28,-0.48 6,-3.3 6,-6.72h-1.7z",
    24f,
)

private val CHIP = 42.dp

/**
 * Bottom bar: five separate controls on the space gradient — Home (spaces & folders), search pill,
 * tab counter (tab switcher), one pinned extension, ⋯ menu. Find in page temporarily replaces it.
 */
@Composable
fun BottomBar(tabCount: Int, onHome: () -> Unit, onTabs: () -> Unit) {
    val c = LocalContext.current.components
    var finding by remember { mutableStateOf(false) }
    if (finding) {
        FindBar(c) { finding = false }
        return
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpaceButton(c, onHome)
        SearchPill(c, Modifier.weight(1f))
        Chip(Modifier.clickable(onClick = onTabs), CircleShape) {
            Box(
                Modifier.size(22.dp).border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(if (tabCount > 99) ":D" else "$tabCount", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        var customizing by remember { mutableStateOf(false) }
        SecondaryButton(c, onFind = { finding = true }, onCustomize = { customizing = true })
        if (customizing) SecondaryButtonDialog(c) { customizing = false }
        MoreMenu(c, onFind = { finding = true }, onCustomize = { customizing = true })
    }
}

/**
 * Opens spaces and folders. Shows the active space's icon (letter if none) in its accent colour;
 * long-press lists spaces to jump to, plus New space.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SpaceButton(c: Components, onOpen: () -> Unit) {
    val sidebar by c.sidebar.state.collectAsState()
    val spaces = sidebar.spaces.sortedBy { it.position }
    val active = spaces.find { it.uuid == sidebar.activeSpaceId }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val showDialog: dev.nezha.nook.sidebar.ShowDialog = { dialog = it }
    Box {
        Chip(Modifier.combinedClickable(onClick = onOpen, onLongClick = { menu = true }), CircleShape) {
            CompositionLocalProvider(LocalContentColor provides (active?.theme.accent ?: LocalContentColor.current)) {
                SpaceIcon(active?.icon, active?.name ?: "Space", 24.dp)
            }
        }
        NookMenu(menu, { menu = false }) {
            spaces.forEach { s ->
                DropdownMenuItem(
                    text = { Text(s.name, fontWeight = if (s.uuid == active?.uuid) FontWeight.Bold else null) },
                    leadingIcon = {
                        CompositionLocalProvider(LocalContentColor provides (s.theme.accent ?: LocalContentColor.current)) {
                            SpaceIcon(s.icon, s.name, 22.dp)
                        }
                    },
                    onClick = { menu = false; if (s.uuid != active?.uuid) c.switchSpace(s.uuid) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("New space") },
                leadingIcon = { Icon(AddIcon, null, Modifier.size(22.dp)) },
                onClick = {
                    menu = false
                    showDialog {
                        dev.nezha.nook.sidebar.TextInputDialog("New space", "", showDialog) { name ->
                            val id = java.util.UUID.randomUUID().toString()
                            c.sidebar.update { it.newSpace(name, id) }
                            c.switchSpace(id)
                        }
                    }
                },
            )
        }
    }
    dialog?.invoke()
}

@Composable
private fun Chip(
    modifier: Modifier, shape: androidx.compose.ui.graphics.Shape,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    Box(
        Modifier.size(CHIP).shadow(6.dp, shape).clip(shape).background(color).then(modifier),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides androidx.compose.material3.contentColorFor(color),
        ) { content() }
    }
}

@Composable
private fun SearchPill(c: Components, modifier: Modifier) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val tab by c.store.observeAsComposableState { it.selectedTab }
    val url = tab?.content?.url.orEmpty()
    var focused by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    // The focusing tap places a cursor right after focus, clobbering select-all; ignore that briefly.
    var justFocused by remember { mutableStateOf(false) }
    LaunchedEffect(justFocused) { if (justFocused) { delay(500); justFocused = false } }
    val requester = remember { FocusRequester() }

    val go = { input: String ->
        val text = input.trim()
        if (text.isNotEmpty()) {
            val target = if (URLStringUtils.isURLLike(text)) URLStringUtils.toNormalizedURL(text) else c.searchEngine.url(text)
            c.sessionUseCases.loadUrl(target)
        }
        focus.clearFocus()
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(go)
    }
    BackHandler(enabled = focused) { focus.clearFocus() }
    LaunchedEffect(c.searchFocusRequests) {
        if (c.searchFocusRequests > 0) {
            kotlinx.coroutines.delay(300) // let the drawer / switcher close first so it doesn't take focus back
            requester.requestFocus()
        }
    }

    Box(modifier.height(CHIP).shadow(6.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Row(Modifier.fillMaxSize().padding(start = 4.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            EngineChip(c)
            Spacer(Modifier.width(6.dp))
            if (isIsolatedContext(tab?.contextId)) IsolatedMark(Modifier.padding(end = 6.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = if (focused) field else TextFieldValue(displayUrl(url)),
                    onValueChange = { v ->
                        val tapOnly = v.text == field.text || v.text == displayUrl(url)
                        if (!(justFocused && tapOnly)) { field = v; justFocused = false }
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go(field.text) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester).onFocusChanged {
                        if (it.isFocused && !focused) {
                            val text = displayUrl(url).let { d -> if (d.isEmpty()) "" else url }
                            field = TextFieldValue(text, TextRange(0, text.length)) // select all to replace
                            justFocused = true
                        }
                        focused = it.isFocused
                    },
                )
                if (!focused && displayUrl(url).isEmpty()) {
                    Text("Search", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
            }
            Icon(
                MicIcon, "Voice search",
                Modifier.size(34.dp).clip(CircleShape).clickable {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    try { voice.launch(intent) } catch (_: ActivityNotFoundException) {
                        // No system voice service: open the keyboard, most have their own mic.
                        requester.requestFocus()
                        Toast.makeText(ctx, "Use the mic on your keyboard", Toast.LENGTH_LONG).show()
                    }
                }.padding(7.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (tab?.content?.loading == true) {
            LinearProgressIndicator(
                progress = { (tab?.content?.progress ?: 0) / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.BottomCenter),
            )
        }
    }
}

/** Unfocused pill shows just the site (space is tight on phones); focusing shows the full URL. */
private fun displayUrl(url: String): String = when {
    url.isEmpty() || url == "about:blank" -> ""
    else -> (android.net.Uri.parse(url).host ?: url).removePrefix("www.")
}

@Composable
private fun EngineChip(c: Components) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(MaterialTheme.colorScheme.surface)
                .clickable { open = true }.padding(start = 7.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EngineBadge(c.searchEngine, 20.dp)
            Text("⌄", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, bottom = 4.dp))
        }
        // Non-focusable so picking an engine mid-typing keeps the search field (and keyboard) up.
        NookMenu(open, { open = false }, focusable = false) {
            SearchEngine.entries.forEach { e ->
                DropdownMenuItem(
                    text = { Text(e.label, fontWeight = if (e == c.searchEngine) FontWeight.Bold else null) },
                    leadingIcon = { EngineBadge(e, 20.dp) },
                    onClick = { c.searchEngine = e; open = false },
                )
            }
        }
    }
}

@Composable
private fun EngineBadge(e: SearchEngine, size: Dp) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(e.icon), e.label, Modifier.size(size))
}

private val AddIcon = pathIcon("M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z", 24f)
private val ReloadIcon = pathIcon(
    "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8c3.73,0 6.84,-2.55 7.73,-6h-2.08" +
        "c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z", 24f,
)
private val ShareIcon = pathIcon(
    "M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11" +
        "c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81" +
        "C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65" +
        " 0,1.61 1.31,2.92 2.92,2.92 1.61,0 2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z", 24f,
)
private val FindIcon = pathIcon(
    "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16" +
        "c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5" +
        " 14,7.01 14,9.5 11.99,14 9.5,14z", 24f,
)

/** Built-in choices for the secondary button; extensions are added as "ext:<id>". */
private val BUILT_IN_ACTIONS = listOf(
    Components.SECONDARY_NEW_TAB to "New tab", "reload" to "Reload", "share" to "Share", "find" to "Find in page",
)

private fun shareTab(ctx: android.content.Context, content: mozilla.components.browser.state.state.ContentState) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, content.title).putExtra(Intent.EXTRA_TEXT, content.url)
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** The user-chosen 4th button (default New tab). Long-press to change it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SecondaryButton(c: Components, onFind: () -> Unit, onCustomize: () -> Unit) {
    val ctx = LocalContext.current
    val choice = c.secondaryButton
    val extId = choice.removePrefix("ext:").takeIf { choice.startsWith("ext:") }
    // Chosen extension's browser action (per-tab override applied); falls back to New tab if it's gone or disabled.
    val global by c.store.observeAsComposableState { s -> extId?.let { s.extensions[it] }?.takeIf { e -> e.enabled }?.browserAction }
    val override by c.store.observeAsComposableState { s -> extId?.let { s.selectedTab?.extensionState?.get(it) }?.browserAction }
    val action = global?.let { g -> override?.let { g.copyWithOverride(it) } ?: g }
    val content = c.store.observeAsComposableState { it.selectedTab?.content }.value

    val click: () -> Unit = when {
        action != null -> { { action.onClick() } }
        choice == "reload" -> { { c.sessionUseCases.reload() } }
        choice == "share" -> { { content?.let { shareTab(ctx, it) } } }
        choice == "find" -> onFind
        else -> { { c.newTab(); c.searchFocusRequests++ } }
    }
    Chip(Modifier.combinedClickable(onClick = click, onLongClick = onCustomize), CircleShape) {
        if (action != null) {
            val px = with(LocalDensity.current) { 28.dp.roundToPx() }
            val icon by produceState<Bitmap?>(null, action.loadIcon) { value = runCatching { action.loadIcon?.invoke(px) }.getOrNull() }
            icon?.let { Image(it.asImageBitmap(), action.title, Modifier.size(24.dp)) } ?: Text("⧉")
            action.badgeText?.takeIf { it.isNotEmpty() }?.let { badge ->
                Text(
                    badge, color = action.badgeTextColor?.let(::Color) ?: Color.White, fontSize = 9.sp, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).clip(RoundedCornerShape(6.dp))
                        .background(action.badgeBackgroundColor?.let(::Color) ?: Color(0xFF444444)).padding(horizontal = 3.dp),
                )
            }
        } else {
            val (icon, label) = when (choice) {
                "reload" -> ReloadIcon to "Reload"
                "share" -> ShareIcon to "Share"
                "find" -> FindIcon to "Find in page"
                else -> AddIcon to "New tab"
            }
            Icon(icon, label, Modifier.size(22.dp))
        }
    }
}

@Composable
private fun MoreMenu(c: Components, onFind: () -> Unit, onCustomize: () -> Unit) {
    val ctx = LocalContext.current
    val tab by c.store.observeAsComposableState { it.selectedTab }
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val defaultPrompt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    Box {
        Chip(Modifier.clickable { open = true }, CircleShape) {
            Text("•••", fontWeight = FontWeight.Black, fontSize = 13.sp)
        }
        NookMenu(open, { open = false }) {
            val item = @Composable { text: String, enabled: Boolean, action: () -> Unit ->
                DropdownMenuItem({ Text(text) }, { open = false; action() }, enabled = enabled)
            }
            val content = tab?.content
            Row(Modifier.padding(horizontal = 4.dp)) {
                TextButton({ open = false; c.sessionUseCases.goBack() }, enabled = content?.canGoBack == true) { Text("←") }
                TextButton({ open = false; c.sessionUseCases.goForward() }, enabled = content?.canGoForward == true) { Text("→") }
                TextButton({
                    open = false
                    if (content?.loading == true) c.sessionUseCases.stopLoading() else c.sessionUseCases.reload()
                }) { Text(if (content?.loading == true) "✕" else "⟳") }
            }
            HorizontalDivider()
            item("New isolated tab", true) { c.newIsolatedTab(); c.searchFocusRequests++ }
            item("Share", content != null) { shareTab(ctx, content!!) }
            item("Find in page", tab?.engineState?.engineSession != null, onFind)
            DropdownMenuItem(
                { Text("Desktop site") },
                { open = false; c.sessionUseCases.requestDesktopSite(!(content?.desktopMode ?: false)) },
                trailingIcon = { Checkbox(content?.desktopMode == true, onCheckedChange = null) },
                enabled = content != null,
            )
            HorizontalDivider()
            val url = content?.url.orEmpty()
            // Existing bookmarks of this page, looked up each time the menu opens.
            val saved by produceState(emptyList<mozilla.components.concept.storage.BookmarkNode>(), url) {
                value = c.bookmarks.getBookmarksWithUrl(url).getOrDefault(emptyList())
            }
            item(if (saved.isEmpty()) "Bookmark this page" else "Remove bookmark", url.startsWith("http")) {
                val title = content?.title.orEmpty().ifBlank { url }
                c.appScope.launch {
                    val result = if (saved.isEmpty()) c.bookmarks.addItem(BookmarkRoot.Mobile.id, url, title, null)
                    else runCatching { saved.forEach { c.bookmarks.deleteNode(it.guid).getOrThrow() } }
                    val done = if (saved.isEmpty()) "Bookmark added" else "Bookmark removed"
                    Toast.makeText(ctx, if (result.isSuccess) done else "Couldn't update bookmark", Toast.LENGTH_SHORT).show()
                }
            }
            item("Bookmarks…", true) { dialog = "bookmarks" }
            item("History…", true) { dialog = "history" }
            if (!isDefaultBrowser(ctx)) item("Set as default browser", true) { defaultPrompt.launch(defaultBrowserIntent(ctx)) }
            item("Downloads", true) {
                ctx.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            item("Passwords…", true) { c.passwordsOpen = true }
            item("Extensions…", true) { dialog = "extensions" }
            item("Customize button…", true, onCustomize)
        }
    }
    when (dialog) {
        "bookmarks" -> BookmarksScreen { dialog = null }
        "history" -> HistoryScreen { dialog = null }
        "extensions" -> ExtensionsDialog(onDismiss = { dialog = null }, onTabOpened = {})
    }
}

@Composable
private fun SecondaryButtonDialog(c: Components, onDismiss: () -> Unit) {
    val exts by c.store.observeAsComposableState { s -> s.extensions.values.filter { it.browserAction != null }.sortedBy { it.name ?: it.id } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Button next to tabs") },
        text = {
            Column {
                (BUILT_IN_ACTIONS + exts.map { "ext:${it.id}" to (it.name ?: it.id) }).forEach { (id, name) ->
                    Text(
                        (if (id == c.secondaryButton) "● " else "○ ") + name,
                        Modifier.fillMaxWidth().clickable { c.secondaryButton = id; onDismiss() }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FindBar(c: Components, onClose: () -> Unit) {
    val tab by c.store.observeAsComposableState { it.selectedTab }
    val session = tab?.engineState?.engineSession
    var query by remember { mutableStateOf("") }
    val requester = remember { FocusRequester() }
    val close = {
        session?.clearFindMatches()
        tab?.let { c.store.dispatch(ContentAction.ClearFindResultsAction(it.id)) }
        onClose()
    }
    BackHandler(onBack = close)
    LaunchedEffect(Unit) { requester.requestFocus() }
    val result = tab?.content?.findResults?.lastOrNull()

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).height(CHIP).shadow(6.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            query, { query = it; if (it.isEmpty()) session?.clearFindMatches() else session?.findAll(it) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { session?.findNext(true) }),
            modifier = Modifier.weight(1f).focusRequester(requester),
        )
        if (query.isNotEmpty() && result != null) {
            Text(
                if (result.numberOfMatches == 0) "0/0" else "${result.activeMatchOrdinal + 1}/${result.numberOfMatches}",
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Clip,
            )
        }
        TextButton({ session?.findNext(false) }) { Text("▲") }
        TextButton({ session?.findNext(true) }) { Text("▼") }
        TextButton(close) { Text("✕") }
    }
}

private fun isDefaultBrowser(ctx: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= 29) ctx.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_BROWSER)
    else ctx.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://")), 0)
        ?.activityInfo?.packageName == ctx.packageName

/** System "default browser" prompt on Android 10+, the default-apps settings page before that. */
private fun defaultBrowserIntent(ctx: android.content.Context): Intent {
    val rm = if (Build.VERSION.SDK_INT >= 29) ctx.getSystemService(RoleManager::class.java) else null
    return if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
    else Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
}
