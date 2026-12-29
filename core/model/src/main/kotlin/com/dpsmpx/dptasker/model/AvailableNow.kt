package com.dpsmpx.dptasker.model

import java.time.LocalDate

/** Only suggest work that can actually start now, including pauses before protected blocks. */
fun availableNow(
    tasks: List<Task>,
    done: Set<String>,
    date: LocalDate,
    now: Int,
    schedule: Schedule?,
): List<Task> {
    val plan = schedule?.takeIf { it.date == date }
    val complete = done + tasks.filter { it.done }.map { it.id }
    val eligible =
        tasks.filter { !it.archived && it.id !in complete && (it.date == null || it.date <= date) }
    val activeIds = eligible.filter { it.plan != null }.mapTo(hashSetOf()) { it.id }
    val locks = schedule?.blocksOn(date, now).orEmpty().filter { it.locked && it.id in activeIds }
    val fixed =
        eligible.mapNotNull { t ->
            t.plan
                ?.takeIf { it.required || t.id !in plan?.excluded.orEmpty() }
                ?.let { p -> p.fixed?.let { Block(t.id, it, it + p.minutes) } }
        }
    val next = (locks + fixed).filter { it.end > now }.minOfOrNull { it.start } ?: 2880
    val busy = plan?.busy.orEmpty().filter { it.end > now }.minOfOrNull { it.start } ?: 2880
    val until = plan?.hours?.until ?: 1440
    val lockedIds = locks.mapTo(hashSetOf()) { it.id }
    if (now >= minOf(next, busy, until)) return emptyList()
    return eligible.filter { t ->
        val p = t.plan
        val end = now + (p?.minutes ?: 0)
        val deadline = if (t.date == date && t.time != null) t.time.toSecondOfDay() / 60 else until
        t.id !in lockedIds &&
            p?.fixed == null &&
            (p?.after == null || p.after in complete) &&
            now < deadline &&
            end <= minOf(busy, deadline, until) &&
            end + maxOf(p?.pause ?: 0, plan?.hours?.gap ?: 0) <= next &&
            (p == null || p.windows.isEmpty() || p.windows.any { it.start <= now && end <= it.end })
    }
}
