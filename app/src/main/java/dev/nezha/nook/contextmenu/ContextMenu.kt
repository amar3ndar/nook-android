package dev.nezha.nook.contextmenu

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.webkit.URLUtil
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.nezha.nook.Components
import dev.nezha.nook.components
import dev.nezha.nook.downloads.download
import dev.nezha.nook.sidebar.newIsolatedTab
import dev.nezha.nook.sidebar.newTab
import dev.nezha.nook.ui.NookMenu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.concept.engine.HitResult
import mozilla.components.concept.fetch.Request
import mozilla.components.lib.state.ext.observeAsComposableState
import mozilla.components.browser.state.selector.selectedTab
import java.io.File

/**
 * Long-press menu for links, images, media, emails, phone numbers. Gecko reports what was pressed as the
 * selected tab's hitResult; [touch] is where the finger went down (in the page's coordinates), so the menu
 * opens there.
 */
@Composable
fun PageContextMenu(touch: IntOffset) {
    val ctx = LocalContext.current
    val c = ctx.components
    val tab by c.store.observeAsComposableState { it.selectedTab }
    val t = tab ?: return
    val hit = t.content.hitResult ?: return
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(hit) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    val dismiss = { c.store.dispatch(ContentAction.ConsumeHitResultAction(t.id)) }
    val page = t.content.url
    val private = t.content.private
    // Our own fetches can only use the shared cookies, so a tab with separate ones sends none instead.
    val cookies = t.contextId == null

    Box(Modifier.offset { touch }.size(1.dp)) {
        NookMenu(true, dismiss) {
            val item = @Composable { text: String, action: () -> Unit ->
                DropdownMenuItem({ Text(text) }, { dismiss(); action() })
            }
            val header = @Composable { text: String ->
                Text(
                    text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            val linkItems = @Composable { url: String ->
                item("Open in new tab") { c.newTab(url, from = t) }
                item("Open in isolated tab") { c.newIsolatedTab(url) }
                item("Open in background") { c.newTab(url, select = false, from = t); toast(ctx, "Opened in background") }
                item("Copy link") { copyText(ctx, url) }
                item("Share link") { shareText(ctx, url) }
                item("Download link") { c.download(ctx, url, page, private, cookies) }
            }
            val imageItems = @Composable { src: String ->
                item("Open image in new tab") { c.newTab(src, from = t) }
                item("Download image") { c.download(ctx, src, page, private, cookies) }
                item("Copy image") { c.withImageFile(ctx, src, page, private, cookies) { copyUri(ctx, it) } }
                item("Share image") { c.withImageFile(ctx, src, page, private, cookies) { shareImage(ctx, it) } }
                item("Copy image address") { copyText(ctx, src) }
                item("Search by image") { c.newTab("https://lens.google.com/uploadbyurl?url=" + Uri.encode(src), from = t) }
            }
            when (hit) {
                is HitResult.IMAGE_SRC -> {
                    header(hit.uri); linkItems(hit.uri); HorizontalDivider(); imageItems(hit.src)
                }
                is HitResult.IMAGE -> { header(hit.title?.takeIf { it.isNotBlank() } ?: hit.src); imageItems(hit.src) }
                is HitResult.VIDEO, is HitResult.AUDIO -> {
                    header(hit.src)
                    item("Open in new tab") { c.newTab(hit.src, from = t) }
                    item("Download") { c.download(ctx, hit.src, page, private, cookies) }
                    item("Copy address") { copyText(ctx, hit.src) }
                    item("Share") { shareText(ctx, hit.src) }
                }
                is HitResult.EMAIL -> {
                    val addr = hit.src.removePrefix("mailto:")
                    header(addr)
                    item("Send email") { open(ctx, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$addr"))) }
                    item("Copy email address") { copyText(ctx, addr) }
                }
                is HitResult.PHONE -> {
                    val number = hit.src.removePrefix("tel:")
                    header(number)
                    item("Call") { open(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))) }
                    item("Copy number") { copyText(ctx, number) }
                }
                is HitResult.GEO -> {
                    header(hit.src.removePrefix("geo:"))
                    item("Open in maps") { open(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(hit.src))) }
                    item("Copy location") { copyText(ctx, hit.src.removePrefix("geo:")) }
                }
                is HitResult.UNKNOWN -> {
                    if (hit.src.isBlank()) { LaunchedEffect(Unit) { dismiss() }; return@NookMenu }
                    header(hit.src); linkItems(hit.src)
                }
            }
        }
    }
}

private fun copyText(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
    if (Build.VERSION.SDK_INT < 33) toast(ctx, "Copied") // Android 13+ shows its own clipboard confirmation
}

private fun copyUri(ctx: Context, uri: Uri) {
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(ctx.contentResolver, "Image", uri))
    if (Build.VERSION.SDK_INT < 33) toast(ctx, "Image copied")
}

private fun shareText(ctx: Context, text: String) =
    open(ctx, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

private fun shareImage(ctx: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).setType(ctx.contentResolver.getType(uri) ?: "image/*")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    open(ctx, Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

private fun open(ctx: Context, intent: Intent) {
    runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { toast(ctx, "No app to open this") }
}

private fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()

/**
 * Fetches the image (with the page's cookies) into cache/shared/ and hands a content:// Uri to [then] on the main
 * thread. The folder is cleared each time, so only the latest copied/shared image is kept.
 */
private fun Components.withImageFile(ctx: Context, src: String, referrer: String, private: Boolean, cookies: Boolean, then: (Uri) -> Unit) {
    appScope.launch {
        val uri = runCatching {
            withContext(Dispatchers.IO) {
                val dir = File(ctx.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
                val r = fetchClient.fetch(
                    Request(
                        src,
                        headers = mozilla.components.concept.fetch.MutableHeaders("Referer" to referrer),
                        cookiePolicy = if (cookies) Request.CookiePolicy.INCLUDE else Request.CookiePolicy.OMIT,
                        private = private,
                    ),
                )
                r.use {
                    check(it.status in 200..299) { "HTTP ${it.status}" }
                    val type = it.headers["Content-Type"]?.substringBefore(';')
                    val f = File(dir, URLUtil.guessFileName(src, null, type))
                    it.body.useStream { input -> f.outputStream().use { out -> input.copyTo(out) } }
                    FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                }
            }
        }
        uri.onSuccess(then).onFailure { toast(ctx, "Couldn't load image") }
    }
}
