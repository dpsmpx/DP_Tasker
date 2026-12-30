package com.dpsmpx.dptasker.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.*
import com.dpsmpx.dptasker.platform.TaskCalendar
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

private val periodDay = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("ru"))

private fun LocalDate.plusClamped(days: Long) = minOf(plusDays(days), LocalDate.of(9999, 12, 31))

@Composable
internal fun PlanPeriod(
    initial: LocalDate,
    today: LocalDate,
    tasks: List<Task>,
    marks: List<TaskMark>,
    close: (LocalDate?) -> Unit,
) {
    val context = LocalContext.current
    val graph = TaskerApp.graph(context)
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val repo = graph.repository
    val scope = rememberCoroutineScope()
    var first by rememberSaveable { mutableStateOf(initial) }
    var last by rememberSaveable { mutableStateOf(initial.plusClamped(6)) }
    val count = last.toEpochDay() - first.toEpochDay() + 1
    var picker by rememberSaveable { mutableIntStateOf(0) }
    var start by rememberSaveable { mutableIntStateOf(prefs.dayStart) }
    var end by rememberSaveable { mutableIntStateOf(prefs.dayEnd) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val stop = remember { AtomicBoolean() }
    var result by remember { mutableStateOf<PeriodResult?>(null) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            calendar = granted
            note = if (granted) "" else "Нет доступа к календарю. Его события не будут учтены."
        }

    fun run() {
        val hours = DayHours(start, end, prefs.dayGap)
        val includeCalendar = calendar
        val from = first
        val to = last
        note = ""
        running = true
        stop.set(false)
        result = PeriodResult()
        scope.launch {
            var latest = PeriodResult()
            try {
                val summary =
                    withContext(Dispatchers.Default) {
                        val single = tasks.oneOffDates()
                        val own = tasks.mapNotNull { it.eventId }.toSet()
                        val booked = repo.plannedOnce(today, single)
                        val worker = coroutineContext
                        fillPeriod(
                            from,
                            to,
                            tasks,
                            marks,
                            booked,
                            hours,
                            load = repo::planWindow,
                            save = { plan, expected -> repo.applyPlan(plan, expected, tasks) },
                            busy = { date ->
                                if (!includeCalendar) emptyList()
                                else
                                    withContext(Dispatchers.IO) {
                                        TaskCalendar.busyOn(context, date, own, hours.until)
                                    }
                            },
                            stopped = { stop.get() || !worker.isActive },
                            progress = { update ->
                                latest = update
                                if (update.processed % 10L == 0L || update.processed == 1L)
                                    withContext(Dispatchers.Main) { result = update }
                            },
                        )
                    }
                latest = summary
                note =
                    when {
                        summary.changed -> "Данные или дата изменились. Повторите расчёт."
                        summary.processed < count -> "Расчёт остановлен. Готовые дни сохранены."
                        else -> "Расчёт завершён."
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                calendar = false
                note = "Проверьте доступ к календарю. Готовые дни сохранены."
            } catch (_: Exception) {
                note = "Не удалось закончить расчёт. Готовые дни сохранены. Повторите попытку."
            } finally {
                result = latest
                running = false
            }
        }
    }

    FormPage("План на период", { if (running) stop.set(true) else close(null) }) {
        val summary = result
        if (summary == null) {
            SurfaceCard {
                OptionRow("Начало", first.format(periodDay)) { picker = 1 }
                OptionRow("Конец включительно", last.format(periodDay)) { picker = 2 }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (days in listOf(7L, 30L)) {
                    OutlinedButton(
                        onClick = { last = first.plusClamped(days - 1) },
                        enabled = first.plusDays(days - 1).year <= 9999,
                    ) {
                        Text("$days дней")
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TimeField("С", start) { start = it }
                TimeField("До", end) { end = it }
            }
            Text(
                "Перерыв · ${prefs.dayGap} мин" + if (end <= start) " · До следующего дня" else "",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(calendar) { checked ->
                        if (checked) permission.launch(Manifest.permission.READ_CALENDAR)
                        else calendar = false
                    }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = calendar, onCheckedChange = null)
                Text("Учесть события календаря", Modifier.padding(start = 12.dp))
            }
            Text(
                "Заполнятся только дни без плана. Разовые задачи попадут в план один раз, повторы — по расписанию. Сроки и напоминания сохранятся.",
                style = MaterialTheme.typography.bodyMedium,
            )
            val warning =
                when {
                    first < today -> "Начните с сегодняшнего дня или позже."
                    count < 1 -> "Выберите конец периода не раньше начала."
                    tasks.none { !it.archived && !it.done && it.plan != null } ->
                        "Сначала укажите длительность хотя бы одной активной задачи."
                    else -> ""
                }
            if (warning.isNotEmpty()) Text(warning, color = MaterialTheme.colorScheme.error)
            Button(
                onClick = ::run,
                enabled = warning.isEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (count > 0) "Составить планы · дней $count" else "Составить планы")
            }
        } else {
            Text("${first.format(periodDay)} — ${last.format(periodDay)}")
            LinearProgressIndicator(
                progress = { summary.processed.toFloat() / count },
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Обработано дней · ${summary.processed} из $count")
            Text("Новых планов · ${summary.saved}", style = MaterialTheme.typography.titleLarge)
            Text(
                "Уже было · ${summary.existing}\nБез интервалов · ${summary.empty}\nС конфликтами · ${summary.conflicts}"
            )
            if (summary.omitted > 0) Text("Пропущено необязательных задач · ${summary.omitted}")
            if (running) {
                Text("Оставайтесь на этом экране. При остановке готовые планы сохранятся.")
                OutlinedButton(onClick = { stop.set(true) }) { Text("Остановить") }
            }
        }
        if (note.isNotEmpty()) Text(note)
        if (!running && summary != null) {
            summary.firstConflict?.let { date ->
                Text(
                    "В эти дни не удалось разместить все обязательные задачи. План на них оставлен пустым."
                )
                OutlinedButton(onClick = { close(date) }) {
                    Text("Проверить ${date.format(periodDay)}")
                }
            }
            Button(onClick = { close(first) }, modifier = Modifier.fillMaxWidth()) {
                Text("Открыть начало периода")
            }
            TextButton(
                onClick = {
                    result = null
                    note = ""
                }
            ) {
                Text("Изменить период")
            }
        }
    }
    if (picker != 0)
        PlanDatePicker(if (picker == 1) first else last, { picker = 0 }) { value ->
            if (picker == 1) {
                first = value
                if (last < first) last = first.plusClamped(6)
            } else last = value
            picker = 0
        }
}
