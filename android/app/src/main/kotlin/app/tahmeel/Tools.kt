package app.tahmeel

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Trim, compress, convert and extract audio from a file the user picked. Cutting and audio extraction copy the
 * streams when the container allows it; everything else goes through Media3 Transformer, which uses the
 * phone's hardware codecs. The original file is never touched.
 */
@OptIn(UnstableApi::class)
object Tools {
    class Cancelled : Exception()

    /** Facts about the picked file; sizes in bytes, times in milliseconds. */
    class Info(
        val name: String, val size: Long, val durationMs: Long, val width: Int, val height: Int, val rotation: Int,
        val videoMime: String?, val audioMime: String?,
    ) {
        val hasVideo get() = videoMime != null
        val hasAudio get() = audioMime != null
        /** Height as the viewer sees it, after rotation. */
        val shownHeight get() = if (rotation % 180 == 0) height else width
        /** Average bits per second of the whole file. */
        val bitrate: Long get() = if (durationMs > 0 && size > 0) size * 8000L / durationMs else 0L
    }

    private const val AUDIO_BPS = 128_000
    private const val BUFFER = 8 shl 20
    val busy = AtomicBoolean(false)

    fun info(ctx: Context, uri: Uri): Info {
        var name = "media"
        var size = 0L
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
            }
        }
        var duration = 0L
        var w = 0
        var h = 0
        var rot = 0
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(ctx, uri)
            duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally {
            runCatching { r.release() }
        }
        var video: String? = null
        var audio: String? = null
        val ex = MediaExtractor()
        try {
            ex.setDataSource(ctx, uri, null)
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && video == null) video = mime
                if (mime.startsWith("audio/") && audio == null) audio = mime
            }
        } finally {
            runCatching { ex.release() }
        }
        return Info(name, size, duration, w, h, rot, video, audio)
    }

    /** The three compression levels: how tall the picture may be and the video bitrate aimed for. */
    private fun plan(info: Info, level: String): Pair<Int?, Int> {
        val (cap, target) = when (level) {
            "light" -> 1080 to 4_000_000
            "strong" -> 480 to 800_000
            else -> 720 to 1_800_000
        }
        // Asking for more than the source already has would only make the file bigger.
        val ceiling = if (info.bitrate > 0) (info.bitrate * 0.8).toLong() else Long.MAX_VALUE
        val rate = minOf(target.toLong(), ceiling).coerceAtLeast(250_000L).toInt()
        return (if (info.shownHeight > cap) cap else null) to rate
    }

    private fun estimate(info: Info, level: String): Long =
        (plan(info, level).second + AUDIO_BPS.toLong()) * info.durationMs / 8000L

    fun describe(info: Info): JSONObject = JSONObject()
        .put("name", info.name).put("size", info.size).put("durationMs", info.durationMs)
        .put("width", info.width).put("height", info.shownHeight)
        .put("hasVideo", info.hasVideo).put("hasAudio", info.hasAudio)
        .put("audioIsAac", info.audioMime == "audio/mp4a-latm")
        .put("estimates", JSONObject().apply {
            if (info.hasVideo) for (level in listOf("light", "medium", "strong")) put(level, estimate(info, level))
        })

    private fun safeName(raw: String, fallback: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(80)
            .removeSuffix(".mp4").removeSuffix(".m4a").trim().ifBlank { fallback }

    /** Runs one operation and saves the result next to the downloads. Never throws; the answer is JSON. */
    fun run(ctx: Context, args: Map<*, *>, cancel: AtomicBoolean, progress: (Int) -> Unit): JSONObject {
        if (!busy.compareAndSet(false, true)) return fail("busy", "another operation is running")
        val dir = File(ctx.cacheDir, "tools").apply { mkdirs() }
        var tmp: File? = null
        try {
            val op = args["op"] as String
            if (op == "remoteTrim") {
                val raw = args["uri"] as? String ?: return fail("url", "missing source URL")
                val uri = Uri.parse(raw)
                if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
                    return fail("url", "only direct HTTP(S) video links can be clipped")
                }
                val start = (args["startMs"] as? Number)?.toLong() ?: return fail("range", "missing start time")
                val end = (args["endMs"] as? Number)?.toLong() ?: return fail("range", "missing end time")
                if (start < 0L || end <= start) return fail("range", "invalid clip range")
                tmp = File(dir, "remote_clip_${System.nanoTime()}.mp4")
                val out = tmp
                transform(ctx, uri, out, cancel, progress, clip = start to end, audioBps = AUDIO_BPS)
                if (!out.isFile || out.length() <= 0L) return fail("output", "clip export produced no file")
                val stem = safeName(args["name"] as? String ?: "video", "video")
                val name = "${stem}_clip.mp4"
                val saved = MediaSaver.save(ctx, out, name, "video/mp4")
                progress(100)
                return JSONObject().put("ok", true).put("name", name).put("uri", saved.toString())
                    .put("size", out.length()).put("startMs", start).put("endMs", end)
            }
            val uri = Uri.parse(args["uri"] as String)
            val info = info(ctx, uri)
            val stem = info.name.substringBeforeLast('.', info.name)
            val extra = JSONObject()
            val audioOut = op == "audio" || (op == "trim" && !info.hasVideo)
            val ext = if (audioOut) "m4a" else "mp4"
            tmp = File(dir, "job_${System.nanoTime()}.$ext")
            val out = tmp
            when (op) {
                "trim" -> {
                    val start = (args["startMs"] as Number).toLong()
                    val end = (args["endMs"] as Number).toLong()
                    if (start < 0 || end <= start || (info.durationMs > 0 && start >= info.durationMs)) return fail("range", "bad range")
                    val stop = if (info.durationMs > 0) minOf(end, info.durationMs) else end
                    var copied = false
                    if (args["exact"] != true) {
                        try {
                            extra.put("actualStartMs", trimCopy(ctx, uri, start * 1000, stop * 1000, out, cancel, progress) / 1000)
                            copied = true
                        } catch (e: Cancelled) {
                            throw e
                        } catch (e: Throwable) {
                            // The container or codec cannot be copied into MP4; cut with a re-encode instead.
                            out.delete()
                        }
                    }
                    if (!copied) {
                        transform(ctx, uri, out, cancel, progress, clip = start to stop, audioOnly = audioOut,
                            audioBps = if (audioOut) AUDIO_BPS else null)
                        extra.put("reencoded", true)
                    }
                }
                "compress" -> {
                    if (!info.hasVideo) return fail("novideo", "no video track")
                    val (cap, rate) = plan(info, args["level"] as? String ?: "medium")
                    transform(ctx, uri, out, cancel, progress, heightCap = cap, videoBps = rate, audioBps = AUDIO_BPS)
                }
                "convert" -> {
                    if (!info.hasVideo) return fail("novideo", "no video track")
                    val rate = if (info.bitrate > 0) minOf(info.bitrate * 9 / 10, 12_000_000L).toInt() else 6_000_000
                    transform(ctx, uri, out, cancel, progress, videoBps = rate.coerceAtLeast(500_000), audioBps = AUDIO_BPS)
                }
                "audio" -> {
                    if (!info.hasAudio) return fail("noaudio", "no audio track")
                    val kbps = (args["kbps"] as? Number)?.toInt() ?: 0
                    if (kbps == 0 && info.audioMime == "audio/mp4a-latm") {
                        copyAudio(ctx, uri, out, info.durationMs, cancel, progress)
                    } else {
                        transform(ctx, uri, out, cancel, progress, audioOnly = true,
                            audioBps = (if (kbps > 0) kbps else 192) * 1000)
                    }
                }
                else -> return fail("unknown", "unknown operation")
            }
            if (cancel.get()) throw Cancelled()
            val suffix = when (op) { "trim" -> "_clip"; "compress" -> "_small"; "audio" -> "_audio"; else -> "_mp4" }
            val name = safeName(args["name"] as? String ?: "", stem + suffix) + "." + ext
            val mime = if (audioOut) "audio/mp4" else "video/mp4"
            val uriOut = MediaSaver.save(ctx, out, name, mime)
            return JSONObject(extra.toString()).put("ok", true).put("name", name).put("uri", uriOut.toString())
                .put("size", out.length()).put("inputSize", info.size)
        } catch (e: Cancelled) {
            return fail("canceled", "canceled")
        } catch (e: java.io.IOException) {
            return fail("save", scrub(e.toString()))
        } catch (e: Throwable) {
            return fail("failed", scrub(e.toString()))
        } finally {
            tmp?.delete()
            busy.set(false)
        }
    }

    private fun fail(code: String, message: String) =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    private fun scrub(text: String) =
        text.replace(Regex("(content|file|https?)://\\S+"), "<link>").replace(Regex("/(?:data|storage|sdcard)/\\S+"), "<path>").take(300)

    /**
     * Copies the samples between [startUs] and [endUs] into a new MP4 without re-encoding. A video can only start on a
     * key frame, so the cut starts at the key frame at or before [startUs]; that real start time is returned.
     */
    private fun trimCopy(
        ctx: Context, uri: Uri, startUs: Long, endUs: Long, out: File, cancel: AtomicBoolean, progress: (Int) -> Unit,
    ): Long {
        // A throwaway extractor finds the key frame; the main one then reads every track from there.
        var base = startUs
        val finder = MediaExtractor()
        try {
            finder.setDataSource(ctx, uri, null)
            val v = (0 until finder.trackCount).firstOrNull {
                finder.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            if (v != null) {
                finder.selectTrack(v)
                finder.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                if (finder.sampleTime >= 0) base = finder.sampleTime
            }
        } finally {
            runCatching { finder.release() }
        }
        val ex = MediaExtractor()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            ex.setDataSource(ctx, uri, null)
            val tracks = HashMap<Int, Int>()
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    tracks[i] = muxer.addTrack(ex.getTrackFormat(i))
                    ex.selectTrack(i)
                }
            }
            check(tracks.isNotEmpty()) { "no audio or video track" }
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()?.let { muxer.setOrientationHint(it) }
            } finally {
                runCatching { r.release() }
            }
            ex.seekTo(base, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            muxer.start()
            started = true
            val buf = ByteBuffer.allocate(BUFFER)
            val info = MediaCodec.BufferInfo()
            var written = 0
            val span = (endUs - base).coerceAtLeast(1)
            while (true) {
                if (cancel.get()) throw Cancelled()
                val t = ex.sampleTime
                if (t < 0 || t > endUs) break
                if (t >= base) {
                    buf.clear()
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    info.set(0, n, t - base, ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC)
                    muxer.writeSampleData(tracks.getValue(ex.sampleTrackIndex), buf, info)
                    written++
                }
                ex.advance()
                if (written % 30 == 0) progress(((t - base) * 100 / span).toInt().coerceIn(0, 99))
            }
            check(written > 0) { "nothing to copy in that range" }
        } finally {
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { ex.release() }
        }
        return base
    }

    /** Pulls the AAC track out into an .m4a without re-encoding. */
    private fun copyAudio(ctx: Context, uri: Uri, out: File, durationMs: Long, cancel: AtomicBoolean, progress: (Int) -> Unit) {
        val ex = MediaExtractor()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var started = false
        try {
            ex.setDataSource(ctx, uri, null)
            val a = (0 until ex.trackCount).first {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
            }
            ex.selectTrack(a)
            val track = muxer.addTrack(ex.getTrackFormat(a))
            muxer.start()
            started = true
            val buf = ByteBuffer.allocate(BUFFER)
            val info = MediaCodec.BufferInfo()
            var n = 0
            while (true) {
                if (cancel.get()) throw Cancelled()
                val size = ex.readSampleData(buf, 0)
                if (size < 0) break
                info.set(0, size, ex.sampleTime, ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC)
                muxer.writeSampleData(track, buf, info)
                ex.advance()
                if (++n % 100 == 0 && durationMs > 0) progress((ex.sampleTime / 10 / durationMs).toInt().coerceIn(0, 99))
            }
        } finally {
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { ex.release() }
        }
    }

    /** Re-encodes with Media3 Transformer. It must be driven from one thread with a Looper, so the main one is used. */
    private fun transform(
        ctx: Context, uri: Uri, out: File, cancel: AtomicBoolean, progress: (Int) -> Unit,
        clip: Pair<Long, Long>? = null, heightCap: Int? = null, videoBps: Int? = null,
        audioBps: Int? = null, audioOnly: Boolean = false,
    ) {
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val running = AtomicReference<Transformer?>(null)
        val finished = AtomicBoolean(false)
        main.post {
            try {
                val item = MediaItem.Builder().setUri(uri).apply {
                    if (clip != null) {
                        setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(clip.first).setEndPositionMs(clip.second).build()
                        )
                    }
                }.build()
                val videoEffects = mutableListOf<Effect>()
                if (heightCap != null) videoEffects.add(Presentation.createForHeight(heightCap))
                val edited = EditedMediaItem.Builder(item)
                    .setRemoveVideo(audioOnly)
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()
                val factory = DefaultEncoderFactory.Builder(ctx).apply {
                    if (videoBps != null) setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(videoBps).build())
                    if (audioBps != null) setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(audioBps).build())
                }.build()
                val transformer = Transformer.Builder(ctx)
                    .setLooper(Looper.getMainLooper())
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(factory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            finished.set(true)
                            done.countDown()
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            failure.set(exportException)
                            finished.set(true)
                            done.countDown()
                        }
                    }).build()
                running.set(transformer)
                transformer.start(edited, out.path)
                val holder = ProgressHolder()
                val poll = object : Runnable {
                    override fun run() {
                        if (finished.get()) return
                        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress.coerceIn(0, 99))
                        main.postDelayed(this, 500)
                    }
                }
                main.postDelayed(poll, 500)
            } catch (e: Throwable) {
                failure.set(e)
                finished.set(true)
                done.countDown()
            }
        }
        while (!done.await(250, TimeUnit.MILLISECONDS)) {
            if (cancel.get()) {
                finished.set(true)
                main.post { runCatching { running.get()?.cancel() } }
                throw Cancelled()
            }
        }
        failure.get()?.let { throw it }
    }

    /** Saves SRT text next to the downloads. */
    fun saveText(ctx: Context, text: String, name: String): Uri {
        val dir = File(ctx.cacheDir, "tools").apply { mkdirs() }
        val file = File(dir, "sub_${System.nanoTime()}.srt")
        try {
            file.writeText(text, Charsets.UTF_8)
            return MediaSaver.save(ctx, file, safeName(name, "subtitles") + ".srt", "application/x-subrip")
        } finally {
            file.delete()
        }
    }
}
