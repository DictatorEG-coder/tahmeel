package app.tahmeel

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.InfoHash
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File

/**
 * On-device BitTorrent adapter. It deliberately downloads one playable media file
 * from a torrent because the current download-history row represents one saved item.
 * File selection UI can be added without changing the native session implementation.
 */
object TorrentEngine {
    private const val METADATA_TIMEOUT_SECONDS = 120L
    private const val DOWNLOAD_TIMEOUT_MS = 6L * 60L * 60L * 1000L
    private const val POLL_MS = 1000L
    private const val MAX_TORRENT_BYTES = 2 * 1024 * 1024
    private val videoExt = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "ts")
    private val audioExt = setOf("m4a", "mp3", "aac", "flac", "wav", "ogg", "opus")

    fun accepts(source: String): Boolean = source.trim().startsWith("magnet:?", ignoreCase = true)

    fun info(ctx: Context, source: String): JSONObject = try {
        val manager = SessionManager()
        manager.start()
        try {
            val temp = File(ctx.cacheDir, "torrent-metadata").apply { mkdirs() }
            val bytes = manager.fetchMagnet(source, METADATA_TIMEOUT_SECONDS.toInt(), temp)
                ?: error("تعذر جلب بيانات التورنت من النظراء أو المتتبعات")
            require(bytes.size in 1..MAX_TORRENT_BYTES) { "بيانات التورنت غير صالحة أو أكبر من الحد المسموح" }
            val torrent = TorrentInfo(bytes)
            val selected = selectMedia(torrent)
            val size = torrent.files().fileSize(selected)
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
                        .put("kind", if (extension(torrent.files().fileName(selected)) in audioExt) "audio" else "video")
                        .put("quality", 0)
                        .put("label", "Torrent · \${formatBytes(size)}")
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
        try {
            val parsedError = error_code()
            val parsed = libtorrent.parse_magnet_uri(source, parsedError)
            require(parsedError.value() == 0) { parsedError.message().ifBlank { "رابط Magnet غير صالح" } }
            val hash = InfoHash(parsed.get_info_hashes()).best
            manager.download(source, root, torrent_flags_t())
            val deadline = System.currentTimeMillis() + DOWNLOAD_TIMEOUT_MS
            var handle = manager.find(hash)
            var selectedPath: File? = null
            var selectedName = "torrent"
            var lastPercent = -1.0

            while (System.currentTimeMillis() < deadline) {
                if (progress.onProgress(-1.0, 0.0)) {
                    handle?.let { if (it.isValid) it.pause() }
                    return JSONObject().put("ok", false).put("code", "canceled").put("message", "canceled")
                }
                if (handle == null || !handle.isValid) {
                    handle = manager.find(hash)
                }
                val current = handle
                if (current != null && current.isValid) {
                    val torrent = current.torrentFile()
                    if (torrent != null && torrent.isValid) {
                        if (selectedPath == null) {
                            val index = selectMedia(torrent)
                            val storage = torrent.files()
                            val name = storage.fileName(index)
                            val priorities = Priority.array(Priority.IGNORE, storage.numFiles())
                            priorities[index] = Priority.DEFAULT
                            current.prioritizeFiles(priorities)
                            selectedPath = File(storage.filePath(index, root.absolutePath)).canonicalFile
                            val rootPrefix = root.path + File.separator
                            require(selectedPath!!.path.startsWith(rootPrefix)) { "مسار ملف التورنت خارج مجلد التنزيل" }
                            selectedName = name
                        }
                        val status = current.status(true)
                        val total = status.totalWanted()
                        val done = status.totalWantedDone()
                        val percent = if (total > 0L) (done.toDouble() * 100.0 / total).coerceIn(0.0, 100.0)
                                      else (status.progress().toDouble() * 100.0).coerceIn(0.0, 100.0)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            if (progress.onProgress(percent, status.downloadRate().toDouble())) {
                                current.pause()
                                return JSONObject().put("ok", false).put("code", "canceled").put("message", "canceled")
                            }
                        }
                        if (status.isFinished()) {
                            val file = selectedPath!!
                            require(file.isFile && file.length() > 0L) { "انتهى التورنت لكن الملف لم يظهر في مجلد التنزيل" }
                            return JSONObject()
                                .put("ok", true)
                                .put("files", JSONArray().put(file.absolutePath))
                                .put("title", selectedName.substringBeforeLast('.', selectedName))
                                .put("audio_only", extension(selectedName) in audioExt)
                        }
                    }
                }
                Thread.sleep(POLL_MS)
            }
            error("انتهت مهلة تنزيل التورنت")
        } finally {
            manager.stop()
        }
    } catch (e: Exception) {
        JSONObject().put("ok", false)
            .put("code", if (safeMessage(e).contains("timeout", true) || safeMessage(e).contains("مهلة")) "network" else "torrent")
            .put("message", safeMessage(e))
        }
    }

    private fun selectMedia(info: TorrentInfo): Int {
        val storage = info.files()
        val candidates = (0 until storage.numFiles())
            .filter { !storage.padFileAt(it) && storage.fileSize(it) > 0L }
            .filter { extension(storage.fileName(it)) in videoExt || extension(storage.fileName(it)) in audioExt }
        require(candidates.isNotEmpty()) { "التورنت لا يحتوي على ملف صوت أو فيديو معروف" }
        return candidates.maxByOrNull { storage.fileSize(it) }!!
    }

    private fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    private fun formatBytes(value: Long): String = when {
        value >= 1024L * 1024L * 1024L -> String.format("%.2f GB", value / (1024.0 * 1024.0 * 1024.0))
        value >= 1024L * 1024L -> String.format("%.1f MB", value / (1024.0 * 1024.0))
        value >= 1024L -> String.format("%.0f KB", value / 1024.0)
        else -> "$value B"
    }

    private fun safeMessage(error: Throwable): String =
        (error.message ?: error.javaClass.simpleName).replace(Regex("https?://\\S+"), "<link>").take(300)
}
