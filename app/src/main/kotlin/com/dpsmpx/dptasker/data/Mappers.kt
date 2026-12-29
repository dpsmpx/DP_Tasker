package com.dpsmpx.dptasker.data

import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.model.TaskMark
import com.dpsmpx.dptasker.model.TimeParts
import com.dpsmpx.dptasker.model.TaskRepeat
import java.time.LocalDate
import java.time.LocalTime

fun TaskEntity.toModel() = Task(
    id = id,
    title = title,
    note = note,
    date = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
    time = minute?.let { LocalTime.of(it / 60 % 24, it % 60) },
    reminder = reminder,
    repeat = TaskRepeat.decode(repeat),
    done = done,
    doneAt = doneAt,
    completionId = completionId,
    revision = revision,
    createdAt = createdAt,
    permanent = permanent,
    parentId = parentId,
    difficulty = TaskLevel.entries.firstOrNull { it.name == difficulty } ?: TaskLevel.NONE,
    urgency = TaskLevel.entries.firstOrNull { it.name == urgency } ?: TaskLevel.NONE,
    remindLate = remindLate,
    remindAfterDays = remindAfterDays,
    inCalendar = inCalendar,
    eventId = eventId,
    nudged = nudged,
    archived = archived,
    plan = plan?.let(com.dpsmpx.dptasker.model.PlanRule::decode),
)

fun Task.toEntity() = TaskEntity(
    id = id,
    title = title,
    note = note,
    date = date?.toString(),
    minute = time?.let { it.hour * 60 + it.minute },
    reminder = reminder,
    repeat = repeat.code,
    done = done,
    doneAt = doneAt,
    completionId = completionId,
    revision = revision,
    createdAt = createdAt,
    inCalendar = inCalendar,
    eventId = eventId,
    permanent = permanent,
    parentId = parentId,
    difficulty = difficulty.name,
    urgency = urgency.name,
    remindLate = remindLate,
    remindAfterDays = remindAfterDays,
    nudged = nudged,
    archived = archived,
    plan = plan?.encode(),
)

fun TaskMarkEntity.toModel() = TaskMark(id, taskId, at, seconds, planned, title, day?.let(LocalDate::parse), byDay?.let(TimeParts::decode))

fun TaskMark.toEntity() = TaskMarkEntity(id, taskId, at, seconds, planned, title, date?.toString(), byDay?.encode())
