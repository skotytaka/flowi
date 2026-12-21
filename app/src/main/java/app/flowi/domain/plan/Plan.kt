package app.flowi.domain.plan

import app.flowi.domain.model.Money

/** What happens to the money a category has left when a new budget month starts. */
enum class RolloverMode(val key: String) {
    /** Nothing is carried: the month starts from its own allocation (as before 1.0). */
    RESET("reset"),
    CARRY("carry"),
    /** It moves to a savings category. */
    SAVE("save");

    companion object {
        fun of(key: String?): RolloverMode = entries.firstOrNull { it.key == key } ?: RESET
    }
}

/** The planning settings of a category. */
data class CategoryPlan(
    val rollover: RolloverMode = RolloverMode.RESET,
    /** The savings category for [RolloverMode.SAVE]. */
    val rolloverTarget: Long? = null,
    /** Overspending also lowers the next month. */
    val rolloverNegative: Boolean = false,
    /** Start of the budget month it was turned on in: only later months get a carry. */
    val rolloverFrom: String? = null,
    /** Savings goal in the main currency, null = none. */
    val goalTarget: Money? = null,
    /** ISO date or null. */
    val goalDeadline: String? = null,
    /** Saved before the goal was set up in Flowi. */
    val goalBefore: Money = Money.ZERO,
)

/**
 * Money carried into the budget month starting [monthStart]. With [targetId]
 * it went to that category, otherwise it stayed in [categoryId].
 */
data class Rollover(
    val categoryId: Long,
    val monthStart: String,
    val amount: Money,
    val targetId: Long? = null,
    val currency: String,
    /** Never recalculated (moved when the reset day changed). */
    val fixed: Boolean = false,
)

data class DebtPayment(
    val id: Long,
    val debtId: Long,
    val amount: Money,
    val date: String,
    /** The account it went through, null = no balance is changed. */
    val accountId: Long? = null,
    val note: String = "",
)

/**
 * Money borrowed ([iOwe]) or lent. Never income or spending; with an account
 * it changes that account's balance, which has the same [currency].
 */
data class Debt(
    val id: Long,
    val iOwe: Boolean,
    val person: String,
    val amount: Money,
    val currency: String,
    val date: String,
    val dueDate: String? = null,
    val note: String = "",
    val accountId: Long? = null,
    val remind: Boolean = true,
    /** 0 = open, otherwise when it was closed by hand (epoch millis). */
    val closedAt: Long = 0,
    val payments: List<DebtPayment> = emptyList(),
) {
    val paid: Money get() = Money(payments.fold(0L) { s, p -> Math.addExact(s, p.amount.minor) })
    val left: Money get() = (amount - paid).coerceAtLeastZero()
    val isOpen: Boolean get() = closedAt == 0L && left.isPositive

    /** What it did to the balance of account [id]. */
    fun effectOn(id: Long): Long {
        val sign = if (iOwe) 1L else -1L
        var m = if (accountId == id) sign * amount.minor else 0L
        payments.forEach { if (it.accountId == id) m = Math.subtractExact(m, sign * it.amount.minor) }
        return m
    }
}
