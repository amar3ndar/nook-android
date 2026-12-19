package dev.nezha.zen.toolbar

import kotlinx.coroutines.delay
import android.content.ActivityNotFoundException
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
import androidx.compose.material3.DropdownMenu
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
import dev.nezha.zen.Components
import dev.nezha.zen.addons.ExtensionsDialog
import dev.nezha.zen.components
import dev.nezha.zen.ui.pathIcon
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.selector.selectedTab
import mozilla.components.lib.state.ext.observeAsComposableState
import mozilla.components.support.ktx.util.URLStringUtils

// Material Design icons (Apache 2.0), 24-unit viewport.
private val HomeIcon = pathIcon("M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z", 24f)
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
        Chip(Modifier.clickable(onClick = onHome), CircleShape) {
            Icon(HomeIcon, "Spaces and folders", Modifier.size(22.dp))
        }
        SearchPill(c, Modifier.weight(1f))
        Chip(Modifier.clickable(onClick = onTabs), CircleShape) {
            Box(
                Modifier.size(22.dp).border(1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) { Text(if (tabCount > 99) ":D" else "$tabCount", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        PinnedExtension(c)
        MoreMenu(c, onFind = { finding = true })
    }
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
                        Toast.makeText(ctx, "No voice input on this device", Toast.LENGTH_SHORT).show()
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
        DropdownMenu(open, { open = false }) {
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
    Box(Modifier.size(size).clip(CircleShape).background(Color(e.color)), contentAlignment = Alignment.Center) {
        Text(e.letter, color = Color.White, fontSize = (size.value * 0.55f).sp, fontWeight = FontWeight.Bold)
    }
}

/** The one pinned extension's browser action (per-tab override applied), with its badge. */
@Composable
private fun PinnedExtension(c: Components) {
    val id = c.pinnedExtension ?: return
    val global by c.store.observeAsComposableState { it.extensions[id]?.takeIf { e -> e.enabled }?.browserAction }
    val override by c.store.observeAsComposableState { it.selectedTab?.extensionState?.get(id)?.browserAction }
    val action = global?.let { g -> override?.let { g.copyWithOverride(it) } ?: g } ?: return
    val px = with(LocalDensity.current) { 28.dp.roundToPx() }
    val icon by produceState<Bitmap?>(null, action.loadIcon) { value = runCatching { action.loadIcon?.invoke(px) }.getOrNull() }

    Chip(Modifier.clickable { action.onClick() }, CircleShape) {
        icon?.let { Image(it.asImageBitmap(), action.title, Modifier.size(24.dp)) } ?: Text("⧉")
        action.badgeText?.takeIf { it.isNotEmpty() }?.let { badge ->
            Text(
                badge, color = action.badgeTextColor?.let(::Color) ?: Color.White, fontSize = 9.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).clip(RoundedCornerShape(6.dp))
                    .background(action.badgeBackgroundColor?.let(::Color) ?: Color(0xFF444444)).padding(horizontal = 3.dp),
            )
        }
    }
}

@Composable
private fun MoreMenu(c: Components, onFind: () -> Unit) {
    val ctx = LocalContext.current
    val tab by c.store.observeAsComposableState { it.selectedTab }
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    Box {
        Chip(Modifier.clickable { open = true }, CircleShape) {
            Text("•••", fontWeight = FontWeight.Black, fontSize = 13.sp)
        }
        DropdownMenu(open, { open = false }) {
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
            item("Share", content != null) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, content!!.title).putExtra(Intent.EXTRA_TEXT, content.url)
                ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            item("Find in page", tab?.engineState?.engineSession != null, onFind)
            DropdownMenuItem(
                { Text("Desktop site") },
                { open = false; c.sessionUseCases.requestDesktopSite(!(content?.desktopMode ?: false)) },
                trailingIcon = { Checkbox(content?.desktopMode == true, onCheckedChange = null) },
                enabled = content != null,
            )
            HorizontalDivider()
            item("Extensions…", true) { dialog = "extensions" }
            item("Pin extension to bar…", true) { dialog = "pin" }
        }
    }
    when (dialog) {
        "extensions" -> ExtensionsDialog(onDismiss = { dialog = null }, onTabOpened = {})
        "pin" -> PinExtensionDialog(c) { dialog = null }
    }
}

@Composable
private fun PinExtensionDialog(c: Components, onDismiss: () -> Unit) {
    val exts by c.store.observeAsComposableState { s -> s.extensions.values.filter { it.browserAction != null }.sortedBy { it.name ?: it.id } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pin to bar") },
        text = {
            Column {
                (listOf<Pair<String?, String>>(null to "None") + exts.map { it.id to (it.name ?: it.id) }).forEach { (id, name) ->
                    Text(
                        (if (id == c.pinnedExtension) "● " else "○ ") + name,
                        Modifier.fillMaxWidth().clickable { c.pinnedExtension = id; onDismiss() }.padding(vertical = 12.dp),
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
