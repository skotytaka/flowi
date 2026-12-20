package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.TransferEntity
import app.flowi.data.db.toDomain
import app.flowi.data.db.toEntity
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.Money
import app.flowi.domain.model.Transfer
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock

/** What the transfer dialog edits. [toAmount] is ignored when both accounts have the same currency. */
data class TransferInput(
    val fromAccount: Long,
    val toAccount: Long,
    val fromAmount: Money,
    val toAmount: Money,
    val date: String,
    val note: String = "",
)

/**
 * Money moved between two of the user's accounts. Not income and not
 * spending: transfers only change account balances, never budgets, stats or
 * what the AI sees as spending.
 */
class TransferRepository(
    private val db: FlowiDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val transfers get() = db.transferDao()
    private val accounts get() = db.accountDao()

    /** Null when the input is invalid (same account, archived account, amount not positive). */
    suspend fun add(input: TransferInput): Long? = db.withTransaction {
        val row = build(0L, input, transfers.maxSeq() + 1) ?: return@withTransaction null
        transfers.insert(row)
    }

    /** Edits keep the id and position. False when the input is invalid. */
    suspend fun update(id: Long, input: TransferInput): Boolean = db.withTransaction {
        val old = transfers.byId(id) ?: return@withTransaction false
        val row = build(id, input.copy(date = normalizeDate(input.date) ?: old.date), old.seq, allowArchived = setOf(old.fromAccount, old.toAccount))
            ?: return@withTransaction false
        transfers.update(row)
        true
    }

    /** Deletes and returns the transfer exactly as it was (for undo). */
    suspend fun delete(id: Long): Transfer? = db.withTransaction {
        val old = transfers.byId(id) ?: return@withTransaction null
        transfers.deleteById(id)
        old.toDomain()
    }

    /** Puts a deleted transfer back with its id. */
    suspend fun restore(t: Transfer): Boolean = runCatching { db.withTransaction { transfers.insert(t.toEntity()) } }.isSuccess

    private suspend fun build(id: Long, input: TransferInput, seq: Long, allowArchived: Set<Long> = emptySet()): TransferEntity? {
        if (input.fromAccount == input.toAccount || !input.fromAmount.isPositive) return null
        val from = accounts.byId(input.fromAccount)?.takeIf { it.archivedAt == 0L || it.id in allowArchived } ?: return null
        val to = accounts.byId(input.toAccount)?.takeIf { it.archivedAt == 0L || it.id in allowArchived } ?: return null
        val same = from.currency == to.currency
        val toAmount = if (same) input.fromAmount else input.toAmount
        if (!toAmount.isPositive) return null
        return TransferEntity(
            id = id, fromAccount = from.id, toAccount = to.id,
            fromAmountMinor = input.fromAmount.minor, toAmountMinor = toAmount.minor,
            rate = if (same) "1" else effectiveRate(input.fromAmount, toAmount).toPlainString(),
            date = normalizeDate(input.date) ?: todayIso(clock), note = input.note.trim(), seq = seq,
        )
    }

    companion object {
        /** The rate both amounts imply (to-units per from-unit), 10 significant digits. */
        fun effectiveRate(from: Money, to: Money): BigDecimal =
            BigDecimal.valueOf(to.minor).divide(BigDecimal.valueOf(from.minor), MathContext(10, RoundingMode.HALF_UP)).stripTrailingZeros()
    }
}
