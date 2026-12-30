package com.dpsmpx.dptasker.model

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class PlanningDayTest {
    private val date = LocalDate.of(2028, 2, 29)
    private val yesterday = date.minusDays(1)
    private val tomorrow = date.plusDays(1)
    private val daytime = DayHours(480, 1080, 0)
    private val night = DayHours(1320, 360, 0)

    private fun task(id: String, rule: PlanRule = PlanRule(required = true)) =
        Task(id, id, plan = rule)

    private fun day(
        vararg tasks: Task,
        window: PlanWindow = PlanWindow(),
        assignments: Map<String, LocalDate> = emptyMap(),
        done: Set<String> = emptySet(),
        doneYesterday: Set<String> = emptySet(),
        minute: Int = 0,
        selected: LocalDate = date,
    ) = planningDay(selected, window, tasks.toList(), done, doneYesterday, minute, assignments)

    @Test
    fun consecutiveNightShiftsHaveOneOwnerEachAndShareTheSameTaskId() {
        val shift =
            task("shift", PlanRule(480, required = true, fixed = 1320))
                .copy(date = yesterday, repeat = TaskRepeat.Daily)
        val evening = Block(shift.id, 1320, 1800, locked = true)
        val morning = Block(shift.id, 0, 360, locked = true, carriedFrom = yesterday.atTime(22, 0))
        val previous = Schedule(yesterday, listOf(evening), hours = night)
        val fill = day(shift, window = PlanWindow(previous)).fill(night, 0) as DayFill.Ready
        assertEquals(listOf(evening), fill.plan.blocks)

        val both = PlanWindow(previous, fill.plan)
        val visible = requireNotNull(both.effective(date))
        assertEquals(listOf(morning, evening), visible.blocks)
        assertEquals(fill.plan, visible.forStorage())
        val input = day(shift, window = both)
        assertEquals(listOf(morning), input.carried)
        assertEquals(listOf(evening), input.accepted)
        assertEquals(DayFill.Saved, input.fill(night, 0))
        assertEquals(
            morning,
            agenda(listOf(shift), visible, date, emptySet(), 359).blocks[shift.id],
        )
        assertEquals(
            evening,
            agenda(listOf(shift), visible, date, emptySet(), 360).blocks[shift.id],
        )

        val completed = day(shift, window = both, doneYesterday = setOf(shift.id))
        assertTrue(completed.carried.isEmpty())
        assertEquals(listOf(evening), completed.accepted)
    }

    @Test
    fun explicitReservationIsPreservedIfAnImportedOvernightBlockWouldOverlap() {
        val previous = Schedule(yesterday, listOf(Block("shift", 1320, 1530)))
        val own = Schedule(date, listOf(Block("reserved", 60, 120)))
        assertEquals(own, PlanWindow(previous, own).effective(date))
    }

    @Test
    fun overnightEndRespectsTheNextActiveSlotAndEarliestBusyPeriod() {
        val hours = night.copy(gap = 10)
        val next =
            Schedule(
                tomorrow,
                listOf(
                    Block("old", 0, 30, true, date.atTime(23, 0)),
                    Block("removed", 30, 60),
                    Block("meeting", 120, 150),
                ),
                hours = DayHours(0, 600, 20),
            )
        val active = setOf("old", "meeting")
        assertEquals(1540, PlanWindow(next = next).until(hours, active))
        assertEquals(hours.until, PlanWindow(next = next).until(hours, emptySet()))
        val busy = next.copy(busy = listOf(Window(180, 240), Window(60, 90)))
        val window = PlanWindow(next = busy)
        assertEquals(1500, window.until(hours, active))

        fun fill(minutes: Int) =
            day(task("late", PlanRule(minutes, true, fixed = 1320)), window = window).fill(hours, 0)
        assertEquals(1500, (fill(180) as DayFill.Ready).plan.blocks.single().end)
        assertEquals(DayFill.Conflict(1), fill(181))
    }

    @Test
    fun overnightBusyTimeFromPreviousDayIsNotDoubleBooked() {
        val previous = Schedule(yesterday, emptyList(), busy = listOf(Window(1320, 1500)))
        val window = PlanWindow(previous)
        fun fill(start: Int) =
            day(task("a", PlanRule(required = true, fixed = start)), window = window)
                .fill(DayHours(0, 180, 0), 0)
        assertEquals(DayFill.Conflict(1), fill(59))
        assertEquals(60, (fill(60) as DayFill.Ready).plan.blocks.single().start)
    }

    @Test
    fun oneOffNightShiftReservesItsPauseAndAllowsAFollowingTaskAfterwards() {
        val shift = task("shift", PlanRule(480, true, fixed = 1320, pause = 30))
        val previous = Schedule(yesterday, listOf(Block(shift.id, 1320, 1800)), hours = night)
        val window = PlanWindow(previous)
        val assignments = mapOf(shift.id to yesterday)
        fun fill(start: Int, after: String?) =
            day(
                    shift,
                    task("a", PlanRule(required = true, fixed = start, after = after)),
                    window = window,
                    assignments = assignments,
                )
                .fill(DayHours(0, 540, 5), 0)
        assertEquals(DayFill.Conflict(1), fill(389, null))
        assertEquals(DayFill.Conflict(1), fill(389, shift.id))
        val ready = fill(390, shift.id) as DayFill.Ready
        assertEquals(listOf(Block("a", 390, 420, true)), ready.plan.blocks)
    }

    @Test
    fun aOneOffPlacementOnAnotherDayReservesItAndOnlyEarlierWorkSatisfiesAfter() {
        val first = task("first")
        val second = task("second", PlanRule(required = true, after = first.id))
        fun assigned(on: LocalDate) = day(first, second, assignments = mapOf(first.id to on))
        val before = assigned(yesterday)
        assertEquals(listOf(second), before.tasks)
        val ready = before.fill(daytime, 0) as DayFill.Ready
        assertEquals(second.id, ready.plan.blocks.single().id)
        val later = assigned(tomorrow)
        assertEquals(listOf(second), later.tasks)
        assertEquals(DayFill.Conflict(1), later.fill(daytime, 0))
        val here = assigned(date).fill(daytime, 0) as DayFill.Ready
        assertEquals(listOf(first.id, second.id), here.plan.blocks.map { it.id })
    }

    @Test
    fun futureRecurrencesRespectWeekdaysShortMonthsAndStartDates() {
        val daily = task("daily").copy(date = yesterday, repeat = TaskRepeat.Daily)
        val weekly =
            task("weekly")
                .copy(
                    date = date.minusWeeks(1),
                    repeat = TaskRepeat.Weekly(setOf(DayOfWeek.TUESDAY)),
                )
        val monthly =
            task("monthly").copy(date = date.withDayOfYear(31), repeat = TaskRepeat.Monthly(31))
        val yearly =
            task("yearly").copy(date = date.minusYears(4), repeat = TaskRepeat.Yearly(2, 29))
        val later = task("later").copy(date = tomorrow, repeat = TaskRepeat.Daily)
        val overdue = task("overdue").copy(date = yesterday)
        val permanent = task("always").copy(permanent = true)
        fun on(selected: LocalDate) =
            day(daily, weekly, monthly, yearly, later, overdue, permanent, selected = selected)
                .tasks
        assertEquals(listOf(daily, weekly, monthly, yearly, overdue, permanent), on(date))
        assertEquals(listOf(daily, later, overdue, permanent), on(tomorrow))
        assertEquals(
            listOf(daily, monthly, yearly, later, overdue, permanent),
            on(date.plusYears(1)),
        )
    }

    @Test
    fun futureRepeatHonoursTheDeadlineWithoutChangingTheOriginalReminder() {
        val daily =
            task("daily", PlanRule(30, true, fixed = 510))
                .copy(
                    date = yesterday,
                    time = LocalTime.of(9, 0),
                    repeat = TaskRepeat.Daily,
                    reminder = 15,
                )
        val ready = day(daily).fill(daytime, 0) as DayFill.Ready
        assertEquals(540, ready.plan.blocks.single().end)
        val late = daily.copy(plan = PlanRule(30, true, fixed = 511))
        assertEquals(DayFill.Conflict(1), day(late).fill(daytime, 0))
        assertEquals(daily.copy(date = date), daily.onPlanningDate(date))
        assertEquals(yesterday, daily.date)
        assertEquals(15, daily.reminder)
    }

    @Test
    fun completedArchivedAndMarkedTasksAreSkippedButCompletionsSatisfyAfter() {
        val closed = task("closed").copy(done = true)
        val marked = task("marked").copy(permanent = true)
        val archived = task("archived").copy(archived = true)
        val done = setOf(marked.id)
        assertEquals(DayFill.Empty, day(closed, marked, archived, done = done).fill(daytime, 0))
        val a = task("a", PlanRule(required = true, after = closed.id))
        val b = task("b", PlanRule(required = true, after = marked.id))
        val input = day(closed, marked, archived, a, b, done = done)
        assertEquals(listOf(a, b), input.tasks)
        val ready = input.fill(daytime, 0) as DayFill.Ready
        assertEquals(setOf(a.id, b.id), ready.plan.blocks.map { it.id }.toSet())
    }
}
