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
    val showRoutine: Boolean = true,
    val showSoon: Boolean = true,
    val showGoals: Boolean = true,
    val showReview: Boolean = true,
    val hidden: Set<String> = emptySet(),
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
            showRoutine = store.getBoolean("showRoutine", true),
            showSoon = store.getBoolean("showSoon", true),
            showGoals = store.getBoolean("showGoals", true),
            showReview = store.getBoolean("showReview", true),
            hidden = store.getString("hidden", null)?.split(",")?.filter { it.isNotEmpty() }?.toSet().orEmpty(),
            density = store.getInt("density", 1),
        ),
    )
    val state: StateFlow<Prefs> = mutable
    val taskCalendar: Long? get() = mutable.value.taskCalendar

    /** Настройки для файла копии; календарь привязан к телефону и не переносится. */
    fun export(): Map<String, String> = mutable.value.run {
        mapOf(
            "advanced" to "$advanced",
            "showHeader" to "$showHeader",
            "showQuick" to "$showQuick",
            "swipe" to "$swipe",
            "showRoutine" to "$showRoutine",
            "showSoon" to "$showSoon",
            "showGoals" to "$showGoals",
            "showReview" to "$showReview",
            "theme" to "$theme",
            "accent" to "$accent",
            "density" to "$density",
            "digestHour" to "$digestHour",
            "order" to order.joinToString(","),
            "hidden" to hidden.joinToString(","),
        )
    }

    fun restore(saved: Map<String, String>) = update { p ->
        fun flag(key: String, old: Boolean) = saved[key]?.toBooleanStrictOrNull() ?: old
        fun number(key: String, old: Int) = saved[key]?.toIntOrNull() ?: old
        p.copy(
            advanced = flag("advanced", p.advanced),
            showHeader = flag("showHeader", p.showHeader),
            showQuick = flag("showQuick", p.showQuick),
            swipe = flag("swipe", p.swipe),
            showRoutine = flag("showRoutine", p.showRoutine),
            showSoon = flag("showSoon", p.showSoon),
            showGoals = flag("showGoals", p.showGoals),
            showReview = flag("showReview", p.showReview),
            theme = number("theme", p.theme),
            accent = number("accent", p.accent),
            density = number("density", p.density),
            digestHour = number("digestHour", p.digestHour),
            order = saved["order"]?.split(",")?.takeIf { it.size == p.order.size && it.toSet() == p.order.toSet() } ?: p.order,
            hidden = saved["hidden"]?.split(",")?.filter { it in p.order && it != "TODAY" }?.toSet() ?: p.hidden,
        )
    }

    fun update(change: (Prefs) -> Prefs) {
        val new = change(mutable.value)
        mutable.value = new
        val calendar = new.taskCalendar
        val editor = store.edit()
        if (calendar != null) editor.putLong("taskCalendar", calendar) else editor.remove("taskCalendar")
        editor.putBoolean("advanced", new.advanced).putInt("theme", new.theme).putInt("digestHour", new.digestHour).putInt("accent", new.accent).putString("order", new.order.joinToString(","))
            .putBoolean("showHeader", new.showHeader).putBoolean("showQuick", new.showQuick).putBoolean("swipe", new.swipe).putBoolean("showRoutine", new.showRoutine).putBoolean("showSoon", new.showSoon).putBoolean("showGoals", new.showGoals).putBoolean("showReview", new.showReview).putString("hidden", new.hidden.joinToString(",")).putInt("density", new.density).apply()
    }
}
