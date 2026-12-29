package com.dpsmpx.dptasker.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.core.net.toUri
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.MainActivity
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskStats
import com.dpsmpx.dptasker.ui.elapsedText

class Notifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_TASK_REMINDERS, text(R.string.channel_task_reminders), NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_TASK_NUDGES, text(R.string.channel_task_nudges), NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_MORNING, text(R.string.channel_morning), NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun lockedReminder() = show(
        ID_TASK,
        privateContent(CHANNEL_TASK_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DP Tasker")
            .setContentText("Напоминание о задаче. Разблокируйте устройство для просмотра.")
            .setOnlyAlertOnce(true)
            .build(),
        tag = "locked",
    )

    fun clearLockedReminder() = manager.cancel("locked", ID_TASK)

    private fun privateContent(channel: String): Notification.Builder {
        val public = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("DP Tasker")
            .setContentText("Откройте приложение, чтобы посмотреть задачи")
            .setContentIntent(openApp())
            .build()
        return Notification.Builder(context, channel)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
    }

    /** Утром: сколько на сегодня и сколько просрочено, список коротких названий. */
    fun morningDigest(today: List<Task>, overdue: List<Task>) {
        val lines = buildList {
            if (overdue.isNotEmpty()) add(context.getString(R.string.morning_overdue, overdue.size) + ": " + overdue.take(5).joinToString { it.title })
            if (today.isNotEmpty()) add(context.getString(R.string.morning_today, today.size) + ": " + today.take(5).joinToString { it.title })
        }
        if (lines.isEmpty()) return
        show(
            ID_MORNING,
            privateContent(CHANNEL_MORNING)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(text(R.string.morning_title))
                .setContentText(lines.first())
                .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build(),
            tag = "morning",
        )
    }

    /** Напоминание своей задачи: название, срок, «Сделано», «Через час», «Завтра». */
    fun taskReminder(task: Task) {
        val due = listOfNotNull(
            task.date?.let { TimeText.date(context, it) },
            task.time?.let { TimeText.time(context, it.hour, it.minute) },
        ).joinToString(", ")
        val note = if (TaskerApp.graph(context).settings.state.value.notificationNotes)
            task.note.lineSequence().firstOrNull().orEmpty() else ""
        show(
            ID_TASK,
            privateContent(CHANNEL_TASK_REMINDERS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(task.title)
                .setContentText(listOf(due, note).filter { it.isNotBlank() }.joinToString(" · "))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(openApp())
                .addAction(action(text(R.string.tasks_done), broadcast(TaskReceiver.ACTION_DONE, task)))
                .addAction(action(text(R.string.notif_snooze_hour), broadcast(TaskReceiver.ACTION_SNOOZE_HOUR, task)))
                .addAction(action(text(R.string.notif_snooze_tomorrow), broadcast(TaskReceiver.ACTION_SNOOZE_TOMORROW, task)))
                .setAutoCancel(true)
                .build(),
            tag = "task:${task.id}",
        )
    }

    fun cancelTaskReminder(taskId: String) = manager.cancel("task:$taskId", ID_TASK)

    /** Тихое напоминание постоянной задачи: «прошло 5 д 3 ч · обычно раз в 3 д», «Сделано». */
    fun taskNudge(task: Task, stats: TaskStats) {
        val last = stats.last
        val text = listOfNotNull(
            if (last == null) text(R.string.tasks_never_done) else context.getString(R.string.tasks_ago, elapsedText(context, System.currentTimeMillis() - last)),
            stats.average?.let { context.getString(R.string.tasks_usually, elapsedText(context, it)) },
        ).joinToString(" · ")
        show(
            ID_TASK,
            privateContent(CHANNEL_TASK_NUDGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(task.title)
                .setContentText(text)
                .setContentIntent(openApp())
                .addAction(action(text(R.string.tasks_done), broadcast(TaskReceiver.ACTION_DONE, task)))
                .setAutoCancel(true)
                .build(),
            tag = "task:${task.id}",
        )
    }

    /** Случайное касание «○» в виджете: минуту можно вернуть. */
    fun doneWithUndo(task: Task, markId: String) {
        val intent = Intent(context, TaskReceiver::class.java).setAction(TaskReceiver.ACTION_UNDO).setData("dptasker://undo/$markId".toUri())
            .putExtra(TaskReceiver.EXTRA_ID, task.id).putExtra(TaskReceiver.EXTRA_MARK, markId)
        task.date?.let { intent.putExtra(TaskReceiver.EXTRA_DAY, it.toEpochDay()) }
        task.eventId?.let { intent.putExtra(TaskReceiver.EXTRA_EVENT, it) }
        val undo = PendingIntent.getBroadcast(context, markId.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = privateContent(CHANNEL_TASK_NUDGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Сделано: ${task.title}")
            .setTimeoutAfter(60_000)
            .setAutoCancel(true)
            .addAction(action("Вернуть", undo))
            .build()
        show(ID_TASK, notification, tag = "task:${task.id}")
    }

    fun testReminder() {
        val notification = privateContent(CHANNEL_TASK_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Напоминания работают")
            .setAutoCancel(true)
            .build()
        show(ID_TASK, notification, tag = "test")
    }

    private fun show(id: Int, notification: Notification, tag: String) {
        if (manager.areNotificationsEnabled()) manager.notify(tag, id, notification)
    }

    private fun text(id: Int): String = context.getString(id)

    private fun action(title: String, intent: PendingIntent): Notification.Action =
        Notification.Action.Builder(null as Icon?, title, intent).build()

    private fun broadcast(action: String, task: Task): PendingIntent {
        // Unique identity avoids replacing old extras via FLAG_UPDATE_CURRENT.
        val token = java.util.UUID.randomUUID().toString()
        val intent = Intent(context, TaskReceiver::class.java)
            .setAction(action)
            .setData("dptasker://action/$token".toUri())
            .forTask(task)
        if (action == TaskReceiver.ACTION_DONE) intent.putExtra(TaskReceiver.EXTRA_COMPLETION, token)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private companion object {
        const val ID_TASK = 9
        const val ID_MORNING = 10
        const val CHANNEL_TASK_REMINDERS = "task-reminders"
        const val CHANNEL_TASK_NUDGES = "task-nudges"
        const val CHANNEL_MORNING = "morning-digest"
    }
}
