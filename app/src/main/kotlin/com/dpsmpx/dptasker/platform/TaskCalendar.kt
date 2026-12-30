package com.dpsmpx.dptasker.platform

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import com.dpsmpx.dptasker.model.Window
import com.dpsmpx.dptasker.TaskerApp
import java.time.Instant
import java.time.LocalDate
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

    /** One explicit request. Only the time range is kept, never titles or descriptions. */
    fun busyOn(context: Context, date: LocalDate, own: Set<Long>, untilMinute: Int): List<Window> {
        val today = busyDay(context, date, own)
        if (untilMinute <= 1440) return today
        val morning = busyDay(context, date.plusDays(1), own)
            .filter { it.start < untilMinute - 1440 }
            .map { Window(it.start + 1440, it.end + 1440) }
        return today + morning
    }

    private fun busyDay(context: Context, date: LocalDate, own: Set<Long>): List<Window> {
        check(context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED)
        val zone = ZoneId.systemDefault()
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uri, from)
        ContentUris.appendId(uri, until)
        val fields = arrayOf(Instances.BEGIN, Instances.END, Instances.EVENT_ID, Instances.ALL_DAY,
            Instances.AVAILABILITY, Instances.STATUS, Instances.VISIBLE, Instances.SELF_ATTENDEE_STATUS)
        val result = mutableListOf<Window>()
        fun minute(at: Long): Int = Instant.ofEpochMilli(at).atZone(zone).toLocalTime().toSecondOfDay() / 60
        checkNotNull(context.contentResolver.query(uri.build(), fields, null, null, null)).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getLong(2) in own || cursor.getInt(3) != 0 ||
                    cursor.getInt(4) == Events.AVAILABILITY_FREE || cursor.getInt(5) == Events.STATUS_CANCELED ||
                    cursor.getInt(6) == 0 || cursor.getInt(7) == android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                ) continue
                val start = cursor.getLong(0).coerceAtLeast(from)
                val end = cursor.getLong(1).coerceAtMost(until)
                if (start >= end) continue
                val a = minute(start)
                val b = if (end == until) 1440 else minute(end - 1) + 1
                if (a < b) result.add(Window(a,b))
            }
        }
        return result.distinct().sortedBy { it.start }
    }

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
        val sendNotes = TaskerApp.graph(context).settings.state.value.calendarNotes
        val values = ContentValues().apply {
            put(Events.TITLE, (if (task.done) DONE else "") + task.title)
            put(Events.DESCRIPTION, if (!sendNotes || task.note.isBlank()) MARKER else task.note.trimEnd() + "\n\n" + MARKER)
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
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
                // The selected calendar can change after an import or a permission dialog.
                // Never send a new title or note to a previously selected account.
                if (ownCalendar(context, eventId) != calendarId) return CalendarWrite.Gone
                val rows = context.contentResolver.update(uri, values, null, null)
                if (rows > 0) CalendarWrite.Written(eventId) else CalendarWrite.Gone
            } else {
                values.put(Events.CALENDAR_ID, calendarId)
                val uri = context.contentResolver.insert(Events.CONTENT_URI, values)
                uri?.let { CalendarWrite.Written(ContentUris.parseId(it)) } ?: CalendarWrite.Failed
            }
        } catch (_: RuntimeException) {
            CalendarWrite.Failed
        }
    }

    /** A null cursor means provider failure. A missing row means that the event is gone. */
    private fun ownCalendar(context: Context, eventId: Long): Long? =
        checkNotNull(context.contentResolver.query(
            ContentUris.withAppendedId(Events.CONTENT_URI, eventId),
            arrayOf(Events.CUSTOM_APP_PACKAGE, Events.DESCRIPTION, Events.DELETED, Events.CALENDAR_ID),
            null, null, null,
        )).use { cursor ->
            if (cursor.moveToFirst() && cursor.getInt(2) == 0 &&
                cursor.getString(0) == context.packageName &&
                cursor.getString(1)?.trimEnd()?.endsWith(MARKER) == true
            ) cursor.getLong(3) else null
        }

    /** Recreate an event on undo only if its deletion actually succeeded. */
    fun delete(context: Context, eventId: Long): Boolean {
        if (!granted(context)) return false
        return try {
            ownCalendar(context, eventId) != null &&
                context.contentResolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null) > 0
        } catch (_: RuntimeException) {
            false
        }
    }
}
