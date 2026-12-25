package com.dpsmpx.dptasker.platform

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Настройки телефона: календарь для задач; доска, сложность, срочность и подзадачи. */
data class Prefs(val taskCalendar: Long? = null, val advanced: Boolean = true)

class Settings(context: Context) {
    private val store = context.createDeviceProtectedStorageContext().getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(
        Prefs(
            taskCalendar = if (store.contains("taskCalendar")) store.getLong("taskCalendar", 0L) else null,
            advanced = store.getBoolean("advanced", true),
        ),
    )
    val state: StateFlow<Prefs> = mutable
    val taskCalendar: Long? get() = mutable.value.taskCalendar

    fun update(change: (Prefs) -> Prefs) {
        val new = change(mutable.value)
        mutable.value = new
        store.edit().apply {
            val calendar = new.taskCalendar
            if (calendar != null) putLong("taskCalendar", calendar) else remove("taskCalendar")
            putBoolean("advanced", new.advanced)
        }.apply()
    }
}
