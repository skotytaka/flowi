package app.flowi.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.flowi.flowiViewModelFactory
import app.flowi.ui.budget.BudgetViewModel
import app.flowi.ui.entry.EntryExtrasFields
import app.flowi.ui.theme.AppThemeData
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import app.flowi.FlowiApplication
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.csv.CsvExportOptions
import app.flowi.ui.csv.CsvExportFields
import app.flowi.ui.csv.CsvImportContent
import androidx.compose.foundation.layout.Box
import app.flowi.domain.model.HomeBlock
import app.flowi.domain.model.HomeLayout
import app.flowi.ui.onboarding.ONBOARDING_PAGES
import app.flowi.ui.onboarding.Onboarding
import app.flowi.ui.settings.HomeLayoutEditor
import app.flowi.ui.smart.ConsentText
import app.flowi.ui.smart.ReviewList
import app.flowi.ui.smart.ReviewRow
import app.flowi.ui.smart.SmartInput
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType
import app.flowi.data.repository.DebtInput
import app.flowi.domain.plan.CategoryPlan
import app.flowi.domain.plan.RolloverMode
import app.flowi.ui.plan.DebtFields
import app.flowi.ui.plan.DebtList
import app.flowi.ui.plan.ForecastContent
import app.flowi.ui.plan.PlanDraft
import app.flowi.ui.plan.PlanFields
import androidx.compose.runtime.collectAsState
import app.flowi.ui.strings.kT
import app.flowi.ui.theme.kThemes
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Opens every screen and the main dialogs of the real app with real data, in
 * every theme and language, right to left and with the largest font. Fails on
 * any crash; the pictures in build/ui-shots are for looking at.
 *
 * One test method on purpose: the app's database is one per process.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class ScreensSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: FlowiApplication get() = ApplicationProvider.getApplicationContext()
    private val dir = File("build/ui-shots").apply { mkdirs() }
    private var settings by mutableStateOf(AppSettings(currency = "EUR", theme = kThemes.keys.first()))
    private var fontScale by mutableFloatStateOf(1f)

    /**
     * The "More details" part of the entry dialogs, outside a dialog: a dialog
     * with a text field never becomes idle under Robolectric (a plain Material
     * one neither).
     */
    private var fieldsOnly by mutableStateOf(false)

    @Composable private fun EntryFields(th: AppThemeData, tr: Map<String, String>) {
        val vm: BudgetViewModel = viewModel(factory = flowiViewModelFactory { BudgetViewModel(it) })
        var x by remember { mutableStateOf(EntryExtras()) }
        Column(Modifier.fillMaxSize().background(th.cardBg).verticalScroll(rememberScrollState()).padding(16.dp)) {
            EntryExtrasFields(x, vm, settings.language, th, tr, favourite = { QuickTemplate(0, TxnType.EXPENSE, null, null, null, "x") }) { x = it }
        }
    }

    /** The insides of the planning dialogs, one under the other. */
    private var planOnly by mutableStateOf(false)

    @Composable private fun PlanParts(th: AppThemeData, tr: Map<String, String>) {
        val vm: BudgetViewModel = viewModel(factory = flowiViewModelFactory { BudgetViewModel(it) })
        val data by vm.data.collectAsState()
        val plan by vm.plan.collectAsState()
        val lang = settings.language
        val holiday = data.categories.firstOrNull { it.name == "Holiday" } ?: return
        var draft by remember(holiday.id) { mutableStateOf(PlanDraft.of(holiday.plan)) }
        Column(Modifier.fillMaxSize().background(th.cardBg).verticalScroll(rememberScrollState()).padding(16.dp)) {
            plan?.let { ForecastContent(it.forecast, data, th, tr, "€") }
            DebtList(data.debts, lang, th, tr, {}) {}
            PlanFields(draft, holiday, CategoryKind.SAVING, data, th, tr, lang, "€") { draft = it }
            data.debts.firstOrNull()?.let { DebtFields(it, vm, lang, th, tr, {}, {}) }
        }
    }

    /** The insides of "type or say it" and the review of what was read. */
    private var smartOnly by mutableStateOf(false)

    @Composable private fun SmartParts(th: AppThemeData, tr: Map<String, String>) {
        val vm: BudgetViewModel = viewModel(factory = flowiViewModelFactory { BudgetViewModel(it) })
        val data by vm.data.collectAsState()
        val lang = settings.language
        var text by remember { mutableStateOf("") }
        val food = data.categories.firstOrNull { it.name == "Food" } ?: return
        var rows by remember {
            mutableStateOf(listOf(
                ReviewRow(0, EntryDraft(TxnType.EXPENSE, Money(12_50), food.id, null, "Lidl", "2026-12-20"), "12.5", null),
                ReviewRow(1, EntryDraft(TxnType.EXPENSE, Money(4_00), null, null, "Lidl", "2026-12-20"), "4", "USD"),
            ))
        }
        Column(Modifier.fillMaxSize().background(th.cardBg).verticalScroll(rememberScrollState()).padding(16.dp)) {
            SmartInput(text, true, lang, th, tr) { text = it }
            ConsentText(true, "Google Gemini", th, tr)
            ReviewList(rows, Money(20_00), tr["ai_err_net"], vm, data, lang, th, tr, attach = true, onAttach = {}) { rows = it }
        }
    }

    /** The first-start pages and the Home layout editor. */
    private var startOnly by mutableStateOf(false)

    @Composable private fun StartParts(th: AppThemeData, tr: Map<String, String>) {
        Column(Modifier.fillMaxSize().background(th.bg)) {
            Box(Modifier.weight(2f)) { Onboarding(settings, "Main", th, tr, {}, {}) { _, _ -> } }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { HomeLayoutEditor(HomeLayout().show(HomeBlock.PLAN, false), th, tr) {} }
        }
    }

    /** The import screen and the choices of an export. */
    private var csvOnly by mutableStateOf(false)

    @Composable private fun CsvParts(th: AppThemeData, tr: Map<String, String>) {
        val vm: BudgetViewModel = viewModel(factory = flowiViewModelFactory { BudgetViewModel(it) })
        val file = remember { "Statement\nDate;Amount;Description\n03.12.2026;-12,50;Market\n04.12.2026;-3,00;Coffee\n05.12.2026;900,00;Bonus\nsum;1;x".toByteArray() }
        Column(Modifier.fillMaxSize().background(th.bg)) {
            CsvImportContent(file, vm, settings.language, th, tr, Modifier.weight(2f), {}) {}
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { CsvExportFields(CsvExportOptions(), settings.language, th, tr) {} }
        }
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        val b = rule.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun s(key: String) = kT.getValue(settings.language).getValue(key)
    private fun tap(key: String) = rule.onAllNodes(hasText(s(key), substring = true) and hasClickAction()).onLast().performClick()

    private fun seed() = runBlocking {
        val c = app.container
        c.settings.setCurrency("EUR")
        c.budget.ensureUnallocated()
        val account = c.budget.ensureDefaultAccount()
        fun month(d: Int) = LocalDate.now().withDayOfMonth(d).toString()
        c.budget.saveCategory(null, "Food", CategoryMode.PERCENTAGE, 3000, Money.ZERO, false, CategoryKind.SPENDING)
        c.budget.saveCategory(null, "Rent", CategoryMode.MONTHLY, 0, Money(600_00), false, CategoryKind.SPENDING)
        c.budget.saveCategory(null, "Holiday", CategoryMode.PERCENTAGE, 2000, Money.ZERO, true, CategoryKind.SAVING)
        val cats = c.budget.snapshot().categories
        val food = cats.first { it.name == "Food" }.id
        c.budget.saveCategory(null, "Coffee", CategoryMode.PERCENTAGE, 0, Money.ZERO, false, CategoryKind.SPENDING, parentId = food)
        val tag = c.tags.getOrCreate("trip")!!
        c.budget.addIncome("Salary", Money(2000_00), month(1), account)
        c.budget.addExpense(food, Money(45_90), "Groceries", month(1), account, EntryExtras("weekly shop", listOf(tag), "Hlavná, Košice"))
        c.budget.addExpense(cats.first { it.name == "Rent" }.id, Money(600_00), "Rent", month(1), account)
        c.budget.saveCategory(cats.first { it.name == "Holiday" }.id, "Holiday", CategoryMode.PERCENTAGE, 2000, Money.ZERO, true, CategoryKind.SAVING,
            planning = CategoryPlan(RolloverMode.CARRY, goalTarget = Money(1500_00), goalDeadline = "2030-06-01", goalBefore = Money(320_00)))
        listOf(1L, 2L, 3L).forEach { m ->
            c.budget.addIncome("Salary", Money(1900_00), LocalDate.now().withDayOfMonth(1).minusMonths(m).toString(), account)
            repeat(4) { c.budget.addExpense(food, Money(20_00 + m * 100 + it * 50), "Market", LocalDate.now().withDayOfMonth(1).minusMonths(m).plusDays(it * 5L).toString(), account) }
        }
        val debt = c.plan.saveDebt(null, DebtInput(true, "Olha", Money(150_00), "EUR", dueDate = "2030-01-15", accountId = account))!!
        c.plan.addPayment(debt, Money(50_00), "", account)
        c.plan.saveDebt(null, DebtInput(false, "Ivan", Money(80_00), "EUR", note = "bike"))
        c.favourites.save(QuickTemplate(0, TxnType.EXPENSE, Money(3_50), food, null, "Coffee"))
        Unit
    }

    @Test fun `every screen opens in every theme and language`() {
        seed()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                FlowiThemed(settings) { th, tr ->
                    if (startOnly) StartParts(th, tr) else if (csvOnly) CsvParts(th, tr) else if (smartOnly) SmartParts(th, tr) else if (planOnly) PlanParts(th, tr) else if (fieldsOnly) EntryFields(th, tr) else FlowiApp(settings, th, tr)
                }
            }
        }
        rule.waitUntil(10_000) { rule.onAllNodes(hasText("Food", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        val variants = kThemes.keys.map { Triple(it, "en", 1f) } +
            kT.keys.filter { it != "en" }.map { Triple(kThemes.keys.first(), it, if (it == "ar") 1f else 1.5f) } +
            Triple(kThemes.keys.last(), "ar", 2f)
        variants.forEach { (theme, lang, font) ->
            settings = settings.copy(theme = theme, language = lang)
            fontScale = font
            listOf("budget", "stats", "history", "settings").forEach { tab ->
                tap(tab)
                shot("${theme}_${lang}_${font}_$tab")
            }
        }
        // an entry dialog with everything open, right to left and large
        listOf("ar" to 2f, "en" to 1f).forEach { (lang, font) ->
            settings = settings.copy(language = lang)
            fontScale = font
            tap("budget")
            // the list builds only what is on the screen
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("★ ", substring = true) and hasClickAction())
            shot("home_middle_$lang")
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("🎯", substring = true))
            shot("home_scrolled_$lang")
            tap("stats")
            rule.onAllNodes(hasText(s("ins_compare"))).onLast().performScrollTo()
            shot("insights_$lang")
            rule.onAllNodes(hasText(s("ins_local"))).onLast().performScrollTo()
            shot("insights_end_$lang")
            fieldsOnly = true
            tap("more_details")
            shot("entry_fields_$lang")
            rule.onAllNodes(hasText(s("photo_pick"))).onLast().performScrollTo()
            shot("entry_fields_end_$lang")
            fieldsOnly = false
            planOnly = true
            shot("plan_$lang")
            rule.onAllNodes(hasText(s("debt_remind"))).onLast().performScrollTo()
            shot("plan_end_$lang")
            planOnly = false
            smartOnly = true
            shot("smart_$lang")
            rule.onAllNodes(hasText(s("smart_need_category"))).onLast().performScrollTo()
            shot("smart_review_$lang")
            rule.onAllNodes(hasText(s("smart_attach"))).onLast().performScrollTo()
            shot("smart_end_$lang")
            smartOnly = false
            csvOnly = true
            rule.waitUntil(10_000) { rule.onAllNodes(hasText(s("csv_preview"))).fetchSemanticsNodes().isNotEmpty() }
            shot("csv_$lang")
            rule.onAllNodes(hasText(s("csv_which"))).onLast().performScrollTo()
            shot("csv_columns_$lang")
            rule.onAllNodes(hasText(s("csv_bad_date"), substring = true)).onLast().performScrollTo()
            shot("csv_preview_$lang")
            csvOnly = false
            startOnly = true
            repeat(ONBOARDING_PAGES) { page ->
                shot("start${page}_$lang")
                if (page < ONBOARDING_PAGES - 1) tap("next")
            }
            startOnly = false
        }
    }
}
