package com.dpsmpx.dptasker.model

import java.time.LocalDate

/** The previous day owns its overnight work. A preview must not duplicate it in storage. */
fun Schedule.forStorage(prior: PlanWindow = PlanWindow(), tasks: List<Task>? = null): Schedule {
    val own = blocks.filter { it.carriedFrom == null }
    // Before schema 5 an overnight remainder could be stored only on this date.
    val legacy =
        prior.current?.blocks.orEmpty().filter { b ->
            b.carriedFrom != null &&
                (tasks == null ||
                    tasks.any { it.id == b.id && !it.archived && !it.done && it.plan != null }) &&
                prior.previous?.blocks.orEmpty().none { it.id == b.id && it.end > 1440 } &&
                own.none { it.start < b.end && b.start < it.end }
        }
    return copy(blocks = (own + legacy).sortedBy { it.start })
}

data class PlanWindow(
    val previous: Schedule? = null,
    val current: Schedule? = null,
    val next: Schedule? = null,
) {
    fun effective(date: LocalDate): Schedule? {
        val own = current?.takeIf { it.date == date }
        val blocks = own?.blocks.orEmpty()
        val carry =
            previous
                ?.takeIf { it.date == date.minusDays(1) }
                ?.blocksOn(date, 0)
                .orEmpty()
                .filter { b ->
                    // Imported plans may disagree. Never overwrite an explicit slot.
                    blocks.none { a ->
                        (a.id == b.id && a.carriedFrom != null) ||
                            (a.start < b.end && b.start < a.end)
                    }
                }
        if (carry.isEmpty()) return own
        return (own ?: Schedule(date, emptyList())).copy(
            blocks = (blocks + carry).sortedBy { it.start }
        )
    }

    /** Do not extend an overnight plan into the next day's first reservation. */
    fun until(hours: DayHours, active: Set<String>): Int {
        val following = next ?: return hours.until
        val slot = following.blocks.firstOrNull { it.id in active && it.carriedFrom == null }
        val meeting = following.busy.minOfOrNull { it.start }
        return minOf(
            hours.until,
            if (slot == null) 2880
            else 1440 + slot.start - maxOf(hours.gap, following.hours?.gap ?: 0),
            if (meeting == null) 2880 else 1440 + meeting,
        )
    }
}

val Task.singlePlacement: Boolean
    get() = !permanent && repeat == TaskRepeat.None

fun List<Task>.oneOffDates(): Map<String, LocalDate?> =
    filter { !it.done && !it.archived && it.plan != null && it.singlePlacement }
        .associate { it.id to it.date }

fun Map<String, LocalDate?>.canReserve(id: String, on: LocalDate): Boolean =
    id in this && (this[id] ?: on) <= on

/** Future recurrences use that day's deadline without moving the real due date or reminder. */
fun Task.onPlanningDate(date: LocalDate): Task =
    if (repeat != TaskRepeat.None && this.date != null) copy(date = date) else this

/** Prepares one day from active tasks. A single assignment elsewhere reserves a one-off task. */
data class PlanningDay(
    val date: LocalDate,
    val window: PlanWindow,
    val tasks: List<Task>,
    val finished: Set<String>,
    val carried: List<Block>,
    val accepted: List<Block>,
    val activeIds: Set<String>,
    val earlier: Set<String>,
    private val pauses: Map<String, Int>,
    private val overnight: List<Block>,
) {
    private fun pause(id: String, gap: Int) =
        maxOf(gap, window.previous?.hours?.gap ?: 0, pauses[id] ?: 0)

    fun obstacles(occupied: List<Window>, gap: Int): List<Window> =
        occupied +
            window.previous
                ?.busy
                .orEmpty()
                .filter { it.end > 1440 }
                .map { Window((it.start - 1440).coerceAtLeast(0), it.end - 1440) } +
            overnight.map { block ->
                Window(
                    (block.start - gap).coerceAtLeast(0),
                    (block.end + pause(block.id, gap)).coerceAtMost(1440),
                )
            } +
            window.previous?.blocks.orEmpty().mapNotNull { block ->
                // A break can cross midnight even if the task itself ends before midnight.
                val end = block.end + pause(block.id, gap) - 1440
                if (block.id in activeIds && block.end <= 1440 && end > 0) Window(0, end) else null
            }

    /** A job owned by yesterday may start after midnight. Dependents have to wait for its end. */
    fun predecessorEnds(gap: Int): Map<String, Int> =
        overnight.filter { it.id in earlier }.associate { it.id to it.end + pause(it.id, gap) }

    /** Empty dates are computed one at a time. No list of dates or drafts is built. */
    fun fill(
        hours: DayHours,
        minute: Int,
        busy: List<Window> = emptyList(),
        planner: SchedulePlanner = DayPlanner,
    ): DayFill {
        if (window.current != null) return DayFill.Saved
        val work = tasks.filter { it.plan != null }.map { it.onPlanningDate(date) }
        if (work.isEmpty()) return DayFill.Empty
        val draft =
            planner.arrange(
                work,
                date,
                maxOf(hours.start, minute),
                window.until(hours, activeIds),
                hours.gap,
                obstacles(busy, hours.gap),
                completed = finished + earlier,
                predecessorEnds = predecessorEnds(hours.gap),
            )
        if (!draft.acceptable(work)) return DayFill.Conflict(draft.missing.size)
        if (draft.blocks.isEmpty()) return DayFill.Empty
        return DayFill.Ready(Schedule(date, draft.blocks, busy, hours = hours), draft.missing.size)
    }
}

sealed interface DayFill {
    data object Saved : DayFill

    data object Empty : DayFill

    data class Conflict(val missing: Int) : DayFill

    data class Ready(val plan: Schedule, val omitted: Int) : DayFill
}

fun planningDay(
    date: LocalDate,
    window: PlanWindow,
    tasks: List<Task>,
    done: Set<String>,
    doneYesterday: Set<String>,
    minute: Int,
    assignments: Map<String, LocalDate>,
): PlanningDay {
    val finished = done + tasks.filter { it.done }.map { it.id }
    val active =
        tasks.filter { !it.done && !it.archived && it.plan != null }.mapTo(hashSetOf()) { it.id }
    val effective = window.effective(date)
    val blocks =
        effective?.blocksOn(date, minute, doneYesterday).orEmpty().filter {
            it.id in active && it.id !in finished
        }
    val carried = blocks.filter { it.carriedFrom != null }
    val carriedIds = carried.mapTo(hashSetOf()) { it.id }
    val singles = tasks.oneOffDates()
    val reserved = assignments.filter { (id, on) -> singles.canReserve(id, on) }
    val eligible =
        tasks.filter { t ->
            t.id !in finished &&
                t.participatesOn(date) &&
                (!t.singlePlacement || (t.id !in carriedIds && (reserved[t.id] ?: date) == date))
        }
    val ids = eligible.mapTo(hashSetOf()) { it.id }
    val overnight =
        effective?.blocksOn(date, 0, doneYesterday).orEmpty().filter {
            it.carriedFrom != null && it.id in active && it.id !in finished
        }
    val previousWork =
        (reserved.filterValues { it < date }.keys +
            tasks.filter { it.singlePlacement && it.id in carriedIds }.map { it.id }) - ids
    val pauses = tasks.mapNotNull { t -> t.plan?.pause?.let { t.id to it } }.toMap()
    return PlanningDay(
        date,
        window,
        eligible,
        finished,
        carried,
        blocks.filter { it.carriedFrom == null && it.id in ids },
        active,
        previousWork,
        pauses,
        overnight,
    )
}
