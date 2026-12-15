package ru.raspis.app.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.asImageBitmap
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import ru.raspis.app.data.relDay
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.mutableIntStateOf
import ru.raspis.app.notify.MuteController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.raspis.app.BuildConfig
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DefaultSchedule
import ru.raspis.app.data.Holiday
import ru.raspis.app.data.Palette
import ru.raspis.app.data.Repo
import ru.raspis.app.data.fmtDate
import ru.raspis.app.ocr.Ocr
import ru.raspis.app.widget.ScheduleWidgetReceiver
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    SectionLabel(title)
    MonoCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp)) { content() }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(data: AppData, onEdit: (EditorRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var addHoliday by remember { mutableStateOf(false) }
    var reportOpen by remember { mutableStateOf(false) }
    var pickEvening by remember { mutableStateOf(false) }
    var showNews by remember { mutableStateOf(false) }
    if (showNews) WhatsNewDialog { showNews = false }
    var showGuide by remember { mutableStateOf(false) }
    if (showGuide) OnboardingDialog { showGuide = false }
    val calendarPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.all { it }) Repo.update(ctx) { it.copy(lockCalendar = true) }
        else Toast.makeText(ctx, "Без доступа к календарю уроки туда не добавить", Toast.LENGTH_LONG).show()
    }
    var shareOpen by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    val pickQr = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val t = ru.raspis.app.share.ScheduleShare.readQr(ctx, uri)
            if (t == null) importError = "На картинке не нашёлся QR-код" else importText = t
        }
    }
    var colorFor by remember { mutableStateOf<String?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick++ }
    var pendingImport by remember { mutableStateOf<ByteArray?>(null) }

    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) { ru.raspis.app.data.Backup.export(ctx, uri) }
            }.isSuccess
            Toast.makeText(ctx, if (ok) "Бэкап сохранён" else "Не удалось сохранить файл", Toast.LENGTH_SHORT).show()
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val text = runCatching {
                withContext(Dispatchers.IO) { ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }
            }.getOrNull()
            if (text == null) Toast.makeText(ctx, "Не удалось прочитать файл", Toast.LENGTH_SHORT).show()
            else pendingImport = text
        }
    }

    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, "Без разрешения уведомления не придут", Toast.LENGTH_LONG).show()
    }

    var cropUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var cropFriend by remember { mutableStateOf(false) }
    fun runOcr(uri: android.net.Uri, rect: android.graphics.RectF?, friend: Boolean) {
        busy = true
        scope.launch {
            val res = runCatching { withContext(Dispatchers.Default) { Ocr.recognize(ctx, uri, data.schedule, rect) } }
            busy = false
            res.onSuccess { r ->
                if (r.found == 0) {
                    Toast.makeText(ctx, "Не нашёл уроков на фото. Попробуй обрезать поточнее или заполни вручную.", Toast.LENGTH_LONG).show()
                }
                val empty = data.schedule.copy(days = data.schedule.days.map { d -> d.map { ru.raspis.app.data.Lesson() } })
                val base = if (r.found > 0) r.schedule else if (friend) empty else data.schedule
                onEdit(EditorRequest(base, fromPhoto = true, raw = r.raw, friend = friend))
            }.onFailure {
                Toast.makeText(ctx, "Ошибка распознавания: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { cropFriend = false; cropUri = uri }
    }
    val pickFriendPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) { cropFriend = true; cropUri = uri }
    }
    cropUri?.let { u ->
        CropDialog(
            u, if (cropFriend) "Расписание друга" else "Твоё расписание",
            onDone = { rect -> cropUri = null; runOcr(u, rect, cropFriend) },
            onCancel = { cropUri = null },
        )
    }
    var compareWith by remember { mutableStateOf<ru.raspis.app.data.Friend?>(null) }
    compareWith?.let { f -> FriendCompareDialog(data, f) { compareWith = null } }
    var importForFriend by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(top = 20.dp, bottom = BottomBarSpace),
    ) {
        GradientText("Настройки", MaterialTheme.typography.headlineLarge.copy(fontSize = 38.sp), Modifier.padding(start = 4.dp))

        Section("Виджет") {
            Text("Растягивается: узкий показывает текущий урок, средний — сейчас и далее, большой — весь день.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = {
                scope.launch {
                    val ok = runCatching { GlanceAppWidgetManager(ctx).requestPinGlanceAppWidget(ScheduleWidgetReceiver::class.java) }.getOrDefault(false)
                    if (!ok) Toast.makeText(ctx, "Добавь вручную: долгое нажатие на рабочем столе → Виджеты → Расписание", Toast.LENGTH_LONG).show()
                }
            }) { Text("Добавить виджет на экран") }
        }

        Section("Уведомления") {
            SwitchRow("Напоминать перед уроком", "Предмет и кабинет", data.notifyEnabled) { on ->
                if (on && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                Repo.update(ctx) { it.copy(notifyEnabled = on) }
            }
            if (data.notifyEnabled) {
                Spacer(Modifier.height(8.dp))
                Text("За сколько минут", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in listOf(2, 5, 10)) {
                        FilterChip(selected = data.notifyMinutes == m, onClick = { Repo.update(ctx) { it.copy(notifyMinutes = m) } }, label = { Text("$m мин") })
                    }
                }
            }
        }

        Section("Утро") {
            var editCommute by remember { mutableStateOf(false) }
            Text("Сколько нужно, чтобы собраться и дойти до школы", style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val presets = listOf(20, 30, 40, 50, 60, 90)
                presets.forEach { v -> MonoPill("$v мин", data.commuteMin == v) { Repo.update(ctx) { it.copy(commuteMin = v) } } }
                MonoPill(if (data.commuteMin in presets) "Своё" else "${data.commuteMin} мин", data.commuteMin !in presets) { editCommute = true }
            }
            Text(
                "Нужно для «Проспал?» в расписании и для будильника.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
            SwitchRow(
                "Умный будильник",
                "Будит по первому уроку: за ${data.commuteMin + data.alarmExtraMin} мин до него. Нет уроков — молчит.",
                data.alarmEnabled,
            ) { on -> Repo.update(ctx) { it.copy(alarmEnabled = on) } }
            if (data.alarmEnabled) {
                Text("Будить ещё раньше на", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 10, 20, 30).forEach { v -> MonoPill(if (v == 0) "нет" else "$v мин", data.alarmExtraMin == v) { Repo.update(ctx) { it.copy(alarmExtraMin = v) } } }
                }
                val next = remember(data) { ru.raspis.app.notify.SmartAlarm.nextTime(ctx) }
                Text(
                    next?.let { "Следующий: ${relDay(it.toLocalDate()).replaceFirstChar { c -> c.uppercase() }} в %02d:%02d".format(it.hour, it.minute) } ?: "В ближайшие 3 недели уроков нет",
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp),
                )
                if (!ru.raspis.app.notify.SmartAlarm.canFullScreen(ctx)) {
                    TextButton(onClick = { runCatching { ctx.startActivity(ru.raspis.app.notify.SmartAlarm.fullScreenSettings(ctx)) } }) {
                        Text("Разрешить будильник на весь экран")
                    }
                }
            }
            if (editCommute) {
                var v by remember { mutableStateOf(data.commuteMin.toString()) }
                AlertDialog(
                    onDismissRequest = { editCommute = false },
                    title = { Text("Сборы и дорога") },
                    text = {
                        OutlinedTextField(
                            v, { t -> v = t.filter { it.isDigit() }.take(3) },
                            label = { Text("Минут") }, singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            v.toIntOrNull()?.takeIf { it in 5..240 }?.let { n -> Repo.update(ctx) { it.copy(commuteMin = n) } }
                            editCommute = false
                        }) { Text("Сохранить") }
                    },
                    dismissButton = { TextButton(onClick = { editCommute = false }) { Text("Отмена") } },
                )
            }
        }

        Section("Беззвучно на уроках") {
            val access = remember(resumeTick) { MuteController.hasSilentAccess(ctx) }
            SwitchRow(
                "Выключать звук на время урока",
                "Со звонком на урок — беззвучно, со звонком с урока — как было: звук, вибрация и прежняя громкость",
                data.muteEnabled,
            ) { on ->
                Repo.update(ctx) { it.copy(muteEnabled = on) }
                if (on && !MuteController.hasSilentAccess(ctx)) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            if (data.muteEnabled) {
                if (!access) {
                    Spacer(Modifier.height(8.dp))
                    MonoCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Нужен доступ к «Не беспокоить»", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Без него Android запрещает приложениям ставить режим «Без звука» — получится только вибрация. В списке найди «Звонок» и включи.",
                                style = MaterialTheme.typography.bodySmall, color = LocalMono.current.dim,
                                modifier = Modifier.padding(vertical = 6.dp),
                            )
                            Button(onClick = {
                                ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }) { Text("Дать доступ") }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("На уроке ставить", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !data.muteVibrate, onClick = { Repo.update(ctx) { it.copy(muteVibrate = false) } }, label = { Text("Без звука") })
                    FilterChip(selected = data.muteVibrate, onClick = { Repo.update(ctx) { it.copy(muteVibrate = true) } }, label = { Text("Вибрация") })
                }
                Spacer(Modifier.height(4.dp))
                SwitchRow(
                    "Громкость музыки и видео тоже в ноль",
                    "Чтобы ролик или игра не заорали на уроке",
                    data.muteMedia,
                ) { on -> Repo.update(ctx) { it.copy(muteMedia = on) } }
                // Статус: что сейчас и когда сработает
                var testResult by remember { mutableStateOf<String?>(null) }
                val status = remember(resumeTick, data, testResult) {
                    "Сейчас на телефоне: ${MuteController.ringerName(MuteController.currentMode(ctx))}" +
                        (MuteController.nextMuteText(ctx)?.let { "\n$it" } ?: "")
                }
                Spacer(Modifier.height(10.dp))
                Text(status, style = MaterialTheme.typography.bodySmall, color = LocalMono.current.dim)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    testResult = MuteController.mute(ctx, System.currentTimeMillis() + 60_000, force = true)
                }) { Text("Проверить: выключить на 1 минуту") }
                testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = LocalMono.current.text, modifier = Modifier.padding(top = 6.dp)) }
            }
        }

        Section("На экране блокировки") {
            SwitchRow(
                "Уроки в виджете «Календарь»",
                "Samsung пускает на экран блокировки только свои виджеты. Включи — и уроки с кабинетами появятся в стандартном виджете «Календарь» рядом с часами",
                data.lockCalendar,
            ) { on ->
                if (on && !ru.raspis.app.notify.LessonCalendar.hasPermission(ctx)) {
                    calendarPerm.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                } else Repo.update(ctx) { it.copy(lockCalendar = on) }
            }
            if (data.lockCalendar) {
                Text(
                    "Как поставить: зажми экран блокировки → «Виджеты» (или нажми на виджеты под часами) → «Календарь». " +
                        "Если уроков не видно: открой Samsung Календарь → ☰ → шестерёнка → «Календари» и включи «Уроки (Звонок)». " +
                        "В календаре они видны только на этом телефоне, без напоминаний — уведомления присылает «Звонок».",
                    style = MaterialTheme.typography.bodySmall, color = LocalMono.current.dim,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                "Живое уведомление урока",
                "Во время учёбы: текущий урок, кабинет и отсчёт до звонка. Видно на экране блокировки и в строке состояния, а на One UI 8 — в Now Bar",
                data.liveEnabled,
            ) { on -> Repo.update(ctx) { it.copy(liveEnabled = on) } }
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                "Вечером напомнить про домашку",
                "В ${ru.raspis.app.data.fmtTime(data.eveningHwMinute)}, если на завтра есть несделанное",
                data.eveningHwEnabled,
            ) { on -> Repo.update(ctx) { it.copy(eveningHwEnabled = on) } }
            if (data.eveningHwEnabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (h in listOf(17, 18, 19, 20, 21)) {
                        FilterChip(
                            selected = data.eveningHwMinute == h * 60,
                            onClick = { Repo.update(ctx) { it.copy(eveningHwMinute = h * 60) } },
                            label = { Text("$h:00") },
                        )
                    }
                }
                TextButton(onClick = { pickEvening = true }) { Text("Другое время…") }
            }
        }

        Section("Каникулы") {
            if (data.holidays.isEmpty()) {
                Text("На каникулах виджет и напоминания отдыхают, а показывается первый учебный день после них.", style = MaterialTheme.typography.bodyMedium)
            }
            for (h in data.holidays.sortedBy { it.start }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.name, style = MaterialTheme.typography.bodyLarge)
                        Text("${fmtDate(LocalDate.parse(h.start))} – ${fmtDate(LocalDate.parse(h.end))} ${LocalDate.parse(h.end).year}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { Repo.update(ctx) { d -> d.copy(holidays = d.holidays.filterNot { it.id == h.id }) } }) {
                        Icon(Icons.Filled.Delete, "Удалить")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { addHoliday = true }) { Text("Добавить каникулы") }
        }

        Section("Расписание") {
            Text(data.schedule.title, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(onClick = { shareOpen = true }, modifier = Modifier.weight(1f)) { Text("Поделиться") }
                OutlinedButton(onClick = { importOpen = true }, modifier = Modifier.weight(1f)) { Text("Вставить код") }
            }
            Text(
                "Код и QR передают только уроки, кабинеты и звонки — без домашки, оценок и заметок.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            FilledTonalButton(onClick = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Загрузить с фото")
            }
            Text(
                "Распознаётся на телефоне, без интернета. После распознавания покажу, что получилось, и можно поправить.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            OutlinedButton(onClick = { onEdit(EditorRequest(data.schedule, fromPhoto = false)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Изменить вручную (уроки и звонки)")
            }
            Spacer(Modifier.height(8.dp))
            SwitchRow("Учёба в субботу", null, data.showSaturday) { on -> Repo.update(ctx) { it.copy(showSaturday = on) } }
            Row {
                TextButton(onClick = { confirmReset = true }) { Text("Пример: 10В, школа 478") }
                TextButton(onClick = { confirmClear = true }) { Text("Очистить") }
            }
        }

        Section("Друзья") {
            Text("Добавь расписание друга — покажу, когда у вас обоих перемена или окно и кто когда заканчивает.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(10.dp))
            data.friends.forEach { f ->
                FriendRow(f, onOpen = { compareWith = f }) { Repo.update(ctx) { d -> d.copy(friends = d.friends.filterNot { it.id == f.id }) } }
            }
            Spacer(Modifier.height(6.dp))
            FilledTonalButton(onClick = { pickFriendPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.fillMaxWidth()) {
                Text("Друг по фото расписания")
            }
            Text(
                "Можно обрезать фото до нужного класса. Если на фото нет времени и дней — подгоню под твои звонки.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            OutlinedButton(onClick = { importForFriend = true; importOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Друг по коду или QR")
            }
        }

        Section("Бэкап") {
            Text("Расписание, домашка с фото, заметки, каникулы и настройки в одном архиве. Сохрани его на Google Диск или в облако Samsung, чтобы перенести на новый телефон.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { exportFile.launch("raspisanie-${AppClock.today()}.zip") }) { Text("Сохранить в файл") }
                OutlinedButton(onClick = { importFile.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "*/*")) }) { Text("Восстановить") }
            }
        }

        Section("Работа в фоне") {
            val unrestricted = remember(resumeTick) {
                ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
            }
            val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
            Text(
                if (unrestricted) "Батарея: без ограничений ✓" else "Батарея: оптимизируется",
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                if (samsung) "На Samsung (One UI) система может «усыпить» приложение, и тогда напоминания и беззвучный режим опоздают. " +
                    "Разреши работу без ограничений и проверь: Настройки → Обслуживание устройства → Батарея → Ограничения фонового использования — «Расписания» не должно быть в «Спящих» и «Глубоко спящих» приложениях."
                else "Чтобы напоминания и беззвучный режим срабатывали вовремя, разреши приложению работать без ограничений батареи.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!unrestricted) {
                    FilledTonalButton(onClick = {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }) { Text("Без ограничений") }
                }
                OutlinedButton(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }) { Text("О приложении") }
            }
        }

        val subjects = data.schedule.subjects()
        if (subjects.isNotEmpty()) {
            Section("Цвета предметов") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in subjects) {
                        Row(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { colorFor = s }.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(subjectColor(data, s)))
                            Spacer(Modifier.width(8.dp))
                            Text(s, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }

        Section("Обновления") {
            UpdateSection()
            TextButton(onClick = { showNews = true }) { Text("Что нового в этой версии") }
            TextButton(onClick = { showGuide = true }) { Text("Инструкция") }
        }

        Section("Что-то не работает?") {
            Text(
                "Опиши, что случилось — получится готовый отчёт с версией, моделью телефона и последними ошибками. Отправь его куда удобно (Telegram, почта, чат с Claude) — входить никуда не нужно. Пароли, домашка и оценки в отчёт не попадают.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = { reportOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Сообщить об ошибке") }
        }
    }

    if (shareOpen) {
        val code = remember(data.schedule) { ru.raspis.app.share.ScheduleShare.encode(data.schedule) }
        val qr = remember(code) { ru.raspis.app.share.ScheduleShare.qr(code).asImageBitmap() }
        AlertDialog(
            onDismissRequest = { shareOpen = false },
            title = { Text("Поделиться расписанием") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(qr, "QR-код расписания", modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(
                        "Друг открывает «Звонок» → «Вставить код» и выбирает скриншот этого QR или вставляет код из сообщения.",
                        style = MaterialTheme.typography.bodySmall, color = LocalMono.current.dim, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    shareOpen = false
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, ru.raspis.app.share.ScheduleShare.shareText(code, data.schedule.title))
                    ctx.startActivity(Intent.createChooser(send, "Отправить расписание").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Отправить код") }
            },
            dismissButton = {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Расписание", code))
                    android.widget.Toast.makeText(ctx, "Код скопирован", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Копировать") }
            },
        )
    }

    if (importOpen) {
        LaunchedEffect(Unit) {
            if (importText.isBlank()) {
                val clip = ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip
                val t = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                if (t.contains("ZVONOK1:")) importText = t
            }
        }
        AlertDialog(
            onDismissRequest = { importOpen = false; importText = ""; importError = null },
            title = { Text("Вставить расписание") },
            text = {
                Column {
                    OutlinedTextField(
                        value = importText, onValueChange = { importText = it; importError = null },
                        modifier = Modifier.fillMaxWidth(), maxLines = 4,
                        placeholder = { Text("Вставь сообщение с кодом ZVONOK1:…") },
                    )
                    TextButton(onClick = { pickQr.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Text("Выбрать фото или скрин с QR")
                    }
                    importError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sch = ru.raspis.app.share.ScheduleShare.decode(importText)
                    if (sch == null) importError = "Не похоже на код расписания"
                    else {
                        importOpen = false; importText = ""; importError = null
                        onEdit(EditorRequest(sch, fromPhoto = false, friend = importForFriend))
                        importForFriend = false
                    }
                }) { Text("Проверить и сохранить") }
            },
            dismissButton = { TextButton(onClick = { importOpen = false; importForFriend = false; importText = ""; importError = null }) { Text("Отмена") } },
        )
    }

    if (reportOpen) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reportOpen = false },
            title = { Text("Сообщить об ошибке") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                        minLines = 3, placeholder = { Text("Что делал и что пошло не так") },
                    )
                    Text(
                        "«Отправить» — через любое приложение, без входа. «GitHub» — если есть аккаунт GitHub.",
                        style = MaterialTheme.typography.bodySmall, color = LocalMono.current.dim, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    reportOpen = false
                    ru.raspis.app.report.BugReport.share(ctx, text, ru.raspis.app.report.BugReport.pendingCrash(ctx))
                }) { Text("Отправить") }
            },
            dismissButton = {
                TextButton(onClick = {
                    reportOpen = false
                    ru.raspis.app.report.BugReport.open(ctx, text, ru.raspis.app.report.BugReport.pendingCrash(ctx))
                }) { Text("GitHub") }
            },
        )
    }

    if (busy) {
        Dialog(onDismissRequest = {}) {
            Surface(shape = RoundedCornerShape(24.dp)) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(16.dp))
                    Text("Распознаю расписание…")
                }
            }
        }
    }

    pendingImport?.let { text ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Восстановить из бэкапа?") },
            text = { Text("Всё текущее (расписание, домашка, настройки) заменится данными из файла.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    val err = ru.raspis.app.data.Backup.import(ctx, text)
                    Toast.makeText(ctx, err ?: "Восстановлено", Toast.LENGTH_SHORT).show()
                }) { Text("Восстановить") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Отмена") } },
        )
    }

    if (pickEvening) {
        val tp = androidx.compose.material3.rememberTimePickerState(
            initialHour = data.eveningHwMinute / 60, initialMinute = data.eveningHwMinute % 60, is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { pickEvening = false },
            title = { Text("Во сколько напоминать") },
            text = { androidx.compose.material3.TimePicker(tp) },
            confirmButton = {
                TextButton(onClick = {
                    pickEvening = false
                    Repo.update(ctx) { it.copy(eveningHwMinute = tp.hour * 60 + tp.minute) }
                }) { Text("Готово") }
            },
            dismissButton = { TextButton(onClick = { pickEvening = false }) { Text("Отмена") } },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Очистить расписание?") },
            text = { Text("Уроки удалятся, звонки останутся. Домашка и оценки не пропадут.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; Repo.update(ctx) { it.copy(schedule = ru.raspis.app.data.EmptySchedule.value) } }) { Text("Очистить") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Загрузить пример?") },
            text = { Text("Текущее расписание заменится на 10В, 1-я четверть. Домашка останется.") },
            confirmButton = { TextButton(onClick = { confirmReset = false; Repo.update(ctx) { it.copy(schedule = DefaultSchedule.value) } }) { Text("Вернуть") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Отмена") } },
        )
    }

    if (addHoliday) {
        val st = rememberDateRangePickerState()
        var name by remember { mutableStateOf("Каникулы") }
        DatePickerDialog(
            onDismissRequest = { addHoliday = false },
            confirmButton = {
                TextButton(
                    enabled = st.selectedStartDateMillis != null,
                    onClick = {
                        val s = st.selectedStartDateMillis!!.toDate()
                        val e = (st.selectedEndDateMillis ?: st.selectedStartDateMillis!!).toDate()
                        Repo.update(ctx) { d ->
                            d.copy(holidays = d.holidays + Holiday(System.currentTimeMillis(), s.toString(), e.toString(), name.ifBlank { "Каникулы" }))
                        }
                        addHoliday = false
                    },
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { addHoliday = false }) { Text("Отмена") } },
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            DateRangePicker(state = st, modifier = Modifier.weight(1f), title = { Text("Даты каникул", modifier = Modifier.padding(start = 24.dp, top = 8.dp)) })
        }
    }

    colorFor?.let { subj ->
        AlertDialog(
            onDismissRequest = { colorFor = null },
            confirmButton = { TextButton(onClick = { colorFor = null }) { Text("Готово") } },
            title = { Text(subj) },
            text = {
                val cur = Palette.indexFor(data, subj)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Palette.colors.forEachIndexed { i, (light, _) ->
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).background(Color(light))
                                .then(if (i == cur) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .clickable { Repo.update(ctx) { d -> d.copy(subjectColors = d.subjectColors + (subj to i)) } },
                        )
                    }
                }
            },
        )
    }
}

private fun Long.toDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
