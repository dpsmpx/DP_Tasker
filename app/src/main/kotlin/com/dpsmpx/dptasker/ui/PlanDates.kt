package com.dpsmpx.dptasker.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.format.TextStyle
import java.util.Locale

private val ru = Locale.forLanguageTag("ru")
private val shortDay = DateTimeFormatter.ofPattern("d MMM", ru)
private val weekdayYear = DateTimeFormatter.ofPattern("EEE · uuuu", ru)
private val fullDay = DateTimeFormatter.ofPattern("EEEE, d MMMM uuuu", ru)
private val compactDate =
    DateTimeFormatter.ofPattern("ddMMuuuu", ru).withResolverStyle(ResolverStyle.STRICT)
private val firstDay = LocalDate.of(1, 1, 1)
private val lastDay = LocalDate.of(9999, 12, 31)

@Composable
private fun DateArrow(back: Boolean, label: String, enabled: Boolean, change: () -> Unit) {
    IconButton(onClick = change, enabled = enabled) {
        Icon(AppIcons.ExpandRight, label, Modifier.rotate(if (back) 180f else 0f))
    }
}

@Composable
internal fun PlanDateBar(
    date: LocalDate,
    today: LocalDate,
    change: (LocalDate) -> Unit,
    period: () -> Unit,
    add: () -> Unit,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing)
        PlanDatePicker(date, { choosing = false }) {
            choosing = false
            if (it != date) change(it)
        }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val narrow = maxWidth < 192.dp + 145.dp * LocalDensity.current.fontScale
        @Composable
        fun RowScope.DayButtons() {
            DateArrow(true, "Предыдущий день", date > firstDay) { change(date.minusDays(1)) }
            Column(
                Modifier.weight(1f)
                    .clickable(onClickLabel = "Выбрать дату") { choosing = true }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(date.format(shortDay), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (date == today) "Сегодня" else date.format(weekdayYear),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            DateArrow(false, "Следующий день", date < lastDay) { change(date.plusDays(1)) }
        }
        @Composable
        fun Actions() {
            if (narrow) {
                TextButton(onClick = { change(today) }, enabled = date != today) { Text("Сегодня") }
            } else {
                IconButton(onClick = { change(today) }, enabled = date != today) {
                    Icon(AppIcons.Clock, "Перейти к сегодняшнему дню")
                }
            }
            TextButton(onClick = period, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("На период")
            }
            FilledTonalIconButton(onClick = add, enabled = date >= today) {
                Icon(AppIcons.Add, "Добавить задачу на выбранный день")
            }
        }
        if (narrow) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) { DayButtons() }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Actions()
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DayButtons()
                Actions()
            }
        }
    }
}

/** One visible month at a time. No Material date picker epoch limits or precomputed year list. */
@Composable
internal fun PlanMonth(
    month: YearMonth,
    selected: LocalDate,
    today: LocalDate,
    show: (YearMonth) -> Unit,
    choose: (LocalDate) -> Unit,
    enterDate: () -> Unit,
    counts: Map<LocalDate, Int> = emptyMap(),
) {
    val repo = TaskerApp.graph(LocalContext.current).repository
    val first = month.atDay(1)
    val start = first.with(DayOfWeek.MONDAY)
    val weeks = (first.dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7
    val days by
        remember(repo, start, weeks) {
                repo.plannedDays(start, start.plusWeeks(weeks.toLong()).minusDays(1))
            }
            .collectAsStateWithLifecycle(emptySet())
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DateArrow(true, "Предыдущий месяц", first > firstDay) { show(month.minusMonths(1)) }
            val label =
                month.month.getDisplayName(TextStyle.FULL_STANDALONE, ru).replaceFirstChar {
                    it.uppercase()
                }
            Text(
                "$label ${month.year}",
                Modifier.weight(1f)
                    .clickable(onClickLabel = "Ввести дату", onClick = enterDate)
                    .padding(vertical = 10.dp),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
            DateArrow(false, "Следующий месяц", month.atEndOfMonth() < lastDay) {
                show(month.plusMonths(1))
            }
            IconButton(onClick = enterDate) { Icon(AppIcons.Keyboard, "Ввести дату") }
            TextButton(
                onClick = { choose(today) },
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Text("Сегодня")
            }
        }
        Row {
            for (day in DayOfWeek.entries) {
                Text(
                    day.getDisplayName(TextStyle.SHORT, ru),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        for (week in 0 until weeks) {
            Row {
                for (offset in 0 until 7) {
                    val date = start.plusDays(week * 7L + offset)
                    if (date < firstDay || date > lastDay) {
                        Spacer(Modifier.weight(1f))
                        continue
                    }
                    val count = counts[date] ?: 0
                    val planned = date in days
                    val isSelected = date == selected
                    val fill =
                        when (date) {
                            selected -> colors.primaryContainer
                            today -> colors.surfaceVariant
                            else -> Color.Transparent
                        }
                    Column(
                        Modifier.weight(1f)
                            .background(fill, RoundedCornerShape(10.dp))
                            .clickable(role = Role.Button) { choose(date) }
                            .clearAndSetSemantics {
                                this.selected = isSelected
                                contentDescription =
                                    listOfNotNull(
                                            date.format(fullDay),
                                            "Сегодня".takeIf { date == today },
                                            "Есть план".takeIf { planned },
                                            "Задач · $count".takeIf { count > 0 },
                                        )
                                        .joinToString(", ")
                            }
                            .heightIn(min = 44.dp)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            date.dayOfMonth.toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color =
                                when {
                                    date == selected -> colors.onPrimaryContainer
                                    date.month == first.month -> colors.onSurface
                                    else -> colors.outline
                                },
                        )
                        Row(
                            Modifier.height(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (planned)
                                Spacer(
                                    Modifier.size(12.dp, 4.dp)
                                        .background(colors.primary, CircleShape)
                                )
                            repeat(count.coerceAtMost(3)) {
                                Spacer(Modifier.size(4.dp).background(colors.tertiary, CircleShape))
                            }
                        }
                    }
                }
            }
        }
        if (days.isNotEmpty()) {
            Row(
                Modifier.padding(start = 8.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.size(12.dp, 4.dp).background(colors.primary, CircleShape))
                Text(
                    "Сохранённый план",
                    Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun PlanDatePicker(date: LocalDate, dismiss: () -> Unit, choose: (LocalDate) -> Unit) {
    DateDialog(date, false, dismiss, choose)
}

@Composable
internal fun DateDialog(
    date: LocalDate,
    startWithInput: Boolean,
    dismiss: () -> Unit,
    choose: (LocalDate) -> Unit,
) {
    val today = rememberToday()
    var month by
        rememberSaveable(date) { mutableStateOf(YearMonth.from(date.coerceIn(firstDay, lastDay))) }
    var typing by rememberSaveable { mutableStateOf(startWithInput) }
    var text by rememberSaveable { mutableStateOf("") }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth().imePadding(),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                Row(
                    Modifier.padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Выберите дату",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IconButton(onClick = dismiss) { Icon(AppIcons.Close, "Закрыть") }
                }
                if (!typing) {
                    PlanMonth(month, date, today, { month = it }, choose, { typing = true })
                } else {
                    val target =
                        remember(text) {
                            runCatching { LocalDate.parse(text, compactDate) }
                                .getOrNull()
                                ?.takeIf { it.year in 1..9999 }
                        }
                    val focus = remember { FocusRequester() }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { value ->
                            val digits = value.filter { it in '0'..'9' }
                            if (digits.length <= 8) text = digits
                        },
                        modifier =
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .focusRequester(focus),
                        singleLine = true,
                        label = { Text("Дата · ДДММГГГГ") },
                        placeholder = { Text(date.format(compactDate)) },
                        isError = text.length == 8 && target == null,
                        supportingText = {
                            Text(
                                target?.format(fullDay)
                                    ?: if (text.length == 8) "Такой даты нет"
                                    else "День, месяц и четыре цифры года"
                            )
                        },
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = KeyboardActions(onDone = { target?.let(choose) }),
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Row(
                        Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = {
                                if (target != null) month = YearMonth.from(target)
                                typing = false
                            }
                        ) {
                            Text("Календарь")
                        }
                        Button(onClick = { target?.let(choose) }, enabled = target != null) {
                            Text("Выбрать")
                        }
                    }
                }
            }
        }
    }
}
