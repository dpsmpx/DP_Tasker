package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.*
import com.dpsmpx.dptasker.model.*
import java.time.*

@Composable
internal fun Modes(labels: List<String>, index: Int, change: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(colors.surfaceContainerHigh, RoundedCornerShape(16.dp))
            .padding(3.dp)
    ) {
        labels.forEachIndexed { i, label ->
            Surface(
                selected = i == index,
                onClick = { change(i) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(13.dp),
                color = if (index == i) colors.surface else colors.surfaceContainerHigh,
                contentColor = if (index == i) colors.primary else colors.onSurfaceVariant,
            ) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
internal fun FormPage(
    title: String,
    close: () -> Unit,
    apply: (() -> Unit)? = null,
    snackbar: SnackbarHostState? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = close,
        properties =
            DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = close) { Icon(AppIcons.Close, "Закрыть") }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (apply != null) TextButton(onClick = apply) { Text("Готово") }
                }
                Column(
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    content = content,
                )
                if (snackbar != null) SnackbarHost(snackbar)
            }
        }
    }
}

@Composable
internal fun OptionRow(
    label: String,
    value: String = "",
    icon: ImageVector? = null,
    expanded: Boolean = false,
    click: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = click)
            .heightIn(min = 50.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (value.isNotBlank())
                Text(
                    value,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
        Icon(
            if (expanded) AppIcons.ExpandMore else AppIcons.ExpandRight,
            null,
            tint = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
internal fun DayHeader(date: LocalDate, done: Int, total: Int, show: Boolean, click: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 715
    Box(Modifier.fillMaxWidth()) {
        Canvas(
            Modifier.align(Alignment.BottomEnd)
                .fillMaxWidth(.39f)
                .height(if (compact) 72.dp else 98.dp)
        ) {
            val w = size.width
            val h = size.height
            drawCircle(
                androidx.compose.ui.graphics.Color(0xffffbe58),
                .22f * h,
                Offset(w * .55f, h * .44f),
            )
            for (i in 0..2) {
                val y = h * (.63f + i * .12f)
                drawPath(
                    Path().apply {
                        moveTo(0f, h)
                        cubicTo(w * .25f, y - h * .33f, w * .46f, y + h * .34f, w, y - h * .16f)
                        lineTo(w, h)
                        close()
                    },
                    primary.copy(alpha = .17f + i * .22f),
                )
            }
            for (i in 0..2) {
                val x = w * (.72f + i * .108f)
                val y = h * (.77f - .075f * i)
                drawPath(
                    Path().apply {
                        moveTo(x - w * .08f, y)
                        lineTo(x, y - h * (.27f + .08f * i))
                        lineTo(x + w * .08f, y)
                        close()
                    },
                    primary,
                )
            }
        }
        Column(Modifier.padding(start = 16.dp, top = 6.dp).fillMaxWidth(.6f)) {
            Text("Сегодня", style = MaterialTheme.typography.headlineSmall)
            Text(
                date.format(
                    java.time.format.DateTimeFormatter.ofPattern(
                        "EEEE, d MMMM",
                        java.util.Locale.forLanguageTag("ru"),
                    )
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (show)
                Column(Modifier.clickable(onClick = click).padding(vertical = 5.dp)) {
                    Text(
                        "$done из $total выполнено",
                        style = MaterialTheme.typography.labelMedium,
                        color = primary,
                    )
                    LinearProgressIndicator(
                        progress = { done.toFloat() / total.coerceAtLeast(1) },
                        modifier = Modifier.width(146.dp),
                    )
                }
        }
    }
}

@Composable
internal fun TodayRow(
    task: Task,
    info: String,
    late: Boolean,
    done: () -> Unit,
    edit: () -> Unit,
    timer: () -> Unit,
    move: (() -> Unit)? = null,
) {
    val prefs by TaskerApp.graph(LocalContext.current).settings.state.collectAsStateWithLifecycle()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = done) { Icon(AppIcons.TaskOpen, "Выполнить ${task.title}") }
        Column(
            Modifier.weight(1f)
                .combinedClickable(
                    onClick = edit,
                    onLongClick = move,
                    onLongClickLabel = "Перенести",
                )
                .heightIn(min = 48.dp)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(task.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (info.isNotBlank())
                Text(
                    info,
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (late) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
        }
        if (prefs.showTimer)
            TextButton(onClick = timer, contentPadding = PaddingValues(horizontal = 10.dp)) {
                task.plan?.let {
                    Text("${it.minutes} мин", style = MaterialTheme.typography.labelMedium)
                }
                Icon(AppIcons.Play, "Таймер для ${task.title}", Modifier.padding(start = 6.dp))
            }
    }
}

internal fun clock(minutes: Int) =
    "%02d:%02d".format(minutes / 60 % 24, minutes % 60) + if (minutes >= 1440) " +1" else ""

@Composable
internal fun TimeField(title: String, minute: Int, change: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text("$title ${clock(minute)}") }
    if (open)
        TimePickerDialog(minute / 60 % 24, minute % 60, { open = false }) { h, m ->
            change(h * 60 + m)
            open = false
        }
}

@Composable
internal fun SurfaceCard(body: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(6.dp), content = body)
    }
}

@Composable
internal fun LinkEditor(
    goals: List<com.dpsmpx.dptasker.data.GoalEntity>,
    meters: List<com.dpsmpx.dptasker.data.MeterEntity>,
    selected: List<String>,
    metrics: List<String>,
    close: () -> Unit,
    apply: (List<String>, List<String>) -> Unit,
) {
    var mode by rememberSaveable { mutableStateOf(0) }
    var gs by rememberSaveable { mutableStateOf(selected) }
    var ms by rememberSaveable { mutableStateOf(metrics) }
    FormPage("Связи задачи", close, { apply(gs, ms) }) {
        Modes(listOf("Цели", "Показатели"), mode) { mode = it }
        val choices =
            if (mode == 0) goals.map { it.id to it.title } else meters.map { it.id to it.title }
        if (choices.isEmpty()) Text("Создайте запись в разделе «Цели».")
        for ((key, name) in choices) {
            val current = if (mode == 0) gs else ms
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        val next = if (key in current) current - key else current + key
                        if (mode == 0) gs = next else ms = next
                    }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(key in current, null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(name)
                    val hint =
                        if (mode == 0)
                            goals
                                .first { it.id == key }
                                .let { g ->
                                    when {
                                        g.daily -> "На день"
                                        g.target > 0 -> "Счётчик · ${g.progress} из ${g.target}"
                                        else -> "По шагам"
                                    }
                                }
                        else
                            meters
                                .first { it.id == key }
                                .let { "База · ${it.base}    Пороги · ${it.low}% и ${it.high}%" }
                    Text(
                        hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RuleEditor(
    initial: PlanRule?,
    tasks: List<Task>,
    close: () -> Unit,
    save: (PlanRule?) -> Unit,
) {
    var enabled by rememberSaveable { mutableStateOf(initial != null) }
    var source by rememberSaveable { mutableStateOf((initial ?: PlanRule()).encode()) }
    var minutes by rememberSaveable { mutableStateOf((initial?.minutes ?: 30).toString()) }
    var error by rememberSaveable { mutableStateOf("") }
    val rule = PlanRule.decode(source)
    var choose by rememberSaveable { mutableStateOf(false) }
    val mode =
        when {
            rule.fixed != null -> 1
            rule.windows.isNotEmpty() -> 2
            else -> 0
        }
    fun update(r: PlanRule) {
        source = r.encode()
        error = ""
    }
    FormPage(
        "Планирование",
        close,
        {
            val n = minutes.toIntOrNull() ?: 0
            when {
                !enabled -> save(null)
                n !in 1..1440 -> error = "Введите от 1 до 1440 минут"
                rule.windows.any { it.end - it.start < n } ->
                    error = "Каждое окно должно вмещать задачу"
                else -> save(rule.copy(minutes = n))
            }
        },
    ) {
        SwitchRow("Включить в план", enabled) { enabled = it }
        if (enabled) {
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(15, 30, 60).forEach { n ->
                    TextButton(onClick = { minutes = n.toString() }) { Text("$n м") }
                }
                OutlinedTextField(
                    minutes,
                    { minutes = it.filter(Char::isDigit).take(4) },
                    label = { Text("Минут") },
                    singleLine = true,
                )
            }
            Modes(listOf("Гибко", "Точно", "Окна"), mode) {
                update(
                    rule.copy(
                        fixed = if (it == 1) 600 else null,
                        windows = if (it == 2) listOf(Window(480, 600)) else emptyList(),
                    )
                )
            }
            rule.fixed?.let {
                TimeField("Начало", it) { value -> update(rule.copy(fixed = value)) }
            }
            rule.windows.forEachIndexed { index, window ->
                fun replace(a: Int, b: Int) {
                    if (a == b) {
                        error = "Проверьте границы окна"
                        return
                    }
                    val copy = rule.windows.toMutableList()
                    copy[index] = Window(a, if (b < a) b + 1440 else b)
                    update(rule.copy(windows = copy))
                }
                androidx.compose.foundation.layout.FlowRow(
                    verticalArrangement = Arrangement.Center
                ) {
                    TimeField("С", window.start) { replace(it, window.end % 1440) }
                    TimeField("До", window.end) { replace(window.start, it) }
                    IconButton(
                        onClick = {
                            update(
                                rule.copy(
                                    windows = rule.windows.filterIndexed { i, _ -> i != index }
                                )
                            )
                        }
                    ) {
                        Icon(AppIcons.Remove, "Убрать окно")
                    }
                }
            }
            if (mode == 2)
                TextButton(
                    onClick = { update(rule.copy(windows = rule.windows + Window(1080, 1200))) }
                ) {
                    Text("+ Другое окно")
                }
            SwitchRow("Обязательно", rule.required) { update(rule.copy(required = it)) }
            OptionRow(
                "После задачи",
                if (rule.after == null) "Без зависимости"
                else
                    tasks.find { it.id == rule.after }?.let { if (it.done) "${it.title} · выполнено" else it.title }
                        ?: "Задача недоступна. Выберите другую или снимите зависимость.",
            ) {
                choose = true
            }
            ChoiceStepper(
                "Перерыв после",
                listOf(0, 5, 10, 15, 30, 60),
                rule.pause,
                { "$it мин" },
            ) {
                update(rule.copy(pause = it))
            }
            Text(
                "Срок и напоминание сохраняются отдельно.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (choose)
        FormPage("После задачи", { choose = false }) {
            OptionRow("Без зависимости") {
                update(rule.copy(after = null))
                choose = false
            }
            for (t in tasks.filterNot { it.done }) OptionRow(t.title) {
                update(rule.copy(after = t.id))
                choose = false
            }
        }
}
