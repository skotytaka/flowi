package app.flowi.domain.notify

import app.flowi.domain.budget.BudgetSummary
import app.flowi.domain.model.Money
import app.flowi.domain.model.RecurringRule
import app.flowi.domain.model.TxnType
import app.flowi.domain.plan.Debt
import java.time.LocalDate

/** Which kinds of notification the user turned on. All off by default. */
data class NotificationPrefs(
    val bills: Boolean = false,
    /** Remind this many days before a recurring expense (0 = on the day). */
    val billDays: Int = 1,
    val lowCategory: Boolean = false,
    val inbox: Boolean = false,
    /** Debts with a due date, [billDays] days before it. */
    val debts: Boolean = false,
) {
    val anyOn: Boolean get() = bills || lowCategory || inbox || debts
}

/** What was already notified, so nothing is shown twice. */
data class NotificationState(
    /** Rule id → date of the occurrence already reminded of. */
    val bills: Map<Long, String> = emptyMap(),
    /** Category id → start of the budget month it was reported in. */
    val low: Map<Long, String> = emptyMap(),
    /** Inbox items already announced. */
    val inbox: Set<Long> = emptySet(),
    /** Debt id → due date already reminded of. */
    val debts: Map<Long, String> = emptyMap(),
)

data class BillReminder(val rule: RecurringRule, val date: LocalDate)
data class LowCategory(val categoryId: Long, val name: String, val remaining: Money)

/**
 * Pure decisions: what to notify today and the state to keep afterwards.
 * The Android side only shows what this returns.
 */
object NotificationPlanner {

    /**
     * Recurring expenses that happen exactly [NotificationPrefs.billDays]
     * days from [today], not yet reminded of. Paused or finished rules are
     * left out.
     */
    fun bills(rules: List<RecurringRule>, today: LocalDate, daysBefore: Int, state: NotificationState): List<BillReminder> {
        val target = today.plusDays(daysBefore.coerceIn(0, 3).toLong())
        return rules.filter { it.type == TxnType.EXPENSE && !it.paused }.mapNotNull { r ->
            val hit = r.schedule.dates().dropWhile { it.isBefore(target) }.firstOrNull()?.takeIf { it == target }
            hit?.takeIf { state.bills[r.id] != it.toString() }?.let { BillReminder(r, it) }
        }
    }

    /**
     * Categories whose money is used up (remaining zero or below, the point
     * where the Budget screen turns them red and the add dialog warns), each
     * at most once per budget month ([monthStart]).
     */
    fun lowCategories(summary: BudgetSummary, monthStart: String, state: NotificationState): List<LowCategory> =
        summary.lines.filter { l ->
            l.budget.isPositive && l.spent.isPositive && !l.remaining.isPositive &&
                state.low[l.category.id] != monthStart
        }.map { LowCategory(it.category.id, it.category.name, it.remaining) }

    /**
     * Open debts due within [daysBefore] days, or overdue, each once per due
     * date (so a day without a run does not lose the reminder).
     */
    fun debts(debts: List<Debt>, today: LocalDate, daysBefore: Int, state: NotificationState): List<Debt> {
        val until = today.plusDays(daysBefore.coerceIn(0, 3).toLong()).toString()
        return debts.filter { d -> d.isOpen && d.remind && d.dueDate != null && d.dueDate <= until && state.debts[d.id] != d.dueDate }
    }

    fun afterDebts(state: NotificationState, shown: List<Debt>, ids: Set<Long>) =
        state.copy(debts = (state.debts + shown.associate { it.id to it.dueDate!! }).filterKeys { it in ids })

    /** Inbox items not announced yet. */
    fun newInbox(pendingIds: Collection<Long>, state: NotificationState): List<Long> =
        pendingIds.filter { it !in state.inbox }

    fun afterBills(state: NotificationState, shown: List<BillReminder>, activeRuleIds: Set<Long>) =
        state.copy(bills = (state.bills + shown.associate { it.rule.id to it.date.toString() }).filterKeys { it in activeRuleIds })

    fun afterLow(state: NotificationState, shown: List<LowCategory>, monthStart: String) =
        // entries of earlier months are dropped so a category can be reported again next month
        state.copy(low = (state.low.filterValues { it == monthStart }) + shown.associate { it.categoryId to monthStart })

    /** Keeps only items still pending, plus the ones just shown. */
    fun afterInbox(state: NotificationState, pendingIds: Collection<Long>) = state.copy(inbox = pendingIds.toSet())
}
