package app.flowi.insight

import app.flowi.domain.insight.Change
import app.flowi.domain.insight.Insights
import app.flowi.domain.insight.Streak
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Month comparison, trend and the notes worked out on the phone. */
class InsightsTest {

    private var id = 0L
    private fun spend(date: String, amount: Long, cat: Long? = 2, account: Long = 1) = Txn(++id, TxnType.EXPENSE, cat, "", Money(amount), "", date, seq = id, accountId = account)
    private fun earn(date: String, amount: Long) = Txn(++id, TxnType.INCOME, null, "", Money(amount), "", date, seq = id, accountId = 1)
    private fun data(vararg t: Txn) = BudgetData(
        categories = listOf(Category(2, "Food", CategoryMode.MONTHLY), Category(3, "Coffee", CategoryMode.MONTHLY, parentId = 2), Category(4, "Home", CategoryMode.MONTHLY)), txns = t.toList(),
    )
    private fun day(s: String) = LocalDate.parse(s)

    @Test fun `months follow the reset day, also at the end of short months`() {
        assertEquals(listOf("2026-10-25", "2026-11-25"), Insights.months(25, day("2026-12-21"), 2).map { it.first.toString() })
        assertEquals(listOf("2026-01-31" to "2026-02-28", "2026-02-28" to "2026-03-31", "2026-03-31" to "2026-04-30"),
            Insights.months(31, day("2026-04-10"), 3).map { it.first.toString() to it.second.toString() })
    }

    @Test fun `a running month is compared with the same number of days`() {
        val d = data(spend("2026-11-01", 10_00), spend("2026-11-10", 5_00, 3), spend("2026-11-11", 99_00), spend("2026-12-02", 20_00), spend("2026-12-10", 1_00, 4))
        val c = Insights.compare(d, 1, day("2026-12-10"))!!
        assertEquals(10, c.days)
        assertEquals(Change(null, Money(21_00), Money(15_00)), c.total)
        assertEquals(40L, c.total.percent)
        assertEquals("subcategories count for the parent", listOf(Change(2, Money(20_00), Money(15_00)), Change(4, Money(1_00), Money.ZERO)), c.categories)
        assertNull("nothing before", c.categories[1].percent)
        assertEquals(Money(114_00), c.beforeWholeMonth)
    }

    @Test fun `the last day of a short month is compared with the whole longer one`() {
        val d = data(spend("2027-01-31", 7_00), spend("2027-02-01", 1_00))
        assertEquals(Money(7_00), Insights.compare(d, 1, day("2027-02-28"))!!.total.before)
        assertEquals(Money.ZERO, Insights.compare(d, 1, day("2027-02-27"))!!.total.before)
        assertNull(Insights.compare(data(spend("2026-12-01", 1_00)), 1, day("2026-12-21")))
    }

    @Test fun `the trend starts with the first entry and respects the reset day`() {
        val d = data(earn("2026-10-26", 100_00), spend("2026-11-24", 30_00), spend("2026-11-25", 5_00))
        val t = Insights.trend(d, 25, day("2026-12-21"))
        assertEquals(listOf("2026-10-25" to 30_00L, "2026-11-25" to 5_00L), t.map { it.start.toString() to it.spent.minor })
        assertEquals(Money(100_00), t[0].income)
        assertEquals(6, Insights.trend(data(spend("2020-01-01", 1), spend("2026-07-02", 1)), 1, day("2026-12-21")).size)
        assertEquals(0, Insights.trend(data(), 1, day("2026-12-21")).size)
    }

    private fun history(n: Int, amount: (Int) -> Long) = (1..n).map { spend("2026-11-%02d".format(it), amount(it)) }.toTypedArray()

    @Test fun `unusual means above median plus three times the usual distance`() {
        // 1..9 €: median 5, distance 2, so the limit is 11
        val nine = history(9) { it * 1_00L }
        val u = Insights.unusual(data(*nine, spend("2026-12-02", 11_01), spend("2026-12-02", 11_00)), 1, day("2026-12-21"))
        assertEquals(listOf(11_01L), u.map { it.txn.amount.minor })
    }

    @Test fun `unusual needs enough history of the same category`() {
        assertEquals(0, Insights.unusual(data(*history(Insights.MIN_HISTORY - 1) { 5_00 }, spend("2026-12-02", 900_00)), 1, day("2026-12-21")).size)
        assertEquals(0, Insights.unusual(data(*history(9) { 5_00 }, spend("2026-12-02", 900_00, 4)), 1, day("2026-12-21")).size)
        val same = history(9) { 100_00 }
        assertEquals("a little more than always the same", 0, Insights.unusual(data(*same, spend("2026-12-02", 101_00)), 1, day("2026-12-21")).size)
        assertEquals(1, Insights.unusual(data(*same, spend("2026-12-02", 116_00)), 1, day("2026-12-21")).size)
        assertEquals("only this month", 0, Insights.unusual(data(*same, spend("2026-11-30", 900_00)), 1, day("2026-12-21")).size)
    }

    @Test fun `longest streak without spending`() {
        val d = data(earn("2026-12-01", 1), spend("2026-12-04", 1), spend("2026-12-10", 1), spend("2026-12-20", 1))
        assertEquals(Streak(9, day("2026-12-11"), day("2026-12-19")), Insights.longestStreak(d, day("2026-12-21")))
        assertNull("today is not over", Insights.longestStreak(data(spend("2026-12-19", 1)), day("2026-12-21")))
        assertNull(Insights.longestStreak(data(), day("2026-12-21")))
        assertEquals("90 days at most", 90, Insights.longestStreak(data(earn("2020-01-01", 1)), day("2026-12-21"))!!.days)
    }

    @Test fun `recurring payments that went up`() {
        val a = listOf(spend("2026-10-01", 9_99), spend("2026-11-01", 9_99), spend("2026-12-01", 12_99))
        val same = listOf(spend("2026-11-01", 5_00), spend("2026-12-01", 5_00))
        val old = listOf(spend("2025-01-01", 1_00), spend("2025-02-01", 2_00))
        val moved = listOf(spend("2026-11-01", 5_00, account = 1), spend("2026-12-01", 200_00, account = 2))
        val d = data(*(a + same + old + moved).toTypedArray())
        val r = Insights.raised(d, listOf(a, same, old, moved).map { l -> l.map { it.id } }, 1, day("2026-12-21"))
        assertEquals(listOf(12_99L to 9_99L), r.map { it.txn.amount.minor to it.before.minor })
    }

    @Test fun `biggest categories of the month`() {
        val d = data(spend("2026-12-01", 5_00), spend("2026-12-02", 6_00, 3), spend("2026-12-03", 10_00, 4), spend("2026-11-03", 90_00, 4))
        assertEquals(listOf(2L to 11_00L, 4L to 10_00L), Insights.biggest(d, 1, day("2026-12-21")).map { it.categoryId to it.now.minor })
    }
}
