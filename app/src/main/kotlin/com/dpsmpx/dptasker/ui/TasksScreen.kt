package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import com.dpsmpx.dptasker.model.Progress
import java.time.ZoneId
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.dpsmpx.dptasker.model.onDay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskHistory
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.model.TaskSort
import com.dpsmpx.dptasker.model.TaskStats
import com.dpsmpx.dptasker.model.TaskTree
import com.dpsmpx.dptasker.persist
import com.dpsmpx.dptasker.persistLater
import java.time.LocalDate
import kotlinx.coroutines.launch

private enum class TasksTab(val title: Int) { ALL(R.string.tasks_tab_all), PERMANENT(R.string.tasks_tab_permanent), CALENDAR(R.string.tasks_tab_calendar), BOARD(R.string.tasks_tab_board) }

/**
 * Раздел «Задачи» (D-033; выбор автора — свой раздел на месте секундомера, вкладки
 * вверху): «Все», «Постоянные», «Доска»; поиск и сортировка; «+» — новая задача.
 */
@Composable
fun TasksScreen(snackbar: SnackbarHostState, initialTab: Int = 0, onPlan: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    // null — ещё не прочитано: список не рисуется, чтобы не мелькало «задач пока нет».
    val loaded by graph.repository.tasks.collectAsStateWithLifecycle(null)
    val loadedMarks by graph.repository.marks.collectAsStateWithLifecycle(null)
    val own = loaded.orEmpty()
    val marks = loadedMarks.orEmpty()
    // Доска, сложность и срочность — за настройкой (D-036, п. 3).
    val advanced = rememberTasksAdvanced()
    val tabs = if (advanced) TasksTab.entries else TasksTab.entries - TasksTab.BOARD
    var chosenTab by rememberSaveable { mutableStateOf(TasksTab.entries[initialTab]) }
    val tab = chosenTab.takeIf { it in tabs } ?: TasksTab.ALL
    var query by rememberSaveable { mutableStateOf("") }
    var allSort by rememberSaveable { mutableStateOf(TaskSort.DUE) }
    var permanentSort by rememberSaveable { mutableStateOf(TaskSort.ELAPSED) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Task?>(null) }
    val today = rememberToday()
    var calendarDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val selectedDay = calendarDay ?: today
    val now = rememberNowMillis(60_000L)
    val byTask = remember(marks) { marks.groupBy { it.taskId }.mapValues { (_, list) -> com.dpsmpx.dptasker.model.historyStats(list) } }
    val last = byTask.mapNotNull { (id, stats) -> stats.last?.let { id to it } }.toMap()
    var random by rememberSaveable { mutableStateOf(false) }
    var archive by rememberSaveable { mutableStateOf(false) }
    var timerTask by remember { mutableStateOf<Task?>(null) }
    val session by graph.repository.timer.collectAsStateWithLifecycle(null)
    val counts = remember(marks,today) { marks.filter { it.onDay(today) }.groupingBy { it.taskId }.eachCount() }
    val scope = rememberCoroutineScope()
    val found = own.filter { TaskTree.matches(it, query) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PrimaryScrollableTabRow(selectedTabIndex = tabs.indexOf(tab), edgePadding = 0.dp) {
                for (item in tabs) Tab(selected = tab == item, onClick = { chosenTab = item; query = "" }, text = { Text(stringResource(item.title)) })
            }
            run {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Поиск по всем задачам",maxLines=1,overflow=TextOverflow.Ellipsis) },
                        trailingIcon = if (query.isEmpty()) null else { { IconButton(onClick={ query="" }) { Icon(AppIcons.Close,"Очистить поиск") } } },
                        leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    if (query.isNotBlank() || tab == TasksTab.ALL || tab == TasksTab.PERMANENT) {
                        SortMenu(if (tab != TasksTab.PERMANENT) allSort else permanentSort, advanced) { sort -> if (tab != TasksTab.PERMANENT) allSort = sort else permanentSort = sort }
                    }
                }
            }
            if (loaded == null || loadedMarks == null) return@Column
            if (tab != TasksTab.CALENDAR) Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { random = true }) { Text("Случайная задача") }
                TextButton(onClick = { archive = true }) { Text("Архив") }
            }
            session?.let { active -> own.find { it.id == active.taskId }?.let { task ->
                TimerStrip(task, active) { timerTask = task }
            } }
            if (query.isNotBlank()) {
                val sort = if (tab == TasksTab.PERMANENT) permanentSort else allSort
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp,end=8.dp)) {
                    item { GroupTitle(if (found.isEmpty()) "Ничего не найдено" else "Все типы · ${found.size}") }
                    items(found.sortedWith(TaskTree.order(sort,last)),key={it.id}) { task ->
                        TaskRow(task,0,emptyList(),false,byTask[task.id],now,today,snackbar,
                            onToggle={},onDone={ markDone(context,scope,snackbar,task) },
                            onOpen={ editing=task }, todayCount=counts[task.id] ?: 0)
                    }
                }
            } else when (tab) {
                TasksTab.ALL -> AllTab(found, query, allSort, last, byTask, now, today, snackbar) { editing = it }
                TasksTab.PERMANENT -> PermanentTab(found.filter { it.permanent }, counts, permanentSort, last, byTask, now, today, snackbar) { editing = it }
                TasksTab.CALENDAR -> CalendarTab(
                    found, now, today, selectedDay, { calendarDay = it.takeUnless { day -> day == today } },
                    counts.keys, snackbar, onPlan,
                ) { editing = it }
                TasksTab.BOARD -> BoardTab(found.filter { !it.done }, last, now, today) { editing = it }
            }
        }
        FloatingActionButton(onClick = { creating = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(AppIcons.Add, contentDescription = stringResource(R.string.tasks_new))
        }
    }
    if (random) RandomPicker(own, marks.filter { it.onDay(today) }.map { it.taskId }.toSet(), { editing = it }, { random=false }) {
        timerTask=it; random=false
    }
    if (archive) ArchivePage { archive=false }
    timerTask?.let { TimerPage(it,snackbar) { timerTask=null } }
    if (creating) TaskEditor(
        null, today, onDismiss = { creating = false }, permanent = tab == TasksTab.PERMANENT,
        initialDate = if (tab == TasksTab.CALENDAR) selectedDay else today,
    )
    editing?.let { task -> TaskEditor(task, today, onDismiss = { editing = null }) }
}

@Composable
private fun SortMenu(sort: TaskSort, advanced: Boolean, onChange: (TaskSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(AppIcons.Sort, contentDescription = stringResource(R.string.tasks_sort)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // Выбранный раньше порядок остаётся в списке и без настройки.
            for (item in TaskSort.entries.filter { advanced || it == sort || (it != TaskSort.URGENCY && it != TaskSort.DIFFICULTY) }) {
                DropdownMenuItem(
                    text = { Text(stringResource(sortName(item))) },
                    leadingIcon = { RadioButton(selected = item == sort, onClick = null) },
                    onClick = {
                        open = false
                        onChange(item)
                    },
                )
            }
        }
    }
}

private fun sortName(sort: TaskSort): Int = when (sort) {
    TaskSort.DUE -> R.string.tasks_sort_due
    TaskSort.ELAPSED -> R.string.tasks_sort_elapsed
    TaskSort.NAME -> R.string.tasks_sort_name
    TaskSort.URGENCY -> R.string.tasks_sort_urgency
    TaskSort.DIFFICULTY -> R.string.tasks_sort_difficulty
}

/** Отметить «сделано»; у постоянной — «Отмечено · Отменить»: отметка снимается. */
internal fun markDone(context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, snackbar: SnackbarHostState, task: Task, archive: Boolean = false) {
    val repository = TaskerApp.graph(context).repository
    val resources = context.resources
    scope.launch {
        val mark = persist { repository.completeTask(task.id, archive, expected = task) } ?: return@launch
        snackbar.currentSnackbarData?.dismiss()
        val result = snackbar.showSnackbar(resources.getString(R.string.tasks_marked, task.title), resources.getString(R.string.undo), duration = SnackbarDuration.Short)
        if (result == SnackbarResult.ActionPerformed) persist {
            repository.undoCompletion(task,mark)
        }
    }
}

/**
 * «Все»: свои задачи группами по сроку — просрочено, сегодня, завтра, позже, без срока,
 * постоянные; подзадачи — под своей задачей, ветки сворачиваются. С поиском или другой
 * сортировкой — одним списком. Ниже — сделанные.
 */
@Composable
private fun AllTab(
    tasks: List<Task>,
    query: String,
    sort: TaskSort,
    last: Map<String, Long>,
    stats: Map<String, TaskStats>,
    now: Long,
    today: LocalDate,
    snackbar: SnackbarHostState,
    onOpen: (Task) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var collapsed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val open = tasks.filter { !it.done }
    val done = tasks.filter { it.done }.sortedByDescending { it.doneAt ?: 0L }
    val order = TaskTree.order(sort, last)
    fun toggle(id: String) {
        collapsed = if (id in collapsed) collapsed - id else collapsed + id
    }
    val sections: List<Pair<Int?, List<Pair<Task, Int>>>> = if (sort == TaskSort.DUE && query.isBlank()) {
        val visible = TaskTree.flatten(open, collapsed.toSet(), order)
        fun group(predicate: (Task) -> Boolean): List<Pair<Task, Int>> {
            var include = false
            return visible.filter { (task, depth) ->
                if (depth == 0) include = predicate(task)
                include
            }
        }
        listOf(
            R.string.tasks_group_overdue to group { !it.permanent && it.date?.let { d -> d < today } == true },
            R.string.tasks_today_short to group { !it.permanent && it.date == today },
            R.string.tasks_tomorrow to group { !it.permanent && it.date == today.plusDays(1) },
            R.string.tasks_group_later to group { !it.permanent && it.date?.let { d -> d > today.plusDays(1) } == true },
            R.string.tasks_no_date to group { !it.permanent && it.date == null },
            R.string.tasks_tab_permanent to group { it.permanent },
        )
    } else {
        listOf(null to TaskTree.flatten(open, collapsed.toSet(), order))
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 96.dp)) {
        if (tasks.isEmpty()) {
            item { Text(stringResource(if (query.isBlank()) R.string.tasks_empty else R.string.tasks_not_found), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        for ((title, rows) in sections) {
            if (rows.isEmpty()) continue
            if (title != null) item(key = "h$title") { GroupTitle(stringResource(title)) }
            items(rows, key = { it.first.id }) { (task, depth) ->
                TaskRow(task, depth, open, collapsed.contains(task.id), stats[task.id], now, today, snackbar, onToggle = { toggle(task.id) }, onDone = { markDone(context, scope, snackbar, task) }, onOpen = { onOpen(task) })
            }
        }
        if (done.isNotEmpty()) {
            item(key = "done") {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { showDone = !showDone }) { Text(stringResource(if (showDone) R.string.tasks_hide_done else R.string.tasks_show_done, done.size)) }
            }
            if (showDone) {
                items(done, key = { "d" + it.id }) { task ->
                    TaskRow(task, 0, tasks, collapsed = false, stats[task.id], now, today, snackbar, onToggle = {}, onDone = {}, onOpen = { onOpen(task) })
                }
            }
        }
    }
}

/**
 * «Постоянные» (выбор автора): задачи, которые не закрываются; у каждой — сколько
 * прошло с прошлой отметки, дольше обычного — выделено. По умолчанию — давно не
 * сделанные сверху.
 */
@Composable
private fun PermanentTab(
    tasks: List<Task>,
    counts: Map<String,Int>,
    sort: TaskSort,
    last: Map<String, Long>,
    stats: Map<String, TaskStats>,
    now: Long,
    today: LocalDate,
    snackbar: SnackbarHostState,
    onOpen: (Task) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var collapsed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val rows = TaskTree.flatten(tasks, collapsed.toSet(), TaskTree.order(sort, last))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 96.dp)) {
        if (rows.isEmpty()) {
            item { Text(stringResource(R.string.tasks_permanent_empty), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(rows, key = { it.first.id }) { (task, depth) ->
            TaskRow(
                task,
                depth,
                tasks,
                task.id in collapsed,
                stats[task.id],
                now,
                today,
                snackbar,
                onToggle = { collapsed = if (task.id in collapsed) collapsed - task.id else collapsed + task.id },
                onDone = { markDone(context, scope, snackbar, task) },
                onOpen = { onOpen(task) },
                todayCount = counts[task.id] ?: 0,
            )
        }
    }
}

@Composable
private fun BoardTab(tasks: List<Task>, last: Map<String, Long>, now: Long, today: LocalDate, onOpen: (Task) -> Unit) {
    var criterion by rememberSaveable { mutableStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<TaskLevel?>(null) }
    val groups = tasks.groupBy { if (criterion == 0) it.urgency else it.difficulty }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Modes(listOf("Срочность","Сложность"),criterion) { criterion=it; selected=null }
        val group = selected
        if (group == null) {
            for (key in TaskLevel.entries.reversed()) {
                val rows = groups[key].orEmpty()
                OptionRow("${stringResource(levelName(key))} · ${rows.size}",
                    rows.take(2).joinToString(" · ") { if (it.title.length > 30) it.title.take(29) + "…" else it.title }) { selected=key }
            }
        } else {
            TextButton(onClick = { selected = null }) { Text("‹ Все группы   /   " + stringResource(levelName(group))) }
            val rows = groups[group].orEmpty().sortedWith(TaskTree.order(TaskSort.DUE,last))
            LazyColumn(contentPadding = PaddingValues(bottom=96.dp)) {
                if (rows.isEmpty()) item { Text("В группе пока нет задач.") }
                items(rows,key={it.id}) { t -> BoardCard(t,last[t.id],now,today) { onOpen(t) } }
            }
        }
    }
}

@Composable
private fun BoardCard(task: Task, last: Long?, now: Long, today: LocalDate, onOpen: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)).clickable(onClick = onOpen).padding(8.dp),
    ) {
        Text(task.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        boardNote(context, task, last, now, today)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private fun boardNote(context: android.content.Context, task: Task, last: Long?, now: Long, today: LocalDate): String? = when {
    task.permanent -> if (last == null) context.getString(R.string.tasks_never_done) else context.getString(R.string.tasks_ago, elapsedText(context, now - last))
    task.date != null -> dueText(context, task.date, task.time, today)
    else -> null
}

@Composable
internal fun GroupTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
}

/**
 * Строка своей задачи: отступ подзадачи и стрелка ветки, кружок «сделано», название,
 * срок, повтор, напоминание, сложность и срочность; у постоянной и повторяющейся —
 * сколько прошло с прошлой отметки (выбор автора), дольше обычного — красным.
 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TaskRow(
    task: Task,
    depth: Int,
    all: List<Task>,
    collapsed: Boolean,
    stats: TaskStats?,
    now: Long,
    today: LocalDate,
    snackbar: SnackbarHostState,
    onToggle: () -> Unit,
    onDone: () -> Unit,
    onOpen: () -> Unit,
    todayCount: Int? = null,
    planLabel: String? = null,
) {
    var measuring by remember { mutableStateOf(false) }
    if (measuring) TimerPage(task, snackbar) { measuring = false }
    val context = LocalContext.current
    val resources = LocalResources.current
    val repository = TaskerApp.graph(context).repository
    val advanced = rememberTasksAdvanced()
    // 0 — компактно, 1 — обычно, 2 — просторно; кнопка отметки всегда 48 dp.
    val prefs by TaskerApp.graph(context).settings.state.collectAsStateWithLifecycle()
    val density = prefs.density
    val overdue = !task.done && !task.permanent && task.date?.let { it < today } == true
    val late = stats != null && TaskHistory.late(stats, now)
    var menu by remember { mutableStateOf(false) }
    // Повторяющиеся не двигаются: сместилось бы расписание.
    val movable = !task.done && !task.permanent && task.repeat == TaskRepeat.None
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = { menu = movable }).padding(start = (depth.coerceAtMost(4) * 20).dp)) {
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for ((label, date) in listOf("Сегодня" to today, "Завтра" to today.plusDays(1), "Через неделю" to today.plusWeeks(1), "Без срока" to null)) {
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    menu = false
                    persistLater { repository.moveTask(task.id, task.date, date) }
                })
            }
        }
        if (TaskTree.hasChildren(all, task.id)) {
            IconButton(onClick = onToggle, modifier = Modifier.size(32.dp)) {
                Icon(if (collapsed) AppIcons.ExpandRight else AppIcons.ExpandMore, contentDescription = stringResource(if (collapsed) R.string.tasks_expand else R.string.tasks_collapse))
            }
        } else {
            Spacer(Modifier.width(32.dp))
        }
        IconButton(onClick = { if (task.done) persistLater { repository.reopenTask(task.id) } else onDone() }) {
            Icon(
                if (task.done) AppIcons.TaskDone else AppIcons.TaskOpen,
                contentDescription = stringResource(if (task.done) R.string.tasks_mark_open else R.string.tasks_mark_done, task.title),
            )
        }
        Column(Modifier.weight(1f).padding(vertical = listOf(0, 6, 14)[density.coerceIn(0, 2)].dp)) {
            Text(
                task.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = if (density == 0) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (planLabel != null) Text(planLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            val lastAt = stats?.last
            if (planLabel == null && (task.permanent || task.repeat != TaskRepeat.None)) {
                val ago = if (lastAt == null) {
                    stringResource(R.string.tasks_never_done)
                } else {
                    listOfNotNull(
                        stringResource(R.string.tasks_ago, elapsedText(context, now - lastAt)),
                        stats.average?.let { stringResource(R.string.tasks_usually, elapsedText(context, it)) },
                    ).joinToString(" · ")
                }
                Text((if (task.permanent && todayCount != null) "Сегодня · $todayCount  ·  " else "") + ago, style = MaterialTheme.typography.bodySmall, color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
            }
            val details = listOfNotNull(
                task.date?.let { dueText(context, it, task.time, today) },
                task.repeat.takeIf { it != TaskRepeat.None }?.let { resources.getString(repeatKindName(it.kind())) },
                task.reminder?.let { reminderName(context, it) },
                task.urgency.takeIf { advanced && it != TaskLevel.NONE }?.let { resources.getString(R.string.tasks_urgency_short, resources.getString(levelName(it)).lowercase()) },
                task.difficulty.takeIf { advanced && it != TaskLevel.NONE }?.let { resources.getString(R.string.tasks_difficulty_short, resources.getString(levelName(it)).lowercase()) },
                if (task.inCalendar) resources.getString(R.string.tasks_in_calendar) else null,
            ).joinToString(" · ")
            if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodySmall, color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (density != 0 && task.note.isNotBlank()) Text(task.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!task.done && prefs.showTimer) IconButton(onClick={ measuring=true }) { Icon(AppIcons.Play,"Таймер") }
    }
}
