package com.dpsmpx.dptasker.ui

import com.dpsmpx.dptasker.model.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.data.GoalEntity
import com.dpsmpx.dptasker.data.GoalLinkEntity
import com.dpsmpx.dptasker.model.QuickAdd
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.persistLater
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

@Composable
fun GoalsScreen(snackbar: androidx.compose.material3.SnackbarHostState) {
    val graph = TaskerApp.graph(LocalContext.current)
    val dao = graph.goals
    val goals by remember { dao.goals() }.collectAsStateWithLifecycle(emptyList())
    val links by remember { dao.links() }.collectAsStateWithLifecycle(emptyList())
    val tasks by graph.repository.allTasks.collectAsStateWithLifecycle(emptyList())
    val marks by graph.repository.marks.collectAsStateWithLifecycle(emptyList())
    val goalList = androidx.compose.foundation.lazy.rememberLazyListState()
    var jumpTo by rememberSaveable { mutableStateOf("") }
    var expanded by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    val today = rememberToday()
    val meters by remember { dao.meters() }.collectAsStateWithLifecycle(emptyList())
    val meterLinks by remember { dao.meterLinks() }.collectAsStateWithLifecycle(emptyList())
    val models = meters.map { m -> m.model(meterLinks.filter { it.meterId == m.id }.map { it.taskId }) }
    var mode by rememberSaveable { mutableStateOf(0) }
    var meterId by rememberSaveable { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(mode, jumpTo, goals) {
        if (mode == 1 && jumpTo.isNotEmpty()) {
            val position = goals.indexOfFirst { it.id == jumpTo }
            if (position >= 0) goalList.scrollToItem(position)
            jumpTo = ""
        }
    }
    val newId = rememberSaveable { mutableStateOf("") }
    var choose by rememberSaveable { mutableStateOf(false) }
    fun newMeter() {
        newId.value = UUID.randomUUID().toString()
        meterId = newId.value
    }
    if (choose) AlertDialog(
        onDismissRequest = { choose = false },
        title = { Text("Добавить") },
        text = {
            Column {
                OptionRow("Цель", "На день, по шагам или счётчик") { choose=false; creating=true }
                OptionRow("Показатель", "Значение и пороги") { choose=false; newMeter() }
            }
        },
        confirmButton = { TextButton(onClick = { choose=false }) { Text("Закрыть") } },
    )
    Column(Modifier.fillMaxSize()) {
        Modes(listOf("Обзор","Все цели","Показатели"),mode) { mode=it }
        Box(Modifier.weight(1f)) {
        if (mode == 0) Overview(goals,models,tasks,marks,{ expanded=it; jumpTo=it; mode=1 },{ meterId=it.id },{ mode=it },{ creating=true })
        else if (mode == 2) LazyColumn(contentPadding = PaddingValues(start=12.dp,end=12.dp,top=12.dp,bottom=96.dp)) {
            if (models.isEmpty()) item { Text("Добавьте показатель кнопкой «+».") }
            items(models, key={it.id}) { m ->
                val c = dailyCount(m.taskIds,tasks,marks,today)
                OptionRow(m.title, "${m.score(c)} / ${m.max}    ·    Задачи ${c.done} из ${c.total}",AppIcons.Sort) { meterId = m.id }
            }
        } else
        LazyColumn(
            Modifier.fillMaxSize(),
            state = goalList,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (goals.isEmpty()) item { Text("Целей пока нет. Нажмите «+» и разбейте большую цель на шаги.") }
            items(goals, key = { it.id }) { goal ->
                val ids = links.filter { it.goalId == goal.id }.map { it.taskId }.toSet()
                val own = tasks.filter { it.id in ids }
                GoalCard(goal, own, tasks.filter { !it.archived && !it.done && it.id !in ids }, marks, expanded == goal.id, snackbar) {
                    expanded = if (expanded == goal.id) "" else goal.id
                }
            }
        }
        FloatingActionButton(onClick = {
            when (mode) {
                0 -> choose = true
                1 -> creating = true
                else -> newMeter()
            }
        }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(AppIcons.Add, contentDescription = listOf("Добавить", "Новая цель", "Новый показатель")[mode])
        }
    }
    }
    meterId?.let { id ->
        val fresh = newId.value == id
        val meter = if (fresh) Meter(id,"",5,0,10,30,90,today.toEpochDay(),emptyList()) else models.find { it.id==id }
        if (meter != null) MeterPage(meter,tasks,marks,fresh) { meterId=null; newId.value="" }
    }
    if (creating) GoalDialog(null) { creating = false }
}

@Composable
private fun GoalCard(goal: GoalEntity, own: List<Task>, others: List<Task>, marks: List<TaskMark>, open: Boolean, snackbar: androidx.compose.material3.SnackbarHostState, onToggle: () -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val graph = TaskerApp.graph(LocalContext.current)
    var step by rememberSaveable { mutableStateOf("") }
    var linking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    // Доля считается по разовым шагам; повторяющиеся и постоянные видны в отметках.
    val today = rememberToday()
    val ids = own.map { it.id }.toSet()
    val markCount = marks.count { it.taskId in ids }
    val steps = own.filter { !it.permanent && it.repeat == TaskRepeat.None }
    val progress = if (goal.daily) dailyCount(ids,own,marks,today) else DayCount(steps.count { it.done },steps.size)
    val done = progress.done
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
        Column(Modifier.padding(12.dp)) {
            Text(goal.title, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = {
                    when {
                        goal.target > 0 -> (goal.progress.toFloat() / goal.target).coerceAtMost(1f)
                        progress.total == 0 -> 0f
                        else -> done.toFloat() / progress.total
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            val left = goal.deadline?.let { it - LocalDate.now().toEpochDay() }
            val due = when {
                left == null -> ""
                left < 0 -> " · срок прошёл"
                else -> " · осталось дней: $left" +
                    (weeklyPace(if (goal.target > 0) goal.target - goal.progress else progress.total - done, left)?.let { " · темп: $it в неделю" } ?: "")
            }
            if (goal.target > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${goal.progress} из ${goal.target}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { persistLater { graph.goals.save(goal.copy(progress = goal.progress - 1)) } }, enabled = goal.progress > 0) { Text("−1") }
                    FilledTonalButton(onClick = { persistLater { graph.goals.save(goal.copy(progress = goal.progress + 1)) } }) { Text("+1") }
                }
            }
            Text(if (goal.daily) "На день · $done из ${progress.total}" else "Шаги · $done из ${steps.size} · отметок $markCount$due", style = MaterialTheme.typography.bodySmall)
            if (open) {
                for (task in own.filterNot { it.archived }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val met = goal.daily && marks.any { it.taskId == task.id && it.onDay(today) }
                        Checkbox(checked = met || task.done, enabled = !goal.daily || (!met && !task.done && (task.date == null || task.date!! <= today)), onCheckedChange = {
                            if (task.done) persistLater { graph.repository.reopenTask(task.id) }
                            else markDone(context,scope,snackbar,task)
                        })
                        Text(task.title, Modifier.weight(1f))
                        IconButton(onClick = { persistLater { graph.goals.unlinkPair(task.id,goal.id) } }) {
                            Icon(AppIcons.Close, contentDescription = "Отвязать")
                        }
                    }
                }
                OutlinedTextField(
                    value = step,
                    onValueChange = { step = it },
                    placeholder = { Text("Новый шаг (можно «завтра»)") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = {
                            if (step.isNotBlank()) {
                                val quick = QuickAdd.parse(step, LocalDate.now(), LocalTime.now())
                                val task = Task(id = UUID.randomUUID().toString(), title = quick.title, date = quick.date, time = quick.time, reminder = if (quick.time != null) 0 else null)
                                step = ""
                                persistLater {
                                    graph.repository.saveTask(task)
                                    graph.goals.link(GoalLinkEntity(task.id, goal.id))
                                }
                            }
                        }) { Icon(AppIcons.Add, contentDescription = "Добавить шаг") }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row {
                    TextButton(onClick = { linking = true }) { Text("Привязать") }
                    TextButton(onClick = { editing = true }) { Text("Изменить") }
                    TextButton(onClick = {
                        if (sure) {
                            persistLater {
                                graph.goals.unlinkGoal(goal.id)
                                graph.goals.delete(goal.id)
                            }
                        } else {
                            sure = true
                        }
                    }) { Text(if (sure) "Точно?" else "Удалить") }
                }
            }
        }
    }
    if (editing) GoalDialog(goal) { editing = false }
    if (linking) {
        AlertDialog(
            onDismissRequest = { linking = false },
            title = { Text("Привязать задачу") },
            text = {
                LazyColumn {
                    if (others.isEmpty()) item { Text("Свободных задач нет") }
                    items(others, key = { it.id }) { task ->
                        Text(task.title, Modifier.fillMaxWidth().clickable {
                            linking = false
                            persistLater { graph.goals.link(GoalLinkEntity(task.id, goal.id)) }
                        }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { linking = false }) { Text("Закрыть") } },
        )
    }
}

@Composable
private fun GoalDialog(goal: GoalEntity?, onDismiss: () -> Unit) {
    val graph = TaskerApp.graph(LocalContext.current)
    var text by rememberSaveable { mutableStateOf(goal?.title.orEmpty()) }
    var daily by rememberSaveable { mutableStateOf(goal?.daily ?: false) }
    var target by rememberSaveable { mutableStateOf(goal?.target?.takeIf { it > 0 }?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (goal == null) "Новая цель" else "Изменить цель") },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, placeholder = { Text("Выучить язык через 90 дней") })
                SwitchRow("На день",daily) { daily=it }
                if (!daily) OutlinedTextField(
                    value = target,
                    onValueChange = { value -> target = value.filter { it.isDigit() }.take(6) },
                    label = { Text("Сколько раз или штук") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (text.isNotBlank()) {
                    val quick = QuickAdd.parse(text, LocalDate.now(), LocalTime.now())
                    val saved = GoalEntity(
                        goal?.id ?: UUID.randomUUID().toString(),
                        quick.title,
                        quick.date?.toEpochDay() ?: goal?.deadline,
                        goal?.createdAt ?: System.currentTimeMillis(),
                        if (daily) 0 else target.toIntOrNull() ?: 0,
                        goal?.progress ?: 0,
                        daily,
                    )
                    persistLater { graph.goals.save(saved) }
                    onDismiss()
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
