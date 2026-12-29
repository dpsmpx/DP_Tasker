package com.dpsmpx.dptasker.ui

import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import com.dpsmpx.dptasker.model.*
import java.time.Instant
import java.time.LocalDate
import com.dpsmpx.dptasker.platform.TimeText
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.TextButton
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Progress
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskHistory
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.persist
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Главный экран: только то, что требует внимания сегодня. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(snackbar: SnackbarHostState, mode: Int, onMode: (Int) -> Unit) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    val scope = rememberCoroutineScope()
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val loaded by graph.repository.tasks.collectAsStateWithLifecycle(null)
    val marks by graph.repository.marks.collectAsStateWithLifecycle(emptyList())
    val today = rememberToday()
    var editing by remember { mutableStateOf<Task?>(null) }
    var creating by remember { mutableStateOf(false) }
    val tasks = loaded ?: return
    val open = tasks.filter { !it.done }
    val schedule by graph.repository.schedule.collectAsStateWithLifecycle(null)
    val doneToday = remember(marks,today) { marks.filter { it.onDay(today) }.mapTo(hashSetOf()) { it.taskId } }
    val doneYesterday = remember(marks, today) {
        val yesterday = today.minusDays(1)
        marks.filter { it.onDay(yesterday) }.mapTo(hashSetOf()) { it.taskId }
    }
    val minute = Instant.ofEpochMilli(rememberNowMillis(60_000L)).atZone(ZoneId.systemDefault()).toLocalTime().toSecondOfDay() / 60
    val (due, blocks) = remember(tasks, schedule, today, doneToday, doneYesterday, minute) {
        agenda(tasks, schedule, today, doneToday, minute, doneYesterday)
    }
    val late = due.filter { it.date?.isBefore(today) == true }
    var moving by remember { mutableStateOf<Task?>(null) }
    val dock = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    fun postpone(task: Task, date: LocalDate = today.plusDays(1)) {
        scope.launch {
            if (task.repeat != TaskRepeat.None) {
                snackbar.showSnackbar("Повторяющуюся задачу перенесите в редакторе")
                return@launch
            }
            if (!persist { graph.repository.moveTask(task.id, task.date, date) }) {
                snackbar.showSnackbar("Задача уже изменилась")
                return@launch
            }
            val result = snackbar.showSnackbar("Перенесено · ${TimeText.date(context, date)}", "Отменить", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) persist { graph.repository.moveTask(task.id, date, task.date) }
        }
    }

    var showSoon by rememberSaveable { mutableStateOf(false) }
    var showRoutine by rememberSaveable { mutableStateOf(true) }
    val routine = open.filter { it.permanent && it.id !in doneToday && it.id !in blocks }
    val soon = open.filter { task -> !task.permanent && task.date?.let { it > today && it <= today.plusDays(7) } == true }
        .sortedWith(compareBy<Task>({ it.date }, { it.time ?: LocalTime.MAX }))
    // Повторяющиеся не двигаются: сместилось бы расписание.
    val movable = late.filter { it.repeat == TaskRepeat.None }

    fun moveOverdue() {
        val before = movable
        scope.launch {
            val moved = persist { before.filter { graph.repository.moveTask(it.id, it.date, today) } }
            val result = snackbar.showSnackbar("Перенесено: ${moved.size}", "Отменить", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) persist { moved.forEach { graph.repository.moveTask(it.id, today, it.date) } }
        }
    }

    var extra by rememberSaveable { mutableStateOf(false) }
    var journal by rememberSaveable { mutableStateOf(false) }
    var timer by remember { mutableStateOf<Task?>(null) }
    var random by rememberSaveable { mutableStateOf(false) }
    val session by graph.repository.timer.collectAsStateWithLifecycle(null)
    val remaining = due.count { it.id !in doneToday }
    Column(Modifier.fillMaxSize().imePadding()) {
        DayHeader(today, doneToday.size, remaining + doneToday.size, prefs.showHeader) { journal = true }
        Modes(listOf("Список", "План"), mode, onMode)
        if (mode == 1) {
            dock.SaveableStateProvider("plan-$today") {
                DayPlanScreen(tasks, marks, today, schedule, snackbar, { editing = it }, { timer = it })
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp)) {
                item { ReminderHealth(problemsOnly = true) }
                if (due.isEmpty()) item { Text("На сегодня всё", Modifier.padding(16.dp)) }
                if (movable.size > 1) item {
                    TextButton(onClick = ::moveOverdue) { Text("Перенести просроченные на сегодня · ${movable.size}") }
                }
                items(due, key = { it.id }) { task ->
                    val overdue = task.date?.isBefore(today) == true
                    val block = blocks[task.id]
                    val info = listOfNotNull(
                        block?.let { item ->
                            val start = item.carriedFrom?.let { "вчера " + clock(it.toLocalTime().toSecondOfDay() / 60) }
                            (start ?: clock(item.start)) + "–" + clock(item.end)
                        },
                        if (overdue) "Просрочено · ${TimeText.date(context, task.date!!)}"
                        else task.time?.let { "До ${TimeText.time(context, it.hour, it.minute)}" }
                            ?: task.plan?.fixed?.let { "Начало в ${clock(it)}" }
                    ).joinToString(" · ")
                    val complete = { markDone(context, scope, snackbar, task) }
                    Swipe(prefs.swipe, onRight = complete, onLeft = {
                        if (task.permanent) editing = task else postpone(task)
                    }) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(12.dp)) {
                            TodayRow(task, info, overdue, complete, { editing = task }, { timer = task }) {
                                if (!task.permanent && task.repeat == TaskRepeat.None) moving = task else editing = task
                            }
                        }
                    }
                }
                item { OptionRow("Ещё", icon = AppIcons.ExpandMore) { extra = true } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (session != null) {
                        val running = open.find { it.id == session?.taskId }
                        if (running != null) TimerStrip(running, session!!) { timer = running }
                    } else if (prefs.showQuick) dock.SaveableStateProvider("quick") { QuickAddBar() }
                }
                FloatingActionButton(onClick = { creating = true }, modifier = Modifier.size(50.dp)) {
                    Icon(AppIcons.Add, contentDescription = "Новая задача")
                }
            }
        }
    }
    moving?.let { task ->
        val utc = java.time.ZoneOffset.UTC
        val picker = rememberDatePickerState(initialSelectedDateMillis = today.atStartOfDay(utc).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { moving = null }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { postpone(task, Instant.ofEpochMilli(it).atZone(utc).toLocalDate()) }
                moving = null
            }, enabled = picker.selectedDateMillis != null) { Text("Перенести") }
        }, dismissButton = { TextButton(onClick = { moving = null }) { Text("Отмена") } }) { DatePicker(picker) }
    }
    val moreMessages = remember { SnackbarHostState() }
    if (extra) FormPage("Ещё на сегодня", { extra = false }, snackbar = moreMessages) {
        OptionRow("Случайная задача", icon = AppIcons.TaskOpen) { random = true }
        OptionRow("Отметки за день", icon = AppIcons.TaskDone) { journal = true }
        if (prefs.showRoutine && routine.isNotEmpty()) {
            OptionRow("Постоянные · ${routine.size}") { showRoutine = !showRoutine }
            if (showRoutine) for (t in routine) TodayRow(t, "", false, { markDone(context,scope,moreMessages,t) }, { editing=t }, { timer=t })
        }
        if (prefs.showSoon && soon.isNotEmpty()) {
            OptionRow("Впереди 7 дней · ${soon.size}") { showSoon = !showSoon }
            if (showSoon) for (t in soon) OptionRow(t.title, dueText(context,t.date,t.time,today)) { editing = t }
        }
        if (prefs.showReview) SundayReview(tasks, today)
        if (prefs.showGoals) GoalsStrip(tasks)
    }
    if (random) RandomPicker(tasks, doneToday, { editing = it }, { random = false }) { random = false; timer = it }
    if (journal) FormPage("Отметки за сегодня", { journal=false }) {
        JournalRows(tasks, marks.filter { it.onDay(today) })
    }
    timer?.let { t -> TimerPage(t, if (extra) moreMessages else snackbar) { timer = null } }
    if (creating) TaskEditor(null, today, onDismiss = { creating = false })
    editing?.let { task -> TaskEditor(task, today, onDismiss = { editing = null }) }
}

@Composable
private fun Swipe(enabled: Boolean, onRight: () -> Unit, onLeft: () -> Unit, content: @Composable () -> Unit) {
    var offset by remember { mutableFloatStateOf(0f) }
    val right by rememberUpdatedState(onRight)
    val left by rememberUpdatedState(onLeft)
    Box(
        Modifier.pointerInput(enabled) {
            if (enabled) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (offset > size.width / 3f) right() else if (offset < -size.width / 3f) left()
                        offset = 0f
                    },
                    onDragCancel = { offset = 0f },
                ) { _, delta -> offset += delta }
            }
        },
    ) {
        if (offset != 0f) {
            val side = if (offset > 0) Alignment.CenterStart else Alignment.CenterEnd
            Text(if (offset > 0) "✓ Сделано" else "Завтра →", Modifier.align(side).padding(horizontal = 16.dp))
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(), 0) }.background(MaterialTheme.colorScheme.background)) { content() }
    }
}
