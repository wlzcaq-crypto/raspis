package ru.raspis.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.raspis.app.data.AppClock
import ru.raspis.app.diary.Grade
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor

/** Расчёт прогноза: сколько нужно отметок, чтобы средний дотянул до порога. */
object GradeForecast {
    /** Порог итоговой: обычно 3,5 → «4», 4,5 → «5», 2,5 → «3». */
    fun threshold(target: Int) = target - 0.5

    /** Оценки текущего полугодия; если там пусто — все. */
    fun periodGrades(list: List<Grade>, today: LocalDate): List<Int> {
        val start = if (today.monthValue >= 8) LocalDate.of(today.year, 9, 1) else LocalDate.of(today.year, 1, 1)
        val inPeriod = list.filter { g -> runCatching { LocalDate.parse(g.date) >= start }.getOrDefault(false) }.mapNotNull { it.numeric }
        return inPeriod.ifEmpty { list.mapNotNull { it.numeric } }
    }

    /** Сколько отметок [mark] подряд нужно, чтобы средний стал ≥ порога. null — недостижимо этой отметкой. */
    fun needed(marks: List<Int>, target: Int, mark: Int): Int? {
        val thr = threshold(target)
        val sum = marks.sum().toDouble(); val n = marks.size
        if (n > 0 && sum / n >= thr) return 0
        if (mark <= thr) return null
        return ceil((thr * n - sum) / (mark - thr) - 1e-9).toInt().coerceAtLeast(0)
    }

    /** Сколько двоек можно «пережить», оставаясь ≥ порога. */
    fun spareTwos(marks: List<Int>, target: Int): Int {
        val thr = threshold(target)
        val sum = marks.sum().toDouble(); val n = marks.size
        if (n == 0 || sum / n < thr) return 0
        return floor((sum - thr * n) / (thr - 2) + 1e-9).toInt().coerceAtLeast(0)
    }

    fun parseMarks(text: String): List<Int> = text.filter { it in '1'..'5' }.map { it - '0' }
}

/** Средний балл по неделям: за саму неделю и накопленный. */
object AverageStats {
    data class Week(val monday: LocalDate, val avg: Double?, val cumulative: Double?)

    fun weekly(grades: List<Grade>, today: LocalDate, weeks: Int = 10): List<Week> {
        val marks = grades.mapNotNull { g -> g.numeric?.let { v -> runCatching { LocalDate.parse(g.date) }.getOrNull()?.let { it to v } } }
        if (marks.isEmpty()) return emptyList()
        val thisMonday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val firstMonday = thisMonday.minusWeeks((weeks - 1).toLong())
        return (0 until weeks).map { i ->
            val mon = firstMonday.plusWeeks(i.toLong())
            val end = mon.plusDays(7)
            val wk = marks.filter { it.first >= mon && it.first < end }.map { it.second }
            val upTo = marks.filter { it.first < end }.map { it.second }
            Week(mon, wk.takeIf { it.isNotEmpty() }?.average(), upTo.takeIf { it.isNotEmpty() }?.average())
        }
    }
}

fun plural(n: Int, one: String, few: String, many: String): String {
    val m10 = n % 10; val m100 = n % 100
    return when {
        m100 in 11..14 -> many
        m10 == 1 -> one
        m10 in 2..4 -> few
        else -> many
    }
}

private fun markWord(mark: Int, n: Int) = when (mark) {
    5 -> plural(n, "пятёрка", "пятёрки", "пятёрок")
    4 -> plural(n, "четвёрка", "четвёрки", "четвёрок")
    3 -> plural(n, "тройка", "тройки", "троек")
    else -> plural(n, "двойка", "двойки", "двоек")
}

@Composable
fun GradeForecastDialog(subject: String, list: List<Grade>, onDismiss: () -> Unit) {
    val m = LocalMono.current
    val marks = remember(list) { GradeForecast.periodGrades(list, AppClock.today()) }
    var target by remember { mutableIntStateOf(if (marks.isNotEmpty() && marks.average() >= 4.5) 5 else if (marks.isNotEmpty() && marks.average() >= 3.5) 5 else 4) }
    var whatIf by remember { mutableStateOf("") }
    val extra = GradeForecast.parseMarks(whatIf)
    val all = marks + extra
    val avg = if (all.isEmpty()) null else all.average()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Прогноз · $subject") },
        text = {
            Column {
                Text(
                    "Сейчас за полугодие: " + (if (marks.isEmpty()) "оценок нет" else "%.2f".format(marks.average()) + " (${marks.size} ${plural(marks.size, "оценка", "оценки", "оценок")})"),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Text("Хочу в итоге", style = MaterialTheme.typography.labelLarge, color = m.dim)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf(3, 4, 5).forEach { t -> MonoPill("«$t»", target == t) { target = t } }
                }
                Spacer(Modifier.height(12.dp))
                val have = avg != null && avg >= GradeForecast.threshold(target)
                if (have) {
                    val spare = GradeForecast.spareTwos(all, target)
                    Text("«$target» уже выходит ✓", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (spare == 0) "Но запаса нет: одна двойка — и средний опустится ниже ${"%.1f".format(GradeForecast.threshold(target))}."
                        else "Запас: можно получить до $spare ${markWord(2, spare)} и всё равно остаться на «$target».",
                        style = MaterialTheme.typography.bodyMedium, color = m.dim,
                    )
                } else {
                    val lines = (5 downTo target).mapNotNull { mark ->
                        GradeForecast.needed(all, target, mark)?.takeIf { it > 0 }?.let { n -> "$n ${markWord(mark, n)}" }
                    }
                    if (lines.isEmpty()) {
                        Text("Только пятёрками и то тяжело — поговори с учителем про исправление.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text("Нужно ещё:", style = MaterialTheme.typography.bodyMedium, color = m.dim)
                        Text(lines.joinToString("  или  "), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = whatIf,
                    onValueChange = { v -> whatIf = v.filter { it in '1'..'5' || it == ' ' }.take(30) },
                    label = { Text("А если получу… (например 5 4 5)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (extra.isNotEmpty() && avg != null) {
                    Text(
                        "Средний станет %.2f".format(avg),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Text(
                    "Считаю обычное округление: от 3,5 — «4», от 4,5 — «5». Учитель может учитывать веса работ, так что это ориентир.",
                    style = MaterialTheme.typography.bodySmall, color = m.faint, modifier = Modifier.padding(top = 10.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Ок") } },
    )
}

@Composable
fun AverageChartCard(grades: List<Grade>) {
    val m = LocalMono.current
    val weeks = remember(grades) { AverageStats.weekly(grades, AppClock.today()) }
    if (weeks.isEmpty()) return
    val lo = 2.0; val hi = 5.0
    MonoCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Средний балл по неделям", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                weeks.lastOrNull { it.cumulative != null }?.cumulative?.let {
                    Text("%.2f".format(it), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(12.dp))
            val bar = m.text
            val line = m.dim
            val grid = m.border
            Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                val w = size.width; val h = size.height
                fun y(v: Double) = (h - ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0) * h).toFloat()
                for (g in listOf(3.0, 4.0, 5.0)) {
                    drawLine(grid, Offset(0f, y(g)), Offset(w, y(g)), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                val step = w / weeks.size
                val bw = step * 0.46f
                weeks.forEachIndexed { i, wk ->
                    wk.avg?.let { a ->
                        val top = y(a)
                        drawRoundRect(
                            bar.copy(alpha = 0.85f), topLeft = Offset(i * step + (step - bw) / 2, top),
                            size = Size(bw, h - top), cornerRadius = CornerRadius(6.dp.toPx()),
                        )
                    }
                }
                var prev: Offset? = null
                weeks.forEachIndexed { i, wk ->
                    wk.cumulative?.let { c ->
                        val p = Offset(i * step + step / 2, y(c))
                        prev?.let { drawLine(line, it, p, strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round) }
                        drawCircle(line, 3.5.dp.toPx(), p)
                        prev = p
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                weeks.forEach { wk ->
                    Text(
                        "${wk.monday.dayOfMonth}.${"%02d".format(wk.monday.monthValue)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp), color = m.dim,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                }
            }
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("▮ за неделю", style = MaterialTheme.typography.bodySmall, color = m.text)
                Spacer(Modifier.width(14.dp))
                Text("● общий средний", style = MaterialTheme.typography.bodySmall, color = m.dim)
            }
        }
    }
}
