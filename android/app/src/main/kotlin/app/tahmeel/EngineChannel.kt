package app.tahmeel

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// One channel implementation shared by the main app and the share sheet so both see the same SQLite store.
class EngineChannel(
    private val activity: Activity,
    messenger: BinaryMessenger,
    private val sharedUrl: String? = null,
    private val attachEvents: Boolean = false,
) {
    private val ctx: Context = activity.applicationContext
    private val store = Store.get(ctx)
    // Bound both active workers and queued work; a fixed pool alone still has an unbounded queue.
    private val worker = ThreadPoolExecutor(
        3, 3, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32),
        ThreadPoolExecutor.AbortPolicy(),
    )
    private val main = Handler(Looper.getMainLooper())
    private val channel = MethodChannel(messenger, "app.tahmeel/engine")
    private var pendingPick: MethodChannel.Result? = null
    private var pendingMedia: MethodChannel.Result? = null
    private val toolCancel = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var readerReady = false
    @Volatile private var pendingReaderPath: String? = null

    init {
        if (attachEvents) Events.sink = { id -> main.post { channel.invokeMethod("changed", id) } }
        channel.setMethodCallHandler { call, result -> handle(call, result) }
    }

    fun push(method: String, arg: Any?) {
        if (method == "openReaderPath" && !readerReady) {
            pendingReaderPath = arg as? String
            return
        }
        main.post { channel.invokeMethod(method, arg) }
    }

    fun onActivityResult(code: Int, resultCode: Int, data: Intent?) {
        if (code == PICK_MEDIA) {
            val waiting = pendingMedia ?: return
            pendingMedia = null
            val picked = data?.data
            if (resultCode != Activity.RESULT_OK || picked == null) {
                waiting.success(null)
                return
            }
            try {
                worker.execute {
                    val answer = try {
                        Tools.describe(Tools.info(ctx, picked)).put("uri", picked.toString()).toString()
                    } catch (e: Exception) {
                        null
                    }
                    main.post { if (answer != null) waiting.success(answer) else waiting.error("unreadable", "unreadable media", null) }
                }
            } catch (_: RejectedExecutionException) {
                waiting.error("busy", "Too many background tasks; try again shortly", null)
            }
            return
        }
        if (code != PICK_FOLDER) return
        val pending = pendingPick ?: return
        pendingPick = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
            pending.success(null)
            return
        }
        ctx.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        MediaSaver.setTree(ctx, uri)
        pending.success(MediaSaver.label(ctx))
    }

    fun dispose() {
        if (attachEvents) Events.sink = null
        worker.shutdown()
    }

    private fun handle(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "readerReady" -> {
                readerReady = true
                pendingReaderPath?.let { path ->
                    pendingReaderPath = null
                    push("openReaderPath", path)
                }
                result.success(true)
            }
            "importTorrent" -> background(result) {
                val sourcePath = call.argument<String>("path") ?: error("مسار ملف التورنت غير موجود")
                val source = File(sourcePath).canonicalFile
                require(source.isFile && source.extension.equals("torrent", ignoreCase = true)) {
                    "الملف المحدد ليس ملف تورنت صالحًا"
                }
                require(source.length() in 1L..(16L * 1024L * 1024L)) {
                    "حجم ملف التورنت فارغ أو أكبر من 16 ميجابايت"
                }
                val folder = File(ctx.filesDir, "torrents").apply { mkdirs() }.canonicalFile
                val rawName = call.argument<String>("name") ?: "imported.torrent"
                val safeName = File(rawName).name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                    .take(100).ifBlank { "imported.torrent" }
                val target = File(folder, "${UUID.randomUUID()}_$safeName").canonicalFile
                require(target.parentFile == folder) { "مسار ملف التورنت غير آمن" }
                source.copyTo(target, overwrite = false)
                target.absolutePath
            }
            "info" -> background(result) {
                PyBridge.info(ctx, call.argument<String>("url")!!).toString()
            }
            "enqueue" -> background(result) {
                val id = UUID.randomUUID().toString()
                store.insert(
                    id, call.argument<String>("url")!!, call.argument<String>("title") ?: "",
                    call.argument<String>("thumb"), call.argument<String>("optionId")!!
                )
                DownloadService.start(ctx)
                Events.changed(id)
                id
            }
            "enqueueBatch" -> background(result) {
                val batchId = UUID.randomUUID().toString()
                val items = call.argument<List<Map<String, Any?>>>("items")!!.map {
                    BatchItem(
                        url = it["url"] as String,
                        title = it["title"] as? String ?: "",
                        thumb = it["thumb"] as? String,
                        optionId = it["optionId"] as? String,
                    )
                }
                store.insertBatch(batchId, call.argument<String>("title") ?: "", call.argument<String>("optionId")!!, items)
                DownloadService.start(ctx)
                Events.changed(batchId)
                batchId
            }
            "cancelBatch" -> background(result) {
                val batchId = call.argument<String>("batchId")!!
                store.cancelBatchQueued(batchId)
                store.runningInBatch(batchId).forEach { id ->
                    ctx.startService(
                        Intent(ctx, DownloadService::class.java).setAction(DownloadService.ACTION_CANCEL)
                            .putExtra(DownloadService.EXTRA_ID, id)
                    )
                }
                Events.changed(batchId)
                true
            }
            "stats" -> background(result) {
                val p = prefs()
                store.stats().put("lifetime", p.getLong("lifetime_count", 0))
                    .put("lifetimeBytes", p.getLong("lifetime_bytes", 0)).toString()
            }
            "appInfo" -> background(result) {
                val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                org.json.JSONObject().put("version", info.versionName).put("build", info.longVersionCode)
                    .put("store", BuildConfig.STORE).toString()
            }
            "checkEngineUpdate" -> background(result) {
                if (BuildConfig.STORE) {
                    JSONObject().put("ok", true).put("enabled", false).put("update_available", false).toString()
                } else {
                    PyBridge.checkUpdate(ctx).toString()
                }
            }
            "updateEngine" -> background(result) {
                if (BuildConfig.STORE) {
                    JSONObject().put("ok", false).put("message", "engine updates are disabled in this build").toString()
                } else {
                    val rows = store.list()
                    val active = (0 until rows.length()).any { index ->
                        rows.optJSONObject(index)?.optString("status")?.let { it == "running" || it == "canceling" } == true
                    }
                    if (active) {
                        JSONObject().put("ok", false).put("code", "busy")
                            .put("message", "أوقف التحميلات الجارية قبل تحديث المحرك").toString()
                    } else {
                        val update = PyBridge.update(ctx, object : ProgressCallback {
                            override fun onProgress(percent: Double, speed: Double): Boolean {
                                push("engineUpdateProgress", percent.toInt().coerceIn(0, 100))
                                return false
                            }
                        })
                        if (update.optBoolean("updated")) EngineUpdateNotifications.clear(ctx)
                        update.toString()
                    }
                }
            }
            "consumeLaunchAction" -> {
                val openEngineUpdates = activity.intent?.getBooleanExtra(
                    EngineUpdateNotifications.EXTRA_OPEN_ENGINE_UPDATES, false
                ) == true
                if (openEngineUpdates) activity.intent?.removeExtra(EngineUpdateNotifications.EXTRA_OPEN_ENGINE_UPDATES)
                result.success(if (openEngineUpdates) "engine_updates" else null)
            }
            "updateInfo" -> background(result) {
                if (BuildConfig.STORE) return@background null
                val json = if (call.argument<Boolean>("refresh") == true) {
                    AppUpdater.checkStatus(ctx)
                } else {
                    AppUpdater.available(ctx)
                }
                json?.toString()
            }
            "installUpdate" -> background(result) {
                if (BuildConfig.STORE) "no_update" else AppUpdater.install(ctx)
            }
            "list" -> background(result) { store.list().toString() }
            "cancel" -> background(result) {
                val id = call.argument<String>("id")!!
                if (!store.cancelQueued(id)) ctx.startService(
                    Intent(ctx, DownloadService::class.java).setAction(DownloadService.ACTION_CANCEL)
                        .putExtra(DownloadService.EXTRA_ID, id)
                )
                Events.changed(id)
                true
            }
            "retry" -> background(result) {
                val id = call.argument<String>("id")!!
                if (store.requeue(id)) DownloadService.start(ctx)
                Events.changed(id)
                true
            }
            "delete" -> background(result) {
                val id = call.argument<String>("id")!!
                val row = store.get(id)
                if (row != null && row.optString("status") == "done") {
                    row.optString("path").takeIf { it.isNotEmpty() && it != "null" }?.let { MediaSaver.delete(ctx, it) }
                }
                File(ctx.filesDir, "download-work/$id").deleteRecursively()
                File(ctx.filesDir, "reader-imports/$id.cbz").delete()
                store.delete(id)
                Events.changed(id)
                true
            }
            "deleteMany" -> background(result) {
                call.argument<List<String>>("ids")!!.forEach { id ->
                    val row = store.get(id)
                    if (row != null && row.optString("status") == "done") {
                        row.optString("path").takeIf { it.isNotEmpty() && it != "null" }?.let { MediaSaver.delete(ctx, it) }
                    }
                    File(ctx.filesDir, "download-work/$id").deleteRecursively()
                    File(ctx.filesDir, "reader-imports/$id.cbz").delete()
                    store.delete(id)
                }
                Events.changed("many")
                true
            }
            "openLink" -> {
                // Only the project's own Telegram channel can be opened from the app.
                val url = call.argument<String>("url").orEmpty()
                val ok = Uri.parse(url).let { it.scheme == "https" && it.host == "t.me" }
                result.success(ok && runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess)
            }
            "pickMedia" -> {
                pendingMedia?.success(null)
                pendingMedia = result
                activity.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*")), PICK_MEDIA
                )
            }
            "toolRun" -> {
                val args = call.arguments as Map<*, *>
                toolCancel.set(false)
                try {
                    worker.execute {
                        val answer = Tools.run(ctx, args, toolCancel) { push("toolProgress", it) }.toString()
                        main.post { result.success(answer) }
                    }
                } catch (_: RejectedExecutionException) {
                    result.error("busy", "Too many background tasks; try again shortly", null)
                }
            }
            "toolCancel" -> {
                toolCancel.set(true)
                result.success(true)
            }
            "subtitles" -> background(result) {
                PyBridge.subtitles(ctx, call.argument<String>("url")!!).toString()
            }
            "subtitleSave" -> background(result) {
                val res = PyBridge.subtitle(
                    ctx, call.argument<String>("url")!!, call.argument<String>("lang")!!, call.argument<Boolean>("auto") ?: false
                )
                if (!res.optBoolean("ok")) res.toString() else {
                    val lang = res.optString("lang")
                    val name = res.optString("title").ifBlank { "subtitles" } + ".$lang"
                    val uri = Tools.saveText(ctx, res.getString("srt"), name)
                    JSONObject().put("ok", true).put("uri", uri.toString()).put("name", name).toString()
                }
            }
            "saveLocation" -> result.success(MediaSaver.label(ctx))
            "pickFolder" -> {
                pendingPick?.success(null)
                pendingPick = result
                activity.startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    ), PICK_FOLDER
                )
            }
            "resetSaveLocation" -> {
                MediaSaver.setTree(ctx, null)
                result.success(MediaSaver.label(ctx))
            }
            "openReader" -> background(result) {
                val row = store.get(call.argument<String>("id")!!) ?: error("عنصر التنزيل غير موجود")
                require(row.optString("status") == "done") { "الفصل لم يكتمل تنزيله بعد" }
                require(row.optString("optionId") == "cbz") { "هذا التنزيل ليس فصل مانجا" }
                val stored = row.optString("path").takeIf { it.isNotBlank() && it != "null" }
                    ?: error("مسار الفصل غير متاح")
                val uri = Uri.parse(stored)
                val folder = File(ctx.filesDir, "reader-imports").apply { mkdirs() }.canonicalFile
                val downloadId = call.argument<String>("id")!!
                require(downloadId.matches(Regex("[0-9a-fA-F-]{36}"))) { "معرّف التنزيل غير صالح" }
                val file = File(folder, "$downloadId.cbz").canonicalFile
                require(file.parentFile == folder) { "مسار الفصل غير آمن" }
                val input = if (uri.scheme == "content") ctx.contentResolver.openInputStream(uri)
                    else if (uri.scheme == "file") File(uri.path!!).inputStream() else null
                requireNotNull(input) { "تعذر فتح ملف الفصل المحفوظ" }
                input.use { source ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 650L * 1024L * 1024L) { "حجم الفصل يتجاوز الحد الآمن" }
                            output.write(buffer, 0, count)
                        }
                        require(total > 0L) { "ملف الفصل فارغ" }
                    }
                }
                push("openReaderPath", file.absolutePath)
                true
            }
            "playInternal" -> background(result) {
                val row = store.get(call.argument<String>("id")!!) ?: error("عنصر التنزيل غير موجود")
                require(row.optString("status") == "done") { "الملف لم يكتمل تنزيله بعد" }
                val mime = row.optString("mime")
                require(mime.startsWith("video/") || mime.startsWith("audio/")) { "صيغة الملف لا يدعمها المشغل الداخلي" }
                val uri = row.optString("path").takeIf { it.isNotBlank() && it != "null" }
                    ?: error("مسار الملف غير متاح")
                main.post {
                    activity.startActivity(Intent(activity, InternalPlayerActivity::class.java)
                        .putExtra(InternalPlayerActivity.EXTRA_URI, uri)
                        .putExtra(InternalPlayerActivity.EXTRA_TITLE, row.optString("title"))
                        .putExtra(InternalPlayerActivity.EXTRA_MIME, mime))
                }
                true
            }
            "open" -> result.success(viewOrShare(call.argument<String>("id")!!, share = false))
            "share" -> result.success(viewOrShare(call.argument<String>("id")!!, share = true))
            "sharedUrl" -> result.success(sharedUrl)
            "closeShare" -> {
                activity.finish()
                result.success(true)
            }
            "getPref" -> result.success(prefs().getString(call.argument<String>("key"), null))
            "setPref" -> {
                prefs().edit().putString(call.argument<String>("key"), call.argument<String>("value")).apply()
                result.success(true)
            }
            "askNotifications" -> {
                if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
                }
                result.success(true)
            }
            else -> result.notImplemented()
        }
    }

    private fun background(result: MethodChannel.Result, block: () -> Any?) {
        try {
            worker.execute {
                try {
                    val value = block()
                    main.post { result.success(value) }
                } catch (e: Exception) {
                    main.post { result.error("native", e.message, null) }
                }
            }
        } catch (_: RejectedExecutionException) {
            result.error("busy", "Too many background tasks; try again shortly", null)
        }
    }

    private fun prefs() = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    private fun viewOrShare(id: String, share: Boolean): Boolean {
        val row = store.get(id) ?: return false
        val path = row.optString("path")
        if (path.isEmpty() || path == "null") return false
        val uri = Uri.parse(path)
        val mime = row.optString("mime").ifEmpty { "video/*" }
        val intent = if (share) {
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
            )
        } else {
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            activity.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    private companion object {
        const val PICK_FOLDER = 41
        const val PICK_MEDIA = 42
    }
}
