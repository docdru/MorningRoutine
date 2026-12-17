package app.morningroutine.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** The kid's clock shows real minutes of the hour, like a wall clock. */
class ClockFaceTest {
    @Test fun clockShowsRealMinutes() {
        val d = LocalDate.of(2026, 12, 8)
        val plan = DayPlan(d, LocalDateTime.of(d, java.time.LocalTime.of(7, 0)), LocalDateTime.of(d, java.time.LocalTime.of(7, 55)), emptyList())
        assertEquals(55f / 60f, clockPosition(plan.leave), 1e-4f)
        // Leaving at 7:55: the morning ends at the 55-minute mark, the last 5 minutes stay empty.
        val (s0, e0) = clockArc(plan.wake, plan.leave, plan)!!
        assertEquals(0f, s0, 1e-4f)
        assertEquals(55f / 60f, e0, 1e-4f)
        assertEquals("slices", Settings().clockStyle)
    }

    @Test fun longMorningsShowOnlyTheLastHour() {
        val d = LocalDate.of(2026, 12, 8)
        val plan = DayPlan(d, LocalDateTime.of(d, java.time.LocalTime.of(6, 40)), LocalDateTime.of(d, java.time.LocalTime.of(7, 50)), emptyList())
        assertEquals(LocalDateTime.of(d, java.time.LocalTime.of(6, 50)), clockWindowStart(plan))
        val (s0, e0) = clockArc(plan.wake, plan.leave, plan)!!
        assertEquals(50f / 60f, s0, 1e-4f)
        assertEquals(50f / 60f + 1f, e0, 1e-4f)
        assertEquals(null, clockArc(plan.wake, plan.wake.plusMinutes(5), plan))
    }
}
