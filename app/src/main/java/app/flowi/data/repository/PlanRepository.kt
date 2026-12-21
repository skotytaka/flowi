package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.toAppSettings
import app.flowi.data.db.toDomain
import app.flowi.data.db.toEntity
import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Money
import app.flowi.domain.plan.Debt
import app.flowi.domain.plan.DebtPayment
import app.flowi.domain.plan.RolloverMode
import app.flowi.domain.plan.Rollovers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.LocalDate

/** What the debt dialog edits. */
data class DebtInput(
    val iOwe: Boolean,
    val person: String,
    val amount: Money,
    /** Used without an account; with one, the account's currency counts. */
    val currency: String,
    /** "" = today. */
    val date: String = "",
    /** "" = none. */
    val dueDate: String = "",
    val note: String = "",
    val accountId: Long? = null,
    val remind: Boolean = true,
)

/** Rollovers and debts. */
class PlanRepository(
    private val db: FlowiDatabase,
    private val budget: BudgetRepository,
    private val rates: RateRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val dao get() = db.planDao()
    private val mutex = Mutex()

    /**
     * Stores the money carried into every budget month that began since the
     * last run, and refreshes the current month's. Safe to run at any time.
     */
    suspend fun updateRollovers(today: LocalDate = LocalDate.now(clock)): Int = mutex.withLock {
        val table = rates.table()
        db.withTransaction {
            val settings = db.settingDao().all().associate { it.key to it.value }
            val s = settings.toAppSettings()
            val lastDay = settings[SettingKeys.ROLLOVER_RESET_DAY]?.toIntOrNull()
            if (lastDay != null && lastDay != s.monthResetDay) moveResetDay(lastDay, s.monthResetDay, today)
            if (lastDay != s.monthResetDay) db.settingDao().put(SettingEntity(SettingKeys.ROLLOVER_RESET_DAY, s.monthResetDay.toString()))
            val raw = budget.snapshot()
            val data = MainCurrency.of(raw, MoneyConverter(s.currency, table)).data
            val rows = Rollovers.plan(data, s.monthResetDay, today, s.currency, raw.rollovers.map { it.categoryId to it.monthStart }.toSet())
            if (rows.isNotEmpty()) dao.putRollovers(rows.map { it.toEntity() })
            rows.size
        }
    }

    private suspend fun moveResetDay(old: Int, new: Int, today: LocalDate) {
        val moved = Rollovers.moveToNewResetDay(dao.rollovers().map { it.toDomain() }, old, new, today)
        dao.deleteRollovers(moved.map { it.first.toEntity() })
        dao.putRollovers(moved.map { it.second.toEntity() })
        // months of the new day start counting from now on
        val start = budgetMonthRange(new, today).first.toString()
        db.categoryDao().all().filter { it.rolloverFrom != null && RolloverMode.of(it.rollover) != RolloverMode.RESET }
            .forEach { db.categoryDao().update(it.copy(rolloverFrom = start)) }
    }

    // ── Debts ──

    private fun day(date: String) = normalizeDate(date) ?: todayIso(clock)

    /** An active account, or one the row already uses. */
    private suspend fun account(id: Long?, keep: Long? = null) =
        id?.let { db.accountDao().byId(it) }?.takeIf { it.archivedAt == 0L || it.id == keep }

    /** Null when the name is empty, the amount not positive, the currency unknown or the account gone. */
    suspend fun saveDebt(id: Long?, input: DebtInput): Long? = db.withTransaction {
        val person = input.person.trim()
        if (person.isEmpty() || !input.amount.isPositive) return@withTransaction null
        val old = id?.let { dao.debt(it) ?: return@withTransaction null }
        val account = account(input.accountId, old?.accountId)
        if (input.accountId != null && account == null) return@withTransaction null
        val currency = account?.currency ?: input.currency
        if (!Currencies.isSupported(currency)) return@withTransaction null
        // repayments are in the debt's currency, on accounts of that currency
        if (old != null && currency != old.currency && dao.payments().any { it.debtId == old.id }) return@withTransaction null
        val row = Debt(
            id = old?.id ?: 0, iOwe = input.iOwe, person = person, amount = input.amount, currency = currency,
            date = if (old != null) normalizeDate(input.date) ?: old.date else day(input.date),
            dueDate = normalizeDate(input.dueDate), note = input.note.trim(), accountId = account?.id,
            remind = input.remind, closedAt = old?.closedAt ?: 0,
        ).toEntity()
        if (old == null) dao.insertDebt(row) else { dao.updateDebt(row); row.id }
    }

    /** A repayment, at most what is left. Null when that is nothing or the account has another currency. */
    suspend fun addPayment(debtId: Long, amount: Money, date: String, accountId: Long?, note: String = ""): Long? = db.withTransaction {
        val debt = debt(debtId) ?: return@withTransaction null
        val account = account(accountId)
        if (accountId != null && account?.currency != debt.currency) return@withTransaction null
        if (!amount.isPositive || amount > debt.left) return@withTransaction null
        dao.insertPayment(DebtPayment(0, debtId, amount, day(date), account?.id, note.trim()).toEntity())
    }

    private suspend fun debt(id: Long): Debt? = dao.debt(id)?.let { listOf(it).toDomain(dao.payments().filter { p -> p.debtId == id }).single() }

    suspend fun deletePayment(id: Long): DebtPayment? = db.withTransaction { dao.payment(id)?.toDomain()?.also { dao.deletePayment(id) } }
    suspend fun restorePayment(p: DebtPayment): Boolean = runCatching { dao.insertPayment(p.toEntity()) }.isSuccess

    /** Closed by hand: forgiven, or settled in another way. */
    suspend fun setClosed(id: Long, closed: Boolean) = db.withTransaction {
        dao.debt(id)?.let { dao.updateDebt(it.copy(closedAt = if (closed) clock.millis().coerceAtLeast(1) else 0)) }
        Unit
    }

    suspend fun deleteDebt(id: Long): Debt? = db.withTransaction { debt(id)?.also { dao.deleteDebt(id) } }
    suspend fun restoreDebt(d: Debt): Boolean = runCatching {
        db.withTransaction { dao.insertDebt(d.toEntity()); dao.insertPayments(d.payments.map { it.toEntity() }) }
    }.isSuccess
}
