package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.Locale

/**
 * Chooses a compatible transfer engine and applies bounded fallback.
 *
 * Torrent sources are deliberately isolated: a web URL cannot be converted into
 * a torrent fallback. Watch pages and manifests try yt-dlp first; Streamlink is
 * considered only after unsupported/extractor failures and only for finite streams.
 */
object EngineRouter {
    private val mediaExtensions = setOf(
        "mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts",
        "mp3", "m4a", "aac", "flac", "wav", "ogg", "opus"
    )

    fun info(ctx: Context, source: String): JSONObject {
        if (TorrentEngine.accepts(source)) return TorrentEngine.info(ctx, source)

        if (HttpDownloadEngine.accepts(source)) {
            val direct = runCatching { HttpDownloadEngine.info(source) }
                .getOrElse { failure("network", it) }
            if (direct.optBoolean("ok")) return direct

            // Some hosts reject HEAD/direct probing but still expose a yt-dlp extractor.
            val fallback = PyBridge.ytDlpInfo(ctx, source)
            if (fallback.optBoolean("ok")) return fallback
            val streamlink = streamlinkInfoIfEligible(ctx, source, fallback)
            return if (streamlink.optBoolean("ok")) streamlink else combine(direct, combine(fallback, streamlink))
        }

        // Watch pages are handled by yt-dlp first; Streamlink is a bounded live-stream fallback.
        val primary = PyBridge.ytDlpInfo(ctx, source)
        if (primary.optBoolean("ok")) return primary
        val streamlink = streamlinkInfoIfEligible(ctx, source, primary)
        return if (streamlink.optBoolean("ok")) streamlink else combine(primary, streamlink)
    }

    fun download(
        ctx: Context,
        source: String,
        optionId: String,
        outDir: String,
        callback: ProgressCallback,
    ): JSONObject {
        if (optionId.startsWith("streamlink:")) {
            return PyBridge.streamlinkDownload(ctx, source, optionId, outDir, callback)
        }

        if (TorrentEngine.accepts(source)) {
            return TorrentEngine.download(ctx, source, optionId, outDir, callback)
        }

        if (HttpDownloadEngine.accepts(source)) {
            val direct = runCatching {
                HttpDownloadEngine.download(source, optionId, outDir, callback)
            }.getOrElse { failure("network", it) }

            if (direct.optBoolean("ok") || direct.optString("code") == "canceled") return direct

            // Only retry ordinary media files through yt-dlp. Documents and images
            // have no meaningful quality/format fallback and must keep their error.
            if (!isMediaFile(source)) return direct

            val metadata = PyBridge.ytDlpInfo(ctx, source)
            if (!metadata.optBoolean("ok")) return combine(direct, metadata)

            val wantedKind = directKind(source)
            val options = metadata.optJSONArray("options") ?: JSONArray()
            val selected = chooseCompatibleOption(options, wantedKind)
                ?: return combine(direct, failure("unsupported", null, "لا يوجد تنسيق بديل متوافق"))

            val fallback = PyBridge.ytDlpDownload(ctx, source, selected, outDir, callback)
            if (fallback.optBoolean("ok") || fallback.optString("code") == "canceled") return fallback
            return combine(direct, fallback)
        }

        // Includes regular watch pages and direct HLS/DASH manifests.
        val primary = PyBridge.ytDlpDownload(ctx, source, optionId, outDir, callback)
        if (primary.optBoolean("ok") || primary.optString("code") == "canceled") return primary
        if (!streamlinkEligible(primary)) return primary
        val fallback = PyBridge.streamlinkDownload(ctx, source, optionId, outDir, callback)
        return if (fallback.optBoolean("ok") || fallback.optString("code") == "canceled") fallback
            else combine(primary, fallback)
    }

    private fun streamlinkEligible(result: JSONObject): Boolean =
        result.optString("code") in setOf("unsupported", "extractor")

    private fun streamlinkInfoIfEligible(ctx: Context, source: String, primary: JSONObject): JSONObject =
        if (streamlinkEligible(primary)) PyBridge.streamlinkInfo(ctx, source)
        else failure(primary.optString("code", "unsupported"), null, primary.optString("message"))

    private fun chooseCompatibleOption(options: JSONArray, kind: String): String? {
        var first: String? = null
        for (index in 0 until options.length()) {
            val option = options.optJSONObject(index) ?: continue
            val id = option.optString("id").takeIf { it.isNotBlank() } ?: continue
            if (first == null) first = id
            if (option.optString("kind") == kind) return id
        }
        return first
    }

    private fun isMediaFile(source: String): Boolean {
        val extension = runCatching { URL(source).path.substringAfterLast('.', "").lowercase(Locale.ROOT) }
            .getOrDefault("")
        return extension in mediaExtensions
    }

    private fun directKind(source: String): String {
        val extension = runCatching { URL(source).path.substringAfterLast('.', "").lowercase(Locale.ROOT) }
            .getOrDefault("")
        return if (extension in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")) "audio" else "video"
    }

    private fun combine(first: JSONObject, second: JSONObject): JSONObject {
        val code = when {
            second.optString("code").isNotBlank() -> second.optString("code")
            first.optString("code").isNotBlank() -> first.optString("code")
            else -> "unknown"
        }
        val firstMessage = first.optString("message")
        val secondMessage = second.optString("message")
        return JSONObject()
            .put("ok", false)
            .put("code", code)
            .put("message", listOf(firstMessage, secondMessage).filter { it.isNotBlank() }.joinToString(" · ").take(500))
            .put("diagnostic", "Tried compatible HTTP and extractor fallbacks")
    }

    private fun failure(code: String, error: Throwable?, message: String? = null) = JSONObject()
        .put("ok", false)
        .put("code", code)
        .put("message", (message ?: error?.message ?: "engine unavailable").take(300))
}
