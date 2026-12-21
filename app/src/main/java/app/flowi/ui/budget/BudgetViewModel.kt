package app.flowi.ui.budget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.flowi.AppContainer
import app.flowi.data.repository.AccountDeletion
import app.flowi.data.repository.AccountInput
import app.flowi.data.repository.SaveAccountResult
import app.flowi.data.repository.SaveCategoryResult
import app.flowi.data.repository.TransferInput
import app.flowi.domain.model.Transfer
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.BudgetSummary
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.model.AppSettings
import app.flowi.domain.currency.AccountTotals
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.InMain
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.currency.MoneyTotal
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.data.repository.CategoryDeletion
import app.flowi.data.repository.ChildrenAction
import app.flowi.domain.model.Txn
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.EntryExtras
import app.flowi.data.repository.TagRemoval
import app.flowi.domain.model.PendingOccurrence
import app.flowi.domain.model.RecurringRule
import app.flowi.data.repository.RuleDeletion
import app.flowi.data.repository.RuleInput
import app.flowi.domain.model.TxnType
import app.flowi.data.repository.SavedFilter
import app.flowi.data.repository.TemplateRemoval
import app.flowi.domain.budget.canAddAtOnce
import app.flowi.domain.budget.quickAddAccount
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.search.EntryKind
import app.flowi.domain.search.FilterTotals
import app.flowi.domain.search.HistoryEntry
import app.flowi.domain.search.TxnFilter
import app.flowi.domain.search.filterTotals
import java.time.LocalDate
import app.flowi.data.ai.Ai
import app.flowi.data.ai.AiAnswerException
import app.flowi.data.ai.AiProtocol
import app.flowi.data.ai.CsvTidy
import app.flowi.data.db.SettingKeys
import app.flowi.domain.csv.CsvExport
import app.flowi.domain.csv.CsvExportOptions
import app.flowi.domain.csv.CsvImport
import app.flowi.domain.smart.LocalEntryParser
import app.flowi.domain.smart.ReadResult
import app.flowi.ui.smart.ReviewRow
import app.flowi.ui.smart.rowsOverBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import app.flowi.data.repository.DebtInput
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.Debt
import app.flowi.domain.plan.DebtPayment
import app.flowi.domain.plan.Planning
import app.flowi.domain.plan.RolloverMode
import app.flowi.ui.plan.PlanUiState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Budget (home) screen shows for the chosen period. */
data class HomeUiState(
    val period: BudgetPeriod = BudgetPeriod.ALL,
    val data: BudgetData = BudgetData(),
    val summary: BudgetSummary? = null,
    /** Money you have now: balances of the accounts counted in the total, in the main currency. */
    val total: MoneyTotal = MoneyTotal(Money.ZERO, emptyList(), null),
    /** Main currency (ISO code). */
    val currency: String = "USD",
    /** Converts into the main currency with the cached and manual rates. */
    val converter: MoneyConverter = MoneyConverter.identity("USD"),
    /** Entries left out of budgets because their currency has no rate yet. */
    val unconverted: List<Txn> = emptyList(),
)

/** The History list for the current search and filters. */
data class HistoryUiState(
    val data: BudgetData = BudgetData(),
    val filter: TxnFilter = TxnFilter(kind = EntryKind.EXPENSE),
    val rows: List<HistoryEntry> = emptyList(),
    val totals: FilterTotals = FilterTotals(Money.ZERO, Money.ZERO, 0, 0),
)

/**
 * Categories and entries: the Budget screen plus every add/edit dialog
 * (also the quick-add button, which works from any screen).
 */
class BudgetViewModel(private val c: AppContainer) : ViewModel() {

    private val repo = c.budget

    val data: StateFlow<BudgetData> = repo.observe().stateIn(viewModelScope, SharingStarted.Eagerly, BudgetData())

    val settings: StateFlow<AppSettings> = c.settings.observe().stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val period = MutableStateFlow(BudgetPeriod.ALL)

    /** The eye on the Budget screen: hide or show every amount in the app. */
    fun setHideAmounts(hide: Boolean) {
        viewModelScope.launch { c.settings.setHideAmounts(hide) }
    }

    /** Cached and manual exchange rates. */
    val rates: StateFlow<FxTable> = c.rates.observe().stateIn(viewModelScope, SharingStarted.Eagerly, FxTable.EMPTY)

    val converter: StateFlow<MoneyConverter> = combine(settings, rates) { s, fx -> MoneyConverter(s.currency, fx) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MoneyConverter.identity("USD"))

    /** Every entry in the main currency (rate of its date); budgets are computed from this. */
    val inMain: StateFlow<InMain> = combine(data, converter) { d, conv -> MainCurrency.of(d, conv) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, InMain(BudgetData(), emptyList(), "USD"))

    val home: StateFlow<HomeUiState> = combine(combine(data, c.today) { d, _ -> d }, inMain, settings, period, converter) { d, m, s, p, conv ->
        val summary = BudgetCalculator.summarize(m.data, PeriodFilter(p, s.monthResetDay, c.clock))
        HomeUiState(p, d, summary, AccountTotals.home(d, conv), s.currency, conv, m.unconverted)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun setPeriod(p: BudgetPeriod) { period.value = p }

    fun refreshToday() = c.refreshToday()

    /** Summary of the current data for [p]; used by dialogs to show what is left. */
    fun summary(p: BudgetPeriod): BudgetSummary =
        BudgetCalculator.summarize(inMain.value.data, PeriodFilter(p, settings.value.monthResetDay, c.clock))

    /** [amount] of [accountId]'s currency on [date] in the main currency; null without a rate. */
    fun toMain(amount: Money, accountId: Long?, date: String): Money? {
        val conv = converter.value
        val cur = data.value.account(accountId)?.currency ?: conv.main
        return conv.toMain(amount, cur, normalizeDate(date) ?: todayIso(c.clock))
    }

    /** The main currency of an account's entries is not the main currency. */
    fun isForeign(accountId: Long?): Boolean =
        data.value.account(accountId)?.currency?.let { it != converter.value.main } ?: false

    fun addIncome(source: String, amount: Money, date: String, accountId: Long? = null, extras: EntryExtras = EntryExtras()) =
        viewModelScope.launch { repo.addIncome(source, amount, date, accountId, extras); photos.release(extras.photoPath) }

    fun addExpense(
        categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null, extras: EntryExtras = EntryExtras(),
    ) = viewModelScope.launch { repo.addExpense(categoryId, amount, description, date, accountId, extras); photos.release(extras.photoPath); notifyChange() }

    fun addSplitExpense(parts: List<Pair<Long, Money>>, description: String, date: String, accountId: Long? = null, extras: EntryExtras = EntryExtras()) =
        viewModelScope.launch { repo.addSplitExpense(parts, description, date, accountId = accountId, extras = extras); photos.release(extras.photoPath); notifyChange() }

    /** A category may have just run out (notification, if turned on). */
    private suspend fun notifyChange() { runCatching { c.notifier.afterChange() } }

    fun updateExpense(id: Long, categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null, extras: EntryExtras? = null) =
        viewModelScope.launch { repo.updateExpense(id, categoryId, amount, description, date, accountId, extras); afterEdit(extras) }

    fun updateIncome(id: Long, source: String, amount: Money, date: String, accountId: Long? = null, extras: EntryExtras? = null) =
        viewModelScope.launch { repo.updateIncome(id, source, amount, date, accountId, extras); afterEdit(extras) }

    // ── Photos and place ──

    val photos get() = c.photos
    val places get() = c.places

    suspend fun placeNoteSeen(): Boolean = c.settings.get(SettingKeys.PLACE_NOTE_SEEN) == "1"
    fun markPlaceNoteSeen() = viewModelScope.launch { c.settings.put(SettingKeys.PLACE_NOTE_SEEN, "1") }

    /** An edit may have replaced or removed the old photo. */
    private suspend fun afterEdit(x: EntryExtras?) {
        if (x != null) photos.release(x.photoPath)
        runCatching { c.cleanPhotos() }
    }

    // ── Entries read from text, speech or a receipt ──

    /** The phone has an app that turns speech into text. */
    fun canSpeak(): Boolean = c.speechAvailable()

    suspend fun hasAiKey(): Boolean = c.settings.apiKey().isNotBlank()

    private fun consentName(receipt: Boolean) = settings.value.aiProvider + if (receipt) ":receipt" else ":text"
    private fun tableConsentName() = settings.value.aiProvider + ":table"
    private suspend fun consents(): Set<String> = c.settings.get(SettingKeys.AI_ENTRY_CONSENT).orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    /** The user already agreed to send this kind of entry to the chosen provider. */
    suspend fun aiEntryAllowed(receipt: Boolean): Boolean = consentName(receipt) in consents()
    fun allowAiEntry(receipt: Boolean) = allow(consentName(receipt))
    private fun allow(name: String) = viewModelScope.launch {
        c.settings.put(SettingKeys.AI_ENTRY_CONSENT, (consents() + name).joinToString(","))
    }

    /** The same for the lines of a table that is imported. */
    suspend fun csvAiAllowed(): Boolean = tableConsentName() in consents()
    fun allowCsvAi() = allow(tableConsentName())

    /** One batch of [table] as entries. An unusable answer gets a second try. */
    suspend fun tidyCsv(table: CsvTidy.Table, batch: Int): Result<CsvTidy.Part> {
        val s = settings.value
        val key = c.settings.apiKey().trim()
        suspend fun once() = Ai.ask(s.aiProvider, key, CsvTidy.prompt(table, batch, data.value), schema = CsvTidy.schema())
            .mapCatching { CsvTidy.read(it, table.batches[batch]) }
        val first = once()
        return if (first.exceptionOrNull() is AiAnswerException) once() else first
    }

    suspend fun readTextOffline(text: String): ReadResult =
        LocalEntryParser.parse(text, data.value, LocalDate.now(c.clock), repo.lastUsedAccount())

    suspend fun readText(text: String): Result<ReadResult> = readWithAi(text, null)

    suspend fun readReceipt(photo: String): Result<ReadResult> {
        val image = photos.jpegBase64(photo) ?: return Result.failure(AiAnswerException("no picture"))
        return readWithAi(null, image)
    }

    private suspend fun readWithAi(text: String?, image: String?): Result<ReadResult> {
        val d = data.value
        val today = LocalDate.now(c.clock)
        val s = settings.value
        return Ai.ask(s.aiProvider, c.settings.apiKey().trim(), AiProtocol.entryPrompt(d, s.currency, today, text), image, AiProtocol.entrySchema())
            .mapCatching { AiProtocol.readEntries(it, d, today, repo.lastUsedAccount()) }
    }

    /** Rows of the review list that their category cannot pay for. */
    fun overBudget(rows: List<ReviewRow>): Set<Int> {
        val left = summary(BudgetPeriod.ALL)
        return rowsOverBudget(rows, data.value, { left.remaining(it) }) { r, m -> toMain(m, r.draft.accountId, r.draft.date) }
    }

    /** Saves the checked entries, all or none, and offers to undo. */
    fun addReviewed(entries: List<EntryDraft>, receipt: Boolean, photo: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ids = repo.addAll(entries, receipt, photo)
        onResult(ids != null)
        if (ids != null) { photos.release(photo); _undo.emit(UndoAction.AddedAll(ids)); notifyChange() }
    }

    // ── Tables (CSV) ──

    /** The chosen file, or null when it cannot be read or is too large. */
    suspend fun readCsv(uri: android.net.Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            c.appContext.contentResolver.openInputStream(uri)?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > CsvImport.MAX_BYTES) return@runCatching null
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }

    suspend fun exportCsv(uri: android.net.Uri, o: CsvExportOptions, label: (String) -> String, category: (Long?) -> String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val text = CsvExport.write(data.value, o, converter.value, label, category)
            c.appContext.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("no stream")
        }.isSuccess
    }

    /** A picture that is not needed any more; it stays when an entry has it. */
    fun dropPhoto(name: String) {
        if (name.isNotEmpty()) viewModelScope.launch { photos.release(name); runCatching { c.cleanPhotos() } }
    }

    // ── Favourites ──

    val favourites: StateFlow<List<QuickTemplate>> =
        c.favourites.observe().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Adds the favourite with today's date (undo offered), or calls [ask] when it needs the dialog. */
    fun quickAdd(f: QuickTemplate, ask: () -> Unit) = viewModelScope.launch {
        val d = data.value
        val account = f.accountId ?: repo.lastUsedAccount()
        if (!canAddAtOnce(f, d, summary(BudgetPeriod.ALL), f.amount?.let { toMain(it, account, "") })) { ask(); return@launch }
        val x = EntryExtras(tags = f.tags)
        val id = if (f.type == TxnType.INCOME) repo.addIncome(f.text, f.amount!!, "", account, x)
        else repo.addExpense(f.categoryId!!, f.amount!!, f.text, "", account, x)
        if (id != null) { _undo.emit(UndoAction.Added(id)); notifyChange() }
    }

    fun saveFavourite(f: QuickTemplate) = viewModelScope.launch { c.favourites.save(f) }
    fun setFavouriteOrder(ids: List<Long>) = viewModelScope.launch { c.favourites.setOrder(ids) }
    fun deleteFavourite(id: Long) = viewModelScope.launch { c.favourites.delete(id)?.let { _undo.emit(UndoAction.FavouriteRemoved(it)) } }

    /** The account a favourite without one of its own goes to: the last used one, in that account's currency. */
    val quickAccount: StateFlow<Long?> =
        combine(c.settings.observeAll().map { it[SettingKeys.LAST_ACCOUNT] }.distinctUntilChanged(), data) { last, d -> quickAddAccount(d, last?.toLongOrNull()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ── History search ──

    /** Kept here so the search survives switching screens. Starts on expenses, as before. */
    val historyFilter = MutableStateFlow(TxnFilter(kind = EntryKind.EXPENSE))

    val savedFilters: StateFlow<List<SavedFilter>> =
        c.savedFilters.observe().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val history: StateFlow<HistoryUiState> = combine(data, historyFilter, settings, converter, c.today) { d, f, s, conv, today ->
        val rows = f.existing(d).apply(d, s.monthResetDay, today)
        HistoryUiState(d, f, rows, filterTotals(rows, d, conv))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun totalsOf(rows: List<HistoryEntry>): FilterTotals = filterTotals(rows, data.value, converter.value)

    fun saveFilter(name: String, f: TxnFilter) = viewModelScope.launch { c.savedFilters.save(name, f) }
    fun renameFilter(id: Long, name: String, onResult: (Boolean) -> Unit) = viewModelScope.launch { onResult(c.savedFilters.rename(id, name)) }
    fun moveFilter(id: Long, delta: Int) = viewModelScope.launch { c.savedFilters.move(id, delta) }
    fun deleteFilter(id: Long) = viewModelScope.launch { c.savedFilters.delete(id)?.let { _undo.emit(UndoAction.FilterRemoved(it)) } }

    // ── Tags ──

    /** Finds or creates the tag, then hands back its id. */
    fun tagNamed(name: String, onResult: (Long) -> Unit) = viewModelScope.launch { c.tags.getOrCreate(name)?.let(onResult) }

    fun renameTag(id: Long, name: String, onResult: (Boolean) -> Unit) = viewModelScope.launch { onResult(c.tags.rename(id, name)) }

    fun mergeTags(from: Long, into: Long) = viewModelScope.launch {
        c.tags.merge(from, into)?.let { _undo.emit(UndoAction.TagRemoved(it)) }
    }

    fun deleteTag(id: Long) = viewModelScope.launch {
        c.tags.delete(id)?.let { _undo.emit(UndoAction.TagRemoved(it)) }
    }

    /** Totals per tag in the main currency. */
    fun tagTotals(p: BudgetPeriod): List<app.flowi.domain.budget.TagTotal> =
        app.flowi.domain.budget.tagTotals(inMain.value.data, PeriodFilter(p, settings.value.monthResetDay, c.clock))

    // ── Accounts ──

    /** The account new entries go to: the last used one (or the first). */
    suspend fun lastUsedAccount(): Long = repo.lastUsedAccount()

    suspend fun isAccountUsed(id: Long): Boolean = c.accounts.isUsed(id)

    fun saveAccount(editId: Long?, input: AccountInput, onResult: (SaveAccountResult) -> Unit = {}) =
        viewModelScope.launch { onResult(c.accounts.save(editId, input).first) }

    fun deleteAccount(id: Long) = viewModelScope.launch {
        c.accounts.delete(id)?.let { _undo.emit(UndoAction.AccountRemoved(it)) }
    }

    fun restoreAccount(id: Long) = viewModelScope.launch { c.accounts.restore(id) }

    fun moveAccount(id: Long, delta: Int) = viewModelScope.launch { c.accounts.move(id, delta) }

    // ── Transfers ──

    fun addTransfer(input: TransferInput, onResult: (Boolean) -> Unit = {}) =
        viewModelScope.launch { onResult(c.transfers.add(input) != null) }

    fun updateTransfer(id: Long, input: TransferInput, onResult: (Boolean) -> Unit = {}) =
        viewModelScope.launch { onResult(c.transfers.update(id, input)) }

    fun deleteTransfer(id: Long) = viewModelScope.launch {
        c.transfers.delete(id)?.let { _undo.emit(UndoAction.TransferRemoved(it)) }
    }

    fun addGroup(name: String, onResult: (Long?) -> Unit = {}) = viewModelScope.launch { onResult(c.accounts.addGroup(name)) }
    fun renameGroup(id: Long, name: String, onResult: (Boolean) -> Unit = {}) = viewModelScope.launch { onResult(c.accounts.renameGroup(id, name)) }
    fun deleteGroup(id: Long) = viewModelScope.launch { c.accounts.deleteGroup(id) }
    fun moveGroup(id: Long, delta: Int) = viewModelScope.launch { c.accounts.moveGroup(id, delta) }
    fun setGroupCollapsed(id: Long, collapsed: Boolean) = viewModelScope.launch { c.accounts.setGroupCollapsed(id, collapsed) }

    // ── Recurring ──

    val rules: StateFlow<List<RecurringRule>> =
        c.recurring.observeRules().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The inbox on Home: recurring dates waiting for a decision. */
    val pending: StateFlow<List<PendingOccurrence>> =
        c.recurring.observePending().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Saves the rule, then adds what is already due (a start date in the past fills in at once). */
    fun saveRule(id: Long?, input: RuleInput, onResult: (Boolean) -> Unit = {}) = viewModelScope.launch {
        val saved = c.recurring.save(id, input)
        if (saved != null) { c.recurring.catchUp(); notifyChange() }
        onResult(saved != null)
    }

    fun deleteRule(id: Long) = viewModelScope.launch {
        c.recurring.delete(id)?.let { _undo.emit(UndoAction.RuleRemoved(it)) }
    }

    fun setRulePaused(id: Long, paused: Boolean) = viewModelScope.launch { c.recurring.setPaused(id, paused) }

    /** Adds the inbox item as it is ([draft] = null) or as edited. */
    fun confirmOccurrence(id: Long, draft: EntryDraft? = null, onResult: (Boolean) -> Unit = {}) =
        viewModelScope.launch { val ok = c.recurring.confirm(id, draft) != null; if (draft != null) photos.release(draft.photoPath); onResult(ok); if (ok) notifyChange() }

    fun skipOccurrence(id: Long) = viewModelScope.launch {
        if (c.recurring.skip(id)) _undo.emit(UndoAction.OccurrenceSkipped(id))
    }

    // ── Planning ──

    /** Safe to spend, forecast, goals and debt totals of the current budget month. */
    val plan: StateFlow<PlanUiState?> = combine(
        combine(data, inMain, converter) { d, m, conv -> Triple(d, m.data, conv) }, settings,
        combine(rules, pending, c.recurring.observeEntryIds()) { r, p, ids -> Triple(r, p, ids) }, c.today,
    ) { (d, main, conv), s, (rules, waiting, made), today ->
        val filter = PeriodFilter(BudgetPeriod.MONTH, s.monthResetDay, today)
        val month = BudgetCalculator.summarize(main, filter)
        val upcoming = Planning.upcoming(rules, waiting.map { it.date to it.rule }, d, conv, filter, today)
        val debts = Planning.debtTotals(d.debts, conv)
        PlanUiState(
            safe = Planning.safeToSpend(month, filter, today, Planning.ofSpending(upcoming, d)),
            forecast = Planning.forecast(main, month, filter, today, upcoming, made),
            goals = d.active.mapNotNull { cat -> Planning.goal(cat, main, s.monthResetDay, today)?.let { cat.id to it } }.toMap(),
            debts = debts, missingRate = upcoming.missingRate || debts.missingRate.isNotEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // the first account in another currency: fetch rates now, not at the next daily run
        viewModelScope.launch {
            combine(data, settings, rates) { d, s, fx -> d.accounts.any { !it.isArchived && it.currency != s.currency && fx.rate(it.currency, s.currency, null) == null } }
                .distinctUntilChanged().collect { missing ->
                    if (missing) runCatching { app.flowi.data.fx.RatesWorker.now(c.appContext) }
                }
        }
        // late entries and changed settings change what the last month left over
        viewModelScope.launch {
            combine(data, settings, rates) { d, _, _ -> d }.collectLatest { d ->
                if (d.active.none { it.plan.rollover != RolloverMode.RESET }) return@collectLatest
                delay(300)
                runCatching { c.plan.updateRollovers() }
            }
        }
    }

    fun saveDebt(id: Long?, input: DebtInput, onResult: (Boolean) -> Unit) = viewModelScope.launch { onResult(c.plan.saveDebt(id, input) != null) }
    fun addDebtPayment(debtId: Long, amount: Money, date: String, accountId: Long?, onResult: (Boolean) -> Unit) =
        viewModelScope.launch { onResult(c.plan.addPayment(debtId, amount, date, accountId) != null) }
    fun setDebtClosed(id: Long, closed: Boolean) = viewModelScope.launch { c.plan.setClosed(id, closed) }
    fun deleteDebt(id: Long) = viewModelScope.launch { c.plan.deleteDebt(id)?.let { _undo.emit(UndoAction.DebtRemoved(it)) } }
    fun deleteDebtPayment(id: Long) = viewModelScope.launch { c.plan.deletePayment(id)?.let { _undo.emit(UndoAction.PaymentRemoved(it)) } }

    // ── Delete with undo ──

    private val _undo = MutableSharedFlow<UndoAction>(extraBufferCapacity = 4)
    /** Something was just deleted; the screen offers Undo for a few seconds. */
    val undoOffers: SharedFlow<UndoAction> = _undo.asSharedFlow()

    private val _undoFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val undoFailed: SharedFlow<Unit> = _undoFailed.asSharedFlow()

    /** Deletes at once; the deleted row is kept in memory for [undo]. */
    fun deleteTxn(id: Long) = viewModelScope.launch {
        val txn = repo.deleteTxn(id) ?: return@launch
        // the photo goes once the entry can no longer be brought back
        photos.hold(txn.photoPath)
        _undo.emit(UndoAction.Entry(txn))
        if (txn.photoPath.isNotEmpty()) {
            delay(UNDO_WINDOW_MS)
            photos.release(txn.photoPath)
            runCatching { c.cleanPhotos() }
        }
    }

    fun saveCategory(
        editId: Long?, name: String, mode: CategoryMode, valueBps: Int, fixed: Money,
        overdraft: Boolean, kind: CategoryKind, parentId: Long? = null, planning: CategoryPlan? = null, icon: String? = null, onResult: (SaveCategoryResult) -> Unit = {},
    ) = viewModelScope.launch {
        onResult(repo.saveCategory(editId, name, mode, valueBps, fixed, overdraft, kind, parentId, planning, icon))
    }

    fun deleteCategory(id: Long, children: ChildrenAction = ChildrenAction.TOGETHER) = viewModelScope.launch {
        repo.deleteCategory(id, children)?.let { _undo.emit(UndoAction.CategoryRemoved(it)) }
    }

    /** Puts back exactly what was deleted (same ids). */
    fun undo(action: UndoAction) = viewModelScope.launch {
        val ok = when (action) {
            is UndoAction.Entry -> repo.restoreTxns(listOf(action.txn))
            is UndoAction.CategoryRemoved -> repo.undoDeleteCategory(action.deletion)
            is UndoAction.AccountRemoved -> c.accounts.undoDelete(action.deletion)
            is UndoAction.TransferRemoved -> c.transfers.restore(action.transfer)
            is UndoAction.Added -> repo.deleteTxn(action.txnId) != null
            is UndoAction.AddedAll -> repo.deleteTxns(action.txnIds).also { runCatching { c.cleanPhotos() } }
            is UndoAction.FavouriteRemoved -> c.favourites.restore(action.removal)
            is UndoAction.FilterRemoved -> c.savedFilters.restore(action.row)
            is UndoAction.TagRemoved -> c.tags.restore(action.removal)
            is UndoAction.RuleRemoved -> c.recurring.restore(action.deletion)
            is UndoAction.DebtRemoved -> c.plan.restoreDebt(action.debt)
            is UndoAction.PaymentRemoved -> c.plan.restorePayment(action.payment)
            is UndoAction.OccurrenceSkipped -> c.recurring.unskip(action.occurrenceId)
        }
        if (!ok) _undoFailed.emit(Unit)
    }

    fun setCategoryOrder(ids: List<Long>) = viewModelScope.launch { repo.setCategoryOrder(ids) }

    private companion object {
        /** Well past the time the "Undo" message stays, also with accessibility timeouts. */
        const val UNDO_WINDOW_MS = 60_000L
    }
}

/** A deletion that can still be undone. */
sealed interface UndoAction {
    /** Translation key of the snackbar message. */
    val messageKey: String

    data class Entry(val txn: Txn) : UndoAction {
        override val messageKey get() = if (txn.type == TxnType.INCOME) "deleted_income" else "deleted_expense"
    }

    data class CategoryRemoved(val deletion: CategoryDeletion) : UndoAction {
        override val messageKey get() = "deleted_category"
    }

    data class TransferRemoved(val transfer: Transfer) : UndoAction {
        override val messageKey get() = "deleted_transfer"
    }

    /** A one-tap favourite was added. */
    data class Added(val txnId: Long) : UndoAction {
        override val messageKey get() = "added_entry"
    }

    /** Entries read from text or a receipt were added. */
    data class AddedAll(val txnIds: List<Long>) : UndoAction {
        override val messageKey get() = "added_entries"
    }

    data class FavouriteRemoved(val removal: TemplateRemoval) : UndoAction {
        override val messageKey get() = "deleted_favourite"
    }

    data class FilterRemoved(val row: app.flowi.data.db.SavedFilterEntity) : UndoAction {
        override val messageKey get() = "deleted_filter"
    }

    data class TagRemoved(val removal: TagRemoval) : UndoAction {
        override val messageKey get() = if (removal.mergedInto != null) "merged_tag" else "deleted_tag"
    }

    data class RuleRemoved(val deletion: RuleDeletion) : UndoAction {
        override val messageKey get() = "deleted_rule"
    }

    data class DebtRemoved(val debt: Debt) : UndoAction {
        override val messageKey get() = "deleted_debt"
    }

    data class PaymentRemoved(val payment: DebtPayment) : UndoAction {
        override val messageKey get() = "deleted_payment"
    }

    data class OccurrenceSkipped(val occurrenceId: Long) : UndoAction {
        override val messageKey get() = "skipped_occurrence"
    }

    data class AccountRemoved(val deletion: AccountDeletion) : UndoAction {
        override val messageKey get() = if (deletion.archived) "archived_account" else "deleted_account"
    }
}
