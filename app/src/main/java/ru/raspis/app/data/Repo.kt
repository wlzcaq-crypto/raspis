package ru.raspis.app.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import ru.raspis.app.notify.LessonAlarms
import ru.raspis.app.notify.MuteController
import ru.raspis.app.widget.WidgetUpdater
import java.io.File

/** Глобальная область корутин приложения. */
val AppScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Хранилище: один JSON-файл, кэш в памяти + StateFlow для UI и виджета. */
object Repo {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private var state: MutableStateFlow<AppData>? = null

    private fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "data.json")

    fun state(ctx: Context): StateFlow<AppData> = flow(ctx)

    fun get(ctx: Context): AppData = flow(ctx).value

    @Synchronized
    private fun flow(ctx: Context): MutableStateFlow<AppData> {
        state?.let { return it }
        val loaded = runCatching {
            val f = file(ctx)
            if (f.exists()) {
                val text = f.readText()
                val d = json.decodeFromString(AppData.serializer(), text)
                // Раньше по умолчанию стояло 10В — у старых установок без сохранённого расписания оставляем его
                if (!text.contains("\"schedule\"")) d.copy(schedule = DefaultSchedule.value) else d
            } else null
        }.getOrNull() ?: AppData()
        var fixed = loaded.copy(schedule = loaded.schedule.normalized())
        // Однократно добавляем каникулы СПб тем, у кого их ещё нет
        if (fixed.presetVersion < 1) {
            val have = fixed.holidays.map { it.id }.toSet()
            fixed = fixed.copy(holidays = fixed.holidays + SpbHolidays2026.filter { it.id !in have && fixed.holidays.none { h -> h.start == it.start } }, presetVersion = 1)
        }
        return MutableStateFlow(fixed).also { state = it }
    }

    fun update(ctx: Context, transform: (AppData) -> AppData) {
        val app = ctx.applicationContext
        val newValue: AppData
        synchronized(this) {
            val s = flow(app)
            newValue = transform(s.value)
            s.value = newValue
            save(app, newValue)
        }
        onChanged(app)
    }

    private fun save(ctx: Context, data: AppData) {
        val f = file(ctx)
        val tmp = File(f.parentFile, "data.json.tmp")
        tmp.writeText(json.encodeToString(AppData.serializer(), data))
        if (!tmp.renameTo(f)) {
            f.writeText(tmp.readText()); tmp.delete()
        }
    }

    fun onChanged(ctx: Context) {
        val app = ctx.applicationContext
        LessonAlarms.reschedule(app)
        MuteController.reschedule(app)
        ru.raspis.app.notify.LiveLesson.reschedule(app)
        ru.raspis.app.notify.EveningHomework.reschedule(app)
        ru.raspis.app.notify.LessonCalendar.sync(app)
        ru.raspis.app.notify.SmartAlarm.reschedule(app)
        AppScope.launch { WidgetUpdater.updateNow(app) }
    }

    // ---- бэкап ----

    fun exportJson(ctx: Context): String =
        Json { encodeDefaults = true; prettyPrint = true }.encodeToString(AppData.serializer(), get(ctx))

    /** Возвращает null при успехе или текст ошибки. */
    fun importJson(ctx: Context, text: String): String? {
        val parsed = runCatching { json.decodeFromString(AppData.serializer(), text) }
            .getOrElse { return "Это не файл бэкапа расписания" }
        update(ctx) { parsed.copy(schedule = parsed.schedule.normalized()) }
        return null
    }

    // ---- удобные операции ----

    fun upsertHomework(ctx: Context, hw: Homework) = update(ctx) { d ->
        val others = d.homework.filterNot { it.id == hw.id || (it.date == hw.date && it.lessonNo == hw.lessonNo) }
        d.copy(homework = if (hw.isEmpty) others else others + hw)
    }

    fun setHomeworkDone(ctx: Context, id: Long, done: Boolean) = update(ctx) { d ->
        d.copy(homework = d.homework.map { if (it.id == id) it.copy(done = done) else it })
    }

    fun deleteHomework(ctx: Context, id: Long) = update(ctx) { d ->
        d.copy(homework = d.homework.filterNot { it.id == id })
    }

    /** Новый уникальный id для ДЗ. */
    fun newId(): Long = System.currentTimeMillis() * 1000 + (0..999).random()
}
