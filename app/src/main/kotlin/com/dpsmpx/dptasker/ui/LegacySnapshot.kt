package com.dpsmpx.dptasker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.dpsmpx.dptasker.model.TaskBackupFormat
import com.dpsmpx.dptasker.persistLater
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Older versions saved a native backup before a transfer. Keep existing copies accessible. */
@Composable
internal fun LegacySnapshot() {
    val context = LocalContext.current.applicationContext
    val paths = remember {
        val name = "before-pydroid.json"
        listOf(File(context.noBackupFilesDir, name), File(context.filesDir, name))
    }
    var snapshot by remember { mutableStateOf<File?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(busy) {
        if (!busy) snapshot = withContext(Dispatchers.IO) { paths.firstOrNull { it.isFile } }
    }
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(TaskBackupFormat.MIME)
    ) { uri ->
        if (uri != null) {
            busy = true
            persistLater {
                val result = runCatching {
                    paths.first { it.isFile }.inputStream().use { source ->
                        TaskBackupFormat.copyVerified(
                            source,
                            { checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) },
                            { checkNotNull(context.contentResolver.openInputStream(uri)) },
                        )
                    }
                }
                context.mainExecutor.execute {
                    message = if (result.isSuccess) "Копия сохранена." else "Ошибка записи копии."
                    busy = false
                }
            }
        }
    }

    val file = snapshot ?: return
    Text("Снимок данных из прежней версии DP Tasker")
    TextButton(onClick = { export.launch("dp-tasker-snapshot.json") }, enabled = !busy) {
        Text("Сохранить снимок в файл")
    }
    TextButton(onClick = { confirmDelete = true }, enabled = !busy) {
        Text("Удалить снимок")
    }
    if (message.isNotBlank()) Text(message)
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить снимок?") },
            text = { Text("Задачи и сохранённые вручную копии останутся.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    busy = true
                    persistLater {
                        val removed = runCatching { !file.exists() || file.delete() }.getOrDefault(false)
                        context.mainExecutor.execute {
                            message = if (removed) "" else "Не удалось удалить снимок."
                            busy = false
                        }
                    }
                }) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Отмена") }
            },
        )
    }
}
