package app.morningroutine.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A step placed on a concrete morning: a time slice from [start] to [end]. */
data class PlannedStep(val step: Step, val start: LocalDateTime, val end: LocalDateTime = start)

/** A question of the whole routine placed on a concrete morning. */
data class PlannedQuestion(val question: Question, val at: LocalDateTime)

data class DayPlan(
    val date: LocalDate,
    val wake: LocalDateTime,
    val leave: LocalDateTime,
    val steps: List<PlannedStep>,
    val questions: List<PlannedQuestion> = emptyList(),
)

enum class OffReason { NONE, WEEKDAY_OFF, SKIPPED, SCHOOL_HOLIDAY, PUBLIC_HOLIDAY }

/** Pure scheduling logic, no Android dependencies, so it can be unit tested. */
object Planner {

    fun offReason(date: LocalDate, s: Settings): OffReason {
        val iso = date.toString()
        val oneOffs = s.oneOffs.filter { it.date == iso }
        if (oneOffs.any { it.kind == "skip" }) return OffReason.SKIPPED
        if (oneOffs.any { it.kind == "on" }) return OffReason.NONE
        val day = s.week[date.dayOfWeek.value] ?: DaySchedule(enabled = false)
        if (!day.enabled) return OffReason.WEEKDAY_OFF
        if (s.publicHolidaysEnabled && publicHolidayName(date) != null) return OffReason.PUBLIC_HOLIDAY
        if (s.holidaysEnabled && schoolHoliday(date, s) != null) return OffReason.SCHOOL_HOLIDAY
        return OffReason.NONE
    }

    fun schoolHoliday(date: LocalDate, s: Settings): DateRange? = s.schoolHolidays.firstOrNull { r ->
        r.enabled && runCatching {
            !date.isBefore(LocalDate.parse(r.from)) && !date.isAfter(LocalDate.parse(r.to))
        }.getOrDefault(false)
    }

    /**
     * The routine for [date], or null on a day off. With [ignoreOff] the plan is built anyway
     * (for previews of holidays and skipped days), unless the weekday itself is switched off.
     */
    fun plan(date: LocalDate, s: Settings, ignoreOff: Boolean = false): DayPlan? {
        val reason = offReason(date, s)
        if (reason != OffReason.NONE && !(ignoreOff && reason != OffReason.WEEKDAY_OFF)) return null
        val iso = date.toString()
        val base = s.week[date.dayOfWeek.value] ?: DaySchedule()
        val on = s.oneOffs.firstOrNull { it.date == iso && it.kind == "on" }
        val leaveOnce = s.oneOffs.firstOrNull { it.date == iso && it.kind == "leave" }
        val wakeMin = on?.wake ?: leaveOnce?.wake ?: base.wake
        val leaveMin = leaveOnce?.leave ?: on?.leave ?: base.leave
        val wake = date.atTime(LocalTime.of(wakeMin / 60, wakeMin % 60))
        var leave = date.atTime(LocalTime.of(leaveMin / 60, leaveMin % 60))
        if (!leave.isAfter(wake)) leave = wake.plusMinutes(30)
        val weekday = date.dayOfWeek.value
        val active = s.steps.filter { it.enabled && (it.weekdays.isEmpty() || weekday in it.weekdays) }
        return DayPlan(date, wake, leave, slices(active, leave, wake), routineQuestions(s.questions, weekday, leave, wake))
    }

    /**
     * Lays the slices out back to back in list order so that the last one ends at [leave].
     * Slices that would start before [notBefore] are cut off there (and may become empty).
     */
    fun slices(steps: List<Step>, leave: LocalDateTime, notBefore: LocalDateTime? = null, scale: Double = 1.0): List<PlannedStep> {
        var t = leave
        val out = ArrayList<PlannedStep>(steps.size)
        for (st in steps.asReversed()) {
            val end = t
            t = t.minusSeconds((st.minutes.coerceAtLeast(1) * 60 * scale).toLong())
            out += PlannedStep(st, t, end)
        }
        out.reverse()
        if (notBefore == null) return out
        return out.map {
            when {
                !it.end.isAfter(notBefore) -> it.copy(start = notBefore, end = notBefore)
                it.start.isBefore(notBefore) -> it.copy(start = notBefore)
                else -> it
            }
        }
    }

    /**
     * Questions of the whole routine for [weekday], each [Question.minutesBefore] before [leave]
     * (times [scale] for the test run), never before [notBefore], in the order they are asked.
     */
    fun routineQuestions(
        questions: List<Question>, weekday: Int, leave: LocalDateTime, notBefore: LocalDateTime? = null, scale: Double = 1.0,
    ): List<PlannedQuestion> = questions
        .filter { it.enabled && (it.weekdays.isEmpty() || weekday in it.weekdays) }
        .map { q ->
            val at = leave.minusSeconds((q.minutesBefore.coerceAtLeast(0) * 60 * scale).toLong())
            PlannedQuestion(q, if (notBefore != null && at.isBefore(notBefore)) notBefore else at)
        }
        .sortedBy { it.at }

    /** [plan] moved in time so that it wakes at [wake] (for the test run). */
    fun shifted(plan: DayPlan, wake: LocalDateTime): DayPlan {
        val by = java.time.Duration.between(plan.wake, wake)
        return plan.copy(
            date = wake.toLocalDate(), wake = wake, leave = plan.leave.plus(by),
            steps = plan.steps.map { it.copy(start = it.start.plus(by), end = it.end.plus(by)) },
            questions = plan.questions.map { it.copy(at = it.at.plus(by)) },
        )
    }

    /**
     * When the extra reminders of a slice of [length] fall, as fractions of it. "log" puts them
     * at 1/2, 3/4, 7/8 … (closer together toward the end), "even" spreads them out evenly.
     */
    fun reminderFractions(count: Int, spacing: String): List<Double> = (1..count.coerceIn(0, 10)).map { k ->
        if (spacing == "even") k.toDouble() / (count + 1) else 1.0 - Math.pow(0.5, k.toDouble())
    }

    /** The next wake time strictly after [now], or null if nothing is scheduled within a year. */
    fun nextWake(now: LocalDateTime, s: Settings): DayPlan? {
        var d = now.toLocalDate()
        repeat(370) {
            val p = plan(d, s)
            if (p != null && p.wake.isAfter(now)) return p
            d = d.plusDays(1)
        }
        return null
    }

    /** A routine that is running right now (between wake and leave + late window), if any. */
    fun current(now: LocalDateTime, s: Settings): DayPlan? {
        val p = plan(now.toLocalDate(), s) ?: return null
        val end = p.leave.plusMinutes(s.lateMaxMinutes.toLong())
        return if (!now.isBefore(p.wake) && now.isBefore(end)) p else null
    }

    /**
     * The settings changed from [old] to [new] at [now], and that moved today's wake time into the
     * past: its alarm is gone and the next one is for another day, so the routine has to start now.
     * Not after leave time: turning a weekday on later that day doesn't ring any more.
     */
    fun wakeMissedByChange(now: LocalDateTime, old: Settings, new: Settings): Boolean {
        val before = plan(now.toLocalDate(), old)
        if (before != null && !before.wake.isAfter(now)) return false // it rang at the old time
        val plan = current(now, new) ?: return false
        return now.isBefore(plan.leave)
    }

    // ---- Public holidays (Kanton Zürich) -------------------------------------------------

    fun publicHolidayName(date: LocalDate): String? {
        val y = date.year
        val easter = easterSunday(y)
        val fixed = mapOf(
            LocalDate.of(y, 1, 1) to "Neujahr",
            LocalDate.of(y, 1, 2) to "Berchtoldstag",
            LocalDate.of(y, 5, 1) to "Tag der Arbeit",
            LocalDate.of(y, 8, 1) to "Bundesfeiertag",
            LocalDate.of(y, 12, 25) to "Weihnachten",
            LocalDate.of(y, 12, 26) to "Stephanstag",
            easter.minusDays(2) to "Karfreitag",
            easter.plusDays(1) to "Ostermontag",
            easter.plusDays(39) to "Auffahrt",
            easter.plusDays(50) to "Pfingstmontag",
        )
        return fixed[date]
    }

    /** Anonymous Gregorian algorithm (Meeus/Jones/Butcher). */
    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    fun isWeekend(d: DayOfWeek) = d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY
}

fun Int.hhmm(): String = "%02d:%02d".format(this / 60, this % 60)

fun parseHhmm(s: String): Int? {
    val m = Regex("""^\s*(\d{1,2})[:.h](\d{2})\s*$""").find(s) ?: return null
    val h = m.groupValues[1].toInt()
    val mi = m.groupValues[2].toInt()
    return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
}
