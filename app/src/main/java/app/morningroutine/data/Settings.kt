package app.morningroutine.data

import kotlinx.serialization.Serializable
import java.time.LocalDate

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
    /** Legacy: minutes before leave time when this step started. Only read to migrate old settings. */
    val minutesBefore: Int = 0,
    val enabled: Boolean = true,
    /** Ask "did you do it?" this many minutes after the slice starts; 0 = no check-back. */
    val checkBackAfter: Int = 0,
    /** ISO day numbers (1 = Monday … 7 = Sunday). Empty = every routine day. */
    val weekdays: Set<Int> = emptySet(),
    /** Custom label for the parent (the kid only sees the icon). */
    val label: String = "",
    /** Length of this time slice in minutes. Slices run in list order and end at leave time. */
    val minutes: Int = 0,
    /** Extra spoken reminders spread over the slice, after the announcement at its start. */
    val reminders: Int = 0,
    /** Slice colour as ARGB hex ("FFF5C542"); empty = taken from [SLICE_COLORS] by position. */
    val color: String = "",
    /** Questions asked during this slice, e.g. "Znüni box packed?". */
    val questions: List<Question> = emptyList(),
)

/**
 * A yes/not-yet question asked during a slice. Questions whose [id] has lines in the sentence
 * library ("q_<id>") use the recorded voice; others are read out from [text] by the tablet.
 */
@Serializable
data class Question(
    val id: String,
    val icon: String,
    /** Minutes after the slice starts. */
    val atMinute: Int = 1,
    val text: String = "",
    val enabled: Boolean = true,
    /** Only for questions of the whole routine (not in a slice): asked this many minutes before leaving. */
    val minutesBefore: Int = 0,
    /** Only for questions of the whole routine: ISO days to ask on. Empty = every routine day. */
    val weekdays: Set<Int> = emptySet(),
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
    /** Questions not tied to a slice, each asked at a set time before leaving. */
    val questions: List<Question> = emptyList(),
    /** How reminders spread over a slice: "log" = closer together toward its end, "even". */
    val reminderSpacing: String = "log",
    /**
     * Look of the kid's clock: "slices" = one coloured slice per step; "timer" = one red area from now
     * to leave time, with each step's icon where it has to be finished. Both sit on a real clock face.
     */
    val clockStyle: String = "slices",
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
    Step("dressed", "👕", checkBackAfter = 8, minutes = 10, reminders = 1,
        questions = listOf(Question("underwear", "🩲", atMinute = 3))),
    Step("breakfast", "🥣", minutes = 17, reminders = 2),
    Step("swim", "🏊", checkBackAfter = 3, weekdays = setOf(3), minutes = 4),
    Step("teeth", "🪥", checkBackAfter = 4, minutes = 6, reminders = 1),
    Step("znueni", "🍎", checkBackAfter = 3, minutes = 5,
        questions = listOf(Question("snackbox", "🍱", atMinute = 2))),
    Step("shoes", "👟", checkBackAfter = 3, minutes = 5, reminders = 1,
        questions = listOf(Question("bag", "🎒", atMinute = 2))),
    Step("door", "🚪", minutes = 2),
)

/** Slice colours, light enough for dark icons and different in lightness, not only hue. */
val SLICE_COLORS = listOf(
    "FFB79CF0", "FFF59A4A", "FF6DB3F2", "FF8BD16A", "FF4CC9B0", "FFF2766B", "FFF48FB1", "FFF5C542",
)

/** The wake-up slice (from wake time to the first slice) is always sun yellow. */
const val WAKE_COLOR = 0xFFF5C542

/**
 * Questions with recorded lines in the sentence library. Keep in step with the "q_<id>" keys in
 * assets/voice/lines.json: a question listed here without lines falls back to the tablet voice.
 */
val LIBRARY_QUESTIONS = listOf(
    Question("underwear", "🩲"),
    Question("snackbox", "🍱"),
    Question("bag", "🎒"),
)

/** The slice colour as ARGB, falling back to the palette by position. */
fun Step.colorArgb(position: Int): Long =
    (color.ifBlank { SLICE_COLORS[position.mod(SLICE_COLORS.size)] }).toLongOrNull(16)
        ?: SLICE_COLORS[position.mod(SLICE_COLORS.size)].toLong(16)

/**
 * Settings saved before time slices only have [Step.minutesBefore]. Turn those into slices in
 * the same order, each lasting until the next one started, so the morning runs as before.
 */
fun Settings.migrated(): Settings {
    if (steps.isEmpty() || steps.any { it.minutes > 0 }) return this
    val ordered = steps.sortedByDescending { it.minutesBefore }
    return copy(steps = ordered.mapIndexed { i, st ->
        // An every-day step lasts until the next every-day step, so ordinary days run exactly as
        // before; a weekday extra (swim gear) lasts until whatever came next.
        val rest = ordered.drop(i + 1)
        val next = (if (st.weekdays.isEmpty()) rest.firstOrNull { it.weekdays.isEmpty() } else rest.firstOrNull())?.minutesBefore ?: 0
        st.copy(minutes = (st.minutesBefore - next).coerceAtLeast(1))
    })
}

/** Another [leave] time on [date] only. A day that was turned on once has to stay on. */
fun Settings.leaveOnce(date: LocalDate, leave: Int): Settings {
    val iso = date.toString()
    val on = oneOffs.firstOrNull { it.date == iso && it.kind == "on" }
    val new = on?.copy(leave = leave) ?: OneOff(iso, "leave", wake = week[date.dayOfWeek.value]?.wake, leave = leave)
    return copy(oneOffs = oneOffs.filter { it.date != iso } + new)
}

/** Icons the parent can choose from for a step. */
val STEP_ICONS = listOf(
    "👕", "🥣", "🪥", "🍎", "👟", "🚪", "🏊", "🎒", "🧥", "🧢", "🧤", "🚽", "🧼", "💧", "📚",
    "🎻", "⚽", "🥾", "☔", "🍞", "🥛", "💊", "🛏️", "🧦", "🚲", "🩲", "🍱", "🧸", "🙋",
)

/** Steps that have lines in the bundled sentence library. */
val LIBRARY_STEPS = listOf("dressed", "breakfast", "teeth", "znueni", "shoes", "door", "swim")
