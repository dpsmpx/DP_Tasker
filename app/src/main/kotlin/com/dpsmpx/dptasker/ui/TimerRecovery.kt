package com.dpsmpx.dptasker.ui

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.persist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Dissolve only an orphaned timer. A normal active timer stays in the regular controls. */
@Composable
internal fun TimerRecovery() {
    val context = LocalContext.current.applicationContext
    val repo = TaskerApp.graph(context).repository
    val timer by repo.timer.collectAsStateWithLifecycle(null)
    val session = timer ?: return
    val all by repo.allTasks.collectAsStateWithLifecycle(null)
    val tasks = all ?: return
    val task = tasks.firstOrNull { it.id == session.taskId }
    if (task != null && !task.done && !task.archived) return

    val boot = repo.bootCount()
    val tick = rememberNowMillis(1_000L)
    val seconds = remember(session, boot, tick) { session.millis(SystemClock.elapsedRealtime(), boot) / 1000 }
    val duration = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    var confirm by remember(session) { mutableStateOf<Boolean?>(null) }
    var busy by remember(session) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SurfaceCard {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Незакрытый замер · $duration", style = MaterialTheme.typography.titleMedium)
            if (task == null) Text("Задача отсутствует. Чтобы запустить новый таймер, сбросьте этот замер.")
            else Text("«${task.title}» уже завершена или в архиве. Замер можно записать в журнал с текущей датой без изменения задачи.")
            if (session.start != null && session.boot != boot) {
                Text("После перезагрузки учтены только сохранённые отрезки.")
            }
            if (task != null) TextButton(onClick = { confirm = true }, enabled = !busy) {
                Text("Записать в журнал")
            }
            TextButton(onClick = { confirm = false }, enabled = !busy) { Text("Сбросить замер") }
        }
    }
    confirm?.let { save ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (save) "Добавить отметку?" else "Сбросить замер?") },
            text = {
                Text(if (save) "В журнале появится ещё одна отметка за сегодня. Таймер остановится."
                     else "Время этого замера будет потеряно. Старые отметки сохранятся.")
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Отмена") } },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    busy = true
                    scope.launch {
                        try {
                            persist {
                                val ok = repo.resolveHiddenTimer(session,save)
                                val message = when {
                                    !ok -> "Таймер уже изменился."
                                    save -> "Отметка добавлена."
                                    else -> "Замер сброшен."
                                }
                                context.mainExecutor.execute { Toast.makeText(context,message,Toast.LENGTH_SHORT).show() }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            Toast.makeText(context,"Не удалось завершить операцию. Повторите попытку.",Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(if (save) "Записать" else "Сбросить") }
            },
        )
    }
}
