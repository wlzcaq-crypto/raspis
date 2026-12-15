package ru.raspis.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import kotlinx.coroutines.launch
import ru.raspis.app.R
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppScope
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.NowState
import ru.raspis.app.data.Repo
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.fmtTime
import ru.raspis.app.data.relDay
import java.time.LocalDate

private fun Context.kick() {
    val app = applicationContext
    AppScope.launch { WidgetUpdater.updateNow(app) }
}

@Composable
private fun Frame(content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground()
            .then(
                if (Build.VERSION.SDK_INT >= 31) GlanceModifier.cornerRadius(android.R.dimen.system_app_widget_background_radius)
                else GlanceModifier.cornerRadius(24.dp),
            )
            .background(ImageProvider(R.drawable.widget_bg))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) { content() }
}

// ================= «Следующий урок»: крупно, с обратным отсчётом =================

class NextLessonWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = NextLessonWidget()
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetUpdater.scheduleNext(context.applicationContext)
    }
    override fun onEnabled(context: Context) { super.onEnabled(context); context.kick() }
}

class NextLessonWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(110.dp, 110.dp), DpSize(180.dp, 110.dp), DpSize(250.dp, 110.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext
        provideContent {
            val data by Repo.state(app).collectAsState()
            val tick by WidgetUpdater.tick.collectAsState()
            val v = remember(data, tick) { DayLogic.view(data, AppClock.now()) }
            GlanceTheme {
                Frame {
                    val h = headline(v)
                    if (h == null) {
                        Column(GlanceModifier.fillMaxSize().clickable(openApp()), verticalAlignment = Alignment.CenterVertically) {
                            T(v.holidayNow?.name ?: "Уроков нет", 15, bold = true)
                            T(DayLogic.holidayCountdown(data, AppClock.today()) ?: "", 12, W.dim)
                        }
                        return@Frame
                    }
                    val wide = LocalSize.current.width >= 180.dp
                    val st = v.now
                    val (label, big, small) = when (st) {
                        is NowState.InLesson -> Triple("ДО ЗВОНКА", "${st.minutesLeft}", "мин")
                        is NowState.Waiting -> Triple(if (st.isFirst) "ДО ПЕРВОГО УРОКА" else "ПЕРЕМЕНА", "${st.minutesToStart}", "мин")
                        is NowState.OtherDay -> Triple(relDay(v.date).uppercase(), fmtTime(h.slot.bell.start), "")
                    }
                    Column(GlanceModifier.fillMaxSize().clickable(openLesson(h.slot))) {
                        Row(GlanceModifier.fillMaxWidth()) {
                            T(label, 10, W.dim, bold = true, modifier = GlanceModifier.defaultWeight())
                            if (wide) DayLogic.holidayCountdown(data, AppClock.today())?.let { T(it, 10, W.dim) }
                        }
                        Row(verticalAlignment = Alignment.Bottom) {
                            T(big, if (wide) 34 else 30, bold = true)
                            if (small.isNotEmpty()) T(" $small", 13, W.dim, modifier = GlanceModifier.padding(bottom = 6.dp))
                        }
                        Spacer(GlanceModifier.defaultWeight())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColorBar(subjectColor(data, h.slot.lesson.subject), 26)
                            Spacer(GlanceModifier.width(8.dp))
                            Column(GlanceModifier.defaultWeight()) {
                                T(h.slot.lesson.subject, 14, bold = true)
                                val room = roomText(h.slot)
                                T(if (room.isNotEmpty()) "каб. $room" else "${h.slot.no} урок", 12, W.dim)
                            }
                        }
                        if (st is NowState.InLesson) {
                            Spacer(GlanceModifier.height(6.dp))
                            LinearProgressIndicator(st.progress, GlanceModifier.fillMaxWidth().height(4.dp), color = W.text, backgroundColor = W.track)
                        }
                    }
                }
            }
        }
    }
}

// ================= «Домашка»: что не сделано =================

class HomeworkWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = HomeworkWidget()
    override fun onEnabled(context: Context) { super.onEnabled(context); context.kick() }
}

class HomeworkWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext
        provideContent {
            val data by Repo.state(app).collectAsState()
            val tick by WidgetUpdater.tick.collectAsState()
            val today = remember(tick) { AppClock.today() }
            val todo = remember(data, today) {
                data.homework.filter { !it.done && it.date >= today.minusDays(7).toString() }
                    .sortedWith(compareBy({ it.date }, { it.lessonNo }))
            }
            GlanceTheme {
                Frame {
                    Column(GlanceModifier.fillMaxSize()) {
                        Row(GlanceModifier.fillMaxWidth().clickable(openHomework()), verticalAlignment = Alignment.CenterVertically) {
                            T("Домашка", 16, bold = true, modifier = GlanceModifier.defaultWeight())
                            T(if (todo.isEmpty()) "всё сделано" else "осталось ${todo.size}", 12, W.dim)
                        }
                        Spacer(GlanceModifier.height(6.dp))
                        if (todo.isEmpty()) {
                            T("Можно отдыхать 🙂", 13, W.dim)
                        } else {
                            LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
                                items(todo, itemId = { it.id }) { hw ->
                                    val d = runCatching { LocalDate.parse(hw.date) }.getOrDefault(today)
                                    val slot = DayLogic.slotAt(data, d, hw.lessonNo)
                                    Row(
                                        GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)
                                            .then(if (slot != null) GlanceModifier.clickable(openLesson(slot)) else GlanceModifier.clickable(openHomework())),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        ColorBar(subjectColor(data, hw.subject), 28)
                                        Spacer(GlanceModifier.width(8.dp))
                                        Column(GlanceModifier.defaultWeight()) {
                                            Row {
                                                T(hw.subject, 13, bold = true, modifier = GlanceModifier.defaultWeight())
                                                T(if (d < today) "просрочено" else relDay(d, today), 11, W.dim)
                                            }
                                            T(hw.summary(), 12, W.dim, maxLines = 2)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ================= «Завтра»: с какого урока и сколько уроков =================

class TomorrowWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = TomorrowWidget()
    override fun onEnabled(context: Context) { super.onEnabled(context); context.kick() }
}

class TomorrowWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext
        provideContent {
            val data by Repo.state(app).collectAsState()
            val tick by WidgetUpdater.tick.collectAsState()
            val today = remember(tick) { AppClock.today() }
            val day = remember(data, today) { DayLogic.nextSchoolDay(data, today.plusDays(1)) }
            GlanceTheme {
                Frame {
                    if (day == null) {
                        Column(GlanceModifier.fillMaxSize().clickable(openApp()), verticalAlignment = Alignment.CenterVertically) {
                            T("Завтра", 12, W.dim, bold = true)
                            T("Уроков нет", 16, bold = true)
                            DayLogic.holidayCountdown(data, today)?.let { T(it, 12, W.dim) }
                        }
                        return@Frame
                    }
                    val slots = DayLogic.slotsFor(data, day)
                    val first = slots.first()
                    val last = slots.last()
                    val hwLeft = slots.count { s -> DayLogic.homeworkListFor(data, day, s.no, s.lesson.subject).any { !it.done } }
                    val label = if (day == today.plusDays(1)) "ЗАВТРА" else "${ru.raspis.app.data.dayName(day).uppercase()}, ${fmtDate(day)}"
                    Column(GlanceModifier.fillMaxSize().clickable(openApp())) {
                        T(label, 10, W.dim, bold = true)
                        Row(verticalAlignment = Alignment.Bottom) {
                            T("к ${first.no}", 30, bold = true)
                            T(" уроку · ${fmtTime(first.bell.start)}", 13, W.dim, modifier = GlanceModifier.padding(bottom = 5.dp))
                        }
                        T("${ru.raspis.app.data.lessonsWord(slots.size)} · до ${fmtTime(last.bell.end)}", 13, W.text)
                        Spacer(GlanceModifier.defaultWeight())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ColorBar(subjectColor(data, first.lesson.subject), 26)
                            Spacer(GlanceModifier.width(8.dp))
                            Column(GlanceModifier.defaultWeight()) {
                                T(first.lesson.subject, 13, bold = true, maxLines = 1)
                                val room = roomText(first)
                                T(
                                    (if (room.isNotEmpty()) "каб. $room" else "первый урок") + if (hwLeft > 0) " · ДЗ не сделано: $hwLeft" else "",
                                    11, W.dim, maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
