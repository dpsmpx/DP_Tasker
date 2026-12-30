package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException

@Composable
internal fun ColumnScope.PlanCalendar(
    tasks: List<Task>,
    marks: List<TaskMark>,
    today: LocalDate,
    date: LocalDate,
    change: (LocalDate) -> Unit,
    snackbar: SnackbarHostState,
    add: () -> Unit,
    edit: (Task) -> Unit,
    timer: (Task) -> Unit,
) {
    val graph = TaskerApp.graph(LocalContext.current)
    var period by rememberSaveable { mutableStateOf(false) }
    var modified by remember(date) { mutableStateOf(false) }
    var pendingDate by remember(date) { mutableStateOf<LocalDate?>(null) }
    var confirmPeriod by remember(date) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    PlanDateBar(
        date,
        today,
        { target -> if (modified) pendingDate = target else change(target) },
        { if (modified) confirmPeriod = true else period = true },
        add,
    )
    if (pendingDate != null || confirmPeriod) {
        fun cancel() {
            pendingDate = null
            confirmPeriod = false
        }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text("Закрыть черновик?") },
            text = { Text("Несохранённые изменения плана за этот день будут потеряны.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (confirmPeriod) {
                            refresh++
                            period = true
                        }
                        pendingDate?.let(change)
                        cancel()
                    }
                ) {
                    Text("Продолжить")
                }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text("Остаться") } },
        )
    }

    if (period) {
        PlanPeriod(
            maxOf(today, date),
            today,
            tasks,
            marks,
            close = { target ->
                period = false
                modified = false
                refresh++
                target?.let(change)
            },
        )
    }

    // Drop the previous date's observers and edit state immediately, including while loading.
    key(date, refresh) {
        val window by
            remember { graph.repository.plansAround(date) }.collectAsStateWithLifecycle(null)
        val ready = window
        if (ready == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (date < today) {
            PastPlan(ready.effective(date), tasks, marks, date)
        } else if (!period) {
            val singles = remember(tasks) { tasks.oneOffDates() }
            var reserved by remember { mutableStateOf<Map<String, LocalDate>?>(null) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(singles, today) {
                try {
                    reserved = graph.repository.plannedOnce(today, singles)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                }
            }
            if (failed) TextButton(onClick = { refresh++ }) { Text("Повторить загрузку планов") }
            else if (reserved == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else
                DayPlanScreen(
                    tasks,
                    marks,
                    date,
                    today,
                    ready,
                    reserved.orEmpty(),
                    snackbar,
                    edit,
                    timer,
                    { modified = it },
                    {
                        modified = false
                        refresh++
                    },
                )
        }
    }
}

@Composable
private fun ColumnScope.PastPlan(
    schedule: Schedule?,
    tasks: List<Task>,
    marks: List<TaskMark>,
    date: LocalDate,
) {
    val blocks = schedule?.blocks.orEmpty()
    val names = remember(tasks) { tasks.associate { it.id to it.title } }
    val done =
        remember(marks, date) { marks.filter { it.onDay(date) }.mapTo(hashSetOf()) { it.taskId } }
    Text(
        if (blocks.isEmpty()) "На эту дату нет сохранённых интервалов"
        else "Прошедший день · только просмотр",
        Modifier.padding(16.dp),
        style = MaterialTheme.typography.titleSmall,
    )
    LazyColumn(Modifier.weight(1f)) {
        items(blocks) { block ->
            ListItem(
                headlineContent = { Text(names[block.id] ?: "Задача в архиве") },
                supportingContent = { Text(clock(block.start) + " – " + clock(block.end)) },
                trailingContent = { if (block.id in done) Text("Выполнено") },
            )
        }
    }
}
