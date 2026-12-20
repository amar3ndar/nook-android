package dev.nezha.nook.importer

import dev.nezha.nook.sidebar.Folder
import dev.nezha.nook.sidebar.Sidebar
import dev.nezha.nook.sidebar.Space
import dev.nezha.nook.sidebar.SpaceTheme
import dev.nezha.nook.sidebar.TabMeta
import dev.nezha.nook.sidebar.TabToCreate
import kotlinx.coroutines.launch
import dev.nezha.nook.sidebar.fixContainers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

data class ImportResult(val sidebar: Sidebar, val toCreate: List<TabToCreate>, val spaces: Int, val tabs: Int)

/**
 * Merges desktop Zen's `zen-sessions.jsonlz4` sidebar (decompressed JSON) into [this].
 *
 * Imported: spaces (name, icon, container, gradient), folders, pinned tabs, essentials, folder tabs.
 * Skipped: regular (unpinned) tabs, split views, glance tabs, empty placeholder tabs.
 * Desktop ids are kept (space uuid, folder id, tab zenSyncId), so importing the same file twice adds nothing.
 */
fun Sidebar.importZenSession(json: String): ImportResult {
    val root = Json.parseToJsonElement(json).jsonObject
    val existingSpaces = spaces.map { it.uuid }.toSet()

    val newSpaces = root.arr("spaces").mapIndexedNotNull { i, el ->
        val o = el.jsonObject
        val uuid = o.str("uuid") ?: return@mapIndexedNotNull null
        if (uuid in existingSpaces) return@mapIndexedNotNull null
        Space(
            uuid = uuid,
            name = o.str("name") ?: "Space",
            icon = o.str("icon").orEmpty(),
            containerTabId = o.int("containerTabId") ?: 0,
            position = (spaces.maxOfOrNull { it.position + 1 } ?: 0) + (o.int("position") ?: i),
            theme = (o["theme"] as? JsonObject)?.let(::theme),
        )
    }
    val allSpaces = spaces + newSpaces
    val spaceIds = allSpaces.map { it.uuid }.toSet()
    val fallbackSpace = newSpaces.firstOrNull()?.uuid ?: activeSpaceId

    // Split-view groups are layout, not folders: their tabs go to the enclosing folder.
    val folderObjs = root.arr("folders").map { it.jsonObject }
    val splitParent = folderObjs.filter { it.bool("splitViewGroup") }.associate { it.str("id") to it.str("parentId") }
    val existingFolders = folders.map { it.id }.toSet()
    val newFolders = folderObjs.filter { !it.bool("splitViewGroup") }.mapIndexedNotNull { i, o ->
        val id = o.str("id") ?: return@mapIndexedNotNull null
        if (id in existingFolders) return@mapIndexedNotNull null
        Folder(
            id = id,
            name = o.str("name") ?: "Folder",
            workspaceId = o.str("workspaceId")?.takeIf { it in spaceIds } ?: fallbackSpace,
            parentId = o.str("parentId"),
            collapsed = o.bool("collapsed"),
            userIcon = o.str("userIcon"),
            position = i,
        )
    }
    val folderIds = (folders + newFolders).map { it.id }.toSet()

    val toCreate = mutableListOf<TabToCreate>()
    val newMeta = LinkedHashMap<String, TabMeta>()
    val containerOf = allSpaces.associate { it.uuid to it.contextId }
    root.arr("tabs").forEachIndexed { i, el ->
        val t = el.jsonObject
        val id = t.str("zenSyncId") ?: return@forEachIndexed
        val essential = t.bool("zenEssential")
        val group = t.str("groupId")?.let { splitParent[it] ?: it }?.takeIf { it in folderIds }
        if (!(t.bool("pinned") || essential || group != null)) return@forEachIndexed
        if (t.bool("zenIsGlance") || t.bool("zenIsEmpty") || id in tabMeta) return@forEachIndexed
        val url = (t["_zenPinnedInitialState"] as? JsonObject)?.obj("entry")?.str("url") ?: currentUrl(t) ?: return@forEachIndexed
        if (!url.startsWith("http")) return@forEachIndexed // about:, moz-extension:, file: don't carry over
        val spaceId = t.str("zenWorkspace")?.takeIf { it in spaceIds } ?: fallbackSpace
        val contextId = if (essential) (t.int("userContextId") ?: 0).takeIf { it != 0 }?.let { "zen-container-$it" } else containerOf[spaceId]
        newMeta[id] = TabMeta(
            spaceId = spaceId, pinned = !essential && group == null, essential = essential, folderId = if (essential) null else group,
            homeUrl = url, zenStaticLabel = t.str("zenStaticLabel"), position = i,
        )
        toCreate += TabToCreate(id, url, contextId)
    }
    return ImportResult(
        copy(spaces = allSpaces, folders = folders + newFolders, tabMeta = tabMeta + newMeta),
        toCreate, newSpaces.size, toCreate.size,
    )
}

private fun currentUrl(t: JsonObject): String? {
    val entries = (t["entries"] as? JsonArray) ?: return null
    val index = (t.int("index") ?: entries.size).coerceIn(1, entries.size.coerceAtLeast(1))
    return entries.getOrNull(index - 1)?.jsonObject?.str("url")
}

/** Desktop stores colors as {c: [r, g, b], ...}; we keep ARGB longs. Desktop has no rotation, so use our default. */
private fun theme(o: JsonObject) = SpaceTheme(
    type = o.str("type") ?: "gradient",
    gradientColors = o.arr("gradientColors").mapNotNull { c ->
        val rgb = (c as? JsonObject)?.get("c") as? JsonArray ?: return@mapNotNull null
        val (r, g, b) = rgb.take(3).map { ((it as? JsonPrimitive)?.doubleOrNull ?: 0.0).toInt().coerceIn(0, 255) }.let {
            if (it.size == 3) it else return@mapNotNull null
        }
        0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    },
    opacity = (o["opacity"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 1f,
    rotation = 135f,
    texture = (o["texture"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 0f,
)

private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray) ?: emptyList()
private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull ?: str(k)?.toIntOrNull()
private fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false

/** Reads a picked `zen-sessions.jsonlz4` (or its decompressed .json), merges it and opens the imported tabs unloaded. */
fun dev.nezha.nook.Components.importDesktopSession(context: android.content.Context, uri: android.net.Uri, onDone: (String) -> Unit) {
    appScope.launch {
        val result = runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val json = if (bytes.size >= 8 && String(bytes, 0, 8, Charsets.ISO_8859_1) == "mozLz40\u0000") String(decodeMozLz4(bytes)) else String(bytes)
                sidebar.state.value.importZenSession(json)
            }
        }
        result.onSuccess { r ->
            sidebar.update { r.sidebar }
            r.toCreate.forEach {
                store.dispatch(
                    mozilla.components.browser.state.action.TabListAction.AddTabAction(
                        mozilla.components.browser.state.state.createTab(url = it.url, id = it.id, contextId = it.contextId), select = false,
                    ),
                )
            }
            fixContainers()
            onDone("Imported ${r.spaces} spaces and ${r.tabs} pinned tabs")
        }.onFailure { onDone("Import failed: ${it.message}") }
    }
}
