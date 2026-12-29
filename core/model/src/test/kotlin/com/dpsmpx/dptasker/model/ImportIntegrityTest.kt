package com.dpsmpx.dptasker.model

import java.io.ByteArrayOutputStream
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ImportIntegrityTest {
    private val date = LocalDate.of(2026,1,1)
    private fun read(json: String) = Pydroid.read(json,date,ZoneOffset.UTC).backup
    private fun row(id: String, n: Int, seconds: Long) =
        """{"id":"$id","text":"Бег","history":{"$date":$n},"durations":{"$date":$seconds}}"""

    private fun day(n: Int, seconds: Long) =
        read("""{"version":"2.0","tasks":[${row("a",n,seconds)}]}""")

    private fun archive(n: Int, seconds: Long) =
        read("""{"version":"2.0","tasks":[],"completed_log":{"$date":{"Бег":$n}},"time_log":{"$date":{"Бег":$seconds}}}""")

    private fun apply(before: TaskBackup, delta: ImportChanges): TaskBackup {
        val updated = delta.updatedMarks.associateBy { it.id }
        return before.copy(
            tasks=before.tasks+delta.additions.tasks,
            marks=before.marks.map { updated[it.id] ?: it } + delta.additions.marks,
        )
    }

    @Test
    fun increasedDayTotalUpdatesOnce() {
        val before = day(1,60)
        val now = day(2,120)
        val delta = now.changesSince(before)
        assertEquals(1, delta.additions.marks.size)
        assertEquals(60L,delta.adjustments.single().previous.seconds)
        val after = apply(before, delta)
        assertEquals(now,after)
        assertTrue(now.changesSince(after).empty)
        val local = day(2,180)
        assertTrue(now.changesSince(local).empty)
        assertTrue(now.changesSince(local).ambiguous.isNotEmpty())
    }

    @Test
    fun archivedHistoryUsesOriginalTitleAndOnlyAddsResidual() {
        val imported = day(1,60)
        val renamed = imported.copy(tasks=imported.tasks.map { it.copy(title="Бег вечером") })
        assertTrue(archive(1,60).changesSince(renamed).empty)
        val full = archive(3,200)
        val delta = full.changesSince(renamed)
        assertEquals(2,delta.additions.marks.size)
        assertEquals(140L,delta.additions.marks.sumOf { it.seconds ?: 0L })
        assertTrue(full.changesSince(apply(renamed,delta)).empty)
    }

    @Test
    fun finalArchiveCorrectsTheExistingTotalWithoutAddingARow() {
        val before = day(2, 60)
        val full = archive(2,120)
        val delta = full.changesSince(before)
        assertTrue(delta.additions.marks.isEmpty())
        assertEquals(120L, delta.updatedMarks.single().seconds)
        val after = apply(before, delta)
        assertEquals(day(2,120), after)
        assertTrue(full.changesSince(after).empty)
    }

    @Test
    fun staleFileDoesNotDuplicateAGappedDay() {
        val latest = day(3,120)
        val afterDeletion = latest.copy(marks=latest.marks.filterIndexed { i,_ -> i != 1 })
        assertTrue(day(2,120).changesSince(afterDeletion).empty)
        assertEquals(1,latest.changesSince(afterDeletion).additions.marks.size)
    }

    @Test
    fun namesakesRequireConsent() {
        val before = read("""{"version":"2.0","tasks":[${row("a",1,60)},${row("b",1,40)}]}""")
        val full = archive(3,150)
        assertTrue(full.changesSince(before).ambiguous.isNotEmpty())
        assertTrue(full.changesSince(before).empty)
        val delta = full.changesSince(before, includeAmbiguous = true)
        assertEquals(50L,delta.additions.marks.single().seconds)
        assertTrue(full.changesSince(apply(before,delta),includeAmbiguous=true).empty)
    }

    @Test
    fun nativeBackupStreamsTwentyThousandEvents() {
        val history = (0L until 2000).joinToString(",") { "\"${date.minusDays(it)}\":10" }
        val original = read("""{"tasks":[{"id":"a","text":"Бег","history":{$history}}]}""")
        val out = ByteArrayOutputStream()
        TaskBackupFormat.write(original,Instant.EPOCH,out)
        assertTrue(out.size() > 4 * 1024 * 1024)
        val restored = TaskBackupFormat.read(out.toByteArray().inputStream())
        assertEquals(20000,restored.marks.size)
        assertEquals(original,restored)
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
