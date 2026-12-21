@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.history

import app.flowi.ui.components.shown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flowi.domain.model.Transfer
import app.flowi.domain.model.Txn
import app.flowi.ui.accounts.TransferDialog
import app.flowi.ui.accounts.amountText
import app.flowi.ui.accounts.flowArrow
import app.flowi.ui.accounts.inCurrency
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.components.EmptyState
import app.flowi.ui.components.HistoryRow
import app.flowi.ui.components.SegmentedToggle
import app.flowi.ui.dialogs.EditExpenseDialog
import app.flowi.ui.dialogs.EditIncomeDialog
import app.flowi.ui.dialogs.catDisplay
import app.flowi.ui.strings.t
import app.flowi.ui.tags.tagText
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood

@Composable
fun HistoryScreen(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val data by vm.data.collectAsState()
    var seg       by remember { mutableIntStateOf(0) }   // 0 = expenses, 1 = income, 2 = transfers
    var filterKey by remember { mutableStateOf<String?>(null) }
    var editExp   by remember { mutableStateOf<Txn?>(null) }
    var editInc   by remember { mutableStateOf<Txn?>(null) }
    var editTr    by remember { mutableStateOf<Transfer?>(null) }
    val multiAccount = data.accounts.size > 1
    fun accountCur(t: Txn) = data.account(t.accountId)?.currency ?: ""
    fun accountPrefix(t: Txn) = if (multiAccount) (data.account(t.accountId)?.name ?: "?") + " · " else ""

    fun tagSuffix(t: Txn) = tagText(t.tags, data.tags).let { if (it.isEmpty()) "" else " · $it" }

    LaunchedEffect(seg) { filterKey = null }

    // Newest first: date descending, same-date entries by entry order descending
    val newestFirst = compareByDescending<Txn> { it.date }.thenByDescending { it.seq }.thenByDescending { it.id }
    val sortedExp = remember(data) { data.expenses.sortedWith(newestFirst) }
    val sortedInc = remember(data) { data.incomes.sortedWith(newestFirst) }
    // Filter chips by shown name, as in 0.9.7 (an archived category and a new
    // one with the same name are one chip)
    fun expName(e: Txn) = catDisplay(data.category(e.categoryId), tr)
    val expCats = remember(data, tr) { data.expenses.map { expName(it) }.distinct() }
    val incSrcs = remember(data) { data.incomes.map { it.source }.distinct() }
    val sortedTr = remember(data) {
        data.transfers.sortedWith(compareByDescending<Transfer> { it.date }.thenByDescending { it.seq }.thenByDescending { it.id })
    }
    fun accName(id: Long) = data.account(id)?.name ?: "?"
    val trAccounts = remember(data) { data.transfers.flatMap { listOf(accName(it.fromAccountId), accName(it.toAccountId)) }.distinct() }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(6.dp))
        SegmentedToggle(
            options       = listOf(t(tr,"expenses_lbl"), t(tr,"income_lbl"), t(tr,"transfers_lbl")),
            selectedIndex = seg,
            th            = th
        ) { seg = it }

        // Filter chips (only shown when there is something to filter)
        val filterKeys = when (seg) { 0 -> expCats; 1 -> incSrcs; else -> trAccounts }
        if (filterKeys.size > 1) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = filterKey == null,
                    onClick  = { filterKey = null },
                    label    = { Text(t(tr,"all_sources"), fontSize = 12.sp) },
                    colors   = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = th.accent,
                        selectedLabelColor     = th.bg,
                        labelColor             = th.fg.copy(alpha = 0.55f)
                    ),
                    shape = RoundedCornerShape(50)
                )
                filterKeys.forEach { key ->
                    FilterChip(
                        selected = filterKey == key,
                        onClick  = { filterKey = if (filterKey == key) null else key },
                        label    = { Text(key, fontSize = 12.sp) },
                        colors   = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = th.accent,
                            selectedLabelColor     = th.bg,
                            labelColor             = th.fg.copy(alpha = 0.55f)
                        ),
                        shape = RoundedCornerShape(50)
                    )
                }
            }
        }

        val shownExp = if (filterKey == null) sortedExp else sortedExp.filter { expName(it) == filterKey }
        val shownInc = if (filterKey == null) sortedInc else sortedInc.filter { it.source == filterKey }
        val shownTr  = if (filterKey == null) sortedTr
            else sortedTr.filter { accName(it.fromAccountId) == filterKey || accName(it.toAccountId) == filterKey }
        val isEmpty  = when (seg) { 0 -> shownExp.isEmpty(); 1 -> shownInc.isEmpty(); else -> shownTr.isEmpty() }

        if (isEmpty) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState(t(tr,"no_items"), th)
            }
        } else {
            LazyColumn(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding      = PaddingValues(top = 10.dp, bottom = 96.dp)
            ) {
                if (seg == 0) {
                    items(shownExp, key = { "e${it.id}" }) { exp ->
                        HistoryRow(
                            title       = expName(exp),
                            // v0.9.3: parts of a split expense are marked with ⇄
                            subtitle    = (if (exp.splitGroup.isNotBlank()) "⇄ " else "") + accountPrefix(exp) +
                                          "${exp.description.ifBlank { "—" }} · ${exp.date}" + tagSuffix(exp),
                            amountText  = "−${exp.amount.inCurrency(accountCur(exp))}",
                            amountColor = kBad,
                            th          = th,
                            onEdit      = { editExp = exp },
                            onDelete    = { vm.deleteTxn(exp.id) },   // undo from the snackbar
                            modifier    = Modifier.animateItem()
                        )
                    }
                } else if (seg == 1) {
                    items(shownInc, key = { "i${it.id}" }) { inc ->
                        HistoryRow(
                            title       = inc.source,
                            subtitle    = accountPrefix(inc) + inc.date + tagSuffix(inc),
                            amountText  = "+${inc.amount.inCurrency(accountCur(inc))}",
                            amountColor = kGood,
                            th          = th,
                            onEdit      = { editInc = inc },
                            onDelete    = { vm.deleteTxn(inc.id) },
                            modifier    = Modifier.animateItem()
                        )
                    }
                } else {
                    items(shownTr, key = { "t${it.id}" }) { trf ->
                        val fromCur = data.account(trf.fromAccountId)?.currency ?: ""
                        val toCur = data.account(trf.toAccountId)?.currency ?: ""
                        HistoryRow(
                            title       = "${accName(trf.fromAccountId)} ${flowArrow()} ${accName(trf.toAccountId)}",
                            subtitle    = "${trf.note.ifBlank { "—" }} · ${trf.date}",
                            amountText  = trf.amountText(fromCur, toCur),
                            amountColor = th.fg,
                            th          = th,
                            onEdit      = { editTr = trf },
                            onDelete    = { vm.deleteTransfer(trf.id) },
                            modifier    = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }

    // ── Dialogs ──
    editExp?.let { e -> EditExpenseDialog(e, vm, lang, tr, th, sym) { editExp = null } }
    editInc?.let { e -> EditIncomeDialog(e, vm, lang, tr, th) { editInc = null } }
    editTr?.let { e -> TransferDialog(e, vm, lang, th, tr) { editTr = null } }
}
