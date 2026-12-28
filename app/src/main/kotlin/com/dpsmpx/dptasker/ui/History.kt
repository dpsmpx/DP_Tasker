package com.dpsmpx.dptasker.ui

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.*
import com.dpsmpx.dptasker.data.TimerEntity
import com.dpsmpx.dptasker.model.*
import com.dpsmpx.dptasker.platform.TimeText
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
private fun MarkRow(
    m: TaskMark,
    task: Task?,
    shownDay: LocalDate? = null,
    seconds: Long? = m.seconds,
) {
    var edit by rememberSaveable(m.id) { mutableStateOf(false) }
    if (edit && task != null) MarkEditor(task, m) { edit = false }
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = task != null && (!m.imported || m.seconds != null)) { edit = true }
            .heightIn(min = 54.dp)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(m.title ?: task?.title ?: "Архивная запись")
            val time =
                when {
                    m.imported -> if (m.seconds != null) "Импорт · сумма за день" else "Импорт"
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
            seconds?.let(::duration) ?: if (m.imported) "—" else "Без замера",
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

@Composable
internal fun HistoryScreen(tasks: List<Task>, marks: List<TaskMark>, timed: Boolean) {
    val context = LocalContext.current
    val all by TaskerApp.graph(context).repository.allTasks.collectAsStateWithLifecycle(tasks)
    val today = rememberToday()
    val names = remember(all) { all.associateBy { it.id } }
    var period by rememberSaveable { mutableStateOf(1) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    val start =
        when (period) {
            0 -> today
            1 -> today.minusDays(6)
            2 -> today.minusDays(29)
            else -> null
        }
    val filter = query.trim()
    val summary by
        produceState<JournalReport?>(null, marks, names, today, start, timed, filter) {
            value =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val rows =
                        if (filter.isEmpty()) marks
                        else
                            marks.filter {
                                it.title?.contains(filter, true) == true ||
                                    names[it.taskId]?.title?.contains(filter, true) == true
                            }
                    journalReport(rows, start, today, timed)
                }
        }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (searching)
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.weight(1f),
                    placeholder = { Text("Поиск по задачам") },
                    singleLine = true,
                )
            else {
                var periods by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { periods = true }) {
                        Text(
                            listOf("Сегодня", "Последние 7 дней", "Последние 30 дней", "Всё время")[
                                period]
                        )
                        Icon(AppIcons.ExpandMore, "Период")
                    }
                    DropdownMenu(expanded = periods, onDismissRequest = { periods = false }) {
                        listOf("Сегодня", "Последние 7 дней", "Последние 30 дней", "Всё время")
                            .forEachIndexed { index, label ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        period = index
                                        periods = false
                                    },
                                )
                            }
                    }
                }
            }
            IconButton(
                onClick = {
                    searching = !searching
                    query = ""
                }
            ) {
                if (searching) Icon(AppIcons.Close, "Закрыть поиск")
                else Icon(AppIcons.Search, "Найти задачу")
            }
            if (!timed)
                IconButton(onClick = { choosing = true }) { Icon(AppIcons.Add, "Добавить отметку") }
        }
        val report = summary
        if (report == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@Column
        }
        key(period, query, timed) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            ) {
                if (timed && (report.completed > 0 || report.days.isNotEmpty()))
                    item {
                        SurfaceCard {
                            Column(
                                Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    "Учтено за период",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    duration(report.totalSeconds),
                                    style = MaterialTheme.typography.headlineMedium,
                                )
                                Text(
                                    "С замером · ${report.measured} из ${report.completed}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (report.compared > 0) {
                                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                    Text(
                                        "С оценкой и замером · ${report.compared}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    FlowRow(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text("План  ${duration(report.plannedSeconds)}")
                                        Text(
                                            "Факт  ${duration(report.actualSeconds)}",
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                if (report.days.isEmpty())
                    item {
                        Text(
                            when {
                                query.isNotBlank() -> "Совпадений за этот период нет."
                                timed -> "За этот период нет замеров."
                                else -> "Нет отметок за этот период. Добавьте запись кнопкой «+»."
                            },
                            Modifier.padding(vertical = 12.dp),
                        )
                    }
                for ((day, entries) in report.days) {
                    item {
                        val total = entries.sumOf { it.seconds ?: 0L }
                        Text(
                            (if (day == today) "Сегодня" else TimeText.date(context, day)) +
                                " · " +
                                if (timed) duration(total) else "Отметок · ${entries.size}",
                            modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(entries, key = { "$day/${it.mark.id}" }) { entry ->
                        MarkRow(entry.mark, names[entry.mark.taskId], day, entry.seconds)
                    }
                }
            }
        }
    }
    if (choosing)
        FormPage("Добавить отметку", { choosing = false }) {
            var filter by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(
                filter,
                { filter = it },
                Modifier.fillMaxWidth(),
                label = { Text("Название задачи") },
                singleLine = true,
            )
            val found = tasks.filter { it.title.contains(filter.trim(), true) }
            if (found.isEmpty()) Text("Задачи не найдены.")
            for (task in found) OptionRow(
                task.title,
                if (task.permanent) "Постоянная" else task.date?.toString().orEmpty(),
            ) {
                choosing = false
                adding = task.id
            }
        }
    names[adding]?.let { task -> MarkEditor(task, null) { adding = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkEditor(task: Task, original: TaskMark?, close: () -> Unit) {
    val context = LocalContext.current
    val repo = TaskerApp.graph(context).repository
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val initial = rememberSaveable { original?.at ?: System.currentTimeMillis() }
    val local = Instant.ofEpochMilli(initial).atZone(zone)
    val originDay = original?.day(zone) ?: local.toLocalDate()
    var date by rememberSaveable { mutableStateOf(originDay) }
    var minute by rememberSaveable { mutableStateOf(local.toLocalTime().toSecondOfDay() / 60) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var measured by rememberSaveable { mutableStateOf(original?.seconds != null) }
    val source = original?.seconds ?: 0
    var hours by rememberSaveable { mutableStateOf((source / 3600).toString()) }
    var minutes by rememberSaveable { mutableStateOf((source / 60 % 60).toString()) }
    var seconds by rememberSaveable { mutableStateOf((source % 60).toString()) }
    var saving by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    val at =
        if (date == originDay && minute == local.toLocalTime().toSecondOfDay() / 60) initial
        else
            date.atStartOfDay().plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli()
    val elapsed =
        if (measured)
            (hours.toLongOrNull() ?: 0) * 3600 +
                (minutes.toLongOrNull() ?: 0) * 60 +
                (seconds.toLongOrNull() ?: 0)
        else null
    val imported = original?.imported == true
    val title = if (original == null) "Новая отметка" else "Изменить отметку"
    FormPage(
        title,
        { if (!saving) close() },
        {
            if (!saving) {
                when {
                    measured &&
                        ((minutes.toIntOrNull() ?: 0) > 59 || (seconds.toIntOrNull() ?: 0) > 59) ->
                        error = "Минуты и секунды должны быть от 0 до 59."
                    at > System.currentTimeMillis() && at != original?.at ->
                        error = "Время выполнения ещё не наступило."
                    else -> {
                        saving = true
                        scope.launch {
                            try {
                                if (persist { repo.recordMark(task.id, original, at, elapsed) })
                                    close()
                                else error = "Запись изменилась. Откройте её заново."
                            } catch (_: Exception) {
                                error = "Не удалось сохранить отметку."
                            } finally {
                                saving = false
                            }
                        }
                    }
                }
            }
        },
    ) {
        Text(original?.title ?: task.title, style = MaterialTheme.typography.titleLarge)
        if (imported) {
            Text("Импорт · $date")
            Text(
                if (original.seconds != null)
                    "Исходный файл содержит только суточную сумму времени. Здесь можно уточнить её за весь день."
                else "В исходном файле нет отдельного замера для этого выполнения."
            )
        } else {
            OptionRow("Дата выполнения", date.toString()) { pickDate = true }
            TimeField("Завершено", minute) { minute = it }
        }
        if (!imported || original.seconds != null) {
            if (imported) Text("Время за день")
            else SwitchRow("Указать длительность", measured) { measured = it }
            if (measured) {
                @Composable
                fun Field(
                    value: String,
                    label: String,
                    mod: Modifier,
                    length: Int,
                    set: (String) -> Unit,
                ) {
                    OutlinedTextField(
                        value,
                        { input -> set(input.filter { it in '0'..'9' }.take(length)) },
                        modifier = mod,
                        label = { Text(label) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(hours, "Часы", Modifier.weight(1f), 6) { hours = it }
                    Field(minutes, "Мин", Modifier.weight(1f), 2) { minutes = it }
                    Field(seconds, "Сек", Modifier.weight(1f), 2) { seconds = it }
                }
            }
        }
        if (original?.byDay != null && (date != originDay || elapsed != original.seconds)) {
            Text(
                "После правки всё время будет отнесено к дате завершения. Прежняя разбивка по дням исчезнет.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (!imported)
            Text(
                "Запись обновит историю и дневной прогресс. Срок, повтор и статус задачи сохранятся.",
                style = MaterialTheme.typography.bodySmall,
            )
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (pickDate) {
        val picker =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        }
                        pickDate = false
                    }
                ) {
                    Text("Выбрать")
                }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Отмена") } },
        ) {
            DatePicker(picker)
        }
    }
}
