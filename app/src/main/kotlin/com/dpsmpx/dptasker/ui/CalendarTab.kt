package com.dpsmpx.dptasker.ui

import kotlinx.coroutines.launch
import com.dpsmpx.dptasker.model.TaskRepeat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.occursOn
import com.dpsmpx.dptasker.platform.TimeText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Месяц: точки — сколько дел на день; ниже дела выбранного дня и быстрое добавление на него. */
@Composable
internal fun CalendarTab(tasks: List<Task>, now: Long, today: LocalDate, snackbar: SnackbarHostState, onPlan: () -> Unit, onOpen: (Task) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var monthText by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toString()) }
    var dayText by rememberSaveable { mutableStateOf(today.toString()) }
    val month = LocalDate.parse(monthText)
    val selected = LocalDate.parse(dayText)
    val open = tasks.filter { !it.done && !it.permanent }
    val start = month.with(DayOfWeek.MONDAY)
    val weeks = (month.dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
    val locale = Locale.forLanguageTag("ru")

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { monthText = month.minusMonths(1).toString() }) { Text("‹") }
                val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.uppercase() }
                Text(
                    "$name ${month.year}",
                    Modifier.weight(1f).clickable {
                        monthText = today.withDayOfMonth(1).toString()
                        dayText = today.toString()
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = { monthText = month.plusMonths(1).toString() }) { Text("›") }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 8.dp)) {
                Row {
                    for (day in DayOfWeek.entries) {
                        Text(day.getDisplayName(TextStyle.SHORT, locale), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
                for (week in 0 until weeks) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (index in 0 until 7) {
                            val date = start.plusDays(week * 7L + index)
                            val count = open.count { it.occursOn(date) }
                            val fill = when (date) {
                                selected -> MaterialTheme.colorScheme.primaryContainer
                                today -> MaterialTheme.colorScheme.surfaceVariant
                                else -> Color.Transparent
                            }
                            Column(
                                Modifier.weight(1f).background(fill, RoundedCornerShape(8.dp)).clickable { dayText = date.toString() }.padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "${date.dayOfMonth}",
                                    color = if (date.month == month.month) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                )
                                Text("•".repeat(count.coerceAtMost(3)), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                GroupTitle(TimeText.date(context, selected))
                if (selected == today) TextButton(onClick = onPlan) { Text("План дня") }
            }
        }
        item { QuickAddBar(defaultDate = selected) }
        items(open.filter { it.occursOn(selected) }.sortedBy { it.time }, key = { it.id }) { task ->
            TaskRow(task, 0, open, false, null, now, today, snackbar, onToggle = {}, onDone = {
                if (task.repeat != TaskRepeat.None && selected > today && selected != task.date) {
                    scope.launch { snackbar.showSnackbar("Это будущий повтор: отметьте ближайший") }
                } else {
                    markDone(context, scope, snackbar, task)
                }
            }, onOpen = { onOpen(task) })
        }
    }
}
