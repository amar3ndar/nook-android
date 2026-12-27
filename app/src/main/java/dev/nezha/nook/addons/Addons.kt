package dev.nezha.nook.addons

import android.content.Context
import android.util.Log
import dev.nezha.nook.Components
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.concept.engine.webextension.InstallationMethod
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.webextensions.WebExtensionSupport

const val UBLOCK_ID = "uBlock0@raymondhill.net"
private const val UBLOCK_URL = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
private const val PREF_UBLOCK_DONE = "ublock_auto_installed"

/**
 * Registers extensions with the store (toolbar actions, popups, tabs they open) and installs
 * uBlock Origin once. Removing uBlock later is respected: the install is never retried after it succeeded.
 */
fun Components.initAddons(context: Context) {
    engine.enableExtensionProcessSpawning()
    WebExtensionSupport.initialize(engine, store)

    // uBlock is installed by us, so its permission prompt is approved here instead of in the UI.
    appScope.launch {
        store.flow(null).map { it.webExtensionPromptRequest }.distinctUntilChanged().collect { req ->
            if (req is WebExtensionPromptRequest.AfterInstallation.Permissions.Required && req.extension.id == UBLOCK_ID) {
                req.onConfirm(PermissionPromptResponse(isPermissionsGranted = true, isPrivateModeGranted = false, isTechnicalAndInteractionDataGranted = false))
                store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction)
            }
        }
    }

    val prefs = context.getSharedPreferences("addons", Context.MODE_PRIVATE)
    if (prefs.getBoolean(PREF_UBLOCK_DONE, false)) return
    engine.listInstalledWebExtensions(
        onSuccess = { list ->
            if (list.any { it.id == UBLOCK_ID }) prefs.edit().putBoolean(PREF_UBLOCK_DONE, true).apply()
            else engine.installWebExtension(
                UBLOCK_URL, InstallationMethod.MANAGER,
                onSuccess = { prefs.edit().putBoolean(PREF_UBLOCK_DONE, true).apply() },
                // Retried on next launch (e.g. offline at first start).
                onError = { Log.w("NookAddons", "uBlock install failed", it) },
            )
        },
        onError = { Log.w("NookAddons", "listing extensions failed", it) },
    )
}

/** Permission/consent prompt answers for everything except uBlock's auto-install. */
fun isUserPrompt(req: WebExtensionPromptRequest?): Boolean = when (req) {
    null -> false
    is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> req.extension.id != UBLOCK_ID
    else -> true
}

/**
 * Gecko's own link-install path drops AMO "Add to Firefox" taps silently in our embedding,
 * so hand user-tapped .xpi links on AMO to the same installer uBlock uses (its prompts then show via AddonPrompts).
 * Everything else goes to [next].
 */
class AmoInstallInterceptor(
    private val engine: Lazy<mozilla.components.concept.engine.Engine>,
    private val next: mozilla.components.concept.engine.request.RequestInterceptor,
) : mozilla.components.concept.engine.request.RequestInterceptor {
    override fun onLoadRequest(
        engineSession: mozilla.components.concept.engine.EngineSession, uri: String, lastUri: String?,
        hasUserGesture: Boolean, isSameDomain: Boolean, isRedirect: Boolean, isDirectNavigation: Boolean, isSubframeRequest: Boolean,
    ): mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse? {
        val u = android.net.Uri.parse(uri)
        if (u.scheme != "https" || u.host != "addons.mozilla.org" || u.path?.endsWith(".xpi") != true) {
            return next.onLoadRequest(engineSession, uri, lastUri, hasUserGesture, isSameDomain, isRedirect, isDirectNavigation, isSubframeRequest)
        }
        engine.value.installWebExtension(
            uri, InstallationMethod.MANAGER,
            onError = { Log.w("NookAddons", "AMO install failed", it) },
        )
        return mozilla.components.concept.engine.request.RequestInterceptor.InterceptionResponse.Deny
    }
}
