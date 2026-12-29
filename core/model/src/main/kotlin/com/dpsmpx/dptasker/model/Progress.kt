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
            Progress(marks.groupingBy { it.day(zone) }.eachCount(), today)
    }
}

data class QuickTask(val title: String, val date: LocalDate?, val time: LocalTime?, val urgent: Boolean, val repeat: TaskRepeat = TaskRepeat.None, val tag: String? = null)

/**
 * «Позвонить завтра в 18:00!» → название, срок, время, срочность.
 * Понимает: «18:30», «в 18», «в 6 вечера», «через 2 часа», «через полчаса», «15 января»,
 * «сегодня», «завтра», «через 3 дня», дни недели.
 * Просто число временем не считается: «купить 5 яиц» остаётся названием.
 */
object QuickAdd {
    private val weekdays = listOf("понедельник", "вторник", "сред[ау]", "четверг", "пятниц[ау]", "суббот[ау]", "воскресенье")
    private val months = listOf(
        "январ[ья]", "феврал[ья]", "марта?", "апрел[ья]", "ма[йя]", "июн[ья]",
        "июл[ья]", "августа?", "сентябр[ья]", "октябр[ья]", "ноябр[ья]", "декабр[ья]",
    )
    private const val DAY_PART = "утра|дня|вечера|ночи"

    /** Метка на месте вырезанной даты: «15 января в 18» — после даты идёт время. */
    private const val CUT = "\u0001"

    /** Слова, после которых «в 18» — это время. */
    private val beforeHour = Regex("(?:сегодня|завтра|понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье|$CUT)\\s*$", RegexOption.IGNORE_CASE)

    /** Что может идти после «в 18», чтобы это было временем: конец, знак, дата, глагол, «с кем». */
    private val afterHour = Regex(
        "^\\s*(?:$|[!.,;?)$CUT]|(?:сегодня|завтра|послезавтра)(?!\\p{L})|во? (?:${weekdays.joinToString("|")})(?!\\p{L})|" +
            "\\p{L}+(?:ть|ти|чь)(?:ся)?(?!\\p{L})|со? (?!половиной))",
        RegexOption.IGNORE_CASE,
    )

    private fun regex(pattern: String) = Regex("(?<![\\p{L}\\d:])(?:$pattern)(?![\\p{L}\\d:])", RegexOption.IGNORE_CASE)

    fun parse(text: String, today: LocalDate, now: LocalTime, defaultToday: Boolean = false, defaultDate: LocalDate? = null): QuickTask {
        var rest = " $text "
        fun cut(found: MatchResult, with: String = " ") {
            rest = rest.replaceRange(found.range, with)
        }
        fun take(pattern: String): MatchResult? = regex(pattern).find(rest)?.also { cut(it) }

        var date: LocalDate? = null
        var time: LocalTime? = null

        // «#здоровье» — цель.
        val tag = Regex("(?<!\\S)#([\\p{L}\\d_-]+)").find(rest)?.also { cut(it) }?.groupValues?.get(1)

        // Повторы: «каждый день», «по понедельникам и средам», «каждую пятницу», «ежемесячно».
        var repeat: TaskRepeat = TaskRepeat.None
        fun every(pattern: String): MatchResult? = regex(pattern).find(rest)?.also { cut(it, CUT) }
        val plural = listOf("понедельникам", "вторникам", "средам", "четвергам", "пятницам", "субботам", "воскресеньям")
        val any = plural.joinToString("|")
        val onDays = every("по (?:$any)(?:(?:, ?| и )(?:$any))*")
        if (onDays != null) {
            repeat = TaskRepeat.Weekly(plural.indices.filter { onDays.value.contains(plural[it], ignoreCase = true) }.map { DayOfWeek.of(it + 1) }.toSet())
        } else if (every("каждый день|ежедневно") != null) {
            repeat = TaskRepeat.Daily
        } else if (every("каждую неделю|еженедельно") != null) {
            repeat = TaskRepeat.Weekly(emptySet())
        } else if (every("каждый месяц|ежемесячно") != null) {
            repeat = TaskRepeat.Monthly(1)
        } else if (every("каждый год|ежегодно") != null) {
            repeat = TaskRepeat.Yearly(1, 1)
        } else {
            for ((index, name) in weekdays.withIndex()) {
                if (repeat == TaskRepeat.None && every("кажд(?:ый|ую|ое) $name") != null) {
                    repeat = TaskRepeat.Weekly(setOf(DayOfWeek.of(index + 1)))
                }
            }
        }

        // «через 2 часа», «через 30 минут», «через полчаса»
        fun after(minutes: Long) {
            val at = today.atTime(now.hour, now.minute).plusMinutes(minutes)
            date = at.toLocalDate()
            time = at.toLocalTime()
        }
        val hours = take("через (?:(\\d{1,3}) )?(?:часов|часа|час)(?: (?:и )?(\\d{1,2}) (?:минуты|минуту|минут|мин))?")
        if (hours != null) {
            after((hours.groupValues[1].toLongOrNull() ?: 1L) * 60 + (hours.groupValues[2].toLongOrNull() ?: 0L))
        } else if (take("через полчаса") != null) {
            after(30)
        } else if (take("через полтора часа") != null) {
            after(90)
        } else {
            take("через (?:(\\d{1,3}) )?(?:минуты|минуту|минут|мин)")?.let { after(it.groupValues[1].toLongOrNull() ?: 1L) }
        }

        // «15 января», «15 января 2028» — раньше времени, чтобы число не приняли за час.
        if (date == null) {
            regex("(\\d{1,2}) (${months.joinToString("|")})(?: (\\d{4})(?: ?(?:года|г\\.?))?)?").find(rest)?.let { found ->
                val day = found.groupValues[1].toInt()
                val month = months.indexOfFirst { Regex(it, RegexOption.IGNORE_CASE).matches(found.groupValues[2]) } + 1
                val year = found.groupValues[3].toIntOrNull()
                // Без года — ближайшая такая дата (29 февраля — в високосный); несуществующая остаётся в названии.
                val years = if (year != null) listOf(year) else (today.year..today.year + 8).toList()
                date = years.asSequence()
                    .mapNotNull { runCatching { LocalDate.of(it, month, day) }.getOrNull() }
                    .firstOrNull { year != null || !it.isBefore(today) }
                if (date != null) cut(found, CUT)
            }
        }

        if (time == null) {
            val clock = take("(?:(?:в|к) )?([01]?\\d|2[0-3]):([0-5]\\d)(?: ($DAY_PART))?")
            if (clock != null) {
                time = LocalTime.of(hourOfDay(clock.groupValues[1].toInt(), clock.groupValues[3]), clock.groupValues[2].toInt())
            } else {
                val found = regex("(?:в|к) ([01]?\\d|2[0-3])(?![-–./,]\\d|-)( ?(?:часов|часа|час|ч))?(?: ($DAY_PART))?")
                    .findAll(rest)
                    .firstOrNull {
                        it.groupValues[2].isNotEmpty() || it.groupValues[3].isNotEmpty() ||
                            beforeHour.containsMatchIn(rest.substring(0, it.range.first)) ||
                            afterHour.containsMatchIn(rest.substring(it.range.last + 1))
                    }
                if (found != null) {
                    time = LocalTime.of(hourOfDay(found.groupValues[1].toInt(), found.groupValues[3]), 0)
                    cut(found)
                }
            }
        }

        if (date == null) {
            date = when {
                take("послезавтра") != null -> today.plusDays(2)
                take("завтра") != null -> today.plusDays(1)
                take("сегодня") != null -> today
                else -> take("через (\\d{1,3}) (?:день|дня|дней)")?.let { today.plusDays(it.groupValues[1].toLong()) }
            }
        }
        for ((index, name) in weekdays.withIndex()) {
            if (date == null && take("(?:во? )?$name") != null) {
                date = today.with(TemporalAdjusters.next(DayOfWeek.of(index + 1)))
            }
        }
        val rule = repeat
        if (rule is TaskRepeat.Weekly && rule.days.isNotEmpty() && date == null) {
            val from = defaultDate ?: today
            date = (0L..6L).map { from.plusDays(it) }.first { it.dayOfWeek in rule.days }
        }
        if (date == null) date = defaultDate
        val at = time
        if (date == null && at != null) date = if (at > now) today else today.plusDays(1)
        if (date == null && (defaultToday || rule != TaskRepeat.None)) date = today
        val first = date
        if (rule is TaskRepeat.Weekly && rule.days.isEmpty() && first != null) repeat = TaskRepeat.Weekly(setOf(first.dayOfWeek))

        rest = rest.replace(CUT, " ")
        val urgent = rest.trimEnd().endsWith("!")
        val title = rest.replace(Regex("\\s+"), " ").trim().trimEnd('!').trim()
        return QuickTask(title.ifEmpty { text.trim() }, date, time, urgent, repeat, tag)
    }

    private fun hourOfDay(hour: Int, part: String): Int = when (part.lowercase()) {
        "дня" -> if (hour in 1..6) hour + 12 else hour
        "вечера" -> if (hour in 1..11) hour + 12 else hour
        "ночи" -> when (hour) {
            12 -> 0
            10, 11 -> hour + 12
            else -> hour
        }
        else -> hour
    }

    /**
     * Текст из «Поделиться» → название и заметка. Название — заголовок страницы или
     * первая строка; длинная строка целиком уходит в заметку. Пусто — null.
     */
    fun shared(subject: String?, text: String?): Pair<String, String>? {
        val head = subject?.trim().orEmpty()
        val body = text?.trim().orEmpty()
        val source = if (head.isEmpty() || body.startsWith(head)) body else "$head\n$body".trim()
        if (source.isEmpty()) return null
        val first = source.substringBefore('\n').trim()
        val note = if (first.length > Task.MAX_TITLE) source else source.substringAfter('\n', "").trim()
        return first.take(Task.MAX_TITLE) to note.take(Task.MAX_NOTE)
    }
}

/** Выпадает ли задача на [day]: для календаря повторы разворачиваются вперёд от срока. */
fun Task.occursOn(day: LocalDate): Boolean {
    val from = date ?: return false
    if (day.isBefore(from)) return false
    return when (val every = repeat) {
        TaskRepeat.None -> day == from
        TaskRepeat.Daily -> true
        is TaskRepeat.Weekly -> day.dayOfWeek in every.days.ifEmpty { setOf(from.dayOfWeek) }
        is TaskRepeat.Monthly -> day.dayOfMonth == minOf(every.day, day.lengthOfMonth())
        is TaskRepeat.Yearly -> day.monthValue == every.month && day.dayOfMonth == minOf(every.day, day.lengthOfMonth())
    }
}

/**
 * A linked undated or once-overdue task remains active until done. An overdue repeat
 * counts only on its calendar days. Actual completions are credited separately.
 */
fun Task.participatesOn(day: LocalDate): Boolean =
    !archived && !done && (permanent || date == null ||
        if (repeat == TaskRepeat.None) date <= day else occursOn(day))

/** Сколько в неделю нужно, чтобы успеть к сроку; null — считать нечего. */
fun weeklyPace(remaining: Int, daysLeft: Long): Int? =
    if (remaining <= 0 || daysLeft <= 0) null else ((remaining * 7L + daysLeft - 1) / daysLeft).coerceAtMost(remaining.toLong()).toInt()
