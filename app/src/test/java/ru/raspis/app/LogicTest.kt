package ru.raspis.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.DefaultSchedule
import ru.raspis.app.data.Holiday
import ru.raspis.app.data.Homework
import ru.raspis.app.data.Lesson
import ru.raspis.app.data.NowState
import ru.raspis.app.ocr.OcrParser
import java.time.LocalDate
import java.time.LocalDateTime

class LogicTest {
    private val data = AppData(schedule = DefaultSchedule.value)
    private val mon = LocalDate.of(2026, 12, 14) // понедельник
    private fun at(d: LocalDate, h: Int, m: Int) = d.atTime(h, m)

    /** Реальный текст, который Tesseract (rus, PSM 6) выдал на фото расписания 10В. */
    @Test fun ocrParsesRealPhotoExactly() {
        val text = javaClass.classLoader!!.getResource("ocr_10v.txt")!!.readText()
        val r = OcrParser.parse(text, DefaultSchedule.value)
        assertEquals(DefaultSchedule.value.bells, r.schedule.bells)
        for (d in 0 until 5) {
            assertEquals("день $d", DefaultSchedule.value.days[d], r.schedule.days[d])
        }
        assertEquals(36, r.found)
    }

    @Test fun ocrWithoutDayHeadersSplitsByNumbering() {
        val text = """
            1. 08:00-08:40 Алгебра 1304
            2. 08:50-09:30 Физика 1203
            1. 08:00-08:40 Химия 1210
            2. 08:50-09:30 Англ. яз. (1302/1307)
        """.trimIndent()
        val r = OcrParser.parse(text, DefaultSchedule.value)
        assertEquals(Lesson("Алгебра", "1304"), r.schedule.days[0][0])
        assertEquals(Lesson("Химия", "1210"), r.schedule.days[1][0])
        assertEquals(Lesson("Англ. яз.", "1302/1307"), r.schedule.days[1][1])
    }

    @Test fun splitRoom() {
        assertEquals(Lesson("Физкультура", "Малый зал"), OcrParser.splitSubjectRoom("Физкультура (Малый зал)"))
        assertEquals(Lesson("РВ", "1315"), OcrParser.splitSubjectRoom("РВ 1315"))
        assertEquals(Lesson("Индивидуальный проект", "1110/1324"), OcrParser.splitSubjectRoom("Индивидуальный проект (1110/1324)"))
        assertEquals(Lesson(), OcrParser.splitSubjectRoom(""))
    }

    @Test fun duringLesson() {
        val v = DayLogic.view(data, at(mon, 10, 50))
        val s = v.now as NowState.InLesson
        assertEquals("Русский язык", s.slot.lesson.subject)
        assertEquals(30, s.minutesLeft)
        assertEquals("Алгебра", s.next!!.lesson.subject)
        assertTrue(v.isToday)
    }

    @Test fun breakAndBeforeSchool() {
        val b = DayLogic.view(data, at(mon, 10, 25)).now as NowState.Waiting
        assertEquals(4, b.next.no); assertEquals(15, b.minutesToStart)
        val e = DayLogic.view(data, at(mon, 7, 30)).now as NowState.Waiting
        assertTrue(e.isFirst); assertEquals(1, e.next.no)
    }

    @Test fun afterSchoolShowsTomorrowAndSkipsEmptyLessons() {
        val v = DayLogic.view(data, at(mon, 15, 20))
        assertEquals(mon.plusDays(1), v.date)
        val wed = DayLogic.view(data, at(mon.plusDays(1), 16, 0))
        assertEquals(mon.plusDays(2), wed.date)
        assertEquals(3, wed.slots.first().no) // в среду с 3-го урока
    }

    @Test fun weekendShowsMonday() {
        val v = DayLogic.view(data, at(mon.plusDays(5), 12, 0)) // суббота
        assertEquals(mon.plusDays(7), v.date)
    }

    @Test fun holidaysSkipped() {
        val d = data.copy(holidays = listOf(Holiday(1, "2026-12-29", "2027-01-11")))
        val v = DayLogic.view(d, at(LocalDate.of(2026, 12, 30), 9, 0))
        assertEquals(LocalDate.of(2027, 1, 12), v.date)
        assertEquals("Каникулы", v.holidayNow!!.name)
        assertTrue(DayLogic.slotsFor(d, LocalDate.of(2027, 1, 11)).isEmpty())
    }

    @Test fun nextOccurrenceSkipsDoubleLesson() {
        // Информатика в пн 6-м и 7-м уроком: ДЗ с 6-го — на пятницу, а не на 7-й урок
        val n = DayLogic.nextOccurrence(data, "Информатика", mon, 6)!!
        assertEquals(mon.plusDays(4), n.date); assertEquals(2, n.no)
        // Алгебра пн 5-й -> пн 8-й (не подряд)
        val a = DayLogic.nextOccurrence(data, "Алгебра", mon, 5)!!
        assertEquals(mon, a.date); assertEquals(8, a.no)
        assertNull(DayLogic.nextOccurrence(data, "Латынь", mon, 1))
    }

    @Test fun homeworkAttachedToSlot() {
        val d = data.copy(homework = listOf(Homework(1, mon.toString(), 3, "Физика", "№5")))
        assertEquals("№5", DayLogic.slotsFor(d, mon).first { it.no == 3 }.homework!!.text)
    }

    @Test
    fun diarySubjectsMatchSchedule() {
        val m = ru.raspis.app.diary.SubjectMatch
        assertTrue(m.matches("Англ. яз.", "Английский язык"))
        assertTrue(m.matches("Алгебра", "Алгебра и начала математического анализа"))
        assertTrue(m.matches("ВИС", "Вероятность и статистика"))
        assertTrue(m.matches("ОБЗР", "Основы безопасности и защиты Родины"))
        assertTrue(m.matches("РВ", "Разговоры о важном"))
        assertTrue(m.matches("Физкультура", "Физическая культура"))
        assertTrue(m.matches("Русский язык", "Русский язык"))
        assertFalse(m.matches("Физика", "Физическая культура"))
        assertFalse(m.matches("Литература", "Русский язык"))
        assertFalse(m.matches("Геометрия", "География"))
    }

    @Test
    fun gradeForecast() {
        val f = ru.raspis.app.ui.GradeForecast
        // 3, 4 → средний 3.5 → уже «4»
        assertEquals(0, f.needed(listOf(3, 4), 4, 5))
        // 3, 3 → до 4.5 пятёрками: (4.5*2 - 6) / 0.5 = 6
        assertEquals(6, f.needed(listOf(3, 3), 5, 5))
        // четвёрками до «5» не дотянуть
        assertNull(f.needed(listOf(3, 3), 5, 4))
        // 5,5,5,5 → можно одну двойку: (20 - 18)/2.5 = 0.8 → 0; 5×6 → (30-27)/2.5 = 1
        assertEquals(1, f.spareTwos(listOf(5, 5, 5, 5, 5, 5), 5))
        assertEquals(listOf(5, 4, 5), f.parseMarks("5 4 5"))
    }

    @Test
    fun holidayCountdown() {
        val data = AppData(schedule = DefaultSchedule.value, holidays = listOf(Holiday(1, "2026-12-29", "2027-01-11", "Зимние")))
        assertEquals("до каникул 14 дн.", DayLogic.holidayCountdown(data, LocalDate.of(2026, 12, 15)))
        assertEquals("До каникул 1 день", DayLogic.holidayCountdown(data, LocalDate.of(2026, 12, 28), long = true))
        assertEquals("до учёбы 2 дн.", DayLogic.holidayCountdown(data, LocalDate.of(2027, 1, 10)))
    }

    @Test
    fun strayHomeworkShowsOnLesson() {
        val base = AppData(schedule = DefaultSchedule.value)
        val day = LocalDate.of(2026, 12, 14)
        val slot = DayLogic.slotsFor(base, day).first()
        // задание записано на несуществующий номер урока того же предмета
        val hw = Homework(id = 1, date = day.toString(), lessonNo = 9, subject = slot.lesson.subject, text = "x")
        val data = base.copy(homework = listOf(hw))
        assertEquals("x", DayLogic.slotsFor(data, day).first().homework?.text)
    }

    @Test
    fun mySchoolMarksAndHomework() {
        val json = """[{"obj_type":"student_marks","data":[{"id":"m1","subject_name":"Алгебра","mark_value1":"5","mark_value2":"4","mark_date":"2026-12-10","work_type_description":"Контрольная работа","work_name":"КР №3","comment":"","create_datetime":"2026-12-11T10:00:00"}]},
          {"obj_type":"student_homeworks_materials","data":[{"id":"h1","subject_name":"Физика","description":"§14, задачи 3-5","create_datetime":"2026-12-08T12:00:00","issue_date":"2026-12-08","plan_ready_date":"2026-12-15"}]}]"""
        val r = ru.raspis.app.diary.MySchoolApi.parse(listOf(kotlinx.serialization.json.Json.parseToJsonElement(json)))
        assertEquals(listOf("5", "4"), r.grades.map { it.value })
        assertEquals("2026-12-10", r.grades.first().date)
        assertEquals("Контрольная работа", r.grades.first().type)
        assertEquals(LocalDate.of(2026, 12, 15), r.tasks.single().first)
    }

    @Test
    fun finalGradesExcludedFromAverage() {
        val g = ru.raspis.app.diary.Grade("1", "2026-12-25", "Алгебра", "5", "Итоговая · 2 четверть")
        assertTrue(g.isFinal)
        assertNull(g.numeric)
        assertFalse(ru.raspis.app.diary.Grade("2", "2026-12-10", "Алгебра", "4", "Контрольная работа").isFinal)
    }

    @Test
    fun oversleepAndWake() {
        val data = AppData(schedule = DefaultSchedule.value, commuteMin = 40)
        val mon = LocalDate.of(2026, 12, 14)
        val first = DayLogic.slotsFor(data, mon).first()
        assertEquals(first.bell.start - 40, DayLogic.wakeMinute(data, mon))
        assertNull(DayLogic.wakeMinute(data, LocalDate.of(2026, 12, 20))) // воскресенье
        val o = DayLogic.oversleep(data, mon.atTime(8, 30))!!
        assertEquals(9 * 60 + 10, o.arrival)
        assertTrue(o.target!!.bell.start >= o.arrival)
    }

    @Test
    fun ocrWithoutTimesUsesMyBells() {
        val tpl = DefaultSchedule.value
        val text = "Понедельник\n1. Алгебра 304\n2. Физика\n3. Литература\nВторник\n1. История\n2. Химия"
        val r = OcrParser.parseNoTimes(text, tpl)
        assertEquals(5, r.found)
        assertEquals("Алгебра", r.schedule.days[0][0].subject)
        assertEquals("304", r.schedule.days[0][0].room)
        assertEquals("Химия", r.schedule.days[1][1].subject)
        assertEquals(tpl.bells[0], r.schedule.bells[0])
    }

    @Test
    fun friendCommonBreaks() {
        val me = DefaultSchedule.value
        val friend = me.copy(days = me.days.mapIndexed { i, d -> if (i == 0) d.mapIndexed { j, l -> if (j == 1) Lesson() else l } else d })
        val c = ru.raspis.app.ui.FriendCompare.day(me, friend, 0)
        // одинаковые звонки → общие перемены есть
        assertTrue(c.together.isNotEmpty())
        assertTrue(c.together.all { it.len >= 5 })
    }

    @Test
    fun homeworkScanner() {
        val r = ru.raspis.app.ocr.HwExtract.extract("Тема: Векторы\nД/З: §12, № 45-48, стр. 34\nВыучить определения")
        assertTrue(r, r.contains("§ 12"))
        assertTrue(r, r.contains("№ 45-48"))
        assertTrue(r, r.contains("стр. 34"))
        assertTrue(r, r.contains("Выучить определения"))
    }
}
