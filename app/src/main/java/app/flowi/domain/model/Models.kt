package app.flowi.domain.model

/** How a category gets its money. Stored as text in the database. */
enum class CategoryMode(val key: String) {
    PERCENTAGE("percentage"),
    MONTHLY("monthly"),
    ANNUAL("annual"),
    /** Only the Unallocated row. */
    UNALLOCATED("unallocated");

    val isFixed: Boolean get() = this == MONTHLY || this == ANNUAL

    companion object {
        fun of(key: String): CategoryMode = entries.firstOrNull { it.key == key } ?: PERCENTAGE
    }
}

enum class CategoryKind(val key: String) {
    SPENDING("spending"),
    /** Money deliberately set aside (funds, investments). */
    SAVING("saving");

    companion object {
        fun of(key: String): CategoryKind = if (key == SAVING.key) SAVING else SPENDING
    }
}

enum class TxnType(val key: String) {
    EXPENSE("EXPENSE"),
    INCOME("INCOME");

    companion object {
        fun of(key: String): TxnType = if (key == INCOME.key) INCOME else EXPENSE
    }
}

/**
 * A budget category.
 *
 * Percentage categories carry [valueBps]; monthly and annual ones carry
 * [fixedAmount]. Exactly one category is [isUnallocated]. Archived categories
 * ([isArchived]) are hidden from the budget but keep their expenses.
 */
data class Category(
    val id: Long,
    val name: String,
    val mode: CategoryMode,
    val valueBps: Int = 0,
    val fixedAmount: Money = Money.ZERO,
    val overdraft: Boolean = false,
    val kind: CategoryKind = CategoryKind.SPENDING,
    val sortOrder: Int = 0,
    val isUnallocated: Boolean = false,
    val archivedAt: Long = 0L,
) {
    val isArchived: Boolean get() = archivedAt != 0L
    val isActive: Boolean get() = !isArchived && !isUnallocated
}

/** An income or an expense. Expenses always have a category; incomes have a source. */
data class Txn(
    val id: Long,
    val type: TxnType,
    val categoryId: Long?,
    val source: String,
    val amount: Money,
    val description: String,
    /** ISO yyyy-MM-dd; a date that could not be read in an old backup is kept verbatim. */
    val date: String,
    val splitGroup: String = "",
    val seq: Long = 0,
) {
    val isExpense: Boolean get() = type == TxnType.EXPENSE
    val isIncome: Boolean get() = type == TxnType.INCOME
}

/** User settings that shape what the screens show. */
data class AppSettings(
    val language: String = "en",
    val theme: String = "matcha",
    val currency: String = "Dollar",
    val monthResetDay: Int = 1,
    val aiProvider: String = "gemini",
    /** Every amount is shown as •••• until turned off again. */
    val hideAmounts: Boolean = false,
)

/** Everything the budget screens need, as one consistent snapshot. */
data class BudgetData(
    val categories: List<Category> = emptyList(),
    val txns: List<Txn> = emptyList(),
) {
    val unallocated: Category? get() = categories.firstOrNull { it.isUnallocated }
    /** Active categories in the user's order. */
    val active: List<Category> get() = categories.filter { it.isActive }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    val expenses: List<Txn> get() = txns.filter { it.isExpense }
    val incomes: List<Txn> get() = txns.filter { it.isIncome }
    fun category(id: Long?): Category? = id?.let { i -> categories.firstOrNull { it.id == i } }
}
