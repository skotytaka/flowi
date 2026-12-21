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
    /** Set on a subcategory: it has no rule of its own and counts toward this parent's budget. */
    val parentId: Long? = null,
    /** What happens to money left over, and the savings goal. */
    val plan: app.flowi.domain.plan.CategoryPlan = app.flowi.domain.plan.CategoryPlan(),
    /** A key of the icon set, or empty: chosen by the name (see [IconGuess]). */
    val icon: String = "",
) {
    val isArchived: Boolean get() = archivedAt != 0L
    /** A budget category of its own: not archived, not Unallocated, not a subcategory. */
    val isActive: Boolean get() = !isArchived && !isUnallocated && parentId == null
    val isChild: Boolean get() = parentId != null
}

/** A free label on entries, recurring rules and favourites. */
data class Tag(val id: Long, val name: String)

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
    /** The account; [amount] is in that account's currency. */
    val accountId: Long = 0,
    val note: String = "",
    /** File name in app-private storage, "" = no photo. */
    val photoPath: String = "",
    val place: String = "",
    /** Tag ids. */
    val tags: List<Long> = emptyList(),
) {
    val isExpense: Boolean get() = type == TxnType.EXPENSE
    val isIncome: Boolean get() = type == TxnType.INCOME
}

/** User settings that shape what the screens show. */
data class AppSettings(
    val language: String = "en",
    val theme: String = "matcha",
    /** Main currency (ISO code): totals, budgets and stats are shown in it. */
    val currency: String = "USD",
    val monthResetDay: Int = 1,
    val aiProvider: String = "gemini",
    /** Every amount is shown as •••• until turned off again. */
    val hideAmounts: Boolean = false,
    val homeLayout: HomeLayout = HomeLayout(),
)

/** Where money is kept. Amounts are in [currency]. */
data class Account(
    val id: Long,
    val name: String,
    val icon: String = "",
    val color: Int = 0,
    val currency: String,
    val startingBalance: Money = Money.ZERO,
    val includeInTotal: Boolean = true,
    val groupId: Long? = null,
    val sortOrder: Int = 0,
    val archivedAt: Long = 0L,
) {
    val isArchived: Boolean get() = archivedAt != 0L
}

data class AccountGroup(val id: Long, val name: String, val sortOrder: Int = 0, val collapsed: Boolean = false)

/** Money moved between two accounts; [rate] = to-units per from-unit. */
data class Transfer(
    val id: Long,
    val fromAccountId: Long,
    val toAccountId: Long,
    val fromAmount: Money,
    val toAmount: Money,
    val rate: java.math.BigDecimal,
    val date: String,
    val note: String = "",
    val seq: Long = 0,
)

/** Everything the budget screens need, as one consistent snapshot. */
data class BudgetData(
    val categories: List<Category> = emptyList(),
    val txns: List<Txn> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val groups: List<AccountGroup> = emptyList(),
    val transfers: List<Transfer> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val rollovers: List<app.flowi.domain.plan.Rollover> = emptyList(),
    val debts: List<app.flowi.domain.plan.Debt> = emptyList(),
) {
    fun tag(id: Long): Tag? = tags.firstOrNull { it.id == id }

    /** Active accounts in the user's order. */
    val activeAccounts: List<Account> get() = accounts.filter { !it.isArchived }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    fun account(id: Long?): Account? = id?.let { i -> accounts.firstOrNull { it.id == i } }

    /** Balance of [account] in its own currency: start + incomes - expenses + transfers in - out + borrowed - lent +/- repayments. */
    fun balance(account: Account): Money {
        var m = account.startingBalance.minor
        txns.forEach { t -> if (t.accountId == account.id) m = if (t.isIncome) Math.addExact(m, t.amount.minor) else Math.subtractExact(m, t.amount.minor) }
        transfers.forEach { tr ->
            if (tr.toAccountId == account.id) m = Math.addExact(m, tr.toAmount.minor)
            if (tr.fromAccountId == account.id) m = Math.subtractExact(m, tr.fromAmount.minor)
        }
        debts.forEach { m = Math.addExact(m, it.effectOn(account.id)) }
        return Money(m)
    }

    val unallocated: Category? get() = categories.firstOrNull { it.isUnallocated }
    /** Active top-level categories in the user's order. */
    val active: List<Category> get() = categories.filter { it.isActive }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    val expenses: List<Txn> get() = txns.filter { it.isExpense }
    val incomes: List<Txn> get() = txns.filter { it.isIncome }
    fun category(id: Long?): Category? = id?.let { i -> categories.firstOrNull { it.id == i } }

    /** Active subcategories of [parentId]. */
    fun children(parentId: Long): List<Category> =
        categories.filter { it.parentId == parentId && !it.isArchived }.sortedWith(compareBy({ it.sortOrder }, { it.id }))

    /** Every category an entry can go to, each parent followed by its subcategories (without Unallocated). */
    val spendable: List<Category> get() = active.flatMap { listOf(it) + children(it.id) }

    /** The category whose budget [id] spends from: the parent of a subcategory, otherwise itself. */
    fun budgetCategory(id: Long?): Category? = category(id)?.let { c -> c.parentId?.let { category(it) } ?: c }
}

/**
 * What an entry dialog saves: a new income or expense, possibly prefilled
 * from a favourite or a recurring rule. Amount is in the account's currency.
 */
data class EntryDraft(
    val type: TxnType = TxnType.EXPENSE,
    val amount: Money? = null,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    /** Expense description or income source. */
    val text: String = "",
    /** ISO date; "" = today. */
    val date: String = "",
    val note: String = "",
    val tags: List<Long> = emptyList(),
    val place: String = "",
    /** File name of a photo already in app storage, "" = none. */
    val photoPath: String = "",
)

/** A repeating income or expense, as the screens see it. */
data class RecurringRule(
    val id: Long,
    val type: TxnType,
    val amount: Money,
    val accountId: Long,
    val categoryId: Long?,
    val source: String,
    val description: String,
    val note: String,
    val schedule: app.flowi.domain.recurring.Schedule,
    val mode: app.flowi.domain.recurring.RuleMode,
    val generatedUntil: String?,
    val paused: Boolean,
    val tags: List<Long> = emptyList(),
) {
    val text: String get() = if (type == TxnType.INCOME) source else description
}

/** A recurring date waiting in the inbox (rule in "ask me" mode, or something it needs was archived). */
data class PendingOccurrence(val id: Long, val date: String, val rule: RecurringRule)

/** The optional parts of an entry, shared by every add and edit dialog. */
data class EntryExtras(
    val note: String = "",
    val tags: List<Long> = emptyList(),
    val place: String = "",
    /** File name of a photo in app storage, "" = none. */
    val photoPath: String = "",
)

val Txn.extras: EntryExtras get() = EntryExtras(note, tags, place, photoPath)
val EntryDraft.extras: EntryExtras get() = EntryExtras(note, tags, place, photoPath)
fun EntryDraft.with(x: EntryExtras): EntryDraft = copy(note = x.note, tags = x.tags, place = x.place, photoPath = x.photoPath)

/** A quick-add favourite. Without an amount (or a category for an expense) it opens the filled-in dialog. */
data class QuickTemplate(
    val id: Long,
    val type: TxnType,
    val amount: Money?,
    val categoryId: Long?,
    val accountId: Long?,
    /** Expense description or income source. */
    val text: String,
    val tags: List<Long> = emptyList(),
) {
    fun toDraft() = EntryDraft(type = type, amount = amount, categoryId = categoryId, accountId = accountId, text = text, tags = tags)
}
