package com.dpsmpx.dptasker.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Task
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Reject commands rendered for an older occurrence, including after an undo. */
internal fun Intent.forTask(task: Task): Intent =
    putExtra(TaskReceiver.EXTRA_ID, task.id)
        .putExtra(TaskReceiver.EXTRA_REVISION, task.revision)
        .putExtra(TaskReceiver.EXTRA_DAY, task.date?.toEpochDay() ?: Long.MIN_VALUE)

private fun Intent.matchesTask(task: Task) =
    getStringExtra(TaskReceiver.EXTRA_REVISION) == task.revision &&
        getLongExtra(TaskReceiver.EXTRA_DAY, Long.MAX_VALUE) == (task.date?.toEpochDay() ?: Long.MIN_VALUE)

/** Напоминание, тихое напоминание и кнопка «Сделано» из уведомления. */
class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
            if (intent.action == ACTION_REMINDER) Notifier(context).lockedReminder()
            return
        }
        val graph = TaskerApp.graph(context)
        val result = goAsync()
        TaskerApp.scope.launch {
            try {
                when (intent.action) {
                    ACTION_MORNING -> {
                        graph.repository.showMorningDigest()
                        graph.repository.scheduleMorningDigest()
                        graph.autoBackup.run()
                    }
                    else -> {
                        val id = intent.getStringExtra(EXTRA_ID) ?: return@launch
                        when (intent.action) {
                            ACTION_REMINDER -> graph.repository.onReminder(id)?.let { graph.notifier.taskReminder(it) }
                            ACTION_NUDGE -> graph.repository.onTaskNudge(id)?.let { (task, stats) -> graph.notifier.taskNudge(task, stats) }
                            ACTION_DONE, ACTION_SNOOZE_HOUR, ACTION_SNOOZE_TOMORROW -> {
                                val before = graph.repository.task(id)
                                if (before != null && intent.matchesTask(before)) {
                                    when (intent.action) {
                                        ACTION_DONE -> {
                                            val token = intent.getStringExtra(EXTRA_COMPLETION) ?: return@launch
                                            val mark = graph.repository.completeTask(id, delivery = token, expected = before)
                                            if (mark != null) graph.notifier.doneWithUndo(before, mark.id)
                                        }
                                        ACTION_SNOOZE_HOUR -> graph.repository.snoozeHour(id, before)
                                        ACTION_SNOOZE_TOMORROW -> graph.repository.snoozeTomorrow(id, before)
                                    }
                                }
                            }
                            ACTION_TEST -> graph.notifier.testReminder()
                            ACTION_UNDO -> {
                                val mark = intent.getStringExtra(EXTRA_MARK)
                                if (mark != null) {
                                    val day = if (intent.hasExtra(EXTRA_DAY)) intent.getLongExtra(EXTRA_DAY, 0L) else null
                                    val prior = if (intent.hasExtra(EXTRA_EVENT)) intent.getLongExtra(EXTRA_EVENT, 0L) else null
                                    graph.repository.undoDone(id, mark, day, prior)
                                }
                            }
                        }
                    }
                }
                TaskWidget.update(context, graph.repository.widgetAgenda.first())
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val ACTION_REMINDER = "com.dpsmpx.dptasker.REMINDER"
        const val ACTION_NUDGE = "com.dpsmpx.dptasker.NUDGE"
        const val ACTION_DONE = "com.dpsmpx.dptasker.DONE"
        const val ACTION_SNOOZE_HOUR = "com.dpsmpx.dptasker.SNOOZE_HOUR"
        const val ACTION_SNOOZE_TOMORROW = "com.dpsmpx.dptasker.SNOOZE_TOMORROW"
        const val ACTION_MORNING = "com.dpsmpx.dptasker.MORNING"
        const val EXTRA_ID = "id"
        const val EXTRA_REVISION = "revision"
        const val EXTRA_EVENT = "prior_event"
        const val ACTION_UNDO = "com.dpsmpx.dptasker.UNDO"
        const val EXTRA_COMPLETION = "completion"
        const val EXTRA_MARK = "mark"
        const val ACTION_TEST = "com.dpsmpx.dptasker.TEST"
        const val EXTRA_DAY = "day"
    }
}

/** После перезагрузки, смены времени и обновления приложения будильники ставятся заново. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        TaskerApp.scope.launch {
            try {
                if (!context.getSystemService(android.os.UserManager::class.java).isUserUnlocked) {
                    ReminderMemory(context).scheduleLocked(Scheduler(context), Notifier(context))
                    return@launch
                }
                val repository = TaskerApp.graph(context).repository
                repository.rescheduleAll()
                if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                    repository.catchUpMorningDigest()
                }
            } finally {
                result.finish()
            }
        }
    }
}
