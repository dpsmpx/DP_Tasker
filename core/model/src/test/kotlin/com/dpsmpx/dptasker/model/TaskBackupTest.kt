package com.dpsmpx.dptasker.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class TaskBackupTest {
    @Test
    fun roundTrip() {
        val backup = TaskBackup(
            listOf(Task("a", "Купить", date = LocalDate.of(2026, 12, 31), time = LocalTime.of(9, 5), repeat = TaskRepeat.Daily, urgency = TaskLevel.HIGH)),
            listOf(TaskMark("m", "a", 5L)),
        )
        assertEquals(backup, TaskBackupFormat.decode(TaskBackupFormat.encode(backup, Instant.EPOCH)))
    }

    @Test
    fun readsDpClockExport() {
        val text = """{"app":"DP_Clock","format":2,"alarms":[{"x":1}],"tasks":[{"id":"a","title":"Полить","permanent":true}],"taskMarks":[{"id":"m","taskId":"a","at":7}]}"""
        val read = TaskBackupFormat.decode(text)
        assertEquals("Полить", read.tasks.single().title)
        assertEquals(7L, read.marks.single().at)
    }
}
