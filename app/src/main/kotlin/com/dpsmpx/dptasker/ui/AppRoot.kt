package com.dpsmpx.dptasker.ui

import androidx.compose.material3.Switch
import com.dpsmpx.dptasker.model.TaskBackup
import androidx.compose.material3.AlertDialog
import com.dpsmpx.dptasker.persist
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.LaunchedEffect
import android.widget.Toast
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.FilterChip
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.model.Progress
import java.time.ZoneId
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.TaskBackupFormat
import com.dpsmpx.dptasker.persistLater
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class Screen(val title: String, val icon: ImageVector) {
    TODAY("Сегодня", AppIcons.Clock),
    TASKS("Задачи", AppIcons.TaskOpen),
    GOALS("Цели", AppIcons.TaskDone),
    STATS("Графики", AppIcons.Sort),
    SETTINGS("Настройки", AppIcons.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        TaskerApp.undoDelete.collect { restore ->
            if (restore != null) {
                TaskerApp.undoDelete.value = null
                val result = snackbar.showSnackbar("Задача удалена", "Отменить", duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) persist { restore() }
            }
        }
    }
    val graph = TaskerApp.graph(LocalContext.current)
    val today = rememberToday()
    androidx.compose.runtime.LaunchedEffect(today) { graph.repository.updateDay(today) }
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val start = Screen.valueOf(prefs.order.first { it !in prefs.hidden })
    var screen by rememberSaveable { mutableStateOf(start) }
    var todayMode by rememberSaveable { mutableStateOf(0) }
    // Null follows today's date across midnight; a chosen date stays selected across tabs.
    var planDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    BackHandler(enabled = screen != start) { screen = start }
    Scaffold(
        topBar = { if (screen != Screen.TODAY) TopAppBar(title = { Text(screen.title) }) },
        bottomBar = {
            NavigationBar {
                for (item in prefs.order.filter { it !in prefs.hidden }.map { Screen.valueOf(it) } + Screen.SETTINGS) {
                    NavigationBarItem(
                        selected = screen == item,
                        onClick = { screen = item },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.title) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val tabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            tabs.SaveableStateProvider(screen.name) {
            when (screen) {
                Screen.TODAY -> TodayScreen(snackbar, todayMode, planDate ?: today,
                    { planDate = it.takeUnless { date -> date == today } }) { todayMode = it }
                Screen.TASKS -> TasksScreen(snackbar) { selected ->
                    planDate = selected.takeUnless { it == today }
                    todayMode = 1
                    screen = Screen.TODAY
                }
                Screen.STATS -> StatsScreen()
                Screen.GOALS -> GoalsScreen(snackbar)
                Screen.SETTINGS -> SettingsScreen()
            }
            }
        }
    }
}

@Composable
private fun StatsScreen() {
    val repository = TaskerApp.graph(LocalContext.current).repository
    val tasks by repository.tasks.collectAsStateWithLifecycle(emptyList())
    val marks by repository.marks.collectAsStateWithLifecycle(emptyList())
    var mode by rememberSaveable { mutableStateOf(0) }
    Column {
        Modes(listOf("Обзор", "Время", "Журнал"), mode) { mode = it }
        if (mode == 0) StatsTab(tasks, Progress.of(marks, rememberToday(), ZoneId.systemDefault()))
        else HistoryScreen(tasks, marks, mode == 1)
    }
}

@Composable
private fun Choice(title: String, options: List<String>, selected: Int, onChange: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(title)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { index, name ->
                FilterChip(selected = index == selected, onClick = { onChange(index) }, label = { Text(name) })
            }
        }
    }
}

@Composable
private fun SettingsScreen() {
    val context = LocalContext.current.applicationContext
    val graph = TaskerApp.graph(context)
    val advanced = rememberTasksAdvanced()
    val calendarSetup = rememberTaskCalendarSetup(forceChoose = true)

    fun report(ok: Boolean) {
        val text = if (ok) R.string.done else R.string.file_failed
        context.mainExecutor.execute { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(TaskBackupFormat.MIME)) { uri ->
        if (uri != null) persistLater {
            report(
                runCatching {
                    val snapshot = graph.repository.exportAll()
                    TaskBackupFormat.writeVerified(
                        snapshot, Instant.now(),
                        { checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) },
                        { checkNotNull(context.contentResolver.openInputStream(uri)) },
                    )
                }.isSuccess,
            )
        }
    }
    var incoming by remember { mutableStateOf<TaskBackup?>(null) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) persistLater {
            runCatching {
                context.contentResolver.openInputStream(uri)!!.use { TaskBackupFormat.read(it) }
            }.onSuccess { data -> context.mainExecutor.execute { incoming = data } }
                .onFailure { report(false) }
        }
    }
    incoming?.let { data ->
        AlertDialog(
            onDismissRequest = { incoming = null },
            title = { Text("Импорт DP Tasker") },
            text = {
                val goalLinks by remember { graph.goals.links() }.collectAsStateWithLifecycle(null)
                val meterLinks by remember { graph.goals.meterLinks() }.collectAsStateWithLifecycle(null)
                val changes = remember(data, goalLinks, meterLinks) {
                    val goals = goalLinks?.mapTo(hashSetOf()) { it.taskId to it.goalId }
                    val meters = meterLinks?.mapTo(hashSetOf()) { it.taskId to it.meterId }
                    if (goals == null || meters == null) "Проверка связей…"
                    else {
                        val addedGoals = data.goalLinks.distinct().count { (it.taskId to it.goalId) !in goals }
                        val addedMeters = data.meters.sumOf { m -> m.taskIds.distinct().count { (it to m.id) !in meters } }
                        "Новые связи с целями · $addedGoals, с показателями · $addedMeters. Текущие связи сохранятся."
                    }
                }
                val badHour = data.settings["digestHour"]?.let { value ->
                    value.toIntOrNull()?.let { com.dpsmpx.dptasker.platform.validDigestHour(it) } != true
                } == true
                Text("Задач · ${data.tasks.size}, отметок · ${data.marks.size}, целей · ${data.goals.size}, показателей · ${data.meters.size}.\n\nЗаписи с совпадающими ID будут обновлены. Остальные останутся. \n\n$changes\n\nСобытия календаря не изменятся. Чтобы продолжить запись, включите её у нужных задач." +
                    (if (badHour) " Некорректный час сводки пропустим." else "") +
                    (if (data.settings.isEmpty()) "" else " Настройки будут восстановлены из файла.") +
                    (if (data.schedules.isEmpty()) "" else
                        "\n\nПланов по датам · ${data.schedules.size}. Планы на эти даты будут заменены, остальные сохранятся."),
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = {
                incoming = null
                persistLater {
                    try {
                        graph.repository.importAll(data)
                        graph.repository.scheduleMorningDigest()
                        report(true)
                    } catch (e: IllegalStateException) {
                        context.mainExecutor.execute {
                            Toast.makeText(context, e.message ?: context.getString(R.string.file_failed), Toast.LENGTH_LONG).show()
                        }
                    } catch (_: Exception) {
                        report(false)
                    }
                }
            }) { Text("Импортировать") } },
            dismissButton = { TextButton(onClick = { incoming = null }) { Text("Отмена") } },
        )
    }
    val backup by graph.autoBackup.state.collectAsStateWithLifecycle()
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) persistLater {
            graph.autoBackup.choose(uri)
            if (graph.autoBackup.run() == false) report(false)
        }
    }
    var about by rememberSaveable { mutableStateOf(false) }
    if (about) {
        BackHandler { about = false }
        AboutScreen()
        return
    }
    val prefs by graph.settings.state.collectAsStateWithLifecycle()
    val sections = listOf("Оформление", "Главный экран", "Планирование", "Напоминания",
        "Задачи и календарь", "Данные и копии", "Справка", "О программе")
    var section by rememberSaveable { mutableStateOf(-1) }
    if (section < 0) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            SurfaceCard {
                sections.forEachIndexed { index, label -> OptionRow(label) {
                    if (index == 7) about = true else section = index
                } }
            }
        }
        return
    }
    BackHandler { section = -1 }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TextButton(onClick = { section = -1 }) { Text("‹  " + sections[section]) }
        if (section == 2) DayDefaults()
        if (section == 6) HelpTopics()
        if (section == 3) {
        ReminderHealth(problemsOnly = false)
        TestReminderButton()
        }
        if (section == 0) {
        Choice("Тема", listOf("Системная", "Светлая", "Тёмная"), prefs.theme) { i -> graph.settings.update { it.copy(theme = i) } }
        Choice("Цвет", listOf("Как в системе", "Зелёный", "Синий", "Фиолетовый", "Оранжевый"), prefs.accent) { i -> graph.settings.update { it.copy(accent = i) } }
        }
        if (section == 1) {
        Text("Порядок разделов (первый открывается при запуске)", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        prefs.order.forEachIndexed { index, name ->
            fun move(to: Int) = graph.settings.update { p -> p.copy(order = p.order.toMutableList().apply { add(to, removeAt(index)) }) }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Screen.valueOf(name).title, Modifier.weight(1f))
                if (name != "TODAY") {
                    Switch(checked = name !in prefs.hidden, onCheckedChange = { on -> graph.settings.update { p -> p.copy(hidden = if (on) p.hidden - name else p.hidden + name) } })
                }
                TextButton(onClick = { move(index - 1) }, enabled = index > 0) { Text("↑") }
                TextButton(onClick = { move(index + 1) }, enabled = index < prefs.order.lastIndex) { Text("↓") }
            }
        }
        Choice("Плотность списка", listOf("Компактная", "Обычная", "Просторная"), prefs.density) { i -> graph.settings.update { it.copy(density = i) } }
        }
        if (section == 3) {
        SwitchRow("Заметки в уведомлениях", prefs.notificationNotes, "Текст заметки будет виден в уведомлениях на телефоне") { on ->
            graph.settings.update { it.copy(notificationNotes = on) }
        }
        val hours = listOf(0, 7, 8, 9, 10)
        Choice("Утренняя сводка", listOf("Выкл", "7:00", "8:00", "9:00", "10:00"), hours.indexOf(prefs.digestHour)) { i ->
            graph.settings.update { it.copy(digestHour = hours[i]) }
            persistLater { graph.repository.scheduleMorningDigest() }
        }
        }
        if (section == 1) {
        SwitchRow("Прогресс дня", prefs.showHeader) { on -> graph.settings.update { it.copy(showHeader = on) } }
        SwitchRow("Цели на «Сегодня»", prefs.showGoals) { on -> graph.settings.update { it.copy(showGoals = on) } }
        SwitchRow("Постоянные на «Сегодня»", prefs.showRoutine) { on -> graph.settings.update { it.copy(showRoutine = on) } }
        SwitchRow("Впереди 7 дней", prefs.showSoon) { on -> graph.settings.update { it.copy(showSoon = on) } }
        SwitchRow("Воскресный обзор", prefs.showReview) { on -> graph.settings.update { it.copy(showReview = on) } }
        SwitchRow("Таймер в списках", prefs.showTimer) { on -> graph.settings.update { it.copy(showTimer = on) } }
        SwitchRow("Быстрый ввод", prefs.showQuick) { on -> graph.settings.update { it.copy(showQuick = on) } }
        SwitchRow("Свайпы", prefs.swipe, "Вправо — сделано, влево — на завтра") { on -> graph.settings.update { it.copy(swipe = on) } }
        }
        if (section == 4) {
        SwitchRow(stringResource(R.string.tasks_advanced), advanced, stringResource(R.string.tasks_advanced_text)) { on ->
            graph.settings.update { it.copy(advanced = on) }
        }
        SwitchRow("Заметки в календаре", prefs.calendarNotes, "Заметку увидят участники общего календаря. Изменение действует при следующей записи события.") { on ->
            graph.settings.update { it.copy(calendarNotes = on) }
        }
        Item(R.string.tasks_calendar) {
            calendarSetup {}
        }
        }
        if (section == 5) {
        Text("Копии содержат задачи, заметки и историю в открытом JSON. Выберите личную папку, доступную только вам.", Modifier.padding(16.dp))
        Item(R.string.export_tasks) { export.launch(TaskBackupFormat.fileName(LocalDate.now())) }
        Item(R.string.import_tasks) { import.launch(arrayOf("*/*")) }
        ListItem(
            headlineContent = { Text("Автокопия в папку") },
            supportingContent = {
                val saved = backup.savedAt
                val destination = backup.folder?.let { value ->
                    val uri = android.net.Uri.parse(value)
                    val path = runCatching { android.provider.DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
                    listOfNotNull(uri.authority, path).joinToString(" · ")
                }
                Text(
                    when {
                        backup.folder == null -> "Выключена. Копия за каждый день, хранятся 7 последних"
                        backup.failed -> "Не удалось записать — выберите папку заново"
                        saved == null -> "Включена, копий пока нет"
                        else -> "Последняя копия: " + DateTimeFormatter.ofPattern("d MMMM, HH:mm", Locale.forLanguageTag("ru"))
                            .format(Instant.ofEpochMilli(saved).atZone(ZoneId.systemDefault()))
                    } + destination?.let { "\n$it" }.orEmpty(),
                )
            },
            trailingContent = {
                if (backup.folder != null) TextButton(onClick = { graph.autoBackup.disable() }) { Text("Выключить") }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { folder.launch(null) },
        )
        if (backup.folder != null) TextButton(onClick = {
            persistLater { report(graph.autoBackup.run() == true) }
        }) { Text("Создать копию сейчас") }
        TimerRecovery()
        LegacySnapshot()
        }
    }
}

@Composable
private fun Item(title: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 2.dp),
    )
}
