package com.dpsmpx.dptasker

import kotlinx.coroutines.flow.MutableStateFlow
import android.app.Application
import android.content.Context
import com.dpsmpx.dptasker.data.TaskDatabase
import com.dpsmpx.dptasker.data.TaskRepository
import com.dpsmpx.dptasker.platform.AutoBackup
import com.dpsmpx.dptasker.platform.Notifier
import com.dpsmpx.dptasker.platform.ReminderMemory
import com.dpsmpx.dptasker.platform.Scheduler
import com.dpsmpx.dptasker.platform.Settings
import com.dpsmpx.dptasker.platform.TaskWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class AppGraph(context: Context) {
    init {
        check(context.getSystemService(android.os.UserManager::class.java).isUserUnlocked)
        val device = context.createDeviceProtectedStorageContext()
        for (name in listOf("settings", "autobackup")) {
            if (device.getSharedPreferences(name, Context.MODE_PRIVATE).all.isNotEmpty()) {
                check(context.moveSharedPreferencesFrom(device, name))
            }
        }
    }

    val settings = Settings(context)
    val notifier = Notifier(context)
    private val database = TaskDatabase.open(context)
    val goals = database.goals()
    val repository = TaskRepository(context, database, Scheduler(context), notifier, settings, ReminderMemory(context))
    val autoBackup = AutoBackup(context, repository)
}

class TaskerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier(this).createChannels()
        if (getSystemService(android.os.UserManager::class.java).isUserUnlocked) graph(this)
    }

    companion object {
        /** Как вернуть только что удалённую задачу; экран показывает «Отменить». */
        val undoDelete = MutableStateFlow<(suspend () -> Unit)?>(null)

        /** Работа, которая должна закончиться, даже если экран закрыли. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Volatile
        private var graph: AppGraph? = null

        fun graph(context: Context): AppGraph =
            graph ?: synchronized(this) {
                val app = context.applicationContext
                graph ?: AppGraph(app).also { created ->
                    graph = created
                    created.notifier.clearLockedReminder()
                    scope.launch {
                        created.repository.widgetAgenda.collect { TaskWidget.update(app, it) }
                    }
                }
            }
    }
}

suspend fun <T> persist(block: suspend () -> T): T = TaskerApp.scope.async { block() }.await()

fun persistLater(block: suspend () -> Unit) {
    TaskerApp.scope.launch { block() }
}
