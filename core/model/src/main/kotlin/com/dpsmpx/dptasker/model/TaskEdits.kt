package com.dpsmpx.dptasker.model

import java.time.LocalDate

/**
 * Apply only fields the editor controls to the latest database state. A completion in another
 * surface must not be reversed when the editor saves a note or title.
 */
fun Task.mergeEdit(original: Task, edited: Task): Task {
    val conflict = "Задача изменилась. Откройте её заново."
    check(id == original.id && id == edited.id && !archived) { conflict }

    fun <T> merge(old: T, proposed: T, current: T): T {
        if (proposed == old) return current
        check(current == old || current == proposed) { conflict }
        return proposed
    }

    val newDate = merge(original.date, edited.date, date)
    val newRepeat = merge(original.repeat, edited.repeat, repeat)
    val newPermanent = merge(original.permanent, edited.permanent, permanent)
    if (newPermanent != permanent) check(original.done == done && original.date == date) { conflict }
    val newLate = merge(original.remindLate, edited.remindLate, remindLate)
    val newAfter = merge(original.remindAfterDays, edited.remindAfterDays, remindAfterDays)
    val resetNudge = newLate != remindLate || newAfter != remindAfterDays || newPermanent != permanent
    return copy(
        title = merge(original.title, edited.title, title),
        note = merge(original.note, edited.note, note),
        date = if (newPermanent) null else newDate,
        time = if (newDate == null || newPermanent) null else merge(original.time, edited.time, time),
        reminder = if (newDate == null || newPermanent) null else merge(original.reminder, edited.reminder, reminder),
        repeat = if (newPermanent) TaskRepeat.None else repeatForDate(newDate, newRepeat),
        permanent = newPermanent,
        done = !newPermanent && done,
        doneAt = if (newPermanent) null else doneAt,
        completionId = if (newPermanent) null else completionId,
        difficulty = merge(original.difficulty, edited.difficulty, difficulty),
        urgency = merge(original.urgency, edited.urgency, urgency),
        remindLate = newLate,
        remindAfterDays = newAfter,
        nudged = if (resetNudge) null else nudged,
        inCalendar = !newPermanent && newDate != null && merge(original.inCalendar, edited.inCalendar, inCalendar),
        plan = merge(original.plan, edited.plan, plan),
    )
}

/** A shorter month truncates a due date, not the underlying day-of-month rule. */
private fun Task.repeatForDate(newDate: LocalDate?, rule: TaskRepeat) = when {
    newDate == null -> TaskRepeat.None
    date == newDate && rule == repeat -> repeat
    else -> TaskRepeat.of(rule, newDate)
}
