package dev.nezha.nook

import android.content.Context
import dev.nezha.nook.downloads.downloadsMiddleware
import dev.nezha.nook.sidebar.SidebarStore
import dev.nezha.nook.sidebar.isIsolatedContext
import dev.nezha.nook.toolbar.SearchEngine
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import mozilla.components.browser.thumbnails.ThumbnailsMiddleware
import mozilla.components.browser.thumbnails.storage.ThumbnailStorage
import kotlinx.coroutines.Job
import org.mozilla.geckoview.GeckoRuntime
import kotlinx.coroutines.MainScope
import mozilla.components.concept.base.crash.Breadcrumb
import mozilla.components.concept.base.crash.CrashReporting
import mozilla.components.browser.engine.gecko.GeckoEngine
import mozilla.components.browser.engine.gecko.fetch.GeckoViewFetchClient
import mozilla.components.browser.icons.BrowserIcons
import mozilla.components.browser.session.storage.SessionStorage
import mozilla.components.browser.state.engine.EngineMiddleware
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.browser.storage.sync.PlacesHistoryStorage
import dev.nezha.nook.addons.AmoInstallInterceptor
import mozilla.components.concept.engine.DefaultSettings
import mozilla.components.concept.engine.Engine
import mozilla.components.feature.app.links.AppLinksInterceptor
import mozilla.components.feature.recentlyclosed.RecentlyClosedMiddleware
import mozilla.components.feature.recentlyclosed.RecentlyClosedTabsStorage
import mozilla.components.feature.session.HistoryDelegate
import mozilla.components.feature.session.middleware.LastAccessMiddleware
import mozilla.components.feature.session.middleware.undo.UndoMiddleware
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.RecentlyClosedAction
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.lib.state.Middleware
import mozilla.components.feature.session.SessionUseCases
import mozilla.components.feature.tabs.TabsUseCases

/** Links the engine can't load (tg:, mailto:, intent:, market:) go to other apps; websites always stay in Nook. */
fun opensInApp(url: String) = !url.startsWith("http:", ignoreCase = true) && !url.startsWith("https:", ignoreCase = true)

/** App-wide singletons (AC sample-browser style, no DI framework). */
class Components(private val context: Context) {
    /** Lives as long as the process. */
    val appScope = MainScope()

    val history by lazy { PlacesHistoryStorage(context) }
    val bookmarks by lazy { mozilla.components.browser.storage.sync.PlacesBookmarksStorage(context) }

    /**
     * Saved logins, in Mozilla's encrypted logins database. Its key lives in SecureAbove22Preferences,
     * encrypted with an Android Keystore key (not forceInsecure like Fenix's workaround).
     */
    val loginsStorage = lazy {
        mozilla.components.service.sync.logins.SyncableLoginsStorage(
            context,
            lazy { mozilla.components.lib.dataprotect.SecureAbove22Preferences(context, "logins_key", forceInsecure = false) },
        )
    }

    /** Sites where the user picked "Never save". */
    val loginExceptions by lazy { mozilla.components.feature.logins.exceptions.LoginExceptionStorage(context) }

    /** Saved-passwords dialog; opened from ⋯ and the login picker's "Manage passwords". */
    var passwordsOpen by mutableStateOf(false)

    val engine: Engine by lazy {
        val runtime = GeckoRuntime.getDefault(context)
        // Gecko asks this to fill saved logins and to save new ones (after the PromptFeature "Save?" prompt).
        runtime.autocompleteStorageDelegate = mozilla.components.browser.engine.gecko.autofill.GeckoAutocompleteStorageDelegate(
            dev.nezha.nook.logins.NoCardsOrAddresses,
            mozilla.components.service.sync.logins.GeckoLoginStorageDelegate(loginsStorage, isLoginAutofillEnabled = { true }),
            appScope,
        )
        GeckoEngine(
            context,
            DefaultSettings(
                historyTrackingDelegate = HistoryDelegate(lazy { history }),
                requestInterceptor = AmoInstallInterceptor(lazy { engine }, next = AppLinksInterceptor(context, launchInApp = ::opensInApp)),
                loginAutofillEnabled = true, // fill a site's single saved login without asking, like Firefox
            ),
            runtime,
        )
    }

    val sidebar by lazy { SidebarStore(context.filesDir, appScope) }

    /** Ids of pins being unloaded (remove + re-add); their removal is not a real close. */
    val unloadingTabIds = mutableSetOf<String>()

    /** Must run before RecentlyClosedMiddleware, which stores whatever AddClosedTabsAction carries. */
    private val skipUnloadedTabs: Middleware<BrowserState, BrowserAction> = { _, next, action ->
        // Isolated tabs are left out too: their data is wiped after closing, so they would come back logged out.
        val skip = { tab: mozilla.components.browser.state.state.recover.TabState -> tab.id in unloadingTabIds || isIsolatedContext(tab.contextId) }
        if (action is RecentlyClosedAction.AddClosedTabsAction && action.tabs.any { skip(it.state) }) {
            val ids = action.tabs.map { it.state.id }.toSet()
            val kept = action.tabs.filterNot { skip(it.state) }
            unloadingTabIds -= ids
            if (kept.isNotEmpty()) next(action.copy(tabs = kept))
        } else {
            next(action)
        }
    }

    /**
     * Popups (WindowFeature) load in their opener's container but are added without its contextId, so after a restart
     * they would reload with the wrong cookies. Copy it from the opener.
     */
    private val popupContainer: Middleware<BrowserState, BrowserAction> = { store, next, action ->
        val parent = (action as? TabListAction.AddTabAction)?.tab?.takeIf { it.contextId == null }?.parentId
            ?.let { id -> store.state.tabs.find { it.id == id } }
        if (parent?.contextId == null) next(action)
        else next((action as TabListAction.AddTabAction).let { it.copy(tab = it.tab.copy(contextId = parent.contextId)) })
    }

    val recentlyClosed by lazy { RecentlyClosedTabsStorage(context, engine, LogCrashReporting) }

    val thumbnails by lazy { ThumbnailStorage(context) }

    private val prefs = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private var engineState by mutableStateOf(
        SearchEngine.entries.find { it.name == prefs.getString("search_engine", null) } ?: SearchEngine.DUCKDUCKGO,
    )

    /** Engine used for non-URL input in the search pill; picked from its engine chip. Persisted. */
    var searchEngine: SearchEngine
        get() = engineState
        set(v) { engineState = v; prefs.edit().putString("search_engine", v.name).apply() }

    /** Bumped by UI "new tab" actions; the search pill focuses itself on each change. */
    var searchFocusRequests by mutableStateOf(0)

    private var secondaryState by mutableStateOf(prefs.getString("secondary_button", null) ?: SECONDARY_NEW_TAB)

    /**
     * What the bar's 4th button does: "new_tab", "reload", "share", "find", or "ext:<extension id>"
     * for that extension's toolbar button. Persisted.
     */
    var secondaryButton: String
        get() = secondaryState
        set(v) { secondaryState = v; prefs.edit().putString("secondary_button", v).apply() }

    val store by lazy {
        BrowserStore(
            middleware = listOf(popupContainer) + EngineMiddleware.create(engine, appScope) + listOf(
                LastAccessMiddleware(), // feeds tab.lastAccess, used by inactive-tab auto-close
                UndoMiddleware(), // removed tabs reach Recently closed when its undo window ends
                skipUnloadedTabs,
                RecentlyClosedMiddleware(lazy { recentlyClosed }, 20, appScope),
                sidebar.middleware(),
                ThumbnailsMiddleware(thumbnails), // tab-switcher previews, saved to disk per tab id
                downloadsMiddleware(),
            ),
        )
    }

    /** Fills tab.content.icon (favicons) for the drawer. Installed at startup in NookApplication. */
    val fetchClient by lazy { GeckoViewFetchClient(context) }
    val icons by lazy { BrowserIcons(context, fetchClient) }

    /** Wipes cookies/storage of a container (space deleted or isolation turned off, isolated tab gone). */
    fun clearContainerData(contextId: String) =
        GeckoRuntime.getDefault(context).storageController.clearDataForSessionContext(contextId)

    /** Posts notifications; asks for POST_NOTIFICATIONS through the bound activity when missing. */
    val notificationsDelegate by lazy {
        mozilla.components.support.base.android.NotificationsDelegate(androidx.core.app.NotificationManagerCompat.from(context))
    }

    /** Remembered per-site permission decisions (camera, location, ...), kept in sync with Gecko. */
    val sitePermissionsStorage by lazy {
        mozilla.components.browser.engine.gecko.permission.GeckoSitePermissionsStorage(
            GeckoRuntime.getDefault(context),
            mozilla.components.feature.sitepermissions.OnDiskSitePermissionsStorage(context, appScope),
        )
    }

    val sessionStorage by lazy { SessionStorage(context, engine, applicationScope = appScope) }

    val sessionUseCases by lazy { SessionUseCases(store) }
    val tabsUseCases by lazy { TabsUseCases(store) }

    /** No crash service: log caught exceptions instead. */
    object LogCrashReporting : CrashReporting {
        override fun submitCaughtException(throwable: Throwable): Job {
            android.util.Log.e("Nook", "caught exception", throwable)
            return Job().apply { complete() }
        }
        override fun recordCrashBreadcrumb(breadcrumb: Breadcrumb) = Unit
    }

    companion object {
        /** New tabs start blank; the UI focuses the search pill instead of loading a home page. */
        const val SECONDARY_NEW_TAB = "new_tab"
        const val HOME_URL = "about:blank"
    }
}
