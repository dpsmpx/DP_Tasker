package com.dpsmpx.dptasker.ui

import com.dpsmpx.dptasker.model.weeklyPace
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
fun GoalsScreen() {
    val graph = TaskerApp.graph(LocalContext.current)
    val dao = graph.goals
    val goals by remember { dao.goals() }.collectAsStateWithLifecycle(emptyList())
    val links by remember { dao.links() }.collectAsStateWithLifecycle(emptyList())
    val tasks by graph.repository.tasks.collectAsStateWithLifecycle(emptyList())
    val marks by graph.repository.marks.collectAsStateWithLifecycle(emptyList())
    var expanded by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (goals.isEmpty()) item { Text("Целей пока нет. Нажмите «+» и разбейте большую цель на шаги.") }
            items(goals, key = { it.id }) { goal ->
                val ids = links.filter { it.goalId == goal.id }.map { it.taskId }.toSet()
                val own = tasks.filter { it.id in ids }
                GoalCard(goal, own, tasks.filter { !it.done && it.id !in ids }, marks.count { it.taskId in ids }, expanded == goal.id) {
                    expanded = if (expanded == goal.id) "" else goal.id
                }
            }
        }
        FloatingActionButton(onClick = { creating = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Icon(AppIcons.Add, contentDescription = "Новая цель")
        }
    }
    if (creating) GoalDialog(null) { creating = false }
}

@Composable
private fun GoalCard(goal: GoalEntity, own: List<Task>, others: List<Task>, markCount: Int, open: Boolean, onToggle: () -> Unit) {
    val graph = TaskerApp.graph(LocalContext.current)
    var step by rememberSaveable { mutableStateOf("") }
    var linking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    // Доля считается по разовым шагам; повторяющиеся и постоянные видны в отметках.
    val steps = own.filter { !it.permanent && it.repeat == TaskRepeat.None }
    val done = steps.count { it.done }
    Card(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
        Column(Modifier.padding(12.dp)) {
            Text(goal.title, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = {
                    when {
                        goal.target > 0 -> (goal.progress.toFloat() / goal.target).coerceAtMost(1f)
                        steps.isEmpty() -> 0f
                        else -> done.toFloat() / steps.size
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            val left = goal.deadline?.let { it - LocalDate.now().toEpochDay() }
            val due = when {
                left == null -> ""
                left < 0 -> " · срок прошёл"
                else -> " · осталось дней: $left" +
                    (weeklyPace(if (goal.target > 0) goal.target - goal.progress else steps.size - done, left)?.let { " · темп: $it в неделю" } ?: "")
            }
            if (goal.target > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${goal.progress} из ${goal.target}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { persistLater { graph.goals.save(goal.copy(progress = goal.progress - 1)) } }, enabled = goal.progress > 0) { Text("−1") }
                    FilledTonalButton(onClick = { persistLater { graph.goals.save(goal.copy(progress = goal.progress + 1)) } }) { Text("+1") }
                }
            }
            Text("Шаги: $done из ${steps.size} · отметок: $markCount$due", style = MaterialTheme.typography.bodySmall)
            if (open) {
                for (task in own) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = task.done, onCheckedChange = {
                            persistLater { if (task.done) graph.repository.reopenTask(task.id) else graph.repository.completeTask(task.id) }
                        })
                        Text(task.title, Modifier.weight(1f))
                        IconButton(onClick = { persistLater { graph.goals.unlink(task.id) } }) {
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
    var target by rememberSaveable { mutableStateOf(goal?.target?.takeIf { it > 0 }?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (goal == null) "Новая цель" else "Изменить цель") },
        text = {
            Column {
                OutlinedTextField(value = text, onValueChange = { text = it }, placeholder = { Text("Выучить язык через 90 дней") })
                OutlinedTextField(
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
                        target.toIntOrNull() ?: 0,
                        goal?.progress ?: 0,
                    )
                    persistLater { graph.goals.save(saved) }
                    onDismiss()
                }
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
