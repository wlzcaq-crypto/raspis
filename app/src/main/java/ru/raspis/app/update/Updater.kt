package ru.raspis.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.raspis.app.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Обновление из GitHub Releases: проверить, скачать APK, открыть установщик (ставится поверх, данные остаются). */
object Updater {
    const val REPO = "wlzcaq-crypto/raspis"
    private const val PREFS = "update"

    data class Release(val versionCode: Int, val name: String, val apkUrl: String, val notes: String, val sizeBytes: Long)

    sealed interface CheckResult {
        data class Available(val release: Release) : CheckResult
        data object UpToDate : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "raspis-app")
            instanceFollowRedirects = true
        }

    suspend fun check(ctx: Context): CheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val c = open("https://api.github.com/repos/$REPO/releases/latest")
            when (c.responseCode) {
                200 -> {}
                404 -> return@withContext CheckResult.Failed("Репозиторий с обновлениями недоступен")
                403 -> return@withContext CheckResult.Failed("GitHub временно ограничил запросы, попробуй позже")
                else -> return@withContext CheckResult.Failed("Ошибка GitHub: ${c.responseCode}")
            }
            val obj = json.parseToJsonElement(c.inputStream.bufferedReader().readText()).jsonObject
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("last_check", System.currentTimeMillis()).apply()
            val tag = obj.str("tag_name") ?: ""
            val code = tag.substringAfterLast('.').toIntOrNull() ?: 0
            val asset = obj["assets"]?.jsonArray?.map { it.jsonObject }?.firstOrNull { (it.str("name") ?: "").endsWith(".apk") }
                ?: return@withContext CheckResult.Failed("В последней версии нет APK")
            val rel = Release(
                versionCode = code,
                name = obj.str("name") ?: tag,
                apkUrl = asset.str("browser_download_url") ?: "",
                notes = obj.str("body") ?: "",
                sizeBytes = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
            )
            if (rel.versionCode > BuildConfig.VERSION_CODE) CheckResult.Available(rel) else CheckResult.UpToDate
        }.getOrElse { CheckResult.Failed("Нет связи с GitHub") }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    /** При открытии приложения проверяем не чаще раза в 30 минут (фоном — раз в час). */
    fun shouldAutoCheck(ctx: Context): Boolean {
        val last = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("last_check", 0L)
        return System.currentTimeMillis() - last > 30 * 60_000L
    }

    suspend fun download(ctx: Context, rel: Release, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "raspisanie-${rel.versionCode}.apk")
        var url = rel.apkUrl
        var c = open(url)
        c.setRequestProperty("Accept", "application/octet-stream")
        // GitHub отдаёт редирект на другой домен — переходим вручную
        repeat(5) {
            if (c.responseCode in 300..399) {
                url = c.getHeaderField("Location"); c.disconnect(); c = open(url)
            }
        }
        check(c.responseCode == 200) { "Ошибка загрузки: ${c.responseCode}" }
        val total = c.contentLengthLong.takeIf { it > 0 } ?: rel.sizeBytes
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        out
    }

    fun canInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
