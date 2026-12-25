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
    private val goalDao = db.goals()
    private val mutex = Mutex()

    val tasks: Flow<List<Task>> = dao.tasks().map { list -> list.map { it.toModel() } }
    val marks: Flow<List<TaskMark>> = dao.marks().map { list -> list.map { it.toModel() } }

    private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock { block() }

    /** После перезагрузки, смены времени и при запуске: напоминания ставятся заново. */
    suspend fun rescheduleAll() = locked {
        rescheduleTasksLocked()
        scheduleMorningDigestLocked()
    }

    /** Утренняя сводка: что на сегодня и что просрочено (если телефон был выключен в момент напоминания). */
    suspend fun showMorningDigest() = locked {
        val today = LocalDate.now()
        val open = dao.allTasks().map { it.toModel() }.filter { !it.done && !it.permanent }
        val overdue = open.filter { it.date != null && it.date!!.isBefore(today) }
        val forToday = open.filter { it.date == today }
        if (overdue.isNotEmpty() || forToday.isNotEmpty()) {
            notifier.morningDigest(forToday, overdue)
        }
    }

    suspend fun scheduleMorningDigest() = locked { scheduleMorningDigestLocked() }

    private fun scheduleMorningDigestLocked() {
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(now()).atZone(zone)
        var next = now.toLocalDate().atTime(8, 0).atZone(zone)
        if (!next.isAfter(now)) next = next.plusDays(1)
        scheduler.setMorningDigest(next.toInstant().toEpochMilli())
    }

    suspend fun exportAll(): TaskBackup = locked {
        TaskBackup(
            tasks = dao.allTasks().map { it.toModel() },
            marks = dao.allMarks().map { it.toModel() },
            goals = goalDao.allGoals().map { com.dpsmpx.dptasker.model.GoalBackup(it.id, it.title, it.deadline, it.createdAt) },
            goalLinks = goalDao.allLinks().map { com.dpsmpx.dptasker.model.GoalLinkBackup(it.taskId, it.goalId) },
        )
    }

    /** Импорт дополняет: задача с тем же id заменяется, остальные не трогаются. Цели и связи — тоже. */
    suspend fun importAll(backup: TaskBackup) = locked {
        for (incoming in backup.tasks) {
            val phone = dao.task(incoming.id)?.toModel()
            saveTaskLocked(incoming.copy(inCalendar = phone?.inCalendar ?: false, eventId = phone?.eventId, nudged = phone?.nudged))
        }
        for (mark in backup.marks) dao.upsertMark(mark.toEntity())
        for (g in backup.goals) {
            goalDao.save(GoalEntity(g.id, g.title, g.deadline, g.createdAt))
        }
        for (l in backup.goalLinks) {
            goalDao.link(GoalLinkEntity(l.taskId, l.goalId))
        }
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

    /** Вернуть сделанную задачу в работу. */
    suspend fun reopenTask(id: String) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { it.done } ?: return@locked
        // Снятое «сделано» не должно оставаться в статистике.
        dao.marksOf(id).filter { it.at == task.doneAt }.forEach { dao.deleteMark(it.id) }
        saveTaskLocked(task.copy(done = false, doneAt = null))
    }

    /**
     * Отложить напоминание: «через час» или «на завтра» (в то же время или 9:00).
     * Меняет срок задачи и переставляет будильник.
     */
    suspend fun snoozeTask(id: String, hours: Int = 0, tomorrow: Boolean = false) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done } ?: return@locked
        val zone = ZoneId.systemDefault()
        val nowInstant = Instant.ofEpochMilli(now())
        val nowLocal = nowInstant.atZone(zone)
        val next = when {
            tomorrow -> {
                val day = nowLocal.toLocalDate().plusDays(1)
                val t = task.time ?: java.time.LocalTime.of(9, 0)
                task.copy(date = day, time = t, reminder = 0)
            }
            hours > 0 -> {
                val at = nowLocal.plusHours(hours.toLong())
                task.copy(date = at.toLocalDate(), time = at.toLocalTime().withSecond(0).withNano(0), reminder = 0)
            }
            else -> return@locked
        }
        saveTaskLocked(next)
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
        val stats = TaskHistory.stats(marks)
        val last = marks.maxOrNull()
        if (last != null && task.nudged == last) return@locked null
        if (last != null) {
            dao.upsertTask(task.copy(nudged = last).toEntity())
        }
        task to stats
    }

    suspend fun deleteTask(id: String) = locked { removeTaskLocked(id) }

    private suspend fun saveTaskLocked(task: Task) {
        val fixed = withCalendar(task)
        dao.upsertTask(fixed.toEntity())
        scheduleTaskReminder(fixed)
        scheduleNudge(fixed)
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
