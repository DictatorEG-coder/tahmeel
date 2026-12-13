package app.tahmeel

import android.content.ComponentName
import android.content.Intent
import android.os.IBinder
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Owns local playback independently of the player screen.
 * MediaSessionService publishes the system media notification and keeps audio
 * playing when the Activity is backgrounded or removed from the task.
 */
@UnstableApi
class TahmeelPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        mediaSession = MediaSession.Builder(this, exo).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PLAY_LOCAL) {
            val uri = intent.getStringExtra(EXTRA_URI)
            if (!uri.isNullOrBlank()) {
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "تحميل" }
                val item = MediaItem.Builder()
                    .setUri(uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build()
                player?.apply {
                    setMediaItem(item)
                    prepare()
                    play()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_PLAY_LOCAL = "app.tahmeel.action.PLAY_LOCAL"
        const val EXTRA_URI = "app.tahmeel.playback.URI"
        const val EXTRA_TITLE = "app.tahmeel.playback.TITLE"
        fun intent(context: android.content.Context, uri: String, title: String) =
            Intent(context, TahmeelPlaybackService::class.java)
                .setAction(ACTION_PLAY_LOCAL)
                .putExtra(EXTRA_URI, uri)
                .putExtra(EXTRA_TITLE, title)
    }
}
