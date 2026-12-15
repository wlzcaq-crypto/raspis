package ru.raspis.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Инструкция при первом запуске; потом — из настроек. */
object Onboarding {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ui", Context.MODE_PRIVATE)

    /** Только для новой установки: у тех, кто обновился, уже есть seen_version. */
    fun shouldShow(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (p.getBoolean("onboarded", false)) return false
        if (p.contains("seen_version")) { p.edit().putBoolean("onboarded", true).apply(); return false }
        return true
    }

    fun markDone(ctx: Context) = prefs(ctx).edit().putBoolean("onboarded", true).apply()

    data class Page(val kicker: String, val title: String, val points: List<String>)

    val PAGES = listOf(
        Page(
            "Привет!", "Это «Звонок»",
            listOf(
                "Расписание, домашка, оценки и звонки — в одном приложении.",
                "Внизу пять вкладок: Расписание, Дневник, Домашка, Оценки и Настройки.",
                "Листай эту инструкцию стрелкой «Далее» или свайпом. Её всегда можно открыть снова: Настройки → «Инструкция».",
            ),
        ),
        Page(
            "Шаг 1", "Добавь расписание",
            listOf(
                "Настройки → «Расписание».",
                "Сфотографируй расписание — приложение само распознает уроки, а ты проверишь и поправишь.",
                "Или попроси у одноклассника код (Настройки → «Поделиться») и нажми «Вставить код» — можно вставить текст или выбрать картинку с QR.",
                "Или заполни вручную. Кабинеты, время звонков и каникулы тоже настраиваются.",
            ),
        ),
        Page(
            "Расписание", "Нажми на урок",
            listOf(
                "Сверху — что идёт сейчас и сколько до звонка.",
                "Стрелки ← → листают недели, кружки с днями — переключают день.",
                "Нажми на урок, чтобы записать домашку, заметку или прикрепить фото доски. Всё сохраняется само.",
            ),
        ),
        Page(
            "Домашка", "Ничего не забудешь",
            listOf(
                "Кнопка «Записать ДЗ» — выбираешь предмет, задание само прикрепится к следующему уроку.",
                "Кружок слева — отметить, что сделано.",
                "Домашка разбита по неделям, хвосты с прошлых недель собраны отдельно.",
                "Вечером придёт напоминание о том, что не сделано на завтра. Время меняется в настройках.",
            ),
        ),
        Page(
            "Дневник и оценки", "Подключи электронный дневник",
            listOf(
                "Вкладка «Оценки» → «Госуслуги Моя школа» (со своих Госуслуг) или «ЭД СПб» (если ученик привязан, обычно у родителя).",
                "Пароль вводится только на сайте Госуслуг — приложение его не видит.",
                "Домашка из дневника сама появится у уроков, а о новых оценках придёт уведомление.",
                "«Дневник» — вся неделя: у каждого урока оценки за день, домашка и что задали.",
                "У предмета есть «Прогноз»: сколько нужно пятёрок, чтобы вышла 4 или 5.",
            ),
        ),
        Page(
            "Звонки", "Телефон сам замолчит на уроке",
            listOf(
                "За 5 минут до урока придёт уведомление с кабинетом и обратным отсчётом.",
                "На уроке телефон станет беззвучным, а после — вернётся как было. Для полной тишины разреши доступ «Не беспокоить» в настройках.",
                "На экране блокировки видно текущий урок и сколько до звонка.",
            ),
        ),
        Page(
            "Виджеты", "Расписание на главном экране",
            listOf(
                "Зажми пустое место на главном экране → «Виджеты» → «Звонок».",
                "Есть три виджета: весь день, следующий урок с отсчётом и домашка. Там же видно, сколько дней до каникул.",
                "На экран блокировки Samsung: Настройки → «На экране блокировки» → включи календарь и добавь виджет «Календарь».",
            ),
        ),
        Page(
            "Готово", "Если что-то не так",
            listOf(
                "Настройки → «Что-то не работает?» — опиши проблему и отправь отчёт куда удобно. Входить никуда не нужно.",
                "Обновления приходят сами: увидишь уведомление «Доступно новое обновление».",
            ),
        ),
    )
}

@Composable
fun OnboardingDialog(onDone: () -> Unit) {
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        MonoBackground { OnboardingContent(onDone) }
    }
}

@Composable
private fun OnboardingContent(onDone: () -> Unit) {
    val m = LocalMono.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    val pages = Onboarding.PAGES
    val last = page == pages.lastIndex
    var dragX by remember { mutableStateOf(0f) }
    BackHandler(enabled = page > 0) { page-- }
    val p = pages[page]

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        if (dragX < -120f && page < pages.lastIndex) page++
                        else if (dragX > 120f && page > 0) page--
                        dragX = 0f
                    },
                ) { _, d -> dragX += d }
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${page + 1} из ${pages.size}", style = MaterialTheme.typography.labelLarge, color = m.dim, modifier = Modifier.weight(1f))
            if (!last) TextButton(onClick = onDone) { Text("Пропустить", color = m.dim) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 24.dp)) {
            Text(p.kicker.uppercase(), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = m.dim)
            Spacer(Modifier.height(6.dp))
            GradientText(p.title, MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp))
            Spacer(Modifier.height(20.dp))
            p.points.forEachIndexed { i, t ->
                MonoCard(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(m.accent),
                            contentAlignment = Alignment.Center,
                        ) { Text("${i + 1}", color = m.onAccent, style = MaterialTheme.typography.labelMedium) }
                        Spacer(Modifier.width(12.dp))
                        Text(t, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center) {
            pages.indices.forEach { i ->
                Box(
                    Modifier.padding(horizontal = 3.dp).size(if (i == page) 10.dp else 7.dp).clip(CircleShape)
                        .background(if (i == page) m.text else m.border),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (page > 0) TextButton(onClick = { page-- }) { Text("Назад") }
            Spacer(Modifier.weight(1f))
            Button(onClick = { if (last) onDone() else page++ }) { Text(if (last) "Начать" else "Далее") }
        }
    }
}
