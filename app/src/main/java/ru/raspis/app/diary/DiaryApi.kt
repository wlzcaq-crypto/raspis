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
    open class PortalError(msg: String) : Exception(msg)
    /** 401/403/редирект на НЕсессионном адресе: вход может быть жив, просто сюда не пускают. */
    class Denied(val path: String, val code: Int) : PortalError("Дневник не пускает в ${what(path)} (ошибка $code)")

    /** Адреса, по которым видно, жив ли вход (как в ha-dnevnik2). */
    private val SESSION_PATHS = setOf("/api/journal/person/related-child-list", "/api/journal/user/get-current-user")

    private fun what(path: String) = when {
        "estimate" in path -> "оценки"
        "lesson" in path -> "уроки и домашку"
        "schedule" in path -> "расписание"
        else -> path.substringAfterLast('/')
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val DF = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    // ---- хранение сессии (только в приватных настройках приложения, в бэкап не попадает) ----
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("diary", Context.MODE_PRIVATE)
    fun token(ctx: Context): String? = prefs(ctx).getString("token", null)
    fun saveToken(ctx: Context, t: String) {
        val e = esk(t)
        val old = token(ctx)
        prefs(ctx).edit().putString("token", t)
            .apply { if (!e.isNullOrEmpty()) putString("esk", e) }
            .apply { if (old != null && old != t) putString("prev_token", old) }
            .apply()
    }

    /** Токен уже после входа (в нём есть пользователь или ключ сессии Госуслуг), а не «гостевой». */
    fun looksLoggedIn(t: String): Boolean = identity(t) != null || esk(t) != null

    /** Кто вошёл: id пользователя из токена. */
    private fun identity(t: String?): String? {
        val p = t?.let(::payload) ?: return null
        return listOf("eid", "esaid", "userId", "user_id", "sub", "id").firstNotNullOfOrNull { p[it]?.prim()?.takeIf { v -> v.isNotBlank() } }
    }

    private fun activity(t: String?): Long {
        val p = t?.let(::payload) ?: return 0
        return listOf("lastActivity", "last_activity", "exp").firstNotNullOfOrNull { p[it]?.prim()?.toLongOrNull() } ?: 0
    }

    /**
     * Сайт иногда присылает в Set-Cookie «гостевой» токен (без пользователя) или старый.
     * Если его сохранить, следующий запрос выкинет из аккаунта. Берём только токен того же человека и не старее текущего.
     */
    fun acceptToken(ctx: Context, cand: String): Boolean {
        val cur = token(ctx)
        if (cand == cur || !cand.startsWith("eyJ")) return false
        val candId = identity(cand) ?: return false
        val curId = identity(cur)
        if (curId != null && candId != curId) return false
        val a = activity(cur); val b = activity(cand)
        if (a != 0L && b != 0L && b < a) return false
        saveToken(ctx, cand)
        return true
    }

    private fun payload(token: String): JsonObject? = runCatching {
        val part = token.split('.')[1]
        json.parseToJsonElement(String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))).jsonObject
    }.getOrNull()

    /** Ключ SSO-сессии Госуслуг внутри токена: по нему сайт выдаёт новый токен без ввода пароля. */
    private fun esk(token: String): String? = payload(token)?.get("esk")?.prim()?.takeIf { it.isNotBlank() }

    private val JWT = Regex("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")

    private fun validJwt(t: String): Boolean {
        val exp = tokenExpiry(t) ?: return t.count { it == '.' } == 2
        return exp > System.currentTimeMillis()
    }

    /**
     * Токен дневника живёт ~8 минут. Продлеваем так же, как сайт: заходим на страницу входа
     * через Госуслуги с cookie sso-key — Госуслуги узнают сессию и сразу возвращают новый токен.
     */
    suspend fun refresh(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val esk = token(ctx)?.let(::esk) ?: prefs(ctx).getString("esk", null) ?: return@withContext false
        val cookies = linkedMapOf("sso-key" to esk)
        val found = mutableListOf<String>()
        fun collect(c: HttpURLConnection) {
            c.headerFields["Set-Cookie"].orEmpty().forEach { h ->
                val kv = h.substringBefore(';')
                val k = kv.substringBefore('=').trim()
                val v = kv.substringAfter('=', "").trim().trim('"')
                if (k.isEmpty() || v.isEmpty() || v.equals("deleted", true)) return@forEach
                cookies[k] = v
                if (k.equals(COOKIE, true) && v.startsWith("eyJ")) found += v
                if (k.equals("sso-key", true)) prefs(ctx).edit().putString("esk", v).apply()
            }
        }
        fun fromUrl(u: String) {
            JWT.find(java.net.URLDecoder.decode(u, "UTF-8"))?.value?.let { found += it }
        }
        fun open(url: String, accept: String, referer: String) = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000; readTimeout = 30_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", accept)
            setRequestProperty("Referer", referer)
            setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
        runCatching {
            var c = open("$BASE/api/journal/esa/login-url", "application/json, text/plain, */*", "$BASE/login")
            c.setRequestProperty("X-Requested-With", "XMLHttpRequest")
            c.responseCode
            collect(c)
            var next: String? = c.getHeaderField("Location")?.let { URL(URL("$BASE/api/journal/esa/login-url"), it).toString() }
            if (next == null) {
                val body = runCatching { c.inputStream.bufferedReader().readText() }.getOrDefault("")
                val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
                val data = root?.get("data")
                next = (data as? JsonObject)?.str("url") ?: data?.prim()?.takeIf { it.startsWith("http") } ?: root?.str("url")
            }
            c.disconnect()
            var hops = 0
            while (next != null && hops++ < 10 && found.none(::validJwt)) {
                fromUrl(next)
                if (found.any(::validJwt)) break
                c = open(next, "text/html,application/xhtml+xml,application/json,*/*", "$BASE/")
                val code = c.responseCode
                collect(c)
                val loc = c.getHeaderField("Location")
                if (code in 300..399 && loc != null) {
                    next = URL(URL(next), loc).toString()
                    fromUrl(loc)
                } else {
                    if (code == 200 && found.none(::validJwt)) {
                        runCatching { c.inputStream.bufferedReader().readText() }.getOrNull()?.let { b -> JWT.find(b)?.value?.let { found += it } }
                    }
                    next = null
                }
                c.disconnect()
            }
        }
        val ok = found.reversed().filter(::validJwt).any { acceptToken(ctx, it) }
        ru.raspis.app.report.BugReport.log(ctx, "ЭД СПб: продление входа " + (if (ok) "удалось" else "не удалось (кандидатов ${found.size})"))
        ok
    }

    /** Продлить заранее, если токену осталось меньше 2 минут. */
    suspend fun ensureFresh(ctx: Context) {
        val t = token(ctx) ?: return
        val exp = tokenExpiry(t) ?: return
        if (exp - System.currentTimeMillis() < 120_000) refresh(ctx)
    }
    fun logout(ctx: Context) = prefs(ctx).edit().clear().apply()

    /** Расписание (будущие уроки, иногда с заданиями). */
    suspend fun schedule(ctx: Context, educationId: String, from: LocalDate, to: LocalDate): List<JsonObject> =
        items(
            get(
                ctx, "/api/journal/schedule/list-by-education",
                listOf(
                    "p_limit" to "500", "p_page" to "1",
                    "p_datetime_from" to from.format(DF), "p_datetime_to" to to.format(DF),
                    "p_educations[]" to educationId,
                ),
            ),
        )

    /** Срок действия токена из JWT (exp), millis, или null. */
    fun tokenExpiry(token: String): Long? = runCatching {
        val part = token.split('.')[1]
        val payload = String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        val obj = json.parseToJsonElement(payload).jsonObject
        obj["exp"]?.prim()?.toLongOrNull()?.times(1000)
    }.getOrNull()

    /** GET к API с автопродлением сессии. Возвращает «data» ответа. */
    suspend fun get(ctx: Context, path: String, params: List<Pair<String, String>>): JsonElement {
        ensureFresh(ctx)
        return try {
            rawGet(ctx, path, params)
        } catch (e: Exception) {
            if (e !is AuthExpired && e !is Denied) throw e
            ru.raspis.app.report.BugReport.log(ctx, "ЭД СПб: ${e.message} на $path")
            if (refresh(ctx)) return rawGet(ctx, path, params)
            // продлить не вышло: пробуем предыдущий токен
            val prev = prefs(ctx).getString("prev_token", null)
            if (prev != null && prev != token(ctx) && identity(prev) == identity(token(ctx))) {
                val cur = token(ctx)
                prefs(ctx).edit().putString("token", prev).apply()
                runCatching { return rawGet(ctx, path, params) }
                if (cur != null) prefs(ctx).edit().putString("token", cur).apply()
            }
            if (e is Denied && sessionAlive(ctx)) throw e // вход жив — просто нет доступа к этому разделу
            throw AuthExpired()
        }
    }

    private suspend fun sessionAlive(ctx: Context): Boolean =
        runCatching { rawGet(ctx, "/api/journal/user/get-current-user", emptyList()); true }.getOrDefault(false)

    private suspend fun rawGet(ctx: Context, path: String, params: List<Pair<String, String>>): JsonElement = withContext(Dispatchers.IO) {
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
            val e = esk(tok) ?: prefs(ctx).getString("esk", null)
            setRequestProperty("Cookie", if (e != null) "$COOKIE=$tok; sso-key=$e" else "$COOKIE=$tok")
        }
        try {
            val code = c.responseCode
            // сайт продлевает сессию, присылая новый токен в Set-Cookie
            val cookies = c.headerFields["Set-Cookie"].orEmpty()
            when {
                code == 401 || code == 403 || code in 300..399 ->
                    if (path in SESSION_PATHS) throw AuthExpired() else throw Denied(path, code)
                code >= 500 -> throw PortalError("Дневник не отвечает (ошибка $code), попробую позже")
                code != 200 -> throw PortalError("Дневник ответил ошибкой $code")
            }
            val body = c.inputStream.bufferedReader().readText()
            val root = runCatching { json.parseToJsonElement(body) }.getOrElse {
                // вместо JSON пришла страница входа — сессия кончилась
                if (path in SESSION_PATHS) throw AuthExpired() else throw Denied(path, code)
            }
            // новый токен из ответа берём только после удачного ответа и только «свой»
            cookies.forEach { h ->
                val kv = h.substringBefore(';')
                val k = kv.substringBefore('=').trim()
                val v = kv.substringAfter('=', "").trim().trim('"')
                if (k.equals(COOKIE, true) && v.startsWith("eyJ")) acceptToken(ctx, v)
                if (k.equals("sso-key", true) && v.isNotEmpty() && !v.equals("deleted", true)) prefs(ctx).edit().putString("esk", v).apply()
            }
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
