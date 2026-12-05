package app.tahmeel

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object EngineUpdateNotifications {
    const val EXTRA_OPEN_ENGINE_UPDATES = "app.tahmeel.OPEN_ENGINE_UPDATES"
    private const val CHANNEL_ID = "engine_updates"
    private const val NOTIFICATION_ID = 7302

    fun showAvailable(context: Context, version: String) {
        if (BuildConfig.STORE) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "تحديثات محركات التحميل", NotificationManager.IMPORTANCE_DEFAULT)
        )

        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_ENGINE_UPDATES, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val versionLabel = version.ifBlank { "جديد" }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("تحديث محرك التحميل متاح")
            .setContentText("يتوفر yt-dlp $versionLabel. اضغط لفتح صفحة تحديث المحركات.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "يتوفر إصدار جديد من محرك yt-dlp ($versionLabel). اضغط هنا لمراجعته وتحديثه."
                )
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    fun clear(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }
}
