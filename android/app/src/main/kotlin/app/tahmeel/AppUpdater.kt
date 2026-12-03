package app.tahmeel

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

// Reads the central Dictator manifest and verifies the APK before Android's package installer opens it.
object AppUpdater {
    private const val MANIFEST =
        "https://raw.githubusercontent.com/DictatorEG-coder/Dictator-Updates/main/apps/tahmeel/stable.json"
    private const val APP_KEY = "tahmeel"
    private const val RELEASE_PATH_PREFIX = "/DictatorEG-coder/Dictator-Updates/releases/download/tahmeel-v"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_APK_BYTES = 250L * 1024 * 1024
    private val hashPattern = Regex("^[a-fA-F0-9]{64}$")
    private val versionPattern = Regex("^[0-9]+(?:\\.[0-9]+){1,3}$")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "tahmeel")
        }

    /** Returns null only when the manifest is safe and contains a newer compatible build. */
    private fun validationStatus(json: JSONObject, ctx: Context): String? {
        if (!json.optBoolean("published", false)) return "not_published"
        if (json.optInt("schemaVersion", -1) != 1) return "schema_mismatch"
        if (json.optString("appId") != APP_KEY) return "app_mismatch"
        if (json.optString("packageName") != ctx.packageName) return "package_mismatch"

        val build = json.optLong("versionCode", -1)
        val currentBuild = PyBridge.appBuild(ctx)
        val minimumBuild = json.optLong("minimumSupportedVersionCode", -1)
        val version = json.optString("latestVersion")
        val release = json.optJSONObject("apk") ?: return "missing_apk"
        val size = release.optLong("sizeBytes", -1)
        val hash = release.optString("sha256")
        val apk = Uri.parse(release.optString("url"))

        if (build < 1 || minimumBuild !in 1..build) return "invalid_version_code"
        if (!versionPattern.matches(version)) return "invalid_version"
        if (size !in 1..MAX_APK_BYTES) return "invalid_apk_size"
        if (!hashPattern.matches(hash)) return "invalid_hash"
        if (apk.scheme != "https" || apk.host != "github.com" ||
            !apk.path.orEmpty().startsWith(RELEASE_PATH_PREFIX)) return "invalid_url"
        if (currentBuild < minimumBuild) return "unsupported_build"
        if (build <= currentBuild) return "up_to_date"
        return null
    }

    /** The pending update, if a valid newer version was seen. */
    fun available(ctx: Context): JSONObject? {
        val raw = prefs(ctx).getString("manifest", null) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        return if (validationStatus(json, ctx) == null) json else null
    }

    /** Manual check result keeps connection and manifest failures distinct from an up-to-date result. */
    fun checkStatus(ctx: Context): JSONObject {
        val conn = try {
            open(MANIFEST)
        } catch (e: Exception) {
            return JSONObject().put("status", "network_error").put("detail", e.javaClass.simpleName)
        }
        try {
            val response = try {
                conn.responseCode
            } catch (e: Exception) {
                return JSONObject().put("status", "network_error").put("detail", e.javaClass.simpleName)
            }
            if (response != HttpURLConnection.HTTP_OK) {
                return JSONObject().put("status", "http_error").put("httpCode", response)
            }
            val json = try {
                JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            } catch (e: Exception) {
                return JSONObject().put("status", "invalid_json").put("detail", e.javaClass.simpleName)
            }
            val issue = validationStatus(json, ctx)
            if (issue == "up_to_date") {
                prefs(ctx).edit().putString("manifest", json.toString())
                    .putLong("checked_at", System.currentTimeMillis()).apply()
                return JSONObject().put("status", "up_to_date")
                    .put("version", json.optString("latestVersion"))
            }
            if (issue != null) {
                return JSONObject().put("status", issue)
            }
            prefs(ctx).edit().putString("manifest", json.toString())
                .putLong("checked_at", System.currentTimeMillis()).apply()
            return JSONObject().put("status", "update_available")
                .put("version", json.optString("latestVersion"))
                .put("versionCode", json.optLong("versionCode"))
        } finally {
            conn.disconnect()
        }
    }

    /** Used by installation and the periodic background check; cached valid data remains a fallback. */
    fun check(ctx: Context): JSONObject? {
        val result = runCatching { checkStatus(ctx) }.getOrNull()
        return if (result?.optString("status") == "update_available") available(ctx) else available(ctx)
    }

    /** Downloads, checks size/hash/package/version, then asks Android to install the APK. */
    fun install(ctx: Context): String {
        val update = available(ctx) ?: check(ctx) ?: return "no_update"
        val release = update.getJSONObject("apk")
        val apkUrl = release.getString("url")
        val folder = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val apk = File(folder, "tahmeel-update.apk")
        val temp = File(folder, "tahmeel-update.apk.part")
        val conn = open(apkUrl)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return "download_failed"
            val expectedSize = release.getLong("sizeBytes")
            if (conn.contentLengthLong > 0 && conn.contentLengthLong != expectedSize) return "size_mismatch"
            var count = 0L
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        count += read
                        if (count > MAX_APK_BYTES || count > expectedSize) return "size_mismatch"
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
            if (count != expectedSize) return "size_mismatch"
            val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actualHash.equals(release.getString("sha256"), ignoreCase = true)) return "hash_mismatch"
            if (apk.exists() && !apk.delete()) return "download_failed"
            if (!temp.renameTo(apk)) return "download_failed"
        } catch (e: Exception) {
            Log.w("Tahmeel", "APK update download failed", e)
            return "download_failed"
        } finally {
            conn.disconnect()
            temp.delete()
        }

        val info = ctx.packageManager.getPackageArchiveInfo(apk.absolutePath, 0) ?: return "invalid_apk"
        if (info.packageName != ctx.packageName ||
            info.longVersionCode != update.getLong("versionCode") ||
            info.versionName != update.getString("latestVersion")) return "package_mismatch"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(settings)
            return "permission_required"
        }

        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return "started"
    }

    fun maybeCheck(ctx: Context) {
        if (System.currentTimeMillis() - prefs(ctx).getLong("checked_at", 0) < DAY_MS) return
        runCatching { check(ctx) }.onFailure { Log.w("Tahmeel", "update check failed", it) }
    }
}
