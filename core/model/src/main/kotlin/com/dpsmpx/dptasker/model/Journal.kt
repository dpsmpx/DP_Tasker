package com.dpsmpx.dptasker.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class JournalEntry(val mark: TaskMark, val seconds: Long?)

data class JournalReport(
    val days: Map<LocalDate, List<JournalEntry>>,
    val totalSeconds: Long,
    val completed: Int,
    val measured: Int,
    val compared: Int,
    val plannedSeconds: Long,
    val actualSeconds: Long,
)

/**
 * Count completions on the finishing day. Allocate elapsed time to each calendar date. Legacy daily
 * aggregates contribute to elapsed time only, never individual comparisons.
 */
fun journalReport(
    marks: List<TaskMark>,
    first: LocalDate?,
    last: LocalDate,
    timed: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
): JournalReport {
    val days = sortedMapOf<LocalDate, MutableList<JournalEntry>>(reverseOrder())
    var total = 0L
    var completed = 0
    var measured = 0
    var compared = 0
    var planned = 0L
    var actual = 0L
    fun includes(day: LocalDate) = (first == null || day >= first) && day <= last
    for (mark in marks.asReversed()) {
        val day = mark.day(zone)
        val seconds = mark.seconds
        if (includes(day)) {
            completed++
            if (seconds != null && !mark.imported) {
                measured++
                if (mark.planned != null) {
                    compared++
                    planned += mark.planned * 60L
                    actual += seconds
                }
            }
            if (!timed) days.getOrPut(day) { mutableListOf() }.add(JournalEntry(mark, seconds))
        }
        if (seconds == null) continue
        val portions = mark.byDay?.seconds() ?: mapOf(day to seconds)
        for ((date, part) in portions) {
            if (!includes(date)) continue
            total += part
            if (timed) days.getOrPut(date) { mutableListOf() }.add(JournalEntry(mark, part))
        }
    }
    return JournalReport(days, total, completed, measured, compared, planned, actual)
}

val TaskMark.imported: Boolean
    get() = id.startsWith("pyd-")

/** Manual duration is an aggregate for the chosen day. Keep original segments on a no-op. */
fun TaskMark.corrected(atMillis: Long, elapsed: Long?, now: Long, zone: ZoneId): TaskMark {
    require(atMillis <= now || atMillis == at)
    require(elapsed == null || elapsed >= 0L)
    require(!imported || atMillis == at)
    if (atMillis == at && elapsed == seconds) return this
    val correctedDate =
        if (atMillis == at) day(zone) else Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate()
    val retain = elapsed == seconds && correctedDate == day(zone)
    return copy(
        at = atMillis,
        seconds = elapsed,
        date = correctedDate,
        byDay = if (retain) byDay else null,
    )
}

/** Imported daily totals have no clock time. They contribute counts only. */
fun historyStats(marks: List<TaskMark>): TaskStats =
    TaskHistory.stats(marks.filterNot { it.imported }.map { it.at }).copy(count = marks.size)
