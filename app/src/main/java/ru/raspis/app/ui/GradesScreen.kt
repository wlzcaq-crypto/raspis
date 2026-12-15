package ru.raspis.app.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
    val connected = st.educationId.isNotEmpty() && DiaryApi.token(ctx) != null
    val login = { ctx.startActivity(Intent(ctx, DiaryLoginActivity::class.java)) }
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
                    if (connected) listOf(st.studentName, st.group).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Электронный дневник СПб" }
                    else "Электронный дневник СПб",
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
                            "Домашка из «Петербургского образования» сама появится в уроках, а оценки — здесь, с уведомлением о каждой новой.\n\n" +
                                "Вход — через Госуслуги на их собственной странице. Пароль вводишь только там, приложение его не видит и не хранит: остаётся лишь ключ сессии дневника на телефоне.",
                            color = m.dim,
                        )
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = login, modifier = Modifier.fillMaxWidth()) { Text("Войти через Госуслуги") }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Это неофициальное подключение к сайту дневника: если сайт изменится, синхронизация может временно сломаться — я её поправлю в обновлении.",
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
                        if (err.contains("Госуслуги")) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = login) { Text("Войти заново") }
                        }
                    }
                }
            }
        }

        val bySubject = st.grades.groupBy { it.subject }.toList()
            .sortedBy { it.first.lowercase() }
        if (bySubject.isEmpty()) {
            item { InfoCard("Пока без оценок", "Как только учитель поставит оценку, она появится здесь.") }
        }
        items(bySubject, key = { "s_" + it.first }) { (subj, list) -> SubjectGrades(data, subj, list) }

        val today = AppClock.today()
        val upcoming = st.tasks.filter { (runCatching { LocalDate.parse(it.date) }.getOrNull() ?: today) >= today }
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
                            Text(relDay(d, today), style = MaterialTheme.typography.labelMedium, color = m.dim)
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
            TextButton(onClick = { confirmLogout = true }, modifier = Modifier.padding(top = 12.dp)) { Text("Отключить дневник") }
        }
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
private fun SubjectGrades(data: AppData, subject: String, list: List<Grade>) {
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
                list.sortedByDescending { it.date }.take(30).forEach { g -> GradeChip(g) }
            }
        }
    }
}

@Composable
private fun GradeChip(g: Grade) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(10.dp)
    val strong = (g.numeric ?: 0) >= 4
    Box(
        Modifier.size(width = 36.dp, height = 40.dp).clip(shape)
            .background(if (strong) m.accent else Color.Transparent)
            .border(1.dp, if (strong) m.accent else m.border, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(g.value.take(3), color = if (strong) m.onAccent else m.text, style = MaterialTheme.typography.titleMedium)
    }
}
