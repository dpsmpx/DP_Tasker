package com.dpsmpx.dptasker.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import com.dpsmpx.dptasker.persist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Leave the draft on screen until the write succeeds. Ignore second taps while pending. */
@Composable
internal fun rememberDraftWriter(): (suspend () -> Unit, () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    if (pending) {
        AlertDialog(onDismissRequest = {}, title = { Text("Сохранение…") }, confirmButton = {})
    }
    failure?.let { message ->
        AlertDialog(
            onDismissRequest = { failure = null },
            title = { Text("Изменения не сохранены") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("Вернуться") } },
        )
    }
    return { write, success ->
        if (!pending) {
            pending = true
            scope.launch {
                try {
                    persist { write() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = if (e is IllegalStateException && e.message.orEmpty().firstOrNull()?.let { it in 'А'..'Я' } == true)
                        e.message else "Проверьте свободное место и повторите попытку."
                    return@launch
                } finally {
                    pending = false
                }
                success()
            }
        }
    }
}

internal const val DELETE_BLOCKED = "Завершите или сбросьте таймер задачи или подзадачи и повторите удаление."
