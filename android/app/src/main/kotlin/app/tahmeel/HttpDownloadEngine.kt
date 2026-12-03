package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale

/** Resumable downloader for ordinary HTTP(S) media files. Manifests stay with yt-dlp. */
object HttpDownloadEngine {
    private val video = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
    private val image = setOf("jpg", "jpeg", "png", "webp", "gif")
    private val known = video + audio + image

    fun accepts(source: String): Boolean {
        val uri = runCatching { URL(source.trim()) }.getOrNull() ?: return false
        if (uri.protocol != "http" && uri.protocol != "https") return false
        val ext = uri.path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in known
    }

    fun info(source: String): JSONObject {
        val url = URL(source)
        val connection = open(url).apply { requestMethod = "HEAD" }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "تعذر فحص الرابط المباشر: HTTP $code" }
            val name = fileName(connection.getHeaderField("Content-Disposition"), url)
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = connection.contentType?.substringBefore(';')?.lowercase(Locale.ROOT).orEmpty()
            val kind = when {
                ext in audio || mime.startsWith("audio/") -> "audio"
                ext in image || mime.startsWith("image/") -> "image"
                else -> "video"
            }
            return JSONObject().put("ok", true).put("type", "single")
                .put("title", name.substringBeforeLast('.', name))
                .put("site", "HTTP").put("thumbnail", JSONObject.NULL)
                .put("duration", JSONObject.NULL).put("uploader", "Direct link")
                .put("options", JSONArray().put(JSONObject()
                    .put("id", "http").put("kind", kind).put("quality", 0)
                    .put("label", "Original").put("size", connection.contentLengthLong.takeIf { it >= 0L } ?: JSONObject.NULL)))
        } finally {
            connection.disconnect()
        }
    }

    fun download(
        source: String,
        optionId: String,
        outDir: String,
        progress: ProgressCallback,
    ): JSONObject {
        require(optionId == "http") { "خيار التنزيل المباشر غير معروف" }
        val root = File(outDir).canonicalFile.apply { mkdirs() }
        val initial = URL(source)
        val probe = open(initial).apply { requestMethod = "HEAD" }
        val suggested = try { fileName(probe.getHeaderField("Content-Disposition"), initial) }
        finally { probe.disconnect() }
        val safeName = suggested.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(180)
            .ifBlank { "download.bin" }
        val output = File(root, safeName).canonicalFile
        require(output.parentFile == root) { "اسم الملف غير صالح" }
        val partial = File(root, "$safeName.part")
        val offset = if (partial.isFile) partial.length() else 0L
        val connection = open(initial).apply {
            if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
        }
        try {
            val code = connection.responseCode
            require(code == 200 || code == 206) { "فشل التنزيل المباشر: HTTP $code" }
            val append = offset > 0L && code == 206
            val total = if (code == 206) {
                connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
            } else connection.contentLengthLong.takeIf { it >= 0L }
            if (!append && partial.exists()) partial.delete()
            var downloaded = if (append) offset else 0L
            var lastAt = System.nanoTime()
            var lastBytes = downloaded
            connection.inputStream.use { input ->
                partial.outputStream().buffered().use { outputStream ->
                    if (append) {
                        // outputStream is append-only only when opened through FileOutputStream below.
                    }
                }
            }
            // Stream with explicit append/truncate mode.
            connection.inputStream.use { input ->
                java.io.FileOutputStream(partial, append).buffered().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (progress.onProgress(
                                if (total != null && total > 0L) downloaded * 100.0 / total else 0.0,
                                0.0
                            )) return canceled()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        downloaded += count
                        val now = System.nanoTime()
                        val elapsed = (now - lastAt).coerceAtLeast(1L) / 1_000_000_000.0
                        val speed = (downloaded - lastBytes) / elapsed
                        lastAt = now
                        lastBytes = downloaded
                        val percent = if (total != null && total > 0L) {
                            (downloaded * 100.0 / total).coerceIn(0.0, 100.0)
                        } else 0.0
                        if (progress.onProgress(percent, speed)) return canceled()
                    }
                    out.flush()
                }
            }
            require(partial.isFile && partial.length() > 0L) { "الرابط لم يرجع ملفًا" }
            if (total != null) require(partial.length() == total) { "الملف غير مكتمل؛ أعد المحاولة لاستكماله" }
            if (output.exists()) output.delete()
            require(partial.renameTo(output)) { "تعذر حفظ الملف بعد اكتمال التنزيل" }
            val ext = output.extension.lowercase(Locale.ROOT)
            return JSONObject().put("ok", true).put("files", JSONArray().put(output.absolutePath))
                .put("title", output.nameWithoutExtension).put("audio_only", ext in audio)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: URL) = (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Tahmeel/1.0 (Android)")
        setRequestProperty("Accept", "*/*")
    }

    private fun fileName(disposition: String?, url: URL): String {
        val encoded = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
            .find(disposition.orEmpty())?.groupValues?.get(1)
        val plain = Regex("filename=\"?([^\";]+)", RegexOption.IGNORE_CASE)
            .find(disposition.orEmpty())?.groupValues?.get(1)
        val raw = encoded?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            ?: plain ?: url.path.substringAfterLast('/').ifBlank { "download.bin" }
        return raw.substringAfterLast('/').substringAfterLast('\\')
    }

    private fun canceled() = JSONObject().put("ok", false).put("code", "canceled").put("message", "canceled")
}
