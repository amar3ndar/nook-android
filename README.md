# Nook

Nook is an unofficial Android browser that brings [Zen Browser](https://zen-browser.app)'s way of organising tabs to your phone: **spaces**, **folders**, **pinned tabs** and **essentials**. It runs on Mozilla's GeckoView engine, the same engine as Firefox for Android, so extensions like uBlock Origin work.

> This is a personal, community project. It is not made by or affiliated with the Zen Browser team or Mozilla.

<p align="center">
  <img src="docs/screenshots/browser.webp" width="250" alt="Browsing with the floating bottom bar">
  <img src="docs/screenshots/drawer.webp" width="250" alt="A themed space with essentials, a pinned tab, a folder and tabs">
  <img src="docs/screenshots/spaces.webp" width="250" alt="Long-press the space button to switch spaces">
</p>
<p align="center">
  <img src="docs/screenshots/theme.webp" width="250" alt="Per-space gradient themes">
  <img src="docs/screenshots/engines.webp" width="250" alt="Search engine picker">
  <img src="docs/screenshots/menu.webp" width="250" alt="Browser menu">
</p>
<p align="center">
  <img src="docs/screenshots/bookmarks.webp" width="250" alt="Bookmarks with search">
  <img src="docs/screenshots/history.webp" width="250" alt="History grouped by day, with search and Clear">
</p>

## Features

- **Spaces.** Keep separate sets of tabs for work, personal and anything else. Each space has its own name, icon (Zen icons or any emoji) and gradient colour theme.
- **Pinned tabs and folders.** Pin the sites you use all the time, and group them into folders. Closing a pinned tab unloads it and resets it to its pinned page instead of deleting it.
- **Essentials.** Up to 6 always-there sites shown as tiles at the top of every space.
- **Per-space cookie isolation (optional).** Turn a space into a container so its logins and cookies stay separate from other spaces.
- **Isolated tabs.** Give a single tab its own cookies and logins, for example to use two accounts on the same site. They're marked ❄ and survive restarts.
- **Floating bottom bar.** A space button (spaces and folders), a search/address pill with an engine picker and voice input, a tab switcher, a button you choose (New tab by default, or an extension), and a menu.
- **Extensions.** uBlock Origin is installed automatically on first launch. You can add more from [addons.mozilla.org](https://addons.mozilla.org/android/), and enable, disable, configure or remove them.
- **Downloads.** Asks before saving, shows progress in a notification, and saves to your Downloads folder. Tap the notification to open the file.
- **History and bookmarks.** Search your history, remove single pages, or clear the last hour, day or everything. Bookmark pages from the ⋯ menu.
- **Long-press menu.** Long-press a link or image to open it in a new or background tab, copy it, share it, download it, or search by image.
- **Default browser.** Links from other apps open in Nook; set it as your default from the ⋯ menu.
- **Import from desktop Zen.** Bring your spaces, folders, pinned tabs and essentials over from Zen on your computer.
- **Tidy by default.** Regular (unpinned) tabs that you haven't used for 3 days close automatically. Recently closed tabs can be reopened.
- **Tablet layout.** On screens 600dp wide or more, spaces and tabs show in a side panel instead of a drawer.

## Requirements

- Android 8.0 or newer
- A 64-bit ARM phone or tablet (arm64-v8a), which covers nearly every phone from the last several years

## Install

1. Download **[nook-v1.6.apk](https://github.com/amar3ndar/nook-android/releases/download/v1.6/nook-v1.6.apk)** (arm64, Android 8.0+), or see the [v1.6 release](https://github.com/amar3ndar/nook-android/releases/tag/v1.6). Nook was called "Zen for Android" up to v1.3; Nook installs as a separate app, so use the desktop import to bring your spaces over, then uninstall the old one.
2. Open it on your phone. If Android asks, allow your browser or file manager to install unknown apps.
3. Open **Nook**. uBlock Origin installs itself in the background on the first launch (you need to be online).

## Using it

### The bottom bar

| Button | What it does |
| --- | --- |
| Space button | Shows the current space's icon. Tap to open the drawer with your spaces, essentials, folders and tabs; long-press to jump to another space or create a new one |
| Engine chip (left of the search box) | Choose the search engine: DuckDuckGo, Google, Bing, Startpage or Brave |
| Search box | Type an address or a search. Tap it to see and edit the full URL |
| Mic | Search by voice (needs a voice input app, such as Google, installed) |
| Tab counter | Tab switcher for the current space's regular tabs |
| Secondary button | New tab by default. Long-press it (or ⋯ → Customize button…) to make it Reload, Share, Find in page, or any extension's button, such as uBlock Origin |
| ⋯ | Back, forward, reload, Share, Find in page, Desktop site, Extensions, and Customize button |

### Spaces

Open the drawer and tap **⋯** next to the space name for:

- **New space**, **Rename space**, **Delete space**
- **Change icon** (Zen icons or emoji) and **Change theme** (gradient presets)
- **Isolate cookies (container)**: gives the space its own cookies and logins
- **New folder**, **Reorder**, **Recently closed…**, **Extensions…**
- **Import from desktop Zen…**

When you have more than one space, switch between them with the strip of icons at the bottom of the drawer.

### Tabs, pins and folders

Long-press a tab in the drawer for its menu:

- **Pin** / **Unpin**
- **Add to Essentials** / **Remove from Essentials**
- **Move to folder…** and **Move to space…**
- **Reset to pinned page**, **Unload**, **Close**

Long-press a folder to rename it, change its icon, or delete it (its pins are kept). To reorder items, choose **Reorder** from the space menu and drag the ≡ handles. Items can be reordered within their own section.

### Isolated tabs

An isolated tab (❄) has its own cookies, logins and site data. Open one in any of these ways:

- **⋯ → New isolated tab**
- Long-press a link → **Open in isolated tab**
- Long-press a tab in the drawer → **Isolate this tab** (it reloads logged out). **Stop isolating** moves it back to its space's cookies

Links and popups opened from an isolated tab share its cookies. When you close the last tab sharing them, you have a few seconds to undo, then the data is deleted. To keep an isolated login around, pin the tab: closing a pin only unloads it.

Isolated tabs are not private tabs: their pages are saved in your history, they don't hide your IP address, and saved passwords, bookmarks and site permissions are shared with your other tabs.

### Importing from desktop Zen

Your desktop spaces, folders, pinned tabs and essentials can be copied to your phone once:

1. On your computer, open Zen and go to `about:profiles`. Click **Open Folder** next to the profile you use.
2. Copy the file **`zen-sessions.jsonlz4`** from that folder to your phone (USB, cloud drive, messaging app to yourself, etc.).
3. In Nook, open the drawer → **⋯** → **Import from desktop Zen…** and pick the file.

What comes over: spaces (with names, icons, colours and containers), folders, pinned tabs, essentials and tabs inside folders. Regular tabs, split views and non-web pages (like `about:` pages) are skipped. Imported tabs load when you first open them. Importing the same file again won't create duplicates.

## Known limitations

- No private browsing tabs yet.
- Download link, Download image and copying or sharing an image from an isolated tab or space don't send your login, so they can fail for files that need one. A site's own download buttons work.
- Passkeys depend on your passkey app accepting Nook. Google Password Manager only accepts browsers on Google's own list, so it doesn't work with Nook.
- No sync with desktop Zen. The import is a one-time copy.
- Only one level of folders (no folders inside folders).
- Voice search needs a system voice service (usually the Google app). Without one, the mic button opens the keyboard so you can use its mic.
- arm64 devices only.

## Building from source

You need JDK 25 and the Android SDK (Android Studio works fine).

```sh
git clone https://github.com/amar3ndar/nook-android.git
cd nook-android
./gradlew assembleDebug        # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
```

Design notes and implementation status are in [`docs/spec.md`](docs/spec.md).

## Credits

- [Zen Browser](https://github.com/zen-browser/desktop), whose spaces, folders and essentials this app is modelled on
- [GeckoView](https://firefox-source-docs.mozilla.org/mobile/android/geckoview/) and [Mozilla Android Components](https://github.com/mozilla-mobile/firefox-android)
- Space and folder icons from [Ionicons](https://ionic.io/ionicons) (MIT), the same set desktop Zen uses
- [uBlock Origin](https://github.com/gorhill/uBlock) by Raymond Hill
- [Reorderable](https://github.com/Calvin-LL/Reorderable) for drag-to-reorder lists

## License

[Mozilla Public License 2.0](LICENSE), the same license as Zen Browser and Firefox.
