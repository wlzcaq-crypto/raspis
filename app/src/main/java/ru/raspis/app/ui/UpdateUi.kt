package ru.raspis.app.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import ru.raspis.app.BuildConfig
import ru.raspis.app.update.Updater

@Stable
class UpdateState {
    var checking by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var progress by mutableStateOf<Float?>(null)
    var available by mutableStateOf<Updater.Release?>(null)
}

private fun CoroutineScope.check(ctx: Context, st: UpdateState, silent: Boolean) = launch {
    st.checking = true
    when (val r = Updater.check(ctx)) {
        is Updater.CheckResult.Available -> { st.available = r.release; st.status = "Доступна версия ${r.release.name.substringAfterLast(' ')}" }
        Updater.CheckResult.UpToDate -> st.status = "Установлена последняя версия"
        is Updater.CheckResult.Failed -> if (!silent) st.status = r.message
    }
    st.checking = false
}

private fun CoroutineScope.install(ctx: Context, st: UpdateState, rel: Updater.Release) = launch {
    if (!Updater.canInstall(ctx)) {
        Toast.makeText(ctx, "Разреши установку обновлений для «Звонка» и нажми «Обновить» ещё раз", Toast.LENGTH_LONG).show()
        Updater.openInstallPermission(ctx)
        return@launch
    }
    st.progress = 0f
    val file = runCatching { Updater.download(ctx, rel) { st.progress = it } }
    st.progress = null
    file.onSuccess { Updater.install(ctx, it) }
        .onFailure { st.status = "Не удалось скачать: ${it.message ?: "нет связи"}" }
}

/** Блок в настройках. */
@Composable
fun UpdateSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember { UpdateState() }
    val m = LocalMono.current
    Column {
        Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge, color = m.text)
        st.status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = m.dim) }
        Spacer(Modifier.height(12.dp))
        val p = st.progress
        val rel = st.available
        when {
            p != null -> {
                Text("Скачиваю… ${(p * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = m.dim)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(m.border)) {
                    Box(Modifier.fillMaxWidth(p).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(m.accent))
                }
            }
            rel != null -> FilledTonalButton(onClick = { scope.install(ctx, st, rel) }) { Text("Обновить") }
            else -> FilledTonalButton(enabled = !st.checking, onClick = { scope.check(ctx, st, silent = false) }) {
                Text(if (st.checking) "Проверяю…" else "Проверить обновления")
            }
        }
    }
}

/** Тихая проверка при запуске: если есть новая версия — предложить обновиться. */
private var lastResumeCheck = 0L

@Composable
fun AutoUpdatePrompt() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember { UpdateState() }
    var dismissedCode by remember { mutableStateOf(0) }
    // проверяем при каждом возвращении в приложение, но не чаще раза в 2 минуты
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        val now = System.currentTimeMillis()
        if (!BuildConfig.DEBUG && now - lastResumeCheck > 2 * 60_000L) {
            lastResumeCheck = now
            scope.check(ctx, st, silent = true)
        }
    }
    val rel = st.available ?: return
    if (dismissedCode >= rel.versionCode) return
    val dismiss = { dismissedCode = rel.versionCode }
    val p = st.progress
    AlertDialog(
        onDismissRequest = { if (p == null) dismiss() },
        title = { Text("Есть обновление") },
        text = {
            Column {
                Text("${rel.name}. Установится поверх, расписание и домашка сохранятся.")
                st.status?.takeIf { it.startsWith("Не удалось") }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (p != null) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(LocalMono.current.border)) {
                        Box(Modifier.fillMaxWidth(p).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(LocalMono.current.accent))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = p == null, onClick = { scope.install(ctx, st, rel) }) { Text("Обновить") }
        },
        dismissButton = { TextButton(enabled = p == null, onClick = { dismiss() }) { Text("Позже") } },
    )
}
