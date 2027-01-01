package dev.nezha.nook.toolbar

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.nezha.nook.components
import dev.nezha.nook.sidebar.IsolatedMark
import dev.nezha.nook.sidebar.UndoCloseBar
import dev.nezha.nook.sidebar.closeTab
import dev.nezha.nook.sidebar.isIsolatedContext
import dev.nezha.nook.sidebar.newTab
import dev.nezha.nook.sidebar.viewFor
import dev.nezha.nook.ui.accent
import dev.nezha.nook.ui.spaceGradient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.base.images.ImageLoadRequest
import mozilla.components.lib.state.ext.observeAsComposableState

/** The active space's regular tabs in drawer order. Pins and essentials live under Home, not in the switcher (desktop Zen doesn't count them as tabs either). */
fun spaceTabIds(sidebar: dev.nezha.nook.sidebar.Sidebar, tabs: List<TabSessionState>): List<String> {
    val space = sidebar.spaces.find { it.uuid == sidebar.activeSpaceId } ?: return emptyList()
    return sidebar.viewFor(space, tabs.associate { it.id to it.contextId }).regular
}

/** Full-screen grid of the active space's tabs with page previews. */
@Composable
fun TabSwitcher(onDismiss: () -> Unit) {
    val c = LocalContext.current.components
    val sidebar by c.sidebar.state.collectAsState()
    val tabs by c.store.observeAsComposableState { it.tabs }
    val selectedId by c.store.observeAsComposableState { it.selectedTabId }
    val space = sidebar.spaces.find { it.uuid == sidebar.activeSpaceId }
    val byId = tabs.associateBy { it.id }
    val ids = spaceTabIds(sidebar, tabs).filter { it in byId }
    val accent = space?.theme.accent ?: MaterialTheme.colorScheme.primary

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().spaceGradient(space?.theme, MaterialTheme.colorScheme.surface).statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(space?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { c.newTab(); c.searchFocusRequests++; onDismiss() }) { Text("+ New tab") }
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
                LazyVerticalGrid(
                    GridCells.Adaptive(160.dp), Modifier.fillMaxWidth().weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(ids, key = { it }) { id ->
                        val tab = byId.getValue(id)
                        val meta = sidebar.tabMeta[id]
                        // Swipe a card sideways to close it; let go before 40% and it springs back.
                        // Not rememberSwipeToDismissBoxState: that saves "dismissed" per tab id, so an undone close would close again.
                        val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, positionalThreshold = { it * 0.4f }) }
                        SwipeToDismissBox(swipe, backgroundContent = {}, modifier = Modifier.animateItem(), onDismiss = { c.closeTab(id) }) {
                            // Fades out as it goes: the card travels its own width, which ends on top of its neighbour.
                            // This block also runs before the first layout, when requireOffset() throws; the direction is still Settled then.
                            Box(Modifier.graphicsLayer {
                                if (swipe.dismissDirection != SwipeToDismissBoxValue.Settled) alpha = 1f - (abs(swipe.requireOffset()) / size.width).coerceIn(0f, 1f)
                            }) {
                                TabCard(
                                    tab, meta?.zenStaticLabel ?: if (tab.content.url == "about:blank") "New tab" else tab.content.title.ifEmpty { tab.content.url },
                                    selected = id == selectedId, accent = accent,
                                    onClose = { c.closeTab(id) },
                                    onClick = { c.tabsUseCases.selectTab(id); onDismiss() },
                                )
                            }
                        }
                    }
                }
                UndoCloseBar()
            }
        }
    }
}

@Composable
private fun TabCard(tab: TabSessionState, title: String, selected: Boolean, accent: Color, onClose: () -> Unit, onClick: () -> Unit) {
    val c = LocalContext.current.components
    // Reload the preview when the page changes; ThumbnailsMiddleware writes it to disk after each load.
    val thumb by produceState<Bitmap?>(null, tab.id, tab.content.url, tab.content.loading) {
        value = withContext(Dispatchers.IO) { runCatching { c.thumbnails.loadThumbnail(ImageLoadRequest(tab.id, 480, false)).await() }.getOrNull() }
    }
    Column(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (selected) Modifier.border(2.dp, accent, RoundedCornerShape(14.dp)) else Modifier)
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            tab.content.icon?.let { Image(it.asImageBitmap(), null, Modifier.size(16.dp).clip(RoundedCornerShape(3.dp))) }
                ?: Spacer(Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            if (isIsolatedContext(tab.contextId)) IsolatedMark(Modifier.padding(end = 4.dp))
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Text("✕", Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClose).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            thumb?.let {
                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            } ?: Text(
                android.net.Uri.parse(tab.content.url).host?.removePrefix("www.")?.take(1)?.uppercase() ?: "•",
                style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
