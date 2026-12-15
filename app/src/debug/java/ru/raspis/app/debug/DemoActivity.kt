package ru.raspis.app.debug

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.glance.appwidget.GlanceAppWidgetManager
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.Homework
import ru.raspis.app.data.Repo
import ru.raspis.app.ui.MainActivity
import ru.raspis.app.widget.ScheduleWidget
import ru.raspis.app.widget.ScheduleWidgetReceiver
import java.time.LocalDateTime

/**
 * Отладочный экран для скриншотов.
 * adb shell am start -n ru.raspis.app/.debug.DemoActivity --es now 2026-12-14T10:50 --es mode app|widgets1|widgets2 [--es tab hw] ...
 */
class DemoActivity : Activity() {
    private val scope = MainScope()
    private var host: AppWidgetHost? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("now")?.let { AppClock.override = LocalDateTime.parse(it) }
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean("asked_notif", true).apply()
        getSharedPreferences("ui", MODE_PRIVATE).edit().apply {
            if (intent.getStringExtra("guide") == "1") { putBoolean("onboarded", false); remove("seen_version") }
            else putBoolean("onboarded", true)
        }.apply()
        if (intent.getBooleanExtra("seed", true)) seed()

        when (intent.getStringExtra("mode") ?: "app") {
            "widgets1" -> showWidgets(listOf(110 to 56, 300 to 64, 300 to 130, 180 to 130))
            "widgets2" -> showWidgets(listOf(320 to 300, 320 to 420))
            else -> {
                startActivity(Intent(this, MainActivity::class.java).apply {
                    intent.extras?.let { putExtras(it) }
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                finish()
            }
        }
    }

    private fun seed() {
        val today = AppClock.today()
        Repo.update(this) { d0 ->
            val d = if (d0.schedule.days.all { day -> day.all { it.isEmpty } }) d0.copy(schedule = ru.raspis.app.data.DefaultSchedule.value) else d0
            if (d.homework.isNotEmpty()) d else d.copy(
                homework = listOf(
                    Homework(1, today.toString(), 5, "Алгебра", "№ 245, 247, 251 (б)"),
                    Homework(2, today.plusDays(1).toString(), 2, "Геометрия", "Выучить теорему о трёх перпендикулярах"),
                    Homework(3, today.plusDays(1).toString(), 6, "Литература", "Прочитать «Отцы и дети», гл. 1–10"),
                    Homework(4, today.plusDays(2).toString(), 5, "Физика", "Параграф 14, задачи 3–5", done = true),
                    Homework(5, today.minusDays(1).toString(), 1, "РВ", "Подготовить вопросы", done = false),
                ),
                subjectNotes = mapOf("Алгебра" to "Тетрадь на клетку, учебник Мордковича"),
            )
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun showWidgets(sizes: List<Pair<Int, Int>>) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(48), dp(16), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#4A5BD8"), Color.parseColor("#7A4FC0"), Color.parseColor("#D0607A")),
            )
        }
        setContentView(root)
        val mgr = AppWidgetManager.getInstance(this)
        val h = AppWidgetHost(this, 4242).also { host = it }
        h.startListening()
        val provider = ComponentName(this, ScheduleWidgetReceiver::class.java)
        val ids = mutableListOf<Int>()
        for ((w, hgt) in sizes) {
            val id = h.allocateAppWidgetId()
            val opts = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hgt)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hgt)
                if (Build.VERSION.SDK_INT >= 31) {
                    putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w.toFloat(), hgt.toFloat())))
                }
            }
            if (!mgr.bindAppWidgetIdIfAllowed(id, provider, opts)) {
                root.addView(TextView(this).apply { text = "bind not allowed"; setTextColor(Color.WHITE) })
                continue
            }
            mgr.updateAppWidgetOptions(id, opts)
            val view = h.createView(this, id, mgr.getAppWidgetInfo(id))
            if (Build.VERSION.SDK_INT >= 31) view.updateAppWidgetSize(opts, listOf(SizeF(w.toFloat(), hgt.toFloat())))
            val frame = FrameLayout(this)
            frame.addView(view, FrameLayout.LayoutParams(dp(w), dp(hgt)))
            root.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(14) })
            ids += id
        }
        scope.launch {
            val gm = GlanceAppWidgetManager(this@DemoActivity)
            for (id in ids) ScheduleWidget().update(this@DemoActivity, gm.getGlanceIdBy(id))
        }
    }

    override fun onDestroy() {
        host?.stopListening()
        super.onDestroy()
    }
}
