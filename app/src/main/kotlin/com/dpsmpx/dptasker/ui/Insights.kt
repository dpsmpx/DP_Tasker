package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.data.GoalEntity
import com.dpsmpx.dptasker.model.Progress
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.persistLater
import java.time.DayOfWeek

/** Выбор цели в редакторе задачи; "" — без цели. */
@Composable
fun GoalPicker(goals: List<GoalEntity>, selected: String, onSelect: (String) -> Unit) {
    if (goals.isEmpty()) return
    Column {
        Text("Цель", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = selected.isEmpty(), onClick = { onSelect("") }, label = { Text("Нет") })
            for (goal in goals) {
                FilterChip(selected = selected == goal.id, onClick = { onSelect(goal.id) }, label = { Text(goal.title) })
            }
        }
    }
}

/** До трёх незавершённых целей на «Сегодня». */
@Composable
fun GoalsStrip(tasks: List<Task>) {
    val dao = TaskerApp.graph(LocalContext.current).goals
    val goals by remember { dao.goals() }.collectAsStateWithLifecycle(emptyList())
    val links by remember { dao.links() }.collectAsStateWithLifecycle(emptyList())
    val active = goals.map { goal ->
        val ids = links.filter { it.goalId == goal.id }.map { it.taskId }.toSet()
        val steps = tasks.filter { it.id in ids && !it.permanent && it.repeat == TaskRepeat.None }
        val fraction = when {
            goal.target > 0 -> goal.progress.toFloat() / goal.target
            steps.isEmpty() -> 0f
            else -> steps.count { it.done }.toFloat() / steps.size
        }
        goal to fraction.coerceAtMost(1f)
    }.filter { it.second < 1f }.take(3)
    if (active.isEmpty()) return
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            for ((goal, fraction) in active) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        val count = if (goal.target > 0) " · ${goal.progress} из ${goal.target}" else ""
                        Text(goal.title + count, style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    if (goal.target > 0) {
                        TextButton(onClick = { persistLater { dao.save(goal.copy(progress = goal.progress + 1)) } }) { Text("+1") }
                    }
                }
            }
        }
    }
}

/** Обзор недели: сравнение с прошлой и самые частые дела за 30 дней. */
@Composable
fun WeekReview(tasks: List<Task>, progress: Progress) {
    val repository = TaskerApp.graph(LocalContext.current).repository
    val marks by repository.marks.collectAsStateWithLifecycle(emptyList())
    val monday = progress.today.with(DayOfWeek.MONDAY)
    val days = 0L until progress.today.dayOfWeek.value.toLong()
    val current = days.sumOf { progress.on(monday.plusDays(it)) }
    val previous = days.sumOf { progress.on(monday.minusWeeks(1).plusDays(it)) }
    val since = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
    val titles = tasks.associate { it.id to it.title }
    val top = marks.filter { it.at >= since }.groupingBy { it.taskId }.eachCount()
        .entries.filter { it.key in titles }.sortedByDescending { it.value }.take(5)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Обзор недели", style = MaterialTheme.typography.titleSmall)
            val delta = current - previous
            Text("Сделано: $current · " + if (delta >= 0) "+$delta к прошлой неделе" else "$delta к прошлой неделе")
            if (top.isNotEmpty()) {
                Text("Чаще всего за 30 дней", style = MaterialTheme.typography.labelMedium)
                for (entry in top) Text("${titles[entry.key]} — ${entry.value}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
