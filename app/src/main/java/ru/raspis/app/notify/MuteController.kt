package ru.raspis.app.notify

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import ru.raspis.app.R
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.data.fmtTime
import ru.raspis.app.data.relDay
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Беззвучный режим на уроках: в начале урока запоминаем режим звонка (звук / вибрация)
 * и выключаем звук, после звонка с урока возвращаем ровно то, что было.
 * Если во время урока режим поменяли вручную — после урока ничего не трогаем.
 */
object MuteController {
    private const val PREFS = "mute"
    private const val K_PREV = "prev"       // режим до урока
    private const val K_SET = "set"         // режим, который поставили мы
    private const val K_UNTIL = "until"     // конец урока, millis
    private const val K_HANDLED = "handled" // уроки, закончившиеся до этого момента, уже обработаны
    private const val CHANNEL = "mute"
    private const val NOTIF_ID = 3
    const val ACTION_MUTE = "ru.raspis.app.MUTE"
    const val ACTION_RESTORE = "ru.raspis.app.RESTORE"
    const val ACTION_RESTORE_NOW = "ru.raspis.app.RESTORE_NOW"

    /** Можно ли ставить «Без звука» (на Android 7+ для этого нужен доступ к «Не беспокоить»). */
    fun hasSilentAccess(ctx: Context): Boolean =
        ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    fun ringerName(mode: Int) = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> "без звука"
        AudioManager.RINGER_MODE_VIBRATE -> "вибрация"
        else -> "звук"
    }

    fun currentMode(ctx: Context): Int =
        ctx.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

    fun isMutedByUs(ctx: Context) = prefs(ctx).contains(K_PREV)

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

    /** Когда в следующий раз выключится звук (для экрана настроек). */
    fun nextMuteText(ctx: Context): String? {
        val data = Repo.get(ctx)
        if (!data.muteEnabled) return null
        val p = prefs(ctx)
        if (p.contains(K_PREV)) {
            val until = Instant.ofEpochMilli(p.getLong(K_UNTIL, 0)).atZone(ZoneId.systemDefault()).toLocalDateTime()
            return "Сейчас звук выключен, вернётся в ${fmtTime(until.hour * 60 + until.minute)}"
        }
        val now = LocalDateTime.now()
        val handled = p.getLong(K_HANDLED, 0L)
        var d = now.toLocalDate()
        repeat(30) {
            for (s in DayLogic.slotsFor(data, d)) {
                val end = d.atStartOfDay().plusMinutes(s.bell.end.toLong())
                if (end.isAfter(now) && millis(end) > handled) {
                    return "Следующее выключение: ${relDay(d, now.toLocalDate())} в ${fmtTime(s.bell.start)}"
                }
            }
            d = d.plusDays(1)
        }
        return null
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

    private const val K_MEDIA = "media"     // громкость музыки/видео до урока (если убирали)
    private const val K_RING = "ring"       // громкость звонка до урока
    private const val K_NOTIF = "notif"     // громкость уведомлений до урока

    /**
     * Выключает звук до [until]: режим «Без звука» (или вибрация) + громкость медиа в ноль.
     * Возвращает понятное описание результата.
     * [force] — для кнопки «Проверить»: работает даже если функция выключена.
     */
    fun mute(ctx: Context, until: Long, force: Boolean = false): String {
        val data = Repo.get(ctx)
        if (!force && (!data.muteEnabled || until <= System.currentTimeMillis())) return "Выключено в настройках"
        if (!force) prefs(ctx).edit { putLong(K_HANDLED, until) }
        if (prefs(ctx).contains(K_PREV)) return "Звук уже выключен приложением"
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return "Нет доступа к звуку"
        val prev = audio.ringerMode
        val access = hasSilentAccess(ctx)
        val target = if (!data.muteVibrate && access) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_VIBRATE
        val ringVol = audio.getStreamVolume(AudioManager.STREAM_RING)
        val notifVol = audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION)
        val mediaVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

        var modeChanged = false
        if (prev != AudioManager.RINGER_MODE_SILENT && prev != target) {
            runCatching { audio.ringerMode = target }
            modeChanged = audio.ringerMode != prev
        }
        var mediaChanged = false
        if (data.muteMedia && mediaVol > 0) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0) }
            mediaChanged = audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        }
        if (!modeChanged && !mediaChanged) {
            return when {
                prev == AudioManager.RINGER_MODE_SILENT -> "Телефон уже без звука, менять нечего"
                !data.muteVibrate && !access -> "Чтобы ставить «Без звука», дай доступ к «Не беспокоить» (кнопка выше)"
                prev == target -> "Телефон уже в режиме «${ringerName(prev)}», менять нечего"
                else -> "Android не дал переключить режим звонка"
            }
        }
        prefs(ctx).edit {
            putInt(K_PREV, prev); putInt(K_SET, audio.ringerMode); putLong(K_UNTIL, until)
            putInt(K_RING, ringVol); putInt(K_NOTIF, notifVol)
            if (mediaChanged) putInt(K_MEDIA, mediaVol) else remove(K_MEDIA)
        }
        showNotification(ctx, prev, until)
        if (force) setAlarm(ctx, until, pending(ctx, ACTION_RESTORE))
        val what = buildList {
            if (modeChanged) add("режим «${ringerName(audio.ringerMode)}»")
            if (mediaChanged) add("громкость музыки и видео на нуле")
        }.joinToString(", ")
        return "Сейчас: $what до ${fmtTime(minuteOf(until))}. Потом вернётся «${ringerName(prev)}» и прежняя громкость"
    }

    private fun minuteOf(ms: Long): Int {
        val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime()
        return t.hour * 60 + t.minute
    }

    fun restore(ctx: Context) {
        val p = prefs(ctx)
        NotificationManagerCompat.from(ctx).cancel(NOTIF_ID)
        if (!p.contains(K_PREV)) return
        val prev = p.getInt(K_PREV, AudioManager.RINGER_MODE_NORMAL)
        val set = p.getInt(K_SET, -1)
        val audio = ctx.getSystemService(AudioManager::class.java)
        if (audio != null) {
            // если режим вручную меняли во время урока — не трогаем
            if (audio.ringerMode == set && set != prev) {
                runCatching { audio.ringerMode = prev }
                if (prev == AudioManager.RINGER_MODE_NORMAL) {
                    val ring = p.getInt(K_RING, 0)
                    val notif = p.getInt(K_NOTIF, 0)
                    runCatching { if (ring > 0 && audio.getStreamVolume(AudioManager.STREAM_RING) == 0) audio.setStreamVolume(AudioManager.STREAM_RING, ring, 0) }
                    runCatching { if (notif > 0 && audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) == 0) audio.setStreamVolume(AudioManager.STREAM_NOTIFICATION, notif, 0) }
                }
            }
            val media = p.getInt(K_MEDIA, -1)
            if (media > 0 && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, media, 0) }
            }
        }
        p.edit { remove(K_PREV); remove(K_SET); remove(K_UNTIL); remove(K_MEDIA); remove(K_RING); remove(K_NOTIF) }
    }

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Беззвучно на уроке", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Показывается, пока приложение выключило звук"
            setShowBadge(false)
        }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun showNotification(ctx: Context, prev: Int, until: Long) {
        val restorePi = PendingIntent.getBroadcast(
            ctx, 401, Intent(ctx, MuteReceiver::class.java).setAction(ACTION_RESTORE_NOW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle("Звук выключен до ${fmtTime(minuteOf(until))}")
            .setContentText("После урока вернётся: ${ringerName(prev)}")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Вернуть звук", restorePi)
            .setTimeoutAfter((until - System.currentTimeMillis() + 60_000).coerceAtLeast(60_000))
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n) }
    }
}

class MuteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            MuteController.ACTION_MUTE -> {
                val r = MuteController.mute(context, intent.getLongExtra("until", 0L))
                ru.raspis.app.report.BugReport.log(context, "Беззвучно: $r")
            }
            MuteController.ACTION_RESTORE, MuteController.ACTION_RESTORE_NOW -> MuteController.restore(context)
        }
        MuteController.reschedule(context)
    }
}
