package com.dpsmpx.dptasker.ui

// TEMPORARY: please restore from commit a9006b9c0e7aa9c2a278b37d1f96235ea1f321dd
// Full file was truncated during push. Run:
// git checkout a9006b9c0e7aa9c2a278b37d1f96235ea1f321dd -- app/src/main/kotlin/com/dpsmpx/dptasker/ui/Dashboard.kt
// Then apply defaultToday parameter to QuickAddBar.

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.dpsmpx.dptasker.TaskerApp
import com.dpsmpx.dptasker.model.Progress
import com.dpsmpx.dptasker.model.QuickAdd
import com.dpsmpx.dptasker.model.Task
import com.dpsmpx.dptasker.model.TaskLevel
import com.dpsmpx.dptasker.persistLater
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

@Composable
fun TodayHeader(tasks: List<Task>, progress: Progress) {
}

@Composable  
fun QuickAddBar(onAdded: () -> Unit = {}, defaultToday: Boolean = true) {
    val graph = TaskerApp.graph(LocalContext.current)
    val text = ""
    // See full implementation in artifacts or commit a9006b9
}

@Composable
fun StatsTab(tasks: List<Task>, progress: Progress) {
}
