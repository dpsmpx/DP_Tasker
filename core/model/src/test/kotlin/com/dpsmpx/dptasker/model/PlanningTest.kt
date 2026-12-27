package com.dpsmpx.dptasker.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlanningTest {
    private val saturday = LocalDate.of(2026, 12, 26)
    private fun parse(text: String) = QuickAdd.parse(text, saturday, LocalTime.of(10, 0), defaultToday = true)

    @Test
    fun weekdaysRepeat() {
        val quick = parse("зарядка по понедельникам и средам в 8")
        assertEquals("зарядка", quick.title)
        assertEquals(TaskRepeat.Weekly(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)), quick.repeat)
        assertEquals(LocalDate.of(2026, 12, 28), quick.date)
        assertEquals(LocalTime.of(8, 0), quick.time)
    }

    @Test
    fun monthlyWithGoal() {
        val quick = parse("оплатить интернет каждый месяц #дом")
        assertEquals("оплатить интернет", quick.title)
        assertEquals("дом", quick.tag)
        assertEquals(saturday, quick.date)
    }

    @Test
    fun calendarRepeats() {
        val weekly = Task("a", "x", date = saturday, repeat = TaskRepeat.Weekly(setOf(DayOfWeek.SATURDAY)))
        assertEquals(true, weekly.occursOn(saturday.plusWeeks(3)))
        assertEquals(false, weekly.occursOn(saturday.plusDays(1)))
        assertEquals(false, weekly.occursOn(saturday.minusWeeks(1)))
        val monthly = Task("b", "y", date = LocalDate.of(2027, 1, 31), repeat = TaskRepeat.Monthly(31))
        assertEquals(true, monthly.occursOn(LocalDate.of(2027, 2, 28)))
    }

    @Test
    fun goalPace() {
        assertEquals(3, weeklyPace(12, 28))
        assertEquals(2, weeklyPace(2, 1))
        assertNull(weeklyPace(0, 10))
    }

    @Test
    fun missedRepeatStillReminds() {
        val zone = java.time.ZoneId.of("UTC")
        val task = Task("a", "x", date = saturday.minusDays(5), time = LocalTime.of(9, 0), repeat = TaskRepeat.Daily, reminder = 0)
        val now = saturday.atTime(10, 0).atZone(zone).toInstant()
        assertEquals(saturday.plusDays(1).atTime(9, 0).atZone(zone).toInstant(), TaskRules.upcomingReminder(task, zone, now))
    }

    @Test
    fun settingsGoToBackup() {
        val backup = TaskBackup(settings = mapOf("theme" to "2"))
        assertEquals(backup, TaskBackupFormat.decode(TaskBackupFormat.encode(backup, java.time.Instant.EPOCH)))
    }
}
