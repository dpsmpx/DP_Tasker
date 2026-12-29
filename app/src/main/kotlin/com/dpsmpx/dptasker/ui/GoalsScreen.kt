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
    var history by remember { mutableStateOf(false) }
    // Доля считается по разовым шагам; повторяющиеся и постоянные видны в отметках.
    val today = rememberToday()
    val ids = own.map { it.id }.toSet()
    val markCount = marks.count { it.taskId in ids }
    val steps = own.filter { !it.permanent && it.repeat == TaskRepeat.None }
    val writeStep = rememberDraftWriter()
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
                    TextButton(onClick = { persistLater { graph.goals.adjustProgress(goal.id, -1) } }, enabled = goal.progress > 0) { Text("−1") }
                    FilledTonalButton(onClick = { persistLater { graph.goals.adjustProgress(goal.id, 1) } }) { Text("+1") }
                }
            }
            Text(when {
                goal.daily && progress.total == 0 -> "На день · нет дел на сегодня"
                goal.daily -> "На день · $done из ${progress.total}" + if (done == progress.total) " · достигнута" else ""
                goal.target > 0 -> "Счётчик · вручную$due"
                else -> "Шаги · $done из ${steps.size}$due"
            }, style = MaterialTheme.typography.bodySmall)
            if (open) {
                Row {
                    TextButton(onClick = { linking=true }) { Text("Связать задачи") }
                    TextButton(onClick = { history=true }) { Text("Отметки · $markCount") }
                }
                for (task in own.filterNot { it.archived }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val met = goal.daily && marks.any { it.taskId == task.id && it.onDay(today) }
                        Checkbox(checked = met || task.done, enabled = !goal.daily || (!met && task.participatesOn(today)), onCheckedChange = {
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
                                writeStep({ graph.repository.saveTask(task, goals = listOf(goal.id)) }) { step = "" }
                            }
                        }) { Icon(AppIcons.Add, contentDescription = "Добавить шаг") }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row {
                    TextButton(onClick = { editing = true }) { Text("Изменить") }
                    TextButton(onClick = { sure = true }) { Text("Удалить",color=MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (history) FormPage("Отметки цели", { history=false }) {
        if (markCount == 0) Text("Нет отметок связанных задач.")
        else JournalRows(own, marks.filter { it.taskId in ids }.sortedBy { it.at })
    }
    if (sure) AlertDialog(
        onDismissRequest={ sure=false },
        title={ Text("Удалить цель «${goal.title}»?") },
        text={ Text("Связей будет снято · ${ids.size}. Задачи и отметки сохранятся.") },
        confirmButton={ TextButton(onClick={ sure=false; persistLater { graph.repository.deleteGoal(goal.id) } }) { Text("Удалить") } },
        dismissButton={ TextButton(onClick={ sure=false }) { Text("Отмена") } }
    )
    if (editing) GoalDialog(goal) { editing = false }
    if (linking) {
        var selection by rememberSaveable { mutableStateOf(ids.toList()) }
        var filter by rememberSaveable { mutableStateOf("") }
        FormPage("Связать задачи", { linking=false }, {
            val picked=selection.toSet()
            persistLater { graph.repository.updateGoalLinks(goal.id,picked - ids,ids - picked) }
            linking=false
        }) {
            OutlinedTextField(filter,{filter=it},label={ Text("Поиск по названию") },singleLine=true,modifier=Modifier.fillMaxWidth())
            val matches = (own + others).filter { !it.archived && it.title.contains(filter.trim(),ignoreCase=true) }
            if (matches.isEmpty()) Text("Нет подходящих задач")
            matches.forEach { task ->
                SwitchRow(task.title,task.id in selection) { selection = if (it) selection + task.id else selection - task.id }
            }
        }
    }
}

@Composable
private fun GoalDialog(goal: GoalEntity?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    var text by rememberSaveable { mutableStateOf(goal?.title.orEmpty()) }
    var mode by rememberSaveable { mutableStateOf(when {
        goal?.daily == true -> 0
        (goal?.target ?: 0) > 0 -> 2
        else -> 1
    }) }
    var deadline by rememberSaveable { mutableStateOf(goal?.deadline) }
    var progress by rememberSaveable { mutableStateOf((goal?.progress ?: 0).toString()) }
    var target by rememberSaveable { mutableStateOf(goal?.target?.takeIf { it > 0 }?.toString().orEmpty()) }
    var error by rememberSaveable { mutableStateOf(false) }
    val write = rememberDraftWriter()
    FormPage(if (goal == null) "Новая цель" else "Изменить цель", onDismiss, {
        val daily = mode == 0
        val quantity = if (mode == 2) target.toIntOrNull() ?: 0 else 0
        val value = progress.toIntOrNull()
        if (text.isBlank() || (mode == 2 && (quantity <= 0 || value == null))) error = true
        else {
            val quick = QuickAdd.parse(text.trim(), LocalDate.now(), LocalTime.now())
            val saved = GoalEntity(
                goal?.id ?: UUID.randomUUID().toString(),quick.title,
                if (daily) null else deadline ?: quick.date?.toEpochDay(),
                goal?.createdAt ?: System.currentTimeMillis(),
                quantity, value ?: 0, daily,
            )
            write({
                if (goal == null) graph.goals.save(saved)
                else {
                    val changed = saved.progress.takeIf { it != goal.progress }
                    check(graph.goals.edit(saved.id, saved.title, saved.deadline, saved.target, saved.daily, changed) == 1) {
                        "Цель удалена. Откройте список заново."
                    }
                }
            }, onDismiss)
        }
    }) {
        OutlinedTextField(text,{ text=it }, label={Text("Название")}, modifier=Modifier.fillMaxWidth())
        Modes(listOf("На день","По шагам","Счётчик"),mode) { mode=it; error=false }
        Text(listOf("Каждая связанная задача даёт один зачёт в день. Выполните все дела на сегодня.",
            "Учитываются разовые шаги за всё время. Повторы видны в истории.",
            "Меняйте количество вручную. Отметки задач сохраняются отдельно.")[mode],style=MaterialTheme.typography.bodyMedium)
        if (mode == 2) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(progress,{progress=it.filter(Char::isDigit).take(9)},modifier=Modifier.weight(1f),
                    label={Text("Сейчас")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                OutlinedTextField(target,{ target=it.filter(Char::isDigit).take(9) },modifier=Modifier.weight(1f),
                    label={Text("Цель")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            }
        }
        if (mode != 0) {
            val date = deadline?.let(LocalDate::ofEpochDay)
            OptionRow("Срок",date?.toString() ?: "Без срока") {
                val start = date ?: LocalDate.now()
                android.app.DatePickerDialog(context,{ _, year, month, day ->
                    deadline=LocalDate.of(year,month+1,day).toEpochDay()
                },start.year,start.monthValue-1,start.dayOfMonth).show()
            }
            if (deadline != null) TextButton(onClick={deadline=null}) { Text("Убрать срок") }
        }
        if (error) Text("Введите название и для счётчика укажите количество и цель больше нуля.",color=MaterialTheme.colorScheme.error)
    }
}
