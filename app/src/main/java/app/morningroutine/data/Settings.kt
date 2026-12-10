package app.morningroutine.data

import kotlinx.serialization.Serializable

/** Times are stored as minutes after midnight, dates as ISO strings (yyyy-MM-dd). */
@Serializable
data class DaySchedule(
    val enabled: Boolean = true,
    val wake: Int = 7 * 60,
    val leave: Int = 7 * 60 + 50,
)

@Serializable
data class Step(
    val id: String,
    val icon: String,
    /** Minutes before leave time when this step starts. */
    val minutesBefore: Int,
    val enabled: Boolean = true,
    /** Ask "did you do it?" this many minutes after the reminder; 0 = no check-back. */
    val checkBackAfter: Int = 0,
    /** ISO day numbers (1 = Monday … 7 = Sunday). Empty = every routine day. */
    val weekdays: Set<Int> = emptySet(),
    /** Custom label for the parent (the kid only sees the icon). */
    val label: String = "",
)

@Serializable
data class DateRange(val from: String, val to: String, val name: String = "", val enabled: Boolean = true)

@Serializable
data class OneOff(
    /** yyyy-MM-dd */
    val date: String,
    /** "skip" = no routine, "on" = routine on a normally-off day, "leave" = different leave time. */
    val kind: String,
    val wake: Int? = null,
    val leave: Int? = null,
)

@Serializable
data class Settings(
    val setupDone: Boolean = false,
    /** Empty until the parent chooses one in the first-run setup. */
    val pin: String = "",
    /** Key = ISO day number 1..7 */
    val week: Map<Int, DaySchedule> = defaultWeek(),
    val steps: List<Step> = defaultSteps(),
    val oneOffs: List<OneOff> = emptyList(),
    val municipality: String = "Männedorf",
    val holidaysEnabled: Boolean = true,
    val publicHolidaysEnabled: Boolean = true,
    val schoolHolidays: List<DateRange> = emptyList(),
    /** Minutes of sunrise scene with gentle sound after wake time. */
    val wakeSceneMinutes: Int = 10,
    /** Routine volume in percent of the alarm stream max. */
    val volumePercent: Int = 70,
    /** Voice language codes: en, de, gsw (Züritüütsch), el */
    val voiceLanguages: Set<String> = setOf("de"),
    val mixLanguages: Boolean = true,
    /** UI language: "" = system, en, de, el */
    val uiLanguage: String = "",
    val checkBackRepeatMinutes: Int = 2,
    val checkBackMaxRepeats: Int = 3,
    val starGoal: Int = 5,
    val treatIcon: String = "🎁",
    val webServerEnabled: Boolean = false,
    val webServerPort: Int = 8080,
    /** How long after leave time the running-late screen stays before the routine ends. */
    val lateMaxMinutes: Int = 20,
)

@Serializable
data class RewardState(
    val stars: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val lastStarDate: String = "",
    val lastRoutineDate: String = "",
    /** Dates (yyyy-MM-dd) with a star, the newest last; capped. */
    val history: List<String> = emptyList(),
)

fun defaultWeek(): Map<Int, DaySchedule> = (1..7).associateWith { d ->
    DaySchedule(enabled = d <= 5, wake = 7 * 60, leave = if (d == 3) 7 * 60 + 45 else 7 * 60 + 50)
}

fun defaultSteps(): List<Step> = listOf(
    Step("dressed", "👕", 45, checkBackAfter = 8),
    Step("breakfast", "🥣", 35, checkBackAfter = 0),
    Step("swim", "🏊", 22, checkBackAfter = 4, weekdays = setOf(3)),
    Step("teeth", "🪥", 18, checkBackAfter = 4),
    Step("znueni", "🍎", 12, checkBackAfter = 3),
    Step("shoes", "👟", 7, checkBackAfter = 3),
    Step("door", "🚪", 2, checkBackAfter = 0),
)

/** Icons the parent can choose from for a step. */
val STEP_ICONS = listOf(
    "👕", "🥣", "🪥", "🍎", "👟", "🚪", "🏊", "🎒", "🧥", "🧢", "🧤", "🚽", "🧼", "💧", "📚",
    "🎻", "⚽", "🥾", "☔", "🍞", "🥛", "💊", "🛏️", "🧦", "🚲",
)

/** Steps that have lines in the bundled sentence library. */
val LIBRARY_STEPS = listOf("dressed", "breakfast", "teeth", "znueni", "shoes", "door", "swim")
