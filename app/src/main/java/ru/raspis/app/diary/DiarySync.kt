package ru.raspis.app.diary

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import ru.raspis.app.R
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Homework
import ru.raspis.app.data.Repo
import ru.raspis.app.diary.DiaryApi.str
import ru.raspis.app.ui.MainActivity
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

@Serializable
data class DiaryTask(val date: String, val subject: String, val text: String, val matched: Boolean)

@Serializable
data class Grade(val key: String, val date: String, val subject: String, val value: String, val type: String = "", val comment: String = "") {
    /** Итоговая (за четверть, полугодие, год) — не идёт в средний балл и нормы. */
    val isFinal: Boolean get() = type.lowercase().let { t -> FINAL_WORDS.any { it in t } }
    val numeric: Int? get() = if (isFinal) null else value.trim().toIntOrNull()?.takeIf { it in 1..5 }

    companion object {
        private val FINAL_WORDS = listOf("итог", "четверт", "полугод", "годов", "триместр")
    }
}

@Serializable
data class DiaryState(
    val educationId: String = "",
    val studentName: String = "",
    val group: String = "",
    val lastSync: Long = 0,
    val lastError: String? = null,
    val tasks: List<DiaryTask> = emptyList(),
    val grades: List<Grade> = emptyList(),
    /** Задания, уже перенесённые в домашку (чтобы не добавлять повторно после правки/удаления). */
    val imported: Set<String> = emptySet(),
    /** spb — ЭД СПб, myschool — «Госуслуги Моя школа». */
    val source: String = "spb",
    /** Ключи полей ответа «Моей школы» (без значений) — для отчёта об ошибке. */
    val schema: String = "",
)

/** Синхронизация с ЭД СПб или «Моей школой»: домашка → в уроки расписания, оценки → вкладка «Оценки». */
object DiarySync {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private var flow: MutableStateFlow<DiaryState>? = null
    private const val CHANNEL = "grades"

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "diary.json")

    @Synchronized
    private fun flow(ctx: Context): MutableStateFlow<DiaryState> =
        flow ?: MutableStateFlow(
            runCatching { json.decodeFromString(DiaryState.serializer(), file(ctx).readText()) }.getOrDefault(DiaryState()),
        ).also { flow = it }

    fun state(ctx: Context): StateFlow<DiaryState> = flow(ctx)

    private fun save(ctx: Context, s: DiaryState) {
        flow(ctx).value = s
        runCatching { file(ctx).writeText(json.encodeToString(DiaryState.serializer(), s)) }
    }

    const val SRC_SPB = "spb"
    const val SRC_MYSCHOOL = "myschool"

    fun isConnected(ctx: Context): Boolean {
        val st = flow(ctx).value
        return if (st.source == SRC_MYSCHOOL) MySchoolApi.hasSession(ctx) else DiaryApi.token(ctx) != null && st.educationId.isNotEmpty()
    }

    fun logout(ctx: Context) {
        DiaryApi.logout(ctx)
        MySchoolApi.logout(ctx)
        val old = flow(ctx).value
        save(ctx, DiaryState(imported = old.imported))
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    /** После входа в ЭД СПб: найти ученика и сразу синхронизировать. Возвращает null или текст ошибки. */
    suspend fun onLoggedIn(ctx: Context, token: String): String? {
        DiaryApi.saveToken(ctx, token)
        return runCatching {
            val st = DiaryApi.students(ctx)
            if (st.isEmpty()) {
                return "Вход выполнен, но к этим Госуслугам в ЭД СПб не привязан ни один ученик. Попробуй «Госуслуги Моя школа» — туда можно войти со своих Госуслуг."
            }
            val s = st.first()
            save(ctx, flow(ctx).value.copy(source = SRC_SPB, educationId = s.educationId, studentName = s.name, group = s.group, lastError = null, schema = ""))
            schedule(ctx)
            sync(ctx, notifyNew = false)
        }.getOrElse { it.message ?: "Ошибка" }
    }

    /** После входа в «Мою школу»: сохраняем cookie сессии и то, что сайт успел отдать. */
    suspend fun onMySchoolLoggedIn(ctx: Context, cookies: String, requests: List<String>, responses: List<String>): String? {
        MySchoolApi.saveSession(ctx, cookies, requests)
        save(ctx, flow(ctx).value.copy(source = SRC_MYSCHOOL, educationId = "", studentName = "", group = "«Госуслуги Моя школа»", lastError = null))
        schedule(ctx)
        val captured = responses.mapNotNull { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        return sync(ctx, notifyNew = false, extra = captured)
    }

    /** Возвращает null при успехе или текст ошибки. */
    suspend fun sync(ctx: Context, notifyNew: Boolean = true, extra: List<JsonElement> = emptyList()): String? = mutex.withLock {
        val app = ctx.applicationContext
        val st = flow(app).value
        if (!isConnected(app)) return "Дневник не подключён"
        runCatching {
            val today = AppClock.today()
            val r = if (st.source == SRC_MYSCHOOL) fetchMySchool(app, extra) else fetchSpb(app, st, today)
            val diaryTasks = mergeHomework(app, r.tasks, today)
            // «Моя школа» иногда отдаёт только свежие оценки — старые не теряем, копим
            val merged = if (st.source == SRC_MYSCHOOL) r.grades + st.grades.filter { old -> r.grades.none { it.key == old.key } } else r.grades
            val grades = merged.distinctBy { it.key }.sortedByDescending { it.date }
            val oldKeys = st.grades.map { it.key }.toSet()
            val fresh = if (st.lastSync > 0) grades.filter { it.key !in oldKeys } else emptyList()
            save(
                app,
                flow(app).value.copy(
                    lastSync = System.currentTimeMillis(), lastError = null,
                    tasks = diaryTasks.sortedBy { it.date }, grades = grades,
                    schema = r.schema.ifEmpty { flow(app).value.schema },
                ),
            )
            val (finals, regular) = fresh.partition { it.isFinal }
            if (notifyNew && regular.isNotEmpty()) notifyGrades(app, regular)
            if (notifyNew && finals.isNotEmpty()) notifyGrades(app, finals, final = true)
            null
        }.getOrElse { e ->
            val msg = e.message ?: "Нет связи с дневником"
            ru.raspis.app.report.BugReport.log(app, "Дневник (${st.source}): синхронизация не удалась", e)
            save(app, flow(app).value.copy(lastError = msg))
            msg
        }
    }

    private suspend fun fetchMySchool(app: Context, extra: List<JsonElement>): MySchoolApi.Parsed {
        val responses = extra.toMutableList()
        val fetched = runCatching { MySchoolApi.fetch(app) }
        fetched.getOrNull()?.let { responses += it }
        val parsed = MySchoolApi.parse(responses)
        if (responses.isEmpty() || (parsed.tasks.isEmpty() && parsed.grades.isEmpty() && fetched.isFailure)) {
            throw fetched.exceptionOrNull() ?: IllegalStateException("«Моя школа» не отдала данные")
        }
        return parsed
    }

    private suspend fun fetchSpb(app: Context, st: DiaryState, today: LocalDate): MySchoolApi.Parsed {
        val yearStart = LocalDate.of(if (today.monthValue >= 8) today.year else today.year - 1, 9, 1)
        val from = today.minusDays(14)
        val to = today.plusDays(28)
        val rows = DiaryApi.lessons(app, st.educationId, from, to) +
            runCatching { DiaryApi.schedule(app, st.educationId, from, to) }.getOrDefault(emptyList())
        val marksRaw = DiaryApi.marks(app, st.educationId, yearStart, today)
        val tasks = mutableListOf<Triple<LocalDate, String, String>>()
        for (row in rows) {
            val date = DiaryApi.parseDate(row.str("datetime_from", "date", "lesson_date", "date_from")) ?: continue
            val subj = row.str("subject_name", "subject", "name") ?: continue
            val list = (row["tasks"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            val texts = if (list != null) list.mapNotNull { it.str("task_name", "task", "name", "text", "description") }
            else listOfNotNull(row.str("task", "homework", "hometask", "lesson_task", "task_name"))
            texts.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { tasks += Triple(date, subj, it) }
        }
        val grades = marksRaw.mapNotNull { r ->
            val code = r.str("estimate_type_code", "type_code", "estimate_value_code")
            if (code == "30000" || code == "30001") return@mapNotNull null // пропуск / опоздание
            val value = r.str("estimate_value_name", "value_name", "value", "mark", "estimate_value") ?: return@mapNotNull null
            val date = DiaryApi.parseDate(r.str("date", "date_estimate", "lesson_date"))?.toString() ?: ""
            val subj = r.str("subject_name", "subject") ?: "—"
            val type = r.str("estimate_type_name", "type_name", "work_type") ?: ""
            Grade(r.str("id") ?: "$date|$subj|$value|$type", date, subj, value, type, r.str("estimate_comment", "comment") ?: "")
        }
        return MySchoolApi.Parsed(tasks.distinct(), grades, "")
    }

    /**
     * Домашка из дневника → в уроки расписания (за 2 недели назад и 4 вперёд).
     * Прошлые задания попадают сразу в «Сделано», чтобы не висели просроченными.
     * Уже перенесённое не добавляется повторно, даже если запись правили или удалили.
     */
    private fun mergeHomework(app: Context, tasks: List<Triple<LocalDate, String, String>>, today: LocalDate): List<DiaryTask> {
        val st = flow(app).value
        var imported = st.imported
        val diaryTasks = mutableListOf<DiaryTask>()
        Repo.update(app) { d ->
            val hw = d.homework.toMutableList()
            val used = mutableMapOf<Pair<LocalDate, String>, Int>()
            for ((date, subj, text) in tasks.sortedBy { it.first }) {
                val candidates = DayLogic.slotsFor(d, date).filter { SubjectMatch.matches(it.lesson.subject, subj) }
                // если в этот день два разных задания по предмету — раскладываем по урокам
                val k = date to SubjectMatch.norm(subj)
                val slot = candidates.getOrNull(used[k] ?: 0) ?: candidates.firstOrNull()
                diaryTasks += DiaryTask(date.toString(), slot?.lesson?.subject ?: subj, text, slot != null)
                if (slot == null) continue
                val key = "${date}|${SubjectMatch.norm(subj)}|${text.hashCode()}"
                if (key in imported) continue
                imported = imported + key
                // то же задание раньше могло попасть не на ту дату (бралась дата создания) — убираем старую копию
                for (j in hw.indices.reversed()) {
                    val h = hw[j]
                    if (h.date == date.toString() || !SubjectMatch.matches(h.subject, subj) || h.photos.isNotEmpty()) continue
                    val lines = h.text.split('\n')
                    if (lines.none { it.trim() == text.trim() }) continue
                    val rest = lines.filter { it.trim() != text.trim() }.joinToString("\n").trim()
                    if (rest.isEmpty()) hw.removeAt(j) else hw[j] = h.copy(text = rest)
                }
                val i = hw.indexOfFirst { it.date == date.toString() && it.lessonNo == slot.no }
                if (i < 0) {
                    hw += Homework(Repo.newId(), date.toString(), slot.no, slot.lesson.subject, text, done = date < today)
                    used[k] = (used[k] ?: 0) + 1
                } else if (!hw[i].text.contains(text)) {
                    val old = hw[i].text.trim()
                    hw[i] = hw[i].copy(text = if (old.isEmpty()) text else "$old\n$text")
                }
            }
            d.copy(homework = hw.toList())
        }
        save(app, flow(app).value.copy(imported = imported.takeLastSet(1500)))
        return diaryTasks.distinct()
    }

    private fun Set<String>.takeLastSet(n: Int): Set<String> = if (size <= n) this else toList().takeLast(n).toSet()

    private fun notifyGrades(ctx: Context, fresh: List<Grade>, final: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Новые оценки", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(ctx, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_TAB, "grades")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(ctx, 701, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = when {
            final && fresh.size == 1 -> "${fresh[0].type.ifBlank { "Итоговая" }}: ${fresh[0].value} — ${fresh[0].subject}"
            final -> "Выставили итоговые: ${fresh.size}"
            fresh.size == 1 -> "Новая оценка: ${fresh[0].value}"
            else -> "Новые оценки: ${fresh.size}"
        }
        val text = fresh.take(6).joinToString(" · ") { "${it.value} ${it.subject}" }
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(if (final) 8 else 7, n) }
    }

    // ---- фон: раз в 3 часа ----
    private const val WORK = "diary-sync"

    fun schedule(ctx: Context) {
        if (!isConnected(ctx)) return
        val req = PeriodicWorkRequestBuilder<DiaryWorker>(3, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun average(list: List<Grade>): Double? {
        val n = list.mapNotNull { it.numeric }
        return if (n.isEmpty()) null else n.average()
    }
}

class DiaryWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        DiarySync.sync(applicationContext)
        return Result.success()
    }
}

/** Сопоставление названий предметов из дневника («Английский язык») с расписанием («Англ. яз.»). */
object SubjectMatch {
    fun norm(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("[^a-zа-я0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    private val synonyms = listOf(
        setOf("физкультура", "физическая культура", "фк"),
        setOf("рв", "разговоры о важном"),
        setOf("вис", "вероятность и статистика"),
        setOf("обзр", "основы безопасности и защиты родины", "обж", "основы безопасности жизнедеятельности"),
        setOf("ип", "индивидуальный проект"),
        setOf("профориентация", "россия мои горизонты"),
        setOf("англ яз", "английский язык", "иностранный язык английский", "иностранный язык английский язык"),
        setOf("информатика", "информатика и икт"),
        setOf("алгебра", "алгебра и начала математического анализа", "алгебра и начала анализа"),
    )

    fun matches(ours: String, diary: String): Boolean {
        val a = norm(ours); val b = norm(diary)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        if (synonyms.any { a in it && b in it }) return true
        val wb = b.split(' ')
        val abbr = wb.joinToString("") { it.take(1) }
        val abbrShort = wb.filter { it.length > 2 }.joinToString("") { it.take(1) }
        val ac = a.replace(" ", "")
        if (ac.length in 2..6 && (ac == abbr || ac == abbrShort)) return true
        val wa = a.split(' ')
        if (wa.size <= wb.size && wa.indices.all { i -> wa[i].length >= (if (i == 0) 3 else 2) && wb[i].startsWith(wa[i]) }) return true
        val wa2 = wb; val wb2 = a.split(' ')
        return wa2.size <= wb2.size && wa2.indices.all { i -> wa2[i].length >= (if (i == 0) 3 else 2) && wb2[i].startsWith(wa2[i]) }
    }
}
