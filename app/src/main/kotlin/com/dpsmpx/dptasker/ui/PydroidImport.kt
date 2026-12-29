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
    var changes by remember { mutableStateOf<ImportChanges?>(null) }
    var permanent by remember { mutableStateOf(true) }
    var confirmDelete by remember { mutableStateOf(false) }
    var acceptTotals by remember { mutableStateOf(false) }
    var includeAmbiguous by remember { mutableStateOf(false) }
    var withAmbiguous by remember { mutableStateOf<ImportChanges?>(null) }
    val snapshot = remember { java.io.File(context.noBackupFilesDir, "before-pydroid.json") }
    val legacy = remember { java.io.File(context.filesDir, "before-pydroid.json") }
    var hasSnapshot by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (!busy) hasSnapshot = withContext(Dispatchers.IO) {
            if (legacy.isFile && !snapshot.exists()) legacy.renameTo(snapshot)
            snapshot.isFile || legacy.isFile
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Удалить снимок до переноса?") },
        text = { Text("Задачи и сохранённые вручную копии останутся.") },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                busy = true
                scope.launch {
                    try {
                        val removed = withContext(Dispatchers.IO) {
                            listOf(snapshot,legacy).all { !it.exists() || it.delete() }
                        }
                        message = if (removed) "Снимок удалён." else "Не удалось удалить снимок."
                    } finally { busy = false }
                }
            }) { Text("Удалить") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete=false }) { Text("Отмена") } }
    )
    val saveCopy =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument(TaskBackupFormat.MIME)
        ) { uri ->
            if (uri != null)
                persistLater {
                    val result = runCatching {
                        (if (snapshot.isFile) snapshot else legacy).inputStream().use { source ->
                            TaskBackupFormat.copyVerified(
                                source,
                                { requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) },
                                { requireNotNull(context.contentResolver.openInputStream(uri)) },
                            )
                        }
                    }
                    context.mainExecutor.execute {
                        message =
                            if (result.isSuccess) "Копия сохранена." else "Ошибка записи копии."
                    }
                }
        }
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
                                        require(bytes.size() + read <= Pydroid.MAX_BYTES) {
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
                        val (standard, alternate) = withContext(Dispatchers.IO) {
                            val current = repo.exportAll()
                            val normal = transfer.backup.changesSince(current)
                            normal to if (normal.ambiguous.isEmpty()) null else
                                transfer.backup.changesSince(current, includeAmbiguous = true)
                        }
                        changes = standard
                        withAmbiguous = alternate
                        permanent = true
                        acceptTotals = false
                        includeAmbiguous = false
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
    if (!busy && hasSnapshot) {
        Text("Снимок до переноса останется на телефоне до удаления или следующего переноса. При экспорте создаётся читаемый JSON с заметками.", Modifier.padding(horizontal=12.dp), style=MaterialTheme.typography.bodySmall)
        Row {
            TextButton(onClick = { saveCopy.launch("before-pydroid.json") }) {
                Text("Сохранить снимок")
            }
            TextButton(onClick = { confirmDelete = true }) { Text("Удалить снимок") }
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message, Modifier.padding(12.dp))
    preview?.let { t ->
        val delta = (if (includeAmbiguous) withAmbiguous else changes) ?: return@let
        val data = delta.additions
        val existing = t.backup.tasks.count { !it.archived } - data.tasks.count { !it.archived }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Проверка переноса") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Новые задачи · ${data.tasks.count { !it.archived }}\nАрхив · ${data.tasks.count { it.archived }}\nОтметки · ${data.marks.size}\nЦели · ${data.goals.size}\nПоказатели · ${data.meters.size}\nНовые связи · ${delta.links}\nПредупреждения · ${t.warnings.size}"
                    )
                    Text(
                        "Время из файла суммируется за день. Уже перенесённые записи с тем же ID пропускаются. Совпало задач · $existing",
                        Modifier.padding(vertical = 12.dp),
                    )
                    if (delta.ambiguous.isNotEmpty()) {
                        Text("Совпадения или более старые итоги · ${delta.ambiguous.size}")
                        delta.ambiguous.take(10).forEach { Text(it) }
                        SwitchRow("Добавить только недостающие записи в спорных днях",includeAmbiguous) {
                            includeAmbiguous = it
                            acceptTotals = false
                        }
                        if (!includeAmbiguous) Text("Спорные дни будут пропущены.")
                    }
                    if (delta.adjustments.isNotEmpty()) {
                        Text("Меняются суммы за день · ${delta.adjustments.size}")
                        delta.adjustments.take(10).forEach { (old, new) ->
                            Text("${old.day()} · ${old.title} · ${old.seconds ?: 0} → ${new.seconds} с")
                        }
                        SwitchRow("Применить суммы из файла вместо текущих, включая ручные правки",acceptTotals) { acceptTotals=it }
                    }
                    if (delta.empty) Text(if (delta.ambiguous.isEmpty()) "Все записи уже перенесены." else "Нет новых записей для добавления.")
                    else Text("Перед переносом будет сохранён снимок на устройстве. Он заменит предыдущий снимок.")
                    if (data.tasks.any { !it.archived }) {
                        SwitchRow("Новые задачи как постоянные", permanent) { permanent = it }
                        if (!permanent) Text("Будут созданы разовые задачи без срока.")
                    }
                    t.warnings.take(30).forEach {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !delta.empty && (delta.adjustments.isEmpty() || acceptTotals),
                    onClick = {
                        preview = null
                        busy = true
                        scope.launch {
                            try {
                                val result = persist {
                                    val incoming =
                                        if (permanent) t.backup
                                        else
                                            t.backup.copy(
                                                tasks =
                                                    t.backup.tasks.map {
                                                        if (it.archived) it
                                                        else it.copy(permanent = false)
                                                    }
                                            )
                                    val expected = if (permanent) delta else delta.copy(
                                        additions = data.copy(tasks = data.tasks.map {
                                            if (it.archived) it else it.copy(permanent=false)
                                        })
                                    )
                                    repo.importPydroid(incoming, expected)
                                }
                                message =
                                    if (result.empty) "Все записи уже перенесены."
                                    else
                                        result.additions.run {
                                            "Перенос завершён. Задач · ${tasks.size}, отметок · ${marks.size}, целей · ${goals.size}, показателей · ${meters.size}, связей · ${result.links}, исправлено сумм · ${result.adjustments.size}."
                                        }
                            } catch (e: Exception) {
                                message =
                                    "Не удалось перенести данные. ${e.message.orEmpty().take(120)}"
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    Text("Перенести")
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Отмена") } },
        )
    }
}
