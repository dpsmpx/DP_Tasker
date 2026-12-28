package com.dpsmpx.dptasker.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dpsmpx.dptasker.*
import com.dpsmpx.dptasker.model.*
import java.io.ByteArrayOutputStream
import java.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PydroidImport() {
    val context = LocalContext.current.applicationContext
    val repo = TaskerApp.graph(context).repository
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Transfer?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf(0) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    busy = true
                    message = ""
                    try {
                        val transfer =
                            withContext(Dispatchers.IO) {
                                val bytes = ByteArrayOutputStream()
                                requireNotNull(context.contentResolver.openInputStream(uri)).use {
                                    input ->
                                    val buffer = ByteArray(8192)
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read < 0) break
                                        require(bytes.size() + read <= TaskBackupFormat.MAX_BYTES) {
                                            "Файл больше 4 МБ"
                                        }
                                        bytes.write(buffer, 0, read)
                                    }
                                }
                                Pydroid.read(
                                    bytes
                                        .toByteArray()
                                        .decodeToString(throwOnInvalidSequence = true),
                                    LocalDate.now(),
                                    ZoneId.systemDefault(),
                                )
                            }
                        val known = repo.exportAll().tasks.map { it.id }.toSet()
                        existing = transfer.backup.tasks.count { it.id in known }
                        preview = transfer
                    } catch (e: Exception) {
                        message = "Не удалось прочитать файл. ${e.message.orEmpty().take(100)}"
                    } finally {
                        busy = false
                    }
                }
        }
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
        Text("Перенести tasks.json из Pydroid")
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message, Modifier.padding(12.dp))
    preview?.let { t ->
        val data = t.backup
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Проверка переноса") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Постоянные задачи · ${data.tasks.count { !it.archived }}\nАрхив · ${data.tasks.count { it.archived }}\nОтметки · ${data.marks.size}\nЦели · ${data.goals.size}\nПоказатели · ${data.meters.size}"
                    )
                    Text(
                        "Время из файла суммируется за день. Уже перенесённые записи с тем же ID пропускаются. Совпало задач · $existing",
                        Modifier.padding(vertical = 12.dp),
                    )
                    t.warnings.take(30).forEach {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        preview = null
                        busy = true
                        scope.launch {
                            try {
                                persist { repo.importPydroid(data) }
                                message = "Перенос завершён. Откройте «Задачи» → «Постоянные»."
                            } catch (e: Exception) {
                                message =
                                    "Не удалось перенести данные. ${e.message.orEmpty().take(120)}"
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) {
                    Text("Перенести")
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Отмена") } },
        )
    }
}
