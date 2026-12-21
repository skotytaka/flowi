package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.AccountEntity
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.DefaultAccount
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.TxnTagEntity
import app.flowi.data.db.toDomain
import app.flowi.data.db.toEntity
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.extras
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.RolloverMode
import java.time.Clock
import java.time.LocalDate

/** Name of the Unallocated row. Shown translated, never as this text. */
const val UNALLOCATED_NAME = "__unallocated__"

enum class SaveCategoryResult { SAVED, INVALID, DUPLICATE_NAME, OVER_PERCENT_CAP, NOT_FOUND }

/** What deleting a category did, so it can be undone. */
data class CategoryDeletion(
    val category: Category,
    val archived: Boolean,
    /** Its subcategories as they were (moved up, archived or deleted with it). */
    val children: List<Category> = emptyList(),
)

/** What happens to the subcategories of a deleted category. */
enum class ChildrenAction {
    /** They become categories of their own at 0 % until the user sets a rule. */
    MOVE_UP,
    /** They go with the parent. */
    TOGETHER,
}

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
    private val accounts get() = db.accountDao()
    private val transfers get() = db.transferDao()
    private val settingDao get() = db.settingDao()

    private val tagDao get() = db.tagDao()
    private val recurring get() = db.recurringDao()
    private val templates get() = db.templateDao()
    private val savedFilters get() = db.savedFilterDao()
    private val plan get() = db.planDao()

    fun observe(): Flow<BudgetData> =
        combine(
            combine(categories.observeAll(), txns.observeAll(), tagDao.observeTxnTags(), tagDao.observeAll()) { c, t, tt, tags ->
                BudgetData(c.map { it.toDomain() }, t.toDomain(tt), tags = tags.map { it.toDomain() })
            },
            combine(accounts.observeAll(), accounts.observeGroups(), transfers.observeAll()) { a, g, tr -> Triple(a, g, tr) },
            combine(plan.observeRollovers(), plan.observeDebts(), plan.observePayments()) { r, d, p -> r.map { it.toDomain() } to d.toDomain(p) },
        ) { d, (a, g, tr), (rollovers, debts) ->
            d.copy(
                accounts = a.map { it.toDomain() }, groups = g.map { it.toDomain() }, transfers = tr.map { it.toDomain() },
                rollovers = rollovers, debts = debts,
            )
        }

    suspend fun snapshot(): BudgetData = db.withTransaction {
        BudgetData(
            categories.all().map { it.toDomain() }, txns.all().toDomain(tagDao.txnTags()),
            accounts.all().map { it.toDomain() }, accounts.groups().map { it.toDomain() },
            transfers.all().map { it.toDomain() }, tagDao.all().map { it.toDomain() },
            plan.rollovers().map { it.toDomain() }, plan.debts().toDomain(plan.payments()),
        )
    }

    /**
     * Makes sure at least one active account exists (fresh install, or every
     * account archived): "Main" in the app language and the main currency.
     */
    suspend fun ensureDefaultAccount(): Long = db.withTransaction {
        accounts.firstActive()?.id ?: accounts.insert(
            AccountEntity(
                name = DefaultAccount.name(settingDao.get(SettingKeys.LANGUAGE)),
                currency = Currencies.normalize(settingDao.get(SettingKeys.CURRENCY)),
                sortOrder = accounts.maxSortOrder() + 1,
            )
        )
    }

    /**
     * The account a new entry goes to: [requested] if it is active, otherwise
     * the last used one, otherwise the first active account.
     * Runs inside a transaction.
     */
    private suspend fun accountFor(requested: Long?): Long {
        requested?.let { id -> accounts.byId(id)?.takeIf { it.archivedAt == 0L }?.let { return it.id } }
        settingDao.get(SettingKeys.LAST_ACCOUNT)?.toLongOrNull()?.let { id ->
            accounts.byId(id)?.takeIf { it.archivedAt == 0L }?.let { return it.id }
        }
        return ensureDefaultAccount()
    }

    /** The account the entry dialogs preselect. */
    suspend fun lastUsedAccount(): Long = db.withTransaction { accountFor(null) }

    private suspend fun rememberAccount(id: Long) = settingDao.put(SettingEntity(SettingKeys.LAST_ACCOUNT, id.toString()))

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
    suspend fun addIncome(source: String, amount: Money, date: String, accountId: Long? = null, extras: EntryExtras = EntryExtras()): Long? {
        if (!amount.isPositive) return null
        return db.withTransaction {
            val account = accountFor(accountId)
            rememberAccount(account)
            txns.insert(
                TxnEntity(
                    type = TxnType.INCOME.key, categoryId = null, source = source.trim().ifBlank { "N/A" },
                    amountMinor = amount.minor, description = "", date = dateOrToday(date),
                    seq = txns.maxSeq(TxnType.INCOME.key) + 1, accountId = account,
                    note = extras.note.trim(), place = extras.place.trim(), photoPath = extras.photoPath,
                )
            ).also { setTags(it, extras.tags) }
        }
    }

    /** Ignored (returns null) when the amount is not positive or the category does not exist. */
    suspend fun addExpense(
        categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null, extras: EntryExtras = EntryExtras(),
    ): Long? =
        addSplitExpense(listOf(categoryId to amount), description, date, splitGroup = "", accountId = accountId, extras = extras)?.firstOrNull()

    /** Replaces the tags of an entry; unknown ids are ignored. Runs inside a transaction. */
    private suspend fun setTags(txnId: Long, tags: List<Long>) {
        tagDao.clearTxnTags(txnId)
        tagDao.insertTxnTags(tags.distinct().filter { tagDao.byId(it) != null }.map { TxnTagEntity(txnId, it) })
    }

    /**
     * Several parts of one purchase, each in its own category, saved together.
     * All parts must be positive; returns the new ids, or null if nothing was saved.
     * Note, place and tags go on every part; a photo only on the first.
     */
    suspend fun addSplitExpense(
        parts: List<Pair<Long, Money>>,
        description: String,
        date: String,
        splitGroup: String = "s${clock.millis()}",
        accountId: Long? = null,
        extras: EntryExtras = EntryExtras(),
    ): List<Long>? {
        if (parts.isEmpty() || parts.any { !it.second.isPositive }) return null
        val day = dateOrToday(date)
        return db.withTransaction {
            if (parts.any { categories.byId(it.first) == null }) return@withTransaction null
            val account = accountFor(accountId)
            rememberAccount(account)
            var seq = txns.maxSeq(TxnType.EXPENSE.key)
            parts.mapIndexed { i, (cat, amount) ->
                txns.insert(
                    TxnEntity(
                        type = TxnType.EXPENSE.key, categoryId = cat, amountMinor = amount.minor,
                        description = description, date = day, splitGroup = splitGroup, seq = ++seq,
                        accountId = account, note = extras.note.trim(), place = extras.place.trim(),
                        photoPath = if (i == 0) extras.photoPath else "",
                    )
                ).also { setTags(it, extras.tags) }
            }
        }
    }

    /**
     * Saves checked entries together: all of them or none (null). With
     * [oneReceipt], expenses of the same day and account are marked as parts
     * of one purchase; the first entry gets the photo.
     */
    suspend fun addAll(entries: List<EntryDraft>, oneReceipt: Boolean, photoPath: String = ""): List<Long>? {
        if (entries.isEmpty() || entries.any { it.amount?.isPositive != true || (it.type == TxnType.EXPENSE && it.categoryId == null) }) return null
        val groups = if (!oneReceipt) emptyMap() else entries.filter { it.type == TxnType.EXPENSE }.groupBy { it.accountId to dateOrToday(it.date) }
            .filterValues { it.size > 1 }.keys.withIndex().associate { (i, k) -> k to "s${clock.millis() + i}" }
        return runCatching {
            db.withTransaction {
                entries.mapIndexed { i, e ->
                    val x = e.extras.copy(photoPath = if (i == 0) photoPath else "")
                    val id = if (e.type == TxnType.INCOME) addIncome(e.text, e.amount!!, e.date, e.accountId, x)
                    else addSplitExpense(listOf(e.categoryId!! to e.amount!!), e.text.trim(), e.date, groups[e.accountId to dateOrToday(e.date)] ?: "", e.accountId, x)?.firstOrNull()
                    id ?: error("entry ${i + 1} could not be saved")
                }
            }
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else null }
    }

    /**
     * A blank or unreadable date keeps the old one, [extras] = null keeps note,
     * tags, place and photo. Ignored when the amount is not positive.
     */
    suspend fun updateExpense(
        id: Long, categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null,
        extras: EntryExtras? = null,
    ): Boolean {
        if (!amount.isPositive) return false
        return db.withTransaction {
            val old = txns.byId(id) ?: return@withTransaction false
            if (old.type != TxnType.EXPENSE.key || categories.byId(categoryId) == null) return@withTransaction false
            txns.update(
                old.copy(
                    categoryId = categoryId, amountMinor = amount.minor, description = description,
                    date = normalizeDate(date) ?: old.date, accountId = movedTo(old.accountId, accountId),
                ).with(extras)
            )
            extras?.let { setTags(id, it.tags) }
            true
        }
    }

    private fun TxnEntity.with(x: EntryExtras?): TxnEntity =
        if (x == null) this else copy(note = x.note.trim(), place = x.place.trim(), photoPath = x.photoPath)

    /** An edited entry may move to another active account; anything else keeps the old one. */
    private suspend fun movedTo(old: Long, requested: Long?): Long =
        requested?.takeIf { it != old }?.let { id -> accounts.byId(id)?.takeIf { it.archivedAt == 0L }?.id } ?: old

    suspend fun updateIncome(id: Long, source: String, amount: Money, date: String, accountId: Long? = null, extras: EntryExtras? = null): Boolean {
        if (!amount.isPositive) return false
        return db.withTransaction {
            val old = txns.byId(id) ?: return@withTransaction false
            if (old.type != TxnType.INCOME.key) return@withTransaction false
            txns.update(
                old.copy(
                    source = source.trim().ifBlank { "N/A" }, amountMinor = amount.minor,
                    date = normalizeDate(date) ?: old.date, accountId = movedTo(old.accountId, accountId),
                ).with(extras)
            )
            extras?.let { setTags(id, it.tags) }
            true
        }
    }

    /** Deletes one entry and returns it exactly as it was (for undo), or null if it did not exist. */
    /** Removes [ids] together. False when one of them is already gone (nothing is removed then). */
    suspend fun deleteTxns(ids: List<Long>): Boolean = db.withTransaction {
        if (ids.any { txns.byId(it) == null }) return@withTransaction false
        ids.forEach { txns.deleteById(it) }
        true
    }

    suspend fun deleteTxn(id: Long): Txn? = db.withTransaction {
        val old = txns.byId(id) ?: return@withTransaction null
        val tags = tagDao.tagsOf(id).sorted()
        val links = recurring.occurrences().filter { it.txnId == id }
        txns.deleteById(id)
        old.toDomain(tags).also { deletedOccurrenceLinks[id] = links }
    }

    /** Occurrence rows that pointed at a deleted entry (relinked on undo). */
    private val deletedOccurrenceLinks = java.util.concurrent.ConcurrentHashMap<Long, List<app.flowi.data.db.RecurringOccurrenceEntity>>()

    /** Puts deleted entries back with their original ids, tags and recurring link. */
    suspend fun restoreTxns(rows: List<Txn>): Boolean = runCatching {
        db.withTransaction {
            txns.insertAll(rows.map { it.toEntity() })
            tagDao.insertTxnTags(rows.flatMap { t -> t.tags.filter { tagDao.byId(it) != null }.map { TxnTagEntity(t.id, it) } })
            rows.forEach { t ->
                deletedOccurrenceLinks.remove(t.id)?.forEach { o -> recurring.occurrence(o.id)?.let { recurring.updateOccurrence(it.copy(txnId = t.id)) } }
            }
        }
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
        parentId: Long? = null,
        /** null keeps the planning settings of an existing category. */
        planning: CategoryPlan? = null,
        /** An icon key, "" = by the name, null keeps the one it has. */
        icon: String? = null,
    ): SaveCategoryResult {
        val n = name.trim()
        if (n.isEmpty() || mode == CategoryMode.UNALLOCATED) return SaveCategoryResult.INVALID
        if (parentId != null) return saveChild(editId, n, parentId, icon)
        if (mode == CategoryMode.PERCENTAGE && valueBps <= 0) return SaveCategoryResult.INVALID
        if (mode.isFixed && !fixedAmount.isPositive) return SaveCategoryResult.INVALID
        return db.withTransaction {
            val all = categories.all().map { it.toDomain() }
            val existing = editId?.let { id -> all.firstOrNull { it.id == id } ?: return@withTransaction SaveCategoryResult.NOT_FOUND }
            if (existing != null && (existing.isArchived || existing.isUnallocated)) return@withTransaction SaveCategoryResult.NOT_FOUND
            if (all.any { it.isActive && it.id != editId && it.name.equals(n, ignoreCase = true) }) return@withTransaction SaveCategoryResult.DUPLICATE_NAME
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
                plan = checkedPlan(planning, existing, kind, all),
                icon = icon ?: existing?.icon.orEmpty(),
            ).toEntity()
            if (existing == null) categories.insert(row) else categories.update(row)
            SaveCategoryResult.SAVED
        }
    }

    /** Only settings that make sense; carrying starts with the budget month it was turned on in. */
    private suspend fun checkedPlan(wanted: CategoryPlan?, existing: Category?, kind: CategoryKind, all: List<Category>): CategoryPlan {
        val old = existing?.plan ?: CategoryPlan()
        var p = wanted ?: old
        val target = p.rolloverTarget?.takeIf { t -> t != existing?.id && all.any { it.id == t && it.isActive && it.kind == CategoryKind.SAVING } }
        if (p.rollover == RolloverMode.SAVE && target == null) p = p.copy(rollover = RolloverMode.CARRY)
        p = p.copy(rolloverTarget = target.takeIf { p.rollover == RolloverMode.SAVE })
        val on = p.rollover != RolloverMode.RESET
        p = p.copy(
            rolloverNegative = p.rolloverNegative && on,
            rolloverFrom = when {
                !on -> null
                old.rollover != RolloverMode.RESET && old.rolloverFrom != null -> old.rolloverFrom
                else -> budgetMonthRange(settingDao.get(SettingKeys.MONTH_RESET_DAY)?.toIntOrNull() ?: 1, LocalDate.now(clock)).first.toString()
            },
        )
        val goal = p.goalTarget?.takeIf { it.isPositive && kind == CategoryKind.SAVING }
        return p.copy(
            goalTarget = goal, goalDeadline = p.goalDeadline?.takeIf { goal != null }?.let { normalizeDate(it) },
            goalBefore = if (goal != null) p.goalBefore.coerceAtLeastZero() else Money.ZERO,
        )
    }

    /**
     * A subcategory: only a name and a parent, the money rule stays on the
     * parent. One level only, so a category with subcategories of its own
     * (archived ones too) cannot become one.
     */
    private suspend fun saveChild(editId: Long?, name: String, parentId: Long, icon: String?): SaveCategoryResult = db.withTransaction {
        val all = categories.all().map { it.toDomain() }
        val parent = all.firstOrNull { it.id == parentId && it.isActive } ?: return@withTransaction SaveCategoryResult.INVALID
        val existing = editId?.let { id -> all.firstOrNull { it.id == id } ?: return@withTransaction SaveCategoryResult.NOT_FOUND }
        if (existing != null && (existing.isArchived || existing.isUnallocated)) return@withTransaction SaveCategoryResult.NOT_FOUND
        if (editId == parentId || all.any { it.parentId != null && it.parentId == editId }) return@withTransaction SaveCategoryResult.INVALID
        if (all.any { it.isActive && it.id != editId && it.name.equals(name, ignoreCase = true) }) return@withTransaction SaveCategoryResult.DUPLICATE_NAME
        val row = Category(
            id = existing?.id ?: 0L, name = name, mode = CategoryMode.PERCENTAGE, kind = parent.kind,
            sortOrder = existing?.sortOrder ?: (categories.maxActiveSortOrder() + 1), parentId = parentId,
            icon = icon ?: existing?.icon.orEmpty(),
        ).toEntity()
        if (existing == null) categories.insert(row) else categories.update(row)
        SaveCategoryResult.SAVED
    }

    /**
     * A category that still has expenses is archived (hidden, but its expenses
     * stay in history and stats); an empty one is deleted. The Unallocated row
     * cannot be deleted. Returns what happened, for undo.
     */
    suspend fun deleteCategory(id: Long, children: ChildrenAction = ChildrenAction.TOGETHER): CategoryDeletion? = db.withTransaction {
        val row = categories.byId(id) ?: return@withTransaction null
        if (row.isUnallocated || row.archivedAt != 0L) return@withTransaction null
        val kids = categories.all().filter { it.parentId == id }
        // archived_at must be unique per name: use the clock, but never reuse a value
        var stamp = maxOf(clock.millis(), categories.maxArchivedAt() + 1)
        when (children) {
            // archived ones follow too: nothing may point at a deleted parent
            ChildrenAction.MOVE_UP -> kids.forEach { categories.update(it.copy(parentId = null)) }
            ChildrenAction.TOGETHER -> kids.forEach { k ->
                if (k.archivedAt == 0L) { if (inUse(k.id)) categories.update(k.copy(archivedAt = stamp++)) else categories.deleteById(k.id) }
            }
        }
        val archived = inUse(id) || categories.all().any { it.parentId == id }
        if (archived) categories.update(row.copy(archivedAt = stamp)) else categories.deleteById(id)
        CategoryDeletion(row.toDomain(), archived, kids.map { it.toDomain() })
    }

    private suspend fun inUse(id: Long) = txns.countInCategory(id) > 0 || recurring.rulesInCategory(id) > 0 ||
        plan.rolloversOf(id) > 0       // carried months would go with the row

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
            d.children.forEach { k ->
                val now = categories.byId(k.id)
                if (now == null) categories.insert(k.toEntity())
                else categories.update(now.copy(parentId = k.parentId, archivedAt = k.archivedAt))
            }
        }
    }.isSuccess

    // ── Selective delete (Settings → Data) ──

    /**
     * Count and total of [rows] per type; totals in the main currency (rate
     * of each entry's date). Entries without a rate are counted in
     * [DeletePreview.unconverted], not added as if 1:1.
     */
    private fun preview(data: BudgetData, rows: List<Txn>, converter: MoneyConverter, transferCount: Int = 0, categories: Int = 0, accountCount: Int = 0): DeletePreview {
        var unconverted = 0
        fun sum(type: TxnType): Pair<Int, Money> {
            val l = rows.filter { it.type == type }
            var total = 0L
            l.forEach { t ->
                val m = MainCurrency.amountOf(t, data, converter)
                if (m == null) unconverted++ else total = Math.addExact(total, m.minor)
            }
            return l.size to Money(total)
        }
        return DeletePreview(sum(TxnType.EXPENSE), sum(TxnType.INCOME), categories, transferCount, accountCount, unconverted)
    }

    /** Entries in an inclusive ISO date range. Null when the range is invalid. */
    suspend fun previewRange(from: String, to: String, converter: MoneyConverter): DeletePreview? {
        val f = normalizeDate(from) ?: return null
        val t = normalizeDate(to) ?: return null
        if (f > t) return null
        val data = snapshot()
        // same rule as the delete: readable dates inside the range
        val rows = data.txns.filter { it.date.length == 10 && it.date >= f && it.date <= t }
        return preview(data, rows, converter, transferCount = db.withTransaction { transfers.countInRange(f, t) })
    }

    /** Deletes every entry dated [from]..[to] (inclusive). Entries with unreadable dates are kept. */
    suspend fun deleteRange(from: String, to: String): Boolean {
        val f = normalizeDate(from) ?: return false
        val t = normalizeDate(to) ?: return false
        if (f > t) return false
        db.withTransaction { txns.deleteInRange(f, t); transfers.deleteInRange(f, t) }
        return true
    }

    suspend fun previewCategory(id: Long, converter: MoneyConverter): DeletePreview {
        val data = snapshot()
        val ids = data.categories.filter { it.id == id || it.parentId == id }.map { it.id }.toSet()
        return preview(data, data.txns.filter { it.isExpense && it.categoryId in ids }, converter)
    }

    /**
     * Deletes the expenses of the category and its subcategories and, if
     * [alsoCategory], the categories themselves (never the Unallocated row).
     * One that a recurring rule still uses is archived instead.
     */
    suspend fun deleteCategoryData(id: Long, alsoCategory: Boolean) = db.withTransaction {
        val row = categories.byId(id) ?: return@withTransaction
        val kids = categories.all().filter { it.parentId == id }
        (kids + row).forEach { txns.deleteInCategory(it.id) }
        if (!alsoCategory || row.isUnallocated) return@withTransaction
        var stamp = maxOf(clock.millis(), categories.maxArchivedAt() + 1)
        for (c in kids + row) {
            val keep = recurring.rulesInCategory(c.id) > 0 || categories.all().any { it.parentId == c.id }
            if (!keep) categories.deleteById(c.id)
            else if (c.archivedAt == 0L) categories.update(c.copy(archivedAt = stamp++))
        }
    }

    suspend fun previewAll(converter: MoneyConverter): DeletePreview {
        val data = snapshot()
        return preview(
            data, data.txns, converter, transferCount = data.transfers.size,
            categories = data.spendable.size, accountCount = data.accounts.size,
        )
    }

    /**
     * Removes every entry, transfer, category, account and account group,
     * recurring rule, favourite, tag, saved filter and debt.
     * The Unallocated row stays and one empty default account is created.
     * Settings (and exchange rates) are kept.
     */
    suspend fun deleteEverything() = db.withTransaction {
        plan.deleteAllDebts()               // repayments go with them; rollovers go with the categories
        recurring.deleteAllRules()
        templates.deleteAll()
        savedFilters.deleteAll()
        tagDao.deleteAll()
        transfers.deleteAll()
        txns.deleteAll()
        categories.deleteAllButUnallocated()
        accounts.deleteAll()
        accounts.deleteAllGroups()
        settingDao.remove(SettingKeys.LAST_ACCOUNT)
        if (categories.unallocated() == null) ensureUnallocated()
        ensureDefaultAccount()
    }

    /**
     * Drag and drop: save the user's order of the active categories. Ids not
     * in [orderedIds] keep their relative order after the listed ones.
     */
    suspend fun setCategoryOrder(orderedIds: List<Long>) = db.withTransaction {
        val active = categories.all().filter { !it.isUnallocated && it.archivedAt == 0L && it.parentId == null }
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
    val transfers: Int = 0,
    val accounts: Int = 0,
    /** Entries counted but not in the totals: no exchange rate for their currency. */
    val unconverted: Int = 0,
) {
    val isEmpty: Boolean get() = expenses.first == 0 && incomes.first == 0 && categories == 0 && transfers == 0
}
