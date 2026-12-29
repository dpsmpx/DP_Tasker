package com.dpsmpx.dptasker.model

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class DayPlannerTest {
    private val today = LocalDate.of(2026, 1, 1)

    private fun task(id: String, p: PlanRule) = Task(id, id, date = today, plan = p)

    private val meeting = task("meet", PlanRule(30, required = true, fixed = 600))
    private val training =
        task("train", PlanRule(60, windows = listOf(Window(600, 660), Window(1080, 1140))))

    @Test
    fun previouslySavedPlanHasNoImplicitOverrides() {
        val legacy =
            """{"day":"2026-01-01","blocks":[{"id":"a","start":600,"end":630,"locked":true}]}"""
        assertEquals(emptySet<String>(), Schedule.decode(legacy).exceptions)
    }

    @Test
    fun repeatTransferOnlyAddsMissingData() {
        val raw =
            """{"version":"2.0","tasks":[{"id":"a","text":"Run","history":{"2026-01-01":2},"linked_goals":["g"],"linked_params":["m"]}],"goals":[{"id":"g","name":"Goal"}],"parameters":[{"id":"m","name":"Health"}],"time_log":{"2026-01-01":{"Run":180}}}"""
        val data = Pydroid.read(raw, today, ZoneOffset.UTC).backup
        assertEquals(180L, data.marks.sumOf { it.seconds ?: 0L })
        assertTrue(data.changesSince(data).empty)
        val old =
            data.copy(
                goalLinks = emptyList(),
                meters = listOf(data.meters.single().copy(taskIds = emptyList())),
                marks = data.marks.take(1),
            )
        val delta = data.changesSince(old)
        assertFalse(delta.empty)
        assertEquals(2, delta.links)
        assertTrue(delta.additions.tasks.isEmpty())
        assertEquals(1, delta.additions.marks.size)
    }

    @Test
    fun suggestsOneDayExceptionWithoutMovingOtherBlocks() {
        val limited = training.copy(plan = PlanRule(60, windows = listOf(Window(600, 660))))
        val draft =
            DayPlanner.arrange(
                listOf(meeting, limited),
                today,
                600,
                780,
                5,
                busy = listOf(Window(635, 660)),
            )
        assertTrue(draft.missing.getValue("train").contains("meet"))
        assertEquals(660, draft.alternatives.getValue("train").start)
        assertTrue(
            DayPlanner.arrange(
                    listOf(meeting, limited.copy(time = LocalTime.of(11, 0))),
                    today,
                    600,
                    780,
                )
                .alternatives
                .isEmpty()
        )
    }

    @Test
    fun suggestionsRespectLockedTimeAndDependencies() {
        val locked = task("lock", PlanRule(30))
        val plan = Schedule(today, listOf(Block("lock", 660, 690, true)))
        val option = task("a", PlanRule(55, after = "b", pause = 5))
        val tasks =
            listOf(locked, option, task("late", PlanRule(30)).copy(time = LocalTime.of(10, 15)))
        assertEquals(listOf(option), availableNow(tasks, setOf("b"), today, 600, plan))
        assertTrue(availableNow(tasks, setOf("b"), today, 601, plan).isEmpty())
        assertTrue(availableNow(tasks, emptySet(), today, 600, plan).isEmpty())
    }

    @Test
    fun resolvesAlternativesAndPreservesDeadline() {
        val tasks =
            listOf(
                meeting,
                training,
                task("report", PlanRule(90, true, after = "meet")).copy(time = LocalTime.of(15, 0)),
            )
        val draft = DayPlanner.arrange(tasks, today, 570, 1380, 5)
        assertTrue(draft.acceptable(tasks))
        assertEquals(3, draft.blocks.size)
        assertEquals(1080, draft.blocks.last().start)
        assertTrue(draft.blocks[1].end <= 900)
        assertTrue(draft.blocks.zipWithNext().all { (a, b) -> a.end + 5 <= b.start })
    }

    @Test
    fun optionalAndRequired() {
        val blocked = listOf(Window(1080, 1140))
        val tasks = listOf(meeting, training)
        val draft = DayPlanner.arrange(tasks, today, 570, 1380, busy = blocked)
        assertEquals(setOf("train"), draft.missing.keys)
        assertTrue(draft.acceptable(tasks))
        val mandatory = listOf(meeting, training.copy(plan = training.plan!!.copy(required = true)))
        assertFalse(
            DayPlanner.arrange(mandatory, today, 570, 1380, busy = blocked).acceptable(mandatory)
        )
    }

    @Test
    fun nightAndPinned() {
        val sleep = task("sleep", PlanRule(480, required = true, fixed = 1320))
        assertEquals(1800, DayPlanner.arrange(listOf(sleep), today, 360, 1800).blocks.single().end)
        val draft =
            DayPlanner.arrange(
                listOf(training),
                today,
                570,
                1380,
                pinned = listOf(Block("train", 1080, 1140, true)),
            )
        assertTrue(draft.blocks.single().locked)
        assertEquals(1080, draft.blocks.single().start)
    }

    @Test
    fun dependencyCycleAndMissingPredecessor() {
        val cycle = listOf(task("a", PlanRule(after = "b")), task("b", PlanRule(after = "a")))
        assertEquals(2, DayPlanner.arrange(cycle, today, 0, 1440).missing.size)
        assertEquals(1, DayPlanner.arrange(cycle.take(1), today, 0, 1440).missing.size)
        assertEquals(
            1,
            DayPlanner.arrange(cycle.take(1), today, 0, 1440, completed = setOf("b")).blocks.size,
        )
    }

    @Test
    fun scoresUseUniqueTasksAndExactBoundaries() {
        val m =
            Meter(
                "m",
                "Активность",
                6,
                0,
                10,
                30,
                90,
                today.toEpochDay(),
                listOf("meet", "train", "other"),
            )
        assertEquals(6, m.score(DayCount(0, 0)))
        assertEquals(5, m.score(DayCount(2, 10)))
        assertEquals(6, m.score(DayCount(3, 10)))
        assertEquals(7, m.score(DayCount(9, 10)))
        assertEquals(10, m.copy(base = 10).score(DayCount(1, 1)))
        val tasks =
            listOf(
                meeting.copy(archived = true),
                training,
                meeting.copy(id = "other", date = today.plusDays(1)),
            )
        val marks = List(3) { TaskMark("id$it", "meet", 0, date = today) }
        assertEquals(DayCount(1, 2), dailyCount(m.taskIds, tasks, marks, today))
    }

    @Test
    fun backupRoundTrip() {
        val data =
            TaskBackup(
                tasks = listOf(meeting, training.copy(archived = true)),
                marks = listOf(TaskMark("a", "meet", 5, 15, 30, "Test", today)),
                goals =
                    listOf(GoalBackup("goal", "Test", daily = true), GoalBackup("goal2", "Test 2")),
                goalLinks = listOf(GoalLinkBackup("meet", "goal"), GoalLinkBackup("meet", "goal2")),
                meters =
                    listOf(
                        Meter(
                            "m",
                            "Test",
                            6,
                            0,
                            10,
                            30,
                            90,
                            today.toEpochDay(),
                            listOf("meet", "train"),
                        )
                    ),
                schedule =
                    Schedule(
                        today,
                        listOf(Block("meet", 600, 630, true)),
                        exceptions = setOf("meet"),
                    ),
            )
        assertEquals(data, TaskBackupFormat.decode(TaskBackupFormat.encode(data, Instant.EPOCH)))
    }

    @Test
    fun legacyFileDoesNotDuplicateHistory() {
        val json =
            """{"version":"1.0","tasks":[{"text":"Бег","history":{"2026-01-01":2},
            "durations":{"2026-01-01":90},"linked_goals":["x","y"],"linked_params":["p"]}],
            "goals":[{"id":"x","name":"A"},{"id":"y","name":"B"}],"parameters":[{"id":"p","name":"C"}],
            "completed_log":{"2026-01-01":["Бег","Бег","Бег","Сон"]},
            "time_log":{"2026-01-01":{"Бег":100,"Сон":400}}}"""
        val data = Pydroid.read(json, today, ZoneOffset.UTC).backup
        assertEquals(4, data.marks.size)
        assertEquals(500L, data.marks.sumOf { it.seconds ?: 0L })
        assertEquals(2, data.tasks.count { it.archived })
        assertEquals(2, data.goalLinks.size)
        assertEquals(1, data.meters.single().taskIds.size)
        assertEquals(data, Pydroid.read(json, today, ZoneOffset.UTC).backup)
    }

    @Test
    fun rejectsDuplicateIds() {
        assertThrows(IllegalArgumentException::class.java) {
            Pydroid.read(
                """{"tasks":[{"text":"A","id":"a"},{"text":"B","id":"a"}]}""",
                today,
                ZoneOffset.UTC,
            )
        }
    }

    @Test
    fun scheduleRemembersBusyAndExcluded() {
        val plan =
            Schedule(
                today,
                listOf(Block("a", 600, 630)),
                listOf(Window(650, 690)),
                setOf("b"),
                DayHours(360, 300, 10),
            )
        assertEquals(plan, Schedule.decode(plan.encode()))
        assertThrows(IllegalArgumentException::class.java) {
            plan.copy(blocks = plan.blocks + Block("b", 620, 640))
        }
        assertThrows(IllegalArgumentException::class.java) {
            plan.copy(blocks = plan.blocks + Block("a", 630, 640))
        }
    }

    @Test
    fun limitedSearchDoesNotClaimImpossible() {
        val draft = DayPlanner.arrange(listOf(meeting), today, 0, 1440, limit = 1)
        assertTrue(draft.limited)
        assertFalse(draft.acceptable(listOf(meeting)))
    }

    @Test
    fun midnightWithPauseAndBackup() {
        val midnight = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val first = TimeParts().append(midnight - 5000, 12500, ZoneOffset.UTC)
        val both = TimeParts.decode(first.encode()).append(midnight + 2500, 4000, ZoneOffset.UTC)
        assertEquals(mapOf(today.minusDays(1) to 14L, today to 2L), both.seconds())
        val mark = TaskMark("night", "train", midnight + 2500, 16, 30, "Test", today, both)
        val data = TaskBackup(tasks = listOf(training), marks = listOf(mark))
        val restored = TaskBackupFormat.decode(TaskBackupFormat.encode(data, Instant.EPOCH))
        assertEquals(data, restored)
        assertEquals(today, restored.marks.single().day())
    }

    @Test
    fun daylightSavingIsNotAlwaysTwentyFourHours() {
        val zone = ZoneId.of("Europe/Berlin")
        val date = LocalDate.of(2026, 3, 29)
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val parts = TimeParts().append(end, 24 * 3600000L, zone)
        assertEquals(mapOf(date.minusDays(1) to 3600L, date to 23 * 3600L), parts.seconds())
    }

    @Test
    fun transferV2KeepsDailyTotalsAndBase() {
        val json =
            """{"version":"2.0","tasks":[{"id":"a","text":"Чтение","history":{"2026-01-01":2},
            "durations":{"2026-01-01":100},"linked_params":["m"]}],
            "parameters":[{"id":"m","name":"Фокус","current_value":8,"day_start_value":7,
            "thresholds":{"up":0.95,"down":0.25}}],
            "meta":{"last_day":"2026-01-01"},"completed_log":{"2026-01-01":{"Чтение":2}},
            "time_log":{"2026-01-01":{"Чтение":100}}}"""
        val data = Pydroid.read(json, today, ZoneOffset.UTC).backup
        assertEquals(2, data.marks.size)
        assertEquals(100L, data.marks.sumOf { it.seconds ?: 0L })
        val meter = data.meters.single()
        assertEquals(7, meter.base)
        assertEquals(95, meter.high)
        assertEquals(8, meter.score(dailyCount(meter.taskIds, data.tasks, data.marks, today)))
        assertEquals(
            8,
            Pydroid.read(json, today.plusDays(1), ZoneOffset.UTC).backup.meters.single().base,
        )
    }

    @Test
    fun previousPlanIsOnlyAPreference() {
        val tasks = listOf(task("a", PlanRule(minutes = 30)))
        val old = listOf(Block("a", 900, 930))
        assertEquals(old, DayPlanner.arrange(tasks, today, 600, 1080, previous = old).blocks)
        val changed =
            DayPlanner.arrange(
                tasks,
                today,
                600,
                1080,
                busy = listOf(Window(900, 930)),
                previous = old,
            )
        assertEquals(600, changed.blocks.single().start)
    }
}
