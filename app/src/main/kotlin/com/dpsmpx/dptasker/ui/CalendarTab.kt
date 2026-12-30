package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Block
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.occursOn
import com.dpsmpx.dptasker.model.participatesOn
import com.dpsmpx.dptasker.platform.TimeText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

/** Dots indicate due tasks. A separate bar marks dates with a saved plan. */
@Composable
internal fun CalendarTab(
    tasks: List<Task>,
    now: Long,
    today: LocalDate,
    selected: LocalDate,
    select: (LocalDate) -> Unit,
    completedToday: Set<String>,
    snackbar: SnackbarHostState,
    onPlan: (LocalDate) -> Unit,
    onOpen: (Task) -> Unit,
) {
    val context = LocalContext.current
    val repo = TaskerApp.graph(context).repository
    val scope = rememberCoroutineScope()
    var entering by rememberSaveable { mutableStateOf(false) }
    val month = YearMonth.from(selected)
    val open = remember(tasks) { tasks.filter { !it.done && !it.permanent } }
    val counts =
        remember(open, month) {
            val first = month.atDay(1).with(DayOfWeek.MONDAY)
            (0L until 42L).associate { index ->
                val day = first.plusDays(index)
                day to open.count { it.occursOn(day) }
            }
        }
    val window by
        remember(repo, selected) { repo.plansAround(selected) }.collectAsStateWithLifecycle(null)
    val blocks =
        remember(selected, window) {
            window?.effective(selected)?.blocks.orEmpty().groupBy { it.id }
        }
    val planned =
        remember(tasks, blocks) {
            val lookup = tasks.associateBy { it.id }
            blocks.keys.mapNotNull { lookup[it] }
        }
    val due =
        remember(open, blocks, selected) {
            open.filter { it.id !in blocks && it.occursOn(selected) }.sortedBy { it.time }
        }
    if (entering)
        DateDialog(selected, true, { entering = false }) {
            entering = false
            select(it)
        }
    @Composable
    fun CalendarRow(task: Task) {
        val slots = blocks[task.id].orEmpty()
        val interval =
            slots.takeIf { it.isNotEmpty() }?.joinToString(" · ") { it.intervalLabel(selected) }
        val completed = selected == today && task.id in completedToday
        // Saved plans survive completion and changes to a task's due date. A historical
        // block must never let a tap close the next occurrence of a recurring task.
        if (
            selected == today &&
                !completed &&
                task.participatesOn(today) &&
                (slots.isEmpty() || slots.any { it.carriedFrom == null })
        ) {
            TaskRow(
                task,
                0,
                emptyList(),
                false,
                null,
                now,
                today,
                snackbar,
                onToggle = {},
                onDone = {
                    if (selected == LocalDate.now()) markDone(context, scope, snackbar, task)
                    else
                        scope.launch {
                            snackbar.showSnackbar("День сменился. Откройте сегодняшний план.")
                        }
                },
                onOpen = { onOpen(task) },
                planLabel = interval,
            )
        } else {
            val label = interval ?: dueText(context, selected, task.time, today)
            OptionRow(task.title, if (completed) "$label · Выполнено" else label) { onOpen(task) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            PlanMonth(
                month,
                selected,
                today,
                { next -> select(next.atDay(minOf(selected.dayOfMonth, next.lengthOfMonth()))) },
                select,
                { entering = true },
                counts,
            )
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    TimeText.date(context, selected),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                )
                FilledTonalButton(onClick = { onPlan(selected) }) { Text("План дня") }
            }
        }
        item { QuickAddBar(defaultDate = selected) }
        items(planned, key = { it.id }) { CalendarRow(it) }
        if (planned.isNotEmpty() && due.isNotEmpty()) item { GroupTitle("Другие дела на дату") }
        items(due, key = { it.id }) { CalendarRow(it) }
    }
}

private fun Block.intervalLabel(date: LocalDate): String {
    val origin = carriedFrom
    val from =
        if (origin != null && origin.toLocalDate() < date)
            "Накануне " + clock(origin.toLocalTime().toSecondOfDay() / 60)
        else clock(start)
    return "$from–${clock(end)}"
}
