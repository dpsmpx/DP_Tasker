package com.dpsmpx.dptasker.platform

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Настройки: оформление, главный экран, календарь. */
data class Prefs(
    val taskCalendar: Long? = null,
    val calendarNotes: Boolean = false,
    val notificationNotes: Boolean = false,
    /** Доска, сложность и срочность — выключены по умолчанию (простота). */
    val dayStart: Int = 360,
    val dayEnd: Int = 1380,
    val dayGap: Int = 0,
    val advanced: Boolean = false,
    /** Час утренней сводки; 0 — выключена. */
    val digestHour: Int = 8,
    val theme: Int = 0,
    val accent: Int = 0,
    val order: List<String> = listOf("TODAY", "TASKS", "GOALS", "STATS"),
    val focusGoal: String = "",
    val focusMeters: List<String> = emptyList(),
    val showHeader: Boolean = true,
    val showTimer: Boolean = true,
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
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(
        Prefs(
            calendarNotes = store.getBoolean("calendarNotes", false),
            notificationNotes = store.getBoolean("notificationNotes", false),
            taskCalendar = if (store.contains("taskCalendar")) store.getLong("taskCalendar", 0L) else null,
            dayStart = store.getInt("dayStart", 360).coerceIn(0, 1439),
            dayEnd = store.getInt("dayEnd", 1380).coerceIn(0, 1439),
            dayGap = store.getInt("dayGap", 0).coerceIn(0, 60),
            advanced = store.getBoolean("advanced", false),
            digestHour = store.getInt("digestHour", 8).takeIf(::validDigestHour) ?: 8,
            theme = store.getInt("theme", 0).coerceIn(0, 2),
            accent = store.getInt("accent", 0).coerceIn(0, 4),
            order = store.getString("order", null)?.split(",")?.takeIf { it.size == Prefs().order.size && it.toSet() == Prefs().order.toSet() } ?: Prefs().order,
            focusGoal = store.getString("focusGoal", "").orEmpty(),
            focusMeters = listOfNotNull(store.getString("meter1", null), store.getString("meter2", null)),
            showHeader = store.getBoolean("showHeader", true),
            showTimer = store.getBoolean("showTimer", true),
            showQuick = store.getBoolean("showQuick", true),
            swipe = store.getBoolean("swipe", true),
            showRoutine = store.getBoolean("showRoutine", true),
            showSoon = store.getBoolean("showSoon", true),
            showGoals = store.getBoolean("showGoals", true),
            showReview = store.getBoolean("showReview", true),
            hidden = store.getString("hidden", null)?.split(",")?.filter { it in Prefs().order && it != "TODAY" }?.toSet().orEmpty(),
            density = store.getInt("density", 1).coerceIn(0, 2),
        ),
    )
    val state: StateFlow<Prefs> = mutable
    val taskCalendar: Long? get() = mutable.value.taskCalendar

    /** Настройки для файла копии; календарь привязан к телефону и не переносится. */
    fun export(): Map<String, String> = mutable.value.run {
        mapOf(
            "dayStart" to "$dayStart",
            "dayEnd" to "$dayEnd",
            "dayGap" to "$dayGap",
            "advanced" to "$advanced",
            "focusGoal" to focusGoal,
            "meter1" to focusMeters.getOrNull(0).orEmpty(),
            "meter2" to focusMeters.getOrNull(1).orEmpty(),
            "showHeader" to "$showHeader",
            "showTimer" to "$showTimer",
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
            dayStart = number("dayStart", p.dayStart).coerceIn(0,1439),
            dayEnd = number("dayEnd", p.dayEnd).coerceIn(0,1439),
            dayGap = number("dayGap", p.dayGap).coerceIn(0,60),
            advanced = flag("advanced", p.advanced),
            focusGoal = saved["focusGoal"] ?: p.focusGoal,
            focusMeters = if ("meter1" in saved) listOfNotNull(saved["meter1"],saved["meter2"]).filter { it.isNotBlank() }.distinct() else p.focusMeters,
            showHeader = flag("showHeader", p.showHeader),
            showTimer = flag("showTimer", p.showTimer),
            showQuick = flag("showQuick", p.showQuick),
            swipe = flag("swipe", p.swipe),
            showRoutine = flag("showRoutine", p.showRoutine),
            showSoon = flag("showSoon", p.showSoon),
            showGoals = flag("showGoals", p.showGoals),
            showReview = flag("showReview", p.showReview),
            theme = number("theme", p.theme).coerceIn(0, 2),
            accent = number("accent", p.accent).coerceIn(0, 4),
            density = number("density", p.density).coerceIn(0, 2),
            digestHour = number("digestHour", p.digestHour).takeIf(::validDigestHour) ?: p.digestHour,
            order = saved["order"]?.split(",")?.takeIf { it.size == p.order.size && it.toSet() == p.order.toSet() } ?: p.order,
            hidden = saved["hidden"]?.split(",")?.filter { it in p.order && it != "TODAY" }?.toSet() ?: p.hidden,
        )
    }

    @Synchronized
    fun update(change: (Prefs) -> Prefs) {
        val new = change(mutable.value)
        mutable.value = new
        val calendar = new.taskCalendar
        val editor = store.edit()
        if (calendar != null) editor.putLong("taskCalendar", calendar) else editor.remove("taskCalendar")
        editor.putBoolean("calendarNotes", new.calendarNotes)
        editor.putBoolean("notificationNotes", new.notificationNotes)
        editor.putString("focusGoal",new.focusGoal)
        editor.putString("meter1",new.focusMeters.getOrNull(0))
        editor.putString("meter2",new.focusMeters.getOrNull(1))
        editor.putInt("dayStart", new.dayStart)
        editor.putInt("dayEnd", new.dayEnd)
        editor.putInt("dayGap", new.dayGap)
        editor.putBoolean("advanced", new.advanced).putInt("theme", new.theme).putInt("digestHour", new.digestHour).putInt("accent", new.accent).putString("order", new.order.joinToString(","))
            .putBoolean("showHeader", new.showHeader).putBoolean("showTimer", new.showTimer).putBoolean("showQuick", new.showQuick).putBoolean("swipe", new.swipe).putBoolean("showRoutine", new.showRoutine).putBoolean("showSoon", new.showSoon).putBoolean("showGoals", new.showGoals).putBoolean("showReview", new.showReview).putString("hidden", new.hidden.joinToString(",")).putInt("density", new.density).apply()
    }
}

internal fun validDigestHour(hour: Int) = hour == 0 || hour in 7..10
