package com.dpsmpx.dptasker.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import com.dpsmpx.dptasker.platform.TimeText
import java.time.*
import kotlinx.coroutines.CancellationException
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

// A nightly repeat can appear once as a continuation and once as this day's own slot.
private val Block.planKey: String
    get() = if (carriedFrom == null) "own:$id" else "carry:$id"

@Composable
internal fun ColumnScope.DayPlanScreen(
    tasks: List<Task>,
    marks: List<TaskMark>,
    date: LocalDate,
    today: LocalDate,
    window: PlanWindow,
    assignments: Map<String, LocalDate>,
    snackbar: SnackbarHostState,
    edit: (Task) -> Unit,
    timer: (Task) -> Unit,
    modified: (Boolean) -> Unit,
    reload: () -> Unit,
) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val schedule = window.current
    val isToday = date == today
    val dayLabel = TimeText.date(context, date)
    val write = rememberDraftWriter()
    var confirmClear by remember { mutableStateOf<PlanWindow?>(null) }
    var preview by rememberSaveable(date) { mutableStateOf(false) }
    var options by rememberSaveable { mutableStateOf(false) }
    var missing by rememberSaveable { mutableStateOf(false) }
    var partial by rememberSaveable { mutableStateOf(false) }
    var focus by rememberSaveable { mutableStateOf<String?>(null) }
    var hoursEdit by rememberSaveable(date) { mutableStateOf<List<Int>?>(null) }
    val hours =
        hoursEdit?.let { DayHours(it[0], it[1], it[2]) }
            ?: schedule?.hours
            ?: DayHours(prefs.dayStart, prefs.dayEnd, prefs.dayGap)
    var busyEdit by rememberSaveable(date) { mutableStateOf<List<Int>?>(null) }
    val busy = busyEdit ?: schedule?.busy.orEmpty().flatMap { listOf(it.start, it.end) }
    val occupied = busy.chunked(2).map { Window(it[0], it[1]) }
    var excludeEdit by rememberSaveable(date) { mutableStateOf<List<String>?>(null) }
    val excluded = excludeEdit?.toSet() ?: schedule?.excluded.orEmpty()
    var overrides by rememberSaveable(date) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    SideEffect {
        modified(
            preview ||
                hoursEdit != null ||
                busyEdit != null ||
                excludeEdit != null ||
                overrides.isNotEmpty()
        )
    }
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
                            withContext(Dispatchers.IO) { TaskCalendar.busyOn(context, date, own, hours.until) }
                        if (options) {
                            val updated = (occupied + windows).distinct().sortedBy { it.start }
                            busyEdit = updated.flatMap { listOf(it.start, it.end) }
                            calendarStatus =
                                "Добавлено интервалов · ${updated.size - occupied.size}"
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        calendarStatus =
                            "Не удалось прочитать календарь. Добавьте интервал вручную."
                    } finally {
                        reading = false
                    }
                }
        }
    val minute =
        if (isToday)
            Instant.ofEpochMilli(rememberNowMillis(60000))
                .atZone(ZoneId.systemDefault())
                .toLocalTime()
                .toSecondOfDay() / 60
        else 0
    val day =
        remember(date, window, tasks, marks, minute, assignments) {
            fun done(on: LocalDate) = marks.filter { it.onDay(on) }.mapTo(hashSetOf()) { it.taskId }
            planningDay(
                date,
                window,
                tasks,
                done(date),
                done(date.minusDays(1)),
                minute,
                assignments,
            )
        }
    val finished = day.finished + day.earlier
    val available = day.tasks
    val pool = available.filter { it.plan != null }
    val candidates = pool.filter { it.plan?.required == true || it.id !in excluded }
    val names = remember(tasks) { tasks.associateBy { it.id } }
    val accepted = day.accepted
    val pending = preview || schedule == null
    val retained = accepted.filter { it.start < minute }
    val barriers = day.obstacles(occupied, hours.gap)
    val after =
        maxOf(
            minute,
            hours.start,
            retained.maxOfOrNull { it.end + maxOf(hours.gap, names[it.id]?.plan?.pause ?: 0) } ?: 0,
        )
    val until = window.until(hours, day.activeIds)
    val future = candidates.filter { t -> retained.none { it.id == t.id } }
    val plannedIds = future.mapTo(hashSetOf()) { it.id }
    val pins =
        accepted.filter { b ->
            b.locked && b.start >= minute && b.id in plannedIds && names[b.id]?.plan?.fixed == null
        }
    var extended by rememberSaveable(date) { mutableStateOf(false) }
    val pinnedIds = pins.map { it.id }.toSet()
    val exceptions = schedule?.exceptions.orEmpty()
    val extras =
        (overrides - pinnedIds) +
            pins.filter { it.id in exceptions }.associate { it.id to it.start }
    val predecessorEnds = day.predecessorEnds(hours.gap)
    val input =
        listOf(
            future,
            after,
            until,
            hours.gap,
            barriers,
            predecessorEnds,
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
                    DayPlanner.arrange(
                        future.map { task ->
                            val t = task.onPlanningDate(date)
                            val start = extras[t.id]?.takeIf { t.plan?.fixed == null }
                            if (start == null) t
                            else t.copy(plan = t.plan!!.copy(fixed = start, windows = emptyList()))
                        },
                        date,
                        after.coerceAtMost(2880),
                        until,
                        hours.gap,
                        barriers,
                        pins,
                        finished + retained.map { it.id },
                        previous = accepted,
                        predecessorEnds = predecessorEnds,
                        limit = if (extended) 60000 else 12000,
                    )
                }
    }
    val result = draft
    val blocks = if (pending) retained + result?.blocks.orEmpty() else accepted
    val displayed = (day.carried + blocks).sortedBy { it.start }
    val omitted =
        if (pending) result?.missing.orEmpty()
        else
            candidates
                .filter { t -> accepted.none { it.id == t.id } }
                .associate { it.id to "Нет в принятом плане" }
    val valid = result?.acceptable(future) == true && pins.none { it.id in omitted }
    fun save(plan: Schedule, message: String) {
        write({
            check(graph.repository.applyPlan(plan, window, tasks)) {
                "План или задачи изменились. Повторите расчёт."
            }
        }) {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            reload()
        }
    }
    fun apply() {
        if (!valid) return
        val keep =
            blocks
                .filter { it.id in extras || (it.id in exceptions && it in retained) }
                .mapTo(hashSetOf()) { it.id }
        save(Schedule(date, blocks, occupied, excluded, hours, keep), "План принят · $dayLabel")
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            (if (pending) "Черновик" else "План дня") +
                " · ${displayed.size} из ${displayed.size+omitted.size}",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
        )
        if (schedule != null || preview)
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
        if (displayed.isEmpty() && omitted.isEmpty() && (!pending || result != null))
            item {
                Text(
                    "Откройте задачу и задайте длительность в «Планировании».",
                    Modifier.padding(12.dp),
                )
                OptionRow("Выбрать задачи", icon = AppIcons.Add) { options = true }
            }
        items(displayed.size, key = { displayed[it].planKey }) { index ->
            val b = displayed[index]
            val previousEnd = displayed.getOrNull(index - 1)?.end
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
                    if (isToday && minute in b.start until b.end)
                        MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { focus = b.planKey }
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
                                b.carriedFrom != null -> "Из плана накануне"
                                pending && prev != null && prev.start != b.start ->
                                    "Было · ${clock(prev.start)}"
                                b.id in extras || b.id in exceptions && b.locked ->
                                    "Закреплено на этот день"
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
                    if (isToday && b.carriedFrom == null && !pending && prefs.showTimer)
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
                hoursEdit != null ||
                excludeEdit != null ||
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(dayLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (schedule != null)
                    TextButton(onClick = { confirmClear = window }) {
                        Text("Очистить план", color = MaterialTheme.colorScheme.error)
                    }
            }
            FlowRow {
                TimeField("С", hours.start) { hoursEdit = listOf(it, hours.end, hours.gap) }
                TimeField("До", hours.until) { hoursEdit = listOf(hours.start, it, hours.gap) }
            }
            ChoiceStepper("Перерыв", listOf(0, 5, 10, 15, 30, 60), hours.gap, { "$it мин" }) {
                hoursEdit = listOf(hours.start, hours.end, it)
            }
            Text("Занятое время")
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
                val offset = if (pair.first() >= 1440) 1440 else 0
                fun changeBusy(start: Int, end: Int) {
                    if (end !in start + 1..minOf(2880, start + 1440)) return
                    busyEdit = busy.toMutableList().apply {
                        set(index * 2, start)
                        set(index * 2 + 1, end)
                    }
                }
                FlowRow {
                    TimeField("С", pair.first()) { v -> changeBusy(offset + v, pair.last()) }
                    TimeField("До", pair.last()) { v ->
                        val sameDay = offset + v
                        val end = if (sameDay <= pair.first()) sameDay + 1440 else sameDay
                        changeBusy(pair.first(), end)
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
            if (hours.until > 1440) {
                TextButton(onClick = { busyEdit = busy + listOf(1440, 1500) }) {
                    Text("+ Интервал после полуночи")
                }
            }
            Text("Участие в плане")
            for (t in available) {
                val p = t.plan
                if (retained.any { it.id == t.id }) Text(t.title + " · Началось")
                else if (p == null)
                    OptionRow(t.title, "Задать длительность") {
                        options = false
                        preview = true
                        edit(t)
                    }
                else if (p.required || pins.any { it.id == t.id })
                    OptionRow(t.title, "Обязательно или закреплено") {
                        options = false
                        preview = true
                        edit(t)
                    }
                else
                    SwitchRow(t.title, t in candidates) {
                        excludeEdit = (if (it) excluded - t.id else excluded + t.id).toList()
                    }
            }
        }
    confirmClear?.let { expected ->
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            title = { Text("Очистить план на $dayLabel?") },
            text = {
                Text(
                    "Удалятся интервалы, занятое время и настройки только этого дня. Задачи и планы на другие даты останутся."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = null
                        write({
                            check(graph.repository.clearPlan(date, expected)) {
                                "План изменился. Проверьте его и повторите очистку."
                            }
                        }) {
                            Toast.makeText(
                                    context.applicationContext,
                                    "План очищен · $dayLabel",
                                    Toast.LENGTH_SHORT,
                                )
                                .show()
                            reload()
                        }
                    }
                ) {
                    Text("Очистить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = null }) { Text("Отмена") } },
        )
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
                        Text("На этот день · ${clock(slot.start)} – ${clock(slot.end)}")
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
                    TimeField("На этот день", overrides[key] ?: maxOf(minute, 1080)) {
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
    val b = displayed.find { it.planKey == focus }
    if (b != null) {
        val t = names.getValue(b.id)
        val own = b.carriedFrom == null
        val actionable = isToday && !pending && own
        AlertDialog(
            onDismissRequest = { focus = null },
            title = { Text(t.title) },
            text = {
                Column {
                    val original = b.carriedFrom
                    val beganYesterday = original != null && original.toLocalDate() < date
                    val start =
                        if (original == null) b.start
                        else original.toLocalTime().toSecondOfDay() / 60
                    val elapsed = b.end - start + if (beganYesterday) 1440 else 0
                    Text(
                        (if (beganYesterday) "Накануне " else "") +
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
                                val pinned =
                                    accepted.map {
                                        if (it.id == b.id) it.copy(locked = !b.locked) else it
                                    }
                                val keep = if (b.locked) exceptions - b.id else exceptions
                                save(
                                    Schedule(date, pinned, occupied, excluded, hours, keep),
                                    if (b.locked) "Время откреплено" else "Время закреплено",
                                )
                            }
                        ) {
                            Text(if (b.locked) "Открепить" else "Закрепить")
                        }
                    }
                    if (!pending && own && !b.locked && b.start >= minute)
                        TimeField("Перенести", b.start) {
                            overrides = overrides + (b.id to it)
                            preview = true
                            focus = null
                        }
                    if (actionable)
                        TextButton(
                            onClick = {
                                focus = null
                                markDone(context, scope, snackbar, t)
                            }
                        ) {
                            Text("Выполнено")
                        }
                    if (own)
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
                if (actionable && prefs.showTimer)
                    TextButton(
                        onClick = {
                            focus = null
                            timer(t)
                        }
                    ) {
                        Text("Таймер")
                    }
                else TextButton(onClick = { focus = null }) { Text("Закрыть") }
            },
        )
    }
}
