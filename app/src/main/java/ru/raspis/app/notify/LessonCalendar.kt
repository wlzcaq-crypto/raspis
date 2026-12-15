package ru.raspis.app.notify

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.raspis.app.data.AppClock
import ru.raspis.app.data.AppScope
import ru.raspis.app.data.DayLogic
import ru.raspis.app.data.Repo
import ru.raspis.app.report.BugReport
import java.time.ZoneId
import java.util.TimeZone

/**
 * Уроки на экране блокировки Samsung: сторонние виджеты туда не пускают, а виджет «Календарь» — можно.
 * Поэтому ведём отдельный локальный календарь «Звонок» (только на телефоне, никуда не синхронизируется)
 * с уроками на 2 недели вперёд: название — предмет, место — кабинет, в описании — домашка. Без напоминаний.
 */
object LessonCalendar {
    private const val ACCOUNT = "Звонок"
    private const val NAME = "zvonok_lessons"
    private val mutex = Mutex()

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun asSync(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun findCalendar(ctx: Context): Long? {
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.ACCOUNT_NAME}=? AND ${CalendarContract.Calendars.ACCOUNT_TYPE}=? AND ${CalendarContract.Calendars.NAME}=?",
            arrayOf(ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL, NAME), null,
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        return null
    }

    private fun createCalendar(ctx: Context): Long? {
        val v = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, ACCOUNT)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "Уроки (Звонок)")
            put(CalendarContract.Calendars.CALENDAR_COLOR, Color.rgb(230, 230, 230))
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_READ)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, ACCOUNT)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
        }
        return ctx.contentResolver.insert(asSync(CalendarContract.Calendars.CONTENT_URI), v)?.lastPathSegment?.toLongOrNull()
    }

    /** Перезаписать уроки в календаре (или удалить календарь, если опция выключена). */
    fun sync(ctx: Context) {
        val app = ctx.applicationContext
        AppScope.launch(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    if (!hasPermission(app)) return@withLock
                    val data = Repo.get(app)
                    if (!data.lockCalendar) { remove(app); return@withLock }
                    val calId = findCalendar(app) ?: createCalendar(app) ?: return@withLock
                    val ops = ArrayList<ContentProviderOperation>()
                    ops += ContentProviderOperation.newDelete(asSync(CalendarContract.Events.CONTENT_URI))
                        .withSelection("${CalendarContract.Events.CALENDAR_ID}=?", arrayOf(calId.toString())).build()
                    val zone = ZoneId.systemDefault()
                    val today = AppClock.today()
                    for (i in 0 until 14) {
                        val d = today.plusDays(i.toLong())
                        for (s in DayLogic.slotsFor(data, d)) {
                            val start = d.atStartOfDay(zone).plusMinutes(s.bell.start.toLong()).toInstant().toEpochMilli()
                            val end = d.atStartOfDay(zone).plusMinutes(s.bell.end.toLong()).toInstant().toEpochMilli()
                            val room = s.lesson.room.ifBlank { null }
                            val hw = s.homework?.takeIf { !it.done }?.summary()
                            val title = s.lesson.subject + (room?.let { " · $it" } ?: "")
                            ops += ContentProviderOperation.newInsert(asSync(CalendarContract.Events.CONTENT_URI))
                                .withValue(CalendarContract.Events.CALENDAR_ID, calId)
                                .withValue(CalendarContract.Events.TITLE, title)
                                .withValue(CalendarContract.Events.EVENT_LOCATION, room?.let { "каб. $it" } ?: "")
                                .withValue(CalendarContract.Events.DESCRIPTION, "${s.no} урок" + (hw?.let { "\nДЗ: $it" } ?: ""))
                                .withValue(CalendarContract.Events.DTSTART, start)
                                .withValue(CalendarContract.Events.DTEND, end)
                                .withValue(CalendarContract.Events.EVENT_TIMEZONE, zone.id)
                                .withValue(CalendarContract.Events.HAS_ALARM, 0)
                                .withValue(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
                                .build()
                        }
                    }
                    app.contentResolver.applyBatch(CalendarContract.AUTHORITY, ops)
                }.onFailure { BugReport.log(app, "Календарь уроков: не удалось обновить", it) }
            }
        }
    }

    private fun remove(ctx: Context) {
        val id = findCalendar(ctx) ?: return
        ctx.contentResolver.delete(
            asSync(CalendarContract.Calendars.CONTENT_URI),
            "${CalendarContract.Calendars._ID}=?", arrayOf(id.toString()),
        )
    }
}
