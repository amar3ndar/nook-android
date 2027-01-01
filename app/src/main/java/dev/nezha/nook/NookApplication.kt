package dev.nezha.nook

import android.app.Application
import dev.nezha.nook.addons.initAddons
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.TabListAction
import mozilla.components.browser.state.state.createTab
import dev.nezha.nook.sidebar.closeInactiveTabs
import dev.nezha.nook.sidebar.fixContainers
import dev.nezha.nook.sidebar.newTab
import dev.nezha.nook.sidebar.reconcile
import dev.nezha.nook.sidebar.startWipingIsolatedData
import mozilla.components.support.ktx.android.content.isMainProcess
import mozilla.components.feature.webcompat.WebCompatFeature
import mozilla.components.feature.webnotifications.WebNotificationFeature

class NookApplication : Application() {
    lateinit var components: Components
        private set
    /** Session restore; links from other apps wait for it so restore can't override their tab. */
    lateinit var restored: Job
        private set

    override fun onCreate() {
        super.onCreate()
        // Gecko content processes run this Application class too; only the main process owns state.
        if (!isMainProcess()) return
        // Mozilla's Rust components (logins crypto/NSS, places) must be initialized before any of them is used.
        mozilla.components.support.AppServicesInitializer.init(
            mozilla.components.support.AppServicesInitializer.Config(Components.LogCrashReporting),
        )
        components = Components(this)
        components.icons.install(components.engine, components.store)
        components.initAddons(this)
        // Mozilla's site-specific fixes for pages that break on Firefox (UA overrides, CSS/JS shims).
        WebCompatFeature.install(components.engine)
        // Website notifications (after the site is allowed to notify); tapping one opens MainActivity.
        WebNotificationFeature(
            context = this,
            engine = components.engine,
            browserIcons = components.icons,
            smallIcon = R.drawable.ic_launcher_foreground,
            sitePermissionsStorage = components.sitePermissionsStorage,
            activityClass = MainActivity::class.java,
            notificationsDelegate = components.notificationsDelegate,
        )

        restored = components.appScope.launch {
            components.tabsUseCases.restore(components.sessionStorage)
            reconcileSidebar()
            components.fixContainers()
            components.closeInactiveTabs()
            components.startWipingIsolatedData()
            if (components.store.state.tabs.isEmpty()) components.newTab()
            // Start saving only after restore, so an empty startup state never overwrites the saved session.
            components.sessionStorage.autoSave(components.store)
                .periodicallyInForeground()
                .whenGoingToBackground()
                .whenSessionsChange()
        }
    }

    /** Repairs drift between restored tabs and sidebar.json (see Sidebar.reconcile). */
    private fun reconcileSidebar() {
        val (sidebar, toCreate) = components.sidebar.state.value
            .reconcile(components.store.state.tabs.map { it.id }, components.store.state.tabs.associate { it.id to it.contextId })
        components.sidebar.update { sidebar }
        toCreate.forEach {
            components.store.dispatch(
                TabListAction.AddTabAction(createTab(url = it.url, id = it.id, contextId = it.contextId), select = false),
            )
        }
    }
}

val android.content.Context.components: Components
    get() = (applicationContext as NookApplication).components
