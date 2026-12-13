package app.tahmeel

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.util.Rational
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Local video/audio playback stays inside Tahmeel. The Media3 controller supplies
 * play/pause, seek, duration, and buffering controls without handing the file to
 * another application.
 */
class InternalPlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private var heading: TextView? = null
    private var isVideo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_URI)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        isVideo = intent.getStringExtra(EXTRA_MIME).orEmpty().startsWith("video/")
        if (uri.isNullOrBlank()) {
            finish()
            return
        }

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val titleView = TextView(this).apply {
            text = title.ifBlank { "تحميل" }
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 2
            setPadding(20, 18, 20, 18)
        }
        val view = PlayerView(this).apply {
            useController = true
            controllerAutoShow = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        heading = titleView
        root.addView(titleView)
        root.addView(view)
        setContentView(root)

        player = ExoPlayer.Builder(this).build().also { exo ->
            view.player = exo
            exo.setMediaItem(MediaItem.fromUri(uri))
            exo.prepare()
            exo.playWhenReady = true
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        heading?.visibility = if (isInPictureInPictureMode) android.view.View.GONE else android.view.View.VISIBLE
    }

    override fun onStop() {
        if (!isInPictureInPictureMode) player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "app.tahmeel.player.URI"
        const val EXTRA_TITLE = "app.tahmeel.player.TITLE"
        const val EXTRA_MIME = "app.tahmeel.player.MIME"
    }
}
