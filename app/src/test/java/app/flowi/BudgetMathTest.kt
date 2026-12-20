package app.flowi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * Characterisation tests for the 0.9.7 budget math, which the app still uses
 * in Phase 1a. Phase 1b moves the math to exact Long cents; these tests are
 * ported to the new implementation and must keep passing.
 */
class BudgetMathTest {

    private val eps = 1e-9

    private fun cats(vararg c: Category) = c.associateBy { it.name }
    private fun pct(name: String, v: Double, od: Boolean = false) = Category(name, v, "percentage", od)
    private fun monthly(name: String, v: Double) = Category(name, v, "monthly", false)
    private fun annual(name: String, v: Double) = Category(name, v, "annual", false)

    private fun day(y: Int, m: Int, d: Int): Calendar =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }

    // ── Allocation modes and fixed-before-percent order ──

    @Test fun `fixed categories come off the top, percents share the rest`() {
        // The user's own example: I=1000, R=600 rent, 20/30/50 → 80/120/200
        val c = cats(monthly("Rent", 600.0), pct("A", 20.0), pct("B", 30.0), pct("C", 50.0))
        val base = percentBaseFor(c, 1000.0, "month")
        assertEquals(400.0, base, eps)
        assertEquals(80.0, c.getValue("A").allocatedFor("month", base), eps)
        assertEquals(120.0, c.getValue("B").allocatedFor("month", base), eps)
        assertEquals(200.0, c.getValue("C").allocatedFor("month", base), eps)
        assertEquals(600.0, c.getValue("Rent").allocatedFor("month", base), eps)
        assertEquals(0.0, computeUnallocatedFor(c, 1000.0, "month"), eps)
    }

    @Test fun `monthly and annual amounts scale with the period`() {
        val rent = monthly("Rent", 500.0)
        val ins = annual("Insurance", 1200.0)
        assertEquals(500.0, rent.fixedFor("month"), eps)
        assertEquals(6000.0, rent.fixedFor("year"), eps)
        assertEquals(500.0, rent.fixedFor("all"), eps)
        assertEquals(100.0, ins.fixedFor("month"), eps)
        assertEquals(1200.0, ins.fixedFor("year"), eps)
        assertEquals(0.0, pct("X", 10.0).fixedFor("month"), eps)
    }

    @Test fun `fixed costs above income leave a zero percent base, never negative`() {
        val c = cats(monthly("Rent", 1500.0), pct("Food", 50.0))
        assertEquals(0.0, percentBaseFor(c, 1000.0, "month"), eps)
        assertEquals(0.0, computeUnallocatedFor(c, 1000.0, "month"), eps)
    }

    // ── Unallocated ──

    @Test fun `percents under 100 leave the rest unallocated`() {
        val c = cats(monthly("Rent", 200.0), pct("Food", 30.0), pct("Fun", 20.0))
        // base 800; 240 + 160 = 400 used; 200 rent → 1000 - 600 = 400 left
        assertEquals(400.0, computeUnallocatedFor(c, 1000.0, "month"), eps)
    }

    @Test fun `the unallocated pseudo-category is never counted as fixed`() {
        val c = cats(pct("Food", 100.0), Category("__unallocated__", 999.0, "unallocated", false, 5.0))
        assertEquals(1000.0, percentBaseFor(c, 1000.0, "month"), eps)
        assertEquals(0.0, computeUnallocatedFor(c, 1000.0, "month"), eps)
    }

    @Test fun `spending from unallocated creates the bucket on first use`() {
        val s = AppState()
        s.recordIncome("Job", 100.0, "2026-12-01")
        s.recordExpense("__unallocated__", 5.0, "Coffee", "2026-12-02")
        val u = s.categories.getValue("__unallocated__")
        assertEquals("unallocated", u.mode)
        assertEquals(5.0, u.spent, eps)
        assertEquals(95.0, s.remainingFor("__unallocated__"), eps)
        assertFalse("__unallocated__" in s.orderedCategoryNames())
    }

    // ── 100 % cap ──

    @Test fun `percent categories can never exceed 100 percent in total`() {
        val s = AppState()
        s.upsertCategory(null, "A", 60.0, "percentage", false)
        s.upsertCategory(null, "B", 40.0, "percentage", false)
        s.upsertCategory(null, "C", 0.5, "percentage", false)          // rejected
        assertNull(s.categories["C"])
        assertEquals(100.0, s.percentSumExcluding(null), eps)
        // editing A excludes A itself from the sum
        s.upsertCategory("A", "A", 55.0, "percentage", false)
        assertEquals(55.0, s.categories.getValue("A").value, eps)
        s.upsertCategory("A", "A", 61.0, "percentage", false)          // 61 + 40 > 100 → rejected
        assertEquals(55.0, s.categories.getValue("A").value, eps)
        // fixed categories do not count toward the cap
        s.upsertCategory(null, "Rent", 900.0, "monthly", false)
        assertTrue("Rent" in s.categories)
    }

    // ── Overdraft ──

    @Test fun `spend status fits, warns with overdraft, blocks without`() {
        assertEquals(0, spendStatus(remaining = 50.0, amount = 50.0, overdraft = false))
        assertEquals(1, spendStatus(remaining = 50.0, amount = 50.01, overdraft = true))
        assertEquals(2, spendStatus(remaining = 50.0, amount = 50.01, overdraft = false))
        assertEquals(2, spendStatus(remaining = -10.0, amount = 1.0, overdraft = false))
    }

    @Test fun `remaining goes negative when overspent`() {
        val s = AppState()
        s.upsertCategory(null, "Food", 10.0, "percentage", true)
        s.recordIncome("Job", 100.0, "2026-12-01")
        s.recordExpense("Food", 15.0, "", "2026-12-02")
        assertEquals(-5.0, s.remainingFor("Food"), eps)
    }

    // ── Month reset day ──

    @Test fun `budget month starts on the reset day`() {
        assertEquals("2026-12-01" to "2027-01-01", budgetMonthRange(1, day(2026, 12, 20)))
        assertEquals("2026-12-15" to "2027-01-15", budgetMonthRange(15, day(2026, 12, 20)))
        assertEquals("2026-11-15" to "2026-12-15", budgetMonthRange(15, day(2026, 12, 14)))
        assertEquals("2026-12-15" to "2027-01-15", budgetMonthRange(15, day(2026, 12, 15)))
    }

    @Test fun `reset days past the end of a short month are clamped`() {
        // Feb 2026 has 28 days: day 31 becomes the 28th
        assertEquals("2026-02-28" to "2026-03-31", budgetMonthRange(31, day(2026, 2, 28)))
        assertEquals("2026-02-28" to "2026-03-31", budgetMonthRange(31, day(2026, 3, 5)))
        assertEquals("2026-01-31" to "2026-02-28", budgetMonthRange(31, day(2026, 2, 10)))
        // leap year
        assertEquals("2028-02-29" to "2028-03-30", budgetMonthRange(30, day(2028, 3, 1)))
        assertEquals("2026-12-31" to "2027-01-31", budgetMonthRange(31, day(2026, 12, 31)))
    }

    @Test fun `period filter respects the reset day`() {
        val now = day(2026, 12, 20)
        assertTrue(filterByPeriod("2026-12-15", "month", 15, now))
        assertTrue(filterByPeriod("2027-01-14", "month", 15, now))
        assertFalse(filterByPeriod("2027-01-15", "month", 15, now))
        assertFalse(filterByPeriod("2026-12-14", "month", 15, now))
        assertTrue(filterByPeriod("2026-01-01", "year", 15, now))
        assertFalse(filterByPeriod("2025-12-31", "year", 15, now))
        assertTrue(filterByPeriod("1999-01-01", "all", 15, now))
    }

    // ── Split expenses ──

    @Test fun `a split expense charges every category and parts stay linked`() {
        val s = AppState()
        s.upsertCategory(null, "Food", 50.0, "percentage", false)
        s.upsertCategory(null, "Fun", 50.0, "percentage", false)
        s.recordIncome("Job", 200.0, "2026-12-01")
        s.recordExpense("Food", 30.0, "Dinner", "2026-12-02", splitId = "s1")
        s.recordExpense("Fun", 20.0, "Dinner", "2026-12-02", splitId = "s1")
        assertEquals(30.0, s.categories.getValue("Food").spent, eps)
        assertEquals(20.0, s.categories.getValue("Fun").spent, eps)
        assertEquals(2, s.expenses.count { it.splitId == "s1" })
        s.removeExpense(1)
        assertEquals(0.0, s.categories.getValue("Fun").spent, eps)
        assertEquals(30.0, s.categories.getValue("Food").spent, eps)
    }

    // ── Mutations keep cached totals in step ──

    @Test fun `editing and deleting entries updates totals`() {
        val s = AppState()
        s.upsertCategory(null, "Food", 50.0, "percentage", false)
        s.upsertCategory(null, "Fun", 50.0, "percentage", false)
        s.recordIncome("Job", 100.0, "2026-12-01")
        s.recordExpense("Food", 10.0, "", "2026-12-02")
        s.updateExpense(0, "Fun", 12.0, "moved", "2026-12-03")
        assertEquals(0.0, s.categories.getValue("Food").spent, eps)
        assertEquals(12.0, s.categories.getValue("Fun").spent, eps)
        s.updateIncome(0, "Job", 150.0, "2026-12-01")
        assertEquals(150.0, s.totalMoney, eps)
        s.removeIncome(0)
        assertEquals(0.0, s.totalMoney, eps)
    }

    @Test fun `zero and negative amounts are ignored`() {
        val s = AppState()
        s.recordIncome("Job", 0.0, "2026-12-01")
        s.recordIncome("Job", -5.0, "2026-12-01")
        s.recordExpense("Food", 0.0, "", "2026-12-01")
        assertTrue(s.incomes.isEmpty())
        assertTrue(s.expenses.isEmpty())
    }

    @Test fun `hand typed dates are normalised`() {
        assertEquals("2026-07-03", normalizeDate("2026-7-3"))
        assertEquals("2026-07-03", normalizeDate("03.07.2026"))
        assertEquals("2026-07-03", normalizeDate("03/07/2026"))
        assertNull(normalizeDate("someday"))
        assertNull(normalizeDate(""))
    }
}
