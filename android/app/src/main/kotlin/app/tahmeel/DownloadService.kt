package app.tahmeel

import android.app.ActivityManager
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
            if (id != null) {
                val accepted = synchronized(lock) {
                    val flag = cancels[id] ?: return@synchronized false
                    flag.set(true)
                    store.requestCancel(id)
                    true
                }
                if (accepted) Events.changed(id)
            }
            // A cancel command can create this service when no worker is alive.
            // Stop that idle instance without stopping a service that owns active workers.
            if (pending.get() == 0) stopSelf(startId)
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
        // Android requires a dataSync foreground service to stop promptly at its time limit.
        // Signal cooperative cancellation first; workers persist their final state as they unwind.
        timedOut.set(true)
        cancels.values.forEach { it.set(true) }
        stopSelf(startId)
    }

    override fun onDestroy() {
        // Do not let queued work start after the service is torn down. Active engine calls
        // receive cancellation through their progress callback and clean their own work dirs.
        timedOut.set(true)
        cancels.values.forEach { it.set(true) }
        executor.shutdown()
        super.onDestroy()
    }

    // Respect the device's memory class instead of blindly running four Python/yt-dlp jobs.
    // User preference is an upper bound; low-RAM devices are always kept to one worker.
    private fun limit(): Int {
        val preferences = getSharedPreferences("app", Context.MODE_PRIVATE)
        if (preferences.getBoolean("data_saver", false)) return 1
        val requested = (preferences.getString("max_concurrent", null)?.toIntOrNull() ?: DEFAULT_LIMIT)
            .coerceIn(1, MAX_LIMIT)
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val deviceLimit = when {
            activityManager == null -> 1
            activityManager.isLowRamDevice || activityManager.memoryClass <= 256 -> 1
            activityManager.memoryClass <= 384 -> 2
            else -> MAX_LIMIT
        }
        return minOf(requested, deviceLimit)
    }

    private fun drain() {
        while (!timedOut.get()) {
            val task = synchronized(lock) {
                // A lowered limit lets extra workers retire after their current download.
                val next = if (workers > limit()) null else store.claimNext()
                if (next == null) {
                    workers--
                    null
                } else {
                    // Register cancellation atomically with claiming the row. This closes the
                    // small window where the UI could cancel a running row before its flag existed.
                    val flag = AtomicBoolean(false)
                    cancels[next.id] = flag
                    next to flag
                }
            } ?: return
            Events.changed(task.first.id)
            run(task.first, task.second)
        }
        synchronized(lock) { workers-- }
    }

    private fun run(row: Row, flag: AtomicBoolean) {
        percents[row.id] = 0
        val outDir = File(filesDir, "download-work/${row.id}")
        var lastPush = 0L
        var preservePartial = false
        var downloadCompleted = false
        try {
            if (flag.get()) {
                store.finish(row.id, "canceled")
                return
            }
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
            downloadCompleted = true
            // Decide whether cancellation won before releasing the row for finalization.
            // Once the flag is removed, a later cancel tap cannot race with saving the completed file.
            val canceled = synchronized(lock) {
                val requested = flag.get() || res.optString("code") == "canceled"
                if (!requested) cancels.remove(row.id, flag)
                requested
            }
            when {
                canceled ->
                    store.finish(row.id, if (timedOut.get()) "failed" else "canceled", error = if (timedOut.get()) "timeout" else null)
                !res.optBoolean("ok") -> {
                    val code = res.optString("code", "unknown")
                    // Keep yt-dlp .part files only for transient network failures so Retry can resume.
                    preservePartial = code == "network" || code == "timeout"
                    val diagnostic = res.optString("diagnostic").takeIf { it.isNotBlank() && it != "null" }
                    val detail = buildString {
                        append(res.optString("message", "download failed"))
                        if (diagnostic != null) append("\n\n").append(diagnostic)
                        val runtime = res.optString("runtime").takeIf { it.isNotBlank() && it != "null" }
                        if (runtime != null) append("\n").append(runtime)
                    }
                    Log.e(TAG, "download " + row.id + " failed: " + scrub(detail))
                    store.finish(row.id, "failed", error = code, detail = scrub(detail))
                }
                else -> finalize(row, res, outDir)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "download ${row.id} failed", e)
            val canceled = synchronized(lock) {
                val requested = flag.get()
                if (!requested) cancels.remove(row.id, flag)
                requested
            }
            if (canceled) {
                store.finish(row.id, if (timedOut.get()) "failed" else "canceled", error = if (timedOut.get()) "timeout" else null)
            } else {
                preservePartial = e is java.io.IOException && !downloadCompleted
                val errorCode = when {
                    e is InvalidOutputException -> "output"
                    e is java.io.IOException -> if (downloadCompleted) "save" else "network"
                    else -> "unknown"
                }
                store.finish(
                    row.id, "failed", error = errorCode,
                    detail = scrub(describe(e))
                )
            }
        } finally {
            synchronized(lock) { cancels.remove(row.id, flag) }
            percents.remove(row.id)
            if (!preservePartial) outDir.deleteRecursively()
            Events.changed(row.id)
        }
    }

    private fun finalize(row: Row, res: JSONObject, outDir: File) {
        val root = outDir.canonicalFile
        val entries = res.optJSONArray("files")
            ?: throw InvalidOutputException("engine returned no output file list")
        if (entries.length() !in 1..2) {
            throw InvalidOutputException("engine returned an invalid number of output files")
        }
        val files = List(entries.length()) { index ->
            val file = File(entries.getString(index)).canonicalFile
            val rootPath = root.path + File.separator
            if (!file.path.startsWith(rootPath) || !file.isFile || file.length() <= 0L) {
                throw InvalidOutputException("engine returned a missing, empty, or out-of-workspace file")
            }
            file
        }
        val audioOnly = res.optBoolean("audio_only")
        val needsMux = files.size >= 2 || Muxer.isMpegTs(files[0])
        val source = if (needsMux) {
            val merged = File(outDir, if (audioOnly) "merged.m4a" else "merged.mp4")
            try {
                Muxer.mux(files, merged)
            } catch (e: Throwable) {
                Log.e(TAG, "merge ${row.id} failed", e)
                store.finish(row.id, "failed", error = "merge", detail = scrub(describe(e)))
                return
            }
            if (!merged.isFile || merged.length() <= 0L) {
                throw InvalidOutputException("muxer produced no usable output")
            }
            merged
        } else files[0]
        val ext = source.extension.lowercase()
        val mime = mimeFor(ext).let { if (audioOnly && it.startsWith("video/")) it.replace("video/", "audio/") else it }
        val name = safeName(res.optString("title").ifBlank { row.title }) + "." + ext
        val uri = MediaSaver.save(this, source, name, mime)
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

    private class InvalidOutputException(message: String) : IllegalStateException(message)

    private fun describe(e: Throwable): String =
        (listOf(e.toString()) + e.stackTrace.take(4).map { "  at $it" }).joinToString("\n")

    // Failure details stay on the phone, but links and file paths in them are removed anyway.
    private fun scrub(text: String): String =
        text.replace(Regex("https?://\\S+"), "<link>").replace(Regex("/(?:data|storage|sdcard)/\\S+"), "<path>").take(1200)

    private fun mimeFor(ext: String) = when (ext) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "avi" -> "video/x-msvideo"
        "3gp" -> "video/3gpp"
        "ts" -> "video/mp2t"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        "opus", "ogg", "oga" -> "audio/ogg"
        "pdf" -> "application/pdf"
        "epub" -> "application/epub+zip"
        "cbz" -> "application/vnd.comicbook+zip"
        "zip" -> "application/zip"
        "7z" -> "application/x-7z-compressed"
        "rar" -> "application/vnd.rar"
        "tar" -> "application/x-tar"
        "gz" -> "application/gzip"
        "bz2" -> "application/x-bzip2"
        "xz" -> "application/x-xz"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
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
