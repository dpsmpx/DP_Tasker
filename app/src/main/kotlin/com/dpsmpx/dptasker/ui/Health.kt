package com.dpsmpx.dptasker.ui

import com.dpsmpx.dptasker.platform.TaskReceiver
import androidx.compose.material3.TextButton
import android.widget.Toast
import android.app.PendingIntent
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Что мешает напоминаниям прийти. [problemsOnly] — только то, что точно сломано
 * (для «Сегодня»); в настройках ещё и советы про батарею и автозапуск.
 */
@Composable
fun ReminderHealth(problemsOnly: Boolean) {
    val context = LocalContext.current
    var checked by remember { mutableIntStateOf(0) }
    // Вернулись из системных настроек — проверить заново.
    LifecycleResumeEffect(Unit) {
        checked++
        onPauseOrDispose {}
    }
    val problems = remember(checked) {
        val app = "package:${context.packageName}".toUri()
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        buildList {
            if (!context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                add("Уведомления выключены: напоминания не придут. Нажмите, чтобы включить." to intent)
            }
            if (!context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) {
                add("Нет разрешения на точные будильники: напоминания будут опаздывать." to Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            }
            if (!problemsOnly) {
                if (!context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
                    add("Экономия батареи может задерживать напоминания. Выберите для приложения «Нет ограничений»." to details)
                }
                if (Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")) {
                    add("Xiaomi: включите «Автозапуск», иначе напоминания могут пропадать." to details)
                }
            }
        }
    }
    if (problems.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((text, intent) in problems) {
            Card(
                Modifier.fillMaxWidth().clickable { runCatching { context.startActivity(intent) } },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Настоящий будильник через минуту: видно, доходят ли напоминания до закрытого приложения. */
@Composable
fun TestReminderButton() {
    val context = LocalContext.current
    TextButton(
        onClick = {
            val intent = Intent(context, TaskReceiver::class.java).setAction(TaskReceiver.ACTION_TEST).putExtra(TaskReceiver.EXTRA_ID, "test")
            val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            val alarms = context.getSystemService(AlarmManager::class.java)
            val text = if (alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60_000, pending)
                "Смахните приложение из недавних: уведомление придёт через минуту"
            } else {
                "Сначала разрешите точные будильники"
            }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        },
        modifier = Modifier.padding(horizontal = 4.dp),
    ) { Text("Проверить напоминание") }
}
