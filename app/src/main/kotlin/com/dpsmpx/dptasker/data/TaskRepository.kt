package com.dpsmpx.dptasker.data

import android.content.Context
import androidx.room.withTransaction
import com.dpsmpx.dptasker.model.*
import android.os.SystemClock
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
import com.dpsmpx.dptasker.platform.validDigestHour
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Единственная точка изменения задач: база, напоминания и календарь меняются вместе. */
class TaskRepository(
    private val context: Context,
    private val db: TaskDatabase,
    private val scheduler: Scheduler,
    private val notifier: Notifier,
    private val settings: Settings,
    private val memory: ReminderMemory,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.dao()
    private val goalDao = db.goals()
    private val mutex = Mutex()

    val allTasks = dao.tasks().map { list -> list.map { it.toModel() } }
    val tasks = allTasks.map { list -> list.filterNot { it.archived } }
    val timer = dao.timer()
    fun plannedDays(from: LocalDate, to: LocalDate): Flow<Set<LocalDate>> =
        dao.plannedDays(from.toEpochDay(), to.toEpochDay())
            .distinctUntilChanged()
            .map { days -> days.mapTo(linkedSetOf(), LocalDate::ofEpochDay) }
            .flowOn(Dispatchers.Default)

    private fun List<SavedDay>.window(day: Long): PlanWindow {
        fun on(key: Long) = firstOrNull { it.day == key }?.schedule()
        return PlanWindow(on(day - 1), on(day), on(day + 1))
    }

    fun plansAround(date: LocalDate): Flow<PlanWindow> {
        val day = date.toEpochDay()
        return dao.observePlans(day - 1, day + 1)
            .distinctUntilChanged()
            .map { it.window(day) }
            .flowOn(Dispatchers.Default)
    }

    suspend fun planWindow(date: LocalDate): PlanWindow {
        val day = date.toEpochDay()
        return dao.plans(day - 1, day + 1).window(day)
    }

    private fun Schedule.row() = SavedDay(date.toEpochDay(), encode())

    /** Compare both neighbours as well. A changed overnight block invalidates the preview. */
    suspend fun applyPlan(
        plan: Schedule,
        expected: PlanWindow,
        expectedTasks: List<Task>? = null,
    ): Boolean = locked {
        val saved = plan.forStorage(expected, expectedTasks)
        val revisions = expectedTasks?.associate { it.id to it.revision }
        db.withTransaction {
            if (planWindow(plan.date) != expected) return@withTransaction false
            // A task can be archived, completed or edited while the preview is open.
            for (ids in saved.blocks.filter { it.carriedFrom == null }.map { it.id }.chunked(PLAN_PAGE_SIZE)) {
                val current = dao.planTaskRevisions(ids)
                if (current.size != ids.size) return@withTransaction false
                if (revisions != null && current.any { revisions[it.id] != it.revision })
                    return@withTransaction false
            }
            dao.setPlan(saved.row())
            true
        }
    }

    suspend fun clearPlan(date: LocalDate, expected: PlanWindow): Boolean = locked {
        db.withTransaction {
            if (planWindow(date) != expected) return@withTransaction false
            dao.clearPlan(date.toEpochDay())
            true
        }
    }

    /** Keyset pagination, independent of gaps between dates and of the size of the archive. */
    private suspend fun visitPlans(from: Long, visit: suspend (SavedDay) -> Boolean) {
        var first = from
        while (true) {
            val rows = dao.planPage(first, PLAN_PAGE_SIZE)
            for (row in rows) if (!visit(row)) return
            if (rows.size < PLAN_PAGE_SIZE) return
            first = rows.last().day + 1
        }
    }

    suspend fun plannedOnce(from: LocalDate, earliest: Map<String, LocalDate?>): Map<String, LocalDate> {
        if (earliest.isEmpty()) return emptyMap()
        return withContext(Dispatchers.Default) {
            val found = mutableMapOf<String, LocalDate>()
            val first = maxOf(from, earliest.values.minOf { it ?: from })
            visitPlans(first.toEpochDay()) { row ->
                val schedule = row.schedule()
                for (block in schedule.blocks) {
                    if (block.carriedFrom != null || block.id !in earliest) continue
                    // A slot predating a moved task must not reserve it on its new date.
                    if (schedule.date < (earliest[block.id] ?: from)) continue
                    found.putIfAbsent(block.id, schedule.date)
                }
                found.size < earliest.size
            }
            found
        }
    }

    suspend fun archive(id: String, archived: Boolean) = locked {
        val task = dao.task(id)?.toModel() ?: return@locked
        check(!archived || dao.activeTimer()?.taskId != id) {
            "Перед архивированием завершите или сбросьте таймер."
        }
        saveTaskLocked(task.copy(archived = archived))
    }

    private suspend fun replaceLinks(id: String, goals: List<String>?, meters: List<String>?) {
        if (goals != null) {
            val existing = goalDao.allGoals().mapTo(hashSetOf()) { it.id }
            check(goals.all { it in existing }) { "Список целей изменился. Обновите связи задачи." }
            goalDao.unlink(id)
            goals.distinct().forEach { goalDao.link(GoalLinkEntity(id,it)) }
        }
        if (meters != null) {
            val existing = goalDao.allMeters().mapTo(hashSetOf()) { it.id }
            check(meters.all { it in existing }) { "Список показателей изменился. Обновите связи задачи." }
            goalDao.unlinkMeters(id)
            meters.distinct().forEach { goalDao.connect(MeterLink(id,it)) }
        }
    }

    private suspend fun meterModels(): List<Meter> {
        val links = goalDao.allMeterLinks().groupBy { it.meterId }
        return goalDao.allMeters().map { row -> row.model(links[row.id].orEmpty().map { it.taskId }) }
    }

    suspend fun saveMeter(m: Meter) = locked {
        db.withTransaction { storeMeter(m) }
    }

    private suspend fun storeMeter(m: Meter) {
        goalDao.saveMeter(MeterEntity(m.id,m.title,m.base,m.min,m.max,m.low,m.high,m.day))
        goalDao.clearMeter(m.id)
        m.taskIds.distinct().forEach { goalDao.connect(MeterLink(it,m.id)) }
    }

    suspend fun updateGoalLinks(id: String, added: Set<String>, removed: Set<String>) = locked {
        db.withTransaction {
            if (goalDao.allGoals().none { it.id == id }) return@withTransaction
            for (key in removed) goalDao.unlinkPair(key,id)
            for (key in added) if (dao.task(key) != null) goalDao.link(GoalLinkEntity(key,id))
        }
    }

    suspend fun deleteGoal(id: String) = locked {
        db.withTransaction {
            goalDao.unlinkGoal(id)
            goalDao.delete(id)
        }
    }

    suspend fun removeMeter(id: String) = locked {
        db.withTransaction { goalDao.clearMeter(id); goalDao.deleteMeter(id) }
    }

    suspend fun updateDay(today: LocalDate) = locked { rotateMeters(today) }

    private suspend fun rotateMeters(today: LocalDate) {
        val stale = meterModels().filter { it.day < today.toEpochDay() }
        if (stale.isEmpty()) return
        val tasks = dao.allTasks().map { it.toModel() }
        val marks = dao.allMarks().map { it.toModel() }
        db.withTransaction {
            for (m in stale) {
                val count = dailyCount(m.taskIds, tasks, marks, LocalDate.ofEpochDay(m.day))
                goalDao.saveMeter(MeterEntity(m.id,m.title,m.score(count),m.min,m.max,m.low,m.high,today.toEpochDay()))
            }
        }
    }
    val marks: Flow<List<TaskMark>> = dao.marks().map { list -> list.map { it.toModel() } }

    private val clock = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(java.time.LocalDateTime.now())
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val schedule: Flow<Schedule?> = clock.map { it.toLocalDate() }
        .distinctUntilChanged()
        .flatMapLatest { date -> plansAround(date).map { it.effective(date) } }

    val widgetAgenda = kotlinx.coroutines.flow.combine(tasks, schedule, marks, clock) { items, plan, history, time ->
        val day = time.toLocalDate()
        fun done(date: LocalDate) = history.filter { it.onDay(date) }.mapTo(hashSetOf()) { it.taskId }
        agenda(items, plan, day, done(day), time.toLocalTime().toSecondOfDay() / 60, done(day.minusDays(1)))
    }

    private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock { block() }

    /** После перезагрузки, смены времени и при запуске: напоминания ставятся заново. */
    suspend fun rescheduleAll() = locked {
        rescheduleTasksLocked()
        scheduleMorningDigestLocked()
    }

    /** Утренняя сводка: что на сегодня и что просрочено. */
    suspend fun showMorningDigest() = catchUpMorningDigest()

    /** После включения телефона: сводка, если в 8:00 он был выключен. */
    suspend fun catchUpMorningDigest() = locked {
        val now = Instant.ofEpochMilli(now()).atZone(ZoneId.systemDefault())
        val hour = settings.state.value.digestHour.takeIf(::validDigestHour) ?: 8
        if (hour > 0 && now.hour >= hour && memory.digestDay != now.toLocalDate().toEpochDay()) showMorningDigestLocked()
    }

    private suspend fun showMorningDigestLocked() {
        val today = LocalDate.now()
        memory.digestDay = today.toEpochDay()
        val open = dao.allTasks().map { it.toModel() }.filter { !it.archived && !it.done && !it.permanent }
        val overdue = open.filter { task -> task.date?.isBefore(today) == true }.sortedBy { it.date }
        val forToday = open.filter { it.date == today }
        notifier.morningDigest(forToday, overdue)
    }

    suspend fun scheduleMorningDigest() = locked { scheduleMorningDigestLocked() }

    private fun scheduleMorningDigestLocked() {
        val zone = ZoneId.systemDefault()
        val now = Instant.ofEpochMilli(now()).atZone(zone)
        val hour = settings.state.value.digestHour.takeIf(::validDigestHour) ?: 8
        if (hour == 0) {
            scheduler.cancelMorningDigest()
            return
        }
        var next = now.toLocalDate().atTime(hour, 0).atZone(zone)
        if (!next.isAfter(now)) next = next.plusDays(1)
        scheduler.setMorningDigest(next.toInstant().toEpochMilli())
    }

    suspend fun exportAll(): TaskBackup = locked { snapshot() }

    private suspend fun snapshot(): TaskBackup {
        val schedules = mutableListOf<Schedule>()
        // Reject oversize exports while paging, before building the full object graph.
        var remaining = TaskBackupFormat.MAX_BYTES
        visitPlans(LocalDate.MIN.toEpochDay()) { row ->
            remaining -= row.value.toByteArray().size
            require(remaining >= 0) { "Копия больше 64 МиБ" }
            schedules.add(row.schedule())
        }
        return TaskBackup(
            tasks = dao.allTasks().map { it.toModel() },
            marks = dao.allMarks().map { it.toModel() },
            goals = goalDao.allGoals().map { GoalBackup(it.id, it.title, it.deadline, it.createdAt, it.target, it.progress, it.daily) },
            meters = meterModels(),
            schedules = schedules,
            goalLinks = goalDao.allLinks().map { GoalLinkBackup(it.taskId, it.goalId) },
            settings = settings.export(),
        )
    }

    /**
     * Merge links additively. Existing events stay untouched on this phone until a user explicitly
     * switches calendar publishing back on. Keep the local event reference for that operation.
     */
    suspend fun importAll(backup: TaskBackup) = locked {
        val active = dao.activeTimer()?.taskId
        check(active == null || backup.tasks.none { it.id == active && (it.done || it.archived) }) {
            "Копия закрывает задачу с активным таймером. Завершите или сбросьте замер перед импортом."
        }
        val events = backup.marks.associateBy { it.id }
        val imported = db.withTransaction {
            val tasks = backup.tasks.map { incoming ->
                val phone = dao.task(incoming.id)?.toModel()
                // The reader resolves timestamps only in old copies without an ID field.
                // An explicit null means that no mark may be removed on reopen.
                val completion = incoming.completionId?.let { events[it] }
                    ?.takeIf { incoming.done && it.taskId == incoming.id && it.at == incoming.doneAt }
                    ?.id
                incoming.copy(
                    revision = newRevision(),
                    completionId = completion,
                    inCalendar = false,
                    eventId = phone?.eventId,
                    nudged = phone?.nudged,
                ).also { dao.upsertTask(it.toEntity()) }
            }
            for (mark in backup.marks) dao.upsertMark(mark.toEntity())
            for (g in backup.goals) {
                goalDao.save(GoalEntity(g.id, g.title, g.deadline, g.createdAt, g.target, g.progress, g.daily))
            }
            for (m in backup.meters) {
                goalDao.saveMeter(MeterEntity(m.id,m.title,m.base,m.min,m.max,m.low,m.high,m.day))
                for (id in m.taskIds.distinct()) goalDao.connect(MeterLink(id,m.id))
            }
            for (schedule in backup.schedules) dao.setPlan(schedule.row())
            for (l in backup.goalLinks) goalDao.link(GoalLinkEntity(l.taskId, l.goalId))
            tasks
        }
        if (backup.settings.isNotEmpty()) settings.restore(backup.settings)
        for (task in imported) {
            memory.forget(task.id)
            syncAfterCommit(task)
        }
    }

    suspend fun task(id: String): Task? = locked { dao.task(id)?.toModel() }

    suspend fun currentTasks(): List<Task> = locked { dao.allTasks().filterNot { it.archived }.map { it.toModel() } }

    private fun newRevision() = UUID.randomUUID().toString()

    /** Apply editor changes to the current row. Do not copy stale completion or calendar state. */
    suspend fun saveTask(
        task: Task,
        goals: List<String>? = null,
        meters: List<String>? = null,
        expected: Task? = null,
    ) = locked {
        rotateMeters(LocalDate.now())
        val old = dao.task(task.id)?.toModel()
        val conflict = "Задача изменилась. Откройте её заново."
        val merged = if (old != null) {
            check(expected != null || task.revision == old.revision) { conflict }
            old.mergeEdit(expected ?: old, task)
        } else {
            check(expected == null && task.revision.isEmpty()) { conflict }
            task.parentId?.let { parent ->
                val available = dao.allTasks().filterNot { it.archived }.map { it.toModel() }
                check(TaskTree.canAddChild(available, parent)) {
                    "Родительская задача изменилась. Добавить подзадачу нельзя."
                }
            }
            val date = task.date
            task.copy(
                time = if (date == null) null else task.time,
                reminder = task.reminder.takeIf { date != null },
                repeat = if (date == null) TaskRepeat.None else TaskRepeat.of(task.repeat, date),
                createdAt = task.createdAt.takeIf { it > 0 } ?: now(),
            )
        }
        val saved = merged.copy(
            title = merged.title.trim().take(Task.MAX_TITLE),
            note = merged.note.trimEnd().take(Task.MAX_NOTE),
            revision = newRevision(),
        )
        db.withTransaction {
            dao.upsertTask(saved.toEntity())
            replaceLinks(saved.id, goals, meters)
        }
        if (old != null && (old.date != saved.date || old.time != saved.time || old.reminder != saved.reminder)) {
            memory.snooze(saved.id, null)
        }
        syncAfterCommit(saved, disconnect = old?.inCalendar == true && !saved.inCalendar)
    }

    /** Date-only compare-and-set, also used to undo a move without reverting intervening edits. */
    suspend fun moveTask(id: String, from: LocalDate?, to: LocalDate?): Boolean = locked {
        val task = dao.task(id)?.toModel() ?: return@locked false
        if (task.date != from || task.done || task.archived || task.permanent || task.repeat != TaskRepeat.None)
            return@locked false
        rotateMeters(LocalDate.now())
        val saved = task.copy(
            date = to,
            time = task.time.takeIf { to != null },
            reminder = task.reminder.takeIf { to != null },
            inCalendar = task.inCalendar && to != null,
            revision = newRevision(),
        )
        dao.upsertTask(saved.toEntity())
        memory.snooze(id, null)
        syncAfterCommit(saved, disconnect = task.inCalendar && !saved.inCalendar)
        true
    }

    suspend fun undoDone(id: String, markId: String, day: Long?, priorEvent: Long?) = locked {
        undoLocked(id, markId, day?.let { LocalDate.ofEpochDay(it) }, priorEvent)
    }

    fun bootCount() = android.provider.Settings.Global.getInt(context.contentResolver,
        android.provider.Settings.Global.BOOT_COUNT, -1)

    private fun TimerEntity.parts(tick: Long, bootCount: Int, end: Long): TimeParts {
        // Old paused rows may contain elapsed milliseconds without a day breakdown.
        // Keep their total on the recovery date instead of silently turning it into zero.
        val saved = byDay?.let(TimeParts::decode)?.takeIf { it.total == elapsed }
            ?: if (elapsed == 0L) TimeParts() else {
                val date = Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDate()
                TimeParts(mapOf(date to elapsed))
            }
        return saved.append(end, millis(tick, bootCount) - elapsed)
    }

    suspend fun correctTimer(id: String, extraSeconds: Long) = locked {
        val session = dao.activeTimer() ?: return@locked
        if (session.taskId != id || session.boot == bootCount() || session.start == null) return@locked
        require(extraSeconds in 0..86400)
        val parts = session.parts(0, bootCount(), now()).append(now(), extraSeconds * 1000)
        dao.setTimer(TimerEntity(id, parts.total, null, bootCount(), parts.encode()))
    }

    suspend fun toggleTimer(id: String): Boolean = locked {
        val task = dao.task(id) ?: return@locked false
        if (task.archived || task.done) return@locked false
        val current = dao.activeTimer()
        val at = SystemClock.elapsedRealtime()
        val boot = bootCount()
        when {
            current == null -> dao.setTimer(TimerEntity(id,0,at,boot))
            current.taskId != id -> return@locked false
            current.start == null || current.boot != boot -> dao.setTimer(current.copy(start = at, boot = boot))
            else -> {
                val parts = current.parts(at, boot, now())
                dao.setTimer(TimerEntity(id, parts.total, null, boot, parts.encode()))
            }
        }
        true
    }

    suspend fun cancelTimer(id: String) = locked { dao.clearTimer(id) }

    /** Recover a stranded timer from an older restore. Never close or advance its task. */
    suspend fun resolveHiddenTimer(expected: TimerEntity, save: Boolean): Boolean = locked {
        val session = dao.activeTimer()?.takeIf { it == expected } ?: return@locked false
        val task = dao.task(session.taskId)?.toModel()
        if (task != null && !task.archived && !task.done) return@locked false
        val mark = if (save) {
            if (task == null) return@locked false
            val instant = now()
            val today = Instant.ofEpochMilli(instant).atZone(ZoneId.systemDefault()).toLocalDate()
            rotateMeters(today)
            val parts = session.parts(SystemClock.elapsedRealtime(), bootCount(), instant)
            TaskMark(
                newRevision(), task.id, instant, parts.total / 1000, task.plan?.minutes,
                task.title, today, parts.takeIf { it.millis.keys.any { date -> date != today } },
            )
        } else null
        db.withTransaction {
            if (mark != null) dao.upsertMark(mark.toEntity())
            dao.clearTimer(session.taskId)
        }
        true
    }

    suspend fun completeTask(
        id: String,
        archive: Boolean = false,
        delivery: String? = null,
        expected: Task? = null,
    ): TaskMark? = locked {
        val task = dao.task(id)?.toModel() ?: return@locked null
        if (task.done || task.archived || (expected != null && !task.sameOccurrence(expected))) return@locked null
        // New revision invalidates every action rendered for the old occurrence, even if its mark
        // is deleted later. A different UUID is assigned on undo.
        // The widget uses a mutable fill-in intent. Never make its extras into database IDs
        // or the revision which will authorize the next action.
        if (delivery != null && (expected == null || delivery.isBlank())) return@locked null
        val markId = newRevision()
        val instant = now()
        val today = Instant.ofEpochMilli(instant).atZone(ZoneId.systemDefault()).toLocalDate()
        rotateMeters(today)
        val session = dao.activeTimer()?.takeIf { it.taskId == id }
        val parts = session?.parts(SystemClock.elapsedRealtime(), bootCount(), instant)
        val seconds = parts?.total?.div(1000)
        val mark = TaskMark(markId,id,instant,seconds,task.plan?.minutes,task.title,today,parts?.takeIf { it.millis.keys.any { date -> date != today } })
        val completed = TaskRules.complete(task,today,instant)
        val next = completed.copy(
            archived = archive,
            completionId = markId.takeIf { completed.done },
            revision = markId,
        )
        db.withTransaction {
            dao.upsertMark(mark.toEntity())
            dao.clearTimer(id)
            dao.upsertTask(next.toEntity())
        }
        memory.snooze(id,null)
        if (!task.permanent && !next.done && task.inCalendar && task.eventId != null) {
            withCalendar(task.copy(done=true))
        }
        syncAfterCommit(next)
        mark
    }

    private fun Task.sameOccurrence(expected: Task) =
        id == expected.id && revision == expected.revision && date == expected.date &&
            eventId == expected.eventId

    suspend fun undoCompletion(before: Task, mark: TaskMark) = locked {
        undoLocked(before.id, mark.id, before.date, before.eventId)
    }

    /** Undo only the still-current completion. Restore the original calendar row A, never move B. */
    private suspend fun undoLocked(id: String, markId: String, day: LocalDate?, priorEvent: Long?) {
        val current = dao.task(id)?.toModel() ?: return
        if (current.revision != markId || dao.mark(markId)?.taskId != id) return
        val repeated = current.repeat != TaskRepeat.None && !current.done
        val restored = current.copy(
            date = day,
            done = false,
            doneAt = null,
            completionId = null,
            archived = false,
            eventId = if (repeated) priorEvent else current.eventId,
            revision = newRevision(),
        )
        db.withTransaction {
            dao.deleteMark(markId)
            dao.upsertTask(restored.toEntity())
        }
        val nextEvent = current.eventId
        if (repeated && current.inCalendar && nextEvent != null && nextEvent != priorEvent) {
            TaskCalendar.delete(context, nextEvent)
        }
        syncAfterCommit(restored)
    }

    /** A manual entry may share the same timestamp as the closing mark. Only its ID is unique. */
    suspend fun reopenTask(id: String) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { it.done } ?: return@locked
        val reopened = task.copy(done = false, doneAt = null, completionId = null, revision = newRevision())
        db.withTransaction {
            task.completionId?.let { if (dao.mark(it)?.taskId == id) dao.deleteMark(it) }
            dao.upsertTask(reopened.toEntity())
        }
        syncAfterCommit(reopened)
    }

    /** Пришло время напоминания: задача, если она ещё не сделана. */
    suspend fun onReminder(id: String): Task? = locked {
        // The broadcast may already have left AlarmManager when a task was moved or
        // completed. Never turn it into a fresh actionable reminder for the next repeat.
        val planned = memory.planned(id) ?: return@locked null
        if (planned > now()) {
            scheduler.setTaskReminder(id, planned)
            return@locked null
        }
        memory.forget(id)
        val task = dao.task(id)?.toModel()?.takeIf { !it.done && !it.archived }
        // Повторяющейся ставится следующий звонок, даже если эту не отметят.
        if (task != null && task.repeat != TaskRepeat.None) scheduleTaskReminder(task)
        task
    }

    /** «Через час»: звонок позже, срок задачи не меняется. */
    suspend fun snoozeHour(id: String, expected: Task) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done && !it.archived && it.sameOccurrence(expected) } ?: return@locked
        dao.upsertTask(task.copy(revision = newRevision()).toEntity())
        memory.snooze(id, Snooze.hour(Instant.ofEpochMilli(now())).toEpochMilli())
        notifier.cancelTaskReminder(id)
        scheduleTaskReminder(task)
    }

    /**
     * «Завтра»: звонок завтра в то же время. Разовая задача со сроком «сегодня» или
     * раньше переносится на завтра, как свайпом; расписание повторяющейся не меняется.
     */
    suspend fun snoozeTomorrow(id: String, expected: Task) = locked {
        val task = dao.task(id)?.toModel()?.takeIf { !it.done && !it.archived && it.sameOccurrence(expected) } ?: return@locked
        val zone = ZoneId.systemDefault()
        val moment = Instant.ofEpochMilli(now())
        val today = moment.atZone(zone).toLocalDate()
        memory.snooze(id, Snooze.tomorrow(task.time, moment, zone).toEpochMilli())
        val date = task.date
        if (task.repeat == TaskRepeat.None && !task.permanent && date != null && date <= today) {
            saveTaskLocked(task.copy(date = today.plusDays(1)))
        } else {
            dao.upsertTask(task.copy(revision = newRevision()).toEntity())
            notifier.cancelTaskReminder(id)
            scheduleTaskReminder(task)
        }
    }

    /** Manual history edits never advance a repeat or finish an open task. */
    suspend fun recordMark(taskId: String, original: TaskMark?, at: Long, seconds: Long?): Boolean = locked {
        val current = now()
        if (at > current && at != original?.at) return@locked false
        val task = dao.task(taskId)?.toModel() ?: return@locked false
        val zone = ZoneId.systemDefault()
        rotateMeters(Instant.ofEpochMilli(current).atZone(zone).toLocalDate())
        val saved = db.withTransaction {
            val result = if (original == null) {
                TaskMark(UUID.randomUUID().toString(), taskId, at, seconds, task.plan?.minutes,
                    task.title, Instant.ofEpochMilli(at).atZone(zone).toLocalDate())
            } else {
                if (original.taskId != taskId || dao.mark(original.id)?.toModel() != original)
                    return@withTransaction false
                // A legacy total belongs to the whole day. Never attach a second total to
                // another completion or move a daily aggregate to a different date.
                if (original.imported && (at != original.at || (original.seconds == null) != (seconds == null))) {
                    return@withTransaction false
                }
                val corrected = original.corrected(at, seconds, current, zone)
                if (corrected != original) {
                    val closing = task.done && task.completionId == original.id
                    // A previous undo action cannot silently discard a later manual correction.
                    if (closing || task.revision == original.id) {
                        dao.upsertTask(task.copy(
                            doneAt = if (closing) at else task.doneAt,
                            revision = newRevision(),
                        ).toEntity())
                    }
                }
                corrected
            }
            dao.upsertMark(result.toEntity())
            true
        }
        if (saved) {
            if (original != null && task.revision == original.id && (original.at != at || original.seconds != seconds))
                notifier.cancelTaskReminder(taskId)
            scheduleNudge(task)
        }
        saved
    }

    /** Удалить ошибочную отметку; у обычной задачи «сделано» это не отменяет. */
    suspend fun deleteMark(id: String): Boolean = locked {
        val mark = dao.mark(id)?.toModel() ?: return@locked false
        if (mark.imported && mark.seconds != null && dao.marksOf(mark.taskId).any { row ->
                row.id != id && row.toModel().let { it.imported && it.day() == mark.day() }
            }) return@locked false
        val task = dao.task(mark.taskId)?.toModel()
        db.withTransaction {
            dao.deleteMark(id)
            if (task != null && (task.completionId == id || task.revision == id)) {
                dao.upsertTask(task.copy(
                    completionId = task.completionId?.takeUnless { it == id },
                    revision = newRevision(),
                ).toEntity())
            }
        }
        if (task?.revision == id) notifier.cancelTaskReminder(mark.taskId)
        if (task != null) scheduleNudge(task)
        true
    }

    /**
     * Пришло время тихого напоминания (D-033): задача и её история, если оно ещё
     * нужно. Напоминание помечается — для этой отметки второго не будет.
     */
    suspend fun onTaskNudge(id: String): Pair<Task, TaskStats>? = locked {
        val task = dao.task(id)?.toModel()?.takeUnless { it.archived } ?: return@locked null
        val marks = dao.marksOf(id).filterNot { it.id.startsWith("pyd-") }.map { it.at }
        val at = TaskHistory.nudgeAt(task, marks, Instant.ofEpochMilli(now()), ZoneId.systemDefault()) ?: return@locked null
        // Поставлено раньше срока (сдвинули часы) — подождать.
        if (at.toEpochMilli() > now() + NUDGE_SLACK_MILLIS) {
            scheduler.setTaskNudge(id, at.toEpochMilli())
            return@locked null
        }
        dao.upsertTask(task.copy(nudged = TaskHistory.base(task, marks)).toEntity())
        task to TaskHistory.stats(marks)
    }

    suspend fun deleteTask(id: String): Task? = locked { deleteTreeLocked(id)?.first }

    suspend fun deleteTaskUndoable(id: String): (suspend () -> Unit)? =
        locked { deleteTreeLocked(id)?.second }

    // Retain only removed entries for undo. A subsequent edit or removal of one date
    // must not be overwritten when restoring the other dates.
    private data class RemovedPlanEntries(
        val day: Long,
        val blocks: List<Block>,
        val excluded: Set<String>,
        val exceptions: Set<String>,
        val hours: DayHours?,
        val expected: ByteArray?, // null when deletion removed the row itself
    )

    private fun SavedDay.fingerprint() = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray())

    /** The same guard protects direct deletion and deletion through any ancestor. */
    private suspend fun deleteTreeLocked(id: String): Pair<Task, suspend () -> Unit>? {
        val all = dao.allTasks().map { it.toModel() }
        val root = all.firstOrNull { it.id == id } ?: return null
        val ids = TaskTree.descendants(all, id) + id
        if (dao.activeTimer()?.taskId in ids) return null
        val removed = all.filter { it.id in ids }
        val affected = all.filter { it.id !in ids && it.plan?.after in ids }.associateBy { it.id }
        val cleaned = affected.values.map { task ->
            task.copy(plan = task.plan?.copy(after = null), revision = newRevision())
        }
        val marks = dao.allMarks().filter { it.taskId in ids }
        val links = goalDao.allLinks().filter { it.taskId in ids }
        val meterLinks = goalDao.allMeterLinks().filter { it.taskId in ids }
        val planChanges = mutableListOf<RemovedPlanEntries>()
        db.withTransaction {
            for (key in ids) {
                dao.deleteMarksOf(key)
                goalDao.unlink(key)
                goalDao.unlinkMeters(key)
                dao.deleteTask(key)
            }
            cleaned.forEach { dao.upsertTask(it.toEntity()) }
            visitPlans(LocalDate.MIN.toEpochDay()) { row ->
                val plan = row.schedule()
                val updated = plan.withoutTasks(ids)
                if (updated != plan) {
                    // Do not block a future period with an orphaned day. Keep explicitly
                    // empty days and days containing busy intervals or other task choices.
                    val orphaned = plan.blocks.isNotEmpty() && updated.blocks.isEmpty() &&
                        updated.busy.isEmpty() && updated.excluded.isEmpty() && updated.exceptions.isEmpty()
                    val saved = if (orphaned) null else updated.row()
                    if (saved == null) dao.clearPlan(row.day) else dao.setPlan(saved)
                    planChanges += RemovedPlanEntries(
                        row.day,
                        plan.blocks.filter { it.id in ids },
                        plan.excluded.intersect(ids),
                        plan.exceptions.intersect(ids),
                        plan.hours,
                        saved?.fingerprint(),
                    )
                }
                true
            }
        }
        // Never mutate the calendar, AlarmManager or preferences inside the Room transaction.
        val deletedEvents = mutableSetOf<Long>()
        for (task in removed) {
            if (task.inCalendar) task.eventId?.let {
                if (TaskCalendar.delete(context, it)) deletedEvents += it
            }
            cancelExternal(task.id)
        }
        for (task in cleaned) notifier.cancelTaskReminder(task.id)

        val restore: suspend () -> Unit = {
            locked {
                if (ids.any { dao.task(it) != null }) return@locked
                val restored = removed.map {
                    it.copy(eventId = it.eventId?.takeUnless(deletedEvents::contains), revision = newRevision())
                }
                db.withTransaction {
                    restored.forEach { dao.upsertTask(it.toEntity()) }
                    marks.forEach { dao.upsertMark(it) }
                    val goals = goalDao.allGoals().mapTo(hashSetOf()) { it.id }
                    val meters = goalDao.allMeters().mapTo(hashSetOf()) { it.id }
                    links.filter { it.goalId in goals }.forEach { goalDao.link(it) }
                    meterLinks.filter { it.meterId in meters }.forEach { goalDao.connect(it) }
                    for (task in cleaned) {
                        val row = dao.task(task.id)?.toModel() ?: continue
                        if (row.revision == task.revision) {
                            dao.upsertTask(row.copy(plan = affected.getValue(task.id).plan, revision = newRevision()).toEntity())
                        }
                    }
                    for (change in planChanges) {
                        val row = dao.plans(change.day, change.day).singleOrNull()
                        val plan = if (change.expected == null) {
                            if (row != null) continue
                            Schedule(LocalDate.ofEpochDay(change.day), emptyList(), hours = change.hours)
                        } else {
                            if (row == null || !row.fingerprint().contentEquals(change.expected)) continue
                            row.schedule()
                        }
                        val merged = plan.copy(
                            blocks = (plan.blocks + change.blocks).sortedBy { it.start },
                            excluded = plan.excluded + change.excluded,
                            exceptions = plan.exceptions + change.exceptions,
                        )
                        dao.setPlan(merged.row())
                    }
                }
                restored.forEach { syncAfterCommit(it) }
            }
        }
        return root.copy(eventId = null) to restore
    }

    private suspend fun saveTaskLocked(task: Task) {
        val saved = task.copy(revision = newRevision())
        dao.upsertTask(saved.toEntity())
        syncAfterCommit(saved)
    }

    private suspend fun syncAfterCommit(task: Task, disconnect: Boolean = false) {
        if (task.archived) {
            cancelExternal(task.id)
            return
        }
        notifier.cancelTaskReminder(task.id)
        val fixed = if (task.inCalendar || disconnect) withCalendar(task) else task
        if (fixed != task) dao.upsertTask(fixed.toEntity())
        scheduleTaskReminder(fixed)
        scheduleNudge(fixed)
    }

    private fun cancelExternal(id: String) {
        memory.forget(id)
        scheduler.cancelTaskReminder(id)
        scheduler.cancelTaskNudge(id)
        notifier.cancelTaskReminder(id)
    }

    /** Тихое напоминание постоянной задачи (D-033) — по её отметкам. */
    private suspend fun scheduleNudge(task: Task) {
        if (task.archived) return
        val at = TaskHistory.nudgeAt(task, dao.marksOf(task.id).filterNot { it.id.startsWith("pyd-") }.map { it.at }, Instant.ofEpochMilli(now()), ZoneId.systemDefault())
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
            if (eventId != null && !TaskCalendar.delete(context, eventId)) return task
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
        for (task in dao.allTasks().filterNot { it.archived }.map { it.toModel() }) {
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
        const val PLAN_PAGE_SIZE = 128
        const val NUDGE_SLACK_MILLIS = 60_000L
    }
}
