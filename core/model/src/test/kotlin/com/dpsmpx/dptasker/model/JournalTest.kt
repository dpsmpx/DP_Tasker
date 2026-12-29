package com.dpsmpx.dptasker.model

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class JournalTest {
    private val today = LocalDate.of(2026, 12, 28)
    private val midnight = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val timed =
        TaskMark(
            "night",
            "x",
            midnight + 60_000,
            180,
            5,
            "Чтение",
            today,
            TimeParts(mapOf(today.minusDays(1) to 120_000L, today to 60_000L)),
        )

    @Test
    fun splitTimeIsNotTwoCompletions() {
        val report = journalReport(listOf(timed), null, today, true)
        assertEquals(1, report.completed)
        assertEquals(180L, report.totalSeconds)
        assertEquals(60L, report.days.getValue(today).single().seconds)
        assertEquals(timed, report.days.getValue(today.minusDays(1)).single().mark)
        assertEquals(
            120L,
            journalReport(listOf(timed), null, today.minusDays(1), true).totalSeconds,
        )
        val day = journalReport(listOf(timed), today, today, true)
        assertEquals(60L, day.totalSeconds)
        assertEquals(180L, day.actualSeconds)
        assertEquals(300L, day.plannedSeconds)
    }

    @Test
    fun aggregatesAndUntimedAreNotIndividualEstimates() {
        val marks =
            listOf(
                timed,
                TaskMark("pyd-archive", "y", midnight, 200, 30, date = today),
                TaskMark("no-duration", "z", midnight, planned = 10, date = today),
                TaskMark("no-plan", "z", midnight, seconds = 15, date = today),
            )
        val report = journalReport(marks, today, today, false)
        assertEquals(4, report.completed)
        assertEquals(2, report.measured)
        assertEquals(1, report.compared)
        assertEquals(275L, report.totalSeconds)
        assertEquals(4, report.days.getValue(today).size)
    }

    @Test
    fun correctionsKeepIdentityAndRejectFuture() {
        val now = midnight + 120_000
        val later = timed.corrected(now, 180, now, ZoneOffset.UTC)
        assertEquals(timed.byDay, later.byDay)
        val changed = later.corrected(midnight - 1000, 90, now, ZoneOffset.UTC)
        assertEquals(today.minusDays(1), changed.date)
        assertEquals("night", changed.id)
        assertEquals("Чтение", changed.title)
        assertEquals(5, changed.planned)
        assertNull(changed.byDay)
        assertThrows(IllegalArgumentException::class.java) {
            timed.corrected(now + 1, 60, now, ZoneOffset.UTC)
        }
        assertThrows(IllegalArgumentException::class.java) {
            timed.corrected(now, -1, now, ZoneOffset.UTC)
        }
        assertThrows(IllegalArgumentException::class.java) {
            timed.copy(id = "pyd-x").corrected(now, 60, now, ZoneOffset.UTC)
        }
    }

    @Test
    fun agendaMergesUndatedAndPermanentOnlyWhenPlanned() {
        val plain = Task("a", "Разовое", date = today, time = LocalTime.NOON)
        val fixed = Task("b", "Постоянное", permanent = true, plan = PlanRule())
        val floating = Task("c", "Без даты", plan = PlanRule())
        val late = plain.copy(id = "d", date = today.minusDays(1))
        val tasks = listOf(plain, fixed, floating, late)
        val schedule = Schedule(today, listOf(Block("b", 400, 430), Block("c", 780, 810)))
        assertEquals(
            listOf(late, fixed, plain, floating),
            agenda(tasks, schedule, today, emptySet()).tasks,
        )
        assertEquals(listOf(late, plain), agenda(tasks, schedule, today, setOf("b", "c")).tasks)
        assertEquals(
            listOf(late, plain),
            agenda(tasks, schedule, today.plusDays(1), emptySet()).tasks,
        )
        assertTrue(agenda(tasks, null, today, emptySet()).blocks.isEmpty())
    }

    @Test
    fun stalePlanDoesNotReviveTasks() {
        val t = Task("a", "a", plan = PlanRule())
        val schedule = Schedule(today, listOf(Block("a", 400, 430)))
        for (task in
            listOf(
                t.copy(date = today.plusDays(1)),
                t.copy(done = true),
                t.copy(archived = true),
                t.copy(plan = null),
            )) {
            val result = agenda(listOf(task), schedule, today, emptySet())
            assertTrue(result.tasks.isEmpty())
            assertTrue(result.blocks.isEmpty())
        }
    }
}
