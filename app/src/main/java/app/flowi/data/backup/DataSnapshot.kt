package app.flowi.data.backup

import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.TxnEntity
import app.flowi.domain.model.TxnType

/**
 * All user data as database rows with their ids, plus the data settings
 * (language, theme, currency, reset day, AI provider). Never contains secrets.
 * Used by imports (0.9.x and the new backup format) and exports.
 */
data class DataSnapshot(
    val categories: List<CategoryEntity>,
    val txns: List<TxnEntity>,
    val settings: Map<String, String>,
) {
    val incomeCount: Int get() = txns.count { it.type == TxnType.INCOME.key }
    val expenseCount: Int get() = txns.count { it.type == TxnType.EXPENSE.key }
    val incomeTotal: Long get() = txns.filter { it.type == TxnType.INCOME.key }.sumOf { it.amountMinor }
    val activeCategoryCount: Int get() = categories.count { !it.isUnallocated && it.archivedAt == 0L }
    val activePercentBps: Int get() = categories.filter { !it.isUnallocated && it.archivedAt == 0L }.sumOf { it.valueBps ?: 0 }

    /** Expense total per category id (only categories that have expenses). */
    fun expenseTotalsByCategory(): Map<Long, Long> =
        txns.filter { it.type == TxnType.EXPENSE.key }
            .groupBy { it.categoryId ?: 0L }
            .mapValues { (_, l) -> l.sumOf { it.amountMinor } }

    /**
     * Structural checks before anything is written. Throws
     * [IllegalArgumentException] describing the first problem found.
     */
    fun validate() {
        require(categories.count { it.isUnallocated } == 1) { "expected exactly one Unallocated category" }
        val ids = categories.map { it.id }
        require(ids.all { it > 0 } && ids.toSet().size == ids.size) { "duplicate or missing category ids" }
        val txnIds = txns.map { it.id }
        require(txnIds.all { it > 0 } && txnIds.toSet().size == txnIds.size) { "duplicate or missing entry ids" }
        val active = categories.filter { it.archivedAt == 0L }.map { it.name }
        require(active.toSet().size == active.size) { "two active categories share a name" }
        val idSet = ids.toSet()
        txns.forEach { t ->
            require(t.type == TxnType.EXPENSE.key || t.type == TxnType.INCOME.key) { "unknown entry type ${t.type}" }
            if (t.type == TxnType.EXPENSE.key) {
                require(t.categoryId != null && t.categoryId in idSet) { "expense ${t.id} has no valid category" }
            } else {
                require(t.categoryId == null) { "income ${t.id} has a category" }
            }
        }
    }
}
