package dev.nezha.nook

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import dev.nezha.nook.sidebar.newTab
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import mozilla.components.feature.prompts.PromptFeature
import mozilla.components.feature.prompts.file.FileUploadsDirCleaner
import mozilla.components.feature.tabs.WindowFeature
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
import mozilla.components.browser.state.selector.selectedTab

// FragmentActivity, not ComponentActivity: PromptFeature shows its dialogs as fragments.
class MainActivity : FragmentActivity() {
    private lateinit var promptFeature: PromptFeature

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
        // Page dialogs: alert/confirm/prompt, <select>, date/color pickers, file uploads, HTTP auth, repost.
        promptFeature = PromptFeature(
            activity = this,
            store = components.store,
            fragmentManager = supportFragmentManager,
            tabsUseCases = components.tabsUseCases,
            fileUploadsDirCleaner = FileUploadsDirCleaner(components.appScope, Dispatchers.IO) { cacheDir },
            onNeedToRequestPermissions = { requestPermissions(it, REQUEST_PROMPT_PERMISSIONS) },
            isSuggestEmailMaskEnabled = { false },
            isEmailMaskFeatureEnabled = { false },
        )
        lifecycle.addObserver(promptFeature)
        if (savedInstanceState == null) openLink(intent)

        onBackPressedDispatcher.addCallback(this) {
            if (promptFeature.onBackPressed() || sessionFeature.onBackPressed()) return@addCallback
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
                val wide = LocalConfiguration.current.screenWidthDp >= 600
                var panelOpen by rememberSaveable { mutableStateOf(true) }
                var switcher by rememberSaveable { mutableStateOf(false) }
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                BackHandler(enabled = !wide && drawer.isOpen) { scope.launch { drawer.close() } }

                val browser = @Composable { modifier: Modifier ->
                    // Page fills the screen; the bar's chips float over it (no bar background).
                    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
                        // Last finger-down point over the page: where the long-press menu opens. Observed, never consumed.
                        var touch by remember { mutableStateOf(IntOffset.Zero) }
                        Box(
                            Modifier.fillMaxSize().statusBarsPadding().pointerInput(Unit) {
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
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                // Page fixed/bottom-sheet content sits above the floating bar instead of under it.
                                .onSizeChanged { engineView.setDynamicToolbarMaxHeight(it.height) }
                                .navigationBarsPadding(),
                        ) {
                            BottomBar(
                                tabCount = spaceTabIds(sidebar, tabs).size,
                                // Home: phone opens the drawer, tablet shows/hides the side panel.
                                onHome = { if (wide) panelOpen = !panelOpen else scope.launch { drawer.open() } },
                                onTabs = { switcher = true },
                            )
                        }
                    }
                }

                AddonPrompts()
                DownloadPrompt()
                ExtensionPopup()
                if (switcher) TabSwitcher { switcher = false }
                if (wide) {
                    // ponytail: persistent panel, not desktop's collapsed icon rail; cross-section drag-and-drop not done.
                    Row(Modifier.fillMaxSize()) {
                        if (panelOpen) Box(Modifier.width(320.dp).fillMaxHeight()) { SidebarDrawerContent(onTabSelected = {}) }
                        browser(Modifier.weight(1f))
                    }
                } else {
                    ModalNavigationDrawer(
                        drawerState = drawer,
                        // No edge-swipe open (clashes with system back); swipe only closes an open drawer.
                        gesturesEnabled = drawer.isOpen,
                        drawerContent = {
                            // Insets handled inside so the space gradient reaches under the system bars.
                            ModalDrawerSheet(Modifier.fillMaxWidth(0.85f), windowInsets = WindowInsets(0)) {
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
        val url = intent.dataString?.takeIf { intent.action == Intent.ACTION_VIEW } ?: return
        lifecycleScope.launch {
            (application as NookApplication).restored.join()
            components.newTab(url)
        }
    }

    @Deprecated("PromptFeature's file picker still uses startActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!promptFeature.onActivityResult(requestCode, data, resultCode)) super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PROMPT_PERMISSIONS) promptFeature.onPermissionsResult(permissions, grantResults)
    }

    override fun onStart() {
        super.onStart()
        components.closeInactiveTabs()
    }

    override fun onStop() {
        super.onStop()
        components.sidebar.flush()
    }

    private companion object {
        const val REQUEST_PROMPT_PERMISSIONS = 1
    }
}
