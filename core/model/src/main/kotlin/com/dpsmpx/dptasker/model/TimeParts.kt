package com.dpsmpx.dptasker.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Only running segments count. Midnight follows the local calendar, even on DST days. */
data class TimeParts(val millis: Map<LocalDate, Long> = emptyMap()) {
    init {
        require(millis.values.all { it >= 0 })
    }

    val total = millis.values.fold(0L) { a, b -> Math.addExact(a, b) }

    fun append(end: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault()): TimeParts {
        require(elapsed >= 0)
        val days = millis.toMutableMap()
        var start = end - elapsed
        while (start < end) {
            val date = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
            val until = minOf(end, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
            days[date] = (days[date] ?: 0L) + (until - start)
            start = until
        }
        return TimeParts(days)
    }

    // Carry fractional seconds across dates so the displayed rows add up to the exact total.
    fun seconds(): Map<LocalDate, Long> {
        var remainder = 0L
        return millis.toSortedMap().mapValues { (_, value) ->
            val duration = value + remainder
            remainder = duration % 1000
            duration / 1000
        }
    }

    fun encode() = Json.write(millis.mapKeys { it.key.toString() })

    companion object {
        fun decode(text: String) =
            TimeParts(
                (Json.parse(text) as Map<*, *>).entries.associate {
                    LocalDate.parse(it.key as String) to (it.value as Long)
                }
            )
    }
}
