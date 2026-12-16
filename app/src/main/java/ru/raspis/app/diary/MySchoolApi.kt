package ru.raspis.app.diary

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * «Госуслуги Моя школа» (www.gosuslugi.ru/school). Вход — сам пользователь на сайте Госуслуг в WebView.
 * Пока он открывает дневник на сайте, приложение запоминает запросы самого сайта к /api/myschool/v1/datamart
 * (какой ученик и какие разделы), а потом повторяет их в фоне с cookie сессии.
 * Формат ответов официально не опубликован, поэтому разбор «терпимый»: ищем предмет, дату и текст по смыслу полей.
 */
object MySchoolApi {
    const val HOST = "https://www.gosuslugi.ru"
    const val LOGIN_URL = "$HOST/school/feed"
    const val DATAMART = "$HOST/api/myschool/v1/datamart"
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("myschool", Context.MODE_PRIVATE)
    fun cookies(ctx: Context): String? = prefs(ctx).getString("cookies", null)
    fun saveSession(ctx: Context, cookies: String, requests: List<String>) {
        val e = prefs(ctx).edit().putString("cookies", cookies)
        if (requests.isNotEmpty()) e.putStringSet("requests", requests.toSet())
        e.apply()
    }
    fun requests(ctx: Context): List<String> = prefs(ctx).getStringSet("requests", emptySet()).orEmpty().toList()
    fun logout(ctx: Context) = prefs(ctx).edit().clear().apply()
    fun hasSession(ctx: Context) = cookies(ctx)?.contains("acc_t=") == true

    /** Нужные нам разделы. */
    private val WANTED = listOf("student_homeworks_materials", "student_marks", "student_lessons")

    /**
     * Повторяет запросы сайта: берёт студентов из сохранённых тел запросов и просит наши разделы.
     * interval_id убираем — сервер тогда отдаёт текущий период.
     */
    fun buildBody(captured: List<String>): String? {
        val students = mutableSetOf<String>()
        val intervals = mutableSetOf<String?>()
        for (b in captured) {
            val arr = runCatching { json.parseToJsonElement(b) as? JsonArray }.getOrNull() ?: continue
            for (o in arr) {
                val obj = o as? JsonObject ?: continue
                (obj["student_id"] as? JsonPrimitive)?.contentOrNull?.let { students += it }
                intervals += (obj["interval_id"] as? JsonPrimitive)?.contentOrNull
            }
        }
        if (students.isEmpty()) return null
        val ivs = (intervals.filterNotNull().toSet() + setOf<String?>(null)).take(6)
        return buildJsonArray {
            for (st in students) for (t in WANTED) for (iv in ivs) add(
                buildJsonObject {
                    put("obj_type", JsonPrimitive(t))
                    put("student_id", st.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(st))
                    if (iv != null) put("interval_id", JsonPrimitive(iv))
                    put("hash", JsonNull)
                },
            )
        }.toString()
    }

    class Expired : Exception("Вход в «Мою школу» истёк — войди через Госуслуги заново")

    /** Тело запроса сайта, но с hash = null — чтобы сервер отдал полный снимок, а не «без изменений». */
    private fun withoutHash(body: String): String? = runCatching {
        val arr = json.parseToJsonElement(body) as? JsonArray ?: return null
        buildJsonArray {
            for (o in arr) {
                val obj = o as? JsonObject ?: continue
                add(JsonObject(obj.toMutableMap().apply { put("hash", JsonNull); remove("prev_hash") }))
            }
        }.toString()
    }.getOrNull()

    private suspend fun post(cookie: String, body: String): Pair<Int, String?> {
        repeat(6) { attempt ->
            val c = (URL(DATAMART).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true
                connectTimeout = 20_000; readTimeout = 40_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Origin", HOST)
                setRequestProperty("Referer", "$HOST/school/feed")
                setRequestProperty("Cookie", cookie)
            }
            try {
                c.outputStream.use { it.write(body.toByteArray()) }
                val code = c.responseCode
                if (code == 202) { delay(1500L * (attempt + 1)); return@repeat }
                val text = if (code == 200) c.inputStream.bufferedReader().readText() else null
                return code to text
            } finally {
                c.disconnect()
            }
        }
        return 202 to null
    }

    /**
     * Сначала повторяем запросы ровно так, как их делал сам сайт (так сервер точно их примет),
     * потом — свой запрос по найденному ученику. Возвращает все успешные ответы.
     */
    suspend fun fetch(ctx: Context): List<JsonElement> = withContext(Dispatchers.IO) {
        val cookie = cookies(ctx) ?: throw Expired()
        val captured = requests(ctx)
        val bodies = (captured.mapNotNull(::withoutHash) + listOfNotNull(buildBody(captured))).distinct()
        if (bodies.isEmpty()) throw IllegalStateException("Открой на сайте «Дневник» ученика и нажми «Готово» — так я пойму, чей дневник смотреть")
        val ok = mutableListOf<JsonElement>()
        val codes = mutableListOf<Int>()
        suspend fun send(b: String) {
            val (code, text) = post(cookie, b)
            codes += code
            if (code == 401 || code == 403 || code in 300..399) throw Expired()
            if (code == 200 && text != null) runCatching { ok += json.parseToJsonElement(text) }
        }
        for (b in bodies) send(b)
        // сайт сам просит только текущий период — догружаем оценки и домашку за все периоды учебного года
        val periods = periods(ok)
        val extra = periodBodies(captured, periods.map { it.first })
        for (b in extra) runCatching { send(b) }
        ru.raspis.app.report.BugReport.log(
            ctx,
            "Моя школа: запросов ${bodies.size}+${extra.size}, периодов ${periods.size}, ответы ${codes.joinToString(",")}, поля запроса: ${requestKeys(captured)}",
        )
        if (ok.isEmpty()) {
            throw IllegalStateException(
                if (codes.all { it == 400 }) "«Моя школа» не приняла запрос (ошибка 400). Войди заново и на сайте открой «Дневник» и «Домашние задания», потом «Готово»."
                else "«Моя школа» ответила ошибкой ${codes.lastOrNull()}",
            )
        }
        ok
    }

    /** Какие поля сайт кладёт в запрос (без значений) — для отчёта об ошибке. */
    private fun requestKeys(captured: List<String>): String = captured.flatMap { b ->
        (runCatching { json.parseToJsonElement(b) as? JsonArray }.getOrNull() ?: JsonArray(emptyList()))
            .mapNotNull { (it as? JsonObject)?.let { o -> (o["obj_type"] as? JsonPrimitive)?.contentOrNull + "{" + o.keys.joinToString(",") + "}" } }
    }.distinct().joinToString(" ")

    /** Периоды (четверти/полугодия) учебного года из student_classes: id и даты. */
    fun periods(responses: List<JsonElement>): List<Pair<String, String>> {
        val out = linkedMapOf<String, String>()
        fun walk(x: JsonElement, depth: Int) {
            if (depth > 7) return
            when (x) {
                is JsonArray -> x.forEach { walk(it, depth + 1) }
                is JsonObject -> {
                    val ps = x["periods"] as? JsonArray
                    ps?.forEach { p ->
                        val o = p as? JsonObject ?: return@forEach
                        val id = (o["period_id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                        out[id] = (o["period_start_date"] as? JsonPrimitive)?.contentOrNull ?: ""
                    }
                    x.values.forEach { walk(it, depth + 1) }
                }
                else -> {}
            }
        }
        responses.forEach { walk(it, 0) }
        val yearStart = LocalDate.now().let { if (it.monthValue >= 8) LocalDate.of(it.year, 8, 1) else LocalDate.of(it.year - 1, 8, 1) }
        return out.entries.filter { (_, d) -> DiaryApi.parseDate(d)?.let { it >= yearStart } ?: true }.map { it.key to it.value }.take(6)
    }

    /**
     * Запросы оценок и домашки по каждому периоду. Берём запрос самого сайта как образец
     * (все его поля), меняем только раздел и период.
     */
    private fun periodBodies(captured: List<String>, periodIds: List<String>): List<String> {
        if (periodIds.isEmpty()) return emptyList()
        val samples = captured.flatMap { b -> (runCatching { json.parseToJsonElement(b) as? JsonArray }.getOrNull() ?: JsonArray(emptyList())).mapNotNull { it as? JsonObject } }
        val base = samples.firstOrNull { (it["obj_type"] as? JsonPrimitive)?.contentOrNull == "student_marks" } ?: samples.firstOrNull() ?: return emptyList()
        val key = listOf("interval_id", "period_id").firstOrNull { it in base } ?: "interval_id"
        val out = mutableListOf<String>()
        for (t in listOf("student_marks", "student_homeworks_materials")) for (pid in periodIds) {
            val o = base.toMutableMap()
            o["obj_type"] = JsonPrimitive(t)
            o[key] = pid.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(pid)
            o["hash"] = JsonNull
            o.remove("prev_hash")
            out += JsonArray(listOf(JsonObject(o))).toString()
        }
        return out
    }

    // ---------- разбор ----------

    data class Parsed(
        val tasks: List<Triple<LocalDate, String, String>>,
        val grades: List<Grade>,
        val schema: String,
    )

    /** Ответ — массив {obj_type, data[]}; также понимаем ответы, перехваченные с сайта. */
    fun parse(responses: List<JsonElement>): Parsed {
        val tasks = mutableListOf<Triple<LocalDate, String, String>>()
        val grades = mutableListOf<Grade>()
        val schema = linkedMapOf<String, Set<String>>()
        for (r in responses) for (block in blocks(r)) {
            val type = block.first
            val items = block.second
            items.firstOrNull()?.let { schema.putIfAbsent(type, keysOf(it)) }
            when {
                type.contains("homework") -> items.forEach { o ->
                    val subj = subject(o) ?: return@forEach
                    val date = date(o, prefer = listOf("plan_ready_date", "ready_date", "prepared_for", "date_to", "deadline", "lesson_date", "homework_date", "issue_date")) ?: return@forEach
                    val text = text(o, exclude = subj) ?: return@forEach
                    tasks += Triple(date, subj, text)
                }
                type.contains("lesson") -> items.forEach { o ->
                    val subj = subject(o) ?: return@forEach
                    val date = date(o, prefer = listOf("lesson_date", "date", "start")) ?: return@forEach
                    val hw = findKey(o) { k -> k.contains("homework") || k == "task" || k.contains("hometask") }
                    val text = (hw as? JsonPrimitive)?.contentOrNull?.trim()
                        ?: (hw as? JsonObject)?.let { text(it, subj) }
                        ?: ((hw as? JsonArray)?.mapNotNull { e -> (e as? JsonObject)?.let { text(it, subj) } ?: (e as? JsonPrimitive)?.contentOrNull }?.joinToString("\n"))
                    if (!text.isNullOrBlank()) tasks += Triple(date, subj, text)
                }
                (type.contains("pmark") || type.contains("ymark") || type.contains("period_mark") || type.contains("final")) -> items.forEach { o ->
                    val subj = subject(o) ?: return@forEach
                    val value = strOf(o, "mark_value1", "mark_value", "mark", "value") ?: markValue(o) ?: return@forEach
                    val year = type.contains("ymark")
                    val period = strOf(o, "period_name", "period_type_description", "period_type_value") ?: if (year) "год" else ""
                    val label = "Итоговая" + if (period.isNotBlank()) " · $period" else ""
                    val date = date(o, prefer = listOf("mark_date", "date", "create")) ?: LocalDate.MIN
                    val id = (o["obj_id"] ?: o["id"])?.let { (it as? JsonPrimitive)?.contentOrNull }
                    grades += Grade("final:" + (id ?: "$subj|$period|$value"), if (date == LocalDate.MIN) "" else date.toString(), subj, value, label)
                }
                type.contains("mark") -> items.forEach { o ->
                    val subj = subject(o) ?: return@forEach
                    val date = date(o, prefer = listOf("mark_date", "lesson_date", "date", "start_datetime", "created")) ?: LocalDate.MIN
                    val id = (o["obj_id"] ?: o["id"] ?: o["marks_id"] ?: o["mark_id"])?.let { (it as? JsonPrimitive)?.contentOrNull }
                    val type2 = strOf(o, "work_type_description", "work_type_value", "control_form", "work_type", "mark_type", "type_name", "form", "type") ?: ""
                    val work = strOf(o, "work_name")
                    val comment = listOfNotNull(work?.takeIf { it != type2 }, strOf(o, "comment")).joinToString(" · ")
                    val ds = if (date == LocalDate.MIN) "" else date.toString()
                    // «Моя школа»: mark_value1 и (для двойной отметки, например 5/4) mark_value2
                    val v1 = strOf(o, "mark_value1")
                    if (v1 != null) {
                        listOfNotNull(v1, strOf(o, "mark_value2")).forEachIndexed { i, v ->
                            if (v.length <= 6) grades += Grade((id ?: "$ds|$subj|$v|$type2") + if (i > 0) "#2" else "", ds, subj, v, type2, comment)
                        }
                        return@forEach
                    }
                    val value = markValue(o) ?: return@forEach
                    grades += Grade(id ?: "$ds|$subj|$value|$type2", ds, subj, value, type2, comment)
                }
            }
        }
        val schemaText = schema.entries.joinToString("\n") { "${it.key}: ${it.value.joinToString(",")}" }
        return Parsed(tasks.distinct(), grades.distinctBy { it.key }, schemaText)
    }

    private fun blocks(e: JsonElement): List<Pair<String, List<JsonObject>>> {
        val out = mutableListOf<Pair<String, List<JsonObject>>>()
        fun walk(x: JsonElement, depth: Int) {
            if (depth > 4) return
            when (x) {
                is JsonArray -> x.forEach { walk(it, depth + 1) }
                is JsonObject -> {
                    val t = (x["obj_type"] as? JsonPrimitive)?.contentOrNull
                    val d = x["data"]
                    if (t != null && d is JsonArray) out += t to d.mapNotNull { it as? JsonObject }.filter { (it["obj_action"] as? JsonPrimitive)?.contentOrNull != "delete" }
                    else x.values.forEach { walk(it, depth + 1) }
                }
                else -> {}
            }
        }
        walk(e, 0)
        return out
    }

    private fun keysOf(o: JsonObject, prefix: String = "", depth: Int = 0): Set<String> {
        val s = linkedSetOf<String>()
        for ((k, v) in o) {
            s += prefix + k
            if (depth < 1 && v is JsonObject) s += keysOf(v, "$prefix$k.", depth + 1)
            if (depth < 1 && v is JsonArray) (v.firstOrNull() as? JsonObject)?.let { s += keysOf(it, "$prefix$k[].", depth + 1) }
        }
        return s
    }

    private fun findKey(o: JsonObject, pred: (String) -> Boolean): JsonElement? =
        o.entries.firstOrNull { pred(it.key.lowercase()) && it.value !is JsonNull }?.value

    private fun strOf(o: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = o[k] ?: continue
            val s = when (v) {
                is JsonPrimitive -> v.contentOrNull
                is JsonObject -> strOf(v, "name", "title", "value")
                else -> null
            }?.trim()
            if (!s.isNullOrEmpty() && s != "null") return s
        }
        return null
    }

    private fun subject(o: JsonObject): String? {
        strOf(o, "subject_name", "subject", "discipline_name", "discipline", "lesson_name")?.let { return it }
        for ((k, v) in o) {
            if (k.lowercase().contains("subject")) {
                if (v is JsonObject) strOf(v, "name", "title", "subject_name")?.let { return it }
                if (v is JsonPrimitive && v.isString) v.contentOrNull?.takeIf { it.isNotBlank() && it.toLongOrNull() == null }?.let { return it }
            }
        }
        (o["lesson"] as? JsonObject)?.let { return subject(it) }
        return null
    }

    private fun parseAnyDate(s: String?): LocalDate? {
        val v = s?.trim() ?: return null
        DiaryApi.parseDate(v)?.let { return it }
        v.toLongOrNull()?.let { n ->
            val ms = if (n > 10_000_000_000L) n else n * 1000
            if (ms > 1_000_000_000_000L) return java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        }
        return null
    }

    private fun date(o: JsonObject, prefer: List<String>): LocalDate? {
        val dateKeys = o.entries.filter { (k, v) -> v is JsonPrimitive && (k.lowercase().contains("date") || k.lowercase().contains("deadline") || k.lowercase().endsWith("_at") || k.lowercase().contains("time")) }
        for (p in prefer) {
            dateKeys.firstOrNull { it.key.lowercase().contains(p) }?.let { e -> parseAnyDate((e.value as JsonPrimitive).contentOrNull)?.let { return it } }
        }
        for (e in dateKeys) parseAnyDate((e.value as JsonPrimitive).contentOrNull)?.let { return it }
        (o["lesson"] as? JsonObject)?.let { return date(it, prefer) }
        return null
    }

    private fun text(o: JsonObject, exclude: String): String? {
        strOf(o, "homework", "description", "text", "task", "content", "hometask", "comment", "title", "name")
            ?.takeIf { it != exclude && it.length > 1 }?.let { return it }
        return o.entries.mapNotNull { (k, v) ->
            if (k.lowercase().contains("subject") || k.lowercase().contains("date") || k.lowercase().contains("id")) null
            else (v as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        }.filter { it != exclude && it.length > 3 && !it.startsWith("http") }.maxByOrNull { it.length }
    }

    private fun markValue(o: JsonObject): String? {
        val v = strOf(o, "mark_value", "mark", "value", "grade", "estimate", "mark_name", "name", "five_point") ?: run {
            val m = o["marks"] as? JsonArray
            (m?.firstOrNull() as? JsonObject)?.let { strOf(it, "value", "mark", "name") }
        } ?: return null
        return v.takeIf { it.length <= 6 }
    }
}
