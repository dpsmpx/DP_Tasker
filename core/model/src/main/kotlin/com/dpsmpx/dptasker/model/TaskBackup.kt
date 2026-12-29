package com.dpsmpx.dptasker.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Цель в файле экспорта (без привязки к Room). */
data class GoalBackup(val id: String, val title: String, val deadline: Long? = null, val createdAt: Long = 0L, val target: Int = 0, val progress: Int = 0, val daily: Boolean = false)

/** Связь задача → цель. */
data class GoalLinkBackup(val taskId: String, val goalId: String)

data class TaskBackup(
    val tasks: List<Task> = emptyList(),
    val marks: List<TaskMark> = emptyList(),
    val goals: List<GoalBackup> = emptyList(),
    val goalLinks: List<GoalLinkBackup> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
    val meters: List<Meter> = emptyList(),
    val schedule: Schedule? = null,
)

class BackupException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason { NOT_BACKUP, BROKEN }
}

/** Имена автокопий: по файлу на день, лишние старые удаляются. Чужие файлы не трогаются. */
object AutoBackupFiles {
    const val KEEP = 7
    private val own = Regex("dp-tasker-auto-\\d{4}-\\d{2}-\\d{2}\\.json")

    fun name(date: LocalDate): String = "dp-tasker-auto-$date.json"

    fun stale(names: Collection<String>, keep: Int = KEEP): List<String> =
        names.filter { own.matches(it) }.distinct().sortedDescending().drop(keep)
}

/** Файл экспорта задач. */
object TaskBackupFormat {
    const val APP = "DP_Tasker"
    const val MIME = "application/json"
    const val MAX_BYTES = 4 * 1024 * 1024

    fun fileName(date: LocalDate): String = "dp-tasker-$date.json"

    fun encode(backup: TaskBackup, exportedAt: Instant): String = Json.write(
        linkedMapOf(
            "app" to APP,
            "exportedAt" to exportedAt.toString(),
            "tasks" to backup.tasks.map(::taskMap),
            "taskMarks" to backup.marks.map(::markMap),
            "goals" to backup.goals.map { g ->
                linkedMapOf("id" to g.id, "title" to g.title, "deadline" to g.deadline, "createdAt" to g.createdAt, "target" to g.target, "progress" to g.progress, "daily" to g.daily)
            },
            "settings" to backup.settings,
            "schedule" to backup.schedule?.encode(),
            "meters" to backup.meters.map { m ->
                mapOf("id" to m.id,"title" to m.title,"base" to m.base,"min" to m.min,"max" to m.max,
                    "low" to m.low,"high" to m.high,"day" to m.day,"tasks" to m.taskIds)
            },
            "goalLinks" to backup.goalLinks.map { l ->
                linkedMapOf("taskId" to l.taskId, "goalId" to l.goalId)
            },
        ),
    )

    fun decode(text: String): TaskBackup {
        val root = try {
            Json.parse(text.removePrefix("\uFEFF"))
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupException.Reason.NOT_BACKUP, "не JSON: ${e.message}", e)
        }
        if (root !is Map<*, *> || root["app"] != APP) {
            throw BackupException(BackupException.Reason.NOT_BACKUP, "чужой файл")
        }
        return try {
            val o = Obj(root, "")
            TaskBackup(
                tasks = o.objs("tasks").map(::task),
                marks = o.objs("taskMarks").map { TaskMark(it.string("id"), it.string("taskId"), it.long("at"),
                    if (it.has("seconds")) it.long("seconds").also { s -> require(s >= 0) } else null,
                    it.intOrNull("planned"), it.stringOrNull("title"), it.stringOrNull("day")?.let(LocalDate::parse),
                    it.stringOrNull("byDay")?.let(TimeParts::decode)) },
                goals = o.objs("goals").map {
                    GoalBackup(
                        id = it.string("id"),
                        title = it.string("title", ""),
                        deadline = if (it.has("deadline")) it.long("deadline") else null,
                        createdAt = it.long("createdAt", 0L),
                        target = it.int("target", 0),
                        progress = it.int("progress", 0),
                        daily = it.bool("daily", false),
                    )
                },
                settings = (root["settings"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }.orEmpty(),
                schedule = o.stringOrNull("schedule")?.let(Schedule::decode),
                meters = o.objs("meters").map {
                    Meter(it.string("id"), it.string("title"), it.int("base"), it.int("min"), it.int("max"),
                        it.int("low"), it.int("high"), it.long("day"), (it.raw["tasks"] as List<*>).map { id -> id as String })
                },
                goalLinks = o.objs("goalLinks").map {
                    GoalLinkBackup(taskId = it.string("taskId"), goalId = it.string("goalId"))
                },
            )
        } catch (e: BackupException) {
            throw e
        } catch (e: RuntimeException) {
            throw BackupException(BackupException.Reason.BROKEN, e.message.orEmpty(), e)
        }
    }

    /** Своя задача без того, что относится к телефону: флажка календаря и события. */
    private fun taskMap(task: Task): Map<String, Any?> = linkedMapOf(
        "id" to task.id,
        "title" to task.title,
        "note" to task.note,
        "date" to task.date?.toString(),
        "time" to task.time?.let { two(it.hour) + ":" + two(it.minute) },
        "reminder" to task.reminder,
        "repeat" to task.repeat.code,
        "done" to task.done,
        "doneAt" to task.doneAt,
        "createdAt" to task.createdAt,
        "permanent" to task.permanent,
        "archived" to task.archived,
        "plan" to task.plan?.encode(),
        "parentId" to task.parentId,
        "difficulty" to task.difficulty.name,
        "urgency" to task.urgency.name,
        "remindLate" to task.remindLate,
        "remindAfterDays" to task.remindAfterDays,
    )

    private fun markMap(mark: TaskMark): Map<String, Any?> = linkedMapOf("id" to mark.id, "taskId" to mark.taskId, "at" to mark.at,
        "seconds" to mark.seconds, "planned" to mark.planned, "title" to mark.title, "day" to mark.date?.toString(), "byDay" to mark.byDay?.encode())

    private fun task(o: Obj) = Task(
        id = o.string("id"),
        title = o.string("title", "").take(Task.MAX_TITLE),
        note = o.string("note", "").take(Task.MAX_NOTE),
        date = o.stringOrNull("date")?.let { LocalDate.parse(it) },
        time = o.stringOrNull("time")?.let { LocalTime.parse(it) },
        reminder = o.intOrNull("reminder")?.coerceIn(0, 7 * 24 * 60),
        repeat = TaskRepeat.decode(o.string("repeat", "")),
        done = o.bool("done", false),
        doneAt = if (o.has("doneAt")) o.long("doneAt") else null,
        createdAt = o.long("createdAt", 0L),
        permanent = o.bool("permanent", false),
        archived = o.bool("archived", false),
        plan = o.stringOrNull("plan")?.let(PlanRule::decode),
        parentId = o.stringOrNull("parentId"),
        difficulty = o.enum("difficulty", TaskLevel.NONE),
        urgency = o.enum("urgency", TaskLevel.NONE),
        remindLate = o.bool("remindLate", false),
        remindAfterDays = o.intOrNull("remindAfterDays")?.coerceIn(1, 3650),
    )

    private fun two(value: Int): String = value.toString().padStart(2, '0')
}

private class Obj(private val map: Map<*, *>, private val path: String) {
    /** Сам объект — для разбора, общего с базой (сложный повтор). */
    val raw: Map<*, *> get() = map

    fun has(key: String): Boolean = map[key] != null

    /** Поле есть, хотя бы и null. */
    fun contains(key: String): Boolean = map.containsKey(key)

    fun missing(key: String): Nothing = throw BackupException(BackupException.Reason.BROKEN, "нет $path/$key")

    private fun wrong(key: String): Nothing = throw BackupException(BackupException.Reason.BROKEN, "неверно $path/$key")

    fun string(key: String, default: String? = null): String = when (val v = map[key]) {
        null -> default ?: missing(key)
        is String -> v
        else -> wrong(key)
    }

    fun stringOrNull(key: String): String? = map[key]?.let { it as? String ?: wrong(key) }

    fun long(key: String, default: Long? = null): Long = when (val v = map[key]) {
        null -> default ?: missing(key)
        is Long -> v
        else -> wrong(key)
    }

    fun int(key: String, default: Int? = null): Int = intOrNull(key) ?: default ?: missing(key)

    fun intOrNull(key: String): Int? = when (val v = map[key]) {
        null -> null
        is Long -> if (v in Int.MIN_VALUE..Int.MAX_VALUE) v.toInt() else wrong(key)
        else -> wrong(key)
    }

    fun double(key: String): Double = when (val v = map[key]) {
        null -> missing(key)
        is Number -> v.toDouble()
        else -> wrong(key)
    }

    fun bool(key: String, default: Boolean): Boolean = when (val v = map[key]) {
        null -> default
        is Boolean -> v
        else -> wrong(key)
    }

    inline fun <reified E : Enum<E>> enum(key: String, default: E): E {
        val name = stringOrNull(key) ?: return default
        return enumValues<E>().firstOrNull { it.name == name } ?: default
    }

    fun obj(key: String): Obj? = when (val v = map[key]) {
        null -> null
        is Map<*, *> -> Obj(v, "$path/$key")
        else -> wrong(key)
    }

    fun list(key: String): List<Any?> = when (val v = map[key]) {
        null -> emptyList()
        is List<*> -> v
        else -> wrong(key)
    }

    fun objs(key: String): List<Obj> = list(key).mapIndexed { index, item ->
        Obj(item as? Map<*, *> ?: wrong("$key[$index]"), "$path/$key[$index]")
    }
}
