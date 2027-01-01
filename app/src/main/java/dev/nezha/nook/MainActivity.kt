package dev.nezha.nook

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import dev.nezha.nook.sidebar.newTab
import androidx.appcompat.app.AppCompatActivity
import mozilla.components.feature.app.links.AppLinksFeature
import mozilla.components.feature.webnotifications.WebNotificationIntentProcessor
import kotlinx.coroutines.Dispatchers
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.tabs.WindowFeature
import mozilla.components.feature.prompts.login.LoginDelegate
import mozilla.components.feature.prompts.login.LoginSelectBar
import mozilla.components.service.sync.logins.DefaultLoginValidationDelegate
import dev.nezha.nook.logins.PasswordsDialog
import mozilla.components.feature.session.FullScreenFeature
import mozilla.components.feature.session.ScreenOrientationFeature
import mozilla.components.feature.media.fullscreen.MediaSessionFullscreenFeature
import mozilla.components.feature.sitepermissions.SitePermissionsFeature
import mozilla.components.feature.sitepermissions.SitePermissionsRules
import mozilla.components.feature.sitepermissions.SitePermissionsRules.Action
import mozilla.components.feature.sitepermissions.SitePermissionsRules.AutoplayAction
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.addCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import dev.nezha.nook.sidebar.SidebarDrawerContent
import dev.nezha.nook.toolbar.BottomBar
import dev.nezha.nook.toolbar.TabSwitcher
import dev.nezha.nook.toolbar.spaceTabIds
import mozilla.components.browser.thumbnails.BrowserThumbnails
import mozilla.components.lib.state.ext.observeAsComposableState
import dev.nezha.nook.addons.AddonPrompts
import dev.nezha.nook.contextmenu.PageContextMenu
import androidx.compose.runtime.remember
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import dev.nezha.nook.downloads.DownloadPrompt
import dev.nezha.nook.addons.ExtensionPopup
import dev.nezha.nook.sidebar.closeInactiveTabs
import dev.nezha.nook.ui.theme.NookTheme
import kotlinx.coroutines.launch
import mozilla.components.feature.session.SessionFeature
import mozilla.components.feature.webauthn.WebAuthnFeature
import mozilla.components.browser.state.selector.selectedTab

// AppCompatActivity (a FragmentActivity): PromptFeature shows dialogs as fragments, and
// NotificationsDelegate needs it to ask for the notification permission.
class MainActivity : AppCompatActivity() {
    private lateinit var promptFeature: PromptFeature
    private lateinit var webAuthnFeature: WebAuthnFeature
    private lateinit var fullScreenFeature: FullScreenFeature
    private lateinit var sitePermissionsFeature: SitePermissionsFeature

    /** A page (usually a video) is fullscreen: system bars and our bar are hidden. */
    private var fullScreen by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val engineView = components.engine.createView(this)
        val sessionFeature = SessionFeature(
            components.store,
            components.sessionUseCases.goBack,
            components.sessionUseCases.goForward,
            engineView,
        )
        lifecycle.addObserver(sessionFeature)
        // Captures the selected page after each load; ThumbnailsMiddleware saves it for the tab switcher.
        lifecycle.addObserver(BrowserThumbnails(this, engineView, components.store))
        // window.open / target=_blank popups (e.g. "Sign in with Google") become tabs; window.close() closes them.
        lifecycle.addObserver(WindowFeature(components.store, components.tabsUseCases))
        // tg:, mailto:, intent: links: asks "Open in <app>?", then hands the link over. Cancel loads the link's web fallback, if any.
        lifecycle.addObserver(
            AppLinksFeature(
                context = this,
                store = components.store,
                fragmentManager = supportFragmentManager,
                launchInApp = ::opensInApp,
                failedToLaunchAction = { fallback -> fallback?.let { components.sessionUseCases.loadUrl(it) } },
                loadUrlUseCase = components.sessionUseCases.loadUrl,
            ),
        )
        // Saved-login chooser shown above the bar when a login form has saved logins.
        val loginBar = LoginSelectBar(this).apply { visibility = android.view.View.GONE } // LoginPicker shows it when needed
        // Page dialogs: alert/confirm/prompt, <select>, date/color pickers, file uploads, HTTP auth, repost.
        promptFeature = PromptFeature(
            activity = this,
            store = components.store,
            fragmentManager = supportFragmentManager,
            tabsUseCases = components.tabsUseCases,
            fileUploadsDirCleaner = FileUploadsDirCleaner(components.appScope, Dispatchers.IO) { cacheDir },
            onNeedToRequestPermissions = { requestPermissions(it, REQUEST_PROMPT_PERMISSIONS) },
            loginValidationDelegate = DefaultLoginValidationDelegate(components.loginsStorage),
            isSaveLoginEnabled = { true },
            // Its default (true) drops every save prompt; it is only for Firefox's generated-password flow.
            hideUpdateFragmentAfterSavingGeneratedPassword = { _, _ -> false },
            isLoginAutofillEnabled = { true },
            loginExceptionStorage = components.loginExceptions,
            loginDelegate = object : LoginDelegate {
                override val loginPickerView get() = loginBar
                override val onManageLogins = { components.passwordsOpen = true }
            },
            isSuggestEmailMaskEnabled = { false },
            isEmailMaskFeatureEnabled = { false },
        )
        lifecycle.addObserver(promptFeature)
        // Passkeys and security keys: lets Gecko open the system's credential screens.
        webAuthnFeature = WebAuthnFeature(
            engine = components.engine,
            activity = this,
            exitFullScreen = { components.sessionUseCases.exitFullscreen(it) },
            currentTab = { components.store.state.selectedTabId },
        )
        lifecycle.addObserver(webAuthnFeature)
        fullScreenFeature = FullScreenFeature(
            store = components.store,
            sessionUseCases = components.sessionUseCases,
            viewportFitChanged = { window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = it } },
            fullScreenChanged = ::onFullScreenChanged,
        )
        lifecycle.addObserver(fullScreenFeature)
        // Landscape videos rotate to landscape in fullscreen; screen.orientation.lock() works for sites/games.
        lifecycle.addObserver(MediaSessionFullscreenFeature(this, components.store, null))
        lifecycle.addObserver(ScreenOrientationFeature(components.engine, this))
        // Camera, microphone, location, notifications, DRM, autoplay: asks per site, decisions remembered.
        sitePermissionsFeature = SitePermissionsFeature(
            context = this,
            storage = components.sitePermissionsStorage,
            sitePermissionsRules = SitePermissionsRules(
                camera = Action.ASK_TO_ALLOW,
                location = Action.ASK_TO_ALLOW,
                notification = Action.ASK_TO_ALLOW,
                microphone = Action.ASK_TO_ALLOW,
                autoplayAudible = AutoplayAction.BLOCKED, // Firefox default: no surprise sound
                autoplayInaudible = AutoplayAction.ALLOWED,
                persistentStorage = Action.ASK_TO_ALLOW,
                mediaKeySystemAccess = Action.ASK_TO_ALLOW,
                crossOriginStorageAccess = Action.ASK_TO_ALLOW,
                localDeviceAccess = Action.ASK_TO_ALLOW,
                localNetworkAccess = Action.ASK_TO_ALLOW,
            ),
            fragmentManager = supportFragmentManager,
            onNeedToRequestPermissions = { requestPermissions(it, REQUEST_SITE_PERMISSIONS) },
            onShouldShowRequestPermissionRationale = { shouldShowRequestPermissionRationale(it) },
            store = components.store,
            coroutineScope = lifecycleScope,
        )
        lifecycle.addObserver(sitePermissionsFeature)
        components.notificationsDelegate.bindToActivity(this)
        if (savedInstanceState == null) openLink(intent)

        onBackPressedDispatcher.addCallback(this) {
            if (promptFeature.onBackPressed() || fullScreenFeature.onBackPressed() || sessionFeature.onBackPressed()) return@addCallback
            // A popup with no history left: close it and go back to the page that opened it (Firefox behavior).
            val tab = components.store.state.selectedTab
            if (tab?.parentId != null) {
                components.tabsUseCases.removeTab(tab.id, selectParentIfExists = true)
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        }

        setContent {
            NookTheme {
                val sidebar by components.sidebar.state.collectAsState()
                val tabs by components.store.observeAsComposableState { it.tabs }
                val theme = sidebar.spaces.find { it.uuid == sidebar.activeSpaceId }?.theme
                // Smallest width, not current width: a phone turned to landscape (e.g. fullscreen video) must not switch
                // to the tablet layout, which would move and re-attach the engine view mid-fullscreen (black page).
                val wide = LocalConfiguration.current.smallestScreenWidthDp >= 600
                var panelOpen by rememberSaveable { mutableStateOf(true) }
                var switcher by rememberSaveable { mutableStateOf(false) }
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                BackHandler(enabled = !wide && drawer.isOpen) { scope.launch { drawer.close() } }

                val browser = @Composable { modifier: Modifier ->
                    // The bar's chips float over the page (no bar background). The page stops above the navigation bar:
                    // GeckoView reports that inset to pages (env(safe-area-inset-bottom)) whenever it's drawn underneath,
                    // and pages would add it on top of our bar's height (YouTube's bottom bar floated too high).
                    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
                        // Last finger-down point over the page: where the long-press menu opens. Observed, never consumed.
                        var touch by remember { mutableStateOf(IntOffset.Zero) }
                        Box(
                            Modifier.fillMaxSize().then(if (fullScreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()).pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val e = awaitPointerEvent(PointerEventPass.Initial)
                                        e.changes.firstOrNull { it.changedToDown() }?.let { touch = it.position.round() }
                                    }
                                }
                            },
                        ) {
                            AndroidView(factory = { engineView.asView() }, modifier = Modifier.fillMaxSize())
                            PageContextMenu(touch)
                        }
                        // Fullscreen: no bar, so nothing reserved for it at the bottom of the page.
                        if (fullScreen) LaunchedEffect(Unit) { engineView.setDynamicToolbarMaxHeight(0) }
                        else Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .navigationBarsPadding()
                                // Page fixed/bottom-sheet content sits above the floating bar instead of under it.
                                .onSizeChanged { engineView.setDynamicToolbarMaxHeight(it.height) },
                        ) {
                            Column {
                                dev.nezha.nook.sidebar.UndoCloseBar()
                                AndroidView(factory = { loginBar }, modifier = Modifier.fillMaxWidth())
                                BottomBar(
                                    tabCount = spaceTabIds(sidebar, tabs).size,
                                    // Home: phone opens the drawer, tablet shows/hides the side panel.
                                    onHome = { if (wide) panelOpen = !panelOpen else scope.launch { drawer.open() } },
                                    onTabs = { switcher = true },
                                )
                            }
                        }
                    }
                }

                AddonPrompts()
                if (components.passwordsOpen) PasswordsDialog { components.passwordsOpen = false }
                DownloadPrompt()
                ExtensionPopup()
                if (switcher) TabSwitcher { switcher = false }
                if (wide) {
                    // ponytail: persistent panel, not desktop's collapsed icon rail; cross-section drag-and-drop not done.
                    Row(Modifier.fillMaxSize()) {
                        if (panelOpen && !fullScreen) Box(Modifier.width(320.dp).fillMaxHeight()) { SidebarDrawerContent(onTabSelected = {}) }
                        browser(Modifier.weight(1f))
                    }
                } else {
                    ModalNavigationDrawer(
                        drawerState = drawer,
                        // No edge-swipe open (clashes with system back); swipe only closes an open drawer.
                        gesturesEnabled = drawer.isOpen,
                        drawerContent = {
                            // Insets handled inside so the space gradient reaches under the system bars.
                            // Fixed width (85% of the narrow side): a width that changes on rotation leaves the drawer's
                            // closed position stale and it shows up open (seen entering landscape fullscreen video).
                            ModalDrawerSheet(Modifier.width((LocalConfiguration.current.smallestScreenWidthDp * 0.85f).dp), windowInsets = WindowInsets(0)) {
                                SidebarDrawerContent(onTabSelected = { scope.launch { drawer.close() } })
                            }
                        },
                    ) { browser(Modifier) }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openLink(intent)
    }

    /** Opens a link sent by another app in a new tab of the active space. */
    private fun openLink(intent: Intent) {
        // A tapped website notification: Gecko focuses its tab / fires the page's click handler.
        if (WebNotificationIntentProcessor(components.engine).process(intent)) return
        val url = intent.dataString?.takeIf { intent.action == Intent.ACTION_VIEW } ?: return
        lifecycleScope.launch {
            (application as NookApplication).restored.join()
            components.newTab(url)
        }
    }

    @Deprecated("PromptFeature's file picker and WebAuthnFeature still use startActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (promptFeature.onActivityResult(requestCode, data, resultCode)) return
        if (!webAuthnFeature.onActivityResult(requestCode, data, resultCode)) super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_PROMPT_PERMISSIONS -> promptFeature.onPermissionsResult(permissions, grantResults)
            REQUEST_SITE_PERMISSIONS -> sitePermissionsFeature.onPermissionsResult(permissions, grantResults)
        }
    }

    private fun onFullScreenChanged(enabled: Boolean) {
        fullScreen = enabled
        WindowInsetsControllerCompat(window, window.decorView).apply {
            if (enabled) {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onStart() {
        super.onStart()
        components.closeInactiveTabs()
    }

    override fun onDestroy() {
        components.notificationsDelegate.unBindActivity(this)
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        components.sidebar.flush()
    }

    private companion object {
        const val REQUEST_PROMPT_PERMISSIONS = 1
        const val REQUEST_SITE_PERMISSIONS = 2
    }
}
