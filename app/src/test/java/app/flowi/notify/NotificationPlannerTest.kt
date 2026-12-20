package app.flowi.notify

import app.flowi.domain.model.Money
import app.flowi.domain.model.RecurringRule
import app.flowi.domain.model.TxnType
import app.flowi.domain.notify.NotificationPlanner
import app.flowi.domain.notify.NotificationState
import app.flowi.domain.recurring.Frequency
import app.flowi.domain.recurring.RuleMode
import app.flowi.domain.recurring.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotificationPlannerTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun rule(id: Long, type: TxnType = TxnType.EXPENSE, paused: Boolean = false) = RecurringRule(
        id, type, Money(800_00), 1, if (type == TxnType.EXPENSE) 2 else null, "", "Rent", "",
        Schedule(Frequency.MONTHLY, d("2026-01-31"), monthDay = 31), RuleMode.AUTO, null, paused,
    )

    @Test fun `bill reminder N days before, once, expenses only, not paused`() {
        val rules = listOf(rule(1), rule(2, TxnType.INCOME), rule(3, paused = true))
        val due = NotificationPlanner.bills(rules, d("2026-12-30"), 1, NotificationState())
        assertEquals(listOf(1L to d("2026-12-31")), due.map { it.rule.id to it.date })
        val state = NotificationPlanner.afterBills(NotificationState(), due, setOf(1L))
        assertTrue(NotificationPlanner.bills(rules, d("2026-12-30"), 1, state).isEmpty())
        assertTrue(NotificationPlanner.bills(rules, d("2026-12-29"), 1, NotificationState()).isEmpty())
        // short month: 28 Feb, same day
        assertEquals(1, NotificationPlanner.bills(rules, d("2027-02-28"), 0, state).size)
    }

    @Test fun `inbox announces only new items`() {
        val s = NotificationPlanner.afterInbox(NotificationState(), listOf(1L, 2L))
        assertEquals(listOf(3L), NotificationPlanner.newInbox(listOf(1L, 2L, 3L), s))
        assertTrue(NotificationPlanner.newInbox(listOf(2L), s).isEmpty())
    }

    @Test fun `a used-up category is reported once per budget month`() {
        val s = NotificationState(low = mapOf(5L to "2026-12-01"))
        val next = NotificationPlanner.afterLow(s, emptyList(), "2027-01-01")
        assertTrue(next.low.isEmpty())
        assertEquals(mapOf(5L to "2026-12-01"), NotificationPlanner.afterLow(s, emptyList(), "2026-12-01").low)
    }
}
