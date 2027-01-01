package dev.nezha.nook.sidebar

import dev.nezha.nook.Components
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.RecentlyClosedAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.action.UndoAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.browser.state.state.createTab
import mozilla.components.browser.state.state.recover.TabState
import mozilla.components.lib.state.ext.flow

// Actions that touch both the BrowserStore and the SidebarStore.

/** Regular tabs unused this long are closed (recoverable from Recently closed). */
// ponytail: constant until a settings screen exists (spec: off / 12h / 24h / 3d / 7d).
const val INACTIVE_TAB_MAX_AGE_MS = 3 * 24 * 60 * 60 * 1000L

/** Makes [spaceId] active and selects its most recently used tab, opening one if the space is empty. */
fun Components.switchSpace(spaceId: String) {
    sidebar.update { it.copy(activeSpaceId = spaceId) }
    selectInActiveSpace(excluding = null)
}

/** Selects the most recently used tab of the active space (other than [excluding]) unless the selection is already there. */
private fun Components.selectInActiveSpace(excluding: String?) {
    val s = sidebar.state.value
    val space = s.spaces.find { it.uuid == s.activeSpaceId } ?: return
    val view = s.viewFor(space, store.state.tabs.associate { it.id to it.contextId })
    val ids = (view.essentials + view.pinned.flatMap {
        when (it) { is PinnedEntry.Pin -> listOf(it.tabId); is PinnedEntry.FolderEntry -> it.tabIds }
    } + view.regular).toSet() - setOfNotNull(excluding)
    if (store.state.selectedTabId in ids) return
    val recent = store.state.tabs.filter { it.id in ids }.maxByOrNull { it.lastAccess }
    if (recent != null) tabsUseCases.selectTab(recent.id) else newTab()
}

/**
 * Opens a tab in the active space, inside that space's container (if isolated). [from]: the tab whose page the link
 * was on; if that is an isolated tab, the new one shares its cookies.
 */
fun Components.newTab(url: String = Components.HOME_URL, select: Boolean = true, from: TabSessionState? = null) {
    val s = sidebar.state.value
    val contextId = from?.contextId?.takeIf(::isIsolatedContext) ?: s.spaces.find { it.uuid == s.activeSpaceId }?.contextId
    tabsUseCases.addTab(url, selectTab = select, contextId = contextId)
}

/** Opens a tab with its own empty cookie container, kept until its last tab is closed. */
fun Components.newIsolatedTab(url: String = Components.HOME_URL) {
    tabsUseCases.addTab(url, selectTab = true, contextId = newIsolatedContext())
}

/** Reopens the tab in a fresh container of its own, or back in its space's container. */
fun Components.setTabIsolated(tabId: String, isolated: Boolean) = reopenInContainer(tabId, if (isolated) newIsolatedContext() else null)

/** A closed isolated tab that can still be brought back (UndoMiddleware keeps it for a few seconds). */
fun Components.undoableIsolatedTab(state: BrowserState): Boolean = state.undoHistory.tabs.any { t ->
    isIsolatedContext(t.state.contextId) && t.state.id !in unloadingTabIds && state.tabs.none { it.id == t.state.id }
}

fun Components.undoCloseTab() {
    val metas = sidebar.lastRemoved
    store.dispatch(UndoAction.RestoreRecoverableTabs)
    // The middleware restores in a Main coroutine it just launched; this one runs right after it.
    appScope.launch {
        val live = store.state.tabs.mapTo(HashSet()) { it.id }
        sidebar.update { s ->
            val back = metas.filter { (id, m) -> id in live && s.spaces.any { it.uuid == m.spaceId } }
                .mapValues { (_, m) -> if (s.folders.any { it.id == m.folderId }) m else m.copy(folderId = null) }
            s.copy(tabMeta = s.tabMeta + back)
        }
    }
}

/**
 * Deletes the data of isolated containers once no tab uses them: now (left over from a killed app) and after closes.
 * Call only after the session is restored; before that every container looks unused.
 */
fun Components.startWipingIsolatedData() {
    appScope.launch {
        store.flow(null).map { s -> (s.tabs.map { it.contextId } + s.undoHistory.tabs.map { it.state.contextId }).toSet() }
            .distinctUntilChanged()
            // Undo clears its history just before the tab is back; collectLatest drops the wipe when the tab returns.
            .collectLatest { inUse ->
                delay(1_000)
                val unused = sidebar.state.value.unusedIsolatedContexts(inUse)
                if (unused.isEmpty()) return@collectLatest
                unused.forEach { clearContainerData(it) }
                sidebar.update { it.copy(isolatedContexts = it.isolatedContexts - unused) }
            }
    }
}

/**
 * Reopens every tab whose container doesn't match its space (see Sidebar.tabsOutsideContainer).
 * A tab can't change container in place, so it's recreated at its current URL: back history is lost
 * (same as desktop Zen). Sidebar meta and selection carry over.
 */
fun Components.fixContainers() {
    val live = store.state.tabs.associate { it.id to it.contextId }
    sidebar.state.value.tabsOutsideContainer(live).forEach { reopenInContainer(it, sidebar.state.value.tabMeta[it]?.isolatedContextId) }
}

/** [isolatedContext] null = the space's container. */
private fun Components.reopenInContainer(tabId: String, isolatedContext: String?) {
    val s = sidebar.state.value
    val meta = s.tabMeta[tabId] ?: return
    val space = s.spaces.find { it.uuid == meta.spaceId } ?: return
    val tab = store.state.tabs.find { it.id == tabId } ?: return
    val newId = UUID.randomUUID().toString()
    store.dispatch(
        TabListAction.AddTabAction(
            createTab(url = tab.content.url, id = newId, contextId = isolatedContext ?: space.contextId, title = tab.content.title),
            select = store.state.selectedTabId == tabId,
        ),
    )
    sidebar.update { it.copy(tabMeta = it.tabMeta + (newId to meta.copy(isolatedContextId = isolatedContext))) } // replace the auto-created meta
    unloadingTabIds += tabId // a move, not a close
    store.dispatch(TabListAction.RemoveTabAction(tabId))
}

/** Turns cookie isolation for a space on (fresh container) or off; existing tabs are moved over. */
fun Components.setSpaceIsolated(spaceId: String, isolated: Boolean) {
    val old = sidebar.state.value.spaces.find { it.uuid == spaceId } ?: return
    // ponytail: random id avoids reusing a deleted space's cookie jar and clashing with small
    // Firefox container ids from a desktop import; a persisted counter if that ever matters.
    val id = if (isolated) Random.nextInt(1_000, Int.MAX_VALUE) else 0
    sidebar.update { it.updateSpace(spaceId) { s -> s.copy(containerTabId = id) } }
    fixContainers()
    if (spaceId == sidebar.state.value.activeSpaceId) selectInActiveSpace(excluding = null) // essentials may no longer match
    old.contextId?.let { clearContainerData(it) }
}

fun Components.deleteSpace(spaceId: String) {
    val contextId = sidebar.state.value.spaces.find { it.uuid == spaceId }?.contextId
    val (next, toClose) = sidebar.state.value.deleteSpace(spaceId)
    sidebar.update { next }
    toClose.forEach { tabsUseCases.removeTab(it) }
    switchSpace(next.activeSpaceId)
    contextId?.let { clearContainerData(it) }
}

/**
 * Zen's pinned "close": drop the page and its history, keep the item, back at its home URL, unloaded.
 * AC can't clear a tab's saved engine state in place, so the tab is recreated with the same id
 * (same thing Zen does by replacing the tab's session-history entries before discarding it).
 */
fun Components.unloadAndReset(tabId: String) {
    val meta = sidebar.state.value.tabMeta[tabId] ?: return
    val tab = store.state.tabs.find { it.id == tabId } ?: return
    val home = meta.homeUrl ?: tab.content.url
    if (store.state.selectedTabId == tabId) selectInActiveSpace(excluding = tabId)

    unloadingTabIds += tabId // keeps this removal out of Recently closed
    store.dispatch(TabListAction.RemoveTabAction(tabId))
    store.dispatch(TabListAction.AddTabAction(createTab(url = home, id = tabId, contextId = tab.contextId), select = false))
    sidebar.update { it.copy(tabMeta = it.tabMeta + (tabId to meta)) } // the remove dropped it
}

/** Close for any tab: pins/essentials/folder children unload, regular tabs close. */
fun Components.closeTab(tabId: String) {
    if (sidebar.state.value.tabMeta[tabId]?.isPersistent == true) unloadAndReset(tabId)
    else tabsUseCases.removeTab(tabId)
}

fun Components.closeInactiveTabs(now: Long = System.currentTimeMillis()) {
    val lastUsed = store.state.tabs.associate { it.id to maxOf(it.lastAccess, it.createdAt) }
    val ids = sidebar.state.value.inactiveTabs(lastUsed, store.state.selectedTabId, now, INACTIVE_TAB_MAX_AGE_MS)
    if (ids.isNotEmpty()) tabsUseCases.removeTabs(ids)
}

/** Reopens a recently closed tab (as a regular tab in the active space) and selects it. */
fun Components.restoreClosedTab(tab: TabState) {
    appScope.launch {
        tabsUseCases.restore(tab, recentlyClosed.engineStateStorage(), true)
        store.dispatch(RecentlyClosedAction.RemoveClosedTabAction(tab))
    }
}
