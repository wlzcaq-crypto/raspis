package ru.raspis.app.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

val RU: Locale = Locale.forLanguageTag("ru")

data class Slot(
    val date: LocalDate,
    /** 1..N */
    val no: Int,
    val bell: Bell,
    val lesson: Lesson,
    val homework: Homework?,
)

sealed interface NowState {
    /** Идёт урок. */
    data class InLesson(val slot: Slot, val minutesLeft: Int, val progress: Float, val next: Slot?) : NowState
    /** Перемена / до первого урока. */
    data class Waiting(val next: Slot, val minutesToStart: Int, val isFirst: Boolean) : NowState
    /** Уроки на показанный день ещё не начались (другой день) или закончились. */
    data class OtherDay(val first: Slot?) : NowState
}

data class DayView(
    val date: LocalDate,
    val isToday: Boolean,
    val slots: List<Slot>,
    val now: NowState,
    /** Каникулы, которые идут сегодня (если идут). */
    val holidayNow: Holiday?,
)

object DayLogic {

    fun dayIndex(date: LocalDate): Int = date.dayOfWeek.value - 1 // Пн=0 .. Вс=6

    fun holidayOn(data: AppData, date: LocalDate): Holiday? {
        val s = date.toString()
        return data.holidays.firstOrNull { s >= it.start && s <= it.end }
    }

    /** «Проспал»: к какому уроку успеваешь, если выйти/собираться прямо сейчас. */
    data class Oversleep(val arrival: Int, val target: Slot?, val slackMin: Int, val lateFor: Slot?, val lateBy: Int)

    fun oversleep(data: AppData, now: LocalDateTime): Oversleep? {
        val slots = slotsFor(data, now.toLocalDate())
        if (slots.isEmpty()) return null
        val minute = now.hour * 60 + now.minute
        if (minute >= slots.last().bell.end) return null
        val arrival = minute + data.commuteMin
        val target = slots.firstOrNull { it.bell.start >= arrival }
        val late = slots.firstOrNull { it.bell.start < arrival && arrival < it.bell.end }
        return Oversleep(arrival, target, target?.let { it.bell.start - arrival } ?: 0, late, late?.let { arrival - it.bell.start } ?: 0)
    }

    /** Когда будить: первый урок минус сборы и запас. null — в этот день уроков нет. */
    fun wakeMinute(data: AppData, date: LocalDate): Int? {
        val first = slotsFor(data, date).firstOrNull() ?: return null
        return (first.bell.start - data.commuteMin - data.alarmExtraMin).coerceAtLeast(0)
    }

    /** «до каникул 12 дн.» / «каникулы ещё 5 дн.»; null — неизвестно. [long] — полными словами. */
    fun holidayCountdown(data: AppData, today: LocalDate, long: Boolean = false): String? {
        fun days(n: Long): String {
            val k = n.toInt()
            return if (long) "$k " + dayWord(k) else "$k дн."
        }
        holidayOn(data, today)?.let { h ->
            // каникулы идут — сколько дней до учёбы (первый учебный день после каникул)
            var back = LocalDate.parse(h.end).plusDays(1)
            while (back.dayOfWeek == java.time.DayOfWeek.SUNDAY || holidayOn(data, back) != null) back = back.plusDays(1)
            val left = java.time.temporal.ChronoUnit.DAYS.between(today, back)
            return (if (long) "До учёбы " else "до учёбы ") + days(left)
        }
        val next = data.holidays.mapNotNull { h -> runCatching { LocalDate.parse(h.start) }.getOrNull() }
            .filter { it > today }.minOrNull()
            ?: if (today.monthValue in 1..5) LocalDate.of(today.year, 5, 27) else null
        next ?: return null
        val n = java.time.temporal.ChronoUnit.DAYS.between(today, next)
        if (n <= 0) return null
        return (if (long) "До каникул " else "до каникул ") + days(n)
    }

    fun dayWord(n: Int): String {
        val m10 = n % 10; val m100 = n % 100
        return when { m100 in 11..14 -> "дней"; m10 == 1 -> "день"; m10 in 2..4 -> "дня"; else -> "дней" }
    }

    /** Непустые уроки на дату (с учётом каникул и выходных). */
    fun slotsFor(data: AppData, date: LocalDate): List<Slot> {
        val idx = dayIndex(date)
        if (idx > 5) return emptyList()
        if (idx == 5 && !data.showSaturday) return emptyList()
        if (holidayOn(data, date) != null) return emptyList()
        return rawSlots(data, date)
    }

    /** Уроки по сетке дня недели без учёта каникул. */
    fun rawSlots(data: AppData, date: LocalDate): List<Slot> {
        val idx = dayIndex(date)
        val day = data.schedule.days.getOrNull(idx) ?: return emptyList()
        val ds = date.toString()
        return day.mapIndexedNotNull { i, lesson ->
            if (lesson.isEmpty) null else {
                val bell = data.schedule.bells.getOrNull(i) ?: return@mapIndexedNotNull null
                Slot(date, i + 1, bell, lesson, homeworkFor(data, date, i + 1, lesson.subject))
            }
        }
    }

    fun nextSchoolDay(data: AppData, from: LocalDate, maxDays: Int = 120): LocalDate? {
        var d = from
        repeat(maxDays) {
            if (slotsFor(data, d).isNotEmpty()) return d
            d = d.plusDays(1)
        }
        return null
    }

    fun view(data: AppData, now: LocalDateTime = AppClock.now()): DayView {
        val today = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        val todaySlots = slotsFor(data, today)
        val holiday = holidayOn(data, today)

        if (todaySlots.isNotEmpty() && minute < todaySlots.last().bell.end) {
            val cur = todaySlots.firstOrNull { minute >= it.bell.start && minute < it.bell.end }
            val state: NowState = if (cur != null) {
                val len = (cur.bell.end - cur.bell.start).coerceAtLeast(1)
                val passed = minute - cur.bell.start + now.second / 60f
                NowState.InLesson(
                    slot = cur,
                    minutesLeft = cur.bell.end - minute,
                    progress = (passed / len).coerceIn(0f, 1f),
                    next = todaySlots.firstOrNull { it.bell.start >= cur.bell.end },
                )
            } else {
                val next = todaySlots.first { it.bell.start > minute }
                NowState.Waiting(next, next.bell.start - minute, next == todaySlots.first())
            }
            return DayView(today, true, todaySlots, state, holiday)
        }

        val nextDay = nextSchoolDay(data, today.plusDays(1))
        if (nextDay == null) return DayView(today, true, emptyList(), NowState.OtherDay(null), holiday)
        val slots = slotsFor(data, nextDay)
        return DayView(nextDay, false, slots, NowState.OtherDay(slots.firstOrNull()), holiday)
    }

    private fun norm(s: String) = s.trim().lowercase()

    /**
     * Все задания к уроку: записанные ровно на этот урок плюс задания того же предмета на эту дату,
     * у которых номер урока «не попал» (импорт из дневника, поменялось расписание).
     */
    fun homeworkListFor(data: AppData, date: LocalDate, no: Int, subject: String): List<Homework> {
        val ds = date.toString()
        val day = data.schedule.days.getOrNull(dayIndex(date)).orEmpty()
        val key = norm(subject)
        val exact = data.homework.filter { it.date == ds && it.lessonNo == no }
        // первый урок этого предмета в дне забирает «потерявшиеся» задания
        val firstNo = day.indexOfFirst { !it.isEmpty && norm(it.subject) == key } + 1
        val stray = if (firstNo != no) emptyList() else data.homework.filter { h ->
            h.date == ds && h.lessonNo != no && norm(h.subject) == key &&
                day.getOrNull(h.lessonNo - 1)?.let { norm(it.subject) == key } != true
        }
        return exact + stray
    }

    fun homeworkFor(data: AppData, date: LocalDate, no: Int, subject: String): Homework? {
        val list = homeworkListFor(data, date, no, subject)
        return list.firstOrNull { !it.done } ?: list.firstOrNull()
    }

    /** Следующее занятие этого предмета после урока [afterNo] даты [after] (сдвоенные уроки пропускаются). */
    fun nextOccurrence(data: AppData, subject: String, after: LocalDate, afterNo: Int): Slot? {
        val key = norm(subject)
        val first = slotsFor(data, after)
        var skipUntil = afterNo
        while (first.any { it.no == skipUntil + 1 && norm(it.lesson.subject) == key }) skipUntil++
        first.firstOrNull { it.no > skipUntil && norm(it.lesson.subject) == key }?.let { return it }
        var d = after.plusDays(1)
        repeat(120) {
            slotsFor(data, d).firstOrNull { norm(it.lesson.subject) == key }?.let { return it }
            d = d.plusDays(1)
        }
        return null
    }

    fun slotAt(data: AppData, date: LocalDate, no: Int): Slot? {
        val lesson = data.schedule.days.getOrNull(dayIndex(date))?.getOrNull(no - 1) ?: return null
        val bell = data.schedule.bells.getOrNull(no - 1) ?: return null
        val ds = date.toString()
        return Slot(date, no, bell, lesson, homeworkFor(data, date, no, lesson.subject))
    }
}

fun fmtTime(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

fun fmtRange(b: Bell) = "${fmtTime(b.start)}–${fmtTime(b.end)}"

fun dayName(d: LocalDate): String =
    d.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, RU).replaceFirstChar { it.uppercase() }

fun dayShort(d: DayOfWeek): String = when (d) {
    DayOfWeek.MONDAY -> "Пн"; DayOfWeek.TUESDAY -> "Вт"; DayOfWeek.WEDNESDAY -> "Ср"
    DayOfWeek.THURSDAY -> "Чт"; DayOfWeek.FRIDAY -> "Пт"; DayOfWeek.SATURDAY -> "Сб"
    DayOfWeek.SUNDAY -> "Вс"
}

private val months = listOf("янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

fun fmtDate(d: LocalDate) = "${d.dayOfMonth} ${months[d.monthValue - 1]}"

fun relDay(d: LocalDate, today: LocalDate = AppClock.today()): String = when (d) {
    today -> "сегодня"
    today.plusDays(1) -> "завтра"
    today.minusDays(1) -> "вчера"
    else -> "${dayShort(d.dayOfWeek).lowercase()}, ${fmtDate(d)}"
}

fun minutesWord(n: Int): String {
    val m10 = n % 10; val m100 = n % 100
    val w = when {
        m100 in 11..14 -> "минут"
        m10 == 1 -> "минута"
        m10 in 2..4 -> "минуты"
        else -> "минут"
    }
    return "$n $w"
}

fun fmtDuration(min: Int): String =
    if (min < 60) "$min мин" else "${min / 60} ч ${min % 60} мин"

fun lessonsWord(n: Int): String {
    val m10 = n % 10; val m100 = n % 100
    return when {
        m100 in 11..14 -> "$n уроков"
        m10 == 1 -> "$n урок"
        m10 in 2..4 -> "$n урока"
        else -> "$n уроков"
    }
}
