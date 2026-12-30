package com.dpsmpx.dptasker.model

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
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
    val schedules: List<Schedule> = emptyList(),
)

class BackupException(val reason: Reason, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Reason { NOT_BACKUP, BROKEN }
}

/** Имена автокопий: по файлу на день, лишние старые удаляются. Чужие файлы не трогаются. */
object AutoBackupFiles {
    const val KEEP = 7
    private val own = Regex("""dp-tasker-auto-(\d{4}-\d{2}-\d{2})(?:-[a-f0-9]{32})?\.json""")

    fun name(date: LocalDate): String = "dp-tasker-auto-$date.json"

    fun generation(date: LocalDate): String =
        "dp-tasker-auto-$date-${java.util.UUID.randomUUID().toString().replace("-", "")}.json"

    /** Only discard older generations after this day's new file has been read back. */
    fun stale(names: Collection<String>, keep: Int = KEEP, verified: String? = null): List<String> {
        val today = verified?.let { own.matchEntire(it)?.groupValues?.get(1) }
        val grouped = names.distinct().filter { own.matches(it) }
            .groupBy { own.matchEntire(it)!!.groupValues[1] }
        val dates = grouped.keys.sortedDescending()
        val expired = if (today == null) dates.drop(keep)
            else dates.filterNot { it == today }.drop((keep-1).coerceAtLeast(0))
        return expired.flatMap { grouped.getValue(it) } +
            grouped[today].orEmpty().filterNot { it == verified }
    }
}

/** Файл экспорта задач. */
object TaskBackupFormat {
    const val APP = "DP_Tasker"
    const val MIME = "application/json"
    const val MAX_BYTES = 64 * 1024 * 1024
    private const val MAX_ROWS = 250_000
    private val rows = setOf("tasks", "taskMarks", "goals", "meters", "goalLinks", "schedules")

    fun fileName(date: LocalDate): String = "dp-tasker-$date.json"

    fun encode(backup: TaskBackup, exportedAt: Instant): String =
        ByteArrayOutputStream().also { write(backup, exportedAt, it) }.toString("UTF-8")

    /** Close the provider's stream before reopening its document. Reject short or stale writes. */
    fun writeVerified(
        backup: TaskBackup,
        exportedAt: Instant,
        openOutput: () -> OutputStream,
        openInput: () -> InputStream,
    ) {
        verifyDocument(openOutput, openInput) { write(backup, exportedAt, it) }
    }

    /** Preserve the original timestamp and shape of a pre-import snapshot. */
    fun copyVerified(
        snapshot: InputStream,
        openOutput: () -> OutputStream,
        openInput: () -> InputStream,
    ) {
        verifyDocument(openOutput, openInput) { snapshot.copyTo(it) }
    }

    private fun verifyDocument(
        openOutput: () -> OutputStream,
        openInput: () -> InputStream,
        writeDocument: (OutputStream) -> Unit,
    ) {
        val written = MessageDigest.getInstance("SHA-256")
        DigestOutputStream(openOutput(), written).use { writeDocument(it) }
        val received = MessageDigest.getInstance("SHA-256")
        DigestInputStream(openInput(), received).use { read(it) }
        check(written.digest().contentEquals(received.digest())) { "Копия записана не полностью" }
    }

    /** Stream UTF-8 directly to the document. The caller owns the stream. */
    fun write(backup: TaskBackup, exportedAt: Instant, output: OutputStream) {
        val count = backup.tasks.size.toLong() + backup.marks.size + backup.goals.size +
            backup.meters.size + backup.goalLinks.size + backup.schedules.size
        require(count <= MAX_ROWS) { "Слишком много записей в копии" }
        require(backup.schedules.mapTo(hashSetOf()) { it.date }.size == backup.schedules.size) {
            "В копии несколько планов на одну дату"
        }
        val limited = object : OutputStream() {
            private var remaining = MAX_BYTES

            override fun write(b: Int) {
                require(remaining > 0) { "Копия больше 64 МиБ" }
                output.write(b)
                remaining--
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                require(len <= remaining) { "Копия больше 64 МиБ" }
                output.write(b,off,len)
                remaining -= len
            }

            override fun flush() = output.flush()
        }
        OutputStreamWriter(limited, Charsets.UTF_8.newEncoder()).buffered().use { writer ->
            Json.writeTo(
                writer,
                linkedMapOf(
                    "app" to APP,
                    "exportedAt" to exportedAt.toString(),
                    "tasks" to backup.tasks.asSequence().map(::taskMap),
                    "taskMarks" to backup.marks.asSequence().map(::markMap),
                    "goals" to backup.goals.asSequence().map { g ->
                        linkedMapOf("id" to g.id, "title" to g.title, "deadline" to g.deadline, "createdAt" to g.createdAt, "target" to g.target, "progress" to g.progress, "daily" to g.daily)
                    },
                    "settings" to backup.settings,
                    "schedules" to backup.schedules.asSequence().map { it.encode() },
                    "meters" to backup.meters.asSequence().map { m ->
                        mapOf("id" to m.id,"title" to m.title,"base" to m.base,"min" to m.min,"max" to m.max,
                            "low" to m.low,"high" to m.high,"day" to m.day,"tasks" to m.taskIds)
                    },
                    "goalLinks" to backup.goalLinks.asSequence().map { l ->
                        linkedMapOf("taskId" to l.taskId, "goalId" to l.goalId)
                    },
                ),
            )
        }
    }

    fun decode(text: String): TaskBackup = read(text.byteInputStream())

    /** Convert each row before reading the next one, including legacy pretty-printed backups. */
    fun read(input: InputStream): TaskBackup {
        val limited = object : FilterInputStream(input) {
            private var remaining = MAX_BYTES

            override fun read(): Int {
                val value = super.read()
                if (value >= 0) require(--remaining >= 0) { "Копия больше 64 МиБ" }
                return value
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val count = super.read(b,off,minOf(len, remaining + 1))
                if (count > 0) {
                    remaining -= count
                    require(remaining >= 0) { "Копия больше 64 МиБ" }
                }
                return count
            }
        }
        val tasks = mutableListOf<Task>()
        val marks = mutableListOf<TaskMark>()
        val goals = mutableListOf<GoalBackup>()
        val meters = mutableListOf<Meter>()
        val links = mutableListOf<GoalLinkBackup>()
        val schedules = mutableListOf<Schedule>()
        val dates = hashSetOf<LocalDate>()
        fun addSchedule(text: String) {
            val plan = Schedule.decode(text)
            require(dates.add(plan.date)) { "В копии несколько планов на одну дату" }
            schedules += plan
        }
        val ids = mutableMapOf<String, MutableSet<String>>()
        val legacy = mutableMapOf<String, Int>()
        var count = 0
        val inputReader = InputStreamReader(limited, Charsets.UTF_8.newDecoder()).buffered()
        return try {
            val root = Json.parse(inputReader, rows) { field, row ->
                require(++count <= MAX_ROWS) { "Слишком много записей в копии" }
                if (field == "schedules") {
                    require(row is String) { "Ожидался план дня" }
                    addSchedule(row)
                    return@parse
                }
                require(row is Map<*, *>) { "Ожидался объект в $field" }
                val it = Obj(row, field)
                if (field != "goalLinks") {
                    val id = it.string("id")
                    require(id.isNotBlank() && ids.getOrPut(field) { hashSetOf() }.add(id)) {
                        "Пустой или повторяющийся ID в разделе $field"
                    }
                }
                when(field) {
                    "tasks" -> {
                        val task = task(it)
                        if (!it.contains("completionId") && task.done && task.doneAt != null)
                            legacy[task.id] = tasks.size
                        tasks += task
                    }
                    "taskMarks" -> marks += TaskMark(it.string("id"), it.string("taskId"), it.long("at"),
                        if (it.has("seconds")) it.long("seconds").also { s -> require(s >= 0) } else null,
                        it.intOrNull("planned"), it.stringOrNull("title"), it.stringOrNull("day")?.let(LocalDate::parse),
                        it.stringOrNull("byDay")?.let(TimeParts::decode))
                    "goals" -> goals += GoalBackup(
                        id = it.string("id"),
                        title = it.string("title", ""),
                        deadline = if (it.has("deadline")) it.long("deadline").also { day ->
                            LocalDate.ofEpochDay(day)
                        } else null,
                        createdAt = it.long("createdAt", 0L),
                        target = it.int("target", 0).also { target -> require(target >= 0) },
                        progress = it.int("progress", 0).also { progress -> require(progress >= 0) },
                        daily = it.bool("daily", false),
                    )
                    "meters" -> meters += Meter(it.string("id"), it.string("title"), it.int("base"), it.int("min"), it.int("max"),
                        it.int("low"), it.int("high"), it.long("day"), (it.raw["tasks"] as List<*>).map { id -> id as String })
                    "goalLinks" -> links += GoalLinkBackup(taskId = it.string("taskId"), goalId = it.string("goalId"))
                }
            }
            if (root !is Map<*, *> || root["app"] != APP)
                throw BackupException(BackupException.Reason.NOT_BACKUP, "чужой файл")
            require(rows.all { root[it] == null || root[it] is List<*> })
            // A pre-0.14 backup contains only one plan, stored as an encoded JSON string.
            Obj(root, "").stringOrNull("schedule")?.let(::addSchedule)
            // Older backups omitted completionId. An explicit null in a newer file means
            // that the closing mark is gone, even if a manual entry has the same timestamp.
            if (legacy.isNotEmpty()) {
                val matched = hashSetOf<String>()
                for (mark in marks) {
                    val index = legacy[mark.taskId] ?: continue
                    val task = tasks[index]
                    if (mark.at != task.doneAt) continue
                    val id = if (matched.add(task.id)) mark.id else null
                    tasks[index] = task.copy(completionId = id)
                }
            }
            TaskBackup(tasks,marks,goals,links,
                settings = (root["settings"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }.orEmpty(),
                schedules = schedules,
                meters = meters,
            )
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
        "completionId" to task.completionId,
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
        completionId = o.stringOrNull("completionId"),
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

}
