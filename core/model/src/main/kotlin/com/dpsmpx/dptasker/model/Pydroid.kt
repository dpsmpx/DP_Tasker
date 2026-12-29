package com.dpsmpx.dptasker.model

import java.time.*
import java.util.UUID
import kotlin.math.roundToInt

data class Transfer(val backup: TaskBackup, val warnings: List<String>)

/**
 * Compare stable identifiers only. Local edits and locally added links survive a repeat transfer.
 */
data class ImportChanges(val additions: TaskBackup, val meterLinks: List<Pair<String, String>>) {
    val links
        get() = additions.goalLinks.size + meterLinks.size

    val empty
        get() =
            additions.run {
                tasks.isEmpty() &&
                    goals.isEmpty() &&
                    marks.isEmpty() &&
                    meters.isEmpty() &&
                    links == 0
            }
}

fun TaskBackup.changesSince(current: TaskBackup): ImportChanges {
    val taskIds = current.tasks.mapTo(hashSetOf()) { it.id }
    val goalIds = current.goals.mapTo(hashSetOf()) { it.id }
    val existing = current.meters.associate { it.id to it.taskIds.toSet() }
    val events = current.marks.mapTo(hashSetOf()) { it.id }
    val pairs = current.goalLinks.toSet()
    return ImportChanges(
        TaskBackup(
            tasks.filterNot { it.id in taskIds },
            marks.filterNot { it.id in events },
            goals.filterNot { it.id in goalIds },
            goalLinks.filterNot { it in pairs },
            meters = meters.filterNot { it.id in existing },
        ),
        meters.flatMap { m ->
            val linked = existing[m.id].orEmpty()
            m.taskIds.filterNot { it in linked }.map { it to m.id }
        },
    )
}

/** Both console formats store daily totals twice. Import the residual, never the sum. */
object Pydroid {
    private fun key(text: String) = "pyd-" + UUID.nameUUIDFromBytes(text.toByteArray())

    private fun obj(value: Any?) = value as? Map<*, *> ?: error("Ожидался объект JSON")

    private fun map(value: Any?) = if (value == null) emptyMap<String, Any>() else obj(value)

    private fun list(value: Any?) =
        if (value == null) emptyList<Any>() else value as? List<*> ?: error("Ожидался список")

    private fun text(v: Any?) =
        (v as? String)?.trim()?.takeIf { it.isNotBlank() } ?: error("Пустое название или ID")

    private fun integer(value: Any?, default: Int = 0): Int =
        if (value == null) default
        else Math.toIntExact(value as? Long ?: error("Ожидалось целое число"))

    private fun percent(value: Any?, default: Int): Int {
        if (value == null) return default
        val ratio = (value as Number).toDouble()
        require(ratio in 0.0..1.0)
        return (ratio * 100).roundToInt()
    }

    private fun records(root: Map<*, *>, name: String): Map<String, Map<*, *>> {
        val result = linkedMapOf<String, Map<*, *>>()
        list(root[name]).forEachIndexed { index, item ->
            val m = obj(item)
            val id = m["id"]?.let(::text) ?: "legacy-$index-${m["name"] ?: m["text"]}"
            require(result.put(id, m) == null) { "Повтор ID в разделе $name" }
        }
        return result
    }

    fun read(source: String, today: LocalDate, zone: ZoneId): Transfer {
        val root = obj(Json.parse(source.removePrefix("\uFEFF")))
        require(root["tasks"] is List<*> && root["app"] == null) { "Выберите файл tasks.json" }
        val version = root["version"]?.toString() ?: "1.0"
        require(version == "2.0" || version.startsWith("1.")) { "Неизвестная версия $version" }
        val warnings = linkedSetOf<String>()
        val ts = records(root, "tasks")
        val gs = records(root, "goals")
        val ps = records(root, "parameters")
        val links = mutableListOf<GoalLinkBackup>()
        val meters = mutableMapOf<String, MutableSet<String>>()
        val tasks = mutableListOf<Task>()
        val marks = mutableListOf<TaskMark>()
        val known = mutableMapOf<Pair<String, LocalDate>, Int>()
        val knownTime = mutableMapOf<Pair<String, LocalDate>, Long>()
        val unique = mutableMapOf<Pair<String, LocalDate>, Int>()
        fun emit(id: String, title: String, day: LocalDate, n: Int, secs: Long) {
            require(n in 0..50000 && n + marks.size <= 50000 && secs >= 0) {
                "Недопустимый размер истории"
            }
            val at = day.atStartOfDay(zone).toInstant().toEpochMilli()
            repeat(n) { i ->
                // The old format records a total, not the duration of each individual completion.
                marks.add(
                    TaskMark(
                        key("event/$id/$day/$i"),
                        id,
                        at,
                        secs.takeIf { i == 0 && it > 0 },
                        title = title,
                        date = day,
                    )
                )
            }
        }
        for ((old, t) in ts) {
            val name = text(t["text"])
            val id = key("task/$old")
            tasks.add(Task(id, name.take(Task.MAX_TITLE), permanent = true))
            for (g in list(t["linked_goals"]).map(::text).distinct()) {
                if (g in gs) links.add(GoalLinkBackup(id, key("goal/$g")))
                else warnings.add("Не найдена цель $g")
            }
            for (p in list(t["linked_params"]).map(::text)) {
                if (p in ps) meters.getOrPut(p) { mutableSetOf() }.add(id)
                else warnings.add("Не найден показатель $p")
            }
            val history = map(t["history"])
            val times = map(t["durations"])
            for (date in history.keys + times.keys) {
                val k = name to LocalDate.parse(text(date))
                val n = integer(history[date])
                val seconds = integer(times[date]).toLong()
                if (n == 0 && seconds > 0) warnings.add("Есть время без отметки · $name")
                if (n > 0) unique[k] = if (k in unique) -1 else marks.size
                emit(id, name, k.second, n, seconds)
                known[k] = (known[k] ?: 0) + n
                knownTime[k] = (knownTime[k] ?: 0) + seconds
            }
        }
        val log = map(root["completed_log"])
        val time = map(root["time_log"])
        val archived = mutableSetOf<String>()
        for (date in log.keys + time.keys) {
            val day = LocalDate.parse(text(date))
            val v = log[date]
            val sums =
                if (v is List<*>)
                    v.map(::text).groupingBy { it }.eachCount().mapValues { it.value.toLong() }
                else map(v)
            val times = map(time[date])
            for (title in sums.keys + times.keys) {
                val name = text(title)
                val k = name to day
                val count = integer(sums[title]) - (known[k] ?: 0)
                val secs = integer(times[title]).toLong() - (knownTime[k] ?: 0)
                if (count <= 0) {
                    val index = unique[k] ?: -1
                    if (
                        secs > 0 &&
                            index >= 0 &&
                            knownTime[k] == 0L &&
                            (count == 0 || title !in sums)
                    ) {
                        marks[index] = marks[index].copy(seconds = secs)
                    } else if (secs > 0 || (count < 0 && title in sums))
                        warnings.add("Сверьте сводку · $day · $name")
                    continue
                }
                val id = key("archive/$name")
                if (archived.add(id))
                    tasks.add(
                        Task(id, name.take(Task.MAX_TITLE), archived = true, permanent = true)
                    )
                if (k in known) warnings.add("Совпадение имени · $name · остаток в архиве")
                emit(id, name, day, count, secs.coerceAtLeast(0))
            }
        }
        val goals =
            gs.map { (id, g) ->
                GoalBackup(
                    key("goal/$id"),
                    text(g["name"]),
                    daily = true,
                    createdAt =
                        g["created_at"]?.let {
                            LocalDate.parse(text(it)).atStartOfDay(zone).toInstant().toEpochMilli()
                        } ?: 0,
                )
            }
        val last = map(root["meta"])["last_day"]?.let { LocalDate.parse(text(it)) }
        val indicators =
            ps.map { (id, p) ->
                val th = map(p["thresholds"])
                val current = integer(p["current_value"], 5)
                val base = if (last == today) integer(p["day_start_value"], current) else current
                Meter(
                    key("meter/$id"),
                    text(p["name"]),
                    base,
                    integer(p["min_value"]),
                    integer(p["max_value"], 10),
                    percent(th["down"], 30),
                    percent(th["up"], 90),
                    today.toEpochDay(),
                    meters[id].orEmpty().toList(),
                )
            }
        require(tasks.isNotEmpty() || goals.isNotEmpty() || indicators.isNotEmpty()) {
            "Нет данных для переноса"
        }
        return Transfer(
            TaskBackup(tasks, marks, goals, links, meters = indicators),
            warnings.toList(),
        )
    }
}
