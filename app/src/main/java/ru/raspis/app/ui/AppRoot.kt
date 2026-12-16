package ru.raspis.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.ui.text.style.TextDecoration
import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.sp
import ru.raspis.app.data.lessonsWord
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Homework
import ru.raspis.app.data.Palette
import ru.raspis.app.data.Repo
import ru.raspis.app.data.Schedule
import ru.raspis.app.data.Slot
import ru.raspis.app.data.dayName
import ru.raspis.app.data.dayShort
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.fmtDuration
import ru.raspis.app.data.fmtRange
import ru.raspis.app.data.fmtTime
import ru.raspis.app.data.relDay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

@Composable
fun subjectColor(data: AppData, subject: String): Color =
    Color(if (isSystemInDarkTheme()) Palette.dark(data, subject) else Palette.light(data, subject))

/** Текущее время, обновляется каждые 20 секунд. */
@Composable
fun rememberNow(): LocalDateTime {
    var now by remember { mutableStateOf(AppClock.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(20_000); now = AppClock.now()
        }
    }
    return now
}

data class SheetTarget(val date: LocalDate, val no: Int, val auto: Boolean)

/** Полноэкранный редактор: ручная правка или проверка распознанного фото. */
data class EditorRequest(val schedule: Schedule, val fromPhoto: Boolean, val raw: String = "", val friend: Boolean = false)

@Composable
fun AppRoot(requests: MutableStateFlow<OpenRequest?>) {
    val ctx = LocalContext.current
    val data by Repo.state(ctx).collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<SheetTarget?>(null) }
    var editor by remember { mutableStateOf<EditorRequest?>(null) }
    var focus by remember { mutableStateOf<Pair<LocalDate, Long>?>(null) }
    val req by requests.collectAsState()

    LaunchedEffect(req) {
        val r = req ?: return@LaunchedEffect
        when (r.tab) {
            "hw" -> tab = 1
            "grades" -> tab = 2
            "diary" -> tab = 4
            "settings" -> tab = 3
            "editor" -> editor = EditorRequest(data.schedule, fromPhoto = false)
        }
        r.importCode?.let { code ->
            val sch = ru.raspis.app.share.ScheduleShare.decode(code)
            if (sch != null) editor = EditorRequest(sch, fromPhoto = false)
            else android.widget.Toast.makeText(ctx, "Не получилось прочитать код расписания", android.widget.Toast.LENGTH_LONG).show()
        }
        if (r.date != null) {
            tab = 0; focus = r.date to r.nonce
            if (r.lessonNo != null) sheet = SheetTarget(r.date, r.lessonNo, auto = true)
        }
        requests.value = null
    }

    var onboarding by remember { mutableStateOf(Onboarding.shouldShow(ctx)) }
    var whatsNew by remember { mutableStateOf(!onboarding && WhatsNew.shouldShow(ctx)) }
    if (onboarding) OnboardingDialog { Onboarding.markDone(ctx); WhatsNew.markSeen(ctx); onboarding = false }
    if (whatsNew) WhatsNewDialog { WhatsNew.markSeen(ctx); whatsNew = false }
    var crash by remember { mutableStateOf(ru.raspis.app.report.BugReport.pendingCrash(ctx)) }
    crash?.let { c ->
        AlertDialog(
            onDismissRequest = { ru.raspis.app.report.BugReport.clearCrash(ctx); crash = null },
            title = { Text("Приложение вылетело") },
            text = { Text("Прости! Отправь отчёт куда удобно (Telegram, почта, чат с Claude) — входить никуда не нужно. По нему исправлю.") },
            confirmButton = { TextButton(onClick = { crash = null; ru.raspis.app.report.BugReport.share(ctx, "Приложение вылетело", c) }) { Text("Отправить") } },
            dismissButton = { TextButton(onClick = { ru.raspis.app.report.BugReport.clearCrash(ctx); crash = null }) { Text("Не надо") } },
        )
    }

    val ed = editor
    if (ed != null) {
        BackHandler { editor = null }
        EditorScreen(data = data, request = ed, onClose = { editor = null })
        return
    }

    MonoBackground {
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            when (tab) {
                0 -> ScheduleScreen(
                    data, focus,
                    onManual = { editor = EditorRequest(data.schedule, fromPhoto = false) },
                    onSettings = { tab = 3 },
                ) { s -> sheet = SheetTarget(s.date, s.no, auto = true) }
                1 -> HomeworkScreen(data, onOpen = { d, n, auto -> sheet = SheetTarget(d, n, auto) })
                2 -> GradesScreen(data)
                4 -> DiaryScreen(data) { d, n -> sheet = SheetTarget(d, n, auto = false) }
                else -> SettingsScreen(data, onEdit = { editor = it })
            }
        }
        MonoNavBar(tab, { tab = it }, Modifier.align(Alignment.BottomCenter))
    }

    sheet?.let { t ->
        LessonSheet(data, t) { sheet = null }
    }
    AutoUpdatePrompt()
}

/** Отступ снизу под плавающую панель. */
val BottomBarSpace = 120.dp

// ================= Расписание =================

@Composable
fun ScheduleScreen(
    data: AppData,
    focus: Pair<LocalDate, Long>?,
    onManual: () -> Unit = {},
    onSettings: () -> Unit = {},
    onLesson: (Slot) -> Unit,
) {
    val m = LocalMono.current
    val now = rememberNow()
    val initial = remember(focus) { focus?.first ?: DayLogic.view(data, now).date }
    var selected by remember(initial) { mutableStateOf(initial) }
    val weekStart = selected.minusDays((selected.dayOfWeek.value - 1).toLong())
    val dayCount = if (data.showSaturday) 6 else 5
    val today = now.toLocalDate()
    val holiday = DayLogic.holidayOn(data, selected)
    val slots = DayLogic.slotsFor(data, selected)
    val minute = now.hour * 60 + now.minute
    val isTodaySel = selected == today
    var overslept by remember { mutableStateOf(false) }
    if (overslept) OversleepDialog(data, now) { overslept = false }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = BottomBarSpace),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(Modifier.padding(start = 4.dp, top = 8.dp)) {
                Text(data.schedule.title, style = MaterialTheme.typography.labelLarge, color = m.dim)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GradientText(dayName(selected), MaterialTheme.typography.headlineLarge.copy(fontSize = 38.sp), Modifier.weight(1f))
                    RoundIcon(Icons.Filled.KeyboardArrowLeft, "Неделя назад") { selected = selected.minusWeeks(1) }
                    Spacer(Modifier.width(8.dp))
                    RoundIcon(Icons.Filled.KeyboardArrowRight, "Неделя вперёд") { selected = selected.plusWeeks(1) }
                }
                val sub = buildString {
                    append(relDay(selected, today).replaceFirstChar { it.uppercase() })
                    if (slots.isNotEmpty()) {
                        append(" · ").append(lessonsWord(slots.size))
                        append(" · ").append(fmtTime(slots.first().bell.start)).append("–").append(fmtTime(slots.last().bell.end))
                    }
                }
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = m.dim)
                DayLogic.holidayCountdown(data, today, long = true)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = m.faint)
                }
                if (isTodaySel && slots.isNotEmpty() && minute < slots.first().bell.start + 120 && DayLogic.oversleep(data, now) != null) {
                    MonoPill("Проспал?", false, Modifier.padding(top = 8.dp)) { overslept = true }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0 until dayCount) {
                    val d = weekStart.plusDays(i.toLong())
                    DayChip(d, d == selected, d == today, Modifier.weight(1f)) { selected = d }
                }
            }
        }

        if (data.schedule.days.all { d -> d.all { it.isEmpty } }) {
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(22.dp)) {
                        Text("Добавь своё расписание", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Сфотографируй расписание — я распознаю его сам. Или вставь код от одноклассника, или заполни вручную.",
                            color = m.dim,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text("С фото или по коду") }
                        Spacer(Modifier.height(6.dp))
                        androidx.compose.material3.OutlinedButton(onClick = onManual, modifier = Modifier.fillMaxWidth()) { Text("Заполнить вручную") }
                    }
                }
            }
        } else if (holiday != null) {
            item { InfoCard(holiday.name, "${fmtDate(LocalDate.parse(holiday.start))} – ${fmtDate(LocalDate.parse(holiday.end))}. Отдыхай!") }
        } else if (slots.isEmpty()) {
            item {
                InfoCard(
                    "Уроков нет",
                    if (selected.dayOfWeek == DayOfWeek.SUNDAY || selected.dayOfWeek == DayOfWeek.SATURDAY) "Выходной" else "В этот день пусто",
                )
            }
        }

        // «Сейчас» / «Далее» — большая светящаяся карточка
        val cur = if (isTodaySel) slots.firstOrNull { minute >= it.bell.start && minute < it.bell.end } else null
        val nextUp = if (isTodaySel && cur == null) slots.firstOrNull { it.bell.start > minute } else null
        val hero = cur ?: nextUp
        if (hero != null) {
            item(key = "hero") { NowHero(data, hero, inLesson = cur != null, minute = minute) { onLesson(hero) } }
        }

        items(slots.filter { it != hero }, key = { it.no }) { s ->
            val past = isTodaySel && minute >= s.bell.end
            LessonCard(data, s, past) { onLesson(s) }
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, desc: String, onClick: () -> Unit) {
    val m = LocalMono.current
    Box(
        Modifier.size(40.dp).clip(CircleShape).border(1.dp, m.border, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, tint = m.text) }
}

@Composable
private fun DayChip(d: LocalDate, selected: Boolean, isToday: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(20.dp)
    val glow = if (m.dark) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.35f)
    Column(
        modifier
            .then(if (selected && Build.VERSION.SDK_INT >= 28) Modifier.shadow(14.dp, shape, ambientColor = glow, spotColor = glow) else Modifier)
            .clip(shape)
            .background(
                if (selected) Brush.verticalGradient(if (m.dark) listOf(Color.White, Color(0xFFCFCFCF)) else listOf(Color(0xFF1A1A1A), Color(0xFF000000)))
                else Brush.verticalGradient(listOf(m.cardTop, m.card)),
            )
            .border(1.dp, if (selected) Color.Transparent else m.border, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val fg = if (selected) m.onAccent else m.text
        Text(dayShort(d.dayOfWeek), color = if (selected) m.onAccent.copy(alpha = 0.7f) else m.dim, style = MaterialTheme.typography.labelMedium)
        Text("${d.dayOfMonth}", color = fg, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.size(4.dp).clip(CircleShape).background(if (isToday) (if (selected) m.onAccent else m.accent) else Color.Transparent))
    }
}

@Composable
fun InfoCard(title: String, text: String) {
    val m = LocalMono.current
    MonoCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(22.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = m.text)
            Spacer(Modifier.height(4.dp))
            Text(text, color = m.dim)
        }
    }
}

@Composable
private fun NowHero(data: AppData, s: Slot, inLesson: Boolean, minute: Int, onClick: () -> Unit) {
    val m = LocalMono.current
    HeroCard(Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = onClick) {
        Column(Modifier.padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (inLesson) "СЕЙЧАС" else "ДАЛЕЕ",
                    style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp),
                    color = m.heroDim, modifier = Modifier.weight(1f),
                )
                Text("${s.no} урок", style = MaterialTheme.typography.labelLarge, color = m.heroDim)
            }
            Spacer(Modifier.height(6.dp))
            Text(s.lesson.subject, style = MaterialTheme.typography.headlineMedium, color = m.heroText, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append(fmtRange(s.bell))
                    if (s.lesson.room.isNotBlank()) append("  ·  каб. ${s.lesson.room}")
                },
                style = MaterialTheme.typography.titleMedium, color = m.heroText.copy(alpha = 0.75f),
            )
            Spacer(Modifier.height(16.dp))
            if (inLesson) {
                val p = ((minute - s.bell.start) / (s.bell.end - s.bell.start).toFloat()).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(m.heroText.copy(alpha = 0.15f))) {
                    Box(Modifier.fillMaxWidth(p).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(m.heroText))
                }
                Spacer(Modifier.height(8.dp))
                Text("до звонка ${fmtDuration(s.bell.end - minute)}", style = MaterialTheme.typography.labelLarge, color = m.heroText)
            } else {
                Text("через ${fmtDuration(s.bell.start - minute)}", style = MaterialTheme.typography.labelLarge, color = m.heroText)
            }
            val hw = s.homework
            if (hw != null && !hw.done) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(m.heroText.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(m.heroText))
                    Spacer(Modifier.width(8.dp))
                    Text(hw.summary(), color = m.heroText, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun LessonCard(data: AppData, s: Slot, past: Boolean, onClick: () -> Unit) {
    val m = LocalMono.current
    val diary by ru.raspis.app.diary.DiarySync.state(LocalContext.current).collectAsState()
    val a = if (past) 0.4f else 1f
    MonoCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(56.dp)) {
                Text(fmtTime(s.bell.start), style = MaterialTheme.typography.titleMedium, color = m.text.copy(alpha = a))
                Text(fmtTime(s.bell.end), style = MaterialTheme.typography.bodySmall, color = m.dim.copy(alpha = a))
            }
            Box(Modifier.width(1.dp).height(36.dp).background(m.border))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlowDot(subjectColor(data, s.lesson.subject).copy(alpha = a), 7.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        s.lesson.subject, style = MaterialTheme.typography.titleMedium, color = m.text.copy(alpha = a),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    // оценки из дневника за этот день
                    val ds = s.date.toString()
                    val marks = diary.grades.filter { it.date == ds && ru.raspis.app.diary.SubjectMatch.matches(s.lesson.subject, it.subject) }
                    marks.take(3).forEach { g ->
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(7.dp)).background(m.accent).padding(horizontal = 6.dp, vertical = 1.dp),
                        ) { Text(g.value.take(3), color = m.onAccent, style = MaterialTheme.typography.labelMedium) }
                    }
                }
                val sub = buildString {
                    append("${s.no} урок")
                    if (s.lesson.room.isNotBlank()) append("  ·  каб. ${s.lesson.room}")
                }
                Text(sub, style = MaterialTheme.typography.bodySmall, color = m.dim.copy(alpha = a), modifier = Modifier.padding(start = 15.dp))
                val hw = s.homework
                if (hw != null) {
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.padding(start = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!hw.done) GlowDot(m.accent, 5.dp)
                        Text(
                            (if (hw.done) "✓  " else "  ") + hw.summary(),
                            style = MaterialTheme.typography.bodySmall,
                            color = (if (hw.done) m.dim else m.text).copy(alpha = if (past) 0.6f else 0.9f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// ================= Домашка =================

@Composable
fun HomeworkScreen(data: AppData, onOpen: (LocalDate, Int, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val today = AppClock.today()
    // Неделя: по умолчанию текущая (в воскресенье — следующая, она нужнее)
    val baseMonday = remember(today) {
        val mon = today.minusDays((today.dayOfWeek.value - 1).toLong())
        if (today.dayOfWeek == DayOfWeek.SUNDAY) mon.plusWeeks(1) else mon
    }
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    val monday = baseMonday.plusWeeks(weekOffset.toLong())
    val sunday = monday.plusDays(6)
    fun dateOf(hw: Homework) = runCatching { LocalDate.parse(hw.date) }.getOrNull()
    val inWeek = data.homework.filter { h -> dateOf(h)?.let { it in monday..sunday } == true }
    val byDay = inWeek.groupBy { dateOf(it)!! }.toSortedMap()
    val weekTodo = inWeek.count { !it.done }
    val overdue = data.homework.filter { h -> !h.done && dateOf(h)?.let { it < today && it < monday } == true }
        .sortedWith(compareBy({ it.date }, { it.lessonNo }))
    var pick by remember { mutableStateOf(false) }
    var showOverdue by rememberSaveable { mutableStateOf(false) }
    var dragX by remember { mutableStateOf(0f) }
    val m = LocalMono.current

    Box(Modifier.fillMaxSize()) {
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
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 20.dp, bottom = BottomBarSpace + 72.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Column(Modifier.padding(start = 4.dp, bottom = 4.dp)) {
                    Text(
                        if (inWeek.isEmpty()) "заданий нет" else if (weekTodo == 0) "всё сделано" else "осталось $weekTodo",
                        style = MaterialTheme.typography.labelLarge, color = m.dim,
                    )
                    GradientText("Домашка", MaterialTheme.typography.headlineLarge.copy(fontSize = 38.sp))
                }
            }
            item {
                MonoCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    // точки по дням: сколько заданий и всё ли сделано
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        for (i in 0..5) {
                            val d = monday.plusDays(i.toLong())
                            val list = byDay[d].orEmpty()
                            val left = list.count { !it.done }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                Text(
                                    dayShort(d.dayOfWeek), style = MaterialTheme.typography.labelMedium,
                                    color = if (d == today) m.text else m.dim,
                                    fontWeight = if (d == today) FontWeight.Bold else FontWeight.Normal,
                                )
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier.size(22.dp).clip(CircleShape)
                                        .background(if (list.isNotEmpty() && left == 0) m.accent else Color.Transparent)
                                        .border(1.dp, if (list.isEmpty()) m.border else m.dim, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        list.isEmpty() -> {}
                                        left == 0 -> Text("✓", color = m.onAccent, style = MaterialTheme.typography.labelSmall)
                                        else -> Text("$left", style = MaterialTheme.typography.labelSmall, color = m.text)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (weekOffset >= 0 && overdue.isNotEmpty()) {
                item {
                    MonoCard(Modifier.fillMaxWidth(), onClick = { showOverdue = !showOverdue }) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Не сделано с прошлых недель: ${overdue.size}",
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            Text(if (showOverdue) "скрыть" else "показать", style = MaterialTheme.typography.labelMedium, color = m.dim)
                        }
                    }
                }
                if (showOverdue) items(overdue, key = { "o" + it.id }) { hw -> HomeworkItem(data, hw, today, onOpen) { Repo.setHomeworkDone(ctx, hw.id, it) } }
            }
            if (byDay.isEmpty()) {
                item {
                    InfoCard(
                        "На этой неделе пусто",
                        if (weekOffset < 0) "Заданий за эту неделю нет." else "Нажми на урок в расписании или на кнопку внизу, чтобы записать задание.",
                    )
                }
            }
            byDay.forEach { (d, list) ->
                item(key = "d$d") {
                    Row(Modifier.padding(start = 4.dp, top = 10.dp), verticalAlignment = Alignment.Bottom) {
                        Text(dayName(d), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            fmtDate(d) + when (d) { today -> " · сегодня"; today.plusDays(1) -> " · завтра"; else -> "" },
                            style = MaterialTheme.typography.labelMedium, color = m.dim, modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                }
                items(list.sortedWith(compareBy({ it.done }, { it.lessonNo })), key = { it.id }) { hw ->
                    HomeworkItem(data, hw, today, onOpen, showDate = false) { Repo.setHomeworkDone(ctx, hw.id, it) }
                }
            }
            if (data.homework.any { it.done }) {
                item {
                    TextButton(
                        onClick = {
                            val photos = data.homework.filter { it.done }.flatMap { it.photos }
                            Repo.update(ctx) { d -> d.copy(homework = d.homework.filterNot { it.done }) }
                            ru.raspis.app.data.HwPhotos.delete(ctx, photos)
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    ) { Text("Удалить все сделанные", color = m.dim) }
                }
            }
        }
        val mono = LocalMono.current
        val fabShape = RoundedCornerShape(28.dp)
        val fabGlow = if (mono.dark) Color.White.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.4f)
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = BottomBarSpace - 8.dp)
                .then(if (Build.VERSION.SDK_INT >= 28) Modifier.shadow(20.dp, fabShape, ambientColor = fabGlow, spotColor = fabGlow) else Modifier)
                .clip(fabShape)
                .background(Brush.linearGradient(if (mono.dark) listOf(Color.White, Color(0xFFBDBDBD)) else listOf(Color(0xFF0A0A0A), Color(0xFF3A3A3A))))
                .clickable { pick = true }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Edit, null, tint = mono.onAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Записать ДЗ", color = mono.onAccent, style = MaterialTheme.typography.labelLarge)
        }
    }

    if (pick) {
        val subjects = data.schedule.subjects()
        AlertDialog(
            onDismissRequest = { pick = false },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pick = false }) { Text("Отмена") } },
            title = { Text("По какому предмету?") },
            text = {
                LazyColumn {
                    items(subjects) { subj ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                pick = false
                                val now = AppClock.now()
                                val minute = now.hour * 60 + now.minute
                                val startedNo = DayLogic.slotsFor(data, today).lastOrNull { it.bell.start <= minute }?.no ?: 0
                                val slot = DayLogic.nextOccurrence(data, subj, today, startedNo)
                                if (slot != null) onOpen(slot.date, slot.no, false)
                            }.padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(subjectColor(data, subj)))
                            Spacer(Modifier.width(12.dp))
                            Text(subj)
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun HomeworkItem(data: AppData, hw: Homework, today: LocalDate, onOpen: (LocalDate, Int, Boolean) -> Unit, showDate: Boolean = true, onDone: (Boolean) -> Unit) {
    val m = LocalMono.current
    val date = runCatching { LocalDate.parse(hw.date) }.getOrDefault(today)
    val overdue = !hw.done && date < today
    MonoCard(Modifier.fillMaxWidth(), onClick = { onOpen(date, hw.lessonNo, false) }) {
        Row(Modifier.padding(start = 14.dp, end = 16.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            // круглый чекбокс
            Box(
                Modifier.size(26.dp).clip(CircleShape)
                    .background(if (hw.done) m.accent else Color.Transparent)
                    .border(1.5.dp, if (hw.done) m.accent else m.dim, CircleShape)
                    .clickable { onDone(!hw.done) },
                contentAlignment = Alignment.Center,
            ) { if (hw.done) Text("✓", color = m.onAccent, style = MaterialTheme.typography.labelLarge) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlowDot(subjectColor(data, hw.subject), 7.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(hw.subject, style = MaterialTheme.typography.titleSmall, color = if (hw.done) m.dim else m.text, modifier = Modifier.weight(1f))
                    if (showDate || overdue) Text(
                        if (overdue) "просрочено" else relDay(date, today),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (overdue) MaterialTheme.colorScheme.error else m.dim,
                    )
                }
                Spacer(Modifier.height(4.dp))
                if (hw.text.isNotBlank()) {
                    Text(
                        hw.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (hw.done) m.faint else m.text.copy(alpha = 0.9f),
                        textDecoration = if (hw.done) TextDecoration.LineThrough else null,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hw.photos.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        hw.photos.take(4).forEach { PhotoThumb(it, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)), size = 120) }
                        if (hw.photos.size > 4) Text("+${hw.photos.size - 4}", color = m.dim, modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
            }
        }
    }
}

internal fun weekRange(a: LocalDate, b: LocalDate): String =
    if (a.month == b.month) "${a.dayOfMonth}–${fmtDate(b)}" else "${fmtDate(a)} – ${fmtDate(b)}"

@Composable
private fun OversleepDialog(data: AppData, now: LocalDateTime, onDismiss: () -> Unit) {
    val m = LocalMono.current
    val o = DayLogic.oversleep(data, now)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Проспал?") },
        text = {
            Column {
                if (o == null) {
                    Text("Сегодня уроки уже закончились.")
                } else {
                    Text(
                        "Если начнёшь собираться сейчас (сборы и дорога — ${data.commuteMin} мин), будешь в школе в ${fmtTime(o.arrival)}.",
                        color = m.dim,
                    )
                    Spacer(Modifier.height(14.dp))
                    val t = o.target
                    if (t != null) {
                        Text("Успеваешь к ${t.no} уроку", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${t.lesson.subject} в ${fmtTime(t.bell.start)}" + (t.lesson.room.takeIf { it.isNotBlank() }?.let { ", каб. $it" } ?: ""),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (o.slackMin == 0) "Впритык — выходи прямо сейчас." else "В запасе ${o.slackMin} мин.",
                            color = m.dim, modifier = Modifier.padding(top = 4.dp),
                        )
                    } else {
                        Text("Ни к одному уроку целиком уже не успеть.", style = MaterialTheme.typography.titleMedium)
                    }
                    o.lateFor?.let { l ->
                        Text(
                            "На ${l.no} урок (${l.lesson.subject}) опоздаешь на ${o.lateBy} мин.",
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    Text(
                        "Время сборов меняется в Настройки → «Утро».",
                        style = MaterialTheme.typography.bodySmall, color = m.faint, modifier = Modifier.padding(top = 14.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Понятно") } },
    )
}
