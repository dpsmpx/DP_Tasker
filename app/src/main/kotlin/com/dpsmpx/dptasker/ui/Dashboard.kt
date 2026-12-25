package com.dpsmpx.dptasker.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.R
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Progress
import com.dpsmpx.dptasker.model.QuickAdd
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.persistLater
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import java.util.UUID

@Composable
fun TodayHeader(tasks: List<Task>, progress: Progress) {
    // restored - full file continues in next push if truncated
}

@Composable
fun QuickAddBar(onAdded: () -> Unit = {}, defaultToday: Boolean = true) {
    val graph = TaskerApp.graph(LocalContext.current)
    var text by rememberSaveable { mutableStateOf("") }
    fun add() {
        if (text.isBlank()) return
        val quick = QuickAdd.parse(text, LocalDate.now(), LocalTime.now(), defaultToday = defaultToday)
        text = ""
        val task = Task(
            id = UUID.randomUUID().toString(),
            title = quick.title,
            date = quick.date,
            time = quick.time,
            reminder = if (quick.time != null) 0 else null,
            urgency = if (quick.urgent) TaskLevel.HIGH else TaskLevel.NONE,
        )
        persistLater { graph.repository.saveTask(task) }
        onAdded()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Быстро: позвонить завтра в 18:00") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        trailingIcon = { IconButton(onClick = { add() }) { Icon(AppIcons.Add, contentDescription = "Добавить") } },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
}

@Composable
fun StatsTab(tasks: List<Task>, progress: Progress) {
    // restored stub - need full body from original
}
