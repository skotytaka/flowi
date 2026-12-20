package app.flowi.data.legacy

import app.flowi.data.backup.DataSnapshot
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TxnEntity
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.TxnType

/** Name of the Unallocated pseudo-category in the 0.9.7 model. */
const val LEGACY_UNALLOCATED = "__unallocated__"

/**
 * Everything that will be written to the database, before ids exist.
 * Categories are referenced by their index in [categories].
 *
 * Built by a pure function from a 0.9.x data file, so the same code path
 * serves the one-time jb_v3 migration and importing a 0.9.x backup file.
 */
data class StoragePlan(
    val categories: List<PlannedCategory>,
    val txns: List<PlannedTxn>,
    val settings: Map<String, String>,
) {
    val incomeCount: Int get() = txns.count { it.type == TxnType.INCOME.key }
    val expenseCount: Int get() = txns.count { it.type == TxnType.EXPENSE.key }
    val incomeTotal: Long get() = txns.filter { it.type == TxnType.INCOME.key }.sumOf { it.amountMinor }
    val activeCategoryCount: Int get() = categories.count { !it.isUnallocated && it.archivedAt == 0L }

    /** Expected expense total per planned category index (only non-empty ones). */
    fun expenseTotalsByCategory(): Map<Int, Long> =
        txns.filter { it.type == TxnType.EXPENSE.key }
            .groupBy { it.categoryIndex!! }
            .mapValues { (_, l) -> l.sumOf { it.amountMinor } }

    /**
     * Rows with ids: categories get 1..n in plan order, entries 1..m.
     * The API key is not part of the snapshot; it is stored encrypted separately.
     */
    fun toSnapshot(): DataSnapshot {
        val cats = categories.mapIndexed { i, c ->
            CategoryEntity(
                id = i + 1L, name = c.name, mode = c.mode, valueBps = c.valueBps, valueMinor = c.valueMinor,
                overdraft = c.overdraft, kind = c.kind, sortOrder = c.sortOrder,
                isUnallocated = c.isUnallocated, archivedAt = c.archivedAt,
            )
        }
        val rows = txns.mapIndexed { i, t ->
            TxnEntity(
                id = i + 1L, type = t.type, categoryId = t.categoryIndex?.let { it + 1L }, source = t.source,
                amountMinor = t.amountMinor, description = t.description, date = t.date,
                splitGroup = t.splitGroup, seq = t.seq, accountId = DataSnapshot.DEFAULT_ACCOUNT_ID,
            )
        }
        return DataSnapshot(cats, rows, settings.filterKeys { it in SettingKeys.DATA_KEYS }).withDefaultAccount()
    }

    /** The API key found in the file, or "" when it has none. */
    val apiKey: String get() = settings[SettingKeys.AI_API_KEY].orEmpty()
}

data class PlannedCategory(
    val name: String,
    val mode: String,
    val valueBps: Int?,
    val valueMinor: Long?,
    val overdraft: Boolean,
    val kind: String,
    val sortOrder: Int,
    val isUnallocated: Boolean,
    val archivedAt: Long,
)

data class PlannedTxn(
    val type: String,
    val categoryIndex: Int?,
    val source: String,
    val amountMinor: Long,
    val description: String,
    val date: String,
    val splitGroup: String,
    val seq: Long,
)

/** Thrown when legacy data contains something that cannot be stored safely (e.g. NaN). */
class LegacyDataException(message: String) : IllegalArgumentException(message)

object StoragePlanner {

    /**
     * Turn a 0.9.x data file into rows.
     *
     * - Active categories keep the user's order.
     * - The Unallocated bucket always gets a real row (flagged), even if unused.
     * - Expenses whose category no longer exists (deleted in 0.9.7) go to an
     *   archived category of the same name, one per distinct name.
     * - Amounts become cents (HALF_UP), percents become basis points.
     */
    fun plan(state: LegacyData): StoragePlan {
        val categories = mutableListOf<PlannedCategory>()
        val indexByName = HashMap<String, Int>()

        state.orderedCategoryNames().forEachIndexed { order, name ->
            val c = state.categories[name] ?: return@forEachIndexed
            val isPercent = c.mode == CategoryMode.PERCENTAGE.key
            val isFixed = c.mode == CategoryMode.MONTHLY.key || c.mode == CategoryMode.ANNUAL.key
            categories += PlannedCategory(
                name = name,
                // Any unknown mode from a damaged file is treated as percentage
                // with value 0, which allocates nothing (as 0.9.7 effectively did).
                mode = if (isPercent || isFixed) c.mode else CategoryMode.PERCENTAGE.key,
                valueBps = if (isPercent) bps(c.value, name) else if (isFixed) null else 0,
                valueMinor = if (isFixed) minor(c.value, "category $name") else null,
                overdraft = c.overdraft,
                kind = CategoryKind.of(c.kind).key,
                sortOrder = order,
                isUnallocated = false,
                archivedAt = 0L,
            )
            indexByName[name] = categories.lastIndex
        }

        val unalloc = state.categories[LEGACY_UNALLOCATED]
        categories += PlannedCategory(
            name = LEGACY_UNALLOCATED,
            mode = CategoryMode.UNALLOCATED.key,
            valueBps = null,
            valueMinor = null,
            overdraft = unalloc?.overdraft ?: false,
            kind = CategoryKind.SPENDING.key,
            sortOrder = Int.MAX_VALUE,
            isUnallocated = true,
            archivedAt = 0L,
        )
        indexByName[LEGACY_UNALLOCATED] = categories.lastIndex

        // Orphaned expenses → archived categories (distinct archived_at per row)
        var archiveSeq = 0L
        state.expenses.map { it.category }.distinct().forEach { name ->
            if (name !in indexByName) {
                archiveSeq += 1
                categories += PlannedCategory(
                    name = name,
                    mode = CategoryMode.PERCENTAGE.key,
                    valueBps = 0,
                    valueMinor = null,
                    overdraft = false,
                    kind = guessKind(name),
                    sortOrder = Int.MAX_VALUE - 1,
                    isUnallocated = false,
                    archivedAt = archiveSeq,
                )
                indexByName[name] = categories.lastIndex
            }
        }

        val txns = ArrayList<PlannedTxn>(state.expenses.size + state.incomes.size)
        state.expenses.forEachIndexed { i, e ->
            txns += PlannedTxn(
                type = TxnType.EXPENSE.key,
                categoryIndex = indexByName.getValue(e.category),
                source = "",
                amountMinor = minor(e.amount, "expense #${i + 1}"),
                description = e.description,
                date = normalizeDate(e.date) ?: e.date,
                splitGroup = e.splitId,
                seq = i.toLong(),
            )
        }
        state.incomes.forEachIndexed { i, inc ->
            txns += PlannedTxn(
                type = TxnType.INCOME.key,
                categoryIndex = null,
                source = inc.source,
                amountMinor = minor(inc.amount, "income #${i + 1}"),
                description = "",
                date = normalizeDate(inc.date) ?: inc.date,
                splitGroup = "",
                seq = i.toLong(),
            )
        }

        val settings = linkedMapOf(
            SettingKeys.LANGUAGE to state.language,
            SettingKeys.THEME to state.themeName,
            SettingKeys.CURRENCY to state.currency,
            SettingKeys.MONTH_RESET_DAY to state.monthResetDay.toString(),
            SettingKeys.AI_PROVIDER to state.aiProvider,
            SettingKeys.AI_API_KEY to state.aiApiKey,
        )
        return StoragePlan(categories, txns, settings)
    }

    private fun minor(v: Double, what: String): Long =
        if (v.isFinite()) MoneyMath.toMinor(v) else throw LegacyDataException("Invalid amount in $what: $v")

    private fun bps(v: Double, name: String): Int =
        if (v.isFinite()) MoneyMath.toBps(v) else throw LegacyDataException("Invalid percent in category $name: $v")
}
