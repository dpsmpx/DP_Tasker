package com.dpsmpx.dptasker.platform

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Настройки: оформление, главный экран, календарь. */
data class Prefs(
    val taskCalendar: Long? = null,
    /** Доска, сложность и срочность — выключены по умолчанию (простота). */
    val advanced: Boolean = false,
    /** Час утренней сводки; 0 — выключена. */
    val digestHour: Int = 8,
    val theme: Int = 0,
    val accent: Int = 0,
    val order: List<String> = listOf("TODAY", "TASKS", "GOALS", "STATS"),
    val showHeader: Boolean = true,
    val showQuick: Boolean = true,
    val swipe: Boolean = true,
    val density: Int = 1,
)

class Settings(context: Context) {
    private val store = context.createDeviceProtectedStorageContext().getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(
        Prefs(
            taskCalendar = if (store.contains("taskCalendar")) store.getLong("taskCalendar", 0L) else null,
            advanced = store.getBoolean("advanced", false),
            digestHour = store.getInt("digestHour", 8),
            theme = store.getInt("theme", 0),
            accent = store.getInt("accent", 0),
            order = store.getString("order", null)?.split(",") ?: Prefs().order,
            showHeader = store.getBoolean("showHeader", true),
            showQuick = store.getBoolean("showQuick", true),
            swipe = store.getBoolean("swipe", true),
            density = store.getInt("density", 1),
        ),
    )
    val state: StateFlow<Prefs> = mutable
    val taskCalendar: Long? get() = mutable.value.taskCalendar

    fun update(change: (Prefs) -> Prefs) {
        val new = change(mutable.value)
        mutable.value = new
        val calendar = new.taskCalendar
        val editor = store.edit()
        if (calendar != null) editor.putLong("taskCalendar", calendar) else editor.remove("taskCalendar")
        editor.putBoolean("advanced", new.advanced).putInt("theme", new.theme).putInt("digestHour", new.digestHour).putInt("accent", new.accent).putString("order", new.order.joinToString(","))
            .putBoolean("showHeader", new.showHeader).putBoolean("showQuick", new.showQuick).putBoolean("swipe", new.swipe).putInt("density", new.density).apply()
    }
}
