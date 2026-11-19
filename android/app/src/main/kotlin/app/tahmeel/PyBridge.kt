package app.tahmeel

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

interface ProgressCallback {
    // Returns true to cancel the download.
    fun onProgress(percent: Double, speed: Double): Boolean
}

object PyBridge {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    @Synchronized
    private fun engine(ctx: Context): com.chaquo.python.PyObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(ctx.applicationContext))
        val module = loader(ctx).callAttr("engine", dataDir(ctx), appBuild(ctx), BuildConfig.STORE)
        if (!configured) {
            module.callAttr("configure", dataDir(ctx), ctx.applicationInfo.nativeLibraryDir + "/libqjs.so", BuildConfig.STORE)
            configured = true
        }
        return module
    }

    @Volatile private var configured = false

    private fun loader(ctx: Context): com.chaquo.python.PyObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(ctx.applicationContext))
        return Python.getInstance().getModule("loader")
    }

    private fun dataDir(ctx: Context) = ctx.applicationContext.filesDir.absolutePath

    fun appBuild(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    fun engineNote(ctx: Context): String =
        runCatching { engine(ctx); loader(ctx).callAttr("note").toString() }.getOrDefault("unavailable")

    private fun isTelegramUrl(url: String): Boolean = runCatching {
        val host = android.net.Uri.parse(url).host?.lowercase()
        host == "t.me" || host == "www.t.me" || host == "telegram.me" || host == "www.telegram.me"
    }.getOrDefault(false)

    private fun telegramModule(ctx: Context): com.chaquo.python.PyObject {
        engine(ctx) // Starts Chaquopy before loading the optional Telegram module.
        return Python.getInstance().getModule("telegram_engine")
    }

    private fun hasTelegramSession(ctx: Context): Boolean =
        !TelegramVault.get(ctx, "session").isNullOrBlank()

    fun info(ctx: Context, url: String): JSONObject {
        if (isTelegramUrl(url) && hasTelegramSession(ctx)) {
            val telegramResult = runCatching {
                JSONObject(telegramModule(ctx).callAttr(
                    "info_json", url,
                    TelegramVault.get(ctx, "api_id") ?: "",
                    TelegramVault.get(ctx, "api_hash") ?: "",
                    TelegramVault.get(ctx, "session") ?: ""
                ).toString())
            }.getOrNull()
            if (telegramResult?.optBoolean("ok") == true) return telegramResult
            // Public Telegram posts may still be downloadable through the public embed extractor
            // if the optional MTProto session is expired or the account has not completed login.
        }
        return repairing(ctx) { JSONObject(engine(ctx).callAttr("info", url).toString()) }
    }

    fun download(
        ctx: Context, url: String, optionId: String, outDir: String, cb: ProgressCallback,
    ): JSONObject {
        if (isTelegramUrl(url) && hasTelegramSession(ctx)) {
            val telegramResult = runCatching {
                JSONObject(telegramModule(ctx).callAttr(
                    "download_json", url, optionId, outDir, cb,
                    TelegramVault.get(ctx, "api_id") ?: "",
                    TelegramVault.get(ctx, "api_hash") ?: "",
                    TelegramVault.get(ctx, "session") ?: ""
                ).toString())
            }.getOrNull()
            if (telegramResult != null && (
                telegramResult.optBoolean("ok") ||
                    telegramResult.optString("code") == "canceled" ||
                    telegramResult.optString("code") == "integrity" ||
                    telegramResult.optString("code") == "network"
            )) {
                return telegramResult
            }
            // Try the public embed extractor as a fallback; private posts still fail unless
            // the connected account is allowed to view them.
        }
        return repairing(ctx) {
            JSONObject(engine(ctx).callAttr("download", url, optionId, outDir, cb).toString())
        }
    }

    fun telegramSendCode(ctx: Context, apiId: String, apiHash: String, phone: String): JSONObject =
        JSONObject(telegramModule(ctx).callAttr(
            "send_code_json", apiId, apiHash, phone, TelegramVault.get(ctx, "session") ?: ""
        ).toString())

    fun telegramSignInCode(ctx: Context, code: String): JSONObject =
        JSONObject(telegramModule(ctx).callAttr(
            "sign_in_code_json",
            TelegramVault.get(ctx, "api_id") ?: "",
            TelegramVault.get(ctx, "api_hash") ?: "",
            TelegramVault.get(ctx, "phone") ?: "",
            code,
            TelegramVault.get(ctx, "phone_code_hash") ?: "",
            TelegramVault.get(ctx, "session") ?: ""
        ).toString())

    fun telegramSignInPassword(ctx: Context, password: String): JSONObject =
        JSONObject(telegramModule(ctx).callAttr(
            "sign_in_password_json",
            TelegramVault.get(ctx, "api_id") ?: "",
            TelegramVault.get(ctx, "api_hash") ?: "",
            password,
            TelegramVault.get(ctx, "session") ?: ""
        ).toString())

    fun telegramStatus(ctx: Context): JSONObject {
        val session = TelegramVault.get(ctx, "session") ?: return JSONObject().put("ok", true).put("authorized", false)
        val result = runCatching {
            JSONObject(telegramModule(ctx).callAttr(
                "status_json",
                TelegramVault.get(ctx, "api_id") ?: "",
                TelegramVault.get(ctx, "api_hash") ?: "",
                session
            ).toString())
        }.getOrNull()
        // Preserve the local disconnect control when Telegram is temporarily offline.
        return if (result == null || !result.optBoolean("ok")) {
            JSONObject().put("ok", true).put("authorized", true).put("name", "Telegram").put("unverified", true)
        } else result
    }

    fun telegramLogout(ctx: Context): JSONObject {
        val session = TelegramVault.get(ctx, "session")
        val remoteRevoked = if (session.isNullOrBlank()) true else runCatching {
            JSONObject(telegramModule(ctx).callAttr(
                "logout_json",
                TelegramVault.get(ctx, "api_id") ?: "",
                TelegramVault.get(ctx, "api_hash") ?: "",
                session
            ).toString()).optBoolean("ok")
        }.getOrDefault(false)
        // Always remove local credentials, even offline. If Telegram could not be reached,
        // the user can revoke the remaining remote session from Telegram's Active Sessions.
        TelegramVault.clear(ctx)
        return JSONObject().put("ok", true).put("remoteRevoked", remoteRevoked)
    }

    // A signed engine update older than these functions answers with an error instead of crashing the call.
    private fun guarded(block: () -> JSONObject): JSONObject = try {
        block()
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("code", "unsupported").put("message", e.javaClass.simpleName)
    }

    fun subtitles(ctx: Context, url: String): JSONObject = guarded {
        repairing(ctx) { JSONObject(engine(ctx).callAttr("subtitles", url).toString()) }
    }

    fun subtitle(ctx: Context, url: String, lang: String, auto: Boolean): JSONObject = guarded {
        repairing(ctx) { JSONObject(engine(ctx).callAttr("subtitle", url, lang, auto).toString()) }
    }

    fun update(ctx: Context): JSONObject = JSONObject(engine(ctx).callAttr("update").toString())

    fun version(ctx: Context): String =
        runCatching { JSONObject(engine(ctx).callAttr("version").toString()).optString("version", "?") }.getOrDefault("unavailable")

    // A site changing its pages is the usual reason extraction breaks; a newer yt-dlp normally fixes it.
    private fun repairing(ctx: Context, call: () -> JSONObject): JSONObject {
        val first = call()
        if (BuildConfig.STORE || first.optBoolean("ok") || first.optString("code") != "extractor") return first
        val updated = runCatching { update(ctx) }.getOrElse { return first }
        if (!updated.optBoolean("ok") || !updated.optBoolean("updated")) return first
        stamp(ctx)
        return call()
    }

    fun maybeUpdate(ctx: Context) {
        if (BuildConfig.STORE) return
        val prefs = ctx.getSharedPreferences("engine", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("last_check", 0L) < DAY_MS) return
        val res = runCatching { update(ctx) }.getOrNull() ?: return
        // Our own extraction logic also updates itself from the signed release, without a new APK.
        runCatching { engine(ctx); loader(ctx).callAttr("update", dataDir(ctx), appBuild(ctx)) }
        if (res.optBoolean("ok")) stamp(ctx)
    }

    private fun stamp(ctx: Context) {
        ctx.getSharedPreferences("engine", Context.MODE_PRIVATE).edit()
            .putLong("last_check", System.currentTimeMillis()).apply()
    }
}
