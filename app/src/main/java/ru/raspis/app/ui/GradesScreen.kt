package ru.raspis.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.relDay
import ru.raspis.app.diary.DiaryApi
import ru.raspis.app.diary.DiaryLoginActivity
import ru.raspis.app.diary.DiarySync
import ru.raspis.app.diary.Grade
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun GradesScreen(data: AppData) {
    val ctx = LocalContext.current
    val m = LocalMono.current
    val st by DiarySync.state(ctx).collectAsState()
    val scope = rememberCoroutineScope()
    var syncing by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }
    var openGrade by remember { mutableStateOf<Grade?>(null) }
    var editNorm by remember { mutableStateOf<GradeNorms.Norm?>(null) }
    var forecast by remember { mutableStateOf<Pair<String, List<Grade>>?>(null) }
    val norms = remember(data.schedule, data.gradeNorms, st.grades) { GradeNorms.compute(data, st.grades, AppClock.today()) }
    val connected = remember(st) { DiarySync.isConnected(ctx) }
    val loginSpb = { ctx.startActivity(DiaryLoginActivity.intent(ctx, DiarySync.SRC_SPB)) }
    val loginMySchool = { ctx.startActivity(DiaryLoginActivity.intent(ctx, DiarySync.SRC_MYSCHOOL)) }
    val login = if (st.source == DiarySync.SRC_MYSCHOOL) loginMySchool else loginSpb
    val sync: () -> Unit = {
        if (!syncing) {
            syncing = true
            scope.launch {
                val err = DiarySync.sync(ctx, notifyNew = false)
                syncing = false
                Toast.makeText(ctx, err ?: "Дневник обновлён", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = BottomBarSpace + 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(Modifier.padding(start = 4.dp, bottom = 8.dp)) {
                Text(
                    if (connected) listOf(st.studentName, st.group).filter { it.isNotBlank() }.joinToString(" · ")
                        .ifBlank { if (st.source == DiarySync.SRC_MYSCHOOL) "«Госуслуги Моя школа»" else "Электронный дневник СПб" }
                    else "Дневник",
                    style = MaterialTheme.typography.labelLarge, color = m.dim,
                )
                GradientText("Оценки", MaterialTheme.typography.headlineLarge.copy(fontSize = 38.sp))
            }
        }

        if (!connected) {
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp)) {
                        Text("Подключи дневник", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Домашка из дневника сама появится в уроках, а оценки — здесь, с уведомлением о каждой новой.\n\n" +
                                "Вход — через Госуслуги на их собственной странице. Пароль вводишь только там, приложение его не видит и не хранит.",
                            color = m.dim,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = loginMySchool, modifier = Modifier.fillMaxWidth()) { Text("«Госуслуги Моя школа» — со своих Госуслуг") }
                        Text(
                            "Войди, открой на сайте дневник и домашку, потом нажми «Готово» внизу.",
                            style = MaterialTheme.typography.bodySmall, color = m.faint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                        )
                        OutlinedButton(onClick = loginSpb, modifier = Modifier.fillMaxWidth()) { Text("Электронный дневник СПб") }
                        Text(
                            "Работает, если к Госуслугам в ЭД СПб привязан ученик (обычно у родителя).",
                            style = MaterialTheme.typography.bodySmall, color = m.faint, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                        )
                        Text(
                            "Это неофициальное подключение к сайтам дневников: если сайт изменится, синхронизация может временно сломаться — поправлю в обновлении.",
                            style = MaterialTheme.typography.bodySmall, color = m.faint,
                        )
                    }
                }
            }
            return@LazyColumn
        }

        item {
            val avg = DiarySync.average(st.grades)
            HeroCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(Modifier.padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("СРЕДНИЙ БАЛЛ", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = m.heroDim)
                        Text(avg?.let { "%.2f".format(it) } ?: "—", style = MaterialTheme.typography.displayMedium, color = m.heroText, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${st.grades.count { it.numeric != null }} оценок за год · " + syncText(st.lastSync),
                            style = MaterialTheme.typography.bodySmall, color = m.heroDim,
                        )
                    }
                    if (syncing) CircularProgressIndicator(Modifier.size(28.dp), color = m.heroText, strokeWidth = 2.dp)
                    else TextButton(onClick = sync) { Text("Обновить", color = m.heroText) }
                }
            }
        }
        st.lastError?.let { err ->
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp)) {
                        Text(err, color = MaterialTheme.colorScheme.error)
                        if (err.contains("Госуслуги") || err.contains("истёк")) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = login) { Text("Войти заново") }
                        }
                    }
                }
            }
        }

        val finals = st.grades.filter { it.isFinal }
        if (finals.isNotEmpty()) {
            item { SectionLabel("Итоговые", Modifier.padding(top = 8.dp, start = 4.dp)) }
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        finals.groupBy { it.subject }.toList().sortedBy { it.first.lowercase() }.forEach { (subj, list) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(subj, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                list.sortedBy { it.date }.forEach { g -> Spacer(Modifier.width(6.dp)); GradeChip(g) { openGrade = g } }
                            }
                        }
                    }
                }
            }
        }
        if (AverageStats.weekly(st.grades, AppClock.today()).count { it.avg != null } >= 2) {
            item { AverageChartCard(st.grades) }
        }
        val bySubject = st.grades.groupBy { it.subject }.toList()
            .sortedBy { it.first.lowercase() }
        if (bySubject.isEmpty()) {
            item { InfoCard("Пока без оценок", "Как только учитель поставит оценку, она появится здесь.") }
        }
        val lacking = norms.filter { it.missing > 0 }.sortedByDescending { it.missing }
        if (lacking.isNotEmpty()) {
            item { SectionLabel("Не хватает оценок · ${norms.firstOrNull()?.periodName ?: ""}", Modifier.padding(top = 8.dp, start = 4.dp)) }
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        lacking.forEach { n ->
                            Row(Modifier.fillMaxWidth().clickable { editNorm = n }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlowDot(subjectColor(data, n.subject), 7.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(n.subject, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${n.have} из ${n.need}", color = m.dim, style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(10.dp))
                                Text("−${n.missing}", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Text(
                            "По умолчанию за полугодие: 6 отметок при 1 уроке в неделю, 12 — при 2 и больше (за четверть вдвое меньше). Если в школе сказали другое — нажми на предмет и поставь своё число. Осталось ${norms.firstOrNull()?.daysLeft ?: 0} дн.",
                            style = MaterialTheme.typography.bodySmall, color = m.faint, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
        items(bySubject, key = { "s_" + it.first }) { (subj, list) ->
            val n = norms.firstOrNull { ru.raspis.app.diary.SubjectMatch.matches(it.subject, subj) }
            SubjectGrades(data, subj, list, n, onNorm = { editNorm = n }, onForecast = { forecast = subj to list }) { openGrade = it }
        }

        val today = AppClock.today()
        val upcoming = st.tasks.filter { (runCatching { LocalDate.parse(it.date) }.getOrNull() ?: today) >= today.minusDays(7) }
            .sortedWith(compareByDescending<ru.raspis.app.diary.DiaryTask> { it.date >= today.toString() }.thenBy { if (it.date >= today.toString()) it.date else "" }.thenByDescending { it.date })
        if (upcoming.isNotEmpty()) {
            item { SectionLabel("Задания из дневника", Modifier.padding(top = 12.dp, start = 4.dp)) }
            items(upcoming, key = { "t_" + it.date + it.subject + it.text.hashCode() }) { t ->
                val d = LocalDate.parse(t.date)
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlowDot(subjectColor(data, t.subject), 7.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(t.subject, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(if (d < today) fmtDate(d) else relDay(d, today), style = MaterialTheme.typography.labelMedium, color = m.dim)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(t.text, style = MaterialTheme.typography.bodyMedium)
                        if (!t.matched) {
                            Text("нет такого урока в расписании на ${fmtDate(d)}", style = MaterialTheme.typography.bodySmall, color = m.faint)
                        }
                    }
                }
            }
        }

        item {
            Column(Modifier.padding(top = 12.dp, start = 4.dp)) {
                Text("Сколько оценок не хватает — считать", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf("half" to "За полугодие", "quarter" to "За четверть", "off" to "Не показывать").forEach { (k, label) ->
                        MonoPill(label, data.gradePeriod == k) { ru.raspis.app.data.Repo.update(ctx) { it.copy(gradePeriod = k) } }
                    }
                }
            }
        }
        item {
            TextButton(onClick = { confirmLogout = true }, modifier = Modifier.padding(top = 12.dp)) { Text("Отключить дневник") }
        }
    }

    openGrade?.let { g -> GradeDetailsDialog(g) { openGrade = null } }
    forecast?.let { (subj, list) -> GradeForecastDialog(subj, list) { forecast = null } }

    editNorm?.let { n ->
        var value by remember(n.subject) { mutableStateOf(n.need.toString()) }
        AlertDialog(
            onDismissRequest = { editNorm = null },
            title = { Text("Норма: ${n.subject}") },
            text = {
                Column {
                    Text("Сколько отметок нужно за полугодие. Уроков в неделю: ${n.perWeek}.", color = m.dim)
                    Spacer(Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = value, onValueChange = { v -> value = v.filter { it.isDigit() }.take(2) },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val v = value.toIntOrNull()
                    if (v != null && v > 0) ru.raspis.app.data.Repo.update(ctx) { it.copy(gradeNorms = it.gradeNorms + (n.subject to v)) }
                    editNorm = null
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = {
                    ru.raspis.app.data.Repo.update(ctx) { it.copy(gradeNorms = it.gradeNorms - n.subject) }
                    editNorm = null
                }) { Text("По умолчанию") }
            },
        )
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Отключить дневник?") },
            text = { Text("Оценки пропадут с телефона, а уже перенесённая домашка останется.") },
            confirmButton = { TextButton(onClick = { confirmLogout = false; DiarySync.logout(ctx) }) { Text("Отключить") } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Отмена") } },
        )
    }
}

private fun syncText(ms: Long): String {
    if (ms == 0L) return "ещё не обновлялось"
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val d = t.toLocalDate()
    return "обновлено " + (if (d == AppClock.today()) "" else fmtDate(d) + " ") + "в %02d:%02d".format(t.hour, t.minute)
}

@Composable
private fun SubjectGrades(data: AppData, subject: String, list: List<Grade>, norm: GradeNorms.Norm?, onNorm: () -> Unit, onForecast: () -> Unit, onGrade: (Grade) -> Unit) {
    val m = LocalMono.current
    val avg = DiarySync.average(list)
    MonoCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(subject, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(avg?.let { "%.2f".format(it) } ?: "", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                list.sortedByDescending { it.date }.take(30).forEach { g -> GradeChip(g) { onGrade(g) } }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (norm != null) {
                    Text(
                        "${norm.periodName}: ${norm.have} из ${norm.need}" + if (norm.missing > 0) " · не хватает ${norm.missing}" else " · норма есть",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (norm.missing > 0) MaterialTheme.colorScheme.error else m.dim,
                        modifier = Modifier.weight(1f).clickable(onClick = onNorm),
                    )
                } else Spacer(Modifier.weight(1f))
                if (list.any { it.numeric != null }) {
                    Text(
                        "Прогноз →", style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onForecast).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun GradeChip(g: Grade, onClick: () -> Unit) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(10.dp)
    val strong = (g.numeric ?: 0) >= 4
    Box(
        Modifier.size(width = 36.dp, height = 40.dp).clip(shape)
            .background(if (strong) m.accent else Color.Transparent)
            .border(1.dp, if (strong) m.accent else m.border, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(g.value.take(3), color = if (strong) m.onAccent else m.text, style = MaterialTheme.typography.titleMedium)
    }
}


/**
 * Минимум отметок за полугодие (10–11 классы аттестуются по полугодиям).
 * По умолчанию: 1 урок в неделю — 6 отметок, 2 и больше — 12 (так говорят в школе 478 про историю
 * и обществознание по 2 урока). Для любого предмета норму можно поменять вручную.
 */
object GradeNorms {
    fun needFor(perWeek: Int) = if (perWeek <= 1) 6 else 12

    data class Norm(val subject: String, val perWeek: Int, val need: Int, val have: Int, val periodName: String, val daysLeft: Int) {
        val missing get() = (need - have).coerceAtLeast(0)
    }

    fun compute(data: AppData, grades: List<Grade>, today: LocalDate): List<Norm> {
        if (data.gradePeriod == "off") return emptyList()
        val quarter = data.gradePeriod == "quarter"
        val firstHalf = today.monthValue >= 8
        var start = if (firstHalf) LocalDate.of(today.year, 9, 1) else LocalDate.of(today.year, 1, 1)
        var end = if (firstHalf) LocalDate.of(today.year, 12, 30) else LocalDate.of(today.year, 5, 26)
        var name = if (firstHalf) "1-е полугодие" else "2-е полугодие"
        if (quarter) {
            // четверти — промежутки между каникулами
            val hol = data.holidays.mapNotNull { h -> runCatching { LocalDate.parse(h.start) to LocalDate.parse(h.end) }.getOrNull() }.sortedBy { it.first }
            hol.lastOrNull { it.second < today && it.second >= start.minusDays(1) }?.let { start = it.second.plusDays(1) }
            hol.firstOrNull { it.first > today && it.first <= end.plusDays(14) }?.let { end = it.first.minusDays(1) }
            val month = start.monthValue
            name = when {
                month in 8..10 -> "1-я четверть"
                month in 11..12 -> "2-я четверть"
                month in 1..3 -> "3-я четверть"
                else -> "4-я четверть"
            }
        }
        val days = if (data.showSaturday) 6 else 5
        val perWeek = linkedMapOf<String, Int>()
        data.schedule.days.take(days).flatten().filter { !it.isEmpty }.forEach { perWeek[it.subject.trim()] = (perWeek[it.subject.trim()] ?: 0) + 1 }
        val inPeriod = grades.filter { g ->
            g.numeric != null && runCatching { val d = LocalDate.parse(g.date); d >= start && d <= end }.getOrDefault(false)
        }
        val left = java.time.temporal.ChronoUnit.DAYS.between(today, end).toInt().coerceAtLeast(0)
        val skip = setOf("рв", "разговоры о важном", "профориентация", "ип", "индивидуальный проект")
        return perWeek.filter { ru.raspis.app.diary.SubjectMatch.norm(it.key) !in skip }.map { (subj, n) ->
            val have = inPeriod.count { ru.raspis.app.diary.SubjectMatch.matches(subj, it.subject) }
            val def = needFor(n).let { if (quarter) it / 2 else it }
            Norm(subj, n, data.gradeNorms[subj] ?: def, have, name, left)
        }
    }
}

@Composable
internal fun GradeDetailsDialog(g: Grade, onDismiss: () -> Unit) {
    val m = LocalMono.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${g.value} · ${g.subject}") },
        text = {
            Column {
                if (g.date.isNotEmpty()) Text(runCatching { val d = LocalDate.parse(g.date); "${ru.raspis.app.data.dayName(d)}, ${fmtDate(d)}" }.getOrDefault(g.date))
                if (g.type.isNotEmpty()) Text("За что: ${g.type}", modifier = Modifier.padding(top = 6.dp))
                if (g.comment.isNotEmpty()) Text("Комментарий: ${g.comment}", modifier = Modifier.padding(top = 6.dp))
                if (g.type.isEmpty() && g.comment.isEmpty()) Text("Дневник не указал, за что оценка.", color = m.dim, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Ок") } },
    )
}
