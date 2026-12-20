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
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.data.repository.CategoryDeletion
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the Budget (home) screen shows for the chosen period. */
data class HomeUiState(
    val period: BudgetPeriod = BudgetPeriod.ALL,
    val data: BudgetData = BudgetData(),
    val summary: BudgetSummary? = null,
    /** All-time income: the "total money" header. */
    val totalMoney: Money = Money.ZERO,
    /** Main currency (ISO code). */
    val currency: String = "USD",
    /** Converts into the main currency with the cached and manual rates. */
    val converter: MoneyConverter = MoneyConverter.identity("USD"),
)

/**
 * Categories and entries: the Budget screen plus every add/edit dialog
 * (also the quick-add button, which works from any screen).
 */
class BudgetViewModel(private val c: AppContainer) : ViewModel() {

    private val repo = c.budget

    val data: StateFlow<BudgetData> = repo.observe().stateIn(viewModelScope, SharingStarted.Eagerly, BudgetData())

    private val settings = c.settings.observe().stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val period = MutableStateFlow(BudgetPeriod.ALL)

    /** The eye on the Budget screen: hide or show every amount in the app. */
    fun setHideAmounts(hide: Boolean) {
        viewModelScope.launch { c.settings.setHideAmounts(hide) }
    }

    /** Cached and manual exchange rates. */
    val rates: StateFlow<FxTable> = c.rates.observe().stateIn(viewModelScope, SharingStarted.Eagerly, FxTable.EMPTY)

    val home: StateFlow<HomeUiState> = combine(data, settings, period, rates) { d, s, p, fx ->
        val summary = BudgetCalculator.summarize(d, PeriodFilter(p, s.monthResetDay, c.clock))
        val total = if (p == BudgetPeriod.ALL) summary.income
            else BudgetCalculator.summarize(d, PeriodFilter(BudgetPeriod.ALL, s.monthResetDay, c.clock)).income
        HomeUiState(p, d, summary, total, s.currency, MoneyConverter(s.currency, fx))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    fun setPeriod(p: BudgetPeriod) { period.value = p }

    /** Summary of the current data for [p]; used by dialogs to show what is left. */
    fun summary(p: BudgetPeriod): BudgetSummary =
        BudgetCalculator.summarize(data.value, PeriodFilter(p, settings.value.monthResetDay, c.clock))

    fun addIncome(source: String, amount: Money, date: String, accountId: Long? = null) =
        viewModelScope.launch { repo.addIncome(source, amount, date, accountId) }

    fun addExpense(categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null) =
        viewModelScope.launch { repo.addExpense(categoryId, amount, description, date, accountId) }

    fun addSplitExpense(parts: List<Pair<Long, Money>>, description: String, date: String, accountId: Long? = null) =
        viewModelScope.launch { repo.addSplitExpense(parts, description, date, accountId = accountId) }

    fun updateExpense(id: Long, categoryId: Long, amount: Money, description: String, date: String, accountId: Long? = null) =
        viewModelScope.launch { repo.updateExpense(id, categoryId, amount, description, date, accountId) }

    fun updateIncome(id: Long, source: String, amount: Money, date: String, accountId: Long? = null) =
        viewModelScope.launch { repo.updateIncome(id, source, amount, date, accountId) }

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

    // ── Delete with undo ──

    private val _undo = MutableSharedFlow<UndoAction>(extraBufferCapacity = 4)
    /** Something was just deleted; the screen offers Undo for a few seconds. */
    val undoOffers: SharedFlow<UndoAction> = _undo.asSharedFlow()

    private val _undoFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val undoFailed: SharedFlow<Unit> = _undoFailed.asSharedFlow()

    /** Deletes at once; the deleted row is kept in memory for [undo]. */
    fun deleteTxn(id: Long) = viewModelScope.launch {
        repo.deleteTxn(id)?.let { _undo.emit(UndoAction.Entry(it)) }
    }

    fun saveCategory(
        editId: Long?, name: String, mode: CategoryMode, valueBps: Int, fixed: Money,
        overdraft: Boolean, kind: CategoryKind, onResult: (SaveCategoryResult) -> Unit = {},
    ) = viewModelScope.launch {
        onResult(repo.saveCategory(editId, name, mode, valueBps, fixed, overdraft, kind))
    }

    fun deleteCategory(id: Long) = viewModelScope.launch {
        repo.deleteCategory(id)?.let { _undo.emit(UndoAction.CategoryRemoved(it)) }
    }

    /** Puts back exactly what was deleted (same ids). */
    fun undo(action: UndoAction) = viewModelScope.launch {
        val ok = when (action) {
            is UndoAction.Entry -> repo.restoreTxns(listOf(action.txn))
            is UndoAction.CategoryRemoved -> repo.undoDeleteCategory(action.deletion)
            is UndoAction.AccountRemoved -> c.accounts.undoDelete(action.deletion)
            is UndoAction.TransferRemoved -> c.transfers.restore(action.transfer)
        }
        if (!ok) _undoFailed.emit(Unit)
    }

    fun setCategoryOrder(ids: List<Long>) = viewModelScope.launch { repo.setCategoryOrder(ids) }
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

    data class AccountRemoved(val deletion: AccountDeletion) : UndoAction {
        override val messageKey get() = if (deletion.archived) "archived_account" else "deleted_account"
    }
}
