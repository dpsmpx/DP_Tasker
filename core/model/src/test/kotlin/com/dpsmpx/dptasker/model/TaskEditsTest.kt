package com.dpsmpx.dptasker.model

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class TaskEditsTest {
    private val today = LocalDate.of(2026, 1, 31)
    private val initial = Task("a", "task", date = today, eventId = 123, inCalendar = true)

    @Test
    fun notesKeepExternalCompletionAndCalendarId() {
        val current = TaskRules.complete(initial, today, 1000).copy(completionId = "mark", eventId = 321)
        assertEquals(current.copy(note = "note"), current.mergeEdit(initial, initial.copy(note = "note")))
    }

    @Test
    fun shortMonthsKeepOriginalAnchor() {
        val monthly = initial.copy(repeat = TaskRepeat.Monthly(31))
        val feb = TaskRules.complete(monthly, today, 1000).copy(eventId = 321)
        val edited = feb.mergeEdit(monthly, monthly.copy(title = "new"))
        assertEquals(feb.copy(title = "new"), edited)
        assertEquals(LocalDate.of(2026, 3, 31), TaskRules.complete(edited, feb.date!!, 2000).date)
        assertEquals(TaskRepeat.Monthly(17), feb.mergeEdit(feb, feb.copy(date = today.withDayOfMonth(17))).repeat)
        val leap = initial.copy(date = LocalDate.of(2025, 2, 28), repeat = TaskRepeat.Yearly(2, 29))
        val renamed = leap.mergeEdit(leap, leap.copy(title = "new"))
        assertEquals(LocalDate.of(2028, 2, 29), TaskRules.next(renamed.repeat, leap.date!!, LocalDate.of(2027, 3, 1)))
    }

    @Test
    fun concurrentDueDatesNeedReview() {
        val updated = initial.copy(date = today.plusDays(2))
        assertThrows(IllegalStateException::class.java) {
            updated.mergeEdit(initial, initial.copy(date = today.plusDays(1)))
        }
    }
}
