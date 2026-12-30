package com.dpsmpx.dptasker.model

import java.time.LocalDate

/** Day list shared by the phone, home-screen widget and the plan. */
data class Agenda(val tasks: List<Task>, val blocks: Map<String, Block>)

@JvmOverloads
fun agenda(
    tasks: List<Task>,
    schedule: Schedule?,
    today: LocalDate,
    doneToday: Set<String>,
    minute: Int =
        if (today == LocalDate.now()) java.time.LocalTime.now().toSecondOfDay() / 60 else 0,
    doneYesterday: Set<String> = emptySet(),
): Agenda {
    val available =
        tasks.filter { !it.done && !it.archived && (it.date == null || it.date <= today) }
    val planned =
        available.filter { it.plan != null && it.id !in doneToday }.mapTo(hashSetOf()) { it.id }
    val blocks =
        schedule
            ?.blocksOn(today, minute, doneYesterday)
            .orEmpty()
            .filter { it.id in planned }
            // Show the ongoing overnight block until it ends, then the new occurrence.
            .distinctBy { it.id }
            .associateBy { it.id }
    val due = available.filter { (!it.permanent && it.date != null) || it.id in blocks }
    val ordered =
        due.sortedWith(
            compareBy<Task>(
                { it.date?.takeIf { date -> date < today } ?: today },
                { blocks[it.id]?.start ?: it.time?.toSecondOfDay()?.div(60) ?: Int.MAX_VALUE },
                { it.time },
            )
        )
    return Agenda(ordered, blocks)
}
