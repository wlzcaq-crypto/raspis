package ru.raspis.app.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ru.raspis.app.data.AppData
import ru.raspis.app.data.Bell
import ru.raspis.app.data.Lesson
import ru.raspis.app.data.Repo
import ru.raspis.app.data.Schedule
import ru.raspis.app.data.fmtTime

private val dayTabs = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Звонки")

private fun parseTime(s: String): Int? {
    val m = Regex("""^\s*(\d{1,2})\s*[:.]\s*(\d{2})\s*$""").find(s) ?: return null
    val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
    if (h > 23 || mm > 59) return null
    return h * 60 + mm
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(data: AppData, request: EditorRequest, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val src = remember(request) { request.schedule.normalized() }
    var title by remember(request) { mutableStateOf(if (request.friend) "" else if (request.fromPhoto) data.schedule.title else src.title) }
    val days = remember(request) { src.days.map { it.toMutableStateList() }.toMutableStateList() }
    val starts = remember(request) { src.bells.map { fmtTime(it.start) }.toMutableStateList() }
    val ends = remember(request) { src.bells.map { fmtTime(it.end) }.toMutableStateList() }
    var tab by remember { mutableIntStateOf(0) }
    var showRaw by remember { mutableStateOf(false) }

    fun save() {
        val bells = starts.indices.map { i ->
            val s = parseTime(starts[i]); val e = parseTime(ends[i])
            if (s == null || e == null || e <= s) {
                Toast.makeText(ctx, "Проверь время ${i + 1}-го урока во вкладке «Звонки»", Toast.LENGTH_LONG).show()
                tab = 6
                return
            }
            Bell(s, e)
        }
        if (request.friend && title.isBlank()) {
            Toast.makeText(ctx, "Напиши имя друга", Toast.LENGTH_SHORT).show()
            return
        }
        val schedule = Schedule(title.ifBlank { "Моё расписание" }, bells, days.map { it.toList() }).normalized()
        if (request.friend) {
            Repo.update(ctx) { it.copy(friends = it.friends + ru.raspis.app.data.Friend(Repo.newId(), title.trim(), schedule)) }
            Toast.makeText(ctx, "Друг добавлен — сравнить можно в настройках", Toast.LENGTH_SHORT).show()
        } else {
            Repo.update(ctx) { it.copy(schedule = schedule) }
            Toast.makeText(ctx, "Расписание сохранено", Toast.LENGTH_SHORT).show()
        }
        onClose()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (request.friend) "Расписание друга" else if (request.fromPhoto) "Проверь расписание" else "Редактор") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть") } },
                actions = { TextButton(onClick = { save() }) { Text("Сохранить", fontWeight = FontWeight.Bold) } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 12.dp) {
                dayTabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    if (request.fromPhoto) {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                            Column(Modifier.padding(14.dp)) {
                                Text(
                                    "Вот что удалось распознать. Пройдись по дням и поправь ошибки. Пустое поле — нет урока.",
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "Скрыть распознанный текст" else "Показать распознанный текст") }
                                if (showRaw) Text(request.raw, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                            }
                        }
                    }
                }
                item {
                    OutlinedTextField(title, { title = it }, label = { Text(if (request.friend) "Имя друга" else "Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (tab < 6) {
                    val day = days[tab]
                    itemsIndexed(day) { i, lesson ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.width(54.dp)) {
                                Text("${i + 1}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(starts.getOrElse(i) { "" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedTextField(
                                lesson.subject, { day[i] = lesson.copy(subject = it) },
                                placeholder = { Text("—") }, singleLine = true, modifier = Modifier.weight(1f),
                                label = { Text("Предмет") },
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                lesson.room, { day[i] = lesson.copy(room = it) },
                                singleLine = true, modifier = Modifier.width(110.dp),
                                label = { Text("Каб.") },
                            )
                        }
                    }
                } else {
                    itemsIndexed(starts) { i, _ ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.width(36.dp))
                            OutlinedTextField(
                                starts[i], { starts[i] = it }, singleLine = true, modifier = Modifier.weight(1f),
                                label = { Text("Начало") }, isError = parseTime(starts[i]) == null,
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedTextField(
                                ends[i], { ends[i] = it }, singleLine = true, modifier = Modifier.weight(1f),
                                label = { Text("Конец") }, isError = parseTime(ends[i]) == null,
                            )
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val lastEnd = ends.lastOrNull()?.let { parseTime(it) } ?: (8 * 60 - 10)
                                starts.add(fmtTime(lastEnd + 10)); ends.add(fmtTime(lastEnd + 50))
                                days.forEach { it.add(Lesson()) }
                            }) { Text("+ урок") }
                            if (starts.size > 1) {
                                OutlinedButton(onClick = {
                                    starts.removeAt(starts.lastIndex); ends.removeAt(ends.lastIndex)
                                    days.forEach { if (it.isNotEmpty()) it.removeAt(it.lastIndex) }
                                }) { Text("− последний") }
                            }
                        }
                    }
                }
                item {
                    Button(onClick = { save() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Сохранить расписание") }
                }
            }
        }
    }
}

@Suppress("unused")
private fun emptyDays(n: Int) = List(6) { mutableStateListOf<Lesson>().apply { repeat(n) { add(Lesson()) } } }
