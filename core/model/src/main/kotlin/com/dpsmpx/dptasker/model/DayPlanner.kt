package com.dpsmpx.dptasker.model

import java.time.*

data class Draft(
    val blocks: List<Block>,
    val missing: Map<String, String>,
    val limited: Boolean,
    val alternatives: Map<String, Block> = emptyMap(),
) {
    fun acceptable(tasks: List<Task>) = tasks.none { it.id in missing && it.plan?.required == true }
}

interface SchedulePlanner {
    fun arrange(
        tasks: List<Task>,
        date: LocalDate,
        from: Int,
        until: Int,
        gap: Int = 0,
        busy: List<Window> = emptyList(),
        pinned: List<Block> = emptyList(),
        completed: Set<String> = emptySet(),
        limit: Int = 12_000,
        previous: List<Block> = emptyList(),
    ): Draft
}

/**
 * Bounded search over free gaps. Time is measured in local minutes from midnight. The limit is a
 * work budget, never a proof of infeasibility.
 */
object DayPlanner : SchedulePlanner {
    override fun arrange(
        tasks: List<Task>,
        date: LocalDate,
        from: Int,
        until: Int,
        gap: Int,
        busy: List<Window>,
        pinned: List<Block>,
        completed: Set<String>,
        limit: Int,
        previous: List<Block>,
    ): Draft {
        require(from in 0..2880 && until in 1..2880 && gap in 0..1440)
        val candidates =
            tasks.filter { !it.done && !it.archived && it.plan != null && it.id !in completed }
        val rules = candidates.associate { it.id to requireNotNull(it.plan) }
        val locks = pinned.associateBy { it.id }
        val preferred = previous.associate { it.id to it.start }
        val forced =
            candidates
                .filter { it.plan?.required == true || it.id in locks }
                .mapTo(mutableSetOf()) { it.id }
        for (root in forced.toList()) {
            var id = rules[root]?.after
            while (id != null && id in rules && forced.add(id)) id = rules[id]?.after
        }
        fun deadline(t: Task) =
            if (t.date == date && t.time != null) minOf(until, t.time.toSecondOfDay() / 60)
            else until
        val order =
            candidates.sortedWith(
                compareByDescending<Task> { it.id in locks || it.plan?.fixed != null }
                    .thenByDescending { it.id in forced }
                    .thenByDescending { it.plan!!.windows.isNotEmpty() }
                    .thenBy { deadline(it) }
                    .thenByDescending { it.urgency.ordinal }
                    .thenBy { it.id }
            )
        val placed = mutableMapOf<String, Block>()
        var best = emptyMap<String, Block>()
        var budget = limit
        var score = -1L
        var solved = false
        fun pause(id: String) = maxOf(gap, rules.getValue(id).pause)
        fun choices(t: Task, r: PlanRule = rules.getValue(t.id)): List<Block> {
            val prev = r.after?.let { placed[it] }
            if (r.after != null && r.after !in completed && prev == null) return emptyList()
            val lock = locks[t.id]
            val fixed = lock?.start ?: r.fixed
            if (r.fixed != null && fixed != r.fixed) return emptyList()
            if (lock != null && lock.end - lock.start != r.minutes) return emptyList()
            val start = maxOf(from, if (prev == null) 0 else prev.end + pause(prev.id))
            val end = deadline(t)
            val points = sortedSetOf<Int>()
            fun gapOptions(a: Int, b: Int) {
                val low = maxOf(a, start)
                val high = minOf(b, end) - r.minutes
                if (low > high) return
                if (fixed != null) {
                    if (fixed in low..high) points.add(fixed)
                    return
                }
                preferred[t.id]?.takeIf { it in low..high }?.let { points.add(it) }
                points.add(low)
                points.add(high)
                for (other in placed.values) {
                    points.add(other.end + pause(other.id))
                    points.add(other.start - pause(t.id) - r.minutes)
                }
                for (other in busy) {
                    points.add(other.end)
                    points.add(other.start - r.minutes)
                }
            }
            if (r.windows.isEmpty()) gapOptions(start, end)
            else r.windows.forEach { gapOptions(it.start, it.end) }
            return points
                .filter { a ->
                    val b = a + r.minutes
                    a >= start &&
                        b <= end &&
                        (r.windows.isEmpty() || r.windows.any { a >= it.start && b <= it.end }) &&
                        busy.none { a < it.end && b > it.start } &&
                        placed.values.none {
                            a < it.end + pause(it.id) && b + pause(t.id) > it.start
                        }
                }
                .sortedByDescending { it == preferred[t.id] }
                .map { Block(t.id, it, it + r.minutes, fixed != null) }
        }
        val sorted = mutableListOf<Task>()
        val pending = order.toMutableList()
        val seen = mutableSetOf<String>()
        while (pending.isNotEmpty()) {
            val i = pending.indexOfFirst { it.plan?.after !in rules || it.plan?.after in seen }
            if (i < 0) break
            val task = pending.removeAt(i)
            sorted.add(task)
            seen.add(task.id)
        }
        fun weight(t: Task) = (if (t.id in forced) 10_000_000L else 0L) + 10L + t.urgency.ordinal
        val suffix = LongArray(sorted.size + 1)
        for (i in sorted.indices.reversed()) suffix[i] = suffix[i + 1] + weight(sorted[i])
        fun visit(i: Int, value: Long) {
            if (solved || budget-- <= 0 || value + suffix[i] <= score) return
            if (value > score) {
                score = value
                best = placed.toMap()
                if (best.size == sorted.size) solved = true
            }
            if (i == sorted.size || i >= 160 || solved) return
            val t = sorted[i]
            for (b in choices(t)) {
                placed[t.id] = b
                visit(i + 1, value + weight(t))
                placed.remove(t.id)
                if (solved || budget <= 0) return
            }
            visit(i + 1, value)
        }
        visit(0, 0L)
        val limited = budget <= 0 || sorted.size > 160
        placed.putAll(best)
        val titles = order.associate { it.id to it.title }
        val alternatives = mutableMapOf<String, Block>()
        fun conflict(t: Task, rule: PlanRule): String? {
            val fixed = locks[t.id]?.start ?: rule.fixed
            val start = fixed ?: rule.windows.singleOrNull()?.start ?: return null
            val end = if (fixed != null) fixed + rule.minutes else rule.windows.single().end
            if (start < from && end - rule.minutes < from) return "Начало раньше доступного времени"
            if (start + rule.minutes > deadline(t)) return "Не успевает к сроку или концу дня"
            val latest = minOf(end, deadline(t)) - rule.minutes
            val earliestEnd = maxOf(start, from) + rule.minutes
            val other =
                best.values.firstOrNull {
                    latest < it.end + pause(it.id) && earliestEnd + pause(t.id) > it.start
                }
            if (other != null) return "Пересечение с «${titles[other.id]}» с учётом перерыва"
            if (busy.any { latest < it.end && earliestEnd > it.start }) return "Время уже занято"
            return null
        }
        val missing =
            order
                .filter { it.id !in best }
                .associate { t ->
                    val rule = rules.getValue(t.id)
                    if (rule.fixed == null && t.id !in locks && rule.windows.isNotEmpty()) {
                        choices(t, rule.copy(windows = emptyList()))
                            .firstOrNull { it.start < 1440 }
                            ?.let { alternatives[t.id] = it }
                    }
                    val collision = conflict(t, rule)
                    t.id to
                        when {
                            t.id !in seen -> "Цикл зависимостей"
                            rule.after != null && rule.after !in best && rule.after !in completed ->
                                titles[rule.after]?.let { "Сначала выполните «$it»" }
                                    ?: "Сначала выполните предшественника"
                            collision != null -> collision
                            limited -> "Поиск ограничен. Уточните время"
                            t.id in locks || rule.fixed != null ->
                                "Проверьте закреплённое время и пересечения"
                            rule.windows.isNotEmpty() ->
                                "В выбранных окнах не найдено ${rule.minutes} мин"
                            else -> "Не найден свободный интервал до срока"
                        }
                }
        return Draft(best.values.sortedBy { it.start }, missing, limited, alternatives)
    }
}
