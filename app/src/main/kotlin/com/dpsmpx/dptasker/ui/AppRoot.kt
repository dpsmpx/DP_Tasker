package com.dpsmpx.dptasker.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val snackbar = remember { SnackbarHostState() }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { IconButton(onClick = { settingsOpen = true }) { Icon(AppIcons.Settings, contentDescription = stringResource(R.string.settings)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) { TasksScreen(snackbar) }
    }
    if (settingsOpen) SettingsDialog { settingsOpen = false }
}

@Composable
private fun SettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val graph = TaskerApp.graph(context)
    val advanced = rememberTasksAdvanced()
    val calendarSetup = rememberTaskCalendarSetup()

    fun report(ok: Boolean) {
        val text = if (ok) R.string.done else R.string.file_failed
        context.mainExecutor.execute { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(TaskBackupFormat.MIME)) { uri ->
        if (uri != null) persistLater {
            report(
                runCatching {
                    val text = TaskBackupFormat.encode(graph.repository.exportAll(), Instant.now())
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                }.isSuccess,
            )
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) persistLater {
            report(
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readNBytes(TaskBackupFormat.MAX_BYTES + 1) }
                    require(bytes.size <= TaskBackupFormat.MAX_BYTES)
                    graph.repository.importAll(TaskBackupFormat.decode(bytes.decodeToString()))
                }.isSuccess,
            )
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SwitchRow(stringResource(R.string.tasks_advanced), advanced, stringResource(R.string.tasks_advanced_text)) { on ->
                    graph.settings.update { it.copy(advanced = on) }
                }
                Item(R.string.tasks_calendar) {
                    // Сброс выбора и новый выбор: диалог покажет календари заново.
                    graph.settings.update { it.copy(taskCalendar = null) }
                    calendarSetup {}
                }
                Item(R.string.export_tasks) { export.launch(TaskBackupFormat.fileName(LocalDate.now())) }
                Item(R.string.import_tasks) { import.launch(arrayOf("*/*")) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun Item(title: Int, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 2.dp),
    )
}
