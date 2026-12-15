package ru.raspis.app.diary

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Неофициальный API «Петербургское образование. Электронный дневник» (dnevnik2.petersburgedu.ru).
 * Тот же, что использует сайт: вход только через Госуслуги в WebView самим пользователем,
 * приложение хранит лишь сессионный токен X-JWT-Token (пароль не видит и не хранит).
 */
object DiaryApi {
    const val BASE = "https://dnevnik2.petersburgedu.ru"
    const val LOGIN_URL = "$BASE/login"
    const val COOKIE = "X-JWT-Token"
    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    class AuthExpired : Exception("Вход в дневник истёк — войди через Госуслуги заново")
    class PortalError(msg: String) : Exception(msg)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val DF = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    // ---- хранение сессии (только в приватных настройках приложения, в бэкап не попадает) ----
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("diary", Context.MODE_PRIVATE)
    fun token(ctx: Context): String? = prefs(ctx).getString("token", null)
    fun saveToken(ctx: Context, t: String) = prefs(ctx).edit().putString("token", t).apply()
    fun logout(ctx: Context) = prefs(ctx).edit().clear().apply()

    /** Срок действия токена из JWT (exp), millis, или null. */
    fun tokenExpiry(token: String): Long? = runCatching {
        val part = token.split('.')[1]
        val payload = String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        val obj = json.parseToJsonElement(payload).jsonObject
        obj["exp"]?.prim()?.toLongOrNull()?.times(1000)
    }.getOrNull()

    /** GET к API. Возвращает «data» ответа. */
    suspend fun get(ctx: Context, path: String, params: List<Pair<String, String>>): JsonElement = withContext(Dispatchers.IO) {
        val tok = token(ctx) ?: throw AuthExpired()
        val q = params.joinToString("&") { (k, v) -> URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8") }
        val c = (URL("$BASE$path?$q").openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("X-Requested-With", "XMLHttpRequest")
            setRequestProperty("Referer", "$BASE/schedule")
            setRequestProperty("X-JWT-Token", tok)
            setRequestProperty("Cookie", "$COOKIE=$tok")
        }
        try {
            val code = c.responseCode
            // сайт продлевает сессию, присылая новый токен в Set-Cookie
            c.headerFields["Set-Cookie"].orEmpty().forEach { h ->
                val kv = h.substringBefore(';')
                if (kv.substringBefore('=').trim().equals(COOKIE, true)) {
                    val v = kv.substringAfter('=').trim()
                    if (v.startsWith("eyJ")) saveToken(ctx, v)
                }
            }
            when {
                code == 401 || code == 403 || code in 300..399 -> throw AuthExpired()
                code >= 500 -> throw PortalError("Дневник не отвечает (ошибка $code), попробую позже")
                code != 200 -> throw PortalError("Дневник ответил ошибкой $code")
            }
            val body = c.inputStream.bufferedReader().readText()
            val root = json.parseToJsonElement(body)
            (root as? JsonObject)?.get("data") ?: root
        } finally {
            c.disconnect()
        }
    }

    fun items(e: JsonElement): List<JsonObject> = when (e) {
        is JsonArray -> e.mapNotNull { it as? JsonObject }
        is JsonObject -> (e["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        else -> emptyList()
    }

    data class Student(val educationId: String, val name: String, val group: String)

    /** Ученики, доступные с этим входом (у родителя — дети, у ученика — он сам). */
    suspend fun students(ctx: Context): List<Student> {
        val out = mutableListOf<Student>()
        fun collect(person: JsonObject) {
            val name = listOfNotNull(person.str("firstname", "first_name", "name"), person.str("surname", "last_name"))
                .joinToString(" ")
            val edus = person["educations"] as? JsonArray
            if (edus != null) {
                for (e in edus) {
                    val o = e as? JsonObject ?: continue
                    val id = o.str("education_id", "id") ?: continue
                    if (out.none { it.educationId == id }) out += Student(id, name, o.str("group_name", "class_name") ?: "")
                }
            } else {
                person.str("education_id")?.let { id ->
                    if (out.none { it.educationId == id }) out += Student(id, name, person.str("group_name") ?: "")
                }
            }
        }
        runCatching { items(get(ctx, "/api/journal/person/related-child-list", listOf("p_page" to "1"))).forEach(::collect) }
            .onFailure { if (it is AuthExpired) throw it }
        if (out.isEmpty()) {
            val me = get(ctx, "/api/journal/user/get-current-user", emptyList())
            (me as? JsonObject)?.let { collect(it); (it["person"] as? JsonObject)?.let(::collect) }
        }
        return out
    }

    /** Уроки с заданиями за период. */
    suspend fun lessons(ctx: Context, educationId: String, from: LocalDate, to: LocalDate): List<JsonObject> =
        items(
            get(
                ctx, "/api/journal/lesson/list-by-education",
                listOf(
                    "p_limit" to "500", "p_page" to "1",
                    "p_datetime_from" to "${from.format(DF)} 00:00:00",
                    "p_datetime_to" to "${to.format(DF)} 23:59:59",
                    "p_educations[]" to educationId,
                ),
            ),
        )

    /** Оценки за период. */
    suspend fun marks(ctx: Context, educationId: String, from: LocalDate, to: LocalDate): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        for (page in 1..5) {
            val part = items(
                get(
                    ctx, "/api/journal/estimate/table",
                    listOf(
                        "p_limit" to "1000", "p_page" to page.toString(),
                        "p_date_from" to from.format(DF), "p_date_to" to to.format(DF),
                        "p_educations[]" to educationId,
                    ),
                ),
            )
            all += part
            if (part.size < 100) break
        }
        return all
    }

    // ---- разбор полей (у API несколько вариантов имён) ----
    fun JsonElement.prim(): String? = (this as? JsonPrimitive)?.contentOrNull

    fun JsonObject.str(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k] ?: continue
            val s = when (v) {
                is JsonPrimitive -> v.contentOrNull
                is JsonObject -> v.str("name", "title", "value", "text", "subject_name", "task_name")
                else -> null
            }?.trim()
            if (!s.isNullOrEmpty() && s != "null") return s
        }
        return null
    }

    /** «dd.MM.yyyy[ ...]» или «yyyy-MM-dd[T...]». */
    fun parseDate(raw: String?): LocalDate? {
        val v = raw?.trim()?.substringBefore(' ')?.substringBefore('T') ?: return null
        return runCatching { LocalDate.parse(v, DF) }.getOrNull() ?: runCatching { LocalDate.parse(v) }.getOrNull()
    }
}
