package com.dpsmpx.dptasker

import android.app.Application
import android.content.Context
import com.dpsmpx.dptasker.data.TaskDatabase
import com.dpsmpx.dptasker.data.TaskRepository
import com.dpsmpx.dptasker.platform.Notifier
import com.dpsmpx.dptasker.platform.Scheduler
import com.dpsmpx.dptasker.platform.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class AppGraph(context: Context) {
    val settings = Settings(context)
    val notifier = Notifier(context)
    val repository = TaskRepository(context, TaskDatabase.open(context), Scheduler(context), notifier, settings)
}

class TaskerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        graph(this).notifier.createChannels()
    }

    companion object {
        /** Работа, которая должна закончиться, даже если экран закрыли. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        @Volatile
        private var graph: AppGraph? = null

        fun graph(context: Context): AppGraph =
            graph ?: synchronized(this) { graph ?: AppGraph(context.applicationContext).also { graph = it } }
    }
}

suspend fun <T> persist(block: suspend () -> T): T = TaskerApp.scope.async { block() }.await()

fun persistLater(block: suspend () -> Unit) {
    TaskerApp.scope.launch { block() }
}
