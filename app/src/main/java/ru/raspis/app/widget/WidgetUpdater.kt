package ru.raspis.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ru.raspis.app.data.AppScope
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Обновление виджета. Во время учебного дня — раз в минуту (без пробуждения телефона:
 * будильник RTC срабатывает, только когда экран включён), в остальное время — к началу дня.
 */
object WidgetUpdater {
    val tick = MutableStateFlow(0L)

    suspend fun updateNow(ctx: Context) {
        tick.value = System.currentTimeMillis()
        val hasWidgets = runCatching {
            val m = GlanceAppWidgetManager(ctx)
            m.getGlanceIds(ScheduleWidget::class.java).isNotEmpty() ||
                m.getGlanceIds(NextLessonWidget::class.java).isNotEmpty() ||
                m.getGlanceIds(HomeworkWidget::class.java).isNotEmpty() ||
                m.getGlanceIds(TomorrowWidget::class.java).isNotEmpty()
        }.getOrDefault(true)
        if (!hasWidgets) {
            cancel(ctx); return
        }
        ScheduleWidget().updateAll(ctx)
        NextLessonWidget().updateAll(ctx)
        HomeworkWidget().updateAll(ctx)
        TomorrowWidget().updateAll(ctx)
        scheduleNext(ctx)
    }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 300, Intent(ctx, TickReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java)?.cancel(pending(ctx))
    }

    fun scheduleNext(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val data = Repo.get(ctx)
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        val slots = DayLogic.slotsFor(data, today)

        val next: LocalDateTime = if (slots.isNotEmpty() && minute >= slots.first().bell.start - 90 && minute < slots.last().bell.end) {
            now.withSecond(0).withNano(0).plusMinutes(1)
        } else if (slots.isNotEmpty() && minute < slots.first().bell.start - 90) {
            today.atStartOfDay().plusMinutes((slots.first().bell.start - 90).toLong())
        } else {
            today.plusDays(1).atStartOfDay().plusMinutes(1)
        }
        val millis = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = pending(ctx)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exact) am.setExact(AlarmManager.RTC, millis, pi) else am.setWindow(AlarmManager.RTC, millis, 30_000, pi)
    }
}

class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pr = goAsync()
        AppScope.launch {
            try { WidgetUpdater.updateNow(context.applicationContext) } finally { pr.finish() }
        }
    }
}
