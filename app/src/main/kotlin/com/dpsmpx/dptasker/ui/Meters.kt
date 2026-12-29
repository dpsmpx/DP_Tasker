package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.dpsmpx.dptasker.data.GoalEntity
import com.dpsmpx.dptasker.model.*
import java.time.*

@Composable
internal fun Overview(
    goals: List<GoalEntity>,
    metrics: List<Meter>,
    tasks: List<Task>,
    marks: List<TaskMark>,
    openGoal: (String) -> Unit,
    openMeter: (Meter) -> Unit,
    mode: (Int) -> Unit,
    create: () -> Unit,
) {
    val today = rememberToday()
    val dao = TaskerApp.graph(LocalContext.current).goals
    val links by remember(dao) { dao.links() }.collectAsStateWithLifecycle(emptyList())
    val settings = TaskerApp.graph(LocalContext.current).settings
    val prefs by settings.state.collectAsStateWithLifecycle()
    val ordered =
        goals.sortedWith(
            compareByDescending<GoalEntity> { it.id == prefs.focusGoal }
                .thenByDescending { it.daily }
        )
    val pinned = prefs.focusMeters.mapNotNull { id -> metrics.find { it.id == id } }
    val featured = pinned.ifEmpty { metrics.take(2) }
    var customizing by rememberSaveable { mutableStateOf(false) }
    if (customizing) {
        var goal by rememberSaveable {
            mutableStateOf(goals.find { it.id == prefs.focusGoal }?.id.orEmpty())
        }
        var chosen by rememberSaveable { mutableStateOf(pinned.map { it.id }) }
        FormPage(
            "Настроить обзор",
            { customizing = false },
            {
                settings.update { it.copy(focusGoal = goal, focusMeters = chosen) }
                customizing = false
            },
        ) {
            Text("Главная цель", style = MaterialTheme.typography.titleMedium)
            @Composable
            fun Choice(id: String, name: String) {
                Row(
                    Modifier.fillMaxWidth().clickable { goal = id }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(id == goal, null)
                    Text(name, Modifier.padding(start = 12.dp))
                }
            }
            Choice("", "Автоматически")
            for (g in goals) Choice(g.id, g.title)
            if (metrics.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    "Показатели · ${chosen.size} из 2",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "Выберите один или два. Без выбора появятся первые два по алфавиту.",
                    style = MaterialTheme.typography.bodySmall,
                )
                for (m in metrics) {
                    val checked = m.id in chosen
                    val enabled = checked || chosen.size < 2
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = enabled) {
                                chosen = if (checked) chosen - m.id else chosen + m.id
                            }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked, null, enabled = enabled)
                        Text(m.title, Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
    @Composable
    fun goalRow(goal: GoalEntity) {
        val ids = links.filter { it.goalId == goal.id }.map { it.taskId }
        val steps = tasks.filter { it.id in ids && !it.permanent && it.repeat == TaskRepeat.None }
        val c =
            when {
                goal.daily -> dailyCount(ids, tasks, marks, today)
                goal.target > 0 -> DayCount(goal.progress, goal.target)
                else -> DayCount(steps.count { it.done }, steps.size)
            }
        val type =
            when {
                goal.daily -> "На день"
                goal.target > 0 -> "Счётчик"
                else -> "По шагам"
            }
        Row(
            Modifier.fillMaxWidth().clickable { openGoal(goal.id) }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    type,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    goal.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    progress = { (c.done.toFloat() / c.total.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.size(60.dp),
                    strokeWidth = 4.dp,
                )
                Text("${c.done}/${c.total}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 90.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ordered.firstOrNull()?.let { first -> item { SurfaceCard { goalRow(first) } } }
        if (goals.isEmpty())
            item { OptionRow("Создать первую цель", icon = AppIcons.Add) { create() } }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    OptionRow("Показатели", icon = AppIcons.Sort) { mode(2) }
                }
                IconButton(onClick = { customizing = true }) {
                    Icon(AppIcons.Settings, "Настроить обзор")
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in featured) {
                    val count = dailyCount(m.taskIds, tasks, marks, today)
                    val value = m.score(count)
                    Card(onClick = { openMeter(m) }, modifier = Modifier.weight(1f)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(m.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("$value / ${m.max}", style = MaterialTheme.typography.titleLarge)
                            LinearProgressIndicator(
                                progress = {
                                    (value.toFloat() - m.min) /
                                        (m.max.toFloat() - m.min).coerceAtLeast(1f)
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            )
                            Text(
                                "Задачи · ${count.done} из ${count.total}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        if (ordered.size > 1) {
            item { OptionRow("Другие цели") { mode(1) } }
            items(ordered.drop(1).take(2)) { g -> SurfaceCard { goalRow(g) } }
        }
    }
}

@Composable
internal fun MeterPage(
    original: Meter,
    tasks: List<Task>,
    marks: List<TaskMark>,
    creating: Boolean,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val graph = TaskerApp.graph(context)
    val today = rememberToday()
    var edit by rememberSaveable { mutableStateOf(creating) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(original.title) }
    var values by
        rememberSaveable(original.day) {
            mutableStateOf(
                listOf(original.min, original.max, original.base, original.low, original.high).map {
                    it.toString()
                }
            )
        }
    var ids by rememberSaveable { mutableStateOf(original.taskIds) }
    var error by rememberSaveable { mutableStateOf(false) }
    val count = dailyCount(ids, tasks, marks, today)
    val nums = values.map { it.toIntOrNull() }
    val validation =
        when {
            nums.any { it == null } -> "Введите целые числа во всех полях."
            nums[0]!! >= nums[1]!! -> "Минимум должен быть меньше максимума."
            nums[2]!! !in nums[0]!!..nums[1]!! ->
                "База должна быть в диапазоне от ${nums[0]} до ${nums[1]}."
            nums[3]!! !in 0..nums[4]!! || nums[4]!! > 100 ->
                "Пороги должны идти от меньшего к большему в пределах 0–100%."
            else -> null
        }
    val m =
        if (validation != null) null
        else
            Meter(
                original.id,
                title.trim(),
                nums[2]!!,
                nums[0]!!,
                nums[1]!!,
                nums[3]!!,
                nums[4]!!,
                today.toEpochDay(),
                ids,
            )
    val score = (m ?: original).score(count)
    val rule =
        when {
            m == null -> ""
            count.total == 0 -> "Нет дел на сегодня, остаётся база"
            count.done * 100L >= count.total.toLong() * m.high -> "Достигнут верхний порог · +1"
            count.done * 100L < count.total.toLong() * m.low -> "Ниже нижнего порога · −1"
            else -> "Между порогами, остаётся база"
        }
    var discard by rememberSaveable { mutableStateOf(false) }
    FormPage(
        "Показатель",
        {
            if (m != original && !(creating && title.isBlank() && ids.isEmpty())) discard = true
            else close()
        },
        {
            if (m == null || m.title.isBlank()) error = true
            else {
                persistLater { graph.repository.saveMeter(m) }
                close()
            }
        },
        snackbar,
    ) {
        if (edit) {
            OutlinedTextField(
                title,
                { title = it.take(100) },
                label = { Text("Название") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            @Composable
            fun number(i: Int, name: String, mod: Modifier) {
                OutlinedTextField(
                    values[i],
                    { input -> values = values.toMutableList().apply { set(i, input.take(10)) } },
                    modifier = mod,
                    label = { Text(name) },
                    singleLine = true,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                number(0, "Минимум", Modifier.weight(1f))
                number(1, "Максимум", Modifier.weight(1f))
            }
            number(2, "База на сегодня", Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                number(3, "−1 ниже %", Modifier.weight(1f))
                number(4, "+1 от %", Modifier.weight(1f))
            }
            if (validation != null) Text(validation, color = MaterialTheme.colorScheme.error)
            else {
                Text(
                    "Сегодня · $score   /   Задачи · ${count.done} из ${count.total}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(rule, style = MaterialTheme.typography.bodySmall)
            }
            if (error && title.isBlank())
                Text("Укажите название.", color = MaterialTheme.colorScheme.error)
        } else {
            SurfaceCard {
                Text(original.title, style = MaterialTheme.typography.titleLarge)
                Text("$score / ${original.max}", style = MaterialTheme.typography.headlineMedium)
                Text("База дня · ${original.base}")
                Text(rule, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Итог за сегодня предварительный, в пределах ${original.min}…${original.max}.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("Выполнено · ${count.done} из ${count.total}")
                Text(
                    "Ниже ${original.low}% → −1   ·   От ${original.high}% → +1",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OptionRow("Изменить значение и пороги") { edit = true }
            for (t in tasks.filter { it.id in ids && !it.archived }) {
                val checked = marks.any { it.taskId == t.id && it.onDay(today) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked,
                        onCheckedChange = { markDone(context, scope, snackbar, t) },
                        enabled = !checked && !t.done && (t.date == null || t.date!! <= today),
                    )
                    Text(t.title)
                }
            }
        }
        OptionRow("Связать задачи", "Выбрано · ${ids.size}", AppIcons.Add) { choose = true }
        if (!creating && edit)
            TextButton(onClick = { confirm = true }) {
                Text("Удалить показатель", color = MaterialTheme.colorScheme.error)
            }
    }
    if (discard)
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("Выйти без сохранения?") },
            confirmButton = { TextButton(onClick = close) { Text("Выйти") } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("Остаться") } },
        )
    if (choose) {
        var picked by rememberSaveable { mutableStateOf(ids) }
        FormPage(
            "Связать задачи",
            { choose = false },
            {
                ids = picked
                choose = false
            },
        ) {
            tasks
                .filter { !it.archived }
                .forEach { t ->
                    SwitchRow(t.title, t.id in picked) {
                        picked = if (it) picked + t.id else picked - t.id
                    }
                }
        }
    }
    if (confirm)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Удалить показатель?") },
            text = { Text("Задачи и отметки сохранятся.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        persistLater { graph.repository.removeMeter(original.id) }
                        close()
                    }
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
}
