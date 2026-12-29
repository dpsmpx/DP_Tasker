package com.dpsmpx.dptasker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.dpsmpx.dptasker.model.*
import com.dpsmpx.dptasker.platform.TaskCalendar
import java.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DayDefaults() {
    val context = LocalContext.current
    val settings = TaskerApp.graph(context).settings
    val p by settings.state.collectAsStateWithLifecycle()
    Column(Modifier.padding(12.dp)) {
        TimeField("Начало дня", p.dayStart) { value ->
            settings.update { it.copy(dayStart = value) }
        }
        TimeField("Конец дня", p.dayEnd) { value -> settings.update { it.copy(dayEnd = value) } }
        ChoiceStepper("Перерыв", listOf(0, 5, 10, 15, 30, 60), p.dayGap, { "$it мин" }) { value ->
            settings.update { it.copy(dayGap = value) }
        }
        Text(
            "Если конец раньше начала, день закончится завтра.",
            style = MaterialTheme.typography.bodySmall,
        )
        val granted =
            context.checkSelfPermission(android.Manifest.permission.READ_CALENDAR) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        Text(
            if (granted) "Чтение календаря разрешено."
            else "Доступ к календарю можно разрешить при выборе встреч.",
            Modifier.padding(top = 16.dp),
        )
        Text(
            "Сегодня → План → Параметры дня → Добавить из календаря. Занятое время можно ввести вручную.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun ColumnScope.DayPlanScreen(
    tasks: List<Task>,
    marks: List<TaskMark>,
    today: LocalDate,
    saved: Schedule?,
    snackbar: SnackbarHostState,
    edit: (Task) -> Unit,
    timer: (Task) -> Unit,
    planner: SchedulePlanner = DayPlanner,
) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val schedule = saved?.takeIf { it.date == today }
    var preview by rememberSaveable(today) { mutableStateOf(false) }
    var options by rememberSaveable { mutableStateOf(false) }
    var missing by rememberSaveable { mutableStateOf(false) }
    var partial by rememberSaveable { mutableStateOf(false) }
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var hoursEdit by rememberSaveable(today) { mutableStateOf<List<Int>?>(null) }
    val hours =
        hoursEdit?.let { DayHours(it[0], it[1], it[2]) }
            ?: schedule?.hours
            ?: DayHours(prefs.dayStart, prefs.dayEnd, prefs.dayGap)
    var busyEdit by rememberSaveable(today) { mutableStateOf<List<Int>?>(null) }
    val busy = busyEdit ?: schedule?.busy.orEmpty().flatMap { listOf(it.start, it.end) }
    val occupied = busy.chunked(2).map { Window(it[0], it[1]) }
    var excludeEdit by rememberSaveable(today) { mutableStateOf<List<String>?>(null) }
    val excluded = excludeEdit?.toSet() ?: schedule?.excluded.orEmpty()
    var overrides by rememberSaveable(today) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var calendarStatus by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    val calendar =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) calendarStatus = "Нет доступа. Время можно добавить вручную."
            else
                scope.launch {
                    reading = true
                    try {
                        val own = tasks.mapNotNull { it.eventId }.toSet()
                        val windows =
                            withContext(Dispatchers.IO) {
                                TaskCalendar.busyToday(context, today, own)
                            }
                        if (options && LocalDate.now() == today) {
                            val updated = (occupied + windows).distinct().sortedBy { it.start }
                            busyEdit = updated.flatMap { listOf(it.start, it.end) }
                            calendarStatus =
                                "Добавлено интервалов · ${updated.size - occupied.size}"
                        }
                    } catch (_: Exception) {
                        calendarStatus =
                            "Не удалось прочитать календарь. Добавьте интервал вручную."
                    } finally {
                        reading = false
                    }
                }
        }
    val now = rememberNowMillis(60000)
    val minute =
        Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 60
    val finished =
        marks.filter { it.onDay(today) }.map { it.taskId }.toSet() +
            tasks.filter { it.done }.map { it.id }
    val available =
        tasks.filter { !it.done && it.id !in finished && (it.date == null || it.date!! <= today) }
    val pool = available.filter { it.plan != null }
    val candidates = pool.filter { it.plan?.required == true || it.id !in excluded }
    val names = available.associateBy { it.id }
    val yesterday = today.minusDays(1)
    val doneYesterday =
        remember(marks, yesterday) {
            marks.filter { it.onDay(yesterday) }.mapTo(hashSetOf()) { it.taskId }
        }
    val accepted =
        saved?.blocksOn(today, minute, doneYesterday).orEmpty().filter {
            names[it.id]?.plan != null
        }
    val pending = preview || schedule == null
    // A block retained from yesterday is already committed, even at exactly 00:00.
    val retained = accepted.filter { it.carriedFrom != null || it.start < minute }
    val after =
        maxOf(
            minute,
            hours.start,
            retained.maxOfOrNull { it.end + maxOf(hours.gap, names[it.id]?.plan?.pause ?: 0) } ?: 0,
        )
    val until = hours.until
    val future = candidates.filter { t -> retained.none { it.id == t.id } }
    val plannedIds = future.mapTo(hashSetOf()) { it.id }
    val pins =
        accepted.filter { b ->
            b.locked && b.start >= minute && b.id in plannedIds && names[b.id]?.plan?.fixed == null
        }
    var extended by rememberSaveable(today) { mutableStateOf(false) }
    val pinnedIds = pins.map { it.id }.toSet()
    val exceptions = schedule?.exceptions.orEmpty()
    val extras =
        (overrides - pinnedIds) +
            pins.filter { it.id in exceptions }.associate { it.id to it.start }
    val input =
        listOf(
            future,
            after,
            until,
            hours.gap,
            busy,
            pins,
            finished,
            extras,
            pending,
            accepted,
            extended,
        )
    var draft by remember(input) { mutableStateOf<Draft?>(null) }
    LaunchedEffect(input) {
        if (pending)
            draft =
                withContext(Dispatchers.Default) {
                    planner.arrange(
                        future.map { t ->
                            val start = extras[t.id]?.takeIf { t.plan?.fixed == null }
                            if (start == null) t
                            else t.copy(plan = t.plan!!.copy(fixed = start, windows = emptyList()))
                        },
                        today,
                        after.coerceAtMost(2880),
                        until,
                        hours.gap,
                        occupied,
                        pins,
                        finished + retained.map { it.id },
                        previous = accepted,
                        limit = if (extended) 60000 else 12000,
                    )
                }
    }
    val result = draft
    val blocks = if (pending) retained + result?.blocks.orEmpty() else accepted
    val omitted =
        if (pending) result?.missing.orEmpty()
        else
            candidates
                .filter { t -> accepted.none { it.id == t.id } }
                .associate { it.id to "Нет в принятом плане" }
    val valid = result?.acceptable(future) == true && pins.none { it.id in omitted }
    fun apply() {
        if (!valid) return
        scope.launch {
            persist {
                val keep =
                    blocks
                        .filter { it.id in extras || (it.id in exceptions && it in retained) }
                        .map { it.id }
                        .toSet()
                graph.repository.applyPlan(Schedule(today, blocks, occupied, excluded, hours, keep))
            }
            preview = false
            hoursEdit = null
            busyEdit = null
            excludeEdit = null
            overrides = emptyMap()
            snackbar.showSnackbar("План принят")
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (pending) "Черновик" else "План дня") +
                " · ${blocks.size} из ${blocks.size+omitted.size}",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
        )
        if (schedule != null)
            TextButton(
                onClick = {
                    preview = !preview
                    overrides = emptyMap()
                    busyEdit = null
                    excludeEdit = null
                    hoursEdit = null
                }
            ) {
                Text(if (preview) "Отмена" else "Пересчитать")
            }
        IconButton(onClick = { options = true }) { Icon(AppIcons.Settings, "Параметры дня") }
    }
    LazyColumn(
        Modifier.fillMaxWidth().weight(1f),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        if (result?.limited == true)
            item {
                Text(
                    if (valid) "Найден допустимый план. Возможны другие варианты."
                    else "Достигнут лимит поиска. Прежний план сохранён.",
                    Modifier.padding(8.dp),
                )
                if (!extended && future.size <= 160)
                    TextButton(onClick = { extended = true }) {
                        Text("Повторить с большим лимитом")
                    }
                else
                    Text(
                        "Сократите выбор или уточните окна в параметрах дня.",
                        style = MaterialTheme.typography.bodySmall,
                    )
            }
        if (pending && result == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (blocks.isEmpty() && omitted.isEmpty() && (!pending || result != null))
            item {
                Text(
                    "Откройте задачу и задайте длительность в «Планировании».",
                    Modifier.padding(12.dp),
                )
                OptionRow("Выбрать задачи", icon = AppIcons.Add) { options = true }
            }
        items(blocks.size, key = { blocks[it].id }) { index ->
            val b = blocks[index]
            val previousEnd = blocks.getOrNull(index - 1)?.end
            if (previousEnd != null && previousEnd < b.start) {
                val label =
                    if (occupied.any { it.start < b.start && it.end > previousEnd })
                        "Есть занятое время"
                    else "Перерыв"
                Text(
                    "$label · ${b.start - previousEnd} мин",
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val t = names[b.id] ?: return@items
            Surface(
                shape = RoundedCornerShape(14.dp),
                color =
                    if (minute in b.start until b.end) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { focus = b.id }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(clock(b.start), style = MaterialTheme.typography.titleSmall)
                        Text(clock(b.end), style = MaterialTheme.typography.bodySmall)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val prev = accepted.find { it.id == t.id }
                        val hint =
                            when {
                                b.carriedFrom != null -> "Из вчерашнего плана"
                                pending && prev != null && prev.start != b.start ->
                                    "Было · ${clock(prev.start)}"
                                b.id in extras || b.id in exceptions && b.locked ->
                                    "Закреплено на сегодня"
                                b.locked -> "Закреплено"
                                t.time != null -> "Срок · ${t.time}"
                                else -> "${b.end-b.start} мин"
                            }
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (!pending && prefs.showTimer)
                        IconButton(onClick = { timer(t) }) { Icon(AppIcons.Play, "Таймер") }
                }
            }
        }
    }
    if (omitted.isNotEmpty())
        FilledTonalButton(
            onClick = { missing = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            Text(
                "Вне плана · ${omitted.size}   " + names[omitted.keys.first()]?.title.orEmpty(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    if (
        pending &&
            result != null &&
            (future.isNotEmpty() ||
                retained.isNotEmpty() ||
                schedule != null ||
                occupied.isNotEmpty())
    )
        Button(
            onClick = {
                when {
                    !valid -> missing = true
                    omitted.isNotEmpty() -> partial = true
                    else -> apply()
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(if (!valid) "Разобрать конфликт" else "Применить план")
        }

    if (options)
        FormPage(
            "Параметры дня",
            {
                options = false
                busyEdit = null
                excludeEdit = null
                hoursEdit = null
            },
            {
                options = false
                preview = true
            },
        ) {
            Text("Только на сегодня", style = MaterialTheme.typography.titleMedium)
            FlowRow {
                TimeField("С", hours.start) { hoursEdit = listOf(it, hours.end, hours.gap) }
                TimeField("До", hours.until) { hoursEdit = listOf(hours.start, it, hours.gap) }
            }
            ChoiceStepper("Перерыв", listOf(0, 5, 10, 15, 30, 60), hours.gap, { "$it мин" }) {
                hoursEdit = listOf(hours.start, hours.end, it)
            }
            Text("Занято сегодня")
            Text(
                "Можно добавить время встреч из видимых календарей без названий и событий на весь день. Интервалы сохранятся с планом.",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(
                onClick = { calendar.launch(android.Manifest.permission.READ_CALENDAR) },
                enabled = !reading,
            ) {
                Text("Добавить из календаря")
            }
            if (calendarStatus.isNotEmpty())
                Text(calendarStatus, style = MaterialTheme.typography.bodySmall)
            busy.chunked(2).forEachIndexed { index, pair ->
                FlowRow {
                    TimeField("С", pair.first()) { v ->
                        if (v < pair.last())
                            busyEdit = busy.toMutableList().apply { set(index * 2, v) }
                    }
                    TimeField("До", pair.last()) { v ->
                        if (v == 0 || v > pair.first())
                            busyEdit =
                                busy.toMutableList().apply {
                                    set(index * 2 + 1, if (v == 0) 1440 else v)
                                }
                    }
                    IconButton(
                        onClick = { busyEdit = busy.filterIndexed { i, _ -> i / 2 != index } }
                    ) {
                        Icon(AppIcons.Remove, "Убрать")
                    }
                }
            }
            TextButton(onClick = { busyEdit = busy + listOf(780, 840) }) {
                Text("+ Занятый интервал")
            }
            Text("Участие в плане")
            for (t in available) {
                val p = t.plan
                if (retained.any { it.id == t.id && it.carriedFrom != null })
                    Text(t.title + " · Из вчерашнего плана")
                else if (retained.any { it.id == t.id }) Text(t.title + " · Началось")
                else if (p == null)
                    OptionRow(t.title, "Задать длительность") {
                        options = false
                        preview = true
                        edit(t)
                    }
                else if (p.required || pins.any { it.id == t.id })
                    OptionRow(t.title, "Обязательно или закреплено") {
                        options = false
                        edit(t)
                    }
                else
                    SwitchRow(t.title, t in candidates) {
                        excludeEdit = (if (it) excluded - t.id else excluded + t.id).toList()
                    }
            }
        }
    if (missing)
        FormPage("Вне плана", { missing = false }) {
            for ((key, why) in omitted) {
                val t = names[key] ?: continue
                OptionRow(t.title, why) {
                    missing = false
                    preview = true
                    edit(t)
                }
                result?.alternatives?.get(key)?.let { slot ->
                    OutlinedButton(
                        onClick = {
                            overrides = overrides + (key to slot.start)
                            preview = true
                            missing = false
                        }
                    ) {
                        Text("Только сегодня · ${clock(slot.start)} – ${clock(slot.end)}")
                    }
                }
                if (key in overrides)
                    TextButton(
                        onClick = {
                            overrides = overrides - key
                            missing = false
                        }
                    ) {
                        Text("Вернуть обычные условия")
                    }
                if (t.plan?.fixed == null && pins.none { it.id == key })
                    TimeField("На сегодня", overrides[key] ?: maxOf(minute, 1080)) {
                        overrides = overrides + (key to it)
                        preview = true
                        missing = false
                    }
            }
        }
    if (partial)
        AlertDialog(
            onDismissRequest = { partial = false },
            title = { Text("Принять часть плана?") },
            text = { Text("Остальные дела останутся в списке без интервала.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        partial = false
                        apply()
                    }
                ) {
                    Text("Применить")
                }
            },
            dismissButton = { TextButton(onClick = { partial = false }) { Text("Отмена") } },
        )
    val b = blocks.find { it.id == focus }
    if (b != null) {
        val t = names.getValue(b.id)
        AlertDialog(
            onDismissRequest = { focus = null },
            title = { Text(t.title) },
            text = {
                Column {
                    val original = b.carriedFrom
                    val beganYesterday = original != null && original.toLocalDate() < today
                    val start =
                        if (original == null) b.start
                        else original.toLocalTime().toSecondOfDay() / 60
                    val elapsed = b.end - start + if (beganYesterday) 1440 else 0
                    Text(
                        (if (beganYesterday) "Вчера " else "") +
                            clock(start) +
                            " – " +
                            clock(b.end) +
                            " · $elapsed мин"
                    )
                    if (
                        !pending && original == null && t.plan?.fixed == null && b.start >= minute
                    ) {
                        TextButton(
                            onClick = {
                                persistLater {
                                    graph.repository.applyPlan(
                                        Schedule(
                                            today,
                                            accepted.map {
                                                if (it.id == b.id) it.copy(locked = !b.locked)
                                                else it
                                            },
                                            occupied,
                                            excluded,
                                            hours,
                                            if (b.locked) exceptions - b.id else exceptions,
                                        )
                                    )
                                }
                                focus = null
                            }
                        ) {
                            Text(if (b.locked) "Открепить" else "Закрепить")
                        }
                    }
                    if (!pending && !b.locked && b.start >= minute)
                        TimeField("Перенести", b.start) {
                            overrides = overrides + (b.id to it)
                            preview = true
                            focus = null
                        }
                    if (!pending)
                        TextButton(
                            onClick = {
                                focus = null
                                markDone(context, scope, snackbar, t)
                            }
                        ) {
                            Text("Выполнено")
                        }
                    TextButton(
                        onClick = {
                            focus = null
                            edit(t)
                        }
                    ) {
                        Text("Изменить задачу")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        focus = null
                        timer(t)
                    }
                ) {
                    Text("Таймер")
                }
            },
        )
    }
}
