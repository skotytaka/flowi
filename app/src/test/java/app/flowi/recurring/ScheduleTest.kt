package app.flowi.recurring

import app.flowi.domain.recurring.CatchUp
import app.flowi.domain.recurring.Frequency
import app.flowi.domain.recurring.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ScheduleTest {

    private fun d(s: String) = LocalDate.parse(s)
    private fun Schedule.first(n: Int) = dates().take(n).map { it.toString() }.toList()

    @Test fun `daily and every N days`() {
        assertEquals(listOf("2026-12-30", "2026-12-31", "2027-01-01"), Schedule(Frequency.DAILY, d("2026-12-30")).first(3))
        assertEquals(listOf("2026-02-27", "2026-03-02", "2026-03-05"), Schedule(Frequency.DAILY, d("2026-02-27"), interval = 3).first(3))
    }

    @Test fun `weekly starts on the first matching weekday`() {
        // 2026-12-20 is a Sunday; Monday = 1
        assertEquals(listOf("2026-12-21", "2026-12-28", "2027-01-04"), Schedule(Frequency.WEEKLY, d("2026-12-20"), weekday = 1).first(3))
        assertEquals(listOf("2026-12-20", "2027-01-03"), Schedule(Frequency.WEEKLY, d("2026-12-20"), interval = 2, weekday = 7).first(2))
    }

    @Test fun `monthly on day 31 clamps to short months and comes back`() {
        assertEquals(
            listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30", "2026-05-31"),
            Schedule(Frequency.MONTHLY, d("2026-01-31"), monthDay = 31).first(5),
        )
        // leap year
        assertEquals(listOf("2028-01-30", "2028-02-29", "2028-03-30"), Schedule(Frequency.MONTHLY, d("2028-01-15"), monthDay = 30).first(3))
    }

    @Test fun `monthly day before the start day begins next month, and every N months`() {
        assertEquals(listOf("2027-01-05", "2027-02-05"), Schedule(Frequency.MONTHLY, d("2026-12-20"), monthDay = 5).first(2))
        assertEquals(listOf("2026-11-30", "2027-02-28", "2027-05-30"), Schedule(Frequency.MONTHLY, d("2026-11-01"), interval = 3, monthDay = 30).first(3))
    }

    @Test fun `yearly on 29 February falls on the 28th in other years`() {
        assertEquals(listOf("2028-02-29", "2029-02-28", "2030-02-28", "2031-02-28", "2032-02-29"), Schedule(Frequency.YEARLY, d("2028-02-29")).first(5))
        assertEquals(listOf("2026-06-15", "2028-06-15"), Schedule(Frequency.YEARLY, d("2026-06-15"), interval = 2).first(2))
    }

    @Test fun `end date and count stop the schedule`() {
        assertEquals(listOf("2026-12-01", "2026-12-08"), Schedule(Frequency.WEEKLY, d("2026-12-01"), weekday = 2, end = d("2026-12-14")).dates().map { it.toString() }.toList())
        assertEquals(3, Schedule(Frequency.DAILY, d("2026-12-01"), maxCount = 3).dates().count())
        assertNull(Schedule(Frequency.DAILY, d("2026-12-01"), maxCount = 2).nextAfter(d("2026-12-02")))
        assertEquals(d("2027-01-31"), Schedule(Frequency.MONTHLY, d("2026-12-31"), monthDay = 31).nextAfter(d("2026-12-31")))
    }

    @Test fun `catch-up returns the missed dates once, and respects the count`() {
        val s = Schedule(Frequency.MONTHLY, d("2026-09-30"), monthDay = 30, maxCount = 4)
        // phone off since October
        assertEquals(listOf(d("2026-10-30"), d("2026-11-30")), CatchUp.due(s, d("2026-09-30"), d("2026-12-20"), alreadyHandled = 1))
        // nothing twice
        assertTrue(CatchUp.due(s, d("2026-12-20"), d("2026-12-20"), alreadyHandled = 3).isEmpty())
        // the count is reached
        assertEquals(listOf(d("2026-12-30")), CatchUp.due(s, d("2026-12-20"), d("2027-03-01"), alreadyHandled = 3))
        // never run: from the start date
        assertEquals(listOf(d("2026-09-30"), d("2026-10-30")), CatchUp.due(s, null, d("2026-11-29"), alreadyHandled = 0))
        // a start date in the future: nothing yet
        assertTrue(CatchUp.due(Schedule(Frequency.DAILY, d("2027-01-01")), null, d("2026-12-20"), 0).isEmpty())
    }

    @Test fun `a long gap is not a problem and no date is invented after 9999`() {
        val s = Schedule(Frequency.DAILY, d("2024-01-01"))
        assertEquals(366 + 365 + 354, CatchUp.due(s, null, d("2026-12-20"), 0).size)
        assertEquals(d("9999-01-01"), Schedule(Frequency.YEARLY, d("9998-01-01")).dates().last())
    }
}
