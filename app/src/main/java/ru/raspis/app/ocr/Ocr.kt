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

    fun recognize(ctx: Context, uri: Uri, template: Schedule): OcrParser.Result {
        val root = ensureData(ctx)
        val src = loadBitmap(ctx, uri)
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
            return if (r2.found > r1.found) r2 else r1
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
