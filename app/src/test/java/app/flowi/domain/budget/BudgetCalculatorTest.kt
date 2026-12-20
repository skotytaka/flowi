package app.flowi.domain.budget

import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The 0.9.7 budget math scenarios (BudgetMathTest of 1.0.0-alpha01), ported
 * to exact cents, plus rounding rules that only exist with cents.
 */
class BudgetCalculatorTest {

    private var nextId = 1L
    private fun pct(name: String, percent: Int, od: Boolean = false, order: Int = 0) =
        Category(nextId++, name, CategoryMode.PERCENTAGE, valueBps = percent * 100, overdraft = od, sortOrder = order)
    private fun pctBps(name: String, bps: Int, order: Int = 0) =
        Category(nextId++, name, CategoryMode.PERCENTAGE, valueBps = bps, sortOrder = order)
    private fun monthly(name: String, units: Long) = Category(nextId++, name, CategoryMode.MONTHLY, fixedAmount = m(units))
    private fun annual(name: String, units: Long) = Category(nextId++, name, CategoryMode.ANNUAL, fixedAmount = m(units))
    private fun unallocated() = Category(nextId++, "__unallocated__", CategoryMode.UNALLOCATED, isUnallocated = true)

    private fun m(units: Long) = Money(units * 100)
    private fun c(cents: Long) = Money(cents)

    private fun income(amount: Money, date: String) =
        Txn(nextId++, TxnType.INCOME, null, "Job", amount, "", date)
    private fun expense(cat: Category, amount: Money, date: String) =
        Txn(nextId++, TxnType.EXPENSE, cat.id, "", amount, "", date)

    private fun clockAt(y: Int, mo: Int, d: Int): Clock =
        Clock.fixed(LocalDate.of(y, mo, d).atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    // ── Allocation modes and fixed-before-percent order ──

    @Test fun `fixed categories come off the top, percents share the rest`() {
        val rent = monthly("Rent", 600); val a = pct("A", 20); val b = pct("B", 30); val cc = pct("C", 50)
        val r = BudgetCalculator.allocate(listOf(rent, a, b, cc), m(1000), BudgetPeriod.MONTH)
        assertEquals(m(400), r.percentBase)
        assertEquals(m(80), r.byCategory[a.id])
        assertEquals(m(120), r.byCategory[b.id])
        assertEquals(m(200), r.byCategory[cc.id])
        assertEquals(m(600), r.byCategory[rent.id])
        assertEquals(Money.ZERO, r.unallocated)
    }

    @Test fun `monthly and annual amounts scale with the period`() {
        val rent = monthly("Rent", 500)
        val ins = annual("Insurance", 1200)
        assertEquals(m(500), BudgetCalculator.fixedFor(rent, BudgetPeriod.MONTH))
        assertEquals(m(6000), BudgetCalculator.fixedFor(rent, BudgetPeriod.YEAR))
        assertEquals(m(500), BudgetCalculator.fixedFor(rent, BudgetPeriod.ALL))
        assertEquals(m(100), BudgetCalculator.fixedFor(ins, BudgetPeriod.MONTH))
        assertEquals(m(1200), BudgetCalculator.fixedFor(ins, BudgetPeriod.YEAR))
        assertEquals(Money.ZERO, BudgetCalculator.fixedFor(pct("X", 10), BudgetPeriod.MONTH))
    }

    @Test fun `annual amounts divided by 12 round half up to the cent`() {
        assertEquals(c(8333), BudgetCalculator.divide12(m(1000)))        // 83.333…
        assertEquals(c(8334), BudgetCalculator.divide12(c(100_002)))     // 83.335 → 83.34 (half up)
        assertEquals(c(1), BudgetCalculator.divide12(c(6)))              // 0.5 cent → 1
        assertEquals(c(0), BudgetCalculator.divide12(c(5)))
        val ins = Category(99, "Insurance", CategoryMode.ANNUAL, fixedAmount = c(100_002))
        assertEquals(c(8334), BudgetCalculator.fixedFor(ins, BudgetPeriod.ALL))
    }

    @Test fun `fixed costs above income leave a zero percent base, never negative`() {
        val r = BudgetCalculator.allocate(listOf(monthly("Rent", 1500), pct("Food", 50)), m(1000), BudgetPeriod.MONTH)
        assertEquals(Money.ZERO, r.percentBase)
        assertEquals(Money.ZERO, r.unallocated)
    }

    // ── Rounding: allocations always add up exactly ──

    @Test fun `leftover cents go to the largest remainders`() {
        // base 100.00 split three ways: 33.33 + 33.33 + 33.33 = 99.99, one cent left
        val a = pctBps("A", 3334, order = 0); val b = pctBps("B", 3333, order = 1); val cc = pctBps("C", 3333, order = 2)
        val r = BudgetCalculator.allocate(listOf(a, b, cc), m(100), BudgetPeriod.MONTH)
        // exact shares: 33.34 / 33.33 / 33.33 → no remainder at all
        assertEquals(c(3334), r.byCategory[a.id]); assertEquals(c(3333), r.byCategory[b.id]); assertEquals(c(3333), r.byCategory[cc.id])

        // base 0.10 at 33.33 % each: exact 3.333 cents → floors 3+3+3 = 9, total floor(9.999) = 9
        val r2 = BudgetCalculator.allocate(listOf(pctBps("A", 3333), pctBps("B", 3333), pctBps("C", 3333)), c(10), BudgetPeriod.MONTH)
        assertEquals(9L, r2.byCategory.values.sumOf { it.minor })

        // base 1.00 at 50 / 25 / 25 of 0.01 … : 3 categories of 33.34/33.33/33.33 % of 0.02
        // exact: 0.6668 / 0.6666 / 0.6666 cents → floors 0, total floor(2 * 1) = 2 → two cents handed out
        val x = pctBps("X", 3334, order = 0); val y = pctBps("Y", 3333, order = 1); val z = pctBps("Z", 3333, order = 2)
        val r3 = BudgetCalculator.allocate(listOf(x, y, z), c(2), BudgetPeriod.MONTH)
        assertEquals(c(1), r3.byCategory[x.id])            // largest remainder
        assertEquals(c(1), r3.byCategory[y.id])            // tie with Z: Y comes first in the user's order
        assertEquals(c(0), r3.byCategory[z.id])
        assertEquals(Money.ZERO, r3.unallocated)
    }

    @Test fun `percent allocations plus fixed plus unallocated always equal income`() {
        val cats = listOf(monthly("Rent", 333), annual("Ins", 1001), pctBps("A", 1111), pctBps("B", 2222), pctBps("C", 3333))
        for (cents in listOf(0L, 1L, 99L, 12_345L, 99_999L, 1_000_001L, 7_777_777L)) {
            val r = BudgetCalculator.allocate(cats, c(cents), BudgetPeriod.MONTH)
            val pctSum = cats.filter { it.mode == CategoryMode.PERCENTAGE }.sumOf { r.byCategory.getValue(it.id).minor }
            assertEquals(r.percentBase.minor * 6666 / 10_000, pctSum)
            if (cents >= r.fixedTotal.minor) {
                assertEquals(cents, r.fixedTotal.minor + pctSum + r.unallocated.minor)
            }
        }
    }

    // ── Unallocated ──

    @Test fun `percents under 100 leave the rest unallocated`() {
        // base 800; 240 + 160 = 400 used; 200 rent → 1000 - 600 = 400 left
        val r = BudgetCalculator.allocate(listOf(monthly("Rent", 200), pct("Food", 30), pct("Fun", 20)), m(1000), BudgetPeriod.MONTH)
        assertEquals(m(400), r.unallocated)
    }

    @Test fun `the unallocated row is never counted as fixed`() {
        val u = unallocated().copy(fixedAmount = m(999))
        val r = BudgetCalculator.allocate(listOf(pct("Food", 100), u), m(1000), BudgetPeriod.MONTH)
        assertEquals(m(1000), r.percentBase)
        assertEquals(Money.ZERO, r.unallocated)
    }

    @Test fun `spending from unallocated is tracked on its own row`() {
        val u = unallocated()
        val data = BudgetData(listOf(u), listOf(income(m(100), "2026-12-01"), expense(u, m(5), "2026-12-02")))
        val s = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, 1, clockAt(2026, 12, 20)))
        assertEquals(m(5), s.unallocated!!.spent)
        assertEquals(m(95), s.remaining(u.id))
        assertTrue(s.lines.none { it.category.isUnallocated })
    }

    @Test fun `archived categories get nothing but their expenses still count in totals`() {
        val food = pct("Food", 100)
        val old = pct("Old", 0).copy(archivedAt = 1)
        val data = BudgetData(listOf(food, old, unallocated()),
            listOf(income(m(100), "2026-12-01"), expense(old, m(15), "2026-12-02")))
        val s = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, 1, clockAt(2026, 12, 20)))
        assertEquals(listOf("Food"), s.lines.map { it.category.name })
        assertEquals(m(15), s.expenses)
        assertEquals(Money.ZERO, s.remaining(old.id))
    }

    // ── 100 % cap ──

    @Test fun `percent categories can never exceed 100 percent in total`() {
        val a = pct("A", 60); val b = pct("B", 40)
        val cats = listOf(a, b, monthly("Rent", 900))
        assertFalse(BudgetCalculator.fitsPercentCap(cats, null, 50))                 // 0.5 % more → rejected
        assertEquals(10_000, BudgetCalculator.percentSumExcluding(cats, null))
        assertTrue(BudgetCalculator.fitsPercentCap(cats, a.id, 5500))                // editing A excludes A itself
        assertFalse(BudgetCalculator.fitsPercentCap(cats, a.id, 6100))               // 61 + 40 > 100
        assertTrue(BudgetCalculator.fitsPercentCap(cats, a.id, 6000))                // exactly 100 is allowed
        val archived = pct("Gone", 50).copy(archivedAt = 7)
        assertEquals(10_000, BudgetCalculator.percentSumExcluding(cats + archived, null))  // archived do not count
    }

    // ── Overdraft ──

    @Test fun `spend status fits, warns with overdraft, blocks without`() {
        assertEquals(0, BudgetCalculator.spendStatus(remaining = c(5000), amount = c(5000), overdraft = false))
        assertEquals(1, BudgetCalculator.spendStatus(remaining = c(5000), amount = c(5001), overdraft = true))
        assertEquals(2, BudgetCalculator.spendStatus(remaining = c(5000), amount = c(5001), overdraft = false))
        assertEquals(2, BudgetCalculator.spendStatus(remaining = c(-1000), amount = c(100), overdraft = false))
    }

    @Test fun `remaining goes negative when overspent`() {
        val food = pct("Food", 10, od = true)
        val data = BudgetData(listOf(food, unallocated()),
            listOf(income(m(100), "2026-12-01"), expense(food, m(15), "2026-12-02")))
        val s = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, 1, clockAt(2026, 12, 20)))
        assertEquals(m(-5), s.remaining(food.id))
    }

    // ── Month reset day ──

    private fun range(reset: Int, y: Int, mo: Int, d: Int): Pair<String, String> =
        budgetMonthRange(reset, LocalDate.of(y, mo, d)).let { (s, e) -> s.toString() to e.toString() }

    @Test fun `budget month starts on the reset day`() {
        assertEquals("2026-12-01" to "2027-01-01", range(1, 2026, 12, 20))
        assertEquals("2026-12-15" to "2027-01-15", range(15, 2026, 12, 20))
        assertEquals("2026-11-15" to "2026-12-15", range(15, 2026, 12, 14))
        assertEquals("2026-12-15" to "2027-01-15", range(15, 2026, 12, 15))
    }

    @Test fun `reset days past the end of a short month are clamped`() {
        // Feb 2026 has 28 days: day 31 becomes the 28th
        assertEquals("2026-02-28" to "2026-03-31", range(31, 2026, 2, 28))
        assertEquals("2026-02-28" to "2026-03-31", range(31, 2026, 3, 5))
        assertEquals("2026-01-31" to "2026-02-28", range(31, 2026, 2, 10))
        // leap year
        assertEquals("2028-02-29" to "2028-03-30", range(30, 2028, 3, 1))
        assertEquals("2026-12-31" to "2027-01-31", range(31, 2026, 12, 31))
    }

    @Test fun `period filter respects the reset day`() {
        val clock = clockAt(2026, 12, 20)
        val month = PeriodFilter(BudgetPeriod.MONTH, 15, clock)
        assertTrue("2026-12-15" in month)
        assertTrue("2027-01-14" in month)
        assertFalse("2027-01-15" in month)
        assertFalse("2026-12-14" in month)
        assertFalse("someday" in month)
        val year = PeriodFilter(BudgetPeriod.YEAR, 15, clock)
        assertTrue("2026-01-01" in year)
        assertFalse("2025-12-31" in year)
        assertTrue("1999-01-01" in PeriodFilter(BudgetPeriod.ALL, 15, clock))
    }

    @Test fun `month summary only counts the budget month`() {
        val food = pct("Food", 50)
        val data = BudgetData(listOf(food, unallocated()), listOf(
            income(m(1000), "2026-11-30"), income(m(200), "2026-12-01"),
            expense(food, m(30), "2026-11-29"), expense(food, m(20), "2026-12-05"),
        ))
        val s = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.MONTH, 1, clockAt(2026, 12, 20)))
        assertEquals(m(200), s.income)
        assertEquals(m(20), s.expenses)
        assertEquals(m(100), s.line(food.id)!!.allocated)
        assertEquals(m(80), s.remaining(food.id))
    }

    @Test fun `hand typed dates are normalised`() {
        assertEquals("2026-07-03", normalizeDate("2026-7-3"))
        assertEquals("2026-07-03", normalizeDate("03.07.2026"))
        assertEquals("2026-07-03", normalizeDate("03/07/2026"))
        assertNull(normalizeDate("someday"))
        assertNull(normalizeDate(""))
    }

    // ── Money parsing and display ──

    @Test fun `typed amounts become exact cents`() {
        assertEquals(c(1250), Money.parse("12.5"))
        assertEquals(c(1250), Money.parse(" 12,50 "))
        assertEquals(c(50000), Money.parse("499.995"))         // half up, like 0.9.7 displayed it
        assertEquals(c(10), Money.parse("0.1"))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse("1.2.3"))
        assertNull(Money.parse(""))
        assertEquals("12.50", c(1250).format().replace(',', '.'))
        assertEquals("-5.00", c(-500).format().replace(',', '.'))
    }
}
