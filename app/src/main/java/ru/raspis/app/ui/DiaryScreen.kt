package ru.raspis.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Homework
import ru.raspis.app.data.Slot
import ru.raspis.app.data.dayName
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.fmtTime
import ru.raspis.app.diary.DiarySync
import ru.raspis.app.diary.Grade
import ru.raspis.app.diary.SubjectMatch
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * «Дневник» — как бумажный: неделя, по дням все уроки, у каждого урока
 * оценки за этот день, домашка к этому уроку и что задали на следующий раз.
 */
@Composable
fun DiaryScreen(data: AppData, onLesson: (LocalDate, Int) -> Unit) {
    val m = LocalMono.current
    val ctx = LocalContext.current
    val diary by DiarySync.state(ctx).collectAsState()
    val today = AppClock.today()
    val baseMonday = remember(today) {
        val mon = today.minusDays((today.dayOfWeek.value - 1).toLong())
        if (today.dayOfWeek == DayOfWeek.SUNDAY) mon.plusWeeks(1) else mon
    }
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    val monday = baseMonday.plusWeeks(weekOffset.toLong())
    val sunday = monday.plusDays(6)
    val dayCount = if (data.showSaturday) 6 else 5
    var dragX by remember { mutableStateOf(0f) }
    var openGrade by remember { mutableStateOf<Grade?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { dragX = 0f },
                onDragEnd = {
                    if (dragX < -120f) weekOffset++ else if (dragX > 120f) weekOffset--
                    dragX = 0f
                },
            ) { _, d -> dragX += d }
        },
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = BottomBarSpace + 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                Text(data.schedule.title, style = MaterialTheme.typography.labelLarge, color = m.dim)
                GradientText("Дневник", MaterialTheme.typography.headlineLarge.copy(fontSize = 38.sp))
            }
        }
        item {
            MonoCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { weekOffset-- }) { Icon(Icons.Filled.KeyboardArrowLeft, "Прошлая неделя") }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(enabled = weekOffset != 0) { weekOffset = 0 },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(weekRange(monday, sunday), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            when (weekOffset) {
                                0 -> "эта неделя"; 1 -> "следующая неделя"; -1 -> "прошлая неделя"
                                else -> "к этой неделе"
                            },
                            style = MaterialTheme.typography.labelMedium, color = m.dim,
                        )
                    }
                    IconButton(onClick = { weekOffset++ }) { Icon(Icons.Filled.KeyboardArrowRight, "Следующая неделя") }
                }
            }
        }
        if (!DiarySync.isConnected(ctx) && weekOffset == 0) {
            item {
                Text(
                    "Оценки появятся, когда подключишь электронный дневник во вкладке «Оценки».",
                    style = MaterialTheme.typography.bodySmall, color = m.dim, modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        for (i in 0 until dayCount) {
            val d = monday.plusDays(i.toLong())
            val holiday = DayLogic.holidayOn(data, d)
            val slots = DayLogic.slotsFor(data, d)
            val ds = d.toString()
            val dayGrades = diary.grades.filter { it.date == ds }
            item(key = "day$ds") {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(dayName(d), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = if (d == today) m.text else m.text.copy(alpha = 0.9f))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                fmtDate(d) + when (d) { today -> " · сегодня"; today.plusDays(1) -> " · завтра"; else -> "" },
                                style = MaterialTheme.typography.labelMedium, color = m.dim, modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        when {
                            holiday != null -> Text(holiday.name, color = m.dim, style = MaterialTheme.typography.bodyMedium)
                            slots.isEmpty() -> Text("Уроков нет", color = m.dim, style = MaterialTheme.typography.bodyMedium)
                        }
                        // каждая оценка — к первому уроку предмета в этот день
                        val used = mutableSetOf<String>()
                        slots.forEachIndexed { idx, s ->
                            val marks = dayGrades.filter { it.key !in used && SubjectMatch.matches(s.lesson.subject, it.subject) }
                            used += marks.map { it.key }
                            if (idx > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(m.border))
                            DiaryLessonRow(data, s, marks, onGrade = { openGrade = it }) { onLesson(s.date, s.no) }
                        }
                        val other = dayGrades.filter { it.key !in used }
                        if (other.isNotEmpty()) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(m.border))
                            other.groupBy { it.subject }.forEach { (subj, list) ->
                                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(subj, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    list.forEach { g -> Spacer(Modifier.width(6.dp)); GradeChip(g) { openGrade = g } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    openGrade?.let { g -> GradeDetailsDialog(g) { openGrade = null } }
}

@Composable
private fun DiaryLessonRow(data: AppData, s: Slot, marks: List<Grade>, onGrade: (Grade) -> Unit, onClick: () -> Unit) {
    val m = LocalMono.current
    val due = DayLogic.homeworkListFor(data, s.date, s.no, s.lesson.subject)
    // что задали на этом уроке = домашка к следующему уроку этого предмета
    val next = remember(data, s.date, s.no) { DayLogic.nextOccurrence(data, s.lesson.subject, s.date, s.no) }
    val assigned = next?.let { DayLogic.homeworkListFor(data, it.date, it.no, it.lesson.subject) }.orEmpty()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            "${s.no}", style = MaterialTheme.typography.titleMedium, color = m.dim,
            modifier = Modifier.width(22.dp),
        )
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowDot(subjectColor(data, s.lesson.subject), 7.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    s.lesson.subject, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                marks.take(4).forEach { g -> Spacer(Modifier.width(6.dp)); GradeChip(g) { onGrade(g) } }
            }
            Text(
                buildString {
                    append(fmtTime(s.bell.start)).append("–").append(fmtTime(s.bell.end))
                    if (s.lesson.room.isNotBlank()) append(" · каб. ").append(s.lesson.room)
                },
                style = MaterialTheme.typography.bodySmall, color = m.dim, modifier = Modifier.padding(start = 15.dp),
            )
            due.forEach { HwLine("К уроку", it) }
            if (next != null) assigned.forEach { HwLine("Задали на ${fmtDate(next.date)}", it) }
        }
    }
}

@Composable
private fun HwLine(label: String, hw: Homework) {
    val m = LocalMono.current
    Column(Modifier.padding(start = 15.dp, top = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = m.dim)
        Text(
            (if (hw.done) "✓ " else "") + hw.summary().ifBlank { "задание без текста" },
            style = MaterialTheme.typography.bodyMedium,
            color = if (hw.done) m.dim else m.text,
            textDecoration = if (hw.done) TextDecoration.LineThrough else null,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}
