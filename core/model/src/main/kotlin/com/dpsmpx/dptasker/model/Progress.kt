package com.dpsmpx.dptasker.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Сводка по отметкам «сделано». */
data class Progress(val perDay: Map<LocalDate, Int>, val today: LocalDate) {
    fun on(date: LocalDate): Int = perDay[date] ?: 0

    fun lastDays(n: Int): List<Pair<LocalDate, Int>> =
        (n - 1 downTo 0).map { today.minusDays(it.toLong()) }.map { it to on(it) }

    /** Дней подряд с делами; ещё пустой сегодняшний день серию не обрывает. */
    val streak: Int
        get() {
            var day = if (on(today) > 0) today else today.minusDays(1)
            var count = 0
            while (on(day) > 0) {
                count++
                day = day.minusDays(1)
            }
            return count
        }

    val bestStreak: Int
        get() {
            var best = 0
            var run = 0
            var previous: LocalDate? = null
            for (day in perDay.keys.sorted()) {
                run = if (previous?.plusDays(1) == day) run + 1 else 1
                best = maxOf(best, run)
                previous = day
            }
            return best
        }

    companion object {
        fun of(marks: List<TaskMark>, today: LocalDate, zone: ZoneId): Progress =
            Progress(marks.groupingBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }.eachCount(), today)
    }
}

data class QuickTask(val title: String, val date: LocalDate?, val time: LocalTime?, val urgent: Boolean)

/**
 * «Позвонить завтра в 18:00!» → название, срок, время, срочность.
 * Понимает: «в 18», «в 18:30», «через 2 часа», «15 января», «завтра», дни недели.
 * [defaultToday] — если дата не распознана, ставить сегодня (быстрый ввод с «Сегодня» / виджета).
 */
object QuickAdd {
    private val weekdays = listOf("понедельник", "вторник", "сред[ау]", "четверг", "пятниц[ау]", "суббот[ау]", "воскресенье")
    private val months = listOf(
        "январ[яь]", "феврал[яь]", "март[а]?", "апрел[яь]", "ма[йя]", "июн[яь]",
        "июл[яь]", "август[а]?", "сентябр[яь]", "октябр[яь]", "ноябр[яь]", "декабр[яь]",
    )

    fun parse(text: String, today: LocalDate, now: LocalTime, defaultToday: Boolean = false): QuickTask {
        var rest = " $text "
        fun take(pattern: String): MatchResult? {
            val regex = Regex("(?<![\\p{L}\\d:])(?:$pattern)(?![\\p{L}\\d:])", RegexOption.IGNORE_CASE)
            val found = regex.find(rest) ?: return null
            rest = rest.removeRange(found.range)
            return found
        }

        // «через 2 часа» / «через 30 минут» — раньше времени суток, чтобы не путать
        val afterHours = take("через (\\d{1,3}) (?:час|часа|часов)")
        val afterMinutes = take("через (\\d{1,3}) (?:минут[уы]?|мин)")
        var time: LocalTime? = null
        var date: LocalDate? = null
        if (afterHours != null || afterMinutes != null) {
            val plusMin = (afterHours?.groupValues?.get(1)?.toLong() ?: 0L) * 60 +
                (afterMinutes?.groupValues?.get(1)?.toLong() ?: 0L)
            val total = now.hour * 60 + now.minute + plusMin.toInt()
            date = today.plusDays((total / (24 * 60)).toLong())
            val m = total.mod(24 * 60)
            time = LocalTime.of(m / 60, m % 60)
        }

        if (time == null) {
            // «в 18:30» или «в 18»
            time = take("(?:в )?([01]?\\d|2[0-3]):([0-5]\\d)")
                ?.let { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
                ?: take("(?:в )?([01]?\\d|2[0-3])(?!\\d)")
                    ?.let { LocalTime.of(it.groupValues[1].toInt(), 0) }
        }

        if (date == null) {
            date = when {
                take("послезавтра") != null -> today.plusDays(2)
                take("завтра") != null -> today.plusDays(1)
                take("сегодня") != null -> today
                else -> take("через (\\d{1,3}) (?:день|дня|дней)")?.let { today.plusDays(it.groupValues[1].toLong()) }
            }
        }

        // «15 января» / «15 января 2027»
        if (date == null) {
            for ((index, name) in months.withIndex()) {
                val m = take("(\\d{1,2}) $name(?: (\\d{4}))?")
                if (m != null) {
                    val day = m.groupValues[1].toInt().coerceIn(1, 31)
                    val year = m.groupValues.getOrNull(2)?.toIntOrNull() ?: today.year
                    date = runCatching {
                        LocalDate.of(year, index + 1, day).let { d ->
                            if (m.groupValues.getOrNull(2).isNullOrEmpty() && d.isBefore(today)) d.plusYears(1) else d
                        }
                    }.getOrNull()
                    break
                }
            }
        }

        for ((index, name) in weekdays.withIndex()) {
            if (date == null && take("(?:во? )?$name") != null) {
                date = today.with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.of(index + 1)))
            }
        }
        if (date == null && time != null) date = if (time > now) today else today.plusDays(1)
        if (date == null && defaultToday) date = today
        val urgent = rest.trimEnd().endsWith("!")
        val title = rest.replace(Regex("\\s+"), " ").trim().trimEnd('!').trim()
        return QuickTask(title.ifEmpty { text.trim() }, date, time, urgent)
    }
}
