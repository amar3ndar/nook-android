package dev.nezha.nook.addons

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.nezha.nook.components
import dev.nezha.nook.sidebar.newTab
import mozilla.components.browser.state.action.WebExtensionAction
import mozilla.components.browser.state.state.extension.WebExtensionPromptRequest
import mozilla.components.concept.engine.webextension.EnableSource
import mozilla.components.concept.engine.webextension.PermissionPromptResponse
import mozilla.components.lib.state.ext.observeAsComposableState
import mozilla.components.support.webextensions.WebExtensionSupport

private const val AMO_URL = "https://addons.mozilla.org/android/"

/** Install / permission prompts raised by GeckoView (AMO install links, extension permission requests). */
@Composable
fun AddonPrompts() {
    val c = LocalContext.current.components
    val ctx = LocalContext.current
    val req by c.store.observeAsComposableState { it.webExtensionPromptRequest }
    val r = req.takeIf(::isUserPrompt) ?: return
    val consume = { c.store.dispatch(WebExtensionAction.ConsumePromptRequestWebExtensionAction) }
    val grant = { ok: Boolean -> PermissionPromptResponse(isPermissionsGranted = ok, isPrivateModeGranted = false, isTechnicalAndInteractionDataGranted = false) }

    when (r) {
        is WebExtensionPromptRequest.InstallationRequested -> Prompt("Add ${r.name}?", "From ${r.url}", "Add", {
            consume()
            c.engine.installWebExtension(r.url, r.installationMethod, onSuccess = {}, onError = {
                Toast.makeText(ctx, "Couldn't add ${r.name}", Toast.LENGTH_LONG).show()
            })
        }, consume)
        is WebExtensionPromptRequest.AfterInstallation.Permissions.Required -> Prompt(
            "Add ${r.extension.getMetadata()?.name ?: r.extension.id}?", permissionText(r.permissions + r.origins + r.dataCollectionPermissions), "Add",
            { r.onConfirm(grant(true)); consume() }, { r.onConfirm(grant(false)); consume() },
        )
        is WebExtensionPromptRequest.AfterInstallation.Permissions.Optional -> Prompt(
            "${r.extension.getMetadata()?.name ?: r.extension.id} wants more access", permissionText(r.permissions + r.origins + r.dataCollectionPermissions), "Allow",
            { r.onConfirm(true); consume() }, { r.onConfirm(false); consume() },
        )
        is WebExtensionPromptRequest.AfterInstallation.PostInstallation -> {
            Toast.makeText(ctx, "${r.extension.getMetadata()?.name ?: "Extension"} added", Toast.LENGTH_SHORT).show()
            consume()
        }
        is WebExtensionPromptRequest.BeforeInstallation.InstallationFailed -> {
            Toast.makeText(ctx, "Couldn't add extension: ${r.exception.message.orEmpty()}", Toast.LENGTH_LONG).show()
            consume()
        }
        else -> consume()
    }
}

private fun permissionText(items: List<String>) =
    if (items.isEmpty()) "It doesn't request extra permissions." else "It can:\n" + items.joinToString("\n") { "• $it" }

@Composable
internal fun Prompt(title: String, body: String, confirm: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Browser-action popup (e.g. uBlock's panel), rendered in its own engine view over the page. */
@Composable
fun ExtensionPopup() {
    val ctx = LocalContext.current
    val c = ctx.components
    val ext by c.store.observeAsComposableState { s -> s.extensions.values.firstOrNull { it.popupSession != null } }
    val e = ext ?: return
    val session = e.popupSession ?: return
    val close = { c.store.dispatch(WebExtensionAction.UpdatePopupSessionAction(e.id, popupSession = null)) }
    Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().height(520.dp)) {
            val view = remember(session) { c.engine.createView(ctx) }
            DisposableEffect(session) {
                view.render(session)
                onDispose { view.release() }
            }
            AndroidView(factory = { view.asView() }, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Installed extensions: enable/disable, settings page, remove; plus a link to addons.mozilla.org. */
@Composable
fun ExtensionsDialog(onDismiss: () -> Unit, onTabOpened: () -> Unit) {
    val c = LocalContext.current.components
    val all by c.store.observeAsComposableState { it.extensions }
    val exts = all.values.filter { WebExtensionSupport.installedExtensions[it.id]?.isBuiltIn() != true }.sortedBy { it.name ?: it.id }
    val open = { url: String -> c.newTab(url); onDismiss(); onTabOpened() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Extensions", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Done") }
                }
                LazyColumn(Modifier.weight(1f)) {
                    if (exts.isEmpty()) item { Text("No extensions installed.", Modifier.padding(vertical = 16.dp)) }
                    items(exts, key = { it.id }) { st ->
                        val ext = WebExtensionSupport.installedExtensions[st.id]
                        Column(Modifier.padding(vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(st.name ?: st.id, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Switch(st.enabled, enabled = ext != null, onCheckedChange = { on ->
                                    if (ext == null) return@Switch
                                    if (on) c.engine.enableWebExtension(ext, EnableSource.USER, onSuccess = {}, onError = {})
                                    else c.engine.disableWebExtension(ext, EnableSource.USER, onSuccess = {}, onError = {})
                                })
                            }
                            ext?.getMetadata()?.description?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ext?.getMetadata()?.optionsPageUrl?.let { url -> TextButton(onClick = { open(url) }) { Text("Settings") } }
                                if (st.browserAction != null) {
                                    val pinned = c.secondaryButton == "ext:${st.id}"
                                    TextButton(onClick = {
                                        c.secondaryButton = if (pinned) dev.nezha.nook.Components.SECONDARY_NEW_TAB else "ext:${st.id}"
                                    }) { Text(if (pinned) "Unpin from bar" else "Pin to bar") }
                                }
                                if (ext != null) TextButton(onClick = { c.engine.uninstallWebExtension(ext, onSuccess = {}, onError = { _, _ -> }) }) { Text("Remove") }
                            }
                        }
                        HorizontalDivider()
                    }
                }
                TextButton(onClick = { open(AMO_URL) }, modifier = Modifier.fillMaxWidth()) { Text("Get add-ons") }
            }
        }
    }
}
