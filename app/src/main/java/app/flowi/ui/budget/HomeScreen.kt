@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui.budget

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import app.flowi.ui.components.Text
import app.flowi.ui.components.shown
import app.flowi.ui.components.HideAmountsButton
import app.flowi.ui.components.LocalHideAmounts
import androidx.compose.ui.Alignment
import app.flowi.ui.components.shownWhole
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import app.flowi.ui.components.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.model.Account
import app.flowi.ui.accounts.AccountDialog
import app.flowi.ui.rates.formatRateDate
import app.flowi.ui.favourites.FavouritesRow
import app.flowi.ui.recurring.InboxCard
import androidx.lifecycle.viewmodel.compose.viewModel
import app.flowi.flowiViewModelFactory
import app.flowi.ui.rates.ConverterDialog
import app.flowi.ui.rates.RatesViewModel
import app.flowi.ui.accounts.AccountsBlock
import app.flowi.ui.accounts.ManageAccountsDialog
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Percent
import app.flowi.ui.components.CategoryCard
import app.flowi.ui.components.DragDropState
import app.flowi.ui.components.PeriodChips
import app.flowi.ui.components.StatMini
import app.flowi.ui.components.SwipeActionButton
import app.flowi.ui.components.SwipeRevealBox
import app.flowi.ui.components.animateMoney
import app.flowi.ui.components.kCatKeyPrefix
import app.flowi.ui.dialogs.CategoryDialog
import app.flowi.ui.dialogs.ConfirmDialog
import app.flowi.domain.model.HomeBlock
import app.flowi.domain.model.Money
import app.flowi.ui.dialogs.IncomeDialog
import app.flowi.ui.dialogs.SpendDialog
import app.flowi.ui.plan.GoalLine
import app.flowi.ui.plan.PlanCard
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.delay

// ── Home (Budget) ─────────────────────────────────────────────────────────────

@Composable
fun HomeScreen(vm: BudgetViewModel, lang: String, th: AppThemeData, tr: Map<String, String>, sym: String) {
    val ui by vm.home.collectAsState()
    val plan by vm.plan.collectAsState()
    val summary = ui.summary ?: return
    val period  = ui.period
    val layout  = vm.settings.collectAsState().value.homeLayout
    var showIncome     by remember { mutableStateOf(false) }
    var showCategory   by remember { mutableStateOf(false) }
    var spendTarget    by remember { mutableStateOf<Long?>(null) }
    var editCategory   by remember { mutableStateOf<Category?>(null) }
    var deleteCategory by remember { mutableStateOf<Category?>(null) }
    var openSwipeKey   by remember { mutableStateOf<Long?>(null) }   // one swiped-open card at a time
    var accountDialog  by remember { mutableStateOf<Account?>(null) }
    var addAccount     by remember { mutableStateOf(false) }
    var manageAccounts by remember { mutableStateOf(false) }
    var showConverter  by remember { mutableStateOf(false) }
    val ratesVm: RatesViewModel = viewModel(factory = flowiViewModelFactory { RatesViewModel(it) })

    // v0.9.3: I follows the period filter — this month's / this year's income,
    // or total money for "all time". NI = I - fixed, percents share NI by ratio.
    // All of it is computed in BudgetCalculator, in exact cents.
    val pIncSum = summary.income
    val pExpSum = summary.expenses
    val lines   = remember(summary) { summary.lines.associateBy { it.category.id } }
    val unalloc = summary.unallocated

    // v0.9: categories follow the user's own drag & drop order. While a card
    // is dragged the order lives here and is saved once, when it is dropped.
    val order = remember { mutableStateListOf<Long>() }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(ui.data, dragging) {
        if (!dragging) { order.clear(); order.addAll(ui.data.active.map { it.id }) }
    }

    val pendingItems by vm.pending.collectAsState()
    val hasInbox = pendingItems.isNotEmpty()

    // Long-press drag & drop between category cards
    val listState = rememberLazyListState()
    val haptic    = LocalHapticFeedback.current
    val dragState = remember {
        DragDropState(
            listState      = listState,
            isDraggableKey = { key -> key is String && key.startsWith(kCatKeyPrefix) },
            onMove         = { from, to ->
                val f = order.indexOf(from.toLong()); val t = order.indexOf(to.toLong())
                if (f >= 0 && t >= 0) order.add(t, order.removeAt(f))
            }
        )
    }
    fun endDrag() {
        dragState.onDragStop()
        if (dragging) { vm.setCategoryOrder(order.toList()); dragging = false }
    }
    // Auto-scroll while a dragged card is held near the top/bottom edge
    LaunchedEffect(dragState.draggingKey) {
        while (dragState.draggingKey != null) {
            if (dragState.scrollSpeed != 0f) listState.scrollBy(dragState.scrollSpeed)
            delay(12)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state               = listState,
        contentPadding      = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "chips") {
            PeriodChips(
                listOf(
                    "all"   to t(tr,"period_all"),
                    "month" to t(tr,"period_month"),
                    "year"  to t(tr,"period_year")
                ),
                period.key, th
            ) { vm.setPeriod(BudgetPeriod.of(it)) }
        }

        fun balance() {
            // Gradient balance header with an animated counter. animateMoney lives
            // inside this item, so the count-up animation recomposes only this card.
            item(key = "balance") {
                val shownTotal = animateMoney(ui.total.amount)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(th.accent, th.accent.copy(alpha = 0.72f))))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            t(tr,"total_money"),
                            color = th.bg.copy(alpha = 0.75f),
                            fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        val hidden = LocalHideAmounts.current
                        HideAmountsButton(hidden, th.bg.copy(alpha = 0.85f), t(tr, if (hidden) "show_amounts" else "hide_amounts")) {
                            vm.setHideAmounts(!hidden)
                        }
                    }
                    Text(
                        (if (ui.total.isApproximate) "≈ " else "") + shownTotal.shown(sym),
                        color = th.bg, fontSize = 30.sp,
                        fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp
                    )
                    ui.total.oldestRateDate?.let { d ->
                        Text(t(tr, "total_rates_note").replace("{date}", formatRateDate(d, lang)),
                            color = th.bg.copy(alpha = 0.75f), fontSize = 11.sp)
                    }
                    if (!ui.total.isComplete) {
                        Text(
                            t(tr, "total_incomplete").replace("{accounts}",
                                ui.total.missing.joinToString(", ") { "${it.name} (${it.currency})" }),
                            color = th.bg, fontSize = 11.sp, fontWeight = FontWeight.Medium
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatMini("↑ ${pIncSum.shown(sym)}", t(tr,"income_lbl"), th.bg, Modifier.weight(1f))
                        StatMini("↓ ${pExpSum.shown(sym)}", t(tr,"expenses_lbl"), th.bg, Modifier.weight(1f))
                        StatMini("= ${(pIncSum - pExpSum).shown(sym)}", t(tr,"balance_lbl"), th.bg, Modifier.weight(1f))
                    }
                }
            }
        }

        fun alerts() {
            if (ui.unconverted.isNotEmpty()) {
                item(key = "unconverted") {
                    val currencies = ui.unconverted.mapNotNull { ui.data.account(it.accountId)?.currency }.distinct().joinToString(", ")
                    Text(
                        plural(tr, "entries_unconverted", ui.unconverted.size).replace("{currencies}", currencies),
                        color = kBad, fontSize = 12.sp, lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            if (hasInbox) item(key = "inbox") { InboxCard(vm, lang, th, tr, sym) }
        }

        fun accounts() {
            item(key = "accounts") {
                AccountsBlock(
                    data = ui.data, converter = ui.converter, th = th, tr = tr, language = lang,
                    onAdd = { addAccount = true }, onManage = { manageAccounts = true },
                    onConvert = { showConverter = true },
                    onToggleGroup = { g -> vm.setGroupCollapsed(g.id, !g.collapsed) },
                    onEdit = { accountDialog = it },
                )
            }
        }

        fun buttons() {
            item(key = "actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick   = { showIncome = true },
                        modifier  = Modifier.weight(1f).heightIn(min = 46.dp),
                        colors    = ButtonDefaults.buttonColors(containerColor = th.cardBg, contentColor = th.fg),
                        shape     = RoundedCornerShape(14.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp)
                    ) {
                        Icon(Icons.Default.Add, null, Modifier.size(16.dp), tint = kGood)
                        Spacer(Modifier.width(6.dp))
                        Text(t(tr,"add_income"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Button(
                        onClick   = { showCategory = true },
                        modifier  = Modifier.weight(1f).heightIn(min = 46.dp),
                        colors    = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
                        shape     = RoundedCornerShape(14.dp),
                        elevation = ButtonDefaults.buttonElevation(0.dp)
                    ) {
                        Icon(Icons.Default.Add, null, Modifier.size(16.dp), tint = th.bg)
                        Spacer(Modifier.width(6.dp))
                        Text(t(tr,"add_category"), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        fun categories() {
            items(order.toList(), key = { kCatKeyPrefix + it }) { id ->
                val line = lines[id] ?: return@items
                val cat  = line.category
                val modeStrRaw = when (cat.mode) {
                    CategoryMode.PERCENTAGE -> "${Percent.format(cat.valueBps)}%"
                    CategoryMode.MONTHLY    -> "${cat.fixedAmount.shownWhole(sym)}${t(tr,"per_month")}"
                    CategoryMode.ANNUAL     -> "${cat.fixedAmount.shownWhole(sym)}${t(tr,"per_year")}"
                    else                    -> ""
                }
                // v0.9.2: savings/fund categories get a small money-bag marker
                val modeStr    = if (cat.kind == CategoryKind.SAVING) "💰 $modeStrRaw" else modeStrRaw
                val itemKey    = kCatKeyPrefix + id
                val isDragging = dragState.draggingKey == itemKey

                SwipeRevealBox(
                    isOpen  = openSwipeKey == id,
                    enabled = true,
                    onOpen  = { openSwipeKey = id },
                    onClose = { if (openSwipeKey == id) openSwipeKey = null },
                    actions = {
                        SwipeActionButton(
                            icon = Icons.Default.Edit, label = t(tr,"edit"),
                            bg = th.accent, fg = th.bg
                        ) { openSwipeKey = null; editCategory = cat }
                        Spacer(Modifier.width(8.dp))
                        SwipeActionButton(
                            icon = Icons.Default.Delete, label = t(tr,"delete"),
                            bg = kBad, fg = Color.White
                        ) { openSwipeKey = null; deleteCategory = cat }
                    },
                    modifier = Modifier
                        .semantics {
                            fun step(by: Int): Boolean {
                                val from = order.indexOf(id); val to = from + by
                                if (from < 0 || to !in order.indices) return false
                                vm.setCategoryOrder(order.toMutableList().apply { add(to, removeAt(from)) })
                                return true
                            }
                            customActions = listOf(
                                CustomAccessibilityAction(t(tr, "edit")) { editCategory = cat; true },
                                CustomAccessibilityAction(t(tr, "delete")) { deleteCategory = cat; true },
                                CustomAccessibilityAction(t(tr, "move_up")) { step(-1) },
                                CustomAccessibilityAction(t(tr, "move_down")) { step(1) },
                            )
                        }
                        .then(
                            if (isDragging)
                                Modifier.zIndex(1f).graphicsLayer {
                                    translationY = dragState.draggingOffset
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                }
                            else
                                Modifier.zIndex(0f).animateItem()
                        )
                        .pointerInput(id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    openSwipeKey = null
                                    dragging = true
                                    dragState.onDragStart(kCatKeyPrefix + id)
                                },
                                onDragEnd    = { endDrag() },
                                onDragCancel = { endDrag() },
                                onDrag       = { change, amount ->
                                    change.consume()
                                    dragState.onDrag(amount.y)
                                }
                            )
                        }
                ) {
                    CategoryCard(
                        name       = cat.name,
                        modeStr    = modeStr,
                        alloc      = line.allocated,
                        spent      = line.spent,
                        sym        = sym,
                        th         = th,
                        tr         = tr,
                        onSpend    = { spendTarget = id },
                        isDragging = isDragging,
                        children   = ui.data.children(id).map { ch -> Triple(ch.id, ch.name, summary.spentByCategory[ch.id] ?: Money.ZERO) },
                        onSpendChild = { spendTarget = it },
                        carried    = line.carried,
                        goal       = plan?.goals?.get(id)?.let { g -> { GoalLine(g, lang, th, tr, sym) } },
                    )
                }
            }

            if (unalloc != null && (unalloc.allocated.isPositive || unalloc.spent.isPositive)) {
                item(key = "__unallocated__") {
                    CategoryCard(
                        name     = t(tr,"unallocated"),
                        modeStr  = "~",
                        alloc    = unalloc.allocated,
                        spent    = unalloc.spent,
                        sym      = sym,
                        th       = th,
                        tr       = tr,
                        onSpend  = { spendTarget = unalloc.category.id },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }

        // the user's order (Settings → Home screen); what needs attention follows the first part
        layout.visible.forEachIndexed { i, block ->
            when (block) {
                HomeBlock.BALANCE    -> balance()
                HomeBlock.PLAN       -> item(key = "plan") { PlanCard(vm, lang, th, tr, sym) }
                HomeBlock.ACCOUNTS   -> accounts()
                HomeBlock.FAVOURITES -> item(key = "favourites") { FavouritesRow(vm, lang, th, tr, sym) }
                HomeBlock.BUTTONS    -> buttons()
                HomeBlock.CATEGORIES -> categories()
            }
            if (i == 0) alerts()
        }
        if (layout.visible.isEmpty()) alerts()
    }

    // ── Dialogs ──
    if (showConverter) ConverterDialog(ratesVm, th, tr) { showConverter = false }
    if (addAccount) AccountDialog(null, vm, ui.currency, lang, th, tr) { addAccount = false }
    accountDialog?.let { a -> AccountDialog(a, vm, ui.currency, lang, th, tr) { accountDialog = null } }
    if (manageAccounts) ManageAccountsDialog(vm, ui.currency, th, tr, onEdit = { accountDialog = it }) { manageAccounts = false }
    if (showIncome)   IncomeDialog(vm, lang, tr, th) { showIncome = false }
    if (showCategory) CategoryDialog(null, vm, tr, th, sym, lang) { showCategory = false }
    editCategory?.let { c ->
        CategoryDialog(c, vm, tr, th, sym, lang) { editCategory = null }
    }
    deleteCategory?.let { c ->
        // with expenses: archived, they stay in history
        val children = ui.data.children(c.id)
        if (children.isEmpty()) ConfirmDialog(t(tr,"confirm_delete_category"), tr, th) { ok ->
            if (ok) vm.deleteCategory(c.id)
            deleteCategory = null
        } else DeleteParentDialog(c, children, tr, th) { action ->
            if (action != null) vm.deleteCategory(c.id, action)
            deleteCategory = null
        }
    }
    spendTarget?.let { target ->
        SpendDialog(target, vm, lang, tr, th, sym, period = period) { spendTarget = null }
    }
}

/** Deleting a category that has subcategories: move them up or take them along. */
@Composable
private fun DeleteParentDialog(
    c: Category, children: List<Category>, tr: Map<String, String>, th: AppThemeData, onResult: (app.flowi.data.repository.ChildrenAction?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onResult(null) },
        title = { Text(c.name, color = th.fg, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t(tr, "delete_parent_text").replace("{names}", children.joinToString(", ") { it.name }), color = th.fg, fontSize = 14.sp, lineHeight = 20.sp)
                TextButton(onClick = { onResult(app.flowi.data.repository.ChildrenAction.MOVE_UP) }) { Text(t(tr, "children_move_up"), color = th.accent) }
                TextButton(onClick = { onResult(app.flowi.data.repository.ChildrenAction.TOGETHER) }) { Text(t(tr, "children_together"), color = kBad) }
            }
        },
        confirmButton = { TextButton(onClick = { onResult(null) }) { Text(t(tr, "cancel"), color = th.fg.copy(alpha = 0.6f)) } },
        containerColor = th.cardBg, shape = RoundedCornerShape(24.dp)
    )
}
