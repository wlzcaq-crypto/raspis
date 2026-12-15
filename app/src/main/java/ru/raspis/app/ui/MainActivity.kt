package ru.raspis.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

/** Что открыть при запуске (из виджета или уведомления). */
data class OpenRequest(
    val date: LocalDate? = null,
    val lessonNo: Int? = null,
    val tab: String? = null,
    /** Код расписания, присланный через «Поделиться». */
    val importCode: String? = null,
    val nonce: Long = System.nanoTime(),
)

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_DATE = "open_date"
        const val EXTRA_LESSON = "open_lesson"
        const val EXTRA_TAB = "open_tab"
    }

    private val requests = MutableStateFlow<OpenRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handle(intent)
            askNotificationsOnce()
        }
        setContent {
            AppTheme { AppRoot(requests) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Android 13+: без разрешения напоминания об уроках не показываются. Спрашиваем один раз. */
    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notif", false)) return
        prefs.edit().putBoolean("asked_notif", true).apply()
        notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val date = intent.getStringExtra(EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val no = intent.getIntExtra(EXTRA_LESSON, 0).takeIf { it > 0 }
        val tab = intent.getStringExtra(EXTRA_TAB)
        val shared = if (intent.action == Intent.ACTION_SEND) intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.contains("ZVONOK1:") } else null
        if (date != null || tab != null || shared != null) requests.value = OpenRequest(date, no, tab, shared)
    }
}
