package app.tahmeel

import android.os.Bundle
import android.content.Intent
import android.provider.OpenableColumns
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import java.io.File
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private var engineChannel: EngineChannel? = null
    private var pendingReaderPath: String? = null
    private val readerImportExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        acceptReaderIntent(intent)
        EngineUpdateWorker.schedule(this)
        val store = Store.get(this)
        if (!DownloadService.active.get()) store.failInterrupted()
        Executors.newSingleThreadExecutor().execute {
            store.purgeExpired().forEach { File(filesDir, "download-work/$it").deleteRecursively() }
            if (store.hasQueued()) DownloadService.start(this)
            MediaSaver.purgeOldLogs(this)
            if (!BuildConfig.STORE) {
                PyBridge.maybeUpdate(this)
                AppUpdater.maybeCheck(this)
            }
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        engineChannel = EngineChannel(this, flutterEngine.dartExecutor.binaryMessenger, attachEvents = true)
        pendingReaderPath?.let { path ->
            pendingReaderPath = null
            engineChannel?.push("openReaderPath", path)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptReaderIntent(intent)
        if (intent.getBooleanExtra(EngineUpdateNotifications.EXTRA_OPEN_ENGINE_UPDATES, false)) {
            engineChannel?.push("engineUpdateTap", true)
            intent.removeExtra(EngineUpdateNotifications.EXTRA_OPEN_ENGINE_UPDATES)
        }
    }

    private fun acceptReaderIntent(incoming: Intent?) {
        if (incoming?.action != Intent.ACTION_VIEW) return
        val uri = incoming.data ?: return
        if (uri.scheme != "content" ||
            incoming.type !in setOf("application/zip", "application/vnd.comicbook+zip", "application/x-cbz")) return

        readerImportExecutor.execute {
            val imported = runCatching {
                var displayName = "comic.cbz"
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0) displayName = cursor.getString(column) ?: displayName
                    }
                }
                val extension = displayName.substringAfterLast('.', "").lowercase()
                require(extension == "cbz" || extension == "zip") { "Unsupported archive extension" }
                val safeName = displayName.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                    .take(100).ifBlank { "comic.cbz" }
                val folder = File(filesDir, "reader-imports").apply { mkdirs() }.canonicalFile
                val target = File(folder, "${System.nanoTime()}_$safeName").canonicalFile
                require(target.parentFile == folder) { "Unsafe archive path" }
                var total = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 50L * 1024L * 1024L) { "Archive exceeds 50 MiB" }
                            output.write(buffer, 0, count)
                        }
                    }
                } ?: error("Unable to open archive")
                require(total > 0L) { "Empty archive" }
                target.absolutePath
            }.getOrNull()
            runOnUiThread {
                if (imported != null) {
                    val channel = engineChannel
                    if (channel != null) channel.push("openReaderPath", imported) else pendingReaderPath = imported
                }
            }
        }
    }

    // Android only lets the focused app read the clipboard, and reading shows a system toast, so the clip
    // is read only when its timestamp is newer than the last one handled.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val cm = getSystemService(android.content.ClipboardManager::class.java) ?: return
        val desc = cm.primaryClipDescription ?: return
        if (!desc.hasMimeType("text/*")) return
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        if (desc.timestamp <= prefs.getLong("clip_stamp", 0L)) return
        prefs.edit().putLong("clip_stamp", desc.timestamp).apply()
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        SharedLink.extract(text)?.let { engineChannel?.push("clipboardUrl", it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        engineChannel?.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        engineChannel?.dispose()
        readerImportExecutor.shutdown()
        super.onDestroy()
    }
}
