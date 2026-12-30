package app.morningroutine.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The fields of [Settings] that the server has, under the same names (class Routine in
 * server/src/morningserver/routine.py). The others belong to this tablet: PIN, volume, menu
 * language, the settings page on the home Wi-Fi.
 */
val SERVER_FIELDS = setOf(
    "week", "steps", "oneOffs", "municipality", "holidaysEnabled", "publicHolidaysEnabled", "schoolHolidays",
    "wakeSceneMinutes", "voiceLanguages", "mixLanguages", "checkBackRepeatMinutes", "questions", "reminderSpacing",
    "clockStyle", "checkBackMaxRepeats", "starGoal", "treatIcon", "lateMaxMinutes",
)

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

private fun Settings.toJson(): JsonObject = json.encodeToJsonElement(Settings.serializer(), this).jsonObject

/** What the server takes over from this tablet. */
fun Settings.routineJson(): JsonObject = JsonObject(toJson().filterKeys { it in SERVER_FIELDS })

/**
 * These settings with the server's routine.
 * @throws IllegalArgumentException if this app version can't use the routine; the old one stays then,
 * because an alarm with yesterday's times is better than none
 */
fun Settings.withRoutine(routine: JsonObject): Settings {
    val merged = JsonObject(toJson() + routine.filterKeys { it in SERVER_FIELDS })
    val next = json.decodeFromJsonElement(Settings.serializer(), merged)
    require(next.week.keys.containsAll((1..7).toSet())) { "The week is not complete" }
    val times = next.week.values.flatMap { listOf(it.wake, it.leave) } + next.oneOffs.flatMap { listOfNotNull(it.wake, it.leave) }
    require(times.all { it in 0 until 24 * 60 }) { "Not a time of day" }
    return next
}

/** The server's count, which includes the watch. */
fun RewardState.withStars(s: ServerStars): RewardState = copy(stars = s.stars, streak = s.streak, bestStreak = s.best)
