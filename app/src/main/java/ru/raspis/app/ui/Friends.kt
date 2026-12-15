package ru.raspis.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.Friend
import ru.raspis.app.data.Lesson
import ru.raspis.app.data.Schedule
import ru.raspis.app.data.dayName
import ru.raspis.app.data.dayShort
import ru.raspis.app.data.fmtTime
import java.time.DayOfWeek
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// ================= Сравнение расписаний =================

object FriendCompare {
    data class Span(val start: Int, val end: Int) { val len get() = end - start }
    data class Day(val mine: List<Pair<Int, Lesson>>, val theirs: List<Pair<Int, Lesson>>, val together: List<Span>, val myEnd: Int?, val theirEnd: Int?)

    private fun busy(s: Schedule, day: Int): List<Span> =
        s.days.getOrNull(day).orEmpty().mapIndexedNotNull { i, l ->
            if (l.isEmpty) null else s.bells.getOrNull(i)?.let { Span(it.start, it.end) }
        }

    /** Когда оба свободны в учебное время (перемены и окна), по минутам. */
    fun day(me: Schedule, friend: Schedule, day: Int): Day {
        val a = busy(me, day); val b = busy(friend, day)
        val mine = me.days.getOrNull(day).orEmpty().mapIndexedNotNull { i, l -> if (l.isEmpty) null else (i + 1) to l }
        val theirs = friend.days.getOrNull(day).orEmpty().mapIndexedNotNull { i, l -> if (l.isEmpty) null else (i + 1) to l }
        if (a.isEmpty() || b.isEmpty()) return Day(mine, theirs, emptyList(), a.maxOfOrNull { it.end }, b.maxOfOrNull { it.end })
        // общее учебное время: от позднего начала до раннего конца
        val from = max(a.minOf { it.start }, b.minOf { it.start })
        val to = min(a.maxOf { it.end }, b.maxOf { it.end })
        val all = (a + b).sortedBy { it.start }
        val free = mutableListOf<Span>()
        var cur = from
        for (s in all) {
            if (s.end <= cur) continue
            if (s.start > cur && s.start <= to) free += Span(cur, min(s.start, to))
            cur = max(cur, s.end)
            if (cur >= to) break
        }
        return Day(mine, theirs, free.filter { it.len >= 5 }, a.maxOf { it.end }, b.maxOf { it.end })
    }
}

@Composable
fun FriendCompareDialog(data: AppData, friend: Friend, onDismiss: () -> Unit) {
    val today = AppClock.today()
    val dayCount = if (data.showSaturday || friend.schedule.days.getOrNull(5)?.any { !it.isEmpty } == true) 6 else 5
    var day by remember { mutableStateOf(if (today.dayOfWeek.value - 1 < dayCount) today.dayOfWeek.value - 1 else 0) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MonoBackground {
            val m = LocalMono.current
            val c = remember(day, friend, data.schedule) { FriendCompare.day(data.schedule, friend.schedule, day) }
            LazyColumn(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Ты и ${friend.name}", style = MaterialTheme.typography.labelLarge, color = m.dim)
                            GradientText("Вместе", MaterialTheme.typography.headlineLarge.copy(fontSize = 34.sp))
                        }
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "Закрыть") }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (i in 0 until dayCount) {
                            MonoPill(dayShort(DayOfWeek.of(i + 1)), day == i, Modifier.weight(1f)) { day = i }
                        }
                    }
                }
                item {
                    HeroCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Text("ОБА СВОБОДНЫ", style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.5.sp), color = m.heroDim)
                            if (c.together.isEmpty()) {
                                Text(
                                    if (c.mine.isEmpty() || c.theirs.isEmpty()) "У кого-то из вас в этот день нет уроков" else "Общих перемен нет",
                                    color = m.heroText, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                            c.together.forEach { s ->
                                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${fmtTime(s.start)}–${fmtTime(s.end)}", color = m.heroText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        (if (s.len > 25) "окно" else "перемена") + " · ${s.len} мин",
                                        color = m.heroDim, style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                            if (c.myEnd != null && c.theirEnd != null) {
                                Text(
                                    if (c.myEnd == c.theirEnd) "Заканчиваете вместе в ${fmtTime(c.myEnd)}"
                                    else "Ты заканчиваешь в ${fmtTime(c.myEnd)}, ${friend.name} — в ${fmtTime(c.theirEnd)}" +
                                        " (ждать ${abs(c.myEnd - c.theirEnd)} мин)",
                                    color = m.heroDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                        }
                    }
                }
                item { SectionLabel(dayName(AppClock.today().with(DayOfWeek.of(day + 1))), Modifier.padding(top = 6.dp, start = 4.dp)) }
                val maxNo = max(c.mine.maxOfOrNull { it.first } ?: 0, c.theirs.maxOfOrNull { it.first } ?: 0)
                item {
                    MonoCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Row(Modifier.padding(bottom = 6.dp)) {
                                Spacer(Modifier.width(26.dp))
                                Text("Я", color = m.dim, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                                Text(friend.name, color = m.dim, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            for (n in 1..maxNo) {
                                val mine = c.mine.firstOrNull { it.first == n }?.second
                                val theirs = c.theirs.firstOrNull { it.first == n }?.second
                                val same = mine != null && theirs != null && ru.raspis.app.diary.SubjectMatch.matches(mine.subject, theirs.subject)
                                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("$n", color = m.dim, modifier = Modifier.width(26.dp))
                                    CompareCell(mine, data.schedule.bells.getOrNull(n - 1)?.start, Modifier.weight(1f))
                                    CompareCell(theirs, friend.schedule.bells.getOrNull(n - 1)?.start, Modifier.weight(1f), highlight = same)
                                }
                            }
                            if (maxNo == 0) Text("Уроков нет", color = m.dim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareCell(l: Lesson?, start: Int?, modifier: Modifier, highlight: Boolean = false) {
    val m = LocalMono.current
    Column(modifier.padding(end = 6.dp)) {
        if (l == null) {
            Text("свободен", color = m.faint, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(l.subject, style = MaterialTheme.typography.bodyMedium, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(start?.let(::fmtTime), l.room.takeIf { it.isNotBlank() }?.let { "каб. $it" }).joinToString(" · ") + if (highlight) " · вместе" else "",
                style = MaterialTheme.typography.bodySmall, color = m.dim, maxLines = 1,
            )
        }
    }
}

// ================= Обрезка фото =================

private fun loadPreview(ctx: Context, uri: Uri): android.graphics.Bitmap? = runCatching {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, b) }
    var s = 1
    while (b.outWidth / s > 1600 || b.outHeight / s > 2400) s *= 2
    ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
}.getOrNull()

/** Выдели рамкой нужную часть расписания. Возвращает долю картинки (0..1). */
@Composable
fun CropDialog(uri: Uri, title: String, onDone: (RectF?) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val bmp = remember(uri) { loadPreview(ctx, uri) }
    var r by remember(uri) { mutableStateOf(Rect(0.05f, 0.05f, 0.95f, 0.95f)) }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MonoBackground {
            val m = LocalMono.current
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.titleLarge)
                        Text("Потяни за углы, чтобы осталось только нужное расписание", style = MaterialTheme.typography.bodySmall, color = m.dim)
                    }
                    IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, "Отмена") }
                }
                Spacer(Modifier.height(10.dp))
                if (bmp == null) {
                    Text("Не удалось открыть фото", color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                } else {
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val density = LocalDensity.current
                        val boxW = with(density) { maxWidth.toPx() }
                        val boxH = with(density) { maxHeight.toPx() }
                        val scale = min(boxW / bmp.width, boxH / bmp.height)
                        val w = bmp.width * scale; val h = bmp.height * scale
                        val ox = (boxW - w) / 2; val oy = (boxH - h) / 2
                        val handle = with(density) { 36.dp.toPx() }
                        var mode by remember { mutableStateOf(-1) }
                        Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        Canvas(
                            Modifier.fillMaxSize().pointerInput(bmp) {
                                detectDragGestures(
                                    onDragStart = { p ->
                                        val corners = listOf(Offset(r.left, r.top), Offset(r.right, r.top), Offset(r.left, r.bottom), Offset(r.right, r.bottom))
                                            .map { Offset(ox + it.x * w, oy + it.y * h) }
                                        val i = corners.indexOfFirst { (it - p).getDistance() < handle }
                                        val inside = p.x in (ox + r.left * w)..(ox + r.right * w) && p.y in (oy + r.top * h)..(oy + r.bottom * h)
                                        mode = if (i >= 0) i else if (inside) 4 else -1
                                    },
                                    onDragEnd = { mode = -1 },
                                ) { change, d ->
                                    change.consume()
                                    val dx = d.x / w; val dy = d.y / h
                                    val minS = 0.08f
                                    r = when (mode) {
                                        0 -> r.copy(left = (r.left + dx).coerceIn(0f, r.right - minS), top = (r.top + dy).coerceIn(0f, r.bottom - minS))
                                        1 -> r.copy(right = (r.right + dx).coerceIn(r.left + minS, 1f), top = (r.top + dy).coerceIn(0f, r.bottom - minS))
                                        2 -> r.copy(left = (r.left + dx).coerceIn(0f, r.right - minS), bottom = (r.bottom + dy).coerceIn(r.top + minS, 1f))
                                        3 -> r.copy(right = (r.right + dx).coerceIn(r.left + minS, 1f), bottom = (r.bottom + dy).coerceIn(r.top + minS, 1f))
                                        4 -> {
                                            val mx = dx.coerceIn(-r.left, 1f - r.right); val my = dy.coerceIn(-r.top, 1f - r.bottom)
                                            r.translate(mx, my)
                                        }
                                        else -> r
                                    }
                                }
                            },
                        ) {
                            val sel = Rect(ox + r.left * w, oy + r.top * h, ox + r.right * w, oy + r.bottom * h)
                            val shade = Color.Black.copy(alpha = 0.55f)
                            drawRect(shade, Offset(ox, oy), Size(w, sel.top - oy))
                            drawRect(shade, Offset(ox, sel.bottom), Size(w, oy + h - sel.bottom))
                            drawRect(shade, Offset(ox, sel.top), Size(sel.left - ox, sel.height))
                            drawRect(shade, Offset(sel.right, sel.top), Size(ox + w - sel.right, sel.height))
                            drawRect(Color.White, sel.topLeft, sel.size, style = Stroke(2.dp.toPx()))
                            listOf(sel.topLeft, sel.topRight, sel.bottomLeft, sel.bottomRight).forEach { drawCircle(Color.White, 9.dp.toPx(), it) }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { onDone(null) }, modifier = Modifier.weight(1f)) { Text("Всё фото") }
                    Button(onClick = { onDone(RectF(r.left, r.top, r.right, r.bottom)) }, modifier = Modifier.weight(1f), enabled = bmp != null) { Text("Распознать") }
                }
            }
        }
    }
}

/** Ряд друзей в настройках. */
@Composable
fun FriendRow(f: Friend, onOpen: () -> Unit, onDelete: () -> Unit) {
    val m = LocalMono.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).background(m.accent), contentAlignment = Alignment.Center) {
            Text(f.name.take(1).uppercase(), color = m.onAccent, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, style = MaterialTheme.typography.bodyLarge)
            Text("${f.schedule.days.sumOf { d -> d.count { !it.isEmpty } }} уроков в неделю", style = MaterialTheme.typography.bodySmall, color = m.dim)
        }
        androidx.compose.material3.TextButton(onClick = onOpen) { Text("Сравнить") }
        IconButton(onClick = onDelete) { Icon(Icons.Filled.Close, "Удалить") }
    }
}
