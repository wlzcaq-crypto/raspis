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
import kotlinx.coroutines.launch
import ru.raspis.app.R
import ru.raspis.app.data.AppScope
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.data.fmtRange
import ru.raspis.app.ui.MainActivity
import ru.raspis.app.widget.WidgetUpdater
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Напоминание за N минут до урока. Держим запланированным только ближайшее. */
object LessonAlarms {
    const val CHANNEL = "lessons"
    private const val EXTRA_DATE = "date"
    private const val EXTRA_NO = "no"

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Напоминания об уроках", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "За несколько минут до начала урока: предмет и кабинет"
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun pending(ctx: Context, date: LocalDate? = null, no: Int = 0): PendingIntent {
        val i = Intent(ctx, LessonAlarmReceiver::class.java)
        if (date != null) {
            i.putExtra(EXTRA_DATE, date.toString()); i.putExtra(EXTRA_NO, no)
        }
        return PendingIntent.getBroadcast(ctx, 100, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pending(ctx))
        val data = Repo.get(ctx)
        if (!data.notifyEnabled) return

        val now = LocalDateTime.now()
        val lead = data.notifyMinutes.coerceIn(0, 60)
        var d = now.toLocalDate()
        repeat(60) {
            for (s in DayLogic.slotsFor(data, d)) {
                val fire = d.atStartOfDay().plusMinutes((s.bell.start - lead).toLong())
                if (fire.isAfter(now)) {
                    val millis = fire.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val pi = pending(ctx, d, s.no)
                    val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
                    if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
                    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pi)
                    return
                }
            }
            d = d.plusDays(1)
        }
    }

    private fun tickPending(ctx: Context, date: LocalDate, no: Int): PendingIntent {
        val i = Intent(ctx, LessonAlarmReceiver::class.java).setAction("ru.raspis.app.LESSON_TICK")
            .putExtra(EXTRA_DATE, date.toString()).putExtra(EXTRA_NO, no).putExtra("tick", true)
        return PendingIntent.getBroadcast(ctx, 101, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /**
     * Напоминание перед уроком. Одно уведомление, которое обновляется каждую минуту
     * («через 5 мин» → «через 4 мин» …) без повторного звука; секундный отсчёт идёт сам.
     */
    fun show(ctx: Context, date: LocalDate, no: Int, tick: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val data = Repo.get(ctx)
        val slot = DayLogic.slotsFor(data, date).firstOrNull { it.no == no } ?: return
        val startMs = date.atStartOfDay().plusMinutes(slot.bell.start.toLong()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val nowMs = System.currentTimeMillis()
        val leftMin = ((startMs - nowMs + 59_999) / 60_000).toInt()
        if (tick && leftMin <= 0) {
            // урок начался — убираем напоминание (дальше работает «живое» уведомление урока)
            NotificationManagerCompat.from(ctx).cancel(1)
            return
        }
        val room = slot.lesson.room.ifBlank { null }
        val title = if (leftMin <= 0) "Начинается: ${slot.lesson.subject}" else "Через $leftMin ${minWord(leftMin)}: ${slot.lesson.subject}"
        val text = buildString {
            append(if (room != null) "Кабинет $room" else "Урок $no")
            append(" · ").append(fmtRange(slot.bell))
        }
        val hw = slot.homework?.takeIf { !it.done }?.summary()
        val open = Intent(ctx, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_DATE, date.toString())
            putExtra(MainActivity.EXTRA_LESSON, no)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPi = PendingIntent.getActivity(ctx, 200 + no, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (hw != null) "$text\nДЗ: $hw" else text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setSilent(tick)
            .setWhen(startMs)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setAutoCancel(true)
            .setTimeoutAfter((startMs - nowMs + 5 * 60_000L).coerceAtLeast(60_000L))
            .setContentIntent(contentPi)
            .build()
        NotificationManagerCompat.from(ctx).notify(1, n)

        // следующее обновление — на границе минуты до начала урока
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val next = startMs - (leftMin - 1).coerceAtLeast(0) * 60_000L
        if (next > nowMs) {
            val pi = tickPending(ctx, date, no)
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }

    private fun minWord(n: Int): String {
        val m10 = n % 10; val m100 = n % 100
        return when {
            m100 in 11..14 -> "минут"
            m10 == 1 -> "минуту"
            m10 in 2..4 -> "минуты"
            else -> "минут"
        }
    }
}

class LessonAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val date = intent.getStringExtra("date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val no = intent.getIntExtra("no", 0)
        val tick = intent.getBooleanExtra("tick", false)
        if (date != null && no > 0) LessonAlarms.show(context, date, no, tick)
        if (!tick) LessonAlarms.reschedule(context)
    }
}

/** Перезагрузка, обновление приложения, смена времени — всё перепланировать. */
class SystemEventsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LessonAlarms.reschedule(context)
        MuteController.reschedule(context)
        ru.raspis.app.notify.LiveLesson.reschedule(context)
        ru.raspis.app.notify.EveningHomework.reschedule(context)
        ru.raspis.app.notify.SmartAlarm.reschedule(context)
        ru.raspis.app.notify.LessonCalendar.sync(context)
        val pr = goAsync()
        AppScope.launch {
            try { WidgetUpdater.updateNow(context.applicationContext) } finally { pr.finish() }
        }
    }
}
