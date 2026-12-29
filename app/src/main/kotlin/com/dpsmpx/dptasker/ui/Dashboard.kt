package com.dpsmpx.dptasker.ui

import android.widget.Toast
import com.dpsmpx.dptasker.model.QuickTask
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.data.GoalLinkEntity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Progress
import com.dpsmpx.dptasker.model.QuickAdd
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.persistLater
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

@Composable
fun TodayHeader(tasks: List<Task>, progress: Progress) {
    val left = tasks.count { task -> !task.done && !task.permanent && task.date?.let { it <= progress.today } == true }
    val done = progress.on(progress.today)
    val total = done + left
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            val title = when {
                total == 0 -> "На сегодня дел нет"
                left == 0 -> "Всё на сегодня сделано 🎉"
                else -> "Сегодня: $done из $total"
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else done.toFloat() / total },
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
            if (progress.streak > 0) Text("🔥 Дней подряд: ${progress.streak}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun QuickAddBar(onAdded: () -> Unit = {}, initial: String = "", note: String = "", defaultDate: LocalDate? = null) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    var text by rememberSaveable { mutableStateOf(initial) }
    fun add() {
        if (text.isBlank()) return
        val quick = readQuick(text, initial, defaultDate)
        text = ""
        val where = listOfNotNull("Добавлено", dueText(context, quick.date, quick.time, LocalDate.now())).joinToString(" · ")
        Toast.makeText(context.applicationContext, where, Toast.LENGTH_SHORT).show()
        val task = Task(
            id = UUID.randomUUID().toString(),
            title = quick.title,
            note = note,
            date = quick.date,
            time = quick.time,
            repeat = quick.repeat,
            reminder = if (quick.time != null) 0 else null,
            urgency = if (quick.urgent) TaskLevel.HIGH else TaskLevel.NONE,
        )
        persistLater {
            val goal = quick.tag?.let { tag -> graph.goals.allGoals().firstOrNull { it.title.contains(tag.replace('_', ' '), ignoreCase = true) } }
            // Цели с таким словом нет — «#слово» остаётся в названии.
            val missing = quick.tag != null && goal == null
            graph.repository.saveTask(if (missing) task.copy(title = "${task.title} #${quick.tag}") else task)
            if (goal != null) graph.goals.link(GoalLinkEntity(task.id, goal.id))
        }
        onAdded()
    }
    // Что распозналось — видно до добавления.
    val due = text.takeIf { it.isNotBlank() }?.let {
        val quick = readQuick(it, initial, defaultDate)
        listOfNotNull(
            dueText(context, quick.date, quick.time, LocalDate.now()),
            "повтор".takeIf { quick.repeat != TaskRepeat.None },
            quick.tag?.let { tag -> "цель: $tag" },
        ).joinToString(" · ")
    }
    val hint: (@Composable () -> Unit)? =
        if (due == null) null else { { Text("Срок: $due" + if (note.isEmpty()) "" else " · есть заметка") } }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Быстрый ввод") },
        singleLine = true,
        supportingText = hint,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = { IconButton(onClick = { add() }) { Icon(AppIcons.Add, contentDescription = "Добавить") } },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
    )
}

@Composable
fun StatsTab(tasks: List<Task>, progress: Progress) {
    val today = progress.today
    val open = tasks.filter { !it.done && !it.permanent }
    val locale = Locale.forLanguageTag("ru")
    var period by rememberSaveable { mutableStateOf(0) }
    var page by rememberSaveable { mutableStateOf(-1) }
    val days = listOf(7,14,28)[period]
    val series = progress.lastDays(days)
    val titles = listOf("Серии и рекорды","Привычки","Сравнение недель","Последние 14 дней",
        "Активность за 16 недель","По дням недели","Открытые задачи")
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp)) {
        item { Modes(listOf("7 дней","14 дней","28 дней"),period) { period=it } }
        item {
            Section("Отметок · ${series.sumOf { it.second }}     Сегодня · ${progress.on(today)}") {
                val groups = series.chunked(if (days == 28) 4 else if (days == 14) 2 else 1)
                Columns(groups.map { group ->
                    val label = if (group.size == 1) group.first().first.dayOfWeek.getDisplayName(TextStyle.SHORT,locale)
                        else "${group.first().first.dayOfMonth}–${group.last().first.dayOfMonth}"
                    label to group.sumOf { it.second }
                })
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={page=0},modifier=Modifier.weight(1f)) {
                    Text("Серия · ${progress.streak} дн.    Рекорд · ${progress.bestStreak} дн.")
                }
            }
        }
        items(3) { row ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for (i in row*2+1..row*2+2) {
                    TextButton(onClick={ page=i },modifier=Modifier.weight(1f)) {
                        Text(if (i == 6) "Открытые · ${open.size}" else titles[i])
                    }
                }
            }
        }
    }
    if (page in titles.indices) FormPage(titles[page],{ page=-1 }) {
        when (page) {
            0 -> {
                Text("Текущая серия · ${progress.streak} дн.", style = MaterialTheme.typography.titleLarge)
                Text("Лучшая серия · ${progress.bestStreak} дн.")
                Text("Дней с отметками за период · ${series.count { it.second > 0 }} из $days")
            }
            1 -> if (tasks.none { it.permanent || (it.repeat == TaskRepeat.Daily && !it.done) }) {
                Text("Здесь появятся постоянные задачи и ежедневные повторы.")
            } else Habits(tasks,today)
            2 -> WeekReview(tasks,progress)
            3 -> Columns(progress.lastDays(14).map { "${it.first.dayOfMonth}" to it.second })
            4 -> Heatmap(progress)
            5 -> {
            Section("По дням недели") {
                Columns(
                    DayOfWeek.entries.map { day ->
                        day.getDisplayName(TextStyle.SHORT, locale) to progress.perDay.filterKeys { it.dayOfWeek == day }.values.sum()
                    },
                )
            }
        }
        6 -> {
            Section("Открытые задачи") {
                val rows = listOf(
                    "Просрочено" to open.count { task -> task.date?.let { it < today } == true },
                    "Сегодня" to open.count { it.date == today },
                    "Позже" to open.count { task -> task.date?.let { it > today } == true },
                    "Без срока" to open.count { it.date == null },
                )
                for ((label, value) in rows) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.width(104.dp))
                        LinearProgressIndicator(
                            progress = { if (open.isEmpty()) 0f else value.toFloat() / open.size },
                            modifier = Modifier.weight(1f),
                        )
                        Text("  $value")
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

@Composable
private fun Columns(data: List<Pair<String, Int>>) {
    val max = data.maxOf { it.second }.coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(140.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for ((label, value) in data) {
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (value > 0) "$value" else "", style = MaterialTheme.typography.labelSmall)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight(value.toFloat() / max)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
                    )
                }
                Text(label, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun Heatmap(progress: Progress) {
    val start = progress.today.with(DayOfWeek.MONDAY).minusWeeks(15)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (week in 0L..15L) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (day in 0L..6L) {
                    val date = start.plusWeeks(week).plusDays(day)
                    val count = progress.on(date)
                    val color = when {
                        date > progress.today -> Color.Transparent
                        count == 0 -> MaterialTheme.colorScheme.surfaceVariant
                        else -> MaterialTheme.colorScheme.primary.copy(alpha = (0.25f + count * 0.15f).coerceAtMost(1f))
                    }
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).background(color, RoundedCornerShape(3.dp)))
                }
            }
        }
    }
}

/** Присланный текст, пока его не правили, не разбирается: «сегодня» в заголовке статьи — не срок. */
private fun readQuick(text: String, initial: String, defaultDate: LocalDate?): QuickTask =
    if (text == initial) QuickTask(text, defaultDate ?: LocalDate.now(), null, false) else QuickAdd.parse(text, LocalDate.now(), LocalTime.now(), defaultToday = true, defaultDate = defaultDate)
