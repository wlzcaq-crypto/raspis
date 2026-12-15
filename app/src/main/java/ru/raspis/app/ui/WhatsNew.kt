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
        "Сканер домашки: в уроке нажми «Скан ДЗ», сфоткай доску — §, номера и страницы запишутся сами",
        "Друзья: добавь расписание друга (по фото, коду или QR) и смотри, когда у вас общие перемены и окна",
        "Фото расписания теперь можно обрезать, а если на нём нет времени — уроки встанут под твои звонки",
        "Умный будильник: будит по первому уроку, в выходные и каникулы молчит (Настройки → «Утро»)",
        "Кнопка «Проспал?» в расписании: к какому уроку ещё успеваешь и в каком он кабинете",
        "Уведомление, когда выставят итоговую за четверть или полугодие",
        "Новый виджет «Завтра»: с какого урока, сколько уроков и до скольки",
        "«Моя школа»: теперь показывает оценки (с типом работы), а домашка встаёт на тот день, к которому задана",
        "ЭД СПб больше не выкидывает из аккаунта при «Обновить»: вход продлевается сам, а если сайт не даёт какой-то раздел — так и пишет",
        "Вкладка «Дневник»: вся неделя, у каждого урока оценки за день, домашка и что задали",
        "Прогноз оценки: у предмета нажми «Прогноз» и выбери, что хочешь в итоге — покажет, сколько нужно пятёрок",
        "График среднего балла по неделям во вкладке «Оценки»",
        "Сколько дней до каникул, а на каникулах — сколько до учёбы: в расписании и в виджетах",
        "Инструкция: Настройки → «Инструкция»",
        "Домашка из дневника теперь видна у уроков в расписании",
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
