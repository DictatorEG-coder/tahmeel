package app.tahmeel

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Build
import android.app.PictureInPictureParams
import android.util.Rational
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture

/**
 * UI for the playback service. The MediaController attaches to the persistent
 * MediaSession so playback survives leaving this Activity.
 */
@UnstableApi
class InternalPlayerActivity : Activity() {
    private var heading: TextView? = null
    private var isVideo = false
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerView: PlayerView? = null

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
        playerView = view
        root.addView(titleView)
        root.addView(view)
        setContentView(root)

        // The service owns the player; the screen only controls it.
        ContextCompat.startForegroundService(
            this,
            TahmeelPlaybackService.intent(this, uri, title)
        )
        val token = SessionToken(this, ComponentName(this, TahmeelPlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync().also { future ->
            future.addListener({
                if (isFinishing || isDestroyed) {
                    MediaController.releaseFuture(future)
                    return@addListener
                }
                try {
                    controller = future.get().also { view.player = it }
                } catch (_: Exception) {
                    finish()
                }
            }, ContextCompat.getMainExecutor(this))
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

    override fun onDestroy() {
        playerView?.player = null
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "app.tahmeel.player.URI"
        const val EXTRA_TITLE = "app.tahmeel.player.TITLE"
        const val EXTRA_MIME = "app.tahmeel.player.MIME"
    }
}
