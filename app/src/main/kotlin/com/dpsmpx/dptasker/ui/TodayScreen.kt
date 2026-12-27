package com.dpsmpx.dptasker.ui

import java.time.Instant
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
@Composable
fun TodayScreen(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    val scope = rememberCoroutineScope()
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val loaded by graph.repository.tasks.collectAsStateWithLifecycle(null)
    val marks by graph.repository.marks.collectAsStateWithLifecycle(emptyList())
    val today = rememberToday()
    val now = rememberNowMillis(60_000L)
    var editing by remember { mutableStateOf<Task?>(null) }
    var creating by remember { mutableStateOf(false) }
    val tasks = loaded ?: return
    val open = tasks.filter { !it.done }
    val due = open.filter { task -> !task.permanent && task.date?.let { it <= today } == true }
        .sortedWith(compareBy<Task>({ it.date }, { it.time ?: LocalTime.MAX }))
    val (late, current) = due.partition { task -> task.date?.let { it < today } == true }
    val stats = marks.groupBy { it.taskId }.mapValues { (_, list) -> TaskHistory.stats(list.map { it.at }) }

    fun postpone(task: Task) {
        scope.launch {
            if (task.repeat != TaskRepeat.None) {
                snackbar.showSnackbar("Повторяющуюся задачу перенесите в редакторе")
                return@launch
            }
            persist { graph.repository.saveTask(task.copy(date = today.plusDays(1))) }
            val result = snackbar.showSnackbar("Перенесено на завтра", "Отменить", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) persist { graph.repository.saveTask(task) }
        }
    }

    var showSoon by rememberSaveable { mutableStateOf(false) }
    var showRoutine by rememberSaveable { mutableStateOf(true) }
    val doneToday = marks.filter { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() == today }.map { it.taskId }.toSet()
    val routine = open.filter { it.permanent && it.id !in doneToday }
    val soon = open.filter { task -> !task.permanent && task.date?.let { it > today && it <= today.plusDays(7) } == true }
        .sortedWith(compareBy<Task>({ it.date }, { it.time ?: LocalTime.MAX }))
    // Повторяющиеся не двигаются: сместилось бы расписание.
    val movable = late.filter { it.repeat == TaskRepeat.None }

    fun moveOverdue() {
        val before = movable
        scope.launch {
            persist { before.forEach { graph.repository.saveTask(it.copy(date = today)) } }
            val result = snackbar.showSnackbar("Перенесено: ${before.size}", "Отменить", duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) persist { before.forEach { graph.repository.saveTask(it) } }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item { ReminderHealth(problemsOnly = true) }
            if (prefs.showQuick) item { QuickAddBar() }
            if (due.isEmpty()) {
                item { Text("Свободный день 🌿 Добавьте дело кнопкой «+».", Modifier.padding(24.dp)) }
            }
            for ((title, list) in listOf("Просрочено" to late, "Сегодня" to current)) {
                if (list.isEmpty()) continue
                item(key = title) { GroupTitle(title) }
                if (title == "Просрочено" && movable.isNotEmpty()) {
                    item(key = "move") { TextButton(onClick = { moveOverdue() }) { Text("Перенести на сегодня: ${movable.size}") } }
                }
                items(list, key = { it.id }) { task ->
                    Swipe(prefs.swipe, onRight = { markDone(context, scope, snackbar, task) }, onLeft = { postpone(task) }) {
                        TaskRow(task, 0, open, false, stats[task.id], now, today, onToggle = {}, onDone = { markDone(context, scope, snackbar, task) }, onOpen = { editing = task })
                    }
                }
            }
            if (prefs.showRoutine && routine.isNotEmpty()) {
                item(key = "routine") {
                    TextButton(onClick = { showRoutine = !showRoutine }) { Text("Постоянные, сегодня не отмечены: ${routine.size} " + if (showRoutine) "▾" else "▸") }
                }
                if (showRoutine) {
                    items(routine, key = { it.id }) { task ->
                        TaskRow(task, 0, open, false, stats[task.id], now, today, onToggle = {}, onDone = { markDone(context, scope, snackbar, task) }, onOpen = { editing = task })
                    }
                }
            }
            if (prefs.showSoon && soon.isNotEmpty()) {
                item(key = "soon") {
                    TextButton(onClick = { showSoon = !showSoon }) { Text("Впереди 7 дней: ${soon.size} " + if (showSoon) "▾" else "▸") }
                }
                if (showSoon) {
                    for ((date, list) in soon.groupBy { it.date!! }) {
                        item(key = "d$date") { GroupTitle(TimeText.date(context, date)) }
                        items(list, key = { it.id }) { task ->
                            TaskRow(task, 0, open, false, stats[task.id], now, today, onToggle = {}, onDone = { markDone(context, scope, snackbar, task) }, onOpen = { editing = task })
                        }
                    }
                }
            }
            if (prefs.showReview) item { SundayReview(tasks, today) }
            if (prefs.showHeader) item { TodayHeader(tasks, Progress.of(marks, today, ZoneId.systemDefault())) }
            if (prefs.showGoals) item { GoalsStrip(tasks) }
        }
        FloatingActionButton(onClick = { creating = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(AppIcons.Add, contentDescription = "Новая задача")
        }
    }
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
