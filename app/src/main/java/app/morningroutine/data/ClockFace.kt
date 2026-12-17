package app.morningroutine.data

import java.time.LocalDateTime

/** Where a time sits on a 60-minute clock face: 0 = full hour (12 o'clock), 0.5 = half past. */
fun clockPosition(t: LocalDateTime): Float = (t.minute * 60 + t.second + t.nano / 1e9f) / 3600f

/**
 * Where the part of the morning drawn on the clock starts: wake time, or one hour before leaving
 * when the morning is longer, so nothing on the face overlaps.
 */
fun clockWindowStart(plan: DayPlan): LocalDateTime = maxOf(plan.wake, plan.leave.minusHours(1))

/**
 * [from]..[to] cut to the part of the morning drawn on the clock, as clock positions
 * (start, end); end may be past 1 when it runs over the full hour. Null when nothing is left.
 */
fun clockArc(from: LocalDateTime, to: LocalDateTime, plan: DayPlan): Pair<Float, Float>? {
    val a = maxOf(from, clockWindowStart(plan))
    val b = minOf(to, plan.leave)
    if (!b.isAfter(a)) return null
    val start = clockPosition(a)
    return start to start + java.time.Duration.between(a, b).seconds / 3600f
}
