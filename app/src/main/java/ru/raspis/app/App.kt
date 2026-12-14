package ru.raspis.app

import android.app.Application
import ru.raspis.app.notify.LessonAlarms

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        LessonAlarms.createChannel(this)
        LessonAlarms.reschedule(this)
        ru.raspis.app.notify.MuteController.reschedule(this)
    }
}
