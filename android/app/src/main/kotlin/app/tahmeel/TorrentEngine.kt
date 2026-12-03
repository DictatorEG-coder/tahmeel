package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI

/**
 * On-device BitTorrent adapter. Torrent metadata is exposed as selectable queue items;
 * each row downloads one selected file and retains the existing single-output contract.
 */
object TorrentEngine {
    private const val METADATA_TIMEOUT_SECONDS = 120
    private const val DOWNLOAD_TIMEOUT_MS = 6L * 60L * 60L * 1000L
    private const val POLL_MS = 1000L
    private const val MAX_TORRENT_BYTES = 16L * 1024L * 1024L
    private val videoExt = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts")
    private val audioExt = setOf("m4a", "mp3", "aac", "flac", "wav", "ogg", "opus")
    private const val MAX_PREVIEW_FILES = 200

    fun accepts(source: String): Boolean {
        val value = source.trim()
        if (localTorrentFile(value) != null) return true
        return value.startsWith("magnet:?", ignoreCase = true) ||
            ((value.startsWith("https://", true) || value.startsWith("http://", true)) &&
                value.substringBefore('?').substringBefore('#').endsWith(".torrent", ignoreCase = true))
    }

    fun info(ctx: Context, source: String): JSONObject = try {
        val manager = SessionManager()
        manager.start()
        manager.startDht()
        try {
            val torrent = loadMetadata(ctx, source, manager)
            val files = torrent.files()
            val options = JSONArray().put(
                JSONObject().put("id", "torrent").put("kind", "file")
                    .put("quality", 0).put("label", "Torrent files")
            )
            val items = JSONArray()
            val selectable = (0 until files.numFiles())
                .filter { !files.padFileAt(it) && files.fileSize(it) > 0L }
            require(selectable.isNotEmpty()) { "التورنت لا يحتوي على ملفات قابلة للتنزيل" }
            // Use the existing playlist picker so the user can select one, several, or all files.
            selectable.take(MAX_PREVIEW_FILES).forEach { index ->
                val name = files.fileName(index)
                val folder = name.substringBeforeLast('/', "").takeIf { it.isNotBlank() }
                items.put(
                    JSONObject().put("url", source).put("title", name)
                        .put("groupTitle", folder ?: "Files")
                        .put("optionId", "torrent:$index")
                        .put("size", files.fileSize(index))
                )
            }
            JSONObject()
                .put("ok", true)
                .put("type", "single")
                .put("title", torrent.name().ifBlank { "Torrent download" })
                .put("site", "BitTorrent · ${selectable.size} files")
                .put("thumbnail", JSONObject.NULL)
                .put("duration", JSONObject.NULL)
                .put("uploader", "BitTorrent")
                .put("file_count", selectable.size)
                .put("preview_count", items.length())
                .put("options", options)
                .put("items", items)
        } finally {
            manager.stop()
        }
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("code", "torrent").put("message", safeMessage(e))
    }

    fun download(
        ctx: Context,
        source: String,
        optionId: String,
        outDir: String,
        progress: ProgressCallback,
    ): JSONObject {
        val manager = SessionManager()
        var temporaryTorrent: File? = null
        var activeHandle: TorrentHandle? = null
        return try {
            require(optionId == "torrent" || optionId.startsWith("torrent:")) { "خيار تنزيل التورنت غير معروف" }
            manager.start()
            manager.startDht()
            val root = File(outDir).canonicalFile.apply { mkdirs() }
            val localTorrent = localTorrentFile(source)
            val torrent = if (isMagnet(source)) {
                val temp = File(ctx.cacheDir, "torrent-metadata").apply { mkdirs() }
                val bytes = manager.fetchMagnet(source, METADATA_TIMEOUT_SECONDS, temp)
                    ?: error("تعذر جلب بيانات التورنت من النظراء أو المتتبعات")
                require(bytes.size.toLong() in 1L..MAX_TORRENT_BYTES) {
                    "بيانات التورنت غير صالحة أو أكبر من الحد المسموح"
                }
                TorrentInfo(bytes)
            } else if (localTorrent != null) {
                TorrentInfo(localTorrent)
            } else {
                temporaryTorrent = fetchTorrentFile(ctx, source)
                TorrentInfo(temporaryTorrent!!)
            }
            require(torrent.isValid) { "ملف التورنت لا يحتوي على بيانات صالحة" }
            val selectedIndex = if (optionId == "torrent") selectMedia(torrent) else {
                val index = optionId.substringAfter("torrent:").toIntOrNull()
                    ?: error("اختيار ملف التورنت غير صالح")
                require(index in 0 until torrent.files().numFiles()) { "ملف التورنت المحدد غير موجود" }
                require(!torrent.files().padFileAt(index) && torrent.files().fileSize(index) > 0L) {
                    "ملف التورنت المحدد غير قابل للتنزيل"
                }
                index
            }
            val storage = torrent.files()
            val selectedName = storage.fileName(selectedIndex)
            val priorities = Priority.array(Priority.IGNORE, storage.numFiles())
            priorities[selectedIndex] = Priority.DEFAULT
            manager.download(torrent, root, null, priorities, null, torrent_flags_t())

            val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
            var lastPercent = -1.0
            while (System.currentTimeMillis() < deadline) {
                if (progress.onProgress(-1.0, 0.0)) {
                    manager.find(torrent.infoHash())?.pause()
                    return canceled()
                }
                val handle = manager.find(torrent.infoHash())
                if (handle != null && handle.isValid) {
                    activeHandle = handle
                    val currentInfo = handle.torrentFile()
                    if (currentInfo != null && currentInfo.isValid) {
                        val currentFiles = currentInfo.files()
                        val expected = File(currentFiles.filePath(selectedIndex, root.absolutePath)).canonicalFile
                        require(expected.path.startsWith(root.path + File.separator)) {
                            "مسار ملف التورنت خارج مجلد التنزيل"
                        }
                    }
                    val status = handle.status(true)
                    val total = status.totalWanted()
                    val done = status.totalWantedDone()
                    val percent = if (total > 0L) {
                        (done.toDouble() * 100.0 / total).coerceIn(0.0, 100.0)
                    } else {
                        (status.progress().toDouble() * 100.0).coerceIn(0.0, 100.0)
                    }
                    if (percent != lastPercent) {
                        lastPercent = percent
                        if (progress.onProgress(percent, status.downloadRate().toDouble())) {
                            handle.pause()
                            return canceled()
                        }
                    }
                    if (status.isFinished()) {
                        val output = File(storage.filePath(selectedIndex, root.absolutePath)).canonicalFile
                        require(output.path.startsWith(root.path + File.separator)) {
                            "مسار ملف التورنت خارج مجلد التنزيل"
                        }
                        require(output.isFile && output.length() > 0L) {
                            "انتهى التورنت لكن الملف لم يظهر في مجلد التنزيل"
                        }
                        return JSONObject().put("ok", true)
                            .put("files", JSONArray().put(output.absolutePath))
                            .put("title", selectedName.substringBeforeLast('.', selectedName))
                            .put("audio_only", extension(selectedName) in audioExt)
                    }
                }
                Thread.sleep(POLL_MS)
            }
            error("انتهت مهلة تنزيل التورنت")
        } catch (e: Exception) {
            val message = safeMessage(e)
            JSONObject().put("ok", false)
                .put("code", if (message.contains("timeout", true) || message.contains("مهلة")) "network" else "torrent")
                .put("message", message)
        } finally {
            activeHandle?.let { runCatching { it.pause() } }
            temporaryTorrent?.delete()
            manager.stop()
        }
    }

    private fun loadMetadata(ctx: Context, source: String, manager: SessionManager): TorrentInfo {
        if (isMagnet(source)) {
            val temp = File(ctx.cacheDir, "torrent-metadata").apply { mkdirs() }
            val bytes = manager.fetchMagnet(source, METADATA_TIMEOUT_SECONDS, temp)
                ?: error("تعذر جلب بيانات التورنت من النظراء أو المتتبعات")
            require(bytes.size.toLong() in 1L..MAX_TORRENT_BYTES) {
                "بيانات التورنت غير صالحة أو أكبر من الحد المسموح"
            }
            return TorrentInfo(bytes)
        }
        localTorrentFile(source)?.let { return TorrentInfo(it) }
        val file = fetchTorrentFile(ctx, source)
        return try { TorrentInfo(file) } finally { file.delete() }
    }

    private fun localTorrentFile(source: String): File? {
        val candidate = if (source.startsWith("file:", ignoreCase = true)) {
            runCatching { File(URI(source)) }.getOrNull()
        } else {
            runCatching { File(source) }.getOrNull()
        } ?: return null
        return runCatching { candidate.canonicalFile }.getOrNull()?.takeIf {
            it.isFile && it.extension.equals("torrent", ignoreCase = true) &&
                it.length() in 1L..MAX_TORRENT_BYTES
        }
    }

    private fun fetchTorrentFile(ctx: Context, source: String): File {
        val url = URL(source)
        require(url.protocol == "http" || url.protocol == "https") {
            "مصدر ملف التورنت يجب أن يكون HTTP أو HTTPS"
        }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Tahmeel/1.0 (Android)")
        }
        val target = File(ctx.cacheDir, "torrent-" + System.nanoTime() + ".torrent")
        try {
            connection.connect()
            require(connection.responseCode in 200..299) {
                "تعذر تنزيل ملف التورنت: HTTP " + connection.responseCode
            }
            val length = connection.contentLengthLong
            require(length <= 0L || length <= MAX_TORRENT_BYTES) {
                "ملف التورنت أكبر من الحد المسموح"
            }
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_TORRENT_BYTES) { "ملف التورنت أكبر من الحد المسموح" }
                        output.write(buffer, 0, count)
                    }
                }
            }
            require(total > 0L) { "ملف التورنت فارغ" }
            return target
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    private fun selectMedia(info: TorrentInfo): Int {
        val files = info.files()
        val candidates = (0 until files.numFiles())
            .filter { !files.padFileAt(it) && files.fileSize(it) > 0L }
            .filter { extension(files.fileName(it)) in videoExt || extension(files.fileName(it)) in audioExt }
        require(candidates.isNotEmpty()) { "التورنت لا يحتوي على ملف صوت أو فيديو معروف" }
        return candidates.maxByOrNull { files.fileSize(it) }!!
    }

    private fun isMagnet(source: String): Boolean =
        source.trim().startsWith("magnet:?", ignoreCase = true)

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    private fun canceled() = JSONObject()
        .put("ok", false).put("code", "canceled").put("message", "canceled")

    private fun safeMessage(error: Throwable): String =
        (error.message ?: error.javaClass.simpleName)
            .replace(Regex("https?://\\S+"), "<link>").take(300)
}
