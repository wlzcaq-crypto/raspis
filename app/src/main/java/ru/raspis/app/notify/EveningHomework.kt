package ru.raspis.app.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ru.raspis.app.R
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.data.relDay
import ru.raspis.app.ui.MainActivity
import java.time.LocalDateTime
import java.time.ZoneId

/** Вечернее напоминание: на ближайший учебный день есть несделанная домашка. */
object EveningHomework {
    private const val CHANNEL = "homework"

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Домашка на завтра", NotificationManager.IMPORTANCE_DEFAULT)
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 600, Intent(ctx, EveningReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pending(ctx))
        val data = Repo.get(ctx)
        if (!data.eveningHwEnabled) return
        val now = LocalDateTime.now()
        var t = now.toLocalDate().atStartOfDay().plusMinutes(data.eveningHwMinute.toLong())
        if (!t.isAfter(now)) t = t.plusDays(1)
        // неточный будильник: минута-другая роли не играет, батарее легче
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), pending(ctx))
    }

    fun fire(ctx: Context) {
        val data = Repo.get(ctx)
        if (!data.eveningHwEnabled) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val today = LocalDateTime.now().toLocalDate()
        val day = DayLogic.nextSchoolDay(data, today.plusDays(1)) ?: return
        val todo = DayLogic.slotsFor(data, day).mapNotNull { s -> s.homework?.takeIf { !it.done }?.let { s to it } }
        if (todo.isEmpty()) return
        val open = Intent(ctx, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_TAB, "hw")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(ctx, 601, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val lines = todo.joinToString("\n") { (s, h) -> "${s.lesson.subject}: ${h.summary()}" }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle("На ${relDay(day, today)}: ${todo.size} не сделано")
            .setContentText(todo.joinToString(", ") { it.first.lesson.subject })
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(5, n) }
    }
}

class EveningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        EveningHomework.fire(context)
        EveningHomework.reschedule(context)
    }
}
