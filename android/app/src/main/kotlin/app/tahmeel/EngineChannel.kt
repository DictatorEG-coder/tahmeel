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
import java.util.UUID
import java.util.concurrent.Executors

// One channel implementation shared by the main app and the share sheet so both see the same SQLite store.
class EngineChannel(
    private val activity: Activity,
    messenger: BinaryMessenger,
    private val sharedUrl: String? = null,
    private val attachEvents: Boolean = false,
) {
    private val ctx: Context = activity.applicationContext
    private val store = Store.get(ctx)
    private val worker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private val channel = MethodChannel(messenger, "app.tahmeel/engine")
    private var pendingPick: MethodChannel.Result? = null
    private var pendingMedia: MethodChannel.Result? = null
    private val toolCancel = java.util.concurrent.atomic.AtomicBoolean(false)

    init {
        if (attachEvents) Events.sink = { id -> main.post { channel.invokeMethod("changed", id) } }
        channel.setMethodCallHandler { call, result -> handle(call, result) }
    }

    fun push(method: String, arg: Any?) {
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
            worker.execute {
                val answer = try {
                    Tools.describe(Tools.info(ctx, picked)).put("uri", picked.toString()).toString()
                } catch (e: Exception) {
                    null
                }
                main.post { if (answer != null) waiting.success(answer) else waiting.error("unreadable", "unreadable media", null) }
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
                    Triple(it["url"] as String, it["title"] as? String ?: "", it["thumb"] as? String)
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
            "updateInfo" -> background(result) {
                if (BuildConfig.STORE) return@background null
                val json = if (call.argument<Boolean>("refresh") == true) AppUpdater.check(ctx) else AppUpdater.available(ctx)
                json?.toString()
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
                    store.delete(id)
                }
                Events.changed("many")
                true
            }
            "telegramStatus" -> background(result) { PyBridge.telegramStatus(ctx).toString() }
            "telegramSendCode" -> background(result) {
                val apiId = call.argument<String>("apiId").orEmpty().trim()
                val apiHash = call.argument<String>("apiHash").orEmpty().trim()
                val phone = call.argument<String>("phone").orEmpty().trim()
                if (apiId.isEmpty() || apiHash.isEmpty() || phone.isEmpty()) {
                    JSONObject().put("ok", false).put("message", "API ID, API hash and phone are required").toString()
                } else {
                    val sameIdentity = TelegramVault.get(ctx, "api_id") == apiId &&
                        TelegramVault.get(ctx, "api_hash") == apiHash &&
                        TelegramVault.get(ctx, "phone") == phone
                    if (!sameIdentity) {
                        TelegramVault.put(ctx, "session", null)
                        TelegramVault.put(ctx, "phone_code_hash", null)
                    }
                    val res = PyBridge.telegramSendCode(ctx, apiId, apiHash, phone)
                    if (res.optBoolean("ok")) {
                        TelegramVault.put(ctx, "api_id", apiId)
                        TelegramVault.put(ctx, "api_hash", apiHash)
                        TelegramVault.put(ctx, "phone", phone)
                        TelegramVault.put(ctx, "session", res.optString("session"))
                        TelegramVault.put(ctx, "phone_code_hash", res.optString("phone_code_hash"))
                    }
                    res.toString()
                }
            }
            "telegramVerifyCode" -> background(result) {
                val code = call.argument<String>("code").orEmpty().trim()
                val res = PyBridge.telegramSignInCode(ctx, code)
                if (res.optBoolean("ok") || res.optString("code") == "password_required") {
                    TelegramVault.put(ctx, "session", res.optString("session"))
                }
                if (res.optBoolean("ok")) TelegramVault.put(ctx, "phone_code_hash", null)
                res.toString()
            }
            "telegramVerifyPassword" -> background(result) {
                val password = call.argument<String>("password").orEmpty()
                val res = PyBridge.telegramSignInPassword(ctx, password)
                if (res.optBoolean("ok")) {
                    TelegramVault.put(ctx, "session", res.optString("session"))
                    TelegramVault.put(ctx, "phone_code_hash", null)
                }
                res.toString()
            }
            "telegramLogout" -> background(result) { PyBridge.telegramLogout(ctx).toString() }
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
                worker.execute {
                    val answer = Tools.run(ctx, args, toolCancel) { push("toolProgress", it) }.toString()
                    main.post { result.success(answer) }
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
        worker.execute {
            try {
                val value = block()
                main.post { result.success(value) }
            } catch (e: Exception) {
                main.post { result.error("native", e.message, null) }
            }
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
