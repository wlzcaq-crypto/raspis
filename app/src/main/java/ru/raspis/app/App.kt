package ru.raspis.app

import android.app.Application
import kotlinx.coroutines.launch
import ru.raspis.app.notify.LessonAlarms

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ru.raspis.app.report.BugReport.install(this)
        LessonAlarms.createChannel(this)
        ru.raspis.app.notify.MuteController.createChannel(this)
        ru.raspis.app.notify.LiveLesson.createChannel(this)
        ru.raspis.app.notify.EveningHomework.createChannel(this)
        LessonAlarms.reschedule(this)
        ru.raspis.app.notify.MuteController.reschedule(this)
        ru.raspis.app.notify.LiveLesson.reschedule(this)
        ru.raspis.app.update.UpdateWorker.schedule(this)
        ru.raspis.app.notify.EveningHomework.reschedule(this)
        ru.raspis.app.diary.DiarySync.schedule(this)
        ru.raspis.app.notify.LessonCalendar.sync(this)
        val app = this
        ru.raspis.app.data.AppScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            ru.raspis.app.data.HwPhotos.cleanup(app, ru.raspis.app.data.Repo.get(app))
        }
    }
}
