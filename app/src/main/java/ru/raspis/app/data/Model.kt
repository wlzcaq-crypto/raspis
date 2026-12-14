package ru.raspis.app.data

import kotlinx.serialization.Serializable

/** Время звонка в минутах от полуночи. */
@Serializable
data class Bell(val start: Int, val end: Int)

@Serializable
data class Lesson(val subject: String = "", val room: String = "") {
    val isEmpty: Boolean get() = subject.isBlank()
}

/**
 * Расписание: [days] — 6 учебных дней (Пн..Сб), в каждом столько уроков, сколько звонков в [bells].
 * Пустой урок = окно / нет урока.
 */
@Serializable
data class Schedule(
    val title: String,
    val bells: List<Bell>,
    val days: List<List<Lesson>>,
) {
    fun normalized(): Schedule {
        val n = bells.size
        val fixedDays = (0 until 6).map { d ->
            val day = days.getOrNull(d).orEmpty()
            (0 until n).map { i -> day.getOrNull(i)?.let { Lesson(it.subject.trim(), it.room.trim()) } ?: Lesson() }
        }
        return copy(days = fixedDays)
    }

    /** Все предметы в порядке появления. */
    fun subjects(): List<String> =
        days.flatten().map { it.subject.trim() }.filter { it.isNotEmpty() }.distinct()
}

@Serializable
data class Homework(
    val id: Long,
    /** Дата урока ISO (yyyy-MM-dd). */
    val date: String,
    /** Номер урока, 1..N. */
    val lessonNo: Int,
    val subject: String,
    val text: String,
    val done: Boolean = false,
)

@Serializable
data class Holiday(
    val id: Long,
    val start: String,
    val end: String,
    val name: String = "Каникулы",
)

@Serializable
data class AppData(
    val schedule: Schedule = DefaultSchedule.value,
    val homework: List<Homework> = emptyList(),
    val holidays: List<Holiday> = emptyList(),
    /** Предмет -> индекс цвета в палитре. */
    val subjectColors: Map<String, Int> = emptyMap(),
    /** Предмет -> постоянная заметка (учитель, что носить и т.п.). */
    val subjectNotes: Map<String, String> = emptyMap(),
    val notifyEnabled: Boolean = true,
    val notifyMinutes: Int = 5,
    val showSaturday: Boolean = false,
    /** Выключать звук на уроках. */
    val muteEnabled: Boolean = false,
    /** true — ставить вибрацию, false — полностью без звука. */
    val muteVibrate: Boolean = false,
)

private fun t(h: Int, m: Int) = h * 60 + m

object DefaultSchedule {
    private val bells = listOf(
        Bell(t(8, 0), t(8, 40)),
        Bell(t(8, 50), t(9, 30)),
        Bell(t(9, 40), t(10, 20)),
        Bell(t(10, 40), t(11, 20)),
        Bell(t(11, 40), t(12, 20)),
        Bell(t(12, 40), t(13, 20)),
        Bell(t(13, 35), t(14, 15)),
        Bell(t(14, 35), t(15, 15)),
        Bell(t(15, 30), t(16, 10)),
    )

    private fun l(s: String, r: String) = Lesson(s, r)
    private val e = Lesson()

    private val eng = l("Англ. яз.", "1302/1307")
    private val inf = l("Информатика", "1110/1305")
    private val pe = l("Физкультура", "Малый зал")

    val value = Schedule(
        title = "10В · 1-я четверть 2026/27",
        bells = bells,
        days = listOf(
            // Понедельник
            listOf(l("РВ", "1315"), eng, l("Физика", "1203"), l("Русский язык", "1215"), l("Алгебра", "1304"), inf, inf, l("Алгебра", "1304"), e),
            // Вторник
            listOf(l("История", "1209"), l("Геометрия", "1304"), l("География", "1309"), l("Физика", "1203"), l("Русский язык", "1215"), l("Литература", "1215"), eng, l("Химия", "1210"), e),
            // Среда
            listOf(e, e, l("ОБЗР", "1316"), l("Обществознание", "1209"), l("Физика", "1203"), l("ВИС", "1304"), l("Геометрия", "1304"), l("Литература", "1215"), e),
            // Четверг
            listOf(e, e, pe, l("Обществознание", "1209"), l("Биология", "1315"), l("Индивидуальный проект", "1110/1324"), l("Алгебра", "1304"), l("Алгебра", "1304"), l("Профориентация", "1315")),
            // Пятница
            listOf(e, inf, inf, l("История", "1209"), l("Литература", "1215"), pe, l("Геометрия", "1304"), eng, e),
            // Суббота
            List(9) { e },
        ),
    )
}
