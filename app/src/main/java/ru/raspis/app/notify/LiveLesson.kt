package ru.raspis.app.notify

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import ru.raspis.app.R
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.data.Slot
import ru.raspis.app.data.fmtTime
import ru.raspis.app.ui.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * «Живое» уведомление в учебное время: текущий урок / следующий, кабинет и отсчёт до звонка.
 * Видно на экране блокировки, в строке состояния; на Android 16 (One UI 8) — как Live Update / Now Bar.
 * Обновляется только на звонках (будильник), отсчёт идёт сам — батарею не тратит.
 */
object LiveLesson {
    private const val CHANNEL = "live"
    private const val ID = 4
    private const val LEAD_MIN = 45 // показывать за 45 минут до первого урока

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Текущий урок", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Урок, кабинет и отсчёт до звонка на экране блокировки"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 500, Intent(ctx, LiveReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun at(d: LocalDate, minute: Int) = d.atStartOfDay().plusMinutes(minute.toLong())

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        am.cancel(pending(ctx))
        val data = Repo.get(ctx)
        if (!data.liveEnabled) { nm.cancel(ID); return }

        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        val slots = DayLogic.slotsFor(data, today)

        val inWindow = slots.isNotEmpty() && minute >= slots.first().bell.start - LEAD_MIN && minute < slots.last().bell.end
        val nextAt: LocalDateTime = if (inWindow) {
            post(ctx, slots, now)
            // следующий звонок: ближайшее начало или конец урока
            val b = slots.flatMap { listOf(it.bell.start, it.bell.end) }.filter { it > minute }.minOrNull() ?: slots.last().bell.end
            at(today, b)
        } else {
            nm.cancel(ID)
            if (slots.isNotEmpty() && minute < slots.first().bell.start - LEAD_MIN) at(today, slots.first().bell.start - LEAD_MIN)
            else {
                val d = DayLogic.nextSchoolDay(data, today.plusDays(1)) ?: return
                at(d, DayLogic.slotsFor(data, d).first().bell.start - LEAD_MIN)
            }
        }
        val pi = pending(ctx)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms(nextAt), pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms(nextAt), pi)
    }

    private fun post(ctx: Context, slots: List<Slot>, now: LocalDateTime) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val today = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        val cur = slots.firstOrNull { minute >= it.bell.start && minute < it.bell.end }
        val next = slots.firstOrNull { it.bell.start > minute }

        fun room(s: Slot) = if (s.lesson.room.isBlank()) "" else " · каб. ${s.lesson.room}"
        val title: String
        val text: String
        val until: Int
        val shortText: String
        if (cur != null) {
            title = "${cur.lesson.subject}${room(cur)}"
            until = cur.bell.end
            text = "${cur.no} урок до ${fmtTime(cur.bell.end)}" + (next?.let { " · далее ${it.lesson.subject}${room(it)}" } ?: " · последний урок")
            shortText = "${cur.bell.end - minute} мин"
        } else if (next != null) {
            title = "Далее: ${next.lesson.subject}${room(next)}"
            until = next.bell.start
            text = (if (next == slots.first()) "Первый урок" else "Перемена") + " · начало в ${fmtTime(next.bell.start)}"
            shortText = next.lesson.subject.take(10)
        } else return
        val focus = cur ?: next!!
        val hw = focus.homework?.takeIf { !it.done }?.summary()

        val open = Intent(ctx, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_DATE, today.toString())
            putExtra(MainActivity.EXTRA_LESSON, focus.no)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPi = PendingIntent.getActivity(ctx, 501, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val untilMs = ms(at(today, until))

        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true)
            .setWhen(untilMs)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(contentPi)
            .setTimeoutAfter((untilMs - System.currentTimeMillis() + 5 * 60_000).coerceAtLeast(60_000))
        if (hw != null) b.setStyle(Notification.BigTextStyle().bigText("$text\nДЗ: $hw"))

        if (Build.VERSION.SDK_INT >= 36) {
            // Android 16: Live Update — чип в строке состояния и Now Bar на One UI 8.
            // Ставим флаги через extras: так работает и без compileSdk 36.1.
            if (hw == null) b.setStyle(Notification.BigTextStyle().bigText(text))
            b.addExtras(android.os.Bundle().apply {
                putBoolean("android.requestPromotedOngoing", true)
                putString("android.shortCriticalText", shortText)
            })
        }
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(ID, b.build()) }
    }
}

class LiveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LiveLesson.reschedule(context)
    }
}
