package app.tahmeel

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {
    // Up to MAX_LIMIT workers; the Settings value decides how many of them may run at once.
    private val executor = Executors.newFixedThreadPool(MAX_LIMIT)
    private val lock = Any()
    private var workers = 0
    private val percents = ConcurrentHashMap<String, Int>()
    private val cancels = ConcurrentHashMap<String, AtomicBoolean>()
    private val pending = AtomicInteger(0)
    private val timedOut = AtomicBoolean(false)
    private lateinit var store: Store
    private lateinit var manager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        store = Store.get(this)
        manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "التحميلات", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "اكتمال التحميل", NotificationManager.IMPORTANCE_DEFAULT))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getStringExtra(EXTRA_ID)
            if (id != null && cancels[id] != null) {
                cancels[id]?.set(true)
                // The engine may sit in a network call for a while before it sees the flag; the row reads canceled right away.
                store.finish(id, "canceled")
                Events.changed(id)
            }
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, progressNotification("تحميل", 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        active.set(true)
        // Spawning and a worker's decision to quit share one lock, so a row queued at that moment is never stranded.
        synchronized(lock) {
            while (workers < limit()) {
                workers++
                pending.incrementAndGet()
                executor.execute {
                    try {
                        drain()
                    } finally {
                        if (pending.decrementAndGet() == 0) {
                            active.set(false)
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 limits dataSync services to 6h/day; stop promptly instead of being killed.
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut.set(true)
        cancels.values.forEach { it.set(true) }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    private fun limit(): Int =
        (getSharedPreferences("app", Context.MODE_PRIVATE).getString("max_concurrent", null)?.toIntOrNull() ?: DEFAULT_LIMIT)
            .coerceIn(1, MAX_LIMIT)

    private fun drain() {
        while (!timedOut.get()) {
            val row = synchronized(lock) {
                // A lowered limit lets extra workers retire after their current download.
                val next = if (workers > limit()) null else store.claimNext()
                if (next == null) workers--
                next
            } ?: return
            Events.changed(row.id)
            run(row)
        }
        synchronized(lock) { workers-- }
    }

    private fun run(row: Row) {
        val flag = AtomicBoolean(false)
        cancels[row.id] = flag
        percents[row.id] = 0
        val outDir = File(cacheDir, "dl/${row.id}")
        var lastPush = 0L
        try {
            notifyProgress(row)
            val res = PyBridge.download(this, row.url, row.optionId, outDir.path, DownloadProgress { percent, speed ->
                if (percent < 0) return@DownloadProgress flag.get()
                val now = System.currentTimeMillis()
                if (now - lastPush >= 600) {
                    lastPush = now
                    store.progress(row.id, percent, speed)
                    Events.changed(row.id)
                    percents[row.id] = percent.toInt()
                    notifyProgress(row)
                }
                flag.get()
            })
            when {
                flag.get() || res.optString("code") == "canceled" ->
                    store.finish(row.id, if (timedOut.get()) "failed" else "canceled", error = if (timedOut.get()) "timeout" else null)
                !res.optBoolean("ok") -> {
                    if (res.optString("code") == "integrity") outDir.deleteRecursively()
                    store.finish(
                        row.id, "failed", error = res.optString("code", "unknown"), detail = scrub(res.optString("message"))
                    )
                }
                else -> finalize(row, res, outDir)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "download ${row.id} failed", e)
            store.finish(
                row.id, "failed", error = if (e is java.io.IOException) "save" else "unknown",
                detail = scrub(describe(e))
            )
        } finally {
            cancels.remove(row.id)
            percents.remove(row.id)
            outDir.deleteRecursively()
            Events.changed(row.id)
        }
    }

    private fun finalize(row: Row, res: JSONObject, outDir: File) {
        val files = res.getJSONArray("files").let { a -> List(a.length()) { File(a.getString(it)) } }
        val sizes = res.optJSONArray("file_sizes")
        val hashes = res.optJSONArray("sha256")
        val rootPath = outDir.canonicalFile.path + File.separator
        val pathsSafe = files.all { file ->
            runCatching { file.canonicalFile.path.startsWith(rootPath) }.getOrDefault(false)
        }
        val needsMux = files.size >= 2 || (files.isNotEmpty() && Muxer.isMpegTs(files[0]))
        val valid = pathsSafe && files.isNotEmpty() && files.all { it.isFile && it.length() > 0 } &&
            (sizes == null || (sizes.length() == files.size && files.indices.all { i ->
                sizes.optLong(i, -1L) == files[i].length()
            })) &&
            (hashes == null || (hashes.length() == files.size && (!needsMux || files.indices.all { i ->
                val expected = hashes.optString(i)
                expected.isNotBlank() && runCatching { sha256(files[i]) == expected }.getOrDefault(false)
            })))
        if (!valid) {
            files.filter { runCatching { it.canonicalFile.path.startsWith(rootPath) }.getOrDefault(false) }.forEach { it.delete() }
            store.finish(row.id, "failed", error = "integrity", detail = "downloaded file failed integrity verification")
            return
        }
        val audioOnly = res.optBoolean("audio_only")
        val source = if (needsMux) {
            val merged = File(outDir, if (audioOnly) "merged.m4a" else "merged.mp4")
            val t0 = System.currentTimeMillis()
            try {
                Muxer.mux(files, merged)
            } catch (e: Throwable) {
                Log.e(TAG, "merge ${row.id} failed", e)
                store.finish(row.id, "failed", error = "merge", detail = scrub(describe(e)))
                return
            }
            merged
        } else files[0]
        if (!source.isFile || source.length() <= 0) {
            store.finish(row.id, "failed", error = "integrity", detail = "saved output is empty")
            return
        }
        val ext = source.extension.lowercase()
        val mime = res.optString("mime").takeIf { it.isNotBlank() } ?: mimeFor(ext).let { if (audioOnly && it.startsWith("video/")) it.replace("video/", "audio/") else it }
        val rawTitle = res.optString("title").ifBlank { row.title }
        val title = if (rawTitle.endsWith(".$ext", ignoreCase = true)) rawTitle.dropLast(ext.length + 1) else rawTitle
        val name = safeName(title) + "." + ext
        val expectedFinalHash = if (!needsMux && hashes != null && hashes.length() == 1) {
            hashes.optString(0).takeIf { it.isNotBlank() }
        } else if (needsMux) sha256(source) else null
        val uri = try {
            MediaSaver.save(this, source, name, mime, expectedFinalHash)
        } catch (_: MediaIntegrityException) {
            files.forEach { it.delete() }
            source.delete()
            store.finish(row.id, "failed", error = "integrity", detail = "saved file failed integrity verification")
            return
        }
        store.finish(row.id, "done", path = uri.toString(), mime = mime, title = res.optString("title"))
        store.setSize(row.id, source.length())
        val stats = getSharedPreferences("app", Context.MODE_PRIVATE)
        stats.edit().putLong("lifetime_count", stats.getLong("lifetime_count", 0) + 1)
            .putLong("lifetime_bytes", stats.getLong("lifetime_bytes", 0) + source.length()).apply()
        manager.notify(
            row.id.hashCode(),
            Notification.Builder(this, CHANNEL_DONE)
                .setSmallIcon(Icon.createWithResource(this, R.drawable.ic_stat_tahmeel))
                .setContentTitle("تم التحميل")
                .setContentText(row.title.ifBlank { res.optString("title") })
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build()
        )
    }

    // One foreground notification serves every running download: its own title when alone, a count when several.
    private fun notifyProgress(row: Row) {
        val n = percents.size
        if (n <= 1) {
            manager.notify(NOTIF_ID, progressNotification(row.title, percents[row.id] ?: 0, (percents[row.id] ?: 0) == 0, row.id))
        } else {
            manager.notify(NOTIF_ID, progressNotification("جارٍ تحميل $n ملفات", percents.values.sum() / n, false))
        }
    }

    private fun progressNotification(title: String, percent: Int, indeterminate: Boolean, id: String? = null): Notification {
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(Icon.createWithResource(this, R.drawable.ic_stat_tahmeel))
            .setContentTitle(title)
            .setContentText(if (indeterminate) "صلِّ على النبي وأنت تنتظر" else "$percent% · صلِّ على النبي وأنت تنتظر")
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp())
        if (id != null) {
            val cancel = Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_ID, id)
            val pi = PendingIntent.getService(this, 1, cancel, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat_tahmeel), "إلغاء", pi).build())
        }
        return builder.build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun describe(e: Throwable): String =
        (listOf(e.toString()) + e.stackTrace.take(4).map { "  at $it" }).joinToString("\n")

    // Failure details stay on the phone, but links and file paths in them are removed anyway.
    private fun scrub(text: String): String =
        text.replace(Regex("https?://\\S+"), "<link>").replace(Regex("/(?:data|storage|sdcard)/\\S+"), "<path>").take(300)

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun mimeFor(ext: String) = when (ext) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "opus", "ogg" -> "audio/ogg"
        else -> "video/mp4"
    }

    private fun safeName(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(80).ifBlank { "tahmeel" }

    companion object {
        private const val TAG = "Tahmeel"
        const val ACTION_CANCEL = "app.tahmeel.CANCEL"
        const val EXTRA_ID = "id"
        private const val CHANNEL = "downloads"
        private const val CHANNEL_DONE = "downloads_done"
        private const val NOTIF_ID = 1
        private const val DEFAULT_LIMIT = 2
        private const val MAX_LIMIT = 4
        val active = AtomicBoolean(false)

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, DownloadService::class.java))
        }
    }
}

// Public named class: Python reaches it through reflection, which anonymous classes do not allow.
class DownloadProgress(private val onTick: (Double, Double) -> Boolean) : ProgressCallback {
    override fun onProgress(percent: Double, speed: Double): Boolean = onTick(percent, speed)
}
