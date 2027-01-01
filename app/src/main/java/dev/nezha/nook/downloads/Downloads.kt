package dev.nezha.nook.downloads

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.format.Formatter
import android.webkit.URLUtil
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.nezha.nook.addons.Prompt
import dev.nezha.nook.components
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.BrowserAction
import mozilla.components.browser.state.action.ContentAction
import mozilla.components.browser.state.state.BrowserState
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.concept.fetch.Client
import mozilla.components.concept.fetch.MutableHeaders
import mozilla.components.concept.fetch.Request
import mozilla.components.concept.fetch.Response
import mozilla.components.lib.state.Middleware
import java.io.File
import java.io.InputStream

/** Downloads waiting for the user's OK; DownloadPrompt shows the first one. */
val pendingDownloads = mutableStateListOf<DownloadState>()

/** Catches every download Gecko hands over and queues it for confirmation; it never sits in tab state. */
fun downloadsMiddleware(): Middleware<BrowserState, BrowserAction> = { _, next, action ->
    if (action is ContentAction.UpdateDownloadAction) pendingDownloads += action.download else next(action)
}

private fun DownloadState.displayName() =
    fileName?.takeIf { it.isNotBlank() } ?: URLUtil.guessFileName(url, null, contentType)

@Composable
fun DownloadPrompt() {
    val ctx = LocalContext.current
    val c = ctx.components
    val d = pendingDownloads.firstOrNull()
    // Asked on the first download; the download goes ahead whatever the answer (toasts stand in for notifications).
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    d ?: return
    val name = d.displayName()
    val size = d.contentLength?.takeIf { it > 0 }?.let { " · " + Formatter.formatShortFileSize(ctx, it) }.orEmpty()
    val host = Uri.parse(d.url).host?.let { "\nFrom $it" }.orEmpty()
    Prompt("Download file?", name + size + host, "Download", {
        pendingDownloads.remove(d)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        // The retry inside save() can only use the shared cookies; see PageContextMenu.
        val cookies = c.store.state.tabs.find { it.id == d.sessionId }?.contextId == null
        c.appScope.launch { save(ctx.applicationContext, c.fetchClient, d, cookies) }
    }, {
        pendingDownloads.remove(d)
        d.response?.close()
    })
}

/** Download started on purpose (long-press menu): no confirmation, straight to the notification. */
fun dev.nezha.nook.Components.download(ctx: Context, url: String, referrer: String?, private: Boolean, cookies: Boolean) {
    val d = DownloadState(url = url, referrerUrl = referrer, private = private)
    appScope.launch { save(ctx.applicationContext, fetchClient, d, cookies) }
}

private const val CHANNEL = "downloads"

private suspend fun save(ctx: Context, client: Client, d: DownloadState, cookies: Boolean) {
    val name = d.displayName()
    val notes = Notes(ctx, d.id.hashCode(), name)
    notes.progress(0, d.contentLength)
    val fresh = {
        client.fetch(
            Request(
                d.url,
                headers = MutableHeaders().apply {
                    d.userAgent?.let { set("User-Agent", it) }
                    d.referrerUrl?.let { set("Referer", it) }
                },
                cookiePolicy = if (cookies) Request.CookiePolicy.INCLUDE else Request.CookiePolicy.OMIT,
                private = d.private,
            ),
        )
    }
    val fetch = { response: Response ->
        response.use { r ->
            check(r.status in 200..299) { "HTTP ${r.status}" }
            val total = d.contentLength ?: r.headers["Content-Length"]?.toLongOrNull()
            r.body.useStream { input -> writeFile(ctx, name, d.contentType) { out -> copy(input, out, total, notes) } }
        }
    }
    val result = withContext(Dispatchers.IO) {
        // Gecko already made the request (cookies, POST, blob:) — use its response when it gave one.
        // It can time out while the confirm dialog waits; then fetch again (cookies included).
        runCatching { fetch(d.response ?: fresh()) }
            .recoverCatching { if (d.response != null) fetch(fresh()) else throw it }
    }
    result.fold({ notes.done(it, d.contentType) }, { android.util.Log.w("NookDownload", "failed: ${d.url}", it); notes.failed() })
}

private fun copy(input: InputStream, out: java.io.OutputStream, total: Long?, notes: Notes) {
    val buf = ByteArray(64 * 1024)
    var copied = 0L
    var lastShown = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        copied += n
        val now = System.currentTimeMillis()
        if (now - lastShown > 500) { notes.progress(copied, total); lastShown = now } // notification updates are rate-limited
    }
}

/** Saves to the public Downloads folder; returns a content/file Uri of the finished file. */
private fun writeFile(ctx: Context, name: String, type: String?, write: (java.io.OutputStream) -> Unit): Uri {
    if (Build.VERSION.SDK_INT < 29) {
        // ponytail: Android 8–9 saves to the app's own Downloads dir (no storage permission); public folder needs WRITE_EXTERNAL_STORAGE.
        val f = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name)
        runCatching { f.outputStream().use(write) }.onFailure { f.delete() }.getOrThrow()
        return Uri.fromFile(f)
    }
    val cr = ctx.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, name) // MediaStore adds " (1)" on clashes
        type?.let { put(MediaStore.Downloads.MIME_TYPE, it) }
        put(MediaStore.Downloads.IS_PENDING, 1) // hidden from other apps until complete
    }
    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
    runCatching { cr.openOutputStream(uri)!!.use(write) }
        .onFailure { cr.delete(uri, null, null) }.getOrThrow()
    cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    return uri
}

/** Progress / done / failed notification for one download; toasts when notifications are off. */
private class Notes(private val ctx: Context, private val id: Int, private val name: String) {
    private val nm = NotificationManagerCompat.from(ctx)

    init {
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private fun base() = NotificationCompat.Builder(ctx, CHANNEL).setContentTitle(name)

    fun progress(copied: Long, total: Long?) {
        if (copied == 0L) toastIfOff("Downloading $name…")
        val known = total != null && total > 0
        show(
            base().setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true).setOnlyAlertOnce(true)
                .setContentText(Formatter.formatShortFileSize(ctx, copied) + (if (known) " / " + Formatter.formatShortFileSize(ctx, total!!) else ""))
                .setProgress(100, if (known) (copied * 100 / total!!).toInt() else 0, !known),
        )
    }

    fun done(uri: Uri, type: String?) {
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type ?: ctx.contentResolver.getType(uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        show(
            base().setSmallIcon(android.R.drawable.stat_sys_download_done).setContentText("Download complete · tap to open")
                .setContentIntent(tap).setAutoCancel(true),
        )
        toastIfOff("Saved to Downloads: $name")
    }

    fun failed() {
        show(base().setSmallIcon(android.R.drawable.stat_notify_error).setContentText("Download failed").setAutoCancel(true))
        toastIfOff("Download failed: $name")
    }

    @android.annotation.SuppressLint("MissingPermission") // guarded by areNotificationsEnabled
    private fun show(b: NotificationCompat.Builder) {
        if (nm.areNotificationsEnabled()) nm.notify(id, b.build())
    }

    private fun toastIfOff(text: String) {
        if (nm.areNotificationsEnabled()) return
        android.os.Handler(ctx.mainLooper).post { Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show() }
    }
}
