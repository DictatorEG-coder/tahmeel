package app.tahmeel

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class EngineUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        if (BuildConfig.STORE) return Result.success()
        val result = runCatching { PyBridge.checkUpdate(applicationContext) }.getOrElse {
            return Result.retry()
        }
        if (!result.optBoolean("ok")) return Result.retry()
        applicationContext.getSharedPreferences("engine", Context.MODE_PRIVATE).edit()
            .putLong("last_check", System.currentTimeMillis()).apply()
        if (result.optBoolean("update_available")) {
            EngineUpdateNotifications.showAvailable(applicationContext, result.optString("latest"))
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK = "tahmeel_engine_update_check"

        fun schedule(context: Context) {
            if (BuildConfig.STORE) return
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<EngineUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
