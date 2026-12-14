package ru.raspis.app.notify

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import androidx.core.content.edit
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Беззвучный режим на уроках: в начале урока запоминаем режим звонка (звук / вибрация)
 * и выключаем звук, после звонка с урока возвращаем ровно то, что было.
 * Если во время урока режим поменяли вручную — ничего не трогаем.
 */
object MuteController {
    private const val PREFS = "mute"
    private const val K_PREV = "prev"     // режим до урока
    private const val K_SET = "set"       // режим, который поставили мы
    private const val K_UNTIL = "until"   // конец урока, millis
    private const val K_HANDLED = "handled" // урок до этого момента уже обработан (звук не трогали)
    const val ACTION_MUTE = "ru.raspis.app.MUTE"
    const val ACTION_RESTORE = "ru.raspis.app.RESTORE"

    /** Можно ли ставить «Без звука» (на Android 7+ для этого нужен доступ к «Не беспокоить»). */
    fun hasSilentAccess(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun pending(ctx: Context, action: String, until: Long = 0L): PendingIntent {
        val i = Intent(ctx, MuteReceiver::class.java).setAction(action).putExtra(K_UNTIL, until)
        return PendingIntent.getBroadcast(ctx, 400, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun millis(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun setAlarm(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun reschedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        am.cancel(pending(ctx, ACTION_MUTE))
        am.cancel(pending(ctx, ACTION_RESTORE))
        val data = Repo.get(ctx)
        val p = prefs(ctx)
        val now = LocalDateTime.now()
        val nowMs = millis(now)

        if (p.contains(K_PREV)) {
            val until = p.getLong(K_UNTIL, 0L)
            if (!data.muteEnabled || until <= nowMs) restore(ctx)
            else { setAlarm(ctx, until, pending(ctx, ACTION_RESTORE)); return }
        }
        if (!data.muteEnabled) return

        val handled = p.getLong(K_HANDLED, 0L)
        var d = now.toLocalDate()
        repeat(30) {
            for (s in DayLogic.slotsFor(data, d)) {
                val start = d.atStartOfDay().plusMinutes(s.bell.start.toLong())
                val end = d.atStartOfDay().plusMinutes(s.bell.end.toLong())
                if (end.isAfter(now) && millis(end) > handled) {
                    // урок уже идёт — выключаем звук сразу
                    val at = if (start.isAfter(now)) millis(start) else nowMs + 1000
                    setAlarm(ctx, at, pending(ctx, ACTION_MUTE, millis(end)))
                    return
                }
            }
            d = d.plusDays(1)
        }
    }

    fun mute(ctx: Context, until: Long) {
        val data = Repo.get(ctx)
        if (!data.muteEnabled || until <= System.currentTimeMillis()) return
        prefs(ctx).edit { putLong(K_HANDLED, until) }
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        val prev = audio.ringerMode
        val wantSilent = !data.muteVibrate && hasSilentAccess(ctx)
        val target = if (wantSilent) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_VIBRATE
        // Уже тише, чем нужно (или так же) — не трогаем.
        if (prev == AudioManager.RINGER_MODE_SILENT || prev == target) return
        val ok = runCatching { audio.ringerMode = target; true }.getOrDefault(false)
        if (!ok) return
        prefs(ctx).edit {
            putInt(K_PREV, prev); putInt(K_SET, audio.ringerMode); putLong(K_UNTIL, until)
        }
    }

    fun restore(ctx: Context) {
        val p = prefs(ctx)
        if (!p.contains(K_PREV)) return
        val prev = p.getInt(K_PREV, AudioManager.RINGER_MODE_NORMAL)
        val set = p.getInt(K_SET, -1)
        val audio = ctx.getSystemService(AudioManager::class.java)
        if (audio != null && audio.ringerMode == set) {
            runCatching { audio.ringerMode = prev }
        }
        p.edit { remove(K_PREV); remove(K_SET); remove(K_UNTIL) }
    }
}

class MuteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MuteController.ACTION_MUTE -> MuteController.mute(context, intent.getLongExtra("until", 0L))
            MuteController.ACTION_RESTORE -> MuteController.restore(context)
        }
        MuteController.reschedule(context)
    }
}
