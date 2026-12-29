package com.dpsmpx.dptasker.model

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ScheduleAuditTest {
    private val monday = LocalDate.of(2026, 1, 5)
    private val tuesday = monday.plusDays(1)

    @Test
    fun matchIndependentEnumerationOfThreeHourlyWindows() {
        val windows =
            (480..600 step 60).flatMap { first ->
                (first + 60..660 step 60).map { last -> Window(first, last) }
            }
        // Three 60-minute tasks must fill all three hours. Enumerating all six
        // permutations is an independent feasibility check for this exact instance.
        val starts = setOf(480, 540, 600)
        fun feasible(todo: List<Window>, left: Set<Int>): Boolean {
            if (todo.isEmpty()) return true
            val window = todo.first()
            return left.any {
                it >= window.start && it + 60 <= window.end && feasible(todo.drop(1), left - it)
            }
        }
        var count = 0
        for (a in windows) for (b in windows) for (c in windows) {
            val selection = listOf(a, b, c)
            val tasks =
                selection.mapIndexed { i, w ->
                    Task(i.toString(), "Task $i", plan = PlanRule(60, true, windows = listOf(w)))
                }
            val valid = feasible(selection, starts)
            if (valid) count++
            for (limit in listOf(12000, 60000)) {
                val draft = DayPlanner.arrange(tasks, monday, 480, 660, limit = limit)
                assertFalse(draft.limited)
                assertEquals(selection.toString(), valid, draft.acceptable(tasks))
                if (valid) {
                    assertEquals(starts, draft.blocks.map { it.start }.toSet())
                    for (b1 in draft.blocks) {
                        val allowed = selection[b1.id.toInt()]
                        assertTrue(b1.start >= allowed.start && b1.end <= allowed.end)
                    }
                }
            }
        }
        assertEquals(142, count)
    }

    @Test
    fun carryRetainsIdentityAndExpiresAtEndEvenAfterSavingANewDay() {
        val sleep =
            Task(
                "sleep",
                "Сон",
                permanent = true,
                plan = PlanRule(480, required = true, fixed = 1320),
            )
        val tasks = listOf(sleep)
        val night = Schedule(monday, listOf(Block("sleep", 1320, 1800, true)))
        val beforeMidnight = agenda(tasks, night, monday, emptySet(), 1439)
        assertEquals(1320, beforeMidnight.blocks.getValue("sleep").start)
        val carry = night.blocksOn(tuesday, 0)
        assertEquals(Block("sleep", 0, 360, true, monday.atTime(22, 0)), carry.single())
        val saved = Schedule.decode(Schedule(tuesday, carry).encode())
        for (plan in listOf(night, saved)) {
            for (minute in listOf(0, 1, 359)) {
                val result = agenda(tasks, plan, tuesday, emptySet(), minute)
                assertEquals(tasks, result.tasks)
                assertEquals(carry.single(), result.blocks.getValue("sleep"))
            }
            assertTrue(agenda(tasks, plan, tuesday, emptySet(), 360).tasks.isEmpty())
            assertTrue(agenda(tasks, plan, tuesday, setOf("sleep"), 1).tasks.isEmpty())
            assertTrue(agenda(tasks, plan, tuesday, emptySet(), 1, setOf("sleep")).tasks.isEmpty())
            assertTrue(agenda(emptyList(), plan, tuesday, emptySet(), 1).blocks.isEmpty())
            assertTrue(availableNow(tasks + Task("x", "x"), emptySet(), tuesday, 1, plan).isEmpty())
        }
        assertTrue(saved.blocksOn(tuesday.plusDays(1), 0).isEmpty())
    }

    @Test
    fun previousDayCanIncludeSlotsThatOnlyStartAfterMidnight() {
        val night = Schedule(monday, listOf(Block("x", 1470, 1530)))
        val outstanding = night.blocksOn(tuesday, 15)
        assertEquals(Block("x", 30, 90, true, tuesday.atTime(0, 30)), outstanding.single())
        assertTrue(night.blocksOn(tuesday, 90).isEmpty())
    }

    @Test
    fun deletionCleansPinsAndLocksAreIgnoredForMissingTasks() {
        val t = Task("a", "A", plan = PlanRule(15))
        val gone = Task("b", "B", plan = PlanRule(60))
        val plan =
            Schedule(
                monday,
                listOf(Block("b", 600, 660, true)),
                excluded = setOf("x"),
                exceptions = setOf("b"),
            )
        assertTrue(availableNow(listOf(t, gone), emptySet(), monday, 615, plan).isEmpty())
        assertEquals(listOf(t), availableNow(listOf(t), emptySet(), monday, 615, plan))
        assertEquals(
            listOf(t),
            availableNow(listOf(t, gone.copy(archived = true)), emptySet(), monday, 615, plan),
        )
        assertEquals(Schedule(monday, emptyList()), plan.withoutTasks(setOf("x", "b")))
    }

    @Test
    fun overdueRepeatsFollowCalendarAndCompletedOnesStillCount() {
        val weekly =
            Task(
                "weekly",
                "weekly",
                date = monday,
                repeat = TaskRepeat.Weekly(setOf(DayOfWeek.MONDAY)),
            )
        val fallback = weekly.copy(id = "fallback", repeat = TaskRepeat.Weekly(emptySet()))
        for (t in listOf(weekly, fallback)) {
            val ids = listOf(t.id)
            assertFalse(t.occursOn(tuesday))
            assertTrue(t.occursOn(monday.plusWeeks(1)))
            assertEquals(DayCount(0, 0), dailyCount(ids, listOf(t), emptyList(), tuesday))
            assertEquals(
                DayCount(0, 1),
                dailyCount(ids, listOf(t), emptyList(), monday.plusWeeks(1)),
            )
            val mark = TaskMark("m", t.id, 0L, date = tuesday)
            val next = t.copy(date = monday.plusWeeks(1))
            assertEquals(DayCount(1, 1), dailyCount(ids, listOf(next), listOf(mark), tuesday))
        }
        val linked =
            listOf(
                Task("once", "1", date = monday),
                Task("undated", "2"),
                Task("permanent", "3", permanent = true),
            )
        assertEquals(DayCount(0, 3), dailyCount(linked.map { it.id }, linked, emptyList(), tuesday))
    }

    @Test
    fun deepTreesCanBeDisplayedAndRemovedCompletely() {
        val tasks =
            (0..18).map { i ->
                Task("$i", "task", parentId = if (i == 0) null else (i - 1).toString())
            }
        val order = compareBy<Task> { it.id }
        assertTrue(TaskTree.canAddChild(tasks, "15"))
        assertFalse(TaskTree.canAddChild(tasks, "16"))
        assertFalse(TaskTree.canAddChild(tasks, "18"))
        assertEquals(tasks, TaskTree.flatten(tasks.reversed(), emptySet(), order).map { it.first })
        assertEquals(17, TaskTree.flatten(tasks, setOf("16"), order).size)
        assertEquals(tasks.drop(1).map { it.id }.toSet(), TaskTree.descendants(tasks, "0"))
        val cyclic = tasks.toMutableList().apply { set(0, first().copy(parentId = "18")) }
        assertEquals(19, TaskTree.flatten(cyclic, emptySet(), order).size)
        assertEquals(18, TaskTree.descendants(cyclic, "0").size)
        assertFalse(TaskTree.canAddChild(cyclic, "0"))
    }
}
