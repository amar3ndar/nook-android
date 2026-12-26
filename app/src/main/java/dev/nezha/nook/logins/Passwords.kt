package dev.nezha.nook.logins

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.nezha.nook.components
import kotlinx.coroutines.launch
import mozilla.components.concept.storage.Login
import mozilla.components.concept.storage.CreditCardsAddressesStorageDelegate
import mozilla.components.concept.storage.Address
import mozilla.components.concept.storage.CreditCard
import mozilla.components.concept.storage.CreditCardEntry

/** Card and address autofill aren't offered; Gecko just gets nothing to fill. */
object NoCardsOrAddresses : CreditCardsAddressesStorageDelegate {
    override suspend fun onAddressesFetch(): List<Address> = emptyList()
    override suspend fun onAddressSave(address: Address) = Unit
    override suspend fun onCreditCardsFetch(): List<CreditCard> = emptyList()
    override suspend fun onCreditCardSave(creditCard: CreditCardEntry) = Unit
}

/** Saved logins: list, copy, reveal (after the screen lock), delete. Opened from ⋯ or the login picker's "Manage". */
@Composable
fun PasswordsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val storage = ctx.components.loginsStorage
    val scope = rememberCoroutineScope()
    var logins by remember { mutableStateOf<List<Login>?>(null) }
    var selected by remember { mutableStateOf<Login?>(null) }
    var revealed by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Login?>(null) }
    // Runs after the user passes the screen lock.
    var afterAuth by remember { mutableStateOf<(() -> Unit)?>(null) }
    val auth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) afterAuth?.invoke()
        afterAuth = null
    }
    val requireUnlock = { action: () -> Unit ->
        val keyguard = ctx.getSystemService(KeyguardManager::class.java)
        if (!keyguard.isDeviceSecure) {
            Toast.makeText(ctx, "Set a screen lock to view saved passwords", Toast.LENGTH_LONG).show()
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent("Saved passwords", "Unlock to see this password")
            afterAuth = action
            auth.launch(intent)
        }
    }
    LaunchedEffect(Unit) {
        logins = runCatching { storage.value.list() }.getOrDefault(emptyList())
            .sortedWith(compareBy({ hostOf(it.origin) }, { it.username }))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Saved passwords") },
        text = {
            when (val list = logins) {
                null -> Text("Loading…")
                emptyList<Login>() -> Text("No saved passwords yet. Nook offers to save them when you sign in to a site.")
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(list, key = { it.guid }) { login ->
                        Column(Modifier.fillMaxWidth().clickable { selected = login; revealed = null }.padding(vertical = 10.dp)) {
                            Text(hostOf(login.origin), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                login.username.ifEmpty { "(no username)" },
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )

    selected?.let { login ->
        AlertDialog(
            onDismissRequest = { selected = null; revealed = null },
            title = { Text(hostOf(login.origin)) },
            text = {
                Column {
                    Text(login.username.ifEmpty { "(no username)" }, style = MaterialTheme.typography.bodyLarge)
                    Text(revealed ?: "••••••••", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
                    val action = @Composable { label: String, onClick: () -> Unit ->
                        Text(label, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                    action("Copy username") { copy(ctx, login.username, sensitive = false); selected = null }
                    action("Copy password") { requireUnlock { copy(ctx, login.password, sensitive = true); selected = null } }
                    if (revealed == null) action("Show password") { requireUnlock { revealed = login.password } }
                    action("Delete") { confirmDelete = login; selected = null }
                }
            },
            confirmButton = { TextButton({ selected = null; revealed = null }) { Text("Done") } },
        )
    }

    confirmDelete?.let { login ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this password?") },
            text = { Text("${login.username.ifEmpty { "(no username)" }} on ${hostOf(login.origin)}") },
            confirmButton = {
                TextButton({
                    confirmDelete = null
                    scope.launch {
                        runCatching { storage.value.delete(login.guid) }
                        logins = logins?.filter { it.guid != login.guid }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton({ confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

private fun hostOf(origin: String) = android.net.Uri.parse(origin).host?.removePrefix("www.") ?: origin

private fun copy(ctx: Context, text: String, sensitive: Boolean) {
    val clip = ClipData.newPlainText(if (sensitive) "Password" else "Username", text)
    // Keeps the password out of the clipboard preview on Android 13+.
    if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}
