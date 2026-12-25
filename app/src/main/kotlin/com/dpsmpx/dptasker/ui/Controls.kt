package com.dpsmpx.dptasker.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.model.ElapsedUnit
import com.dpsmpx.dptasker.model.TaskHistory
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map

/** «Сейчас», обновляемое с периодом [periodMillis], пока экран виден. */
@Composable
fun rememberNowMillis(periodMillis: Long): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, periodMillis) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(periodMillis - now % periodMillis)
            }
        }
    }
    return now
}

/**
 * Дни недели флажками в порядке языка — равной ширины в одну строку: помещаются
 * и в окно, и в строку будильника. TalkBack читает день целиком (D-022, п. 3).
 */
@Composable
fun DayChips(selected: Set<DayOfWeek>, onToggle: (DayOfWeek) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (day in orderedDays(locale)) {
            FilterChip(
                selected = day in selected,
                onClick = { onToggle(day) },
                label = { Text(day.getDisplayName(TextStyle.NARROW_STANDALONE, locale), textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                modifier = Modifier.weight(1f).semantics { contentDescription = day.getDisplayName(TextStyle.FULL_STANDALONE, locale) },
            )
        }
    }
}

/** Число кнопками «−» и «+»; null — кнопка недоступна. */
@Composable
fun Stepper(label: String, value: String, onMinus: (() -> Unit)?, onPlus: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        IconButton(enabled = onMinus != null, onClick = { onMinus?.invoke() }) {
            Icon(AppIcons.Remove, contentDescription = stringResource(R.string.less_of, label))
        }
        Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(min = 64.dp))
        IconButton(enabled = onPlus != null, onClick = { onPlus?.invoke() }) {
            Icon(AppIcons.Add, contentDescription = stringResource(R.string.more_of, label))
        }
    }
}

/** Выбор из [choices] кнопками «−» и «+». */
@Composable
fun <T> ChoiceStepper(label: String, choices: List<T>, value: T, text: (T) -> String, onChange: (T) -> Unit) {
    val index = choices.indexOf(value).coerceAtLeast(0)
    Stepper(
        label,
        text(value),
        onMinus = if (index > 0) ({ onChange(choices[index - 1]) }) else null,
        onPlus = if (index < choices.lastIndex) ({ onChange(choices[index + 1]) }) else null,
    )
}

/** Строка с переключателем — один элемент для TalkBack. */
@Composable
fun SwitchRow(title: String, checked: Boolean, supporting: String? = null, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

/** «1 д 2 ч 30 мин» — длительность предупреждения без предлога (D-025, п. 5). */
fun leadText(context: Context, minutes: Int): String {
    val resources = context.resources
    val days = minutes / (24 * 60)
    val hours = minutes / 60 % 24
    val mins = minutes % 60
    return listOfNotNull(
        days.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.lead_days, it, it) },
        hours.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.lead_hours, it, it) },
        mins.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.lead_minutes, it, it) },
    ).joinToString(" ")
}

/** «2 д 3 ч», «3 мес 5 д», «1 г 2 мес» — сколько прошло (D-033). */
fun elapsedText(context: Context, millis: Long): String {
    val resources = context.resources
    return TaskHistory.elapsed(millis).joinToString(" ") { (unit, n) ->
        when (unit) {
            ElapsedUnit.YEAR -> resources.getQuantityString(R.plurals.elapsed_years, n, n)
            ElapsedUnit.MONTH -> resources.getQuantityString(R.plurals.elapsed_months, n, n)
            ElapsedUnit.DAY -> resources.getQuantityString(R.plurals.lead_days, n, n)
            ElapsedUnit.HOUR -> resources.getQuantityString(R.plurals.lead_hours, n, n)
            ElapsedUnit.MINUTE -> resources.getQuantityString(R.plurals.lead_minutes, n, n)
        }
    }
}

/** Заголовок экрана в верхней панели — для TalkBack заголовок: к нему переходят жестом (D-022, п. 3). */
@Composable
fun TitleText(text: String) {
    Text(text, modifier = Modifier.semantics { heading() })
}

/** Выбор времени: циферблат Material 3 с переключением на ввод цифр (D-010, п. 3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(initialHour: Int, initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int, Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = android.text.format.DateFormat.is24HourFormat(context),
    )
    var typing by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (typing) TimeInput(state) else TimePicker(state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) { Text(stringResource(R.string.done)) }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { typing = !typing }) {
                    Icon(
                        if (typing) AppIcons.Clock else AppIcons.Keyboard,
                        contentDescription = stringResource(if (typing) R.string.input_dial else R.string.input_keyboard),
                    )
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Дни недели в порядке, принятом для языка: с понедельника или с воскресенья. */
fun orderedDays(locale: Locale): List<DayOfWeek> {
    val first = WeekFields.of(locale).firstDayOfWeek
    return (0L until 7L).map { first.plus(it) }
}
