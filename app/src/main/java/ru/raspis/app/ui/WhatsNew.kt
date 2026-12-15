package ru.raspis.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ru.raspis.app.BuildConfig
import ru.raspis.app.update.Updater

/** «Что нового» — показывается один раз после обновления и всегда доступно в настройках. */
object WhatsNew {
    val NOTES = listOf(
        "Новая вкладка «Дневник»: неделя целиком, у каждого урока оценки за день, домашка к уроку и что задали",
        "Домашка из дневника теперь видна у уроков в расписании, даже если номер урока не совпал",
        "Домашка по неделям: листай стрелками или свайпом, по дням с отметками, что сделано",
        "Хвосты с прошлых недель собраны в одну плашку",
        "Новые виджеты: «Домашка» и «Следующий урок»",
        "Норма оценок: за полугодие или за четверть, своя цифра для каждого предмета, можно выключить",
        "Вечернее напоминание о домашке — в любое время",
        "Сообщить об ошибке можно без входа в GitHub — через «Поделиться»",
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** true — надо показать (это обновление, а не первая установка). */
    fun shouldShow(ctx: Context): Boolean {
        val p = prefs(ctx)
        val seen = p.getInt("seen_version", 0)
        if (seen == 0) { p.edit().putInt("seen_version", BuildConfig.VERSION_CODE).apply(); return false }
        return seen < BuildConfig.VERSION_CODE
    }

    fun markSeen(ctx: Context) = prefs(ctx).edit().putInt("seen_version", BuildConfig.VERSION_CODE).apply()
}

@Composable
fun WhatsNewDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Что нового в ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                WhatsNew.NOTES.forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp)) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Круто") } },
        dismissButton = {
            TextButton(onClick = {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Updater.REPO}/releases")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Все версии") }
        },
    )
}
