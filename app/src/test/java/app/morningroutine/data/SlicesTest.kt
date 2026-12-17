package app.morningroutine.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SlicesTest {
    private val s = Settings()

    @Test fun slicesRunBackToBackInListOrderAndEndAtLeave() {
        val tue = LocalDate.of(2026, 12, 8)
        val p = Planner.plan(tue, s)!!
        assertEquals(listOf("dressed", "breakfast", "teeth", "znueni", "shoes", "door"), p.steps.map { it.step.id })
        p.steps.zipWithNext { a, b -> assertEquals(a.end, b.start) }
        assertEquals(p.leave, p.steps.last().end)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 5), p.steps.first().start)
    }

    @Test fun reorderingMovesTheSlice() {
        val swapped = s.copy(steps = s.steps.toMutableList().also { java.util.Collections.swap(it, 0, 1) })
        val p = Planner.plan(LocalDate.of(2026, 12, 8), swapped)!!
        assertEquals("breakfast", p.steps.first().step.id)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 5), p.steps.first().start)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 22), p.steps[1].start)
    }

    @Test fun slicesBeforeWakeAreCutAtWake() {
        val wed = LocalDate.of(2026, 12, 9) // leave 7:45, 49 min of slices, wake 7:00
        val p = Planner.plan(wed, s)!!
        assertEquals(p.wake, p.steps.first().start)
        assertEquals(LocalDateTime.of(2026, 12, 9, 7, 6), p.steps.first().end)
        val long = s.copy(steps = listOf(Step("a", "x", minutes = 90), Step("b", "y", minutes = 10)))
        val q = Planner.plan(LocalDate.of(2026, 12, 8), long)!!
        assertEquals(q.wake, q.steps[0].start)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 40), q.steps[1].start)
    }

    @Test fun reminderSpacing() {
        assertEquals(listOf(0.5, 0.75, 0.875), Planner.reminderFractions(3, "log"))
        assertEquals(listOf(0.25, 0.5, 0.75), Planner.reminderFractions(3, "even"))
        assertTrue(Planner.reminderFractions(0, "log").isEmpty())
    }

    @Test fun oldSettingsMigrateToTheSameTimes() {
        val old = s.copy(steps = listOf(
            Step("dressed", "👕", minutesBefore = 45),
            Step("breakfast", "🥣", minutesBefore = 35),
            Step("swim", "🏊", minutesBefore = 22, weekdays = setOf(3)),
            Step("teeth", "🪥", minutesBefore = 18),
            Step("door", "🚪", minutesBefore = 2),
        ))
        val m = old.migrated()
        assertEquals(listOf(10, 17, 4, 16, 2), m.steps.map { it.minutes })
        val p = Planner.plan(LocalDate.of(2026, 12, 8), m)!!
        // A Tuesday (no swim) starts every step exactly when it used to.
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 5), p.steps[0].start)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 15), p.steps[1].start)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 32), p.steps[2].start)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 48), p.steps[3].start)
        // Already migrated settings stay as they are.
        assertSame(m, m.migrated())
    }

    @Test fun sliceColoursFallBackToThePalette() {
        assertEquals(0xFFB79CF0, Step("a", "x").colorArgb(0))
        assertEquals(0xFF123456, Step("a", "x", color = "FF123456").colorArgb(3))
        assertEquals(0xFFF59A4A, Step("a", "x", color = "nonsense").colorArgb(1))
    }

    @Test fun routineQuestionsAreAskedBeforeLeaveOnTheirDays() {
        val qs = s.copy(questions = listOf(
            Question("underwear", "🩲", minutesBefore = 30),
            Question("bag", "🎒", minutesBefore = 5, weekdays = setOf(3)),
            Question("early", "🙋", minutesBefore = 120),
            Question("off", "🙋", minutesBefore = 10, enabled = false),
        ))
        val tue = Planner.plan(LocalDate.of(2026, 12, 8), qs)!!
        assertEquals(listOf("early", "underwear"), tue.questions.map { it.question.id })
        assertEquals(tue.wake, tue.questions[0].at) // never before wake
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 20), tue.questions[1].at)
        val wed = Planner.plan(LocalDate.of(2026, 12, 9), qs)!!
        assertEquals(LocalDateTime.of(2026, 12, 9, 7, 40), wed.questions.last().at)
        assertEquals("bag", wed.questions.last().question.id)
    }

    @Test fun testRunIsTheRealRoutineMovedToNow() {
        val p = Planner.plan(LocalDate.of(2026, 12, 8), s)!!
        val now = LocalDateTime.of(2026, 12, 16, 23, 45)
        val t = Planner.shifted(p, now)
        assertEquals(now, t.wake)
        assertEquals(now.plusMinutes(50), t.leave)
        assertEquals(now.plusMinutes(5), t.steps.first().start)
        assertEquals(t.leave, t.steps.last().end)
    }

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
