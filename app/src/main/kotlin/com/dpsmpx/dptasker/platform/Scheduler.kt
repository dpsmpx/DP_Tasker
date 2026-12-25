package com.dpsmpx.dptasker.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** Напоминания задач: точные — к сроку, тихие — «примерно тогда». */
class Scheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    /** Напоминание своей задачи (D-032) в [at]. Точное: «за 5 минут» — значит за 5. */
    fun setTaskReminder(taskId: String, at: Long) = setExact(at, taskIntent(taskId))

    fun cancelTaskReminder(taskId: String) = alarmManager.cancel(taskIntent(taskId))

    private fun taskIntent(taskId: String): PendingIntent = broadcast(
        Intent(context, TaskReceiver::class.java)
            .setAction(TaskReceiver.ACTION_REMINDER)
            .setData("dptasker://task/$taskId".toUri())
            .putExtra(TaskReceiver.EXTRA_ID, taskId),
    )

    /** Тихое напоминание постоянной задачи (D-033): не точное — пара минут ничего не меняет. */
    fun setTaskNudge(taskId: String, at: Long) =
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, nudgeIntent(taskId))

    fun cancelTaskNudge(taskId: String) = alarmManager.cancel(nudgeIntent(taskId))

    private fun nudgeIntent(taskId: String): PendingIntent = broadcast(
        Intent(context, TaskReceiver::class.java)
            .setAction(TaskReceiver.ACTION_NUDGE)
            .setData("dptasker://task-nudge/$taskId".toUri())
            .putExtra(TaskReceiver.EXTRA_ID, taskId),
    )

    /** Утренняя сводка: сегодня + просроченное. Ставится на ближайшие 8:00. */
    fun setMorningDigest(at: Long) = setExact(at, morningIntent())

    fun cancelMorningDigest() = alarmManager.cancel(morningIntent())

    private fun morningIntent(): PendingIntent = broadcast(
        Intent(context, TaskReceiver::class.java)
            .setAction(TaskReceiver.ACTION_MORNING)
            .setData("dptasker://morning".toUri()),
    )

    private fun setExact(at: Long, operation: PendingIntent) {
        if (canScheduleExact()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        }
    }

    private fun broadcast(intent: Intent): PendingIntent =
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Точные будильники разрешены. С USE_EXACT_ALARM — всегда; на Android 12–12L решает человек. */
    fun canScheduleExact(): Boolean = alarmManager.canScheduleExactAlarms()
}
