package com.dpsmpx.dptasker.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dpsmpx.dptasker.TaskerApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Напоминание, тихое напоминание и кнопка «Сделано» из уведомления. */
class TaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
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
                            ACTION_DONE -> {
                                graph.repository.completeTask(id)
                                graph.notifier.cancelTaskReminder(id)
                            }
                            ACTION_SNOOZE_HOUR -> {
                                graph.repository.snoozeHour(id)
                                graph.notifier.cancelTaskReminder(id)
                            }
                            ACTION_SNOOZE_TOMORROW -> {
                                graph.repository.snoozeTomorrow(id)
                                graph.notifier.cancelTaskReminder(id)
                            }
                        }
                    }
                }
                TaskWidget.update(context, graph.repository.tasks.first())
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
    }
}

/** После перезагрузки, смены времени и обновления приложения будильники ставятся заново. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        TaskerApp.scope.launch {
            try {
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
