package ru.raspis.app.report

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import ru.raspis.app.BuildConfig
import ru.raspis.app.data.Repo
import ru.raspis.app.diary.DiarySync
import ru.raspis.app.notify.MuteController
import ru.raspis.app.update.Updater
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Отчёты об ошибках без своего сервера: открываем готовую задачу (issue) в публичном репозитории GitHub.
 * В отчёт идут версия, модель телефона, настройки и последние ошибки. Пароли, токены и домашка — никогда.
 */
object BugReport {
    private const val MAX_LOG = 60
    private fun logFile(ctx: Context) = File(ctx.applicationContext.filesDir, "app_log.txt")
    private fun crashFile(ctx: Context) = File(ctx.applicationContext.filesDir, "last_crash.txt")
    private val fmt get() = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)

    /** Ловим вылеты: сохраняем стек, при следующем запуске предложим отправить. */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                crashFile(app).writeText("${fmt.format(Date())} · поток ${t.name}\n" + sw.toString().take(6000))
            }
            prev?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun log(ctx: Context, what: String, e: Throwable? = null) {
        runCatching {
            val f = logFile(ctx)
            val lines = (if (f.exists()) f.readLines() else emptyList()).takeLast(MAX_LOG - 1)
            val line = "${fmt.format(Date())} $what" + (e?.let { " — ${it.javaClass.simpleName}: ${it.message}" } ?: "")
            f.writeText((lines + line.replace('\n', ' ').take(400)).joinToString("\n"))
        }
    }

    fun pendingCrash(ctx: Context): String? = crashFile(ctx).takeIf { it.exists() }?.readText()
    fun clearCrash(ctx: Context) { crashFile(ctx).delete() }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    fun buildBody(ctx: Context, description: String, crash: String?): String {
        val d = Repo.get(ctx)
        val diary = DiarySync.state(ctx).value
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val sb = StringBuilder()
        sb.append("### Что случилось\n").append(description.ifBlank { "_(не описано)_" }).append("\n\n")
        sb.append("_Скриншот можно перетащить прямо сюда, в это поле._\n\n")
        sb.append("### Устройство\n")
        sb.append("- Версия приложения: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        sb.append("- Телефон: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        sb.append("- Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("\n### Настройки\n")
        sb.append("- Напоминания: ${d.notifyEnabled}, за ${d.notifyMinutes} мин; уведомления разрешены: ${nm.areNotificationsEnabled()}\n")
        sb.append("- Беззвучно на уроках: ${d.muteEnabled}, вибрация: ${d.muteVibrate}, медиа: ${d.muteMedia}, доступ «Не беспокоить»: ${MuteController.hasSilentAccess(ctx)}\n")
        sb.append("- Режим звонка сейчас: ${MuteController.ringerName(MuteController.currentMode(ctx))}\n")
        sb.append("- Живое уведомление: ${d.liveEnabled}, вечернее ДЗ: ${d.eveningHwEnabled}\n")
        sb.append("- Дневник: ${if (DiarySync.isConnected(ctx)) diary.source else "не подключён"}; ошибка: ${diary.lastError ?: "нет"}; заданий: ${diary.tasks.size}, оценок: ${diary.grades.size}\n")
        if (diary.schema.isNotBlank()) sb.append("\n<details><summary>Поля ответа дневника (без значений)</summary>\n\n```\n${diary.schema.take(1500)}\n```\n</details>\n")
        if (crash != null) sb.append("\n### Вылет\n```\n${crash.take(3500)}\n```\n")
        val log = runCatching { logFile(ctx).readText() }.getOrNull()
        if (!log.isNullOrBlank()) sb.append("\n<details><summary>Последние события</summary>\n\n```\n${log.takeLast(1800)}\n```\n</details>\n")
        return sb.toString()
    }

    /**
     * Без входа куда-либо: отчёт текстом через «Поделиться» — в Telegram, ВК, почту
     * или прямо в чат с Claude. Скриншот можно приложить там же.
     */
    fun share(ctx: Context, description: String, crash: String? = null) {
        val text = "Отчёт об ошибке «Звонок»\n\n" + buildBody(ctx, description, crash)
            .replace("<details><summary>", "").replace("</summary>", "").replace("</details>", "")
            .replace("```", "").replace("### ", "").replace("_Скриншот можно перетащить прямо сюда, в это поле._\n\n", "")
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Звонок: отчёт об ошибке")
            .putExtra(Intent.EXTRA_TEXT, text.take(60_000))
        ctx.startActivity(Intent.createChooser(send, "Отправить отчёт").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (crash != null) clearCrash(ctx)
    }

    /** Открывает в браузере новую задачу на GitHub с заполненным текстом. */
    fun open(ctx: Context, description: String, crash: String? = null) {
        val title = (if (crash != null) "Вылет: " else "Ошибка: ") + description.lineSequence().firstOrNull().orEmpty().take(70).ifBlank { "без описания" }
        var body = buildBody(ctx, description, crash)
        // ссылка не должна быть слишком длинной
        while (enc(body).length > 7000 && body.length > 500) body = body.take((body.length * 0.85).toInt()) + "\n…"
        val url = "https://github.com/${Updater.REPO}/issues/new?labels=bug&title=${enc(title)}&body=${enc(body)}"
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (crash != null) clearCrash(ctx)
    }
}
