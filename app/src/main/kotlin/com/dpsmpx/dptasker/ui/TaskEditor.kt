package com.dpsmpx.dptasker.ui

import com.dpsmpx.dptasker.data.GoalLinkEntity
import android.Manifest
import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.day
import com.dpsmpx.dptasker.model.imported
import com.dpsmpx.dptasker.model.historyStats
import androidx.compose.foundation.lazy.LazyColumn
import com.dpsmpx.dptasker.model.TaskHistory
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.model.TaskMark
import com.dpsmpx.dptasker.model.TaskRepeat
import com.dpsmpx.dptasker.model.TaskRules
import com.dpsmpx.dptasker.model.TaskTree
import com.dpsmpx.dptasker.persistLater
import com.dpsmpx.dptasker.platform.PhoneCalendarInfo
import com.dpsmpx.dptasker.platform.TaskCalendar
import com.dpsmpx.dptasker.platform.TimeText
import com.dpsmpx.dptasker.model.PlanRule
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberToday(): LocalDate {
    val now = rememberNowMillis(60_000L)
    return Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
}

/** Срок словами: «Сегодня, 11:00», «Завтра», «3 нояб.», «Без срока». */
internal fun dueText(context: Context, date: LocalDate?, time: LocalTime?, today: LocalDate): String {
    if (date == null) return context.getString(R.string.tasks_no_date)
    val day = when (date) {
        today -> context.getString(R.string.tasks_today_short)
        today.plusDays(1) -> context.getString(R.string.tasks_tomorrow)
        else -> TimeText.date(context, date)
    }
    return listOfNotNull(day, time?.let { TimeText.time(context, it.hour, it.minute) }).joinToString(", ")
}

internal enum class RepeatKind { NONE, DAILY, WEEKLY, MONTHLY, YEARLY }

internal fun TaskRepeat.kind(): RepeatKind = when (this) {
    TaskRepeat.None -> RepeatKind.NONE
    TaskRepeat.Daily -> RepeatKind.DAILY
    is TaskRepeat.Weekly -> RepeatKind.WEEKLY
    is TaskRepeat.Monthly -> RepeatKind.MONTHLY
    is TaskRepeat.Yearly -> RepeatKind.YEARLY
}

internal fun repeatKindName(kind: RepeatKind): Int = when (kind) {
    RepeatKind.NONE -> R.string.tasks_repeat_none
    RepeatKind.DAILY -> R.string.tasks_repeat_daily
    RepeatKind.WEEKLY -> R.string.tasks_repeat_weekly
    RepeatKind.MONTHLY -> R.string.tasks_repeat_monthly
    RepeatKind.YEARLY -> R.string.tasks_repeat_yearly
}

internal fun reminderName(context: Context, minutes: Int?): String = when (minutes) {
    null -> context.getString(R.string.tasks_reminder_none)
    0 -> context.getString(R.string.tasks_reminder_due)
    else -> context.getString(R.string.warning_before, leadText(context, minutes))
}

/** «Низкая», «Средняя»… — сложность и срочность (D-033). */
fun levelName(level: TaskLevel): Int = when (level) {
    TaskLevel.NONE -> R.string.tasks_level_none
    TaskLevel.LOW -> R.string.tasks_level_low
    TaskLevel.MEDIUM -> R.string.tasks_level_medium
    TaskLevel.HIGH -> R.string.tasks_level_high
}

/** «Через 3 д», «через 1 мес» — тихое напоминание постоянной (D-033). */
private fun afterName(context: Context, days: Int?): String =
    if (days == null) context.getString(R.string.tasks_reminder_none) else context.getString(R.string.tasks_after, elapsedText(context, days * 86_400_000L))

/**
 * Редактор своей задачи (D-032; выбор автора — срок, напоминание, повтор, заметка,
 * флажок «В календарь»). [task] null — новая: со сроком [today] или постоянная
 * ([permanent], D-033), подзадача [parentId]. У постоянной вместо срока — тихие
 * напоминания; у существующей — подзадачи и история отметок.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskEditor(task: Task?, today: LocalDate, onDismiss: () -> Unit, parentId: String? = null, permanent: Boolean = false) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val repository = TaskerApp.graph(context).repository
    val timerSession by repository.timer.collectAsStateWithLifecycle(null)
    val calendarSettings by TaskerApp.graph(context).settings.state.collectAsStateWithLifecycle()
    val all by repository.tasks.collectAsStateWithLifecycle(emptyList())
    val advanced = rememberTasksAdvanced()
    val goalDao = TaskerApp.graph(context).goals
    val goals by remember { goalDao.goals() }.collectAsStateWithLifecycle(emptyList())
    val links by remember { goalDao.links() }.collectAsStateWithLifecycle(emptyList())
    val meters by remember { goalDao.meters() }.collectAsStateWithLifecycle(emptyList())
    val meterLinks by remember { goalDao.meterLinks() }.collectAsStateWithLifecycle(emptyList())
    var goalIds by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var meterIds by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val chosenGoals = goalIds ?: links.filter { it.taskId == task?.id }.map { it.goalId }
    val chosenMeters = meterIds ?: meterLinks.filter { it.taskId == task?.id }.map { it.meterId }
    var planText by rememberSaveable { mutableStateOf(task?.plan?.encode()) }
    val plan = planText?.let(PlanRule::decode)
    var page by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(task?.note.orEmpty()) }
    var isPermanent by rememberSaveable { mutableStateOf(task?.permanent ?: permanent) }
    var date by rememberSaveable { mutableStateOf(if (task == null) (if (permanent) null else today) else task.date) }
    var time by rememberSaveable { mutableStateOf(task?.time) }
    var reminder by rememberSaveable { mutableStateOf(task?.reminder) }
    var repeatCode by rememberSaveable { mutableStateOf(task?.repeat?.code.orEmpty()) }
    var inCalendar by rememberSaveable { mutableStateOf(task?.inCalendar ?: false) }
    var difficulty by rememberSaveable { mutableStateOf(task?.difficulty ?: TaskLevel.NONE) }
    var urgency by rememberSaveable { mutableStateOf(task?.urgency ?: TaskLevel.NONE) }
    var remindLate by rememberSaveable { mutableStateOf(task?.remindLate ?: false) }
    var remindAfterDays by rememberSaveable { mutableStateOf(task?.remindAfterDays) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var addingSubtask by rememberSaveable { mutableStateOf(false) }
    var openSubtask by remember { mutableStateOf<Task?>(null) }
    val calendarSetup = rememberTaskCalendarSetup()
    val repeat = TaskRepeat.decode(repeatCode)
    val parent = (task?.parentId ?: parentId)?.let { id -> all.firstOrNull { it.id == id } }
    val subtasks = task?.let { current -> all.filter { it.parentId == current.id } }.orEmpty()

    val write = rememberDraftWriter()

    fun save() {
        val base = task ?: Task(UUID.randomUUID().toString(), "", createdAt = System.currentTimeMillis(), parentId = parentId)
        val nudgeChanged = base.remindLate != remindLate || base.remindAfterDays != remindAfterDays || base.permanent != isPermanent
        val saved = base.copy(
            title = title,
            plan = plan,
            note = note,
            permanent = isPermanent,
            date = if (isPermanent) null else date,
            time = if (isPermanent) null else time,
            reminder = if (isPermanent) null else reminder,
            repeat = if (isPermanent) TaskRepeat.None else repeat,
            inCalendar = !isPermanent && inCalendar,
            difficulty = difficulty,
            urgency = urgency,
            remindLate = isPermanent && remindLate,
            remindAfterDays = if (isPermanent) remindAfterDays else null,
            // Настройки напоминания поменялись — напомнить можно снова.
            nudged = if (nudgeChanged) null else base.nudged,
            done = if (isPermanent) false else base.done,
        )
        val gs = goalIds
        val ms = meterIds
        write({ repository.saveTask(saved, gs, ms, expected = task) }, onDismiss)
    }

    var askDiscard by remember { mutableStateOf(false) }
    fun close() {
        if (title != task?.title.orEmpty() || note != task?.note.orEmpty() || goalIds != null || meterIds != null ||
            plan != task?.plan || date != (if (task == null && !permanent) today else task?.date) ||
            time != task?.time || reminder != task?.reminder || repeat != (task?.repeat ?: TaskRepeat.None) ||
            isPermanent != (task?.permanent ?: permanent) || difficulty != (task?.difficulty ?: TaskLevel.NONE) ||
            urgency != (task?.urgency ?: TaskLevel.NONE) || inCalendar != (task?.inCalendar ?: false) ||
            remindAfterDays != task?.remindAfterDays || remindLate != (task?.remindLate ?: false)) askDiscard = true else onDismiss()
    }
    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text("Выйти без сохранения?") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("Выйти") } },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text("Остаться") } },
        )
    }

    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                TopAppBar(
                    title = { TitleText(stringResource(if (task == null) R.string.tasks_new else R.string.tasks_edit)) },
                    navigationIcon = { IconButton(onClick = { close() }) { Icon(AppIcons.Close, contentDescription = stringResource(R.string.cancel)) } },
                    actions = { TextButton(enabled = title.isNotBlank(), onClick = ::save) { Text(stringResource(R.string.save)) } },
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parent != null) {
                        Text(stringResource(R.string.tasks_subtask_of, parent.title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it.take(Task.MAX_TITLE) },
                        label = { Text(stringResource(R.string.tasks_title)) },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SurfaceCard {
                        OptionRow(if (isPermanent) "Постоянная задача" else "Срок",
                            if (isPermanent) "Тихие напоминания" else dueText(context,date,time,today), AppIcons.Clock) { page="date" }
                        if (!isPermanent && date != null) {
                            OptionRow("Напоминание и повтор", reminderName(context, reminder) + " · " +
                                stringResource(repeatKindName(repeat.kind()))) { page="date" }
                        }
                    }
                    SurfaceCard {
                        OptionRow("Планирование", plan?.summary() ?: "Не участвует", AppIcons.Settings) { page="plan" }
                        OptionRow("Связи", "Цели · ${chosenGoals.size}    Показатели · ${chosenMeters.size}", AppIcons.TaskDone) { page="links" }
                    }
                    SurfaceCard {
                        OptionRow("Заметка", note.take(48)) { page="note" }
                        OptionRow("Другие параметры", if (subtasks.isEmpty()) "" else "Подзадачи · ${subtasks.size}") { page="other" }
                    }
                }
            }
        }
    }

    when (page) {
        "note" -> FormPage("Заметка", { page="" }, { page="" }) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(Task.MAX_NOTE) },
                        label = { Text(stringResource(R.string.tasks_note)) },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
        }
        "date" -> FormPage("Срок и напоминания", { page="" }, { page="" }) {
                    SwitchRow(stringResource(R.string.tasks_permanent), isPermanent, stringResource(R.string.tasks_permanent_text)) { isPermanent = it }
                    if (isPermanent) {
                        SwitchRow(stringResource(R.string.tasks_remind_late), remindLate, stringResource(R.string.tasks_remind_late_text)) { remindLate = it }
                        ChoiceStepper(
                            stringResource(R.string.tasks_remind_after),
                            listOf<Int?>(null) + TaskHistory.AFTER_DAYS,
                            remindAfterDays,
                            text = { afterName(context, it) },
                        ) { remindAfterDays = it }
                    } else {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.tasks_due)) },
                            supportingContent = { Text(dueText(context, date, null, today)) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { picking = "date" },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = { date = today }, label = { Text(stringResource(R.string.tasks_today_short)) })
                            AssistChip(onClick = { date = today.plusDays(1) }, label = { Text(stringResource(R.string.tasks_tomorrow)) })
                            AssistChip(onClick = { date = null }, label = { Text(stringResource(R.string.tasks_no_date)) })
                        }
                        val day = date
                        if (day != null) {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.tasks_time)) },
                                supportingContent = { Text(time?.let { TimeText.time(context, it.hour, it.minute) } ?: stringResource(R.string.tasks_no_time)) },
                                trailingContent = {
                                    if (time != null) {
                                        IconButton(onClick = { time = null }) { Icon(AppIcons.Remove, contentDescription = stringResource(R.string.tasks_no_time)) }
                                    }
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable { picking = "time" },
                            )
                            ChoiceStepper(
                                stringResource(R.string.tasks_reminder),
                                listOf<Int?>(null) + TaskRules.REMINDERS,
                                reminder,
                                text = { reminderName(context, it) },
                            ) { reminder = it }
                            ChoiceStepper(
                                stringResource(R.string.tasks_repeat),
                                RepeatKind.entries.toList(),
                                repeat.kind(),
                                text = { resources.getString(repeatKindName(it)) },
                            ) { kind ->
                                repeatCode = when (kind) {
                                    RepeatKind.NONE -> TaskRepeat.None
                                    RepeatKind.DAILY -> TaskRepeat.Daily
                                    RepeatKind.WEEKLY -> TaskRepeat.Weekly(setOf(day.dayOfWeek))
                                    RepeatKind.MONTHLY -> TaskRepeat.Monthly(day.dayOfMonth)
                                    RepeatKind.YEARLY -> TaskRepeat.Yearly(day.monthValue, day.dayOfMonth)
                                }.code
                            }
                            if (repeat is TaskRepeat.Weekly) {
                                DayChips(repeat.days) { toggled ->
                                    val days = if (toggled in repeat.days) repeat.days - toggled else repeat.days + toggled
                                    repeatCode = TaskRepeat.Weekly(days.ifEmpty { setOf<DayOfWeek>(toggled) }).code
                                }
                            }
                        }
                        SwitchRow(
                            stringResource(R.string.tasks_in_calendar),
                            inCalendar,
                            supporting = when {
                                !inCalendar -> stringResource(R.string.tasks_in_calendar_text)
                                date == null -> stringResource(R.string.tasks_in_calendar_no_date)
                                calendarSettings.taskCalendar == null -> stringResource(R.string.tasks_calendar_none)
                                else -> stringResource(R.string.tasks_in_calendar_on)
                            },
                        ) { on ->
                            if (on) calendarSetup { inCalendar = true } else inCalendar = false
                        }
                    }
        }
        "other" -> FormPage("Другие параметры", { page="" }, { page="" }) {
                    // Сложность, срочность и новые подзадачи — за настройкой (D-036, п. 3).
                    if (advanced) {
                        ChoiceStepper(stringResource(R.string.tasks_difficulty), TaskLevel.entries.toList(), difficulty, text = { resources.getString(levelName(it)) }) { difficulty = it }
                        ChoiceStepper(stringResource(R.string.tasks_urgency), TaskLevel.entries.toList(), urgency, text = { resources.getString(levelName(it)) }) { urgency = it }
                    }
                    if (task != null) {
                        HorizontalDivider()
                        if (advanced || subtasks.isNotEmpty()) Text(stringResource(R.string.tasks_subtasks), style = MaterialTheme.typography.titleSmall)
                        for (sub in subtasks) {
                            Text(
                                (if (sub.done) "✓ " else "") + sub.title,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.fillMaxWidth().clickable { openSubtask = sub }.padding(vertical = 8.dp),
                            )
                        }
                        if (advanced && TaskTree.canAddChild(all, task.id)) {
                            TextButton(onClick = { addingSubtask = true }) { Text(stringResource(R.string.tasks_add_subtask)) }
                        } else if (advanced) {
                            Text("Достигнута максимальная глубина подзадач.")
                        }
                        if (advanced || subtasks.isNotEmpty()) HorizontalDivider()
                        TaskHistoryBlock(task)
                        HorizontalDivider()
                        TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    }
            if (task != null && timerSession?.taskId == task.id)
                Text("Перед архивированием завершите или сбросьте таймер.")
            else if (task != null) TextButton(onClick = {
                write({ repository.archive(task.id, true) }, onDismiss)
            }) { Text("Переместить в архив") }
        }
        "links" -> LinkEditor(goals, meters, chosenGoals, chosenMeters, { page="" }) { gs, ms ->
            goalIds = gs
            meterIds = ms
            page=""
        }
        "plan" -> RuleEditor(plan, all.filter { it.id != task?.id }, { page="" }) {
            planText = it?.encode()
            page=""
        }
    }
    when (picking) {
        "date" -> {
            val state = rememberDatePickerState(initialSelectedDateMillis = (date ?: today).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(onClick = {
                        state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                        picking = null
                    }) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
            ) { DatePicker(state) }
        }
        "time" -> {
            val initial = time ?: LocalTime.of(TaskRules.DAY_HOUR, 0)
            TimePickerDialog(initial.hour, initial.minute, onDismiss = { picking = null }) { hour, minute ->
                time = LocalTime.of(hour, minute)
                picking = null
            }
        }
    }
    if (addingSubtask && task != null) TaskEditor(null, today, onDismiss = { addingSubtask = false }, parentId = task.id, permanent = task.permanent)
    openSubtask?.let { sub -> TaskEditor(sub, today, onDismiss = { openSubtask = null }) }
    if (confirmDelete && task != null) {
        val completeList by repository.allTasks.collectAsStateWithLifecycle(all)
        val children = TaskTree.descendants(completeList, task.id)
        val nested = children.size
        val history by repository.marks.collectAsStateWithLifecycle(emptyList())
        val losses = history.count { it.taskId == task.id || it.taskId in children }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.tasks_delete_title)) },
            text = {
                Text((if (nested == 0) task.title else task.title + "\n" + pluralStringResource(R.plurals.tasks_delete_subtasks, nested, nested)) +
                    "\nБудут удалены связи и отметки ($losses). Архив сохраняет историю.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    write({
                        TaskerApp.undoDelete.value = checkNotNull(repository.deleteTaskUndoable(task.id)) { DELETE_BLOCKED }
                    }, onDismiss)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * История отметок задачи (D-033; идея — DP_Repeated_Tasks): сколько раз, «обычно раз
 * в … (от … до …)», сколько прошло; отметки с промежутком до предыдущей; «Добавить
 * прошлую отметку» и удаление ошибочной.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TaskHistoryBlock(task: Task) {
    val context = LocalContext.current
    val repository = TaskerApp.graph(context).repository
    val all by repository.marks.collectAsStateWithLifecycle(emptyList())
    val marks = remember(all, task.id) { all.filter { it.taskId == task.id }.sortedBy { it.at } }
    val stats = remember(marks) { historyStats(marks) }
    val now = rememberNowMillis(60_000L)
    var showAll by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingMark by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<TaskMark?>(null) }
    Text(stringResource(R.string.tasks_history), style = MaterialTheme.typography.titleSmall)
    val last = stats.last
    Text(
        listOfNotNull(
            pluralStringResource(R.plurals.tasks_done_times, stats.count, stats.count),
            stats.average?.let { avg ->
                stringResource(R.string.tasks_usually_range, elapsedText(context, avg), elapsedText(context, stats.shortest ?: avg), elapsedText(context, stats.longest ?: avg))
            },
            if (marks.isEmpty()) stringResource(R.string.tasks_never_done) else last?.let { stringResource(R.string.tasks_ago, elapsedText(context, now - it)) },
        ).joinToString(" · "),
        style = MaterialTheme.typography.bodyMedium,
        color = if (TaskHistory.late(stats, now)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val dailyCounts = remember(marks) { marks.filter { it.imported }.groupingBy { it.day() }.eachCount() }
    fun dateLabel(mark: TaskMark): String =
        if (mark.imported) mark.day().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.forLanguageTag("ru")))
        else DateUtils.formatDateTime(context, mark.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH)

    @Composable
    fun HistoryRow(position: Int) {
        val index = marks.lastIndex - position
        val mark = marks[index]
        val gap = if (!mark.imported && index > 0 && !marks[index - 1].imported) mark.at - marks[index - 1].at else null
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f).clickable(enabled = !mark.imported || mark.seconds != null) { editingMark = mark.id }) {
                Text(dateLabel(mark))
                mark.seconds?.let { seconds ->
                    val label = if (mark.id.startsWith("pyd-")) "Сумма за день" else "Длительность"
                    Text("$label · " + "%02d:%02d:%02d".format(seconds/3600, seconds/60%60, seconds%60),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (gap != null) Text(stringResource(R.string.tasks_after_previous, elapsedText(context, gap)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { deleting = mark }) { Icon(AppIcons.Delete, contentDescription = stringResource(R.string.tasks_delete_mark)) }
        }
    }
    repeat(minOf(marks.size, HISTORY_ROWS)) { HistoryRow(it) }
    if (marks.size > HISTORY_ROWS) {
        TextButton(onClick = { showAll = true }) { Text(stringResource(R.string.tasks_more, marks.size - HISTORY_ROWS)) }
    }
    if (showAll) {
        Dialog(onDismissRequest = { showAll = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                    TextButton(onClick = { showAll = false }) { Text("‹  История · ${marks.size}") }
                    LazyColumn(Modifier.weight(1f)) {
                        items(marks.size, key = { marks[marks.lastIndex - it].id }) { HistoryRow(it) }
                    }
                }
            }
        }
    }
    TextButton(onClick = { adding = true }) { Text(stringResource(R.string.tasks_add_mark)) }
    if (adding) MarkEditor(task, null) { adding = false }
    marks.find { it.id == editingMark }?.let { mark ->
        MarkEditor(task, mark) { editingMark = null }
    }
    val writeMark = rememberDraftWriter()
    deleting?.let { mark ->
        val protected = mark.imported && mark.seconds != null && (dailyCounts[mark.day()] ?: 0) > 1
        val reason = "Здесь хранится время за весь день. Сначала измените сумму или удалите отметку без времени."
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.tasks_delete_mark)) },
            text = { Text(if (protected) reason else dateLabel(mark)) },
            confirmButton = {
                if (!protected) TextButton(onClick = {
                    deleting = null
                    writeMark({ check(repository.deleteMark(mark.id)) { reason } }) {}
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Сколько отметок видно сразу. */
private const val HISTORY_ROWS = 10

/**
 * Готовность к записи в календарь (D-032, п. 6): разрешение на чтение и запись
 * календаря, потом — выбор календаря, если он ещё не выбран. Всё есть — сразу [then].
 */
@Composable
fun rememberTaskCalendarSetup(forceChoose: Boolean = false): (then: () -> Unit) -> Unit {
    val context = LocalContext.current
    val store = TaskerApp.graph(context).settings
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (TaskCalendar.granted(context)) {
            if (forceChoose || store.state.value.taskCalendar == null) choosing = true else pending?.invoke().also { pending = null }
        } else {
            pending = null
        }
    }
    if (choosing) {
        TaskCalendarDialog(
            onDismiss = {
                choosing = false
                pending = null
            },
        ) { id ->
            store.update { it.copy(taskCalendar = id) }
            choosing = false
            pending?.invoke()
            pending = null
        }
    }
    return { then ->
        pending = then
        when {
            !TaskCalendar.granted(context) -> permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
            forceChoose || store.state.value.taskCalendar == null -> choosing = true
            else -> {
                pending = null
                then()
            }
        }
    }
}

/** Выбор календаря для задач: только те, куда можно писать. */
@Composable
private fun TaskCalendarDialog(onDismiss: () -> Unit, onChoose: (Long) -> Unit) {
    val context = LocalContext.current
    val calendars by produceState<List<PhoneCalendarInfo>?>(null) { value = withContext(Dispatchers.IO) { TaskCalendar.writable(context) } }
    val settings by TaskerApp.graph(context).settings.state.collectAsStateWithLifecycle()
    val current = settings.taskCalendar
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tasks_calendar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.tasks_calendar_text), style = MaterialTheme.typography.bodyMedium)
                val list = calendars
                when {
                    list == null -> Text(stringResource(R.string.tasks_loading))
                    list.isEmpty() -> Text(stringResource(R.string.tasks_calendar_empty))
                    else -> for (calendar in list) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().selectable(selected = calendar.id == current, role = Role.RadioButton) { onChoose(calendar.id) },
                        ) {
                            RadioButton(selected = calendar.id == current, onClick = null)
                            Column(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp)) {
                                Text(calendar.name.ifBlank { calendar.account })
                                if (calendar.account.isNotBlank()) Text(calendar.account, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Доска, сложность, срочность и добавление подзадач включены в настройках. */
@Composable
fun rememberTasksAdvanced(): Boolean = TaskerApp.graph(LocalContext.current).settings.state.collectAsStateWithLifecycle().value.advanced
