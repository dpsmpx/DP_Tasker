package com.dpsmpx.dptasker.ui

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.*
import com.dpsmpx.dptasker.data.TimerEntity
import com.dpsmpx.dptasker.model.*
import java.time.*
import kotlinx.coroutines.launch

private fun duration(seconds: Long): String =
    "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)

@Composable
private fun measured(timer: TimerEntity?): Long {
    val repo = TaskerApp.graph(LocalContext.current).repository
    val tick = rememberNowMillis(1000)
    return remember(timer, tick) {
        (timer?.millis(SystemClock.elapsedRealtime(), repo.bootCount()) ?: 0L) / 1000
    }
}

@Composable
internal fun TimerStrip(task: Task, timer: TimerEntity, click: () -> Unit) {
    FilledTonalButton(onClick = click, modifier = Modifier.fillMaxWidth()) {
        Text(task.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(duration(measured(timer)))
    }
}

@Composable
internal fun TimerPage(task: Task, snackbar: SnackbarHostState, close: () -> Unit) {
    val context = LocalContext.current
    val repo = TaskerApp.graph(context).repository
    val session by repo.timer.collectAsStateWithLifecycle(null)
    val other = session?.takeIf { it.taskId != task.id }
    val current = session?.takeIf { it.taskId == task.id }
    val seconds = measured(current)
    val running = current?.start != null && current.boot == repo.bootCount()
    val tasks by repo.tasks.collectAsStateWithLifecycle(emptyList())
    var cancel by rememberSaveable { mutableStateOf(false) }
    var archive by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun finish(remove: Boolean) {
        markDone(context, TaskerApp.scope, snackbar, task, remove)
        close()
    }
    FormPage("Таймер", close) {
        Text(task.title, style = MaterialTheme.typography.headlineSmall)
        if (other != null) {
            val name = tasks.find { it.id == other.taskId }?.title.orEmpty()
            Text("Сначала завершите другой замер · $name")
            return@FormPage
        }
        val planned = task.plan?.minutes
        Text(planned?.let { "Запланировано · $it мин" } ?: "Без оценки времени")
        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = {
                    if (planned == null) 0f else (seconds / (60f * planned)).coerceAtMost(1f)
                },
                modifier = Modifier.size(216.dp),
                strokeWidth = 8.dp,
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(duration(seconds), style = MaterialTheme.typography.headlineLarge)
                Text(
                    if (running) "Идёт отсчёт"
                    else if (current == null) "Готов к старту" else "На паузе"
                )
            }
        }
        if (current != null && current.boot != repo.bootCount() && current.start != null) {
            var extra by rememberSaveable { mutableStateOf("") }
            Text(
                "После перезагрузки остались только завершённые отрезки. Можно добавить пропущенное время перед продолжением."
            )
            OutlinedTextField(
                extra,
                { extra = it.take(4).filter(Char::isDigit) },
                label = { Text("Добавить минут") },
                singleLine = true,
            )
            val minutes = extra.toIntOrNull() ?: 0
            TextButton(
                onClick = { persistLater { repo.correctTimer(task.id, minutes * 60L) } },
                enabled = minutes in 1..1440,
            ) {
                Text("Добавить к замеру")
            }
        }
        Button(
            onClick = { scope.launch { persist { repo.toggleTimer(task.id) } } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (current == null) "Начать" else if (running) "Пауза" else "Продолжить")
        }
        if (current != null) {
            FilledTonalButton(onClick = { finish(false) }, modifier = Modifier.fillMaxWidth()) {
                Text("Завершить задачу")
            }
            TextButton(onClick = { archive = true }) { Text("Завершить и в архив") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = close) { Text("Свернуть") }
                TextButton(onClick = { cancel = true }) { Text("Сбросить замер") }
            }
        } else TextButton(onClick = { finish(false) }) { Text("Выполнить без таймера") }
    }
    if (cancel || archive)
        AlertDialog(
            onDismissRequest = {
                cancel = false
                archive = false
            },
            title = {
                Text(if (archive) "Завершить и убрать в архив?" else "Сбросить время без отметки?")
            },
            text = {
                if (archive)
                    Text("Задача и история сохранятся. Напоминания и повторы будут приостановлены.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (archive) finish(true)
                        else {
                            persistLater { repo.cancelTimer(task.id) }
                            close()
                        }
                    }
                ) {
                    Text(if (archive) "Завершить" else "Сбросить")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        cancel = false
                        archive = false
                    }
                ) {
                    Text("Отмена")
                }
            },
        )
}

@Composable
internal fun ArchivePage(close: () -> Unit) {
    val repo = TaskerApp.graph(LocalContext.current).repository
    val all by repo.allTasks.collectAsStateWithLifecycle(emptyList())
    val archived = all.filter { it.archived }
    FormPage("Архив", close) {
        if (archived.isEmpty()) Text("Здесь сохраняются задачи с историей.")
        archived.forEach { t ->
            OptionRow(t.title, "Восстановить", AppIcons.TaskDone) {
                persistLater { repo.archive(t.id, false) }
            }
        }
    }
}

@Composable
internal fun RandomPicker(
    tasks: List<Task>,
    done: Set<String>,
    close: () -> Unit,
    select: (Task) -> Unit,
) {
    val today = rememberToday()
    val now = LocalTime.now().toSecondOfDay() / 60
    val completed = done + tasks.filter { it.done }.map { it.id }
    val schedule by
        TaskerApp.graph(LocalContext.current).repository.schedule.collectAsStateWithLifecycle(null)
    val todayPlan = schedule?.takeIf { it.date == today }
    val busy =
        todayPlan?.busy.orEmpty() +
            tasks
                .filter {
                    !it.done &&
                        !it.archived &&
                        (it.date == null || it.date!! <= today) &&
                        it.id !in completed
                }
                .mapNotNull { t ->
                    t.plan?.let { p -> p.fixed?.let { Window(it, it + p.minutes) } }
                }
    val next = busy.filter { it.end > now }.minOfOrNull { it.start } ?: 1440
    val candidates =
        tasks.filter { t ->
            val p = t.plan
            now < next &&
                t.id !in completed &&
                !t.done &&
                !t.archived &&
                (t.date == null || t.date!! <= today) &&
                p?.fixed == null &&
                (p?.after == null || p.after in completed) &&
                (p == null ||
                    (now + p.minutes <= next &&
                        (p.windows.isEmpty() ||
                            p.windows.any { it.start <= now && it.end >= now + p.minutes })))
        }
    var selected by remember(candidates) { mutableStateOf(candidates.randomOrNull()) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Случайная задача") },
        text = { Text(selected?.title ?: "Нет доступных дел без фиксированного начала.") },
        confirmButton = {
            selected?.let { t -> Button(onClick = { select(t) }) { Text("Таймер") } }
        },
        dismissButton = {
            Row {
                if (candidates.size > 1)
                    TextButton(
                        onClick = { selected = candidates.filterNot { it == selected }.random() }
                    ) {
                        Text("Другая")
                    }
                TextButton(onClick = close) { Text("Закрыть") }
            }
        },
    )
}

@Composable
internal fun JournalRows(tasks: List<Task>, rows: List<TaskMark>) {
    if (rows.isEmpty()) Text("Пока нет отметок")
    val names = tasks.associateBy { it.id }
    for (m in rows.asReversed()) MarkRow(m, names[m.taskId])
}

@Composable
private fun MarkRow(m: TaskMark, task: Task?, shownDay: LocalDate? = null) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(m.title ?: task?.title ?: "Архивная запись")
            val time =
                when {
                    m.id.startsWith("pyd-") ->
                        if (m.seconds != null) "Импорт · сумма за день" else "Импорт"
                    shownDay != null && shownDay != m.day() -> "Завершено ${m.day()}"
                    else ->
                        Instant.ofEpochMilli(m.at)
                            .atZone(ZoneId.systemDefault())
                            .toLocalTime()
                            .withSecond(0)
                            .withNano(0)
                            .toString()
                }
            Text(
                listOfNotNull(
                        time,
                        m.planned
                            ?.takeIf { shownDay == null || shownDay == m.day() }
                            ?.let { "План · $it мин" },
                        "Архив".takeIf { task == null || task.archived },
                    )
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            m.seconds?.let(::duration) ?: "Без замера",
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun HistoryScreen(tasks: List<Task>, marks: List<TaskMark>, timed: Boolean) {
    val all by
        TaskerApp.graph(LocalContext.current).repository.allTasks.collectAsStateWithLifecycle(tasks)
    val today = rememberToday()
    val names = remember(all) { all.associateBy { it.id } }
    val days =
        remember(marks, timed) {
            val grouped = sortedMapOf<LocalDate, MutableList<TaskMark>>(reverseOrder())
            for (m in marks.asReversed()) {
                if (timed && m.seconds == null) continue
                val parts = if (timed) m.byDay?.seconds() else null
                if (parts == null) grouped.getOrPut(m.day()) { mutableListOf() }.add(m)
                else
                    for ((date, seconds) in parts) {
                        grouped
                            .getOrPut(date) { mutableListOf() }
                            .add(m.copy(seconds = seconds, byDay = null))
                    }
            }
            grouped
        }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (timed && marks.isNotEmpty())
            item {
                Text(
                    "С замером · ${marks.count { it.seconds != null }} из ${marks.size}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
        if (days.isEmpty())
            item { Text(if (timed) "Завершите задачу с таймером." else "Пока нет отметок.") }
        for ((day, entries) in days) {
            item {
                val total = entries.sumOf { it.seconds ?: 0L }
                Text(
                    (if (day == today) "Сегодня" else day.toString()) +
                        " · " +
                        if (timed) duration(total) else "Отметок · ${entries.size}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(entries, key = { "$day/${it.id}" }) { MarkRow(it, names[it.taskId], day) }
        }
    }
}
