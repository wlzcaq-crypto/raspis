package ru.raspis.app.notify

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import ru.raspis.app.R
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.data.fmtTime
import ru.raspis.app.ui.AppTheme
import ru.raspis.app.ui.GradientText
import ru.raspis.app.ui.LocalMono
import ru.raspis.app.ui.MonoBackground
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Умный будильник: звенит за «сборы и дорога» (+запас) до первого урока.
 * Нет уроков (выходные, каникулы) — молчит. Первый урок позже — будит позже.
 * Звук — будильниковый (USAGE_ALARM), повторяется, пока не нажмёшь «Встаю».
 */
object SmartAlarm {
    const val CHANNEL = "smart_alarm"
    private const val NOTIF_ID = 31
    private const val ACTION_FIRE = "ru.raspis.app.ALARM_FIRE"
    const val ACTION_STOP = "ru.raspis.app.ALARM_STOP"
    const val ACTION_SNOOZE = "ru.raspis.app.ALARM_SNOOZE"

    private fun ms(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun firePi(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 310, Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_FIRE),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun showPi(ctx: Context) = PendingIntent.getActivity(
        ctx, 311, Intent(ctx, ru.raspis.app.ui.MainActivity::class.java).putExtra(ru.raspis.app.ui.MainActivity.EXTRA_TAB, "settings"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Ближайший будильник по расписанию (без «ещё 5 минут»). */
    fun nextTime(ctx: Context, from: LocalDateTime = AppClock.now()): LocalDateTime? {
        val data = Repo.get(ctx)
        if (!data.alarmEnabled) return null
        var d = from.toLocalDate()
        repeat(21) {
            DayLogic.wakeMinute(data, d)?.let { m ->
                val t = d.atStartOfDay().plusMinutes(m.toLong())
                if (t.isAfter(from.plusSeconds(30))) return t
            }
            d = d.plusDays(1)
        }
        return null
    }

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = firePi(ctx)
        am.cancel(pi)
        val t = nextTime(ctx) ?: return
        setAt(ctx, ms(t))
    }

    private fun setAt(ctx: Context, millis: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) am.setAlarmClock(AlarmManager.AlarmClockInfo(millis, showPi(ctx)), firePi(ctx))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, firePi(ctx))
    }

    fun snooze(ctx: Context, minutes: Int = 5) {
        stopRinging(ctx)
        setAt(ctx, System.currentTimeMillis() + minutes * 60_000L)
    }

    fun stopRinging(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID)
    }

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val ch = NotificationChannel(CHANNEL, "Будильник", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Умный будильник по первому уроку"
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 400, 600, 400, 600)
            setBypassDnd(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    /** Что сказать при пробуждении. */
    fun firstLessonText(ctx: Context): String {
        val data = Repo.get(ctx)
        val now = AppClock.now()
        val first = DayLogic.slotsFor(data, now.toLocalDate()).firstOrNull { it.bell.end > now.hour * 60 + now.minute }
            ?: return "Уроков сегодня нет"
        val room = first.lesson.room.takeIf { it.isNotBlank() }?.let { ", каб. $it" } ?: ""
        return "${first.no} урок в ${fmtTime(first.bell.start)} — ${first.lesson.subject}$room"
    }

    fun ring(ctx: Context) {
        channel(ctx)
        val full = PendingIntent.getActivity(
            ctx, 312, Intent(ctx, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(a: String, code: Int) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, AlarmReceiver::class.java).setAction(a),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle("Пора вставать")
            .setContentText(firstLessonText(ctx))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(10 * 60_000L)
            .addAction(0, "Встаю", action(ACTION_STOP, 313))
            .addAction(0, "Ещё 5 минут", action(ACTION_SNOOZE, 314))
            .build()
        n.flags = n.flags or android.app.Notification.FLAG_INSISTENT
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) }
    }

    /** Можно ли показывать будильник на весь экран (Android 14+ спрашивает отдельно). */
    fun canFullScreen(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 34 || ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    fun fullScreenSettings(ctx: Context): Intent =
        Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", android.net.Uri.parse("package:" + ctx.packageName))
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            SmartAlarm.ACTION_STOP -> SmartAlarm.stopRinging(ctx)
            SmartAlarm.ACTION_SNOOZE -> { SmartAlarm.snooze(ctx); return }
            else -> {
                ru.raspis.app.report.BugReport.log(ctx, "Будильник сработал")
                if (Repo.get(ctx).alarmEnabled) SmartAlarm.ring(ctx)
            }
        }
        SmartAlarm.reschedule(ctx)
    }
}

/** Экран будильника поверх блокировки. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        }
        val text = SmartAlarm.firstLessonText(this)
        setContent {
            AppTheme {
                MonoBackground {
                    val m = LocalMono.current
                    Column(
                        Modifier.fillMaxSize().padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Доброе утро", style = MaterialTheme.typography.titleMedium, color = m.dim)
                        val now = AppClock.now()
                        GradientText("%02d:%02d".format(now.hour, now.minute), MaterialTheme.typography.displayLarge.copy(fontSize = 84.sp))
                        Spacer(Modifier.height(12.dp))
                        Text(text, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(48.dp))
                        Button(onClick = { SmartAlarm.stopRinging(this@AlarmActivity); SmartAlarm.reschedule(this@AlarmActivity); finish() }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Text("Встаю", style = MaterialTheme.typography.titleMedium)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            OutlinedButton(onClick = { SmartAlarm.snooze(this@AlarmActivity); finish() }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                                Text("Ещё 5 минут")
                            }
                        }
                    }
                }
            }
        }
    }
}
