package ru.raspis.app.update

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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ru.raspis.app.R
import ru.raspis.app.ui.MainActivity
import java.util.concurrent.TimeUnit

/** Каждые 15 минут (минимум Android; когда есть интернет) смотрит GitHub Releases и присылает «Доступно новое обновление». */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val r = Updater.check(applicationContext)
        if (r is Updater.CheckResult.Available) notify(applicationContext, r.release)
        return Result.success()
    }

    companion object {
        private const val WORK = "update-check"
        private const val CHANNEL = "updates"
        private const val ID = 6

        fun schedule(ctx: Context) {
            createChannel(ctx)
            val req = PeriodicWorkRequestBuilder<UpdateWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        private fun createChannel(ctx: Context) {
            val ch = NotificationChannel(CHANNEL, "Обновления приложения", NotificationManager.IMPORTANCE_DEFAULT)
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }

        /** Уведомляем об одной версии один раз. */
        fun notify(ctx: Context, rel: Updater.Release) {
            val prefs = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)
            if (prefs.getInt("notified_code", 0) >= rel.versionCode) return
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val open = Intent(ctx, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_TAB, "settings")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 601, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_lesson)
                .setContentTitle("Доступно новое обновление")
                .setContentText("${rel.name} — нажми, чтобы установить")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID, n) }
            prefs.edit().putInt("notified_code", rel.versionCode).apply()
        }
    }
}
