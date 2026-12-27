package com.dpsmpx.dptasker.data

import android.content.Context
import android.os.UserManager
import com.dpsmpx.dptasker.model.GoalBackup
import com.dpsmpx.dptasker.model.GoalLinkBackup
import com.dpsmpx.dptasker.model.Snooze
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
import com.dpsmpx.dptasker.platform.ReminderMemory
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
    private val memory: ReminderMemory,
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

    /** Утренняя сводка: что на сегодня и что просрочено. */
    suspend fun showMorningDigest() = locked { showMorningDigestLocked() }

    /** После включения телефона: сводка, если в 8:00 он был выключен. */
    suspend fun catchUpMorningDigest() = locked {
        val now = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault())
        val hour = settings.state.value.digestHour
        if (hour > 0 && now.hour >= hour && memory.digestDay != now.toLocalDate().toEpochDay()) showMorningDigestLocked()
    }

    private suspend fun showMorningDigestLocked() {
        val today = LocalDate.now()
        memory.digestDay = today.toEpochDay()
        val open = dao.allTasks().map { it.toModel() }.filter { !it.done && !it.permanent }
        val overdue = open.filter { task -> task.date?.isBefore(today) == true }.sortedBy { it.date }
        val forToday = open.filter { it.date == today }
        notifier.morningDigest(forToday, overdue)
    }

    suspend fun scheduleMorningDigest() = locked { scheduleMorningDigestLocked() }

    private fun scheduleMorningDigestLocked() {
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(now()).atZone(zone)
        val hour = settings.state.value.digestHour
        if (hour == 0) {
            scheduler.cancelMorningDigest()
            return
        }
        var next = now.toLocalDate().atTime(hour, 0).atZone(zone)
        if (!next.isAfter(now)) next = next.plusDays(1)
        scheduler.setMorningDigest(next.toInstant().toEpochMilli())
    }

    suspend fun exportAll(): TaskBackup = locked {
        TaskBackup(
            tasks = dao.allTasks().map { it.toModel() },
            marks = dao.allMarks().map { it.toModel() },
            goals = goalDao.allGoals().map { GoalBackup(it.id, it.title, it.deadline, it.createdAt, it.target, it.progress) },
            goalLinks = goalDao.allLinks().map { GoalLinkBackup(it.taskId, it.goalId) },
            settings = settings.export(),
        )
    }

    /** Импорт дополняет: задача с тем же id заменяется, остальные не трогаются. Цели и связи — тоже. */
    suspend fun importAll(backup: TaskBackup) = locked {
        for (incoming in backup.tasks) {
            val phone = dao.task(incoming.id)?.toModel()
            memory.snooze(incoming.id, null)
            saveTaskLocked(incoming.copy(inCalendar = phone?.inCalendar ?: false, eventId = phone?.eventId, nudged = phone?.nudged))
        }
        for (mark in backup.marks) dao.upsertMark(mark.toEntity())
        if (backup.settings.isNotEmpty()) settings.restore(backup.settings)
        for (g in backup.goals) {
            goalDao.save(GoalEntity(g.id, g.title, g.deadline, g.createdAt, g.target, g.progress))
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
        val old = dao.task(task.id)?.toModel()
        if (old != null && (old.date != date || old.time != task.time || old.reminder != task.reminder)) memory.snooze(task.id, null)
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
    /** «Вернуть» после «Сделано»: снять отметку и восстановить прежний срок. */
    suspend fun undoDone(id: String, markId: String, day: Long?) = locked {
        dao.deleteMark(markId)
        val task = dao.task(id)?.toModel() ?: return@locked
        if (!task.permanent) saveTaskLocked(task.copy(done = false, doneAt = null, date = day?.let { LocalDate.ofEpochDay(it) }))
    }

    suspend fun completeTask(id: String): TaskMark? = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done } ?: return@locked null
        val now = now()
        // Каждое «сделано» — отметка (D-033): у постоянной — только она, задача остаётся.
        val mark = TaskMark(UUID.randomUUID().toString(), id, now)
        dao.upsertMark(mark.toEntity())
        val next = TaskRules.complete(task, LocalDate.now(), now)
        if (!task.permanent && !next.done && task.eventId != null) withCalendar(task.copy(done = true))
        memory.snooze(id, null)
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

    /** Пришло время напоминания: задача, если она ещё не сделана. */
    suspend fun onReminder(id: String): Task? = locked {
        if ((memory.planned(id) ?: 0L) <= now()) memory.forget(id)
        val task = dao.task(id)?.toModel()?.takeIf { !it.done }
        // Повторяющейся ставится следующий звонок, даже если эту не отметят.
        if (task != null && task.repeat != TaskRepeat.None) scheduleTaskReminder(task)
        task
    }

    /** «Через час»: звонок позже, срок задачи не меняется. */
    suspend fun snoozeHour(id: String) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done } ?: return@locked
        memory.snooze(id, Snooze.hour(Instant.ofEpochMilli(now())).toEpochMilli())
        scheduleTaskReminder(task)
    }

    /**
     * «Завтра»: звонок завтра в то же время. Разовая задача со сроком «сегодня» или
     * раньше переносится на завтра, как свайпом; расписание повторяющейся не меняется.
     */
    suspend fun snoozeTomorrow(id: String) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done } ?: return@locked
        val zone = ZoneId.systemDefault()
        val moment = Instant.ofEpochMilli(now())
        val today = moment.atZone(zone).toLocalDate()
        memory.snooze(id, Snooze.tomorrow(task.time, moment, zone).toEpochMilli())
        val date = task.date
        if (task.repeat == TaskRepeat.None && !task.permanent && date != null && date <= today) {
            saveTaskLocked(task.copy(date = today.plusDays(1)))
        } else {
            scheduleTaskReminder(task)
        }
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

    /** Удалить задачу с подзадачами, событиями и отметками; возвращает удалённую. */
    suspend fun deleteTask(id: String): Task? = locked {
        val task = dao.task(id)?.toModel() ?: return@locked null
        val all = dao.allTasks().map { it.toModel() }
        for (child in TaskTree.descendants(all, id)) removeTaskLocked(child)
        removeTaskLocked(id)
        task.copy(eventId = null)
    }

    /** Удаляет задачу с подзадачами и возвращает действие, которое всё вернёт. */
    suspend fun deleteTaskUndoable(id: String): (suspend () -> Unit)? = locked {
        val all = dao.allTasks().map { it.toModel() }
        val ids = TaskTree.descendants(all, id).toSet() + id
        val tasks = all.filter { it.id in ids }
        if (tasks.isEmpty()) return@locked null
        val marks = dao.allMarks().filter { it.taskId in ids }
        val links = goalDao.allLinks().filter { it.taskId in ids }
        for (one in ids) removeTaskLocked(one)
        val restore: suspend () -> Unit = {
            locked {
                tasks.forEach { saveTaskLocked(it.copy(eventId = null)) }
                marks.forEach { dao.upsertMark(it) }
                links.forEach { goalDao.link(it) }
            }
        }
        restore
    }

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
        goalDao.unlink(id)
        memory.forget(id)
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
        val at = Snooze.next(task, memory.snoozed(task.id), ZoneId.systemDefault(), Instant.ofEpochMilli(now()))?.toEpochMilli()
        if (at != null) scheduler.setTaskReminder(task.id, at) else scheduler.cancelTaskReminder(task.id)
        memory.plan(task.id, at)
    }

    /** Напоминания всех задач, пропущенные и события, которые не записались раньше. */
    private suspend fun rescheduleTasksLocked() {
        for (task in dao.allTasks().map { it.toModel() }) {
            // Время прошло, а звонка не было (телефон был выключен) — напомнить сейчас.
            val planned = memory.planned(task.id)
            if (planned != null && planned <= now() && !task.done) notifier.taskReminder(task)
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
