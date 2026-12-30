package com.dpsmpx.dptasker.model

import java.time.LocalDate
import java.time.LocalDateTime

data class PeriodResult(
    val saved: Long = 0,
    val existing: Long = 0,
    val empty: Long = 0,
    val conflicts: Long = 0,
    val omitted: Long = 0,
    val firstConflict: LocalDate? = null,
    val changed: Boolean = false,
) {
    val processed: Long
        get() = saved + existing + empty + conflicts
}

/**
 * Fill missing plans in date order. Each write is a separate transaction. When interrupted, another
 * run can safely start from the same first date. Memory use is independent of the span.
 */
suspend fun fillPeriod(
    first: LocalDate,
    last: LocalDate,
    tasks: List<Task>,
    marks: List<TaskMark>,
    assignments: Map<String, LocalDate>,
    hours: DayHours,
    load: suspend (LocalDate) -> PlanWindow,
    save: suspend (Schedule, PlanWindow) -> Boolean,
    busy: suspend (LocalDate) -> List<Window> = { emptyList() },
    now: () -> LocalDateTime = { LocalDateTime.now() },
    stopped: () -> Boolean = { false },
    progress: suspend (PeriodResult) -> Unit = {},
): PeriodResult {
    require(first <= last)
    val singles = tasks.oneOffDates()
    val booked = assignments.filter { (id, on) -> singles.canReserve(id, on) }.toMutableMap()
    val done = mutableMapOf<LocalDate, MutableSet<String>>()
    for (mark in marks) {
        val date = mark.day()
        if (date >= first.minusDays(1) && date <= last)
            done.getOrPut(date) { hashSetOf() }.add(mark.taskId)
    }
    fun reserve(schedule: Schedule) {
        for (block in schedule.blocks) if (
            singles.canReserve(block.id, schedule.date) && block.carriedFrom == null
        )
            booked[block.id] = minOf(booked[block.id] ?: schedule.date, schedule.date)
    }

    var result = PeriodResult()
    var date = first
    while (!stopped()) {
        val clock = now()
        if (date < clock.toLocalDate()) return result.copy(changed = true)
        val minute =
            if (date == clock.toLocalDate()) clock.toLocalTime().toSecondOfDay() / 60 else 0
        val window = load(date)
        val day =
            if (window.current != null) {
                reserve(window.current)
                DayFill.Saved
            } else {
                val input =
                    planningDay(
                        date,
                        window,
                        tasks,
                        done[date].orEmpty(),
                        done[date.minusDays(1)].orEmpty(),
                        minute,
                        booked,
                    )
                if (input.tasks.none { it.plan != null }) DayFill.Empty
                else input.fill(hours, minute, busy(date))
            }
        if (stopped()) break
        result =
            when (day) {
                DayFill.Saved -> result.copy(existing = result.existing + 1)
                DayFill.Empty -> result.copy(empty = result.empty + 1)
                is DayFill.Conflict ->
                    result.copy(
                        conflicts = result.conflicts + 1,
                        firstConflict = result.firstConflict ?: date,
                    )
                is DayFill.Ready -> {
                    if (!save(day.plan, window)) return result.copy(changed = true)
                    reserve(day.plan)
                    result.copy(saved = result.saved + 1, omitted = result.omitted + day.omitted)
                }
            }
        progress(result)
        if (date == last) break
        date = date.plusDays(1)
    }
    return result
}
