package com.dpsmpx.dptasker.model

import java.time.*
import kotlin.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PlanPeriodTest {
    private val first = LocalDate.of(2028, 2, 28)
    private val hours = DayHours(480, 1080, 0)
    private val daily =
        Task(
            "daily",
            "Повтор",
            date = first,
            repeat = TaskRepeat.Daily,
            plan = PlanRule(required = true),
        )
    private val once = Task("once", "Один раз", plan = PlanRule(required = true))
    private val plans = mutableMapOf<LocalDate, Schedule>()

    // These callbacks are synchronous. No scheduler is needed in the pure Kotlin module.
    private fun <T> immediate(block: suspend () -> T): T {
        var answer: Result<T>? = null
        block.startCoroutine(
            object : Continuation<T> {
                override val context = EmptyCoroutineContext

                override fun resumeWith(result: Result<T>) {
                    answer = result
                }
            }
        )
        return requireNotNull(answer).getOrThrow()
    }

    private fun window(d: LocalDate) =
        PlanWindow(plans[d.minusDays(1)], plans[d], plans[d.plusDays(1)])

    private fun runDays(
        tasks: List<Task>,
        days: Long,
        start: LocalDate = first,
        marks: List<TaskMark> = emptyList(),
        booked: Map<String, LocalDate> = emptyMap(),
        stop: () -> Boolean = { false },
        busy: (LocalDate) -> List<Window> = { emptyList() },
        progress: (PeriodResult) -> Unit = {},
    ) = immediate {
        fillPeriod(
            start,
            start.plusDays(days - 1),
            tasks,
            marks,
            booked,
            hours,
            load = { window(it) },
            save = { plan, expected ->
                assertEquals(window(plan.date), expected)
                assertNull(plans.put(plan.date, plan))
                true
            },
            now = { first.atTime(10, 0) },
            stopped = { stop() },
            busy = { busy(it) },
            progress = { progress(it) },
        )
    }

    @Test
    fun moreThanThreeYearsAndNoDuplicateSingleTask() {
        val result = runDays(listOf(once, daily), 1100)
        assertEquals(1100L, result.saved)
        assertEquals(1100L, result.processed)
        assertEquals(1100, plans.size)
        assertEquals(600, plans.getValue(first).blocks.first().start)
        assertEquals(480, plans.getValue(first.plusDays(1)).blocks.first().start)
        assertEquals(first.plusDays(1099), plans.keys.max())
        assertEquals(1, plans.values.sumOf { it.blocks.count { b -> b.id == once.id } })
        assertEquals(1100, plans.values.sumOf { it.blocks.count { b -> b.id == daily.id } })
    }

    @Test
    fun arbitraryFarDateAndLeapDayAreInclusive() {
        val leap = daily.copy(repeat = TaskRepeat.Yearly(2, 29))
        val r = runDays(listOf(leap), 3)
        assertEquals(1L, r.saved)
        assertEquals(2L, r.empty)
        assertTrue(plans.containsKey(LocalDate.of(2028, 2, 29)))
        val end = LocalDate.of(9999, 12, 31)
        assertEquals(1L, runDays(listOf(once.copy(date = end)), 2, end.minusDays(1)).saved)
        assertEquals(2, plans.size)
        assertEquals(end, plans[end]?.date)
    }

    @Test
    fun stopAndResumeLeaveAcceptedDaysIntact() {
        var stop = false
        val tasks = listOf(once, daily)
        val a = runDays(tasks, 100, stop = { stop }, progress = { stop = it.saved == 8L })
        assertEquals(8L, a.processed)
        val before = plans.toMap()
        val b = runDays(tasks, 100)
        assertEquals(92L, b.saved)
        assertEquals(8L, b.existing)
        for ((date, plan) in before) assertSame(plan, plans[date])
        assertEquals(listOf(daily.id), plans.getValue(first.plusDays(8)).blocks.map { it.id })
    }

    @Test
    fun leavesMarkedOrBlockedDatesEmptyAndPreservesAUserPlan() {
        val locked = Schedule(first, emptyList(), busy = listOf(Window(0, 40)))
        plans[first] = locked
        val done = TaskMark("m", daily.id, 0, date = first.plusDays(1))
        val blocked = first.plusDays(2)
        val r =
            runDays(
                listOf(daily),
                4,
                marks = listOf(done),
                busy = {
                    assertNotEquals(first, it)
                    if (it == blocked) listOf(Window(0, 1440)) else emptyList()
                },
            )
        assertSame(locked, plans[first])
        assertEquals(PeriodResult(1, 1, 1, 1, 0, blocked), r)
        assertFalse(plans.containsKey(blocked))
        assertFalse(plans.containsKey(first.plusDays(1)))
    }

    @Test
    fun futureReservationsAndMovedDueDatesAreRespected() {
        val later = first.plusDays(2)
        assertEquals(2L, runDays(listOf(once), 2, booked = mapOf(once.id to later)).empty)
        plans[first] = Schedule(first, listOf(Block(once.id, 600, 630)))
        val moved = once.copy(date = later)
        val result = runDays(listOf(moved), 6, booked = mapOf(once.id to first))
        assertEquals(1L, result.saved)
        assertEquals(once.id, plans.getValue(later).blocks.single().id)
        assertEquals(2, plans.size)
    }

    @Test
    fun cannotOverwriteConcurrentlyChangedPlans() {
        var calls = 0
        val r = immediate {
            fillPeriod(
                first,
                first.plusDays(20),
                listOf(daily),
                emptyList(),
                emptyMap(),
                hours,
                load = { window(it) },
                save = { _, _ ->
                    calls++
                    false
                },
                now = { first.atStartOfDay() },
            )
        }
        assertTrue(r.changed)
        assertEquals(1, calls)
        assertEquals(0L, r.saved)
    }

    @Test
    fun preserveLegacyOvernightRemainderAcrossEdit() {
        val morning = Block("a", 0, 360, true, first.minusDays(1).atTime(22, 0))
        val old = Schedule(first, listOf(morning))
        val draft = Schedule(first, listOf(Block("new", 400, 440)))
        val stored = draft.forStorage(PlanWindow(current = old))
        assertEquals(morning, stored.blocks.first())
        assertEquals(2, stored.blocks.size)
        assertEquals(stored, Schedule.decode(stored.encode()))
    }

    @Test
    fun aCalendarMeetingAfterMidnightBlocksAnOvernightPlan() {
        val work = once.copy(plan = PlanRule(180, true, fixed = 1380))
        val d =
            planningDay(first, PlanWindow(), listOf(work), emptySet(), emptySet(), 0, emptyMap())
        val calendar = listOf(Window(1500, 1560))
        assertEquals(DayFill.Conflict(1), d.fill(DayHours(1200, 240, 0), 0, calendar))
        val next =
            planningDay(
                first.plusDays(1),
                PlanWindow(previous = Schedule(first, emptyList(), calendar)),
                listOf(work),
                emptySet(),
                emptySet(),
                0,
                emptyMap(),
            )
        assertEquals(listOf(Window(60, 120)), next.obstacles(emptyList(), 0))
    }
}
