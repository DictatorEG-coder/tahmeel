package app.tahmeel

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

interface ProgressCallback {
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
        module.callAttr(
            "set_data_saver",
            ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("data_saver", false)
        )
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

    /** Public entry points always go through the router so all compatible fallbacks are centralized. */
    fun info(ctx: Context, url: String): JSONObject = EngineRouter.info(ctx, url)

    fun download(ctx: Context, url: String, optionId: String, outDir: String, cb: ProgressCallback): JSONObject =
        EngineRouter.download(ctx, url, optionId, outDir, cb)

    /** Internal yt-dlp adapter used by EngineRouter; never call the router from here. */
    internal fun ytDlpInfo(ctx: Context, url: String): JSONObject =
        repairing { JSONObject(engine(ctx).callAttr("info", url).toString()) }

    internal fun ytDlpDownload(
        ctx: Context,
        url: String,
        optionId: String,
        outDir: String,
        cb: ProgressCallback,
    ): JSONObject = repairing {
        JSONObject(engine(ctx).callAttr("download", url, optionId, outDir, cb).toString())
    }

    /** Optional Streamlink adapter, invoked only for supported live-stream fallback cases. */
    internal fun streamlinkInfo(ctx: Context, url: String): JSONObject = guarded {
        if (!Python.isStarted()) Python.start(AndroidPlatform(ctx.applicationContext))
        JSONObject(Python.getInstance().getModule("streamlink_engine").callAttr("info", url).toString())
    }

    internal fun streamlinkDownload(
        ctx: Context,
        url: String,
        optionId: String,
        outDir: String,
        cb: ProgressCallback,
    ): JSONObject = guarded {
        if (!Python.isStarted()) Python.start(AndroidPlatform(ctx.applicationContext))
        JSONObject(
            Python.getInstance().getModule("streamlink_engine")
                .callAttr("download", url, optionId, outDir, cb).toString()
        )
    }

    private fun guarded(block: () -> JSONObject): JSONObject = try {
        block()
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("code", "unsupported").put("message", e.javaClass.simpleName)
    }

    fun subtitles(ctx: Context, url: String): JSONObject = guarded {
        repairing { JSONObject(engine(ctx).callAttr("subtitles", url).toString()) }
    }

    fun subtitle(ctx: Context, url: String, lang: String, auto: Boolean): JSONObject = guarded {
        repairing { JSONObject(engine(ctx).callAttr("subtitle", url, lang, auto).toString()) }
    }

    fun checkUpdate(ctx: Context): JSONObject = JSONObject(engine(ctx).callAttr("check_update").toString())

    fun update(ctx: Context, progress: ProgressCallback? = null): JSONObject {
        val module = engine(ctx)
        val result = if (progress == null) module.callAttr("update") else module.callAttr("update", progress)
        return JSONObject(result.toString())
    }
    fun version(ctx: Context): String =
        runCatching { JSONObject(engine(ctx).callAttr("version").toString()).optString("version", "?") }.getOrDefault("unavailable")

    private fun repairing(call: () -> JSONObject): JSONObject {
        // Never replace yt-dlp while another download may be using its modules.
        // Updates are checked separately and applied only from the explicit update action.
        return call()
    }

    fun maybeUpdate(ctx: Context) {
        if (BuildConfig.STORE) return
        val prefs = ctx.getSharedPreferences("engine", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("last_check", 0L) < DAY_MS) return
        val res = runCatching { checkUpdate(ctx) }.getOrNull() ?: return
        if (!res.optBoolean("ok")) return
        stamp(ctx)
        if (res.optBoolean("update_available")) {
            EngineUpdateNotifications.showAvailable(ctx, res.optString("latest"))
        }
    }

    private fun stamp(ctx: Context) {
        ctx.getSharedPreferences("engine", Context.MODE_PRIVATE).edit()
            .putLong("last_check", System.currentTimeMillis()).apply()
    }
}
