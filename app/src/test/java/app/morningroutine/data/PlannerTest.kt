package app.morningroutine.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class PlannerTest {
    private val s = Settings()

    @Test fun weekdayPlanUsesLeaveRelativeSteps() {
        val tue = LocalDate.of(2026, 12, 8) // Tuesday
        val p = Planner.plan(tue, s)!!
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 0), p.wake)
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 50), p.leave)
        val teeth = p.steps.first { it.step.id == "teeth" }
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 32), teeth.start)
        // swim gear is a Wednesday extra
        assertNull(p.steps.firstOrNull { it.step.id == "swim" })
    }

    @Test fun wednesdayHasSwimExtraAndEarlierLeave() {
        val wed = LocalDate.of(2026, 12, 9)
        val p = Planner.plan(wed, s)!!
        assertEquals(LocalDateTime.of(2026, 12, 9, 7, 45), p.leave)
        assertNotNull(p.steps.firstOrNull { it.step.id == "swim" })
    }

    @Test fun weekendsOffUnlessTurnedOnOnce() {
        val sat = LocalDate.of(2026, 12, 12)
        assertEquals(OffReason.WEEKDAY_OFF, Planner.offReason(sat, s))
        val on = s.copy(oneOffs = listOf(OneOff(sat.toString(), "on", wake = 8 * 60, leave = 9 * 60)))
        val p = Planner.plan(sat, on)!!
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 0), p.leave)
    }

    @Test fun anotherLeaveTimeKeepsATurnedOnDayOn() {
        val sat = LocalDate.of(2026, 12, 12)
        val on = s.copy(oneOffs = listOf(OneOff(sat.toString(), "on", wake = 8 * 60, leave = 9 * 60)))
        val p = Planner.plan(sat, on.leaveOnce(sat, 9 * 60 + 10))!!
        assertEquals(LocalDateTime.of(2026, 12, 12, 8, 0), p.wake)
        assertEquals(LocalDateTime.of(2026, 12, 12, 9, 10), p.leave)
        // An ordinary day keeps its usual wake time
        val thu = LocalDate.of(2026, 12, 10)
        assertEquals(listOf(OneOff(thu.toString(), "leave", wake = 7 * 60, leave = 460)), s.leaveOnce(thu, 460).oneOffs)
    }

    @Test fun aWakeTimeMovedIntoThePastStartsTheRoutineAtOnce() {
        val tue = LocalDate.of(2026, 12, 8) // wake 7:00, leave 7:50
        fun with(wake: Int, leave: Int = 470, enabled: Boolean = true) = s.copy(week = s.week + (2 to DaySchedule(enabled, wake, leave)))
        fun missed(h: Int, m: Int, old: Settings, new: Settings) = Planner.wakeMissedByChange(tue.atTime(h, m), old, new)
        assertEquals(true, missed(6, 45, s, with(400))) // 6:40, heard of at 6:45
        assertEquals(tue.plusDays(1), Planner.nextWake(tue.atTime(6, 45), with(400))!!.date) // no alarm today otherwise
        assertEquals(false, missed(6, 30, s, with(400))) // still ahead: the alarm rings
        assertEquals(false, missed(7, 10, s, with(400))) // it rang at 7:00
        assertEquals(false, missed(6, 45, s, with(430))) // moved later
        assertEquals(true, missed(7, 10, with(420, enabled = false), s)) // turned on during the morning
        assertEquals(false, missed(7, 55, with(420, enabled = false), s)) // turned on after leave time
    }

    @Test fun skipAndLeaveOnce() {
        val thu = LocalDate.of(2026, 12, 10)
        assertEquals(OffReason.SKIPPED, Planner.offReason(thu, s.copy(oneOffs = listOf(OneOff(thu.toString(), "skip")))))
        val p = Planner.plan(thu, s.copy(oneOffs = listOf(OneOff(thu.toString(), "leave", leave = 8 * 60))))!!
        assertEquals(LocalDateTime.of(2026, 12, 10, 8, 0), p.leave)
        assertEquals(LocalDateTime.of(2026, 12, 10, 7, 0), p.wake)
    }

    @Test fun nextWakeSkipsWeekendAndHolidays() {
        val fri = LocalDateTime.of(2026, 12, 11, 8, 0)
        assertEquals(LocalDateTime.of(2026, 12, 14, 7, 0), Planner.nextWake(fri, s)!!.wake)
        val hol = s.copy(schoolHolidays = listOf(DateRange("2026-12-14", "2026-12-15", "x")))
        assertEquals(LocalDateTime.of(2026, 12, 16, 7, 0), Planner.nextWake(fri, hol)!!.wake)
    }

    @Test fun publicHolidays() {
        assertEquals(LocalDate.of(2027, 3, 28), Planner.easterSunday(2027))
        assertEquals("Karfreitag", Planner.publicHolidayName(LocalDate.of(2027, 3, 26)))
        assertEquals("Auffahrt", Planner.publicHolidayName(LocalDate.of(2027, 5, 6)))
        assertEquals(OffReason.PUBLIC_HOLIDAY, Planner.offReason(LocalDate.of(2027, 1, 1), s))
    }

    @Test fun holidayTextParsing() {
        val r = HolidayImport.fromText("Herbstferien 05.10.2026 - 16.10.2026\nWeihnachten 21.12.–1.1.2027\n2027-02-08 2027-02-19 Sportferien")
        assertEquals(3, r.size)
        assertEquals(DateRange("2026-10-05", "2026-10-16", "Herbstferien"), r[0])
        assertEquals("2026-12-21", r[1].from)
        assertEquals("2027-01-01", r[1].to)
        assertEquals("Sportferien", r[2].name)
    }

    @Test fun holidayGridMatchesMunicipality() {
        val grid = listOf(
            listOf("Gemeinde", "Herbstferien", "Weihnachtsferien"),
            listOf("Meilen", "28.09.2026 - 09.10.2026", "21.12.2026 - 01.01.2027"),
            listOf("Männedorf", "05.10.2026 - 16.10.2026", "21.12.2026 - 01.01.2027"),
        )
        val res = HolidayImport.fromGrid(grid, "Maennedorf")
        assertEquals(1, res.matchedRows)
        assertEquals(listOf("2026-10-05", "2026-12-21"), res.ranges.map { it.from })
        assertEquals("Herbstferien", res.ranges[0].name)
    }

    @Test fun parseTimes() {
        assertEquals(470, parseHhmm("7:50"))
        assertNull(parseHhmm("25:00"))
        assertEquals("07:05", 425.hhmm())
    }

    @Test fun currentRoutineWindow() {
        val tue = LocalDate.of(2026, 12, 8)
        assertNull(Planner.current(tue.atTime(6, 59), s))
        assertNotNull(Planner.current(tue.atTime(7, 0), s))
        assertNotNull(Planner.current(tue.atTime(8, 9), s)) // leave 7:50 + 20 min late window
        assertNull(Planner.current(tue.atTime(8, 10), s))
        assertNull(Planner.current(LocalDate.of(2026, 12, 12).atTime(7, 30), s)) // Saturday
    }

    @Test fun previewIgnoresHolidaysButNotDaysSwitchedOff() {
        val tue = LocalDate.of(2026, 12, 8)
        val skipped = s.copy(oneOffs = listOf(OneOff(tue.toString(), "skip")))
        assertNull(Planner.plan(tue, skipped))
        assertEquals(LocalDateTime.of(2026, 12, 8, 7, 50), Planner.plan(tue, skipped, ignoreOff = true)!!.leave)
        assertNull(Planner.plan(LocalDate.of(2026, 12, 12), s, ignoreOff = true)) // Saturday is switched off
    }
}
