package com.dpsmpx.dptasker.model

import java.time.*
import java.util.UUID
import kotlin.math.roundToInt

data class Transfer(val backup: TaskBackup, val warnings: List<String>)

private fun key(text: String) = "pyd-" + UUID.nameUUIDFromBytes(text.toByteArray())

/** Keep the original day total in the preview so a concurrent local edit invalidates consent. */
data class DayAdjustment(val previous: TaskMark, val replacement: TaskMark)

data class ImportChanges(
    val additions: TaskBackup,
    val meterLinks: List<Pair<String, String>>,
    val adjustments: List<DayAdjustment> = emptyList(),
    val ambiguous: List<String> = emptyList(),
    val includeAmbiguous: Boolean = false,
) {
    val updatedMarks get() = adjustments.map { it.replacement }
    val links get() = additions.goalLinks.size + meterLinks.size
    val empty get() = additions.run {
        tasks.isEmpty() && goals.isEmpty() && marks.isEmpty() && meters.isEmpty() &&
            links == 0 && adjustments.isEmpty()
    }
}

/**
 * The console records a single total per task and day. The old Android format stores that
 * total on event 0. Match the entire day before deciding which event IDs are new, and update
 * the holder of that total separately. No inferred per-event durations.
 */
fun TaskBackup.changesSince(current: TaskBackup, includeAmbiguous: Boolean = false): ImportChanges {
    val taskIds = current.tasks.mapTo(hashSetOf()) { it.id }
    val goalIds = current.goals.mapTo(hashSetOf()) { it.id }
    val existing = current.meters.associate { it.id to it.taskIds.toSet() }
    val events = current.marks.associateBy { it.id }
    val pairs = current.goalLinks.toSet()
    val incomingIds = tasks.mapTo(hashSetOf()) { it.id }
    val archived = tasks.filter { it.archived }.mapTo(hashSetOf()) { it.id }
    // A vanished source task may now be represented only in completed_log / time_log.
    // Use snapshots, never a user's local rename or a native DP Tasker completion.
    val vanished = current.marks.filter { it.imported && it.taskId !in incomingIds }
        .groupBy { it.title to it.day() }
    val previous = current.marks.filter { it.imported }.groupBy { it.taskId to it.day() }
    val fresh = mutableListOf<TaskMark>()
    val adjustments = mutableListOf<DayAdjustment>()
    val ambiguous = mutableListOf<String>()

    for ((identity, rows) in marks.groupBy { it.taskId to it.day() }) {
        val (task, date) = identity
        val title = rows.first().title
        var count = rows.size
        var total = rows.sumOf { it.seconds ?: 0L }
        val before = previous[identity].orEmpty()
        if (task in archived) {
            val overlap = vanished[title to date].orEmpty()
            if (overlap.isNotEmpty()) {
                val accounted = overlap.sumOf { it.seconds ?: 0L }
                val namesakes = overlap.any { it.taskId != overlap.first().taskId }
                if (!namesakes && before.isEmpty() && count == overlap.size && total > accounted) {
                    // Same executions, now only in the archive. Propose the new total on
                    // the original task. The UI requires consent for every day adjustment.
                    val holder = overlap.firstOrNull { it.seconds != null } ?: overlap.minBy { it.id }
                    val seconds = total - accounted + (holder.seconds ?: 0L)
                    adjustments += DayAdjustment(holder, holder.copy(seconds = seconds, byDay = null))
                    continue
                }
                val uncertain = namesakes ||
                    overlap.size > count || total < accounted ||
                    (count == overlap.size && total != accounted)
                if (uncertain) {
                    ambiguous += "$date · $title · в архиве $count, на устройстве ${overlap.size}"
                    if (!includeAmbiguous) continue
                }
                // Even when two tasks share a name, only the part not yet accounted for is new.
                count = (count - overlap.size).coerceAtLeast(0)
                total = (total - accounted).coerceAtLeast(0)
                if (count == 0) continue
            }
        }
        val previousSeconds = before.sumOf { it.seconds ?: 0L }
        val first = rows.first()
        if (before.size > count || (before.isNotEmpty() && total < previousSeconds)) {
            // A stale export must not roll the phone back.
            ambiguous += "$date · $title · итог в файле меньше сохранённого"
            if (!includeAmbiguous) continue
            total = maxOf(previousSeconds, total)
        }
        if (total != previousSeconds) {
            val holder = before.firstOrNull { it.seconds != null } ?: events[first.id]
                ?: before.minByOrNull { it.id }
            if (holder != null) {
                val updated = holder.copy(seconds = total - previousSeconds + (holder.seconds ?: 0L), byDay = null)
                adjustments += DayAdjustment(holder, updated)
            }
        }
        // Deleting one of the ordinal entries can leave a gap in its IDs. An older
        // file with fewer entries must not refill that gap on top of a later ordinal.
        var missing = (count - before.size).coerceAtLeast(0)
        val carryTotal = before.isEmpty() && first.id !in events
        for (i in 0 until count) {
            if (missing == 0) break
            val row = rows[i]
            if (row.id in events) continue
            missing--
            val seconds = total.takeIf { carryTotal && i == 0 && it > 0 }
            fresh += if (row.seconds == seconds) row else row.copy(seconds = seconds)
        }
    }
    val addedIds = fresh.mapTo(hashSetOf()) { it.taskId }
    return ImportChanges(
        TaskBackup(
            tasks.filter { it.id !in taskIds && (!it.archived || it.id in addedIds) },
            fresh,
            goals.filterNot { it.id in goalIds },
            goalLinks.filterNot { it in pairs },
            meters = meters.filterNot { it.id in existing },
        ),
        meters.flatMap { m ->
            val linked = existing[m.id].orEmpty()
            m.taskIds.filterNot { it in linked }.map { it to m.id }
        },
        adjustments,
        ambiguous,
        includeAmbiguous,
    )
}

/** Both console formats store daily totals twice. Import the residual, never the sum. */
object Pydroid {
    const val MAX_BYTES = 4 * 1024 * 1024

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
