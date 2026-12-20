# Nook (formerly Zen for Android) — MVP Spec

Personal-use Android browser that brings Zen desktop's spaces / folders / essentials UX to mobile.
Not a port: Zen desktop's XUL/JS chrome cannot run on Android. Rebuilt on GeckoView + Mozilla Android Components (AC) with a Compose UI.

## 1. Platform

| Decision | Value |
|---|---|
| Engine | GeckoView, **release** channel (`org.mozilla.geckoview:geckoview`) |
| Browser plumbing | Android Components (`org.mozilla.components:*`), version matching the GeckoView release |
| Repo | `maven.mozilla.org/maven2` added to `settings.gradle.kts` |
| ABI | `arm64-v8a` only (add `x86_64` to debug if an emulator is needed) |
| minSdk | 26 (required by GeckoView 162) |
| compileSdk | 37.2 (required by GeckoView 162) |
| Kotlin | 2.4.21 (GeckoView 162 pulls kotlin-stdlib 2.4.x) |
| App id / package | `dev.nezha.nook` |
| Modules | Single `:app` module, no DI framework; `Components` object (AC sample-browser style) |

## 2. MVP scope

In: basic browsing (URL bar, tabs, history, session restore), sidebar, spaces, folders, pinned items, essentials, per-space themes, uBlock Origin, desktop import.

Out (deferred): split view, compact mode, Zen Mods, private tabs, Firefox Sync, nested folder UI, theme texture/grain, full add-on store UI.

## 3. Data model

Mirrors desktop Zen's `zen-sessions.jsonlz4` "sidebar" object (verified against `src/zen/sessionstore/ZenSessionManager.sys.mjs` and `src/zen/folders/ZenFolders.mjs`), so import is a straight mapping.

Two stores:

- **AC `BrowserStore` + `SessionStorage`** owns every tab (regular, pinned, folder children, essentials). AC tab ids are stable across restore and are the join key. Restored tabs have no `EngineSession` until selected (lazy, same as Zen).
- **Sidebar store** (`StateFlow`, persisted as `sidebar.json` via `kotlinx.serialization` + `AtomicFile`, ~1 s debounce, `.prev` copy) owns everything Zen-specific:

```kotlin
data class Sidebar(
    val spaces: List<Space>,
    val folders: List<Folder>,
    val tabMeta: Map<String /* AC tab id */, TabMeta>,
    val activeSpaceId: String,
)

data class Space(
    val uuid: String,
    val name: String,
    val icon: String,            // Zen icon key or emoji
    val containerTabId: Int = 0, // 0 = no container; otherwise GeckoView contextId
    val position: Int,
    val theme: SpaceTheme?,
)

data class SpaceTheme(
    val type: String,
    val gradientColors: List<Long>, // 1..3 stops, ARGB
    val opacity: Float,
    val rotation: Float,
    val texture: Float = 0f,        // stored, not rendered in MVP
)

data class Folder(
    val id: String,
    val name: String,
    val workspaceId: String,
    val parentId: String? = null,   // kept for nesting; UI shows one level only
    val collapsed: Boolean,
    val userIcon: String?,          // Zen icon key or emoji
    val position: Int,
)

data class TabMeta(
    val spaceId: String,
    val pinned: Boolean = false,
    val essential: Boolean = false,
    val folderId: String? = null,
    val homeUrl: String? = null,      // pinned "reset" target
    val zenStaticLabel: String? = null, // user rename
    val position: Int,
)
```

Ordering: `position` per section (desktop uses `prevSiblingInfo` linked lists; the importer converts).

### Consistency

- AC `Middleware` is the single sync point: on `TabListAction` add/remove, update `tabMeta` in the same dispatch.
- **Reconcile pass** after `SessionStorage` restore (pure function, unit-tested):
  - meta without tab → pinned/essential: recreate tab from `homeUrl`; otherwise drop meta.
  - tab without meta → assign to active space as a regular tab.
  - folder with missing space → move to active space.

## 4. Behavior

### Spaces
- Each space: name, icon, optional container (off by default; toggle "Isolate this space" generates a contextId).
- New tabs are created with `contextId = space.containerTabId` (when non-zero).
- Moving a tab to a space with a different container = close + reopen URL in the new contextId (history lost, same as desktop).

### Essentials
- Keyed by container, not space: visible in every space whose `containerTabId` matches. With containers off → effectively global.
- Max 6 on phones (one row). No folders inside essentials.

### Pinned items & folders
- Pinned items and folder children are real AC tabs + `TabMeta`.
- **Close** (X/swipe) = suspend engine session (`EngineAction.SuspendEngineSessionAction`) and reset to `homeUrl`. Item stays.
- **Reset** shown when current URL ≠ `homeUrl`.
- Collapsed folder still shows its active child.
- Long-press (phone) / right-click / ⋮ (tablet) menu: Rename, Change icon, Reset, Unpin, Delete, Move to folder, Move to space, Make essential.

### Regular tabs
- Restore everything on start.
- Auto-close regular tabs inactive > **3 days** (`TabSessionState.lastAccess`); check on start + periodically. Closed tabs go to recently-closed (`feature-recentlyclosed`). Pinned/folder/essential tabs exempt. Setting: off / 12h / 24h / 3d / 7d.

### Drawer filter
Visible in current space = `(essential && tab.contextId matches space.containerTabId) || meta.spaceId == current`.

## 5. UI

Compose throughout; AC View-based widgets wrapped where needed.

Layout, top to bottom (matches desktop): space header → essentials grid → pinned items & folders → divider → `+` new tab → regular tabs.

| Window width | Sidebar |
|---|---|
| < 600dp (phone) | Bottom `BrowserToolbar`; full-height left drawer opened from toolbar button / toolbar swipe. **No edge swipe** (conflicts with system back). Horizontal swipe inside drawer switches spaces. |
| ≥ 600dp (tablet) | Persistent collapsed icon rail, expands on tap. Same Compose content. |

### Reordering
- Phone: menu for cross-section moves; "Edit" toggle shows drag handles for reorder **within a section** (`sh.calvin.reorderable`). Edit mode also supports multi-select → "Group into folder".
- Tablet: full Zen-style hold-and-drop (across sections, into folders, onto space icons). Item menu via right-click / ⋮.
- New folder: `+` menu → name + icon.

### Theming
- Per-space gradient behind drawer + toolbar; accent color = first gradient stop. M3 surfaces stay neutral (system light/dark).
- Picker: ~6 presets + up to 3 custom stops, rotation, opacity. Cross-fade on space switch.

### Icons
- Zen desktop's selectable icon set (87 Ionicons, MIT, credited in `ui/ZenIconPaths.kt`), path data compiled into Kotlin and built as Compose `ImageVector`s. Key = desktop's own `chrome://browser/skin/zen-icons/selectable/<name>.svg` string, so import is a pass-through.
- Emoji allowed for space and folder icons. Icon field holds key or emoji.

## 6. Extensions
- First run: install uBlock Origin via `WebExtensionController.install(<AMO latest.xpi URL>)`.
- `feature-addons`: `AddonManager` + `DefaultAddonUpdater` (WorkManager) for updates.
- Extensions screen: list, enable/disable, settings, remove.
- Other add-ons: browse AMO in a tab; GeckoView intercepts `.xpi`, app shows permission prompt.
- Extension popups in a bottom sheet (`WebExtensionPopupObserver`); browser actions in the URL bar ⋮ menu.
- Release GeckoView only accepts AMO-signed extensions.

## 7. Desktop import
- Settings → "Import from Zen desktop" → Android file picker → `zen-sessions.jsonlz4`.
- Decode mozLz4 (8-byte magic `mozLz40\0` + 4-byte size + LZ4 block) → JSON.
- Map `spaces[]`, `folders[]`, `tabs[]` where `pinned` (+ essential flag, workspace id, `zenStaticLabel`) → `Sidebar` + new AC tabs (unloaded).
- `prevSiblingInfo` → `position`; nested folders flattened to one level in UI (`parentId` preserved).
- One-way snapshot; re-import replaces spaces/folders/pins after confirmation.

## 8. Code layout

```
app/src/main/java/<pkg>/
  Components.kt          engine, store, sessionStorage, sidebarStore, addonManager
  browser/               GeckoView host, toolbar, engine wiring
  sidebar/               Sidebar model, store, persistence, middleware, reconcile
  spaces/                space switching, containers, theme
  addons/                uBlock install, extensions screen, popups
  importer/              mozLz4 decode + zen-sessions mapper
```

Tests: one JVM unit test for `reconcile()`; one for the importer mapper using a sample `zen-sessions` JSON fixture.

## 9. Build order

1. Gradle: Mozilla maven, GeckoView + AC deps, arm64 filter, minSdk bump, app id. Single tab loads a page.
2. `Components`, `BrowserStore`, `SessionStorage`, bottom toolbar, tabs, history, session restore.
3. Sidebar model + store + persistence + middleware + reconcile (+ test).
4. Drawer UI (phone): spaces, essentials, pinned, folders, tabs, long-press menu.
5. Pinned behavior (unload/reset), auto-close inactive tabs, recently closed.
6. Containers per space.
7. Themes + icons.
8. uBlock + extensions screen + popups.
9. Edit-mode reorder; tablet rail + drag-and-drop.
10. Desktop import (+ test).

## Status
- Step 1 done: GeckoView 162.0.20261214154921, single session renders on device.
- Step 2 done: AC 162.0.1 (pins the same GeckoView build via `geckoview-omni`). BrowserStore + EngineMiddleware, SessionStorage restore + AutoSave, bottom BrowserToolbar with tab counter, Places history, temporary tabs sheet. Search engine hard-coded to DuckDuckGo.
- Step 3 done: `sidebar/Sidebar.kt` (model + pure `onTabsChanged` / `reconcile`), `sidebar/SidebarStore.kt` (StateFlow, AtomicFile, 1 s debounce, flush on activity stop, `sidebar.json.prev` fallback, BrowserStore middleware diffing tab ids). 5 unit tests in `SidebarTest`. Verified on device: tabs adopted into default space, missing pin recreated with same id, closed tab's meta removed.
- Rule chosen: removing a tab always drops its meta (pins included). Pins only come back via reconcile when sidebar.json outlives the session file. Step 5 makes pin "close" = suspend, so normal use never removes a pin's tab.
- Step 4 done: `sidebar/Drawer.kt` — ModalNavigationDrawer opened from the tab counter (no edge swipe), HorizontalPager per space, essentials row, pins + folders (collapse keeps active child), divider, new tab, regular tabs, long-press menu (rename, pin/unpin, essentials, move to folder/space, close), space menu (new/rename/delete space, new folder). Favicons via AC `BrowserIcons`. Pure edit ops in `Sidebar.kt`, 3 more unit tests (8 total). Verified on device incl. cold-start persistence.
- Known gaps: favicons of unloaded tabs show a letter until the tab loads (AC icons are in-memory); no toolbar swipe to open drawer yet.
- Step 5 done (`sidebar/SidebarActions.kt`): pin/essential/folder-child close = unload & reset (tab recreated with same id at homeUrl; AC can't clear engine state in place), "Reset to pinned page", ✕ on rows (pins only while loaded), regular tabs auto-closed after 3 days unused (on app start + activity start; constant until settings exist), Recently closed (last 20) restorable from the space menu.
- Recently closed needs AC's `UndoMiddleware`: tabs reach it when the undo window (default 5 s) ends. A filter middleware before `RecentlyClosedMiddleware` drops unloaded pins. Verified on device: unloaded essential absent, closed tab present and restorable with its id.
- Not verified on device: the 3-day auto-close (unit-tested only).
- Step 6 done: per-space "Isolate cookies (container)" toggle (random container id ≥ 1000, avoids reusing a deleted space's jar and clashing with imported Firefox container ids), new tabs via `Components.newTab()` open in the active space's container, `fixContainers()` reopens any tab whose container doesn't match its space (moves, isolation toggles, startup), moving the selected tab follows it to its new space, container data cleared on space delete / isolation off. Invariant unit-tested (`ContainerTest`). Verified on device with httpbin cookies: isolated space sees none of the shared cookies, its own cookie stays separate, a tab moved back reloads with the shared cookie.
- Step 7 done (`ui/SpaceStyle.kt`, `ui/ZenIconPaths.kt` generated from desktop SVGs): space + folder "Change icon" (icon grid + emoji field + None), space "Change theme" (8 two-stop gradient presets + None, rotation 135°), gradient behind drawer (incl. under system bars) and toolbar at half opacity, accent = first stop for selection highlights, space icon strip at drawer bottom (desktop placement, shown when ≥2 spaces, tap to switch), header shows space icon. Verified on device incl. cold-start persistence. Not verified: emoji entry (adb can't type emoji), light mode. Deferred: color-wheel gradient editor, texture.
- Step 8 done (`addons/Addons.kt`, `addons/AddonsUi.kt`, dep `support-webextensions`): `WebExtensionSupport` + extension process spawning enabled at startup; uBlock Origin installed once from AMO's latest.xpi (permission prompt auto-approved for uBlock only; pref `ublock_auto_installed` set on success so a removed uBlock stays removed; retried next launch if offline); toolbar browser-action buttons (`WebExtensionToolbarFeature`); action popups shown in a dialog with their own engine view; install/permission prompts as dialogs, post-install/failure as toasts; Extensions… screen in the space menu (enable/disable, Settings = options page in new tab, Remove, Get add-ons → AMO). Verified on device: auto-install, popup, blocking (9 requests on speedtest.net), disable/enable, options page. Not verified (device dropped off adb): installing from an AMO page, Remove.
- Step 9 done: "Reorder" in the space menu turns on edit mode (≡ handles replace ✕/chevrons, Done in header); drag reorders within a section only — pins+folders, one folder's children, regular tabs (`sh.calvin.reorderable` 3.1.0, pure `Sidebar.reorder`, `ReorderTest`). ≥600dp: persistent 320dp side panel with the same content, tab counter shows/hides it. Verified on device (tablet via temporary `wm density 180`, then reset). Deferred: collapsed icon rail, cross-section/into-folder/onto-space drag-and-drop, essentials and space reordering (use menus: pin/essential/move to folder/space).
- Bottom bar redesign (after step 9, user request): AC BrowserToolbar replaced by Compose `toolbar/BottomBar.kt` — five separate chips on the space gradient: Home (phone: drawer, tablet: toggle panel), search pill (engine chip → DuckDuckGo/Google/Bing/Startpage/Brave, persisted; host shown unfocused, full URL selected on focus; URL-like input loads, else searches; load progress line; mic → Android voice input), tab counter (active space's tabs) → `toolbar/TabSwitcher.kt` grid with disk-saved page previews (`BrowserThumbnails` + `ThumbnailsMiddleware`), one pinned extension's browser action with badge (pick in ⋯ → "Pin extension to bar…" or Extensions screen; default uBlock), ⋯ menu (back/forward/reload, share, find in page, desktop site, extensions, pin). Verified on device: layout, tab switcher, ⋯ menu, uBlock button. Not verified (phone in use): engine picker, voice, find in page, desktop site, share.
- Step 10 done (`importer/MozLz4.kt` own LZ4 block decoder, `importer/ZenImport.kt`): space menu "Import from desktop Zen…" opens the system file picker (accepts `.jsonlz4` or decompressed `.json`). Imports spaces (name, icon, container id, gradient stops; desktop has no rotation → 135°), folders (split-view groups folded into their parent folder), pinned tabs, essentials (container from `userContextId`), folder tabs; home URL from `_zenPinnedInitialState`, label from `zenStaticLabel`. Skips regular tabs, glance tabs, empty folder placeholders, non-http URLs. Keeps desktop ids so re-import is a no-op. Tests: `MozLz4Test`, `ZenImportTest` (fixture). Verified against the user's two real desktop profiles (counts match raw file: 31 and 10 tabs). Verified on device: picker → "Imported 1 spaces and 10 pinned tabs", 4 folders with desktop icons and collapse state, pin loads on tap, all persists across cold start.
- Device pass, Dec 19: verified engine picker, Find in page (next and close), Desktop site on/off, Share sheet, installing from an addons.mozilla.org page (Dark Reader) and Remove. Voice: shows the "No voice input" toast here because the phone has no RECOGNIZE_SPEECH handler (`cmd package resolve-activity` finds none); untested where a recognizer exists. Fixes from this pass: GeckoView dynamic toolbar height set from the bar so page bottom sheets clear it; (tried padding the bar above the gesture zone; reverted at user request, finger taps there work); focusing the pill selects the full URL (the focusing tap used to clobber the selection); taps on AMO .xpi links go through `AmoInstallInterceptor` → `installWebExtension`, because Gecko's own link install did nothing here.
- Build quirk: `glean-native` capability conflict (geckoview-omni vs app-services) resolved in `app/build.gradle.kts` by preferring GeckoView's copy, same as Fenix.
