package com.dpsmpx.dptasker.data

import android.content.Context
import android.os.UserManager
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskBackup
import com.dpsmpx.dptasker.model.TaskHistory
import com.dpsmpx.dptasker.model.TaskMark
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.model.TaskRules
import com.dpsmpx.dptasker.model.TaskStats
import com.dpsmpx.dptasker.model.TaskTree
import com.dpsmpx.dptasker.platform.CalendarWrite
import com.dpsmpx.dptasker.platform.Notifier
import com.dpsmpx.dptasker.platform.Scheduler
import com.dpsmpx.dptasker.platform.Settings
import com.dpsmpx.dptasker.platform.TaskCalendar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Единственная точка изменения задач: база, напоминания и календарь меняются вместе. */
class TaskRepository(
    private val context: Context,
    db: TaskDatabase,
    private val scheduler: Scheduler,
    private val notifier: Notifier,
    private val settings: Settings,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.dao()
    private val mutex = Mutex()

    val tasks: Flow<List<Task>> = dao.tasks().map { list -> list.map { it.toModel() } }
    val marks: Flow<List<TaskMark>> = dao.marks().map { list -> list.map { it.toModel() } }

    private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock { block() }

    /** После перезагрузки, смены времени и при запуске: напоминания ставятся заново. */
    suspend fun rescheduleAll() = locked { rescheduleTasksLocked() }

    suspend fun exportAll(): TaskBackup = locked {
        TaskBackup(dao.allTasks().map { it.toModel() }, dao.allMarks().map { it.toModel() })
    }

    /** Импорт дополняет: задача с тем же id заменяется, остальные не трогаются. */
    suspend fun importAll(backup: TaskBackup) = locked {
        for (incoming in backup.tasks) {
            val phone = dao.task(incoming.id)?.toModel()
            saveTaskLocked(incoming.copy(inCalendar = phone?.inCalendar ?: false, eventId = phone?.eventId, nudged = phone?.nudged))
        }
        for (mark in backup.marks) dao.upsertMark(mark.toEntity())
        rescheduleTasksLocked()
    }

    suspend fun task(id: String): Task? = locked { dao.task(id)?.toModel() }

    suspend fun currentTasks(): List<Task> = locked { dao.allTasks().map { it.toModel() } }

    /**
     * Сохранить задачу из редактора: название без пробелов по краям, повтор месяца и
     * года — от числа срока, без срока — без времени и повтора. Потом — напоминание и
     * событие календаря по флажку.
     */
    suspend fun saveTask(task: Task) = locked {
        val date = task.date
        saveTaskLocked(
            task.copy(
                title = task.title.trim().take(Task.MAX_TITLE),
                note = task.note.trimEnd().take(Task.MAX_NOTE),
                time = if (date == null) null else task.time,
                repeat = if (date == null) TaskRepeat.None else TaskRepeat.of(task.repeat, date),
                createdAt = task.createdAt.takeIf { it > 0 } ?: now(),
            ),
        )
    }

    /** «Сделано» (D-032): повторяющаяся — на следующий срок, прежнее событие календаря — с «✓». */
    suspend fun completeTask(id: String): TaskMark? = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done } ?: return@locked null
        val now = now()
        // Каждое «сделано» — отметка (D-033): у постоянной — только она, задача остаётся.
        val mark = TaskMark(UUID.randomUUID().toString(), id, now)
        dao.upsertMark(mark.toEntity())
        val next = TaskRules.complete(task, LocalDate.now(), now)
        if (!task.permanent && !next.done && task.eventId != null) withCalendar(task.copy(done = true))
        saveTaskLocked(next)
        notifier.cancelTaskReminder(id)
        mark
    }

    /** Отметка задним числом (D-033): «забыл отметить вовремя». */
    suspend fun addMark(taskId: String, at: Long) = locked {
        val task = dao.task(taskId)?.toModel() ?: return@locked
        dao.upsertMark(TaskMark(UUID.randomUUID().toString(), taskId, at).toEntity())
        scheduleNudge(task)
    }

    /** Удалить ошибочную отметку; у обычной задачи «сделано» это не отменяет. */
    suspend fun deleteMark(id: String) = locked {
        val mark = dao.mark(id) ?: return@locked
        dao.deleteMark(id)
        dao.task(mark.taskId)?.toModel()?.let { scheduleNudge(it) }
    }

    /**
     * Пришло время тихого напоминания (D-033): задача и её история, если оно ещё
     * нужно. Напоминание помечается — для этой отметки второго не будет.
     */
    suspend fun onTaskNudge(id: String): Pair<Task, TaskStats>? = locked {
        val task = dao.task(id)?.toModel() ?: return@locked null
        val marks = dao.marksOf(id).map { it.at }
        val at = TaskHistory.nudgeAt(task, marks, Instant.ofEpochMilli(now()), ZoneId.systemDefault()) ?: return@locked null
        // Поставлено раньше срока (сдвинули часы) — подождать.
        if (at.toEpochMilli() > now() + NUDGE_SLACK_MILLIS) {
            scheduler.setTaskNudge(id, at.toEpochMilli())
            return@locked null
        }
        dao.upsertTask(task.copy(nudged = TaskHistory.base(task, marks)).toEntity())
        task to TaskHistory.stats(marks)
    }

    /** Вернуть сделанную задачу в работу. */
    suspend fun reopenTask(id: String) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { it.done } ?: return@locked
        // Снятое «сделано» не должно оставаться в статистике.
        dao.marksOf(id).filter { it.at == task.doneAt }.forEach { dao.deleteMark(it.id) }
        saveTaskLocked(task.copy(done = false, doneAt = null))
    }

    /** Удалить задачу с подзадачами, событиями и отметками; возвращает удалённую. */
    suspend fun deleteTask(id: String): Task? = locked {
        val task = dao.task(id)?.toModel() ?: return@locked null
        val all = dao.allTasks().map { it.toModel() }
        for (child in TaskTree.descendants(all, id)) removeTaskLocked(child)
        removeTaskLocked(id)
        task.copy(eventId = null)
    }

    private suspend fun saveTaskLocked(task: Task) {
        val stored = withCalendar(task)
        dao.upsertTask(stored.toEntity())
        scheduleTaskReminder(stored)
        scheduleNudge(stored)
    }

    private suspend fun removeTaskLocked(id: String) {
        dao.task(id)?.eventId?.let { TaskCalendar.delete(context, it) }
        dao.deleteTask(id)
        dao.deleteMarksOf(id)
        scheduler.cancelTaskReminder(id)
        scheduler.cancelTaskNudge(id)
        notifier.cancelTaskReminder(id)
    }

    /** Тихое напоминание постоянной задачи (D-033) — по её отметкам. */
    private suspend fun scheduleNudge(task: Task) {
        val at = TaskHistory.nudgeAt(task, dao.marksOf(task.id).map { it.at }, Instant.ofEpochMilli(now()), ZoneId.systemDefault())
        if (at != null) scheduler.setTaskNudge(task.id, at.toEpochMilli()) else scheduler.cancelTaskNudge(task.id)
    }

    /**
     * Событие календаря по флажку «В календарь» (D-032, п. 6): записать, поправить или
     * удалить. Событие удалили в календаре — флажок снимается. Не вышло (нет разрешения,
     * календарь не выбран, телефон ещё не разблокирован) — попробует [rescheduleAll].
     */
    private fun withCalendar(task: Task): Task {
        val eventId = task.eventId
        if (!task.inCalendar || task.date == null) {
            if (eventId != null) TaskCalendar.delete(context, eventId)
            return task.copy(eventId = null)
        }
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked == false) return task
        val calendarId = settings.taskCalendar ?: return task
        return when (val write = TaskCalendar.write(context, calendarId, task)) {
            is CalendarWrite.Written -> task.copy(eventId = write.eventId)
            CalendarWrite.Gone -> task.copy(inCalendar = false, eventId = null)
            CalendarWrite.Failed -> task
        }
    }

    private fun scheduleTaskReminder(task: Task) {
        val at = TaskRules.reminderAt(task, ZoneId.systemDefault(), Instant.ofEpochMilli(now()))
        if (at != null) scheduler.setTaskReminder(task.id, at.toEpochMilli()) else scheduler.cancelTaskReminder(task.id)
    }

    /** Напоминания всех задач и события, которые не записались раньше. */
    private suspend fun rescheduleTasksLocked() {
        for (task in dao.allTasks().map { it.toModel() }) {
            scheduleTaskReminder(task)
            scheduleNudge(task)
            if (task.inCalendar && task.eventId == null && task.date != null) {
                val fixed = withCalendar(task)
                if (fixed != task) dao.upsertTask(fixed.toEntity())
            }
        }
    }

    private companion object {
        const val NUDGE_SLACK_MILLIS = 60_000L
    }
}
