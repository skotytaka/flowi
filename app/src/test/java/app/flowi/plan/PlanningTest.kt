package app.flowi.plan

import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Account
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import app.flowi.domain.notify.NotificationPlanner
import app.flowi.domain.notify.NotificationState
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.Debt
import app.flowi.domain.plan.DebtPayment
import app.flowi.domain.plan.Planning
import app.flowi.domain.plan.Rollover
import app.flowi.domain.plan.RolloverMode
import app.flowi.domain.plan.Rollovers
import app.flowi.domain.plan.Upcoming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Rollovers, safe to spend, forecast, goals and debts: the calculations. */
class PlanningTest {

    private val un = Category(1, "__unallocated__", CategoryMode.UNALLOCATED, isUnallocated = true)
    private fun cat(id: Long, fixed: Long, plan: CategoryPlan = CategoryPlan(), kind: CategoryKind = CategoryKind.SPENDING, archived: Long = 0) =
        Category(id, "c$id", CategoryMode.MONTHLY, fixedAmount = Money(fixed), kind = kind, plan = plan, archivedAt = archived)
    private var nextId = 1L
    private fun expense(cat: Long, amount: Long, date: String) = Txn(nextId++, TxnType.EXPENSE, cat, "", Money(amount), "", date)
    private fun carry(from: String, negative: Boolean = false) = CategoryPlan(RolloverMode.CARRY, rolloverNegative = negative, rolloverFrom = from)
    private fun day(s: String) = LocalDate.parse(s)

    private fun line(d: BudgetData, today: String, id: Long, period: BudgetPeriod = BudgetPeriod.MONTH, resetDay: Int = 1) =
        BudgetCalculator.summarize(d, PeriodFilter(period, resetDay, day(today))).line(id)!!

    @Test fun `left money is carried into every month since it was turned on`() {
        val d = BudgetData(listOf(un, cat(2, 100_00, carry("2026-10-01"))), listOf(expense(2, 30_00, "2026-10-10"), expense(2, 50_00, "2026-11-10")))
        val rows = Rollovers.plan(d, 1, day("2026-12-05"), "EUR")
        // Oct leaves 70, Nov has 100 + 70 - 50 = 120
        assertEquals(listOf("2026-11-01" to 70_00L, "2026-12-01" to 120_00L), rows.map { it.monthStart to it.amount.minor })
        val dec = line(d.copy(rollovers = rows), "2026-12-05", 2)
        assertEquals(Money(120_00), dec.carried)
        assertEquals(Money(220_00), dec.remaining)
        assertEquals("nothing left to do", emptyList<Rollover>(), Rollovers.plan(d.copy(rollovers = rows), 1, day("2026-12-05"), "EUR"))
    }

    @Test fun `nothing is carried into the month it was turned on in`() {
        val d = BudgetData(listOf(un, cat(2, 100_00, carry("2026-12-01"))))
        assertEquals(emptyList<Rollover>(), Rollovers.plan(d, 1, day("2026-12-31"), "EUR"))
        assertEquals(1, Rollovers.plan(d, 1, day("2027-01-01"), "EUR").size)
    }

    @Test fun `overspending is carried only when asked`() {
        fun amount(negative: Boolean) = Rollovers.plan(
            BudgetData(listOf(un, cat(2, 100_00, carry("2026-11-01", negative))), listOf(expense(2, 130_00, "2026-11-10"))), 1, day("2026-12-05"), "EUR",
        ).single().amount
        assertEquals(Money.ZERO, amount(false))
        assertEquals(Money(-30_00), amount(true))
    }

    @Test fun `moving to savings adds to the savings category and keeps longer periods balanced`() {
        val save = CategoryPlan(RolloverMode.SAVE, rolloverTarget = 3, rolloverFrom = "2026-11-01")
        val d = BudgetData(listOf(un, cat(2, 100_00, save), cat(3, 50_00, kind = CategoryKind.SAVING)), listOf(expense(2, 40_00, "2026-11-10")))
        val rows = Rollovers.plan(d, 1, day("2026-12-05"), "EUR")
        assertEquals(3L, rows.single().targetId)
        val all = d.copy(rollovers = rows)
        assertEquals(Money(60_00), line(all, "2026-12-05", 3).carried)
        assertEquals(Money.ZERO, line(all, "2026-12-05", 2).carried)
        assertEquals(Money(60_00), line(all, "2026-12-05", 3, BudgetPeriod.YEAR).carried)
        assertEquals(Money(-60_00), line(all, "2026-12-05", 2, BudgetPeriod.YEAR).carried)
        // the savings category is gone: the money comes back
        val gone = all.copy(categories = all.categories.map { if (it.id == 3L) it.copy(archivedAt = 5) else it })
        assertEquals(Money(60_00), line(gone, "2026-12-05", 2).carried)
    }

    @Test fun `past months stay, only the current one follows late entries`() {
        val base = BudgetData(listOf(un, cat(2, 100_00, carry("2026-10-01"))), listOf(expense(2, 30_00, "2026-10-10")))
        val rows = Rollovers.plan(base, 1, day("2026-12-05"), "EUR")
        val late = base.copy(rollovers = rows, txns = base.txns + expense(2, 10_00, "2026-10-20") + expense(2, 5_00, "2026-11-20"))
        val again = Rollovers.plan(late, 1, day("2026-12-05"), "EUR")
        assertEquals(listOf("2026-12-01" to 165_00L), again.map { it.monthStart to it.amount.minor })
        assertEquals("a row that could not be converted stays", emptyList<Rollover>(),
            Rollovers.plan(late.copy(rollovers = emptyList()), 1, day("2026-12-05"), "EUR", rows.map { it.categoryId to it.monthStart }.toSet()))
    }

    @Test fun `a new reset day moves this month's money once and never recalculates it`() {
        val d = BudgetData(listOf(un, cat(2, 100_00, carry("2026-11-01"))))
        val rows = Rollovers.plan(d, 1, day("2026-12-20"), "EUR")
        val moved = Rollovers.moveToNewResetDay(rows, 1, 15, day("2026-12-20")).map { it.second }
        assertEquals("2026-12-15", moved.single().monthStart)
        assertTrue(moved.single().fixed)
        val after = d.copy(categories = listOf(un, cat(2, 100_00, carry("2026-12-15"))), rollovers = moved)
        assertEquals(emptyList<Rollover>(), Rollovers.plan(after, 15, day("2026-12-20"), "EUR"))
        assertEquals(Money(100_00), line(after, "2026-12-20", 2, resetDay = 15).carried)
    }

    @Test fun `safe to spend counts today, leaves savings out and rounds down`() {
        val d = BudgetData(listOf(un, cat(2, 100_00), cat(3, 500_00, kind = CategoryKind.SAVING)), listOf(expense(2, 10_00, "2026-12-01")))
        val today = day("2026-12-25")
        val f = PeriodFilter(BudgetPeriod.MONTH, 1, today)
        val s = Planning.safeToSpend(BudgetCalculator.summarize(d.copy(txns = d.txns + Txn(99, TxnType.INCOME, null, "x", Money(600_00), "", "2026-12-01")), f), f, today, Money.ZERO)
        assertEquals(7, s.daysLeft)
        assertEquals(Money(90_00), s.remaining)
        assertEquals(Money(12_85), s.perDay)
        val last = PeriodFilter(BudgetPeriod.MONTH, 1, day("2026-12-31"))
        assertEquals(1, Planning.safeToSpend(BudgetCalculator.summarize(d, last), last, day("2026-12-31"), Money.ZERO).daysLeft)
    }

    @Test fun `the forecast adds the daily average and recurring expenses once`() {
        val rent = expense(3, 300_00, "2026-12-01")
        val d = BudgetData(listOf(un, cat(2, 100_00), cat(3, 300_00)), listOf(expense(2, 20_00, "2026-12-03"), expense(2, 30_00, "2026-12-04"), rent))
        val today = day("2026-12-10")
        val f = PeriodFilter(BudgetPeriod.MONTH, 1, today)
        val fc = Planning.forecast(d, BudgetCalculator.summarize(d, f), f, today, Upcoming(mapOf(2L to Money(7_00)), false), setOf(rent.id))
        // 50 in 10 days, 21 days after today: +105, +7 planned; the rent rule's entry is not repeated
        val food = fc.lines.first { it.categoryId == 2L }
        assertEquals(Money(162_00), food.expected)
        assertTrue(food.isOver)
        assertEquals(Money(300_00), fc.lines.first { it.categoryId == 3L }.expected)
        assertEquals(Money(462_00), fc.expected)
        // the same rent typed in by hand, once: still not a daily habit
        val byHand = Planning.forecast(d, BudgetCalculator.summarize(d, f), f, today, Upcoming(emptyMap(), false), emptySet())
        assertEquals(Money(300_00), byHand.lines.first { it.categoryId == 3L }.expected)
    }

    @Test fun `a goal counts its entries and what was saved before`() {
        val c = cat(3, 0, CategoryPlan(goalTarget = Money(1000_00), goalDeadline = "2027-03-31", goalBefore = Money(100_00)), CategoryKind.SAVING)
        val d = BudgetData(listOf(un, c), listOf(expense(3, 200_00, "2025-01-01"), expense(1, 9_00, "2026-12-01")))
        val g = Planning.goal(c, d, 1, day("2026-12-10"))!!
        assertEquals(Money(300_00), g.saved)
        assertEquals("Dec, Jan, Feb, Mar", Money(175_00), g.perMonth)
        assertFalse(g.isLate)
        assertTrue(Planning.goal(c, d, 1, day("2027-04-01"))!!.isLate)
        assertNull(Planning.goal(cat(4, 0), d, 1, day("2026-12-10")))
    }

    private val account = Account(7, "Cash", currency = "EUR")
    private fun debt(iOwe: Boolean, amount: Long, paid: List<Long> = emptyList(), acc: Long? = 7, due: String? = null, closed: Long = 0) =
        Debt(1, iOwe, "Olha", Money(amount), "EUR", "2026-12-01", due, accountId = acc, closedAt = closed,
            payments = paid.mapIndexed { i, p -> DebtPayment(i + 1L, 1, Money(p), "2026-12-02", acc) })

    @Test fun `debts change balances but never income, spending or budgets`() {
        val lent = BudgetData(listOf(un), accounts = listOf(account), debts = listOf(debt(false, 100_00, listOf(30_00))))
        assertEquals(Money(-70_00), lent.balance(account))
        val borrowed = lent.copy(debts = listOf(debt(true, 100_00, listOf(30_00))))
        assertEquals(Money(70_00), borrowed.balance(account))
        assertEquals(Money.ZERO, lent.copy(debts = listOf(debt(true, 100_00, acc = null))).balance(account))
        val s = BudgetCalculator.summarize(borrowed, PeriodFilter(BudgetPeriod.ALL, 1, day("2026-12-05")))
        assertEquals(Money.ZERO, s.income)
        assertEquals(Money.ZERO, s.expenses)
    }

    @Test fun `totals count open debts and name those without a rate`() {
        val conv = MoneyConverter.identity("EUR")
        val t = Planning.debtTotals(listOf(debt(true, 100_00, listOf(40_00)), debt(false, 25_00), debt(false, 9_00, closed = 5), debt(true, 5_00, listOf(5_00)),
            debt(true, 1_00).copy(currency = "PLN")), conv)
        assertEquals(Money(60_00), t.iOwe)
        assertEquals(Money(25_00), t.owedToMe)
        assertEquals(1, t.missingRate.size)
    }

    @Test fun `a debt is reminded of once per due date`() {
        val d = debt(true, 10_00, due = "2026-12-23")
        val none = NotificationState()
        assertEquals(0, NotificationPlanner.debts(listOf(d), day("2026-12-20"), 2, none).size)
        val shown = NotificationPlanner.debts(listOf(d), day("2026-12-21"), 2, none)
        assertEquals(1, shown.size)
        val state = NotificationPlanner.afterDebts(none, shown, setOf(1))
        assertEquals(0, NotificationPlanner.debts(listOf(d), day("2026-12-22"), 2, state).size)
        assertEquals(1, NotificationPlanner.debts(listOf(d.copy(dueDate = "2026-12-24")), day("2026-12-22"), 2, state).size)
        assertEquals("a missed day is caught up", 1, NotificationPlanner.debts(listOf(d), day("2026-12-30"), 0, none).size)
        assertEquals(0, NotificationPlanner.debts(listOf(d.copy(remind = false)), day("2026-12-23"), 0, none).size)
    }
}
