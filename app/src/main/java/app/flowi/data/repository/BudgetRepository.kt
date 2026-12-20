package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.toDomain
import app.flowi.data.db.toEntity
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Clock

/** Name of the Unallocated row. Shown translated, never as this text. */
const val UNALLOCATED_NAME = "__unallocated__"

enum class SaveCategoryResult { SAVED, INVALID, DUPLICATE_NAME, OVER_PERCENT_CAP, NOT_FOUND }

/** What deleting a category did, so it can be undone. */
data class CategoryDeletion(val category: Category, val archived: Boolean)

/**
 * Categories and entries. Every change is one targeted write by id; the
 * screens observe [observe] and recompute totals from the entries.
 */
class BudgetRepository(
    private val db: FlowiDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val categories get() = db.categoryDao()
    private val txns get() = db.txnDao()

    fun observe(): Flow<BudgetData> =
        combine(categories.observeAll(), txns.observeAll()) { c, t ->
            BudgetData(c.map { it.toDomain() }, t.map { it.toDomain() })
        }

    suspend fun snapshot(): BudgetData = db.withTransaction {
        BudgetData(categories.all().map { it.toDomain() }, txns.all().map { it.toDomain() })
    }

    /** Makes sure the Unallocated row exists (fresh install). */
    suspend fun ensureUnallocated(): Long = db.withTransaction {
        categories.unallocated()?.id ?: categories.insert(
            CategoryEntity(
                name = UNALLOCATED_NAME, mode = CategoryMode.UNALLOCATED.key,
                sortOrder = Int.MAX_VALUE, isUnallocated = true,
            )
        )
    }

    // ── Entries ──

    private fun dateOrToday(date: String) = normalizeDate(date) ?: todayIso(clock)

    /** Ignored (returns null) when the amount is not positive. Empty date = today. */
    suspend fun addIncome(source: String, amount: Money, date: String): Long? {
        if (!amount.isPositive) return null
        return db.withTransaction {
            txns.insert(
                TxnEntity(
                    type = TxnType.INCOME.key, categoryId = null, source = source.trim().ifBlank { "N/A" },
                    amountMinor = amount.minor, description = "", date = dateOrToday(date),
                    seq = txns.maxSeq(TxnType.INCOME.key) + 1,
                )
            )
        }
    }

    /** Ignored (returns null) when the amount is not positive or the category does not exist. */
    suspend fun addExpense(categoryId: Long, amount: Money, description: String, date: String): Long? =
        addSplitExpense(listOf(categoryId to amount), description, date, splitGroup = "")?.firstOrNull()

    /**
     * Several parts of one purchase, each in its own category, saved together.
     * All parts must be positive; returns the new ids, or null if nothing was saved.
     */
    suspend fun addSplitExpense(
        parts: List<Pair<Long, Money>>,
        description: String,
        date: String,
        splitGroup: String = "s${clock.millis()}",
    ): List<Long>? {
        if (parts.isEmpty() || parts.any { !it.second.isPositive }) return null
        val day = dateOrToday(date)
        return db.withTransaction {
            if (parts.any { categories.byId(it.first) == null }) return@withTransaction null
            var seq = txns.maxSeq(TxnType.EXPENSE.key)
            parts.map { (cat, amount) ->
                txns.insert(
                    TxnEntity(
                        type = TxnType.EXPENSE.key, categoryId = cat, amountMinor = amount.minor,
                        description = description, date = day, splitGroup = splitGroup, seq = ++seq,
                    )
                )
            }
        }
    }

    /** A blank or unreadable date keeps the old one. Ignored when the amount is not positive. */
    suspend fun updateExpense(id: Long, categoryId: Long, amount: Money, description: String, date: String): Boolean {
        if (!amount.isPositive) return false
        return db.withTransaction {
            val old = txns.byId(id) ?: return@withTransaction false
            if (old.type != TxnType.EXPENSE.key || categories.byId(categoryId) == null) return@withTransaction false
            txns.update(
                old.copy(
                    categoryId = categoryId, amountMinor = amount.minor, description = description,
                    date = normalizeDate(date) ?: old.date,
                )
            )
            true
        }
    }

    suspend fun updateIncome(id: Long, source: String, amount: Money, date: String): Boolean {
        if (!amount.isPositive) return false
        return db.withTransaction {
            val old = txns.byId(id) ?: return@withTransaction false
            if (old.type != TxnType.INCOME.key) return@withTransaction false
            txns.update(
                old.copy(
                    source = source.trim().ifBlank { "N/A" }, amountMinor = amount.minor,
                    date = normalizeDate(date) ?: old.date,
                )
            )
            true
        }
    }

    /** Deletes one entry and returns it exactly as it was (for undo), or null if it did not exist. */
    suspend fun deleteTxn(id: Long): Txn? = db.withTransaction {
        val old = txns.byId(id) ?: return@withTransaction null
        txns.deleteById(id)
        old.toDomain()
    }

    /** Puts deleted entries back with their original ids. */
    suspend fun restoreTxns(rows: List<Txn>): Boolean = runCatching {
        db.withTransaction { txns.insertAll(rows.map { it.toEntity() }) }
    }.isSuccess

    // ── Categories ──

    /**
     * Create ([editId] = null) or update a category. Names are trimmed and must
     * be unique among active categories. Percentages may not exceed 100 % in
     * total. Renaming keeps the id, so every expense stays with the category.
     */
    suspend fun saveCategory(
        editId: Long?,
        name: String,
        mode: CategoryMode,
        valueBps: Int,
        fixedAmount: Money,
        overdraft: Boolean,
        kind: CategoryKind,
    ): SaveCategoryResult {
        val n = name.trim()
        if (n.isEmpty() || mode == CategoryMode.UNALLOCATED) return SaveCategoryResult.INVALID
        if (mode == CategoryMode.PERCENTAGE && valueBps <= 0) return SaveCategoryResult.INVALID
        if (mode.isFixed && !fixedAmount.isPositive) return SaveCategoryResult.INVALID
        return db.withTransaction {
            val all = categories.all().map { it.toDomain() }
            val existing = editId?.let { id -> all.firstOrNull { it.id == id } ?: return@withTransaction SaveCategoryResult.NOT_FOUND }
            if (existing != null && !existing.isActive) return@withTransaction SaveCategoryResult.NOT_FOUND
            val clash = categories.activeByName(n)
            if (clash != null && clash.id != editId) return@withTransaction SaveCategoryResult.DUPLICATE_NAME
            if (mode == CategoryMode.PERCENTAGE && !BudgetCalculator.fitsPercentCap(all, editId, valueBps)) {
                return@withTransaction SaveCategoryResult.OVER_PERCENT_CAP
            }
            val row = Category(
                id = existing?.id ?: 0L,
                name = n, mode = mode,
                valueBps = if (mode == CategoryMode.PERCENTAGE) valueBps else 0,
                fixedAmount = if (mode.isFixed) fixedAmount else Money.ZERO,
                overdraft = overdraft, kind = kind,
                sortOrder = existing?.sortOrder ?: (categories.maxActiveSortOrder() + 1),
            ).toEntity()
            if (existing == null) categories.insert(row) else categories.update(row)
            SaveCategoryResult.SAVED
        }
    }

    /**
     * A category that still has expenses is archived (hidden, but its expenses
     * stay in history and stats); an empty one is deleted. The Unallocated row
     * cannot be deleted. Returns what happened, for undo.
     */
    suspend fun deleteCategory(id: Long): CategoryDeletion? = db.withTransaction {
        val row = categories.byId(id) ?: return@withTransaction null
        if (row.isUnallocated || row.archivedAt != 0L) return@withTransaction null
        if (txns.countInCategory(id) > 0) {
            // archived_at must be unique per name: use the clock, but never reuse a value
            val stamp = maxOf(clock.millis(), categories.maxArchivedAt() + 1)
            categories.update(row.copy(archivedAt = stamp))
            CategoryDeletion(row.toDomain(), archived = true)
        } else {
            categories.deleteById(id)
            CategoryDeletion(row.toDomain(), archived = false)
        }
    }

    /**
     * Undo [deleteCategory]. Fails (false) if an active category with the same
     * name was created in the meantime.
     */
    suspend fun undoDeleteCategory(d: CategoryDeletion): Boolean = runCatching {
        db.withTransaction {
            if (d.archived) {
                val row = categories.byId(d.category.id) ?: error("archived row is gone")
                categories.update(row.copy(archivedAt = 0L))
            } else {
                categories.insert(d.category.toEntity())
            }
        }
    }.isSuccess

    // ── Selective delete (Settings → Data) ──

    /** Entries in an inclusive ISO date range. Null when the range is invalid. */
    suspend fun previewRange(from: String, to: String): DeletePreview? {
        val f = normalizeDate(from) ?: return null
        val t = normalizeDate(to) ?: return null
        if (f > t) return null
        return db.withTransaction {
            DeletePreview(
                expenses = txns.countSumInRange(TxnType.EXPENSE.key, f, t).let { it.count to Money(it.total) },
                incomes = txns.countSumInRange(TxnType.INCOME.key, f, t).let { it.count to Money(it.total) },
            )
        }
    }

    /** Deletes every entry dated [from]..[to] (inclusive). Entries with unreadable dates are kept. */
    suspend fun deleteRange(from: String, to: String): Boolean {
        val f = normalizeDate(from) ?: return false
        val t = normalizeDate(to) ?: return false
        if (f > t) return false
        db.withTransaction { txns.deleteInRange(f, t) }
        return true
    }

    suspend fun previewCategory(id: Long): DeletePreview = db.withTransaction {
        DeletePreview(
            expenses = txns.countSumInCategory(TxnType.EXPENSE.key, id).let { it.count to Money(it.total) },
            incomes = 0 to Money.ZERO,
        )
    }

    /**
     * Deletes the category's expenses and, if [alsoCategory], the category
     * itself (never the Unallocated row).
     */
    suspend fun deleteCategoryData(id: Long, alsoCategory: Boolean) = db.withTransaction {
        val row = categories.byId(id) ?: return@withTransaction
        txns.deleteInCategory(id)
        if (alsoCategory && !row.isUnallocated) categories.deleteById(id)
    }

    suspend fun previewAll(): DeletePreview = db.withTransaction {
        DeletePreview(
            expenses = txns.countSum(TxnType.EXPENSE.key).let { it.count to Money(it.total) },
            incomes = txns.countSum(TxnType.INCOME.key).let { it.count to Money(it.total) },
            categories = categories.countActive(),
        )
    }

    /** Removes every entry and category (the Unallocated row stays). Settings are kept. */
    suspend fun deleteEverything() = db.withTransaction {
        txns.deleteAll()
        categories.deleteAllButUnallocated()
        if (categories.unallocated() == null) ensureUnallocated()
    }

    /**
     * Drag and drop: save the user's order of the active categories. Ids not
     * in [orderedIds] keep their relative order after the listed ones.
     */
    suspend fun setCategoryOrder(orderedIds: List<Long>) = db.withTransaction {
        val active = categories.all().filter { !it.isUnallocated && it.archivedAt == 0L }
            .sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val pos = orderedIds.withIndex().associate { (i, id) -> id to i }
        val sorted = active.sortedWith(compareBy { pos[it.id] ?: (orderedIds.size + active.indexOf(it)) })
        categories.updateAll(sorted.mapIndexedNotNull { i, c -> if (c.sortOrder != i) c.copy(sortOrder = i) else null })
    }
}

/** What a selective delete would remove: count and total per type. */
data class DeletePreview(
    val expenses: Pair<Int, Money>,
    val incomes: Pair<Int, Money>,
    val categories: Int = 0,
) {
    val isEmpty: Boolean get() = expenses.first == 0 && incomes.first == 0 && categories == 0
}
