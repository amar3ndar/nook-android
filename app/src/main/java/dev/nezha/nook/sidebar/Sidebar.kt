package dev.nezha.nook.sidebar

import java.util.UUID
import kotlinx.serialization.Serializable

// Field names mirror desktop Zen's zen-sessions.jsonlz4 so the step-10 importer is a straight mapping.

@Serializable
data class Sidebar(
    val spaces: List<Space> = emptyList(),
    val folders: List<Folder> = emptyList(),
    /** Keyed by AC tab id (stable across session restore). */
    val tabMeta: Map<String, TabMeta> = emptyMap(),
    val activeSpaceId: String = "",
    /** Containers of isolated tabs that may still hold data on disk; wiped once unused (see unusedIsolatedContexts). */
    val isolatedContexts: Set<String> = emptySet(),
)

private const val ISOLATED_PREFIX = "nook-tab-"

/** Cookie container for a new isolated tab. Tabs opened from it share the container. */
fun newIsolatedContext(): String = ISOLATED_PREFIX + UUID.randomUUID()

fun isIsolatedContext(contextId: String?): Boolean = contextId?.startsWith(ISOLATED_PREFIX) == true

@Serializable
data class Space(
    val uuid: String,
    val name: String,
    /** Zen icon key or emoji. */
    val icon: String = "",
    /** 0 = no container; otherwise the space's tabs use a GeckoView contextId. */
    val containerTabId: Int = 0,
    val position: Int = 0,
    val theme: SpaceTheme? = null,
) {
    val contextId: String? get() = if (containerTabId == 0) null else "zen-container-$containerTabId"
}

@Serializable
data class SpaceTheme(
    val type: String = "gradient",
    /** 1..3 stops, ARGB. */
    val gradientColors: List<Long> = emptyList(),
    val opacity: Float = 1f,
    val rotation: Float = 0f,
    /** Stored for import round-trips; not rendered in MVP. */
    val texture: Float = 0f,
)

@Serializable
data class Folder(
    val id: String,
    val name: String,
    val workspaceId: String,
    /** Kept for desktop nesting; UI shows one level only. */
    val parentId: String? = null,
    val collapsed: Boolean = false,
    /** Zen icon key or emoji. */
    val userIcon: String? = null,
    val position: Int = 0,
)

@Serializable
data class TabMeta(
    val spaceId: String,
    val pinned: Boolean = false,
    val essential: Boolean = false,
    val folderId: String? = null,
    /** Pinned "reset" target. */
    val homeUrl: String? = null,
    /** User rename; overrides the page title. */
    val zenStaticLabel: String? = null,
    val position: Int = 0,
    /** Set for an isolated tab: its own cookie container, used instead of the space's. */
    val isolatedContextId: String? = null,
) {
    /** Pins, essentials and folder children survive their tab going away; regular tabs don't. */
    val isPersistent: Boolean get() = pinned || essential || folderId != null
}

/** A tab the caller must (re)create in the BrowserStore, reusing [id] so its metadata stays attached. */
data class TabToCreate(val id: String, val url: String, val contextId: String?)

/** Guarantees at least one space and a valid active space. */
fun Sidebar.withValidSpaces(newId: () -> String = { UUID.randomUUID().toString() }): Sidebar {
    val spaces = spaces.ifEmpty { listOf(Space(uuid = newId(), name = "Space")) }
    val active = activeSpaceId.takeIf { id -> spaces.any { it.uuid == id } } ?: spaces.first().uuid
    return copy(spaces = spaces, activeSpaceId = active)
}

/**
 * Live sync, run after every BrowserStore action that changed the tab list.
 * [removed]: tabs that existed before the action and are gone now. [added]: new tab ids.
 * [contexts]: tab id -> contextId of the added tabs.
 */
fun Sidebar.onTabsChanged(removed: Set<String>, added: List<String>, contexts: Map<String, String?> = emptyMap()): Sidebar {
    if (removed.isEmpty() && added.none { it !in tabMeta }) return this
    val meta = tabMeta - removed
    var next = meta.regularPositionEnd(activeSpaceId)
    val newMeta = added.filter { it !in meta }.associateWith {
        TabMeta(spaceId = activeSpaceId, position = next++, isolatedContextId = contexts[it]?.takeIf(::isIsolatedContext))
    }
    return copy(tabMeta = meta + newMeta, isolatedContexts = isolatedContexts + newMeta.values.mapNotNull { it.isolatedContextId })
}

/**
 * Startup pass after SessionStorage restore: repairs drift between the two stores.
 * - persistent meta whose tab is missing -> recreate the tab from homeUrl (same id)
 * - other meta whose tab is missing -> drop
 * - tab without meta -> regular tab in the active space
 * - folders / meta pointing at missing spaces or folders -> re-homed
 */
fun Sidebar.reconcile(tabIds: List<String>, contexts: Map<String, String?> = emptyMap()): Pair<Sidebar, List<TabToCreate>> {
    val s = withValidSpaces()
    val spaceIds = s.spaces.map { it.uuid }.toSet()
    val folders = s.folders.map { if (it.workspaceId in spaceIds) it else it.copy(workspaceId = s.activeSpaceId) }
    val folderIds = folders.map { it.id }.toSet()
    val liveIds = tabIds.toSet()

    val toCreate = mutableListOf<TabToCreate>()
    val meta = s.tabMeta.mapNotNull { (id, m) ->
        var fixed = m
        if (fixed.spaceId !in spaceIds) fixed = fixed.copy(spaceId = s.activeSpaceId)
        if (fixed.folderId != null && fixed.folderId !in folderIds) fixed = fixed.copy(folderId = null)
        when {
            id in liveIds -> id to fixed
            fixed.isPersistent && fixed.homeUrl != null -> {
                toCreate += TabToCreate(id, fixed.homeUrl, fixed.isolatedContextId ?: s.spaces.first { it.uuid == fixed.spaceId }.contextId)
                id to fixed
            }
            else -> null
        }
    }.toMap()

    val reconciled = s.copy(folders = folders, tabMeta = meta).onTabsChanged(emptySet(), tabIds, contexts)
    return reconciled to toCreate
}

private fun Map<String, TabMeta>.regularPositionEnd(spaceId: String): Int =
    values.filter { it.spaceId == spaceId && !it.isPersistent }.maxOfOrNull { it.position + 1 } ?: 0

// ---- Drawer view -------------------------------------------------------------------------------

sealed interface PinnedEntry {
    val position: Int
    /** Tab id or folder id; also the drawer's list key. */
    val key: String get() = when (this) { is Pin -> tabId; is FolderEntry -> folder.id }
    data class Pin(val tabId: String, override val position: Int) : PinnedEntry
    data class FolderEntry(val folder: Folder, val tabIds: List<String>) : PinnedEntry {
        override val position get() = folder.position
    }
}

data class SpaceView(val essentials: List<String>, val pinned: List<PinnedEntry>, val regular: List<String>)

/**
 * What the drawer shows for [space]. [liveTabs] maps live tab id -> contextId; meta without a live tab is hidden.
 * Essentials are keyed by container, not space (same as desktop Zen).
 */
fun Sidebar.viewFor(space: Space, liveTabs: Map<String, String?>): SpaceView {
    val live = tabMeta.filterKeys { it in liveTabs }
    val essentials = live.filter { (id, m) -> m.essential && liveTabs[id] == space.contextId }
        .entries.sortedBy { it.value.position }.map { it.key }
    val inSpace = live.filter { !it.value.essential && it.value.spaceId == space.uuid }
    val pins = inSpace.filter { it.value.pinned && it.value.folderId == null }
        .map { PinnedEntry.Pin(it.key, it.value.position) }
    val folderEntries = folders.filter { it.workspaceId == space.uuid }.map { f ->
        PinnedEntry.FolderEntry(f, inSpace.filter { it.value.folderId == f.id }.entries.sortedBy { it.value.position }.map { it.key })
    }
    val regular = inSpace.filter { !it.value.isPersistent }.entries.sortedBy { it.value.position }.map { it.key }
    return SpaceView(essentials, (pins + folderEntries).sortedBy { it.position }, regular)
}

// ---- Edits (pure; UI calls sidebarStore.update { it.xxx() }) -----------------------------------

private fun Sidebar.updateMeta(id: String, f: (TabMeta) -> TabMeta): Sidebar =
    tabMeta[id]?.let { copy(tabMeta = tabMeta + (id to f(it))) } ?: this

/** Pins and folders share one ordering inside a space's pinned section. */
private fun Sidebar.pinnedEnd(spaceId: String): Int = maxOf(
    tabMeta.values.filter { it.spaceId == spaceId && it.pinned && it.folderId == null && !it.essential }
        .maxOfOrNull { it.position + 1 } ?: 0,
    folders.filter { it.workspaceId == spaceId }.maxOfOrNull { it.position + 1 } ?: 0,
)

private fun Sidebar.folderEnd(folderId: String) =
    tabMeta.values.filter { it.folderId == folderId }.maxOfOrNull { it.position + 1 } ?: 0

private fun Sidebar.essentialEnd() = tabMeta.values.filter { it.essential }.maxOfOrNull { it.position + 1 } ?: 0

fun Sidebar.pin(id: String, url: String) = updateMeta(id) {
    it.copy(pinned = true, essential = false, folderId = null, homeUrl = it.homeUrl ?: url, position = pinnedEnd(it.spaceId))
}

fun Sidebar.unpin(id: String) = updateMeta(id) {
    it.copy(pinned = false, essential = false, folderId = null, homeUrl = null, position = tabMeta.regularPositionEnd(it.spaceId))
}

/** Not for isolated tabs: essentials show in every space with the same container, and theirs matches none. */
fun Sidebar.makeEssential(id: String, url: String) = updateMeta(id) {
    if (it.isolatedContextId != null) it
    else it.copy(essential = true, pinned = false, folderId = null, homeUrl = it.homeUrl ?: url, position = essentialEnd())
}

/** Folder children are pins of the folder's space. */
fun Sidebar.moveToFolder(id: String, folderId: String, url: String): Sidebar {
    val folder = folders.find { it.id == folderId } ?: return this
    return updateMeta(id) {
        it.copy(spaceId = folder.workspaceId, pinned = true, essential = false, folderId = folderId,
            homeUrl = it.homeUrl ?: url, position = folderEnd(folderId))
    }
}

fun Sidebar.moveToSpace(id: String, spaceId: String) = updateMeta(id) {
    val pinned = it.pinned || it.folderId != null
    it.copy(spaceId = spaceId, folderId = null, essential = false, pinned = pinned,
        position = if (pinned) pinnedEnd(spaceId) else tabMeta.regularPositionEnd(spaceId))
}

fun Sidebar.renameTab(id: String, label: String?) = updateMeta(id) { it.copy(zenStaticLabel = label?.ifBlank { null }) }

fun Sidebar.newFolder(name: String, spaceId: String, id: String = UUID.randomUUID().toString()) =
    copy(folders = folders + Folder(id = id, name = name, workspaceId = spaceId, position = pinnedEnd(spaceId)))

fun Sidebar.updateFolder(id: String, f: (Folder) -> Folder) = copy(folders = folders.map { if (it.id == id) f(it) else it })

/** Children stay pinned, moved to the end of the space's pinned section. */
fun Sidebar.deleteFolder(id: String): Sidebar {
    val folder = folders.find { it.id == id } ?: return this
    var s = copy(folders = folders - folder)
    tabMeta.filterValues { it.folderId == id }.keys.forEach { child -> s = s.pin(child, "") }
    return s
}

fun Sidebar.newSpace(name: String, id: String = UUID.randomUUID().toString()) = copy(
    spaces = spaces + Space(uuid = id, name = name, position = (spaces.maxOfOrNull { it.position } ?: -1) + 1),
    activeSpaceId = id,
)

fun Sidebar.updateSpace(id: String, f: (Space) -> Space) = copy(spaces = spaces.map { if (it.uuid == id) f(it) else it })

/** Returns the new sidebar and the tab ids the caller must close. Refuses to delete the last space. */
fun Sidebar.deleteSpace(id: String): Pair<Sidebar, List<String>> {
    if (spaces.size <= 1) return this to emptyList()
    val remaining = spaces.filter { it.uuid != id }
    val active = if (activeSpaceId == id) remaining.first().uuid else activeSpaceId
    val toClose = tabMeta.filter { it.value.spaceId == id && !it.value.essential }.keys.toList()
    val meta = (tabMeta - toClose.toSet()).mapValues { (_, m) -> if (m.spaceId == id) m.copy(spaceId = active) else m }
    return copy(spaces = remaining, folders = folders.filter { it.workspaceId != id }, tabMeta = meta, activeSpaceId = active) to toClose
}

/**
 * Regular tabs unused for longer than [maxAgeMs]. Never the selected tab; pins, essentials and
 * folder children are exempt, and so are isolated tabs (closing one wipes its login). [lastUsed]: tab id -> last access (or creation) time, epoch ms.
 */
fun Sidebar.inactiveTabs(lastUsed: Map<String, Long>, selectedId: String?, now: Long, maxAgeMs: Long): List<String> =
    lastUsed.filter { (id, t) -> id != selectedId && tabMeta[id]?.let { it.isPersistent || it.isolatedContextId != null } != true && now - t > maxAgeMs }.keys.toList()

/**
 * Non-essential live tabs whose container doesn't match their space's (after a move or an isolation
 * toggle). They must be reopened in the right container. [liveTabs]: tab id -> contextId.
 * Essentials are exempt: they are keyed by their own container. Isolated tabs keep theirs in any space.
 */
fun Sidebar.tabsOutsideContainer(liveTabs: Map<String, String?>): List<String> {
    val spaceContext = spaces.associate { it.uuid to it.contextId }
    return tabMeta.filter { (id, m) ->
        id in liveTabs && !m.essential && m.spaceId in spaceContext && liveTabs[id] != (m.isolatedContextId ?: spaceContext[m.spaceId])
    }.keys.toList()
}

/** Isolated containers no tab uses any more. [inUse]: contextIds of all open tabs and of closed ones that can still be undone. */
fun Sidebar.unusedIsolatedContexts(inUse: Collection<String?>): Set<String> = isolatedContexts - inUse.filterNotNull().toSet()

/** Rewrites positions so [orderedKeys] (tab ids and/or folder ids of one drawer section) sort in that order. */
fun Sidebar.reorder(orderedKeys: List<String>): Sidebar {
    val pos = orderedKeys.withIndex().associate { it.value to it.index }
    return copy(
        tabMeta = tabMeta.mapValues { (id, m) -> pos[id]?.let { m.copy(position = it) } ?: m },
        folders = folders.map { f -> pos[f.id]?.let { f.copy(position = it) } ?: f },
    )
}
