package app.flowi.data.backup

import app.flowi.data.db.AccountEntity
import app.flowi.data.db.AccountGroupEntity
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.DefaultAccount
import app.flowi.data.db.FxRateEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TransferEntity
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.QuickTemplateEntity
import app.flowi.data.db.RecurringOccurrenceEntity
import app.flowi.data.db.RecurringRuleEntity
import app.flowi.data.db.RuleTagEntity
import app.flowi.data.db.SavedFilterEntity
import app.flowi.data.db.DebtEntity
import app.flowi.data.db.DebtPaymentEntity
import app.flowi.data.db.RolloverEntity
import app.flowi.data.db.toDomain
import app.flowi.data.db.TagEntity
import app.flowi.data.db.TemplateTagEntity
import app.flowi.data.db.TxnTagEntity
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.Money
import app.flowi.domain.model.TxnType

/**
 * All user data as database rows with their ids, plus the data settings
 * (language, theme, main currency, reset day, AI provider) and the manual
 * exchange rates. Never contains secrets or downloaded rates.
 * Used by imports (0.9.x and every backup format) and exports.
 */
data class DataSnapshot(
    val categories: List<CategoryEntity>,
    val txns: List<TxnEntity>,
    val settings: Map<String, String>,
    val accounts: List<AccountEntity> = emptyList(),
    val groups: List<AccountGroupEntity> = emptyList(),
    val transfers: List<TransferEntity> = emptyList(),
    val manualRates: List<FxRateEntity> = emptyList(),
    val tags: List<TagEntity> = emptyList(),
    val txnTags: List<TxnTagEntity> = emptyList(),
    val rules: List<RecurringRuleEntity> = emptyList(),
    val ruleTags: List<RuleTagEntity> = emptyList(),
    val occurrences: List<RecurringOccurrenceEntity> = emptyList(),
    val templates: List<QuickTemplateEntity> = emptyList(),
    val templateTags: List<TemplateTagEntity> = emptyList(),
    val savedFilters: List<SavedFilterEntity> = emptyList(),
    val rollovers: List<RolloverEntity> = emptyList(),
    val debts: List<DebtEntity> = emptyList(),
    val debtPayments: List<DebtPaymentEntity> = emptyList(),
) {
    /** Top-level categories first, so a subcategory is inserted after its parent. */
    val categoriesInInsertOrder: List<CategoryEntity> get() = categories.sortedBy { if (it.parentId == null) 0 else 1 }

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

    /** Balance of every account in its own currency (start + in - out + transfers + debts). */
    fun balances(): Map<Long, Long> = accounts.associate { a ->
        var m = a.startingBalanceMinor
        txns.forEach { t -> if (t.accountId == a.id) m = if (t.type == TxnType.INCOME.key) Math.addExact(m, t.amountMinor) else Math.subtractExact(m, t.amountMinor) }
        transfers.forEach { tr ->
            if (tr.toAccount == a.id) m = Math.addExact(m, tr.toAmountMinor)
            if (tr.fromAccount == a.id) m = Math.subtractExact(m, tr.fromAmountMinor)
        }
        debts.toDomain(debtPayments).forEach { m = Math.addExact(m, it.effectOn(a.id)) }
        a.id to m
    }

    /**
     * Files made before accounts existed (0.9.x, format 2): one default
     * account in the file's currency holds every entry, and the currency
     * setting becomes an ISO code. Snapshots that already have accounts only
     * get the currency setting normalized.
     */
    fun withDefaultAccount(): DataSnapshot {
        val currency = Currencies.normalize(settings[SettingKeys.CURRENCY])
        val s = settings + (SettingKeys.CURRENCY to currency)
        if (accounts.isNotEmpty()) return copy(settings = s)
        val account = AccountEntity(
            id = DEFAULT_ACCOUNT_ID, name = DefaultAccount.name(settings[SettingKeys.LANGUAGE]),
            currency = currency, includeInTotal = true, sortOrder = 0,
        )
        return copy(settings = s, accounts = listOf(account), txns = txns.map { it.copy(accountId = DEFAULT_ACCOUNT_ID) })
    }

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

        val groupIds = groups.map { it.id }
        require(groupIds.all { it > 0 } && groupIds.toSet().size == groupIds.size) { "duplicate or missing account group ids" }
        require(accounts.isNotEmpty()) { "no account" }
        val accountIds = accounts.map { it.id }
        require(accountIds.all { it > 0 } && accountIds.toSet().size == accountIds.size) { "duplicate or missing account ids" }
        accounts.forEach { a ->
            require(Currencies.isSupported(a.currency)) { "account ${a.id} has an unknown currency ${a.currency}" }
            require(a.groupId == null || a.groupId in groupIds) { "account ${a.id} is in a missing group" }
        }
        val accountSet = accountIds.toSet()
        // one absurd amount would make every sum overflow
        val amounts = txns.map { it.amountMinor } + accounts.map { it.startingBalanceMinor } + transfers.flatMap { listOf(it.fromAmountMinor, it.toAmountMinor) } +
            categories.mapNotNull { it.valueMinor } + categories.mapNotNull { it.goalTargetMinor } + categories.map { it.goalBeforeMinor } +
            rules.map { it.amountMinor } + templates.mapNotNull { it.amountMinor } + debts.map { it.amountMinor } + debtPayments.map { it.amountMinor }
        require(amounts.all { Money.inRange(it) }) { "an amount is too large" }

        val idSet = ids.toSet()
        txns.forEach { t ->
            require(t.type == TxnType.EXPENSE.key || t.type == TxnType.INCOME.key) { "unknown entry type ${t.type}" }
            if (t.type == TxnType.EXPENSE.key) {
                require(t.categoryId != null && t.categoryId in idSet) { "expense ${t.id} has no valid category" }
            } else {
                require(t.categoryId == null) { "income ${t.id} has a category" }
            }
            require(t.accountId in accountSet) { "entry ${t.id} has no valid account" }
        }

        val transferIds = transfers.map { it.id }
        require(transferIds.all { it > 0 } && transferIds.toSet().size == transferIds.size) { "duplicate or missing transfer ids" }
        transfers.forEach { tr ->
            require(tr.fromAccount in accountSet && tr.toAccount in accountSet) { "transfer ${tr.id} has no valid account" }
            require(tr.fromAccount != tr.toAccount) { "transfer ${tr.id} goes to the same account" }
            require(tr.fromAmountMinor > 0 && tr.toAmountMinor > 0) { "transfer ${tr.id} has no amount" }
            require(tr.rate.toBigDecimalOrNull()?.signum() == 1) { "transfer ${tr.id} has an invalid rate" }
        }
        val catById = categories.associateBy { it.id }
        categories.forEach { c ->
            c.parentId?.let { p ->
                val parent = catById[p]
                require(parent != null && parent.parentId == null && !parent.isUnallocated && !c.isUnallocated && p != c.id) {
                    "category ${c.id} has an invalid parent"
                }
            }
        }
        val tagIds = tags.map { it.id }
        require(tagIds.all { it > 0 } && tagIds.toSet().size == tagIds.size) { "duplicate or missing tag ids" }
        val tagNames = tags.map { it.name.trim().lowercase() }
        require(tagNames.all { it.isNotEmpty() } && tagNames.toSet().size == tagNames.size) { "two tags share a name" }
        val tagSet = tagIds.toSet()
        val txnSet = txnIds.toSet()
        txnTags.forEach { require(it.txnId in txnSet && it.tagId in tagSet) { "an entry tag points nowhere" } }
        val ruleIds = rules.map { it.id }
        require(ruleIds.all { it > 0 } && ruleIds.toSet().size == ruleIds.size) { "duplicate or missing recurring rule ids" }
        rules.forEach { r ->
            require(r.type == TxnType.EXPENSE.key || r.type == TxnType.INCOME.key) { "rule ${r.id} has an unknown type" }
            require(r.accountId in accountSet) { "rule ${r.id} has no valid account" }
            if (r.type == TxnType.EXPENSE.key) require(r.categoryId != null && r.categoryId in idSet) { "rule ${r.id} has no valid category" }
            else require(r.categoryId == null) { "income rule ${r.id} has a category" }
            require(r.amountMinor > 0 && r.interval >= 1) { "rule ${r.id} has an invalid amount or interval" }
            require(r.frequency in listOf("daily", "weekly", "monthly", "yearly")) { "rule ${r.id} has an unknown frequency" }
            require(app.flowi.domain.budget.normalizeDate(r.startDate) == r.startDate) { "rule ${r.id} has an invalid start date" }
            require(r.endDate == null || app.flowi.domain.budget.normalizeDate(r.endDate) == r.endDate) { "rule ${r.id} has an invalid end date" }
        }
        val ruleSet = ruleIds.toSet()
        ruleTags.forEach { require(it.ruleId in ruleSet && it.tagId in tagSet) { "a rule tag points nowhere" } }
        val occKeys = occurrences.map { it.ruleId to it.occurrenceDate }
        require(occKeys.toSet().size == occKeys.size) { "a recurring date is listed twice" }
        occurrences.forEach { o ->
            require(o.ruleId in ruleSet) { "an occurrence has no rule" }
            require(o.txnId == null || o.txnId in txnSet) { "an occurrence points to a missing entry" }
        }
        val templateIds = templates.map { it.id }
        require(templateIds.all { it > 0 } && templateIds.toSet().size == templateIds.size) { "duplicate or missing favourite ids" }
        templates.forEach { t ->
            require(t.categoryId == null || t.categoryId in idSet) { "favourite ${t.id} has a missing category" }
            require(t.accountId == null || t.accountId in accountSet) { "favourite ${t.id} has a missing account" }
        }
        val templateSet = templateIds.toSet()
        templateTags.forEach { require(it.templateId in templateSet && it.tagId in tagSet) { "a favourite tag points nowhere" } }
        val filterIds = savedFilters.map { it.id }
        require(filterIds.all { it > 0 } && filterIds.toSet().size == filterIds.size) { "duplicate or missing saved filter ids" }

        categories.forEach { c ->
            require(c.rollover in listOf("reset", "carry", "save")) { "category ${c.id} has an unknown rollover" }
            require((c.goalTargetMinor ?: 1) > 0 && c.goalBeforeMinor >= 0) { "category ${c.id} has an invalid goal" }
        }
        val rollKeys = rollovers.map { it.categoryId to it.monthStart }
        require(rollKeys.toSet().size == rollKeys.size) { "a month is carried over twice" }
        rollovers.forEach { r ->
            require(r.categoryId in idSet) { "a rollover has no category" }
            require(Currencies.isSupported(r.currency) && app.flowi.domain.budget.normalizeDate(r.monthStart) == r.monthStart) { "a rollover is invalid" }
        }
        val currencyOf = accounts.associate { it.id to it.currency }
        val debtById = debts.associateBy { it.id }
        require(debtById.size == debts.size && debts.all { it.id > 0 }) { "duplicate or missing debt ids" }
        debts.forEach { d ->
            require(d.amountMinor > 0 && Currencies.isSupported(d.currency)) { "debt ${d.id} has an invalid amount or currency" }
            require(d.accountId == null || currencyOf[d.accountId] == d.currency) { "debt ${d.id} has no valid account" }
        }
        val payIds = debtPayments.map { it.id }
        require(payIds.all { it > 0 } && payIds.toSet().size == payIds.size) { "duplicate or missing repayment ids" }
        debtPayments.forEach { p ->
            val d = requireNotNull(debtById[p.debtId]) { "repayment ${p.id} has no debt" }
            require(p.amountMinor > 0) { "repayment ${p.id} has no amount" }
            require(p.accountId == null || currencyOf[p.accountId] == d.currency) { "repayment ${p.id} has no valid account" }
        }

        manualRates.forEach { r ->
            require(r.isManual) { "only manual rates are kept in backups" }
            require(Currencies.isSupported(r.base) && Currencies.isSupported(r.quote) && r.base != r.quote) { "invalid rate pair ${r.base}/${r.quote}" }
            require(r.rate.toBigDecimalOrNull()?.signum() == 1) { "invalid rate for ${r.base}/${r.quote}" }
        }
    }

    companion object {
        /** Id of the account created for data from before accounts existed. */
        const val DEFAULT_ACCOUNT_ID = 1L
    }
}
