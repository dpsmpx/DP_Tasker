package com.dpsmpx.dptasker.platform

import android.content.Context

/**
 * Что стоит у будильника: назначенные и отложенные напоминания и день последней
 * сводки. Будильники пропадают при выключении телефона — по этим записям видно,
 * что не прозвонило. Своё у телефона, в экспорт не входит.
 */
class ReminderMemory(context: Context) {
    private val store = context.createDeviceProtectedStorageContext().getSharedPreferences("reminders", Context.MODE_PRIVATE)

    /** Direct Boot uses only opaque task IDs and scheduled timestamps. */
    fun scheduleLocked(scheduler: Scheduler, notifier: Notifier) {
        val now = System.currentTimeMillis()
        var missed = false
        store.all.forEach { (key, value) ->
            if (key.startsWith("at:") && value is Long) {
                if (value <= now) missed = true
                else scheduler.setTaskReminder(key.removePrefix("at:"), value)
            }
        }
        if (missed) notifier.lockedReminder()
    }

    fun planned(id: String): Long? = read("at:$id")

    fun plan(id: String, at: Long?) = write("at:$id", at)

    fun snoozed(id: String): Long? = read("snooze:$id")

    fun snooze(id: String, at: Long?) = write("snooze:$id", at)

    fun forget(id: String) {
        plan(id, null)
        snooze(id, null)
    }

    /** День (epochDay), за который сводка уже была. */
    var digestDay: Long
        get() = store.getLong("digestDay", 0L)
        set(value) = write("digestDay", value)

    private fun read(key: String): Long? = if (store.contains(key)) store.getLong(key, 0L) else null

    private fun write(key: String, value: Long?) {
        val edit = store.edit()
        if (value == null) edit.remove(key) else edit.putLong(key, value)
        edit.apply()
    }
}
