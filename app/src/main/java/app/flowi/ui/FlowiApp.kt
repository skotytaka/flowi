@file:OptIn(ExperimentalMaterial3Api::class)

package app.flowi.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import app.flowi.ui.components.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.lifecycle.viewmodel.compose.viewModel
import app.flowi.flowiViewModelFactory
import app.flowi.domain.model.AppSettings
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.budget.HomeScreen
import app.flowi.ui.components.LocalHideAmounts
import app.flowi.ui.components.LocalLanguage
import app.flowi.ui.dialogs.IncomeDialog
import app.flowi.ui.dialogs.SpendDialog
import app.flowi.ui.dialogs.SplitExpenseDialog
import app.flowi.ui.history.HistoryScreen
import app.flowi.ui.settings.SettingsScreen
import app.flowi.ui.settings.SettingsViewModel
import app.flowi.ui.stats.StatsScreen
import app.flowi.ui.stats.StatsViewModel
import app.flowi.domain.currency.Currencies
import app.flowi.ui.accounts.TransferDialog
import androidx.compose.runtime.collectAsState
import app.flowi.ui.accounts.flowArrow
import app.flowi.ui.strings.kT
import app.flowi.ui.smart.SmartEntryDialog
import app.flowi.ui.strings.t
import app.flowi.ui.theme.AppThemeData
import app.flowi.ui.theme.flowiLogoRes
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kGood
import app.flowi.ui.theme.kThemes

/** Theme and translations around the app. */
@Composable
fun FlowiThemed(settings: AppSettings, content: @Composable (AppThemeData, Map<String, String>) -> Unit) {
    // Animated theme: switching themes cross-fades every color in the app
    val base = kThemes[settings.theme] ?: kThemes.getValue("black")
    val th = AppThemeData(
        bg     = animateColorAsState(base.bg,     tween(350), label = "thBg").value,
        fg     = animateColorAsState(base.fg,     tween(350), label = "thFg").value,
        cardBg = animateColorAsState(base.cardBg, tween(350), label = "thCard").value,
        accent = animateColorAsState(base.accent, tween(350), label = "thAccent").value
    )
    val tr = kT[settings.language] ?: kT.getValue("en")

    // dark status-bar and navigation icons on light themes, light ones on dark themes
    val activity = LocalActivity.current
    val lightBars = base.bg.luminance() > 0.5f
    if (activity != null) SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).run {
            isAppearanceLightStatusBars = lightBars; isAppearanceLightNavigationBars = lightBars
        }
    }

    // Arabic is laid out right to left, every other language left to right,
    // whatever the phone's own language is.
    val direction = if (settings.language == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr

    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(
            background = th.bg, surface = th.cardBg,
            primary = th.accent, onBackground = th.fg, onSurface = th.fg,
            // the default colors have a lilac tint that no Flowi theme has
            surfaceTint = th.cardBg, outline = th.fg.copy(alpha = 0.35f), outlineVariant = th.fg.copy(alpha = 0.2f), onSurfaceVariant = th.fg.copy(alpha = 0.7f),
            surfaceContainerLowest = th.cardBg, surfaceContainerLow = th.cardBg, surfaceContainer = th.cardBg, surfaceContainerHigh = th.cardBg, surfaceContainerHighest = th.cardBg
        )
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalHideAmounts provides settings.hideAmounts, LocalLanguage provides settings.language) {
            content(th, tr)
        }
    }
}

/**
 * Shown instead of the app when the 0.9.7 data could not be moved into the
 * database. The old data is untouched; the user can save it as a file
 * (and import it later) or try again.
 */
@Composable
fun MigrationFailedScreen(error: String, th: AppThemeData, tr: Map<String, String>, onExport: () -> Unit, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(th.bg).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(t(tr, "migration_failed").replace("{error}", error), color = th.fg, fontSize = 15.sp)
        Button(
            onClick = onExport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = th.accent, contentColor = th.bg),
            shape = RoundedCornerShape(14.dp)
        ) { Text(t(tr, "export_old_data"), fontWeight = FontWeight.SemiBold) }
        Button(
            onClick = onRetry, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = th.cardBg, contentColor = th.fg),
            shape = RoundedCornerShape(14.dp)
        ) { Text(t(tr, "retry"), fontWeight = FontWeight.SemiBold) }
    }
}

// ── Root app: bottom navigation + quick-add FAB + animated screen switching ──

@Composable
fun FlowiApp(settings: AppSettings, th: AppThemeData, tr: Map<String, String>) {
    val budgetVm: BudgetViewModel     = viewModel(factory = flowiViewModelFactory { BudgetViewModel(it) })
    val statsVm: StatsViewModel       = viewModel(factory = flowiViewModelFactory { StatsViewModel(it) })
    val settingsVm: SettingsViewModel = viewModel(factory = flowiViewModelFactory { SettingsViewModel(it) })
    val lang = settings.language
    var tab          by rememberSaveable { mutableIntStateOf(0) }
    // a tapped notification: Home (inbox, budgets) or Settings (recurring)
    val openRequest by app.flowi.data.notify.OpenTarget.request.collectAsState()
    val budgetData by budgetVm.data.collectAsState()
    var fabOpen      by remember { mutableStateOf(false) }
    var quickIncome  by remember { mutableStateOf(false) }
    var quickExpense by remember { mutableStateOf(false) }
    var quickCategory by remember { mutableStateOf<Long?>(null) }    // from a category widget
    var smartText    by remember { mutableStateOf(false) }
    val loaded = budgetData.categories.isNotEmpty()      // "Unallocated" always exists
    LaunchedEffect(openRequest, loaded) {
        if (!loaded) return@LaunchedEffect               // a dialog needs the categories
        when (openRequest) {
            app.flowi.data.notify.OpenTarget.ADD_EXPENSE -> { quickCategory = app.flowi.data.notify.OpenTarget.category; quickExpense = true }
            app.flowi.data.notify.OpenTarget.ADD_INCOME -> quickIncome = true
            app.flowi.data.notify.OpenTarget.ADD_TEXT -> smartText = true
            app.flowi.data.notify.OpenTarget.HOME -> tab = 0
            app.flowi.data.notify.OpenTarget.RECURRING, app.flowi.data.notify.OpenTarget.SETTINGS -> tab = 3
        }
        app.flowi.data.notify.OpenTarget.request.value = null
    }
    var quickSplit   by remember { mutableStateOf(false) }   // v0.9.3
    var quickTransfer by remember { mutableStateOf(false) }
    var smartReceipt by remember { mutableStateOf(false) }
    val sym = Currencies.symbol(settings.currency)

    LaunchedEffect(tab) { fabOpen = false }

    // an app left open past midnight: months, "today" and what is safe to spend follow the new day
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { budgetVm.refreshToday(); delay(30_000) }
        }
    }

    // Undo after a delete: the snackbar stays about 5 seconds. A newer delete
    // replaces the offer (the older one stays deleted).
    val snackbar = remember { SnackbarHostState() }
    val currentTr by rememberUpdatedState(tr)
    // longer for people who set "time to take action" in the phone's accessibility settings
    val undoTime = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(5_000, containsIcons = false, containsText = true, containsControls = true) ?: 5_000
    val currentUndoTime by rememberUpdatedState(undoTime)
    LaunchedEffect(budgetVm) {
        launch {
            budgetVm.undoOffers.collectLatest { action ->
                // cancelling showSnackbar (timeout or a newer delete) dismisses it
                val result = withTimeoutOrNull(currentUndoTime) {
                    snackbar.showSnackbar(
                        t(currentTr, action.messageKey),
                        actionLabel = t(currentTr, "undo"),
                        duration = SnackbarDuration.Indefinite
                    )
                }
                if (result == SnackbarResult.ActionPerformed) budgetVm.undo(action)
            }
        }
        budgetVm.undoFailed.collect {
            snackbar.showSnackbar(t(currentTr, "undo_failed"), duration = SnackbarDuration.Short)
        }
    }

    Scaffold(
        containerColor = th.bg,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(
                    snackbarData   = data,
                    containerColor = th.cardBg,
                    contentColor   = th.fg,
                    actionColor    = th.accent,
                    shape          = RoundedCornerShape(14.dp)
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // v0.9.3: the avatar follows the theme (white on Matcha)
                        Image(
                            painter            = painterResource(flowiLogoRes(settings.theme)),
                            contentDescription = null,
                            contentScale       = ContentScale.Crop,
                            modifier           = Modifier.size(30.dp).clip(CircleShape)
                        )
                        Text(
                            t(tr, "app_name"),
                            fontWeight = FontWeight.Bold,
                            color      = th.fg,
                            fontSize   = 20.sp,
                            letterSpacing = (-0.5).sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = th.bg)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = th.cardBg, tonalElevation = 0.dp) {
                val labels = listOf(t(tr,"budget"), t(tr,"stats"), t(tr,"history"), t(tr,"settings"))
                labels.forEachIndexed { i, label ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick  = { tab = i },
                        icon = {
                            when (i) {
                                0    -> Icon(Icons.Default.Home, null, Modifier.size(22.dp))
                                1    -> BarChartIcon()
                                2    -> ListLinesIcon()
                                else -> Icon(Icons.Default.Settings, null, Modifier.size(22.dp))
                            }
                        },
                        label  = { app.flowi.ui.components.FitText(label, LocalContentColor.current, 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor   = th.accent,
                            selectedTextColor   = th.accent,
                            unselectedIconColor = th.fg.copy(alpha = 0.4f),
                            unselectedTextColor = th.fg.copy(alpha = 0.4f),
                            indicatorColor      = th.accent.copy(alpha = 0.14f)
                        )
                    )
                }
            }
        },
        floatingActionButton = {
            // Quick-add: the + expands into "Add Expense" / "Add Income"
            if (tab != 3) {
                Column(
                    // a phone held sideways is too low for the whole opened menu
                    Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FabItem(fabOpen, 110, "🧾", Color.Unspecified, t(tr, "smart_receipt"), th) { fabOpen = false; smartReceipt = true }
                    FabItem(fabOpen, 115, "✎", Color.Unspecified, t(tr, "smart_title"), th) { fabOpen = false; smartText = true }
                    // Transfers need two accounts
                    FabItem(fabOpen && budgetData.activeAccounts.size > 1, 120, flowArrow(), th.accent, t(tr, "add_transfer"), th) { fabOpen = false; quickTransfer = true }
                    FabItem(fabOpen, 140, "⇄", kBad, t(tr, "split_expense"), th) { fabOpen = false; quickSplit = true }
                    FabItem(fabOpen, 160, "↑", kGood, t(tr, "add_income"), th) { fabOpen = false; quickIncome = true }
                    FabItem(fabOpen, 200, "↓", kBad, t(tr, "add_expense"), th) { fabOpen = false; quickExpense = true }
                    FloatingActionButton(
                        onClick        = { fabOpen = !fabOpen },
                        containerColor = th.accent,
                        contentColor   = th.bg
                    ) {
                        val rot by animateFloatAsState(if (fabOpen) 45f else 0f, tween(220), label = "fabRot")
                        Icon(Icons.Default.Add, t(tr, if (fabOpen) "close" else "add_entry"), Modifier.rotate(rot))
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            // Screens slide toward the direction of navigation (mirrored in Arabic)
            val rtlSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val dir = (if (targetState > initialState) 1 else -1) * rtlSign
                    (slideInHorizontally(tween(260)) { dir * it / 10 } + fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(tween(200)) { -dir * it / 10 } + fadeOut(tween(160)))
                },
                label = "screen"
            ) { screen ->
                when (screen) {
                    0    -> HomeScreen(budgetVm, lang, th, tr, sym)
                    1    -> StatsScreen(statsVm, th, tr, sym)
                    2    -> HistoryScreen(budgetVm, lang, th, tr, sym)
                    else -> SettingsScreen(settingsVm, budgetVm, th, tr)
                }
            }
        }
    }

    // Quick-add dialogs (opened from the FAB, usable from any screen)
    if (quickIncome)  IncomeDialog(budgetVm, lang, tr, th) { quickIncome = false }
    if (quickExpense) SpendDialog(quickCategory?.takeIf { budgetData.category(it)?.isArchived == false }, budgetVm, lang, tr, th, sym) { quickExpense = false; quickCategory = null }
    if (quickSplit)   SplitExpenseDialog(budgetVm, lang, tr, th, sym) { quickSplit = false }
    if (smartText)    SmartEntryDialog(false, budgetVm, lang, tr, th) { smartText = false }
    if (smartReceipt) SmartEntryDialog(true, budgetVm, lang, tr, th) { smartReceipt = false }
    if (quickTransfer) TransferDialog(null, budgetVm, lang, th, tr) { quickTransfer = false }
}

/** One line of the opened + menu. The button's own text is not read out by screen readers, so it is named here. */
@Composable
private fun FabItem(visible: Boolean, enterMs: Int, icon: String, iconColor: Color, label: String, th: AppThemeData, onClick: () -> Unit) = AnimatedVisibility(
    visible = visible,
    enter   = fadeIn(tween(enterMs)) + slideInVertically(tween(enterMs)) { it / 3 },
    exit    = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 3 }
) {
    ExtendedFloatingActionButton(
        text           = { Text(label, fontSize = 13.sp) },
        icon           = { Text(icon, Modifier.clearAndSetSemantics {}, color = iconColor, fontWeight = FontWeight.Bold) },
        onClick        = onClick,
        modifier       = Modifier.semantics { contentDescription = label },
        containerColor = th.cardBg,
        contentColor   = th.fg
    )
}

// ── Custom nav icons (drawn, so no extra icon dependency is needed) ──────────
// Mirrored in right-to-left layouts, like the auto-mirrored Material icons.

@Composable
private fun Modifier.mirrorInRtl(): Modifier =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) this.graphicsLayer { scaleX = -1f } else this

@Composable
fun BarChartIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp).mirrorInRtl()) {
        val w  = size.width / 5
        val cr = CornerRadius(w / 2, w / 2)
        drawRoundRect(color, Offset(0f,     size.height * 0.45f), Size(w, size.height * 0.55f), cr)
        drawRoundRect(color, Offset(w * 2,  size.height * 0.20f), Size(w, size.height * 0.80f), cr)
        drawRoundRect(color, Offset(w * 4,  0f),                  Size(w, size.height),          cr)
    }
}

@Composable
fun ListLinesIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(22.dp).mirrorInRtl()) {
        val h  = size.height / 6
        val cr = CornerRadius(h / 2, h / 2)
        drawRoundRect(color, Offset(0f, size.height * 0.08f), Size(size.width,         h), cr)
        drawRoundRect(color, Offset(0f, size.height * 0.42f), Size(size.width * 0.78f, h), cr)
        drawRoundRect(color, Offset(0f, size.height * 0.76f), Size(size.width * 0.56f, h), cr)
    }
}
