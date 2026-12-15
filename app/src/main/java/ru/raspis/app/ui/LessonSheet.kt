package ru.raspis.app.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppData
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Homework
import ru.raspis.app.data.HwPhotos
import ru.raspis.app.data.Repo
import ru.raspis.app.data.Slot
import ru.raspis.app.data.dayShort
import ru.raspis.app.data.fmtDate
import ru.raspis.app.data.fmtRange
import ru.raspis.app.data.relDay
import java.io.File
import java.time.LocalDate

/** Ближайшие уроки этого предмета, начиная с [from] (включая его). */
private fun occurrences(data: AppData, from: Slot, count: Int): List<Slot> {
    val list = mutableListOf(from)
    var cur = from
    while (list.size < count) {
        val n = DayLogic.nextOccurrence(data, from.lesson.subject, cur.date, cur.no) ?: break
        list += n; cur = n
    }
    return list
}

private fun slotLabel(s: Slot, today: LocalDate): String {
    val day = when (s.date) {
        today -> "сегодня"
        today.plusDays(1) -> "завтра"
        else -> "${dayShort(s.date.dayOfWeek).lowercase()}, ${fmtDate(s.date)}"
    }
    return "$day · ${s.no} ур."
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LessonSheet(data: AppData, t: SheetTarget, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val m = LocalMono.current
    val scope = rememberCoroutineScope()
    val opened = remember(t) { DayLogic.slotAt(data, t.date, t.no) }
    if (opened == null || opened.lesson.isEmpty) {
        LaunchedEffect(t) { onDismiss() }
        return
    }
    val today = AppClock.today()
    val subject = opened.lesson.subject
    // Варианты: этот урок + 7 следующих. Данные о ДЗ берём из актуального состояния.
    val options = remember(t, data.homework, data.holidays, data.schedule) { occurrences(data, opened, 8) }
    val started = t.date.atStartOfDay().plusMinutes(opened.bell.start.toLong()) <= AppClock.now()
    var targetIdx by remember(t) {
        // Урок уже начался и к нему ничего не задано → по умолчанию следующий урок
        mutableStateOf(if (t.auto && started && opened.homework == null && options.size > 1) 1 else 0)
    }
    val target = options.getOrElse(targetIdx) { opened }

    // Черновик
    var text by remember(t) { mutableStateOf(target.homework?.text ?: "") }
    var done by remember(t) { mutableStateOf(target.homework?.done ?: false) }
    val photos = remember(t) { mutableStateListOf<String>().apply { addAll(target.homework?.photos.orEmpty()) } }
    val added = remember(t) { mutableStateListOf<String>() }   // добавлены в этом окне
    var loadedFrom by remember(t) { mutableStateOf(target.homework) }
    var note by remember(t) { mutableStateOf(data.subjectNotes[subject] ?: "") }
    var viewer by remember { mutableStateOf<Int?>(null) }
    var closed by remember(t) { mutableStateOf(false) }

    fun draftChanged(): Boolean {
        val src = loadedFrom
        return text.trim() != (src?.text ?: "") || photos.toList() != src?.photos.orEmpty() || done != (src?.done ?: false)
    }

    /** Записывает черновик на урок [slot]. Возвращает сохранённое ДЗ. */
    fun saveDraftTo(slot: Slot): Homework {
        val existing = slot.homework
        val hw = Homework(
            id = loadedFrom?.id ?: existing?.id ?: Repo.newId(),
            date = slot.date.toString(),
            lessonNo = slot.no,
            subject = subject,
            text = text.trim(),
            done = done,
            photos = photos.toList(),
        )
        // Фото, убранные из черновика, удаляем с диска
        val removed = (loadedFrom?.photos.orEmpty() + existing?.photos.orEmpty()).toSet() - photos.toSet()
        Repo.upsertHomework(ctx, hw)
        HwPhotos.delete(ctx, removed)
        added.clear()
        return hw
    }

    fun load(hw: Homework?) {
        text = hw?.text ?: ""
        done = hw?.done ?: false
        photos.clear(); photos.addAll(hw?.photos.orEmpty())
        loadedFrom = hw
    }

    fun selectTarget(i: Int) {
        if (i == targetIdx) return
        val newT = options[i]
        when {
            // Ничего не меняли — просто показываем, что записано на выбранный урок
            !draftChanged() -> load(newT.homework)
            // Меняли, а на выбранном уроке пусто — переносим черновик туда
            newT.homework == null -> {}
            // Меняли, а там уже есть ДЗ — сохраняем черновик на текущий урок и открываем то
            else -> {
                saveDraftTo(target)
                Toast.makeText(ctx, "Сохранено: ${slotLabel(target, today)}", Toast.LENGTH_SHORT).show()
                load(newT.homework)
            }
        }
        targetIdx = i
    }

    fun persist(showToast: Boolean) {
        if (closed) return
        closed = true
        if (draftChanged()) {
            val hw = saveDraftTo(target)
            if (showToast) {
                Toast.makeText(
                    ctx,
                    if (hw.isEmpty) "ДЗ удалено" else "Сохранено: ${slotLabel(target, today)}",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        if (note.trim() != (data.subjectNotes[subject] ?: "")) {
            Repo.update(ctx) { d ->
                val mm = d.subjectNotes.toMutableMap()
                if (note.isBlank()) mm.remove(subject) else mm[subject] = note.trim()
                d.copy(subjectNotes = mm)
            }
        }
        onDismiss()
    }

    fun cancel() {
        if (closed) return
        closed = true
        HwPhotos.delete(ctx, added.toList())
        onDismiss()
    }

    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val names = withContext(Dispatchers.IO) { uris.mapNotNull { HwPhotos.import(ctx, it) } }
            photos.addAll(names); added.addAll(names)
        }
    }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = cameraUri
        if (ok && u != null) scope.launch {
            val name = withContext(Dispatchers.IO) { HwPhotos.import(ctx, u) }
            if (name != null) { photos.add(name); added.add(name) }
        }
    }
    fun launchCamera() {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "shot.jpg")
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        cameraUri = uri
        runCatching { takePhoto.launch(uri) }.onFailure {
            Toast.makeText(ctx, "Камера недоступна", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- сканер домашки: фото доски/учебника → текст → §, №, стр. ----
    var scanAsk by remember { mutableStateOf(false) }
    var scanUri by remember { mutableStateOf<Uri?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<Pair<Uri, String>?>(null) }
    var scanCamUri by remember { mutableStateOf<Uri?>(null) }
    val scanCamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) scanCamUri?.let { scanUri = it }
    }
    val scanGallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) scanUri = u }
    fun launchScanCamera() {
        val dir = File(ctx.cacheDir, "camera").apply { mkdirs() }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(dir, "scan.jpg"))
        scanCamUri = uri
        runCatching { scanCamera.launch(uri) }.onFailure { Toast.makeText(ctx, "Камера недоступна", Toast.LENGTH_SHORT).show() }
    }
    scanUri?.let { u ->
        CropDialog(u, "Где написана домашка?", onDone = { rect ->
            scanUri = null
            scanning = true
            scope.launch {
                val res = runCatching { withContext(Dispatchers.Default) { ru.raspis.app.ocr.Ocr.readText(ctx, u, rect) } }
                scanning = false
                res.onSuccess { raw ->
                    val hw = ru.raspis.app.ocr.HwExtract.extract(raw)
                    if (hw.isBlank()) Toast.makeText(ctx, "Не получилось прочитать текст — попробуй сфоткать ближе и ровнее", Toast.LENGTH_LONG).show()
                    else scanResult = u to hw
                }.onFailure { Toast.makeText(ctx, "Ошибка распознавания: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }, onCancel = { scanUri = null })
    }
    if (scanAsk) {
        AlertDialog(
            onDismissRequest = { scanAsk = false },
            title = { Text("Сканер домашки") },
            text = { Text("Сфоткай доску или страницу учебника — найду параграфы, номера, страницы и упражнения и запишу их сюда.") },
            confirmButton = { TextButton(onClick = { scanAsk = false; launchScanCamera() }) { Text("Камера") } },
            dismissButton = { TextButton(onClick = { scanAsk = false; scanGallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text("Из галереи") } },
        )
    }
    scanResult?.let { (u, found) ->
        var edit by remember(found) { mutableStateOf(found) }
        var keepPhoto by remember(found) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { scanResult = null },
            title = { Text("Нашёл на фото") },
            text = {
                Column {
                    OutlinedTextField(edit, { edit = it }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    Row(Modifier.padding(top = 8.dp).clickable { keepPhoto = !keepPhoto }, verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(keepPhoto, { keepPhoto = it })
                        Text("Прикрепить и само фото")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val add = edit.trim()
                    if (add.isNotEmpty()) text = if (text.isBlank()) add else text.trimEnd() + "\n" + add
                    if (keepPhoto) scope.launch {
                        val name = withContext(Dispatchers.IO) { HwPhotos.import(ctx, u) }
                        if (name != null) { photos.add(name); added.add(name) }
                    }
                    scanResult = null
                }) { Text("Записать") }
            },
            dismissButton = { TextButton(onClick = { scanResult = null }) { Text("Отмена") } },
        )
    }

    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        // Свайп вниз / тап мимо / «назад» — сохраняем, а не теряем
        onDismissRequest = { persist(showToast = true) },
        sheetState = state,
        containerColor = if (m.dark) Color(0xFF0E0E0E) else Color.White,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlowDot(subjectColor(data, subject), 12.dp)
                Spacer(Modifier.width(10.dp))
                Text(subject, style = MaterialTheme.typography.headlineSmall, color = m.text)
            }
            Text(
                buildString {
                    append("${relDay(opened.date, today)} · ${opened.no} урок · ${fmtRange(opened.bell)}")
                    if (opened.lesson.room.isNotBlank()) append(" · каб. ${opened.lesson.room}")
                },
                color = m.dim, style = MaterialTheme.typography.bodyMedium,
            )

            Spacer(Modifier.height(18.dp))
            Text("Задание на урок", style = MaterialTheme.typography.titleSmall, color = m.text)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(end = 8.dp)) {
                items(options.size) { i ->
                    val s = options[i]
                    val sel = i == targetIdx
                    val shape = RoundedCornerShape(16.dp)
                    Column(
                        Modifier.clip(shape)
                            .background(if (sel) m.accent else Color.Transparent)
                            .border(1.dp, if (sel) m.accent else m.border, shape)
                            .clickable { selectTarget(i) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            if (i == 0) "Этот урок" else if (i == 1) "Следующий" else "Через ${i - 1}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sel) m.onAccent.copy(alpha = 0.7f) else m.dim,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(slotLabel(s, today), style = MaterialTheme.typography.labelLarge, color = if (sel) m.onAccent else m.text)
                            if (s.homework != null) {
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(6.dp).clip(CircleShape).background(if (sel) m.onAccent else m.accent))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Сохранится на: ${slotLabel(target, today)}",
                style = MaterialTheme.typography.bodySmall, color = m.dim,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Например: №245, 247; параграф 12") },
                minLines = 3,
            )

            // Фото
            Spacer(Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(photos.size, key = { photos[it] }) { i ->
                    Box(Modifier.size(84.dp)) {
                        PhotoThumb(photos[i], Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).clickable { viewer = i })
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.6f))
                                .clickable { photos.removeAt(i) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, "Убрать фото", tint = Color.White, modifier = Modifier.size(16.dp)) }
                    }
                }
                item {
                    AddTile("Галерея") { pickPhotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                }
                item { AddTile("Камера") { launchCamera() } }
                item { AddTile(if (scanning) "Читаю…" else "Скан ДЗ") { if (!scanning) scanAsk = true } }
            }

            if (loadedFrom != null || text.isNotBlank() || photos.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).clickable { done = !done }.padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(24.dp).clip(CircleShape)
                            .background(if (done) m.accent else Color.Transparent)
                            .border(1.5.dp, if (done) m.accent else m.dim, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (done) Text("✓", color = m.onAccent, style = MaterialTheme.typography.labelLarge) }
                    Spacer(Modifier.width(10.dp))
                    Text("Сделано", color = m.text)
                }
            }

            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = note, onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Заметка к предмету") },
                placeholder = { Text("Учитель, что принести…") },
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (loadedFrom != null) {
                    TextButton(onClick = {
                        text = ""; photos.clear(); done = false
                        persist(showToast = true)
                    }) {
                        Icon(Icons.Filled.Delete, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Удалить")
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { cancel() }) { Text("Отмена") }
                Button(onClick = { persist(showToast = true) }) { Text("Сохранить") }
            }
        }
    }

    viewer?.let { start ->
        PhotoViewer(photos.toList(), start) { viewer = null }
    }
}

@Composable
private fun AddTile(label: String, onClick: () -> Unit) {
    val m = LocalMono.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.size(84.dp).clip(shape).border(1.dp, m.border, shape).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Add, null, tint = m.text)
        Text(label, style = MaterialTheme.typography.labelSmall, color = m.dim)
    }
}

@Composable
fun PhotoThumb(name: String, modifier: Modifier = Modifier, size: Int = 300, scale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    val m = LocalMono.current
    val img by produceState<ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { HwPhotos.thumbnail(ctx, name, size)?.asImageBitmap() }
    }
    Box(modifier.background(if (scale == ContentScale.Fit) Color.Black else m.border)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = scale) }
    }
}

/** Просмотр фото на весь экран: листание и зум щипком. */
@Composable
fun PhotoViewer(photos: List<String>, start: Int, onClose: () -> Unit) {
    if (photos.isEmpty()) { onClose(); return }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val pager = rememberPagerState(initialPage = start.coerceIn(0, photos.lastIndex)) { photos.size }
            HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
                ZoomableImage(photos[page])
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${pager.currentPage + 1} / ${photos.size}", color = Color.White, modifier = Modifier.weight(1f).padding(start = 8.dp))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Закрыть", tint = Color.White) }
            }
            Spacer(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImage(name: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val st = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    PhotoThumb(
        name,
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; if (scale == 1f) offset = Offset.Zero }) }
            .transformable(st, canPan = { scale > 1f })
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        size = 1600,
        scale = ContentScale.Fit,
    )
}
