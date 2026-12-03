package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.io.RandomAccessFile
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray

/** Resumable downloader for ordinary HTTP(S) media files. Manifests stay with yt-dlp. */
object HttpDownloadEngine {
    private const val SEGMENT_COUNT = 3
    private const val MIN_SEGMENTED_BYTES = 8L * 1024L * 1024L

    private data class Metadata(
        val name: String,
        val size: Long?,
        val acceptsRanges: Boolean,
        val etag: String?,
        val lastModified: String?,
    )

    private class RangeUnsupportedException(message: String) : Exception(message)
    private val video = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "ts")
    private val audio = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus")
    private val documents = setOf("pdf", "epub")
    private val images = setOf("jpg", "jpeg", "png", "webp", "avif", "gif")
    private val archives = setOf("zip", "cbz", "7z", "rar", "tar", "gz", "bz2", "xz")
    private val known = video + audio + documents + images + archives

    fun accepts(source: String): Boolean {
        val uri = runCatching { URL(source.trim()) }.getOrNull() ?: return false
        if (uri.protocol != "http" && uri.protocol != "https") return false
        val ext = uri.path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in known
    }

    fun info(source: String): JSONObject {
        val url = URL(source)
        val metadata = metadata(url)
        val name = metadata.name
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val kind = when {
            ext in audio -> "audio"
            ext in documents -> "document"
            ext in images -> "image"
            ext in archives -> "archive"
            else -> "video"
        }
        return JSONObject().put("ok", true).put("type", "single")
            .put("title", name.substringBeforeLast('.', name))
            .put("site", "HTTP").put("thumbnail", JSONObject.NULL)
            .put("duration", JSONObject.NULL).put("uploader", "Direct link")
            .put("options", JSONArray().put(JSONObject()
                .put("id", "http").put("kind", kind).put("quality", 0)
                .put("label", "Original").put("size", metadata.size ?: JSONObject.NULL)))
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
        val metadata = metadata(initial)
        val suggested = metadata.name
        val safeName = suggested.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(180)
            .ifBlank { "download.bin" }
        val output = File(root, safeName).canonicalFile
        require(output.parentFile == root) { "اسم الملف غير صالح" }
        val partial = File(root, "$safeName.part")
        var segmented = false
        if (!partial.isFile && metadata.acceptsRanges && metadata.size != null && metadata.size >= MIN_SEGMENTED_BYTES) {
            try {
                downloadSegmented(initial, partial, metadata, progress)
                segmented = true
            } catch (_: CancellationException) {
                partial.delete()
                return canceled()
            } catch (_: Exception) {
                // A host may advertise byte ranges but reject or misreport them.
                // Discard the preallocated segmented file and retry through one stream.
                partial.delete()
            }
        }

        if (!segmented) {
            val offset = if (partial.isFile) partial.length() else 0L
            val connection = open(initial).apply {
                if (offset > 0L) {
                    setRequestProperty("Range", "bytes=$offset-")
                    (metadata.etag ?: metadata.lastModified)?.let { setRequestProperty("If-Range", it) }
                }
            }
            try {
                val code = connection.responseCode
                require(code == 200 || code == 206) { "فشل التنزيل المباشر: HTTP $code" }
                val append = offset > 0L && code == 206
                val total = if (code == 206) {
                    connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                } else metadata.size ?: connection.contentLengthLong.takeIf { it >= 0L }
                if (!append && partial.exists()) partial.delete()
                var downloaded = if (append) offset else 0L
                var lastAt = System.nanoTime()
                var lastBytes = downloaded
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
                if (total != null) require(partial.length() == total) { "الملف غير مكتمل؛ أعد المحاولة لاستكماله" }
            } finally {
                connection.disconnect()
            }
        }

        require(partial.isFile && partial.length() > 0L) { "الرابط لم يرجع ملفًا" }
        if (metadata.size != null) require(partial.length() == metadata.size) { "الملف غير مكتمل؛ أعد المحاولة لاستكماله" }
        if (output.exists()) output.delete()
        require(partial.renameTo(output)) { "تعذر حفظ الملف بعد اكتمال التنزيل" }
        val ext = output.extension.lowercase(Locale.ROOT)
        return JSONObject().put("ok", true).put("files", JSONArray().put(output.absolutePath))
            .put("title", output.nameWithoutExtension).put("audio_only", ext in audio)
    }

    private fun metadata(url: URL): Metadata {
        val connection = open(url).apply { requestMethod = "HEAD" }
        return try {
            val code = connection.responseCode
            if (code in 200..299) {
                Metadata(
                    name = fileName(connection.getHeaderField("Content-Disposition"), url),
                    size = connection.contentLengthLong.takeIf { it >= 0L },
                    acceptsRanges = connection.getHeaderField("Accept-Ranges")
                        ?.split(",")?.any { it.trim().equals("bytes", ignoreCase = true) } == true,
                    etag = connection.getHeaderField("ETag"),
                    lastModified = connection.getHeaderField("Last-Modified"),
                )
            } else {
                Metadata(fileName(null, url), null, false, null, null)
            }
        } catch (_: Exception) {
            // Some file hosts reject HEAD even though GET is allowed.
            Metadata(fileName(null, url), null, false, null, null)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Three bounded HTTP byte-range workers. The coordinator alone reports progress
     * to the queue; each worker writes only its own byte interval.
     */
    private fun downloadSegmented(
        url: URL,
        partial: File,
        metadata: Metadata,
        progress: ProgressCallback,
    ) {
        val total = metadata.size ?: throw RangeUnsupportedException("unknown file size")
        RandomAccessFile(partial, "rw").use { it.setLength(total) }
        val stop = AtomicBoolean(false)
        val completed = AtomicLongArray(SEGMENT_COUNT)
        val connections = Collections.synchronizedList(mutableListOf<HttpURLConnection>())
        val executor = Executors.newFixedThreadPool(SEGMENT_COUNT)
        val futures = (0 until SEGMENT_COUNT).map { index ->
            val start = total * index / SEGMENT_COUNT
            val end = total * (index + 1) / SEGMENT_COUNT - 1L
            val expected = end - start + 1L
            executor.submit {
                if (stop.get()) throw CancellationException()
                val connection = open(url).apply {
                    setRequestProperty("Range", "bytes=$start-$end")
                    (metadata.etag ?: metadata.lastModified)?.let { setRequestProperty("If-Range", it) }
                }
                connections.add(connection)
                try {
                    val code = connection.responseCode
                    if (code == 200 || code == 416) {
                        throw RangeUnsupportedException("server did not honor byte ranges")
                    }
                    if (code != 206) throw java.io.IOException("HTTP $code for byte range")
                    val range = Regex("bytes (\\d+)-(\\d+)/(\\d+)", RegexOption.IGNORE_CASE)
                        .matchEntire(connection.getHeaderField("Content-Range").orEmpty())
                        ?: throw RangeUnsupportedException("invalid Content-Range response")
                    if (range.groupValues[1].toLong() != start ||
                        range.groupValues[2].toLong() != end ||
                        range.groupValues[3].toLong() != total
                    ) throw RangeUnsupportedException("server returned a different byte range")

                    RandomAccessFile(partial, "rw").use { file ->
                        file.seek(start)
                        connection.inputStream.use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                if (stop.get()) throw CancellationException()
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (written + count > expected) {
                                    throw RangeUnsupportedException("server sent too many bytes for a range")
                                }
                                file.write(buffer, 0, count)
                                written += count
                                completed.set(index, written)
                            }
                            if (written != expected) throw java.io.IOException("incomplete byte range")
                        }
                    }
                } finally {
                    connection.disconnect()
                    connections.remove(connection)
                }
            }
        }

        var lastAt = System.nanoTime()
        var lastBytes = 0L
        try {
            while (futures.any { !it.isDone }) {
                if (progress.onProgress(0.0, 0.0)) throw CancellationException()
                for (future in futures) {
                    if (future.isDone && !future.isCancelled) {
                        try {
                            future.get()
                        } catch (error: ExecutionException) {
                            throw (error.cause ?: error)
                        }
                    }
                }
                val downloaded = (0 until SEGMENT_COUNT).sumOf { completed.get(it) }
                val now = System.nanoTime()
                val elapsed = (now - lastAt).coerceAtLeast(1L) / 1_000_000_000.0
                val speed = (downloaded - lastBytes) / elapsed
                lastAt = now
                lastBytes = downloaded
                val percent = (downloaded * 100.0 / total).coerceIn(0.0, 99.9)
                if (progress.onProgress(percent, speed)) throw CancellationException()
                Thread.sleep(250)
            }
            futures.forEach { it.get() }
            require(partial.length() == total) { "segmented download is incomplete" }
        } catch (error: Throwable) {
            stop.set(true)
            synchronized(connections) { connections.toList().forEach { runCatching { it.disconnect() } } }
            futures.forEach { it.cancel(true) }
            partial.delete()
            if (error is ExecutionException) throw (error.cause ?: error)
            throw error
        } finally {
            stop.set(true)
            executor.shutdownNow()
            runCatching { executor.awaitTermination(2, TimeUnit.SECONDS) }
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
