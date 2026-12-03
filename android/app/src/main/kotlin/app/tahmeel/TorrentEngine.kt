package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.InfoHash
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * On-device BitTorrent adapter. The current queue row represents one saved item,
 * so the engine downloads the largest playable audio/video file from each torrent.
 */
object TorrentEngine {
    private const val METADATA_TIMEOUT_SECONDS = 120
    private const val DOWNLOAD_TIMEOUT_MS = 6L * 60L * 60L * 1000L
    private const val POLL_MS = 1000L
    private const val MAX_TORRENT_BYTES = 16L * 1024L * 1024L
    private val videoExt = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts")
    private val audioExt = setOf("m4a", "mp3", "aac", "flac", "wav", "ogg", "opus")

    fun accepts(source: String): Boolean {
        val value = source.trim()
        return value.startsWith("magnet:?", ignoreCase = true) ||
            (value.startsWith("https://", true) || value.startsWith("http://", true)) &&
            value.substringBefore('?').substringBefore('#').endsWith(".torrent", ignoreCase = true)
    }

    fun info(ctx: Context, source: String): JSONObject = try {
        val manager = SessionManager()
        manager.start()
        try {
            val torrent = loadMetadata(ctx, source, manager)
            val selected = selectMedia(torrent)
            val size = torrent.files().fileSize(selected)
            val kind = if (extension(torrent.files().fileName(selected)) in audioExt) "audio" else "video"
            JSONObject()
                .put("ok", true)
                .put("type", "single")
                .put("title", torrent.name().ifBlank { "Torrent download" })
                .put("site", "BitTorrent")
                .put("thumbnail", JSONObject.NULL)
                .put("duration", JSONObject.NULL)
                .put("uploader", "BitTorrent")
                .put("options", JSONArray().put(
                    JSONObject()
                        .put("id", "torrent")
                        .put("kind", kind)
                        .put("quality", 0)
                        .put("label", "Torrent")
                        .put("size", size)
                ))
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
        return try {
            require(optionId == "torrent") { "خيار تنزيل التورنت غير معروف" }
            val manager = SessionManager()
            manager.start()
            val root = File(outDir).canonicalFile.apply { mkdirs() }
            var downloadedTorrentFile: File? = null
            try {
                val params = if (isMagnet(source)) {
                    val parseError = error_code()
                    val parsed = libtorrent.parse_magnet_uri(source, parseError)
                    require(parseError.value() == 0) {
                        parseError.message().ifBlank { "رابط Magnet غير صالح" }
                    }
                } else {
                    downloadedTorrentFile = fetchTorrentFile(ctx, source)
                    libtorrent.load_torrent_file(downloadedTorrentFile!!.absolutePath)
                }
                val infoHash = InfoHash(params.getInfo_hashes()).best
                val torrentInfo = if (isMagnet(source)) null else TorrentInfo(params.ti_ptr())
                if (torrentInfo != null) require(torrentInfo.isValid()) { "ملف التورنت لا يحتوي على بيانات صالحة" }

                if (isMagnet(source)) {
                    manager.download(source, root, torrent_flags_t())
                } else {
                    params.setSave_path(root.absolutePath)
                    manager.swig().async_add_torrent(params)
                }

                val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
                var handle: TorrentHandle? = manager.find(infoHash)
                var selectedPath: File? = null
                var selectedName = "torrent"
                var lastPercent = -1.0

                while (System.currentTimeMillis() < deadline) {
                    if (progress.onProgress(-1.0, 0.0)) {
                        handle?.let { if (it.isValid) it.pause() }
                        return JSONObject().put("ok", false).put("code", "canceled").put("message", "canceled")
                    }
                    if (handle == null || !handle.isValid) handle = manager.find(infoHash)
                    val current = handle
                    if (current != null && current.isValid) {
                        val torrent = current.torrentFile()
                        if (torrent != null && torrent.isValid && selectedPath == null) {
                            val index = selectMedia(torrent)
                            val storage = torrent.files()
                            selectedName = storage.fileName(index)
                            val priorities = Priority.array(Priority.IGNORE, storage.numFiles())
                            priorities[index] = Priority.DEFAULT
                            current.prioritizeFiles(priorities)
                            selectedPath = File(storage.filePath(index, root.absolutePath)).canonicalFile
                            val rootPrefix = root.path + File.separator
                            require(selectedPath!!.path.startsWith(rootPrefix)) {
                                "مسار ملف التورنت خارج مجلد التنزيل"
                            }
                        }
                        val status = current.status(true)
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
                                current.pause()
                                return JSONObject().put("ok", false).put("code", "canceled").put("message", "canceled")
                            }
                        }
                        if (status.isFinished()) {
                            val file = selectedPath ?: error("لم يتم تحديد ملف وسائط داخل التورنت")
                            require(file.isFile && file.length() > 0L) {
                                "انتهى التورنت لكن الملف لم يظهر في مجلد التنزيل"
                            }
                            return JSONObject()
                                .put("ok", true)
                                .put("files", JSONArray().put(file.absolutePath))
                                .put("title", selectedName.substringBeforeLast('.', selectedName))
                                .put("audio_only", extension(selectedName) in audioExt)
                        }
                    }
                    Thread.sleep(POLL_MS)
                }
                error("انتهت مهلة تنزيل التورنت")
            } finally {
                downloadedTorrentFile?.delete()
                manager.stop()
            }
        } catch (e: Exception) {
            JSONObject().put("ok", false)
                .put("code", if (safeMessage(e).contains("timeout", true) || safeMessage(e).contains("مهلة")) "network" else "torrent")
                .put("message", safeMessage(e))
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
        val file = fetchTorrentFile(ctx, source)
        return try {
            val params = libtorrent.load_torrent_file(file.absolutePath)
            TorrentInfo(params.ti_ptr()).also {
                require(it.isValid()) { "ملف التورنت لا يحتوي على بيانات صالحة" }
            }
        } finally {
            file.delete()
        }
    }

    private fun fetchTorrentFile(ctx: Context, source: String): File {
        val url = URL(source)
        require(url.protocol == "http" || url.protocol == "https") { "مصدر ملف التورنت يجب أن يكون HTTP أو HTTPS" }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
        }
        val target = File(ctx.cacheDir, "torrent-" + System.nanoTime() + ".torrent")
        try {
            connection.connect()
            require(connection.responseCode in 200..299) {
                "تعذر تنزيل ملف التورنت: HTTP " + connection.responseCode
            }
            val length = connection.contentLengthLong
            require(length <= 0L || length <= MAX_TORRENT_BYTES) { "ملف التورنت أكبر من الحد المسموح" }
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= MAX_TORRENT_BYTES) { "ملف التورنت أكبر من الحد المسموح" }
                        output.write(buffer, 0, read)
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

    private fun isMagnet(source: String): Boolean = source.trim().startsWith("magnet:?", ignoreCase = true)

    private fun selectMedia(info: TorrentInfo): Int {
        val storage = info.files()
        val candidates = (0 until storage.numFiles())
            .filter { !storage.padFileAt(it) && storage.fileSize(it) > 0L }
            .filter { extension(storage.fileName(it)) in videoExt || extension(storage.fileName(it)) in audioExt }
        require(candidates.isNotEmpty()) { "التورنت لا يحتوي على ملف صوت أو فيديو معروف" }
        return candidates.maxByOrNull { storage.fileSize(it) }!!
    }

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    private fun safeMessage(error: Throwable): String =
        (error.message ?: error.javaClass.simpleName).replace(Regex("https?://\\S+"), "<link>").take(300)
}
