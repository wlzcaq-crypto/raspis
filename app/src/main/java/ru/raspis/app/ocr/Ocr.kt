package ru.raspis.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import ru.raspis.app.data.Bell
import ru.raspis.app.data.Lesson
import ru.raspis.app.data.Schedule
import java.io.File

/** Распознавание текста на телефоне (Tesseract, русский язык), без интернета. */
object Ocr {

    private fun ensureData(ctx: Context): File {
        val root = File(ctx.filesDir, "tesseract")
        val dir = File(root, "tessdata")
        val f = File(dir, "rus.traineddata")
        if (!f.exists() || f.length() < 1000) {
            dir.mkdirs()
            ctx.assets.open("tessdata/rus.traineddata").use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
        }
        return root
    }

    private fun loadBitmap(ctx: Context, uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 3000 || bounds.outHeight / sample > 6000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("Не удалось открыть картинку")
    }

    /** Ч/б, повышенный контраст, ширина ~1800px (мелкие скриншоты увеличиваем). */
    private fun prepare(src: Bitmap): Bitmap {
        val targetW = 1800f
        val scale = (targetW / src.width).coerceIn(0.5f, 4f)
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        val cm = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.5f
        val t = (-0.5f * contrast + 0.5f) * 255f
        cm.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, t,
                    0f, contrast, 0f, 0f, t,
                    0f, 0f, contrast, 0f, t,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = ColorMatrixColorFilter(cm) }
        c.scale(scale, scale)
        c.drawBitmap(src, 0f, 0f, p)
        return out
    }

    /** Просто текст с фото (для сканера домашки). */
    fun readText(ctx: Context, uri: Uri, crop: android.graphics.RectF? = null): String {
        val root = ensureData(ctx)
        val full = loadBitmap(ctx, uri)
        val src = if (crop == null) full else {
            val l = (crop.left * full.width).toInt().coerceIn(0, full.width - 1)
            val t = (crop.top * full.height).toInt().coerceIn(0, full.height - 1)
            val r = (crop.right * full.width).toInt().coerceIn(l + 1, full.width)
            val b = (crop.bottom * full.height).toInt().coerceIn(t + 1, full.height)
            Bitmap.createBitmap(full, l, t, r - l, b - t).also { if (it !== full) full.recycle() }
        }
        val img = prepare(src)
        if (img !== src) src.recycle()
        val tess = TessBaseAPI()
        try {
            check(tess.init(root.absolutePath, "rus")) { "Не удалось запустить распознавание" }
            tess.setVariable("user_defined_dpi", "300")
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(img)
            return tess.getUTF8Text().orEmpty()
        } finally {
            tess.recycle()
            img.recycle()
        }
    }

    /** [crop] — доля картинки (0..1): left, top, right, bottom. */
    fun recognize(ctx: Context, uri: Uri, template: Schedule, crop: android.graphics.RectF? = null): OcrParser.Result {
        val root = ensureData(ctx)
        val full = loadBitmap(ctx, uri)
        val src = if (crop == null) full else {
            val l = (crop.left * full.width).toInt().coerceIn(0, full.width - 1)
            val t = (crop.top * full.height).toInt().coerceIn(0, full.height - 1)
            val r = (crop.right * full.width).toInt().coerceIn(l + 1, full.width)
            val b = (crop.bottom * full.height).toInt().coerceIn(t + 1, full.height)
            Bitmap.createBitmap(full, l, t, r - l, b - t).also { if (it !== full) full.recycle() }
        }
        val img = prepare(src)
        if (img !== src) src.recycle()
        val tess = TessBaseAPI()
        try {
            check(tess.init(root.absolutePath, "rus")) { "Не удалось запустить распознавание" }
            tess.setVariable("preserve_interword_spaces", "1")
            tess.setVariable("user_defined_dpi", "300")
            tess.setImage(img)

            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            val text1 = tess.getUTF8Text().orEmpty()
            val r1 = OcrParser.parse(text1, template)
            if (r1.found >= 10) return r1

            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            tess.setImage(img)
            val text2 = tess.getUTF8Text().orEmpty()
            val r2 = OcrParser.parse(text2, template)
            val best = if (r2.found > r1.found) r2 else r1
            if (best.found > 0) return best
            // на фото нет времени уроков — подгоняем под свою сетку звонков
            val n1 = OcrParser.parseNoTimes(text2, template)
            val n2 = OcrParser.parseNoTimes(text1, template)
            return if (n2.found > n1.found) n2 else n1
        } finally {
            tess.recycle()
            img.recycle()
        }
    }
}

/** Разбор распознанного текста в расписание. Устойчив к мусору: всё равно потом проверяется вручную. */
object OcrParser {
    data class Result(val schedule: Schedule, val found: Int, val raw: String)

    private val dayKeys = listOf("понед", "вторн", "сред", "четв", "пятн", "субб")
    private val timeRe = Regex("""(\d{1,2})\s*[:.,;]\s*(\d{2})\s*[-–—~=_]+\s*(\d{1,2})\s*[:.,;]\s*(\d{2})""")
    private val numRe = Regex("""(\d{1,2})""")

    fun parse(text: String, template: Schedule): Result {
        val days = List(6) { mutableMapOf<Int, Lesson>() }
        val bellVotes = mutableMapOf<Int, MutableList<Bell>>()
        var day = -1
        var lastNo = 0
        var headerJustSeen = false

        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val low = line.lowercase().replace('ё', 'е')
            val m = timeRe.find(line)
            if (m == null) {
                val d = dayKeys.indexOfFirst { low.contains(it) }
                if (d >= 0 && line.length < 30) {
                    day = d; lastNo = 0; headerJustSeen = true
                }
                continue
            }
            val (h1, m1, h2, m2) = m.destructured
            val bell = Bell(h1.toInt() * 60 + m1.toInt(), h2.toInt() * 60 + m2.toInt())
            val before = line.substring(0, m.range.first)
            var no = numRe.find(before)?.value?.toIntOrNull()
            if (no == null || no !in 1..12) no = lastNo + 1

            if (day == -1) day = 0
            else if (!headerJustSeen && lastNo > 0 && no <= lastNo) day = (day + 1).coerceAtMost(5)
            headerJustSeen = false
            lastNo = no

            if (bell.start in 6 * 60..20 * 60 && bell.end > bell.start) {
                bellVotes.getOrPut(no) { mutableListOf() }.add(bell)
            }
            val rest = clean(line.substring(m.range.last + 1))
            days[day][no] = splitSubjectRoom(rest)
        }

        val maxNo = (bellVotes.keys.maxOrNull() ?: 0).coerceAtLeast(days.maxOf { it.keys.maxOrNull() ?: 0 })
        if (maxNo == 0) return Result(template, 0, text)

        val bells = (1..maxNo).map { n ->
            bellVotes[n]?.groupingBy { it }?.eachCount()?.maxByOrNull { it.value }?.key
                ?: template.bells.getOrNull(n - 1)
                ?: Bell(8 * 60 + (n - 1) * 50, 8 * 60 + (n - 1) * 50 + 40)
        }
        val schedule = Schedule(
            title = "Моё расписание",
            bells = bells,
            days = (0 until 6).map { d -> (1..maxNo).map { days[d][it] ?: Lesson() } },
        )
        val found = schedule.days.sumOf { dl -> dl.count { !it.isEmpty } }
        return Result(schedule, found, text)
    }

    private val SUBJECTS = listOf(
        "Русский язык", "Литература", "Алгебра", "Геометрия", "Вероятность и статистика", "Математика", "Информатика",
        "Физика", "Химия", "Биология", "География", "История", "Обществознание", "Английский язык", "Немецкий язык",
        "Физкультура", "ОБЗР", "Разговоры о важном", "Индивидуальный проект", "Профориентация", "Астрономия", "Право", "Экономика", "МХК", "Технология", "Музыка", "ИЗО",
    )
    private val numPrefix = Regex("""^\s*(\d{1,2})\s*[.)\-:]?\s+""")

    /**
     * Фото без времени (только уроки): дни — по заголовкам «Понедельник…» или по сбросу нумерации,
     * время и звонки — из своего расписания. Названия подтягиваются к знакомым предметам.
     */
    fun parseNoTimes(text: String, template: Schedule): Result {
        val known = (template.subjects() + SUBJECTS).distinct()
        val days = List(6) { mutableMapOf<Int, Lesson>() }
        var day = -1
        var no = 0
        var sawHeader = false
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val low = line.lowercase().replace('ё', 'е')
            val d = dayKeys.indexOfFirst { low.contains(it) }
            if (d >= 0 && line.length < 30) { day = d; no = 0; sawHeader = true; continue }
            if (low.startsWith("врем") || low.startsWith("урок") || low == "№" || Regex("""^\d{1,2}\s*[а-яa-z]$""").matches(low)) continue
            val m = numPrefix.find(line)
            val explicit = m?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..12 }
            var rest = clean(if (m != null) line.substring(m.range.last + 1) else line)
            if (explicit == null && rest.length < 3) {
                if (rest.all { it == '-' || it == '—' } && day >= 0) no++ // прочерк — нет урока
                continue
            }
            val next = explicit ?: (no + 1)
            if (day == -1) day = 0
            else if (!sawHeader && explicit != null && explicit <= no) day = (day + 1).coerceAtMost(5)
            no = next
            val lesson = splitSubjectRoom(rest)
            if (lesson.subject.count { it.isLetter() } < 2) continue
            val canon = known.firstOrNull { k -> ru.raspis.app.diary.SubjectMatch.matches(k, lesson.subject) }
            days[day][no] = if (canon != null) lesson.copy(subject = canon) else lesson
        }
        val maxNo = days.maxOf { it.keys.maxOrNull() ?: 0 }
        if (maxNo == 0) return Result(template, 0, text)
        val bells = (1..maxNo).map { n -> template.bells.getOrNull(n - 1) ?: Bell(8 * 60 + (n - 1) * 50, 8 * 60 + (n - 1) * 50 + 40) }
        val schedule = Schedule(
            title = "Расписание",
            bells = bells,
            days = (0 until 6).map { d -> (1..maxNo).map { days[d][it] ?: Lesson() } },
        )
        return Result(schedule, schedule.days.sumOf { dl -> dl.count { !it.isEmpty } }, text)
    }

    private fun clean(s: String): String =
        s.replace(Regex("""[|\[\]{}_]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '—', '.', ',', ':', ';')

    private val parenRe = Regex("""^(.*?)\s*\(([^()]*)\)?\s*$""")
    private val roomRe = Regex("""^(.*?)\s+([0-9OОоЗз]{2,4}[a-zа-я]?(?:\s*/\s*[0-9OОоЗз]{2,4})?)$""")

    fun splitSubjectRoom(s: String): Lesson {
        if (s.length < 2) return Lesson()
        parenRe.find(s)?.let { m ->
            val subj = m.groupValues[1].trim()
            val room = m.groupValues[2].trim()
            if (subj.isNotEmpty() && s.contains('(')) return Lesson(subj, fixDigits(room))
        }
        roomRe.find(s)?.let { m ->
            val subj = m.groupValues[1].trim()
            if (subj.isNotEmpty()) return Lesson(subj, fixDigits(m.groupValues[2]).replace(" ", ""))
        }
        return Lesson(s, "")
    }

    /** Похожие на цифры буквы в номере кабинета. */
    private fun fixDigits(room: String): String {
        if (!room.any { it.isDigit() }) return room
        return room.map {
            when (it) {
                'O', 'О', 'о' -> '0'
                'З', 'з' -> '3'
                else -> it
            }
        }.joinToString("")
    }
}

/** Из текста с доски/учебника достаём саму домашку: параграфы, номера, страницы, упражнения. */
object HwExtract {
    private val num = """\d{1,4}(?:\s*[-–—]\s*\d{1,4})?(?:\s*[,;и]\s*\d{1,4}(?:\s*[-–—]\s*\d{1,4})?)*"""
    private val patterns = listOf(
        Regex("""(?:§|\$|параграф|пар\.|п\.)\s*$num""", RegexOption.IGNORE_CASE) to "§",
        Regex("""(?:№|N[o°]?|Ns)\s*$num""", RegexOption.IGNORE_CASE) to "№",
        Regex("""(?:стр\.?|страниц[аы]|с\.)\s*$num""", RegexOption.IGNORE_CASE) to "стр.",
        Regex("""(?:упр\.?|упражнени[ея])\s*$num""", RegexOption.IGNORE_CASE) to "упр.",
        Regex("""(?:задач[аи]|зад\.)\s*$num""", RegexOption.IGNORE_CASE) to "задачи",
        Regex("""(?:вопрос[ы]?|в\.)\s*$num""", RegexOption.IGNORE_CASE) to "вопросы",
    )
    private val keywords = listOf("д/з", "дз", "домашн", "выуч", "прочит", "повтор", "реши", "написа", "подготов", "сочинени", "доклад", "конспект", "пересказ")
    private val numbers = Regex(num)

    fun extract(text: String): String {
        val parts = mutableListOf<String>()
        for ((re, label) in patterns) {
            re.findAll(text).forEach { m ->
                val n = numbers.find(m.value.drop(1))?.value?.replace(Regex("""\s+"""), " ")?.trim() ?: return@forEach
                val item = "$label $n"
                if (item !in parts) parts += item
            }
        }
        val lines = text.lines().map { it.trim() }.filter { it.length > 3 }
        val wordy = lines.filter { l -> keywords.any { l.lowercase().replace('ё', 'е').contains(it) } }
            .filter { l -> parts.none { p -> l.contains(p.substringAfter(' ')) } || l.length > 25 }
        val out = (parts + wordy).distinct()
        if (out.isNotEmpty()) return out.joinToString("; ")
        return lines.joinToString(" ").take(300)
    }
}
