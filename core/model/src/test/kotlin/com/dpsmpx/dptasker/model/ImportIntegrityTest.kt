package com.dpsmpx.dptasker.model

import java.io.ByteArrayOutputStream
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ImportIntegrityTest {
    private val date = LocalDate.of(2026,1,1)
    private fun day(count: Int, seconds: Long): TaskBackup {
        val task = Task("a", "Тренировка на свежем воздухе", permanent = true)
        val marks = List(count) { i ->
            val day = date.minusDays(i / 10L)
            val at = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + i % 10
            TaskMark("completion-$i", task.id, at, seconds, 15, task.title, day)
        }
        return TaskBackup(tasks = listOf(task), marks = marks)
    }

    @Test
    fun nativeBackupStreamsTwentyThousandEvents() {
        val original = day(20_000, 900)
        val out = ByteArrayOutputStream()
        TaskBackupFormat.write(original,Instant.EPOCH,out)
        assertTrue(out.size() > 4 * 1024 * 1024)
        val restored = TaskBackupFormat.read(out.toByteArray().inputStream())
        assertEquals(20000,restored.marks.size)
        assertEquals(original,restored)
    }

    @Test
    fun sparsePlansSurviveExportAcrossMultipleYears() {
        val original = day(1, 180).copy(
            schedules = List(750) { index ->
                Schedule(
                    date.plusDays(index * 17L),
                    listOf(Block("a", 480, 540, locked = index % 2 == 0)),
                    busy = listOf(Window(610, 700)),
                    hours = DayHours(420, 1320, index % 30),
                    excluded = setOf("x"),
                )
            }
        )
        val text = TaskBackupFormat.encode(original, Instant.EPOCH)
        assertEquals(original, TaskBackupFormat.decode(text))
    }

    @Test
    fun readsSingleDayFromLegacyNativeBackups() {
        val plan = Schedule(date, listOf(Block("a", 1320, 1800, locked = true)))
        val file = Json.write(mapOf("app" to TaskBackupFormat.APP, "schedule" to plan.encode()))
        assertEquals(listOf(plan), TaskBackupFormat.decode(file).schedules)
        assertTrue(TaskBackupFormat.decode("""{"app":"DP_Tasker","schedule":null}""").schedules.isEmpty())
    }

    @Test
    fun duplicateAndMalformedPlansAreRejected() {
        val plan = Schedule(date, emptyList())
        val serialized = plan.encode()
        fun reject(plans: Any) {
            val file = Json.write(mapOf("app" to TaskBackupFormat.APP, "schedules" to plans))
            assertThrows(BackupException::class.java) { TaskBackupFormat.decode(file) }
        }
        reject(listOf(serialized, serialized))
        reject(listOf("not a plan"))
        reject(listOf(emptyMap<String, Any>()))
        reject(serialized)
        assertThrows(IllegalArgumentException::class.java) {
            TaskBackupFormat.encode(TaskBackup(schedules = listOf(plan, plan)), Instant.EPOCH)
        }
    }

    @Test
    fun legacyDailyTotalsRemainProtectedAfterRestoring() {
        val mark = TaskMark("pyd-archive", "a", 10L, 180, date = date)
        val backup = day(1, 120).copy(marks = listOf(mark))
        val restored = TaskBackupFormat.decode(TaskBackupFormat.encode(backup, Instant.EPOCH))
        assertEquals(backup, restored)
        assertTrue(restored.marks.single().imported)
        assertNull(historyStats(restored.marks).last)
    }

    @Test
    fun legacyAndCurrentCompletionIdentifiers() {
        val old = TaskBackupFormat.decode("""{"app":"DP_Tasker","tasks":[{"id":"a","title":"Бег"}]}""")
        assertNull(old.tasks.single().completionId)
        val current = old.copy(tasks=old.tasks.map { it.copy(done=true, doneAt=1L,completionId="m") },
            marks=listOf(TaskMark("m","a",1L)))
        assertEquals(current,TaskBackupFormat.decode(TaskBackupFormat.encode(current,Instant.EPOCH)))
    }

    @Test
    fun onlyOldBackupsInferAnUnambiguousCompletion() {
        val task = """{"id":"a","done":true,"doneAt":10}"""
        val mark = """{"id":"m","taskId":"a","at":10}"""
        val other = """{"id":"n","taskId":"a","at":10}"""
        fun decode(tasks: String, marks: String) = TaskBackupFormat.decode(
            """{"app":"DP_Tasker","taskMarks":[$marks],"tasks":[$tasks]}"""
        )
        assertEquals("m", decode(task,mark).tasks.single().completionId)
        assertNull(decode(task,"$mark,$other").tasks.single().completionId)
        val current = decode(task,mark)
        val explicit = current.copy(tasks=current.tasks.map { it.copy(completionId=null) })
        assertEquals(explicit, TaskBackupFormat.decode(TaskBackupFormat.encode(explicit,Instant.EPOCH)))
        assertThrows(BackupException::class.java) { decode("$task,$task",mark) }
        assertThrows(BackupException::class.java) { decode(task,"$mark,$mark") }
    }

    @Test
    fun rejectsInvalidGoalAndMeterValuesBeforeRestoring() {
        fun reject(row: String) {
            assertThrows(BackupException::class.java) {
                TaskBackupFormat.decode("""{"app":"DP_Tasker",$row}""")
            }
        }
        reject(""""goals":[{"id":"g","deadline":${Long.MAX_VALUE}}]""")
        reject(""""goals":[{"id":"g","progress":-1}]""")
        reject(""""goals":[{"id":"g","target":-1}]""")
        fun meter(day: Long, min: Int, low: Int) =
            """"meters":[{"id":"p","title":"Счёт","base":5,"min":$min,"max":10,"low":$low,"high":90,"day":$day,"tasks":[]}]"""
        reject(meter(Long.MIN_VALUE, 0, 30))
        reject(meter(0, 11, 30))
        reject(meter(0, 0, 91))
        val legacy = TaskBackupFormat.decode("""{"app":"DP_Tasker","goals":[{"id":"g","deadline":-1}]}""")
        assertEquals(-1L, legacy.goals.single().deadline)
        assertEquals(0, legacy.goals.single().progress)
    }

    @Test
    fun onlyVerifiedGenerationReplacesItsPredecessors() {
        val old = AutoBackupFiles.name(date)
        val next = AutoBackupFiles.generation(date)
        val names = listOf(old, next, AutoBackupFiles.name(date.minusDays(1)), "other.json")
        assertTrue(AutoBackupFiles.stale(names).isEmpty())
        assertEquals(listOf(old),AutoBackupFiles.stale(names,verified=next))
    }

    @Test
    fun staleAndTruncatedProviderDataAreNeverReportedAsSaved() {
        val backup=day(1,60)
        val out=ByteArrayOutputStream()
        TaskBackupFormat.writeVerified(backup,Instant.EPOCH,{out},{out.toByteArray().inputStream()})
        val snapshot = out.toByteArray()
        val exported = ByteArrayOutputStream()
        TaskBackupFormat.copyVerified(snapshot.inputStream(), {exported}, {exported.toByteArray().inputStream()})
        assertArrayEquals(snapshot, exported.toByteArray())
        assertThrows(IllegalStateException::class.java) {
            TaskBackupFormat.copyVerified(snapshot.inputStream(), {ByteArrayOutputStream()}, {TaskBackupFormat.encode(day(2,120),Instant.EPOCH).byteInputStream()})
        }
        assertThrows(IllegalStateException::class.java) {
            TaskBackupFormat.writeVerified(day(2,120),Instant.EPOCH,{ByteArrayOutputStream()},{out.toByteArray().inputStream()})
        }
        assertThrows(BackupException::class.java) {
            TaskBackupFormat.writeVerified(backup,Instant.EPOCH,{ByteArrayOutputStream()},{out.toByteArray().copyOf(32).inputStream()})
        }
    }

    @Test
    fun partialFilesAreRejected() {
        val file = TaskBackupFormat.encode(day(2,180),Instant.EPOCH)
        assertThrows(BackupException::class.java) {
            TaskBackupFormat.decode(file.take(file.length/2))
        }
    }
}
