package com.dpsmpx.dptasker.platform

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import com.dpsmpx.dptasker.model.Task
import java.time.ZoneId
import java.time.ZoneOffset

data class PhoneCalendarInfo(val id: Long, val name: String, val account: String, val color: Int)

/** Что вышло с событием задачи в календаре. */
sealed interface CalendarWrite {
    data class Written(val eventId: Long) : CalendarWrite

    /** Событие удалили в календаре — флажок снимается, нового события нет. */
    data object Gone : CalendarWrite

    /** Нет разрешения, календаря или запись не удалась — попробовать позже. */
    data object Failed : CalendarWrite
}

/**
 * Свои задачи в календаре телефона (D-032; выбор автора — флажок у задачи). Задача
 * без времени — событие на весь день, со временем — полчаса со срока. Сделанная —
 * «✓» в названии. Событие помечено пакетом DP Tasker и строкой [MARKER] в описании:
 * так его узнаёт и этот телефон, и другой, куда событие пришло через облако
 * календаря, — и не считает ни исключением, ни ранним событием.
 */
object TaskCalendar {
    const val MARKER = "[DP Tasker]"
    private const val TIMED_MILLIS = 30 * 60_000L
    private const val DONE = "✓ "

    fun granted(context: Context): Boolean = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun isOwn(context: Context, packageName: String?, description: String?): Boolean =
        packageName == context.packageName || description?.trimEnd()?.endsWith(MARKER) == true

    /** Календари, в которые можно писать. */
    fun writable(context: Context): List<PhoneCalendarInfo> {
        if (!granted(context)) return emptyList()
        return runCatching {
            context.contentResolver.query(
                Calendars.CONTENT_URI,
                arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.CALENDAR_COLOR),
                "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE} = 1",
                null,
                "${Calendars.ACCOUNT_NAME}, ${Calendars.CALENDAR_DISPLAY_NAME}",
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(PhoneCalendarInfo(cursor.getLong(0), cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty(), cursor.getInt(3)))
                    }
                }
            }
        }.getOrNull().orEmpty()
    }

    /** Записать задачу [task] со сроком: новое событие или правка прежнего [Task.eventId]. */
    fun write(context: Context, calendarId: Long, task: Task, zone: ZoneId = ZoneId.systemDefault()): CalendarWrite {
        val date = task.date ?: return CalendarWrite.Failed
        if (!granted(context)) return CalendarWrite.Failed
        val values = ContentValues().apply {
            put(Events.TITLE, (if (task.done) DONE else "") + task.title)
            put(Events.DESCRIPTION, if (task.note.isBlank()) MARKER else task.note.trimEnd() + "\n\n" + MARKER)
            put(Events.CUSTOM_APP_PACKAGE, context.packageName)
            val time = task.time
            if (time == null) {
                // Событие на весь день — полночь UTC по правилам календаря Android.
                val start = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                put(Events.ALL_DAY, 1)
                put(Events.DTSTART, start)
                put(Events.DTEND, start + 86_400_000L)
                put(Events.EVENT_TIMEZONE, "UTC")
            } else {
                val start = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                put(Events.ALL_DAY, 0)
                put(Events.DTSTART, start)
                put(Events.DTEND, start + TIMED_MILLIS)
                put(Events.EVENT_TIMEZONE, zone.id)
            }
        }
        return try {
            val eventId = task.eventId
            if (eventId != null) {
                val rows = context.contentResolver.update(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), values, null, null)
                if (rows > 0) CalendarWrite.Written(eventId) else CalendarWrite.Gone
            } else {
                values.put(Events.CALENDAR_ID, calendarId)
                val uri = context.contentResolver.insert(Events.CONTENT_URI, values)
                uri?.let { CalendarWrite.Written(ContentUris.parseId(it)) } ?: CalendarWrite.Failed
            }
        } catch (e: SecurityException) {
            CalendarWrite.Failed
        } catch (e: IllegalArgumentException) {
            CalendarWrite.Failed
        }
    }

    fun delete(context: Context, eventId: Long) {
        if (!granted(context)) return
        try {
            context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null)
        } catch (e: SecurityException) {
            // Разрешение отняли — событие останется, его удалят в календаре.
        } catch (e: IllegalArgumentException) {
            // Календаря больше нет.
        }
    }
}
