package com.dpsmpx.dptasker.model

import java.time.*

data class Window(val start: Int, val end: Int) {
    init {
        require(start in 0..2879 && end in start + 1..minOf(start + 1440, 2880))
    }
}

data class PlanRule(
    val minutes: Int = 30,
    val required: Boolean = false,
    val fixed: Int? = null,
    val windows: List<Window> = emptyList(),
    val after: String? = null,
    val pause: Int = 0,
) {
    init {
        require(minutes in 1..1440 && pause in 0..1440)
        require(windows.all { it.start < 1440 })
        require(fixed == null || fixed in 0..1439 && windows.isEmpty())
    }

    fun summary(): String =
        listOfNotNull(
                "$minutes мин",
                fixed?.let { "Начало %02d:%02d".format(it / 60, it % 60) },
                if (windows.isNotEmpty()) "Окон · ${windows.size}" else null,
                "Обязательно".takeIf { required },
            )
            .joinToString(" · ")

    fun encode(): String =
        Json.write(
            mapOf(
                "minutes" to minutes,
                "required" to required,
                "fixed" to fixed,
                "after" to after,
                "pause" to pause,
                "windows" to windows.map { listOf(it.start, it.end) },
            )
        )

    companion object {
        fun decode(text: String): PlanRule {
            val m = Json.parse(text) as Map<*, *>
            return PlanRule(
                m.number("minutes"),
                m["required"] as Boolean,
                m["fixed"]?.let { m.number("fixed") },
                (m["windows"] as List<*>).map { pair ->
                    val p = pair as List<*>
                    Window(Math.toIntExact(p[0] as Long), Math.toIntExact(p[1] as Long))
                },
                m["after"] as String?,
                m.number("pause"),
            )
        }
    }
}

internal fun Map<*, *>.number(key: String) = Math.toIntExact(this[key] as Long)

data class Block @JvmOverloads constructor(
    val id: String,
    val start: Int,
    val end: Int,
    val locked: Boolean = false,
    /** Local start before clipping to the new day. A carried block expires at its original end. */
    val carriedFrom: LocalDateTime? = null,
) {
    init {
        require(start in 0..2879 && end in start + 1..2880)
    }
}

data class DayHours(val start: Int, val end: Int, val gap: Int) {
    init {
        require(start in 0..1439 && end in 0..1439 && gap in 0..60)
    }

    val until
        get() = if (end > start) end else end + 1440
}

data class Schedule(
    val date: LocalDate,
    val blocks: List<Block>,
    val busy: List<Window> = emptyList(),
    val excluded: Set<String> = emptySet(),
    val hours: DayHours? = null,
    val exceptions: Set<String> = emptySet(),
) {
    init {
        // A nightly repeat can finish in the morning and start again in the evening.
        require(blocks.map { it.id to (it.carriedFrom != null) }.distinct().size == blocks.size)
        require(blocks.zipWithNext().all { (a, b) -> a.end <= b.start })
    }

    /** Preserve identity and exact end of overnight activities when replacing the daily plan. */
    fun blocksOn(day: LocalDate, minute: Int, doneYesterday: Set<String> = emptySet()): List<Block> {
        if (date == day) return blocks.filter {
            it.carriedFrom == null || (it.end > minute && it.id !in doneYesterday)
        }
        if (date != day.minusDays(1)) return emptyList()
        return blocks.filter { it.end > 1440 + minute && it.id !in doneYesterday }.map {
            it.copy(
                start = maxOf(0, it.start - 1440),
                end = it.end - 1440,
                locked = true,
                carriedFrom = date.atStartOfDay().plusMinutes(it.start.toLong()),
            )
        }
    }

    fun withoutTasks(ids: Set<String>): Schedule = copy(
        blocks = blocks.filterNot { it.id in ids },
        excluded = excluded - ids,
        exceptions = exceptions - ids,
    )

    fun encode() =
        Json.write(
            mapOf(
                "day" to date.toString(),
                "blocks" to
                    blocks.map {
                        mapOf(
                            "id" to it.id,
                            "start" to it.start,
                            "end" to it.end,
                            "locked" to it.locked,
                            "carriedFrom" to it.carriedFrom?.toString(),
                        )
                    },
                "busy" to busy.map { listOf(it.start, it.end) },
                "excluded" to excluded.toList(),
                "exceptions" to exceptions.toList(),
                "hours" to
                    hours?.let { mapOf("start" to it.start, "end" to it.end, "gap" to it.gap) },
            )
        )

    companion object {
        fun decode(text: String): Schedule {
            val m = Json.parse(text) as Map<*, *>
            val blocks =
                (m["blocks"] as List<*>).map {
                    val b = it as Map<*, *>
                    Block(
                        b["id"] as String,
                        b.number("start"),
                        b.number("end"),
                        b["locked"] as Boolean,
                        (b["carriedFrom"] as? String)?.let(LocalDateTime::parse),
                    )
                }
            val busy =
                (m["busy"] as? List<*>).orEmpty().map {
                    val pair = it as List<*>
                    Window(Math.toIntExact(pair[0] as Long), Math.toIntExact(pair[1] as Long))
                }
            val excluded = (m["excluded"] as? List<*>).orEmpty().map { it as String }.toSet()
            val hours =
                (m["hours"] as? Map<*, *>)?.let {
                    DayHours(it.number("start"), it.number("end"), it.number("gap"))
                }
            val exceptions = (m["exceptions"] as? List<*>).orEmpty().map { it as String }.toSet()
            return Schedule(LocalDate.parse(m["day"] as String), blocks, busy, excluded, hours, exceptions)
        }
    }
}

fun TaskMark.day(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    date ?: Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

fun TaskMark.onDay(day: LocalDate) = day() == day

data class Meter(
    val id: String,
    val title: String,
    val base: Int,
    val min: Int,
    val max: Int,
    val low: Int,
    val high: Int,
    val day: Long,
    val taskIds: List<String>,
) {
    init {
        require(base in min..max && min < max && low in 0..high && high in 0..100)
        LocalDate.ofEpochDay(day)
    }
}

data class DayCount(val done: Int, val total: Int)

/** A repeat which advanced to tomorrow still counts on the date of the mark. */
fun dailyCount(
    ids: Collection<String>,
    tasks: List<Task>,
    marks: List<TaskMark>,
    day: LocalDate,
): DayCount {
    val linked = ids.toSet()
    val done =
        marks.filter { it.taskId in linked && it.onDay(day) }.mapTo(mutableSetOf()) { it.taskId }
    val total =
        tasks.count { t ->
            t.id in linked &&
                (t.id in done || t.participatesOn(day))
        }
    return DayCount(tasks.count { it.id in done }, total)
}

fun Meter.score(count: DayCount): Int {
    val delta =
        when {
            count.total == 0 -> 0
            count.done * 100L >= count.total.toLong() * high -> 1
            count.done * 100L < count.total.toLong() * low -> -1
            else -> 0
        }
    return (base.toLong() + delta).coerceIn(min.toLong(), max.toLong()).toInt()
}
