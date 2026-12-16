package ru.raspis.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import ru.raspis.app.R
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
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
import androidx.glance.color.ColorProvider as DayNightColor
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
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import android.appwidget.AppWidgetManager
import android.os.Build
import kotlinx.coroutines.launch
import androidx.glance.LocalContext
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.AppScope
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.DayView
import ru.raspis.app.data.NowState
import ru.raspis.app.data.Palette
import ru.raspis.app.data.Repo
import ru.raspis.app.data.Slot
import ru.raspis.app.data.dayName
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.fmtDuration
import ru.raspis.app.data.fmtTime
import ru.raspis.app.data.lessonsWord
import ru.raspis.app.data.relDay
import ru.raspis.app.ui.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = ScheduleWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        WidgetUpdater.scheduleNext(context.applicationContext)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdater.cancel(context.applicationContext)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        val app = context.applicationContext
        AppScope.launch { WidgetUpdater.updateNow(app) }
    }
}

internal val KDate = ActionParameters.Key<String>(MainActivity.EXTRA_DATE)
internal val KLesson = ActionParameters.Key<Int>(MainActivity.EXTRA_LESSON)
internal val KTab = ActionParameters.Key<String>(MainActivity.EXTRA_TAB)

internal fun openApp(): Action = actionStartActivity<MainActivity>()
internal fun openLesson(s: Slot): Action =
    actionStartActivity<MainActivity>(actionParametersOf(KDate to s.date.toString(), KLesson to s.no))
internal fun openHomework(): Action = actionStartActivity<MainActivity>(actionParametersOf(KTab to "hw"))

class ScheduleWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(
        setOf(
            DpSize(110.dp, 50.dp), DpSize(200.dp, 50.dp), DpSize(280.dp, 50.dp),
            DpSize(130.dp, 110.dp), DpSize(200.dp, 110.dp), DpSize(280.dp, 110.dp),
            DpSize(170.dp, 180.dp), DpSize(250.dp, 180.dp), DpSize(320.dp, 180.dp),
            DpSize(200.dp, 260.dp), DpSize(250.dp, 260.dp), DpSize(320.dp, 260.dp),
            DpSize(250.dp, 380.dp), DpSize(320.dp, 380.dp),
        ),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext
        provideContent {
            val data by Repo.state(app).collectAsState()
            val tick by WidgetUpdater.tick.collectAsState()
            val now = remember(data, tick) { AppClock.now() }
            val view = remember(data, tick) { DayLogic.view(data, now) }
            GlanceTheme {
                WidgetContent(data, view, now)
            }
        }
    }
}

// ---------- общие кусочки ----------

/** Монохромные цвета виджета (день / ночь). */
internal object W {
    private fun c(day: Long, night: Long) = DayNightColor(day = Color(day), night = Color(night))
    val text = c(0xFF0A0A0A, 0xFFF5F5F5)
    val dim = c(0xFF6B6B6B, 0xFF8A8A8A)
    val faint = c(0xFFB5B5B5, 0xFF474747)
    val track = c(0x1F000000, 0x26FFFFFF)
    val onAccent = c(0xFFFFFFFF, 0xFF0A0A0A)
    val heroText = c(0xFFFFFFFF, 0xFF0A0A0A)
    val heroDim = c(0xB3FFFFFF, 0x99000000)
    val heroTrack = c(0x33FFFFFF, 0x26000000)
}

internal fun subjectColor(data: AppData, subject: String): ColorProvider =
    DayNightColor(day = Color(Palette.light(data, subject)), night = Color(Palette.dark(data, subject)))

@Composable
internal fun ColorBar(color: ColorProvider, height: Int) {
    Box(GlanceModifier.width(3.dp).height(height.dp).cornerRadius(2.dp).background(color)) {}
}

@Composable
internal fun T(
    text: String,
    size: Int,
    color: ColorProvider = W.text,
    bold: Boolean = false,
    medium: Boolean = false,
    maxLines: Int = 1,
    modifier: GlanceModifier = GlanceModifier,
) {
    Text(
        text = text,
        modifier = modifier,
        maxLines = maxLines,
        style = TextStyle(
            fontSize = size.sp,
            color = color,
            fontWeight = when {
                bold -> FontWeight.Bold
                medium -> FontWeight.Medium
                else -> FontWeight.Normal
            },
        ),
    )
}

internal fun roomText(s: Slot) = s.lesson.room.ifBlank { "" }

internal fun withRoom(s: Slot) =
    if (s.lesson.room.isBlank()) s.lesson.subject else "${s.lesson.subject} · ${s.lesson.room}"

private fun headerTitle(v: DayView): String {
    val name = dayName(v.date)
    return if (v.isToday) "$name · сегодня" else "$name · ${relDay(v.date)}"
}

// ---------- корень ----------

@Composable
private fun WidgetContent(data: AppData, v: DayView, now: LocalDateTime) {
    val size = LocalSize.current
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .then(
                // Скругление как у системных виджетов One UI / Android 12+
                if (Build.VERSION.SDK_INT >= 31) GlanceModifier.cornerRadius(android.R.dimen.system_app_widget_background_radius)
                else GlanceModifier.cornerRadius(24.dp),
            )
            .background(ImageProvider(R.drawable.widget_bg))
            .padding(horizontal = 12.dp, vertical = if (size.height < 100.dp) 4.dp else 10.dp),
    ) {
        when {
            v.slots.isEmpty() -> Empty(v)
            size.height < 100.dp -> Strip(data, v, narrow = size.width < 160.dp, short = size.height < 56.dp)
            size.height < 170.dp -> NowNext(data, v, wide = size.width >= 250.dp)
            else -> Full(data, v, now, hero = true)
        }
    }
}

@Composable
private fun Empty(v: DayView) {
    Column(
        modifier = GlanceModifier.fillMaxSize().clickable(openApp()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (v.holidayNow != null) {
            T(v.holidayNow.name, 16, bold = true)
            T(DayLogic.holidayCountdown(Repo.get(LocalContext.current), AppClock.today()) ?: "до ${fmtDate(LocalDate.parse(v.holidayNow.end))}", 13, W.dim)
        } else {
            T("Уроков нет", 15, bold = true)
            T(DayLogic.holidayCountdown(Repo.get(LocalContext.current), AppClock.today()) ?: "Открыть расписание", 12, W.dim)
        }
    }
}

/** Главная строка состояния: что сейчас / что дальше. */
internal data class Headline(val slot: Slot, val title: String, val sub: String)

internal fun headline(v: DayView): Headline? = when (val s = v.now) {
    is NowState.InLesson -> Headline(
        s.slot, withRoom(s.slot),
        "ещё ${fmtDuration(s.minutesLeft)}" + (s.next?.let { " · далее ${it.lesson.subject}" } ?: " · последний урок"),
    )
    is NowState.Waiting -> Headline(
        s.next, withRoom(s.next),
        (if (s.isFirst) "в ${fmtTime(s.next.bell.start)}" else "перемена · в ${fmtTime(s.next.bell.start)}") +
            " · через ${fmtDuration(s.minutesToStart)}",
    )
    is NowState.OtherDay -> s.first?.let {
        Headline(it, withRoom(it), "${relDay(v.date)} в ${fmtTime(it.bell.start)} · ${lessonsWord(v.slots.size)}")
    }
}

// ---------- 1 ряд ----------

@Composable
private fun Strip(data: AppData, v: DayView, narrow: Boolean = false, short: Boolean = false) {
    val h = headline(v) ?: return Empty(v)
    Row(
        modifier = GlanceModifier.fillMaxSize().clickable(openLesson(h.slot)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ColorBar(subjectColor(data, h.slot.lesson.subject), if (short) 22 else 32)
        Spacer(GlanceModifier.width(if (narrow) 6.dp else 10.dp))
        Column(GlanceModifier.defaultWeight()) {
            if (narrow) {
                // узкий виджет: предмет и кабинет, без длинной подписи
                T(h.slot.lesson.subject, 13, bold = true)
                if (!short) {
                    val room = roomText(h.slot)
                    T(if (room.isNotEmpty()) room else "${h.slot.no} урок", 11, W.dim)
                }
            } else {
                T(h.title, 15, bold = true)
                if (!short) T(h.sub, 12, W.dim)
            }
        }
    }
}

// ---------- сейчас + далее ----------

@Composable
private fun NowNext(data: AppData, v: DayView, wide: Boolean) {
    val h = headline(v) ?: return Empty(v)
    val next: Slot? = when (val s = v.now) {
        is NowState.InLesson -> s.next
        is NowState.Waiting -> v.slots.firstOrNull { it.no > s.next.no }
        is NowState.OtherDay -> v.slots.getOrNull(1)
    }
    val label = when (v.now) {
        is NowState.InLesson -> "Сейчас"
        is NowState.Waiting -> if ((v.now as NowState.Waiting).isFirst) "Первый урок" else "Следующий"
        is NowState.OtherDay -> dayName(v.date) + ", " + relDay(v.date)
    }
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth().clickable(openApp()), verticalAlignment = Alignment.CenterVertically) {
            T(label.uppercase(), 11, W.dim, bold = true, modifier = GlanceModifier.defaultWeight())
            v.holidayNow?.let { T("каникулы", 11, W.dim) }
        }
        Spacer(GlanceModifier.height(4.dp))
        Row(
            GlanceModifier.fillMaxWidth().clickable(openLesson(h.slot)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ColorBar(subjectColor(data, h.slot.lesson.subject), 38)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                T(h.slot.lesson.subject, if (wide) 21 else 18, bold = true)
                val room = roomText(h.slot)
                T(if (room.isNotEmpty()) "каб. $room · ${h.sub}" else h.sub, 12, W.dim, maxLines = 1)
            }
        }
        val cur = v.now
        if (cur is NowState.InLesson) {
            Spacer(GlanceModifier.height(6.dp))
            LinearProgressIndicator(
                progress = cur.progress,
                modifier = GlanceModifier.fillMaxWidth().height(4.dp),
                color = W.text,
                backgroundColor = W.track,
            )
        }
        Spacer(GlanceModifier.defaultWeight())
        if (next != null) {
            Row(
                GlanceModifier.fillMaxWidth().clickable(openLesson(next)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ColorBar(subjectColor(data, next.lesson.subject), 14)
                Spacer(GlanceModifier.width(8.dp))
                T(
                    "${fmtTime(next.bell.start)}  ${withRoom(next)}",
                    12, W.dim, modifier = GlanceModifier.defaultWeight(),
                )
            }
        }
    }
}

// ---------- весь день ----------

@Composable
private fun Full(data: AppData, v: DayView, now: LocalDateTime, hero: Boolean) {
    val minute = now.hour * 60 + now.minute
    val curNo = (v.now as? NowState.InLesson)?.slot?.no
    val hwOpen = v.slots.count { it.homework != null && !it.homework.done }
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight().clickable(openApp())) {
                T(dayName(v.date), 16, bold = true)
                val sub = buildString {
                    append(relDay(v.date))
                    append(" · ").append(lessonsWord(v.slots.size))
                    append(" · ").append(fmtTime(v.slots.first().bell.start)).append("–").append(fmtTime(v.slots.last().bell.end))
                }
                T(sub, 12, W.dim)
                DayLogic.holidayCountdown(data, AppClock.today())?.let { T(it, 11, W.dim) }
            }
            Box(
                GlanceModifier
                    .cornerRadius(14.dp)
                    .background(ImageProvider(R.drawable.widget_pill))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clickable(openHomework()),
            ) {
                T(if (hwOpen > 0) "ДЗ · $hwOpen" else "ДЗ", 12, W.onAccent, bold = true)
            }
        }
        v.holidayNow?.let {
            T("${it.name} до ${fmtDate(LocalDate.parse(it.end))}", 12, W.text, medium = true)
        }
        Spacer(GlanceModifier.height(6.dp))

        // Сверху крупно — текущий/следующий урок, ниже только то, что ещё будет (листать не нужно)
        val h = if (hero && v.isToday) headline(v) else null
        if (h != null) {
            Hero(data, v, h)
            Spacer(GlanceModifier.height(6.dp))
        }
        val rest = if (h != null) v.slots.filter { it.bell.end > minute && it.no != h.slot.no } else v.slots
        val passed = if (h != null) v.slots.count { it.bell.end <= minute } else 0
        if (h != null && rest.isEmpty()) {
            T(if (v.now is NowState.InLesson) "Это последний урок сегодня" else "", 12, W.dim)
        }
        if (passed > 0 && rest.isNotEmpty()) {
            T("Далее · ещё ${lessonsWord(rest.size)} · прошло $passed", 11, W.dim, bold = true, modifier = GlanceModifier.padding(start = 4.dp, bottom = 2.dp))
        }

        LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
            items(rest, itemId = { it.no.toLong() }) { s ->
                val past = v.isToday && s.bell.end <= minute
                val current = s.no == curNo
                LessonRow(data, s, past, current)
            }
        }
    }
}

@Composable
private fun Hero(data: AppData, v: DayView, h: Headline) {
    Column(
        GlanceModifier
            .fillMaxWidth()
            .cornerRadius(20.dp)
            .background(ImageProvider(R.drawable.widget_hero))
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .clickable(openLesson(h.slot)),
    ) {
        val label = when (v.now) {
            is NowState.InLesson -> "Сейчас"
            is NowState.Waiting -> "Далее"
            else -> ""
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ColorBar(subjectColor(data, h.slot.lesson.subject), 12)
            Spacer(GlanceModifier.width(6.dp))
            T(label.uppercase(), 11, W.heroDim, bold = true)
        }
        T(h.slot.lesson.subject, 18, W.heroText, bold = true)
        val room = roomText(h.slot)
        T(if (room.isNotEmpty()) "каб. $room · ${h.sub}" else h.sub, 12, W.heroText, maxLines = 2)
        h.slot.homework?.takeIf { !it.done }?.let { T("ДЗ: ${it.summary()}", 12, W.heroText, maxLines = 1) }
        val st = v.now
        if (st is NowState.InLesson) {
            Spacer(GlanceModifier.height(6.dp))
            LinearProgressIndicator(
                progress = st.progress,
                modifier = GlanceModifier.fillMaxWidth().height(5.dp),
                color = W.heroText,
                backgroundColor = W.heroTrack,
            )
        }
    }
}

@Composable
private fun LessonRow(data: AppData, s: Slot, past: Boolean, current: Boolean) {
    val main = if (past) W.faint else W.text
    val sub = if (past) W.faint else W.dim
    var mod = GlanceModifier.fillMaxWidth().cornerRadius(12.dp).padding(horizontal = 6.dp, vertical = 5.dp)
    if (current) mod = GlanceModifier.fillMaxWidth().cornerRadius(12.dp)
        .background(ImageProvider(R.drawable.widget_row_current)).padding(horizontal = 6.dp, vertical = 5.dp)
    Column(GlanceModifier.fillMaxWidth().padding(bottom = 2.dp)) {
        Row(mod.clickable(openLesson(s)), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.width(42.dp)) {
                T(fmtTime(s.bell.start), 13, main, bold = true)
                T(fmtTime(s.bell.end), 11, sub)
            }
            ColorBar(subjectColor(data, s.lesson.subject), 30)
            Spacer(GlanceModifier.width(8.dp))
            Column(GlanceModifier.defaultWeight()) {
                T(s.lesson.subject, 14, main, medium = true)
                val hw = s.homework
                val line = buildString {
                    if (s.lesson.room.isNotBlank()) append("каб. ").append(s.lesson.room)
                    if (hw != null) {
                        if (isNotEmpty()) append(" · ")
                        append(if (hw.done) "ДЗ ✓" else "ДЗ: ${hw.summary()}")
                    }
                }
                if (line.isNotEmpty()) {
                    T(line, 12, if (hw != null && !hw.done && !past) W.text else sub)
                }
            }
        }
    }
}
