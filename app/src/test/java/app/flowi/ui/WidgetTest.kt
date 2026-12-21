package app.flowi.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.glance.LocalContext
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.glance.testing.unit.hasTextEqualTo
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.notify.OpenTarget
import app.flowi.data.security.SecurityConfig
import app.flowi.domain.currency.FxTable
import app.flowi.domain.model.Account
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Txn
import app.flowi.domain.model.TxnType
import app.flowi.domain.plan.CategoryPlan
import app.flowi.ui.widget.AddWidget
import app.flowi.ui.widget.BalanceWidget
import app.flowi.ui.widget.CategoryWidget
import app.flowi.ui.widget.FlowiWidget
import app.flowi.ui.widget.GoalWidget
import app.flowi.ui.widget.SafeWidget
import app.flowi.ui.widget.WIDGET_CATEGORY
import app.flowi.ui.widget.WidgetState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xhdpi")
class WidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val today = LocalDate.of(2026, 12, 21)

    private val data = BudgetData(
        categories = listOf(
            Category(1, "Unallocated", CategoryMode.UNALLOCATED, isUnallocated = true),
            Category(2, "Food", CategoryMode.PERCENTAGE, valueBps = 3000),
            Category(3, "Holiday", CategoryMode.PERCENTAGE, valueBps = 1000, kind = CategoryKind.SAVING, plan = CategoryPlan(goalTarget = Money(1000_00), goalBefore = Money(400_00))),
        ),
        accounts = listOf(Account(1, "Main", currency = "EUR", startingBalance = Money(100_00))),
        txns = listOf(
            Txn(1, TxnType.INCOME, null, "Salary", Money(2000_00), "", date = "2026-12-01", accountId = 1),
            Txn(2, TxnType.EXPENSE, 2, "", Money(150_00), "Market", date = "2026-12-05", accountId = 1),
        ),
    )

    private fun state(s: AppSettings = AppSettings(currency = "EUR"), lock: SecurityConfig = SecurityConfig()) =
        WidgetState.of(data, s, FxTable.EMPTY, emptyList(), emptyList(), lock, today)

    @Test fun `widgets show Home's numbers`() {
        val s = state()
        assertEquals(Money(1950_00), s.total.amount)
        assertEquals(Money(450_00), s.line(2)!!.remaining)
        assertEquals(Money(400_00), s.goals.getValue(3).saved)
        assertEquals(11, s.safe.daysLeft)
        assertNull("a deleted category", s.line(99))
    }

    @Test fun `amounts are hidden by the eye, and by the lock unless allowed`() {
        val s = AppSettings(currency = "EUR")
        assertFalse(state(s).masked)
        assertTrue(state(s.copy(hideAmounts = true)).masked)
        assertTrue(state(s, SecurityConfig(lockEnabled = true)).masked)
        assertFalse(state(s, SecurityConfig(lockEnabled = true, amountsInWidgets = true)).masked)
        assertTrue("the eye wins", state(s.copy(hideAmounts = true), SecurityConfig(lockEnabled = true, amountsInWidgets = true)).masked)
    }

    private fun texts(w: FlowiWidget, s: WidgetState, category: Long?, size: DpSize = DpSize(260.dp, 100.dp), check: androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest.() -> Unit) = runGlanceAppWidgetUnitTest {
        setAppWidgetSize(size)
        setContext(context)
        setState(mutablePreferencesOf().apply { if (category != null) set(WIDGET_CATEGORY, category) })
        provideComposable { w.Themed(s) { with(w) { Content() } } }
        check()
    }

    @Test fun `each widget says what it should`() {
        texts(BalanceWidget(), state(), null) { onNode(hasTextEqualTo("1,950.00\u00A0€")).assertExists() }
        texts(BalanceWidget(), state(AppSettings(currency = "EUR", hideAmounts = true)), null) {
            onNode(hasTextEqualTo("••••\u00A0€")).assertExists()
            onNode(hasText("1,950")).assertDoesNotExist()
        }
        texts(CategoryWidget(), state(), 2) { onNode(hasText("450.00")).assertExists() }
        texts(GoalWidget(), state(), 3) { onNode(hasText("400.00\u00A0€ of 1,000.00")).assertExists() }
        texts(SafeWidget(), state(), null) { onNode(hasText("days left: 11")).assertExists() }
    }

    @Test fun `a tapped widget or tile leads to the right place`() {
        OpenTarget.from(OpenTarget.intent(context, OpenTarget.ADD_EXPENSE, 2))
        assertEquals(OpenTarget.ADD_EXPENSE, OpenTarget.request.value)
        assertEquals(2L, OpenTarget.category)
        OpenTarget.from(OpenTarget.intent(context, OpenTarget.ADD_INCOME))
        assertNull(OpenTarget.category)
        OpenTarget.request.value = null
        OpenTarget.from(Intent().putExtra(OpenTarget.EXTRA, "something else"))
        assertNull("unknown requests are ignored", OpenTarget.request.value)
    }

    /** Draws the real RemoteViews to app/build/ui-shots, to look at. */
    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    @Test fun `every widget draws in every theme`() = runBlocking {
        val dir = File("build/ui-shots").apply { mkdirs() }
        val widgets = listOf("balance" to BalanceWidget(), "safe" to SafeWidget(), "goal" to GoalWidget(), "category" to CategoryWidget(), "add" to AddWidget())
        listOf("matcha" to "en", "black" to "uk", "sakura" to "de", "cruel_angel" to "sk", "mandarin" to "ar").forEach { (theme, lang) ->
            val s = state(AppSettings(language = lang, theme = theme, currency = "EUR"))
            val all = Bitmap.createBitmap(560, widgets.size * 260, Bitmap.Config.ARGB_8888)
            widgets.forEachIndexed { i, (name, w) ->
                val size = DpSize(260.dp, if (i % 2 == 0) 110.dp else 64.dp)
                val state = mutablePreferencesOf().apply { set(WIDGET_CATEGORY, if (name == "goal") 3L else 2L) }
                val rv = GlanceRemoteViews().compose(context, size, state) { CompositionLocalProvider(LocalContext provides context) { w.Themed(s) { with(w) { Content() } } } }.remoteViews
                val v = rv.apply(context, FrameLayout(context))
                val (pw, ph) = (size.width.value * 2).toInt() to (size.height.value * 2).toInt()
                v.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
                v.layout(0, 0, pw, ph)
                val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                v.draw(Canvas(b))
                assertTrue("$name $theme is empty", (0 until pw step 7).any { x -> (0 until ph step 5).any { y -> b.getPixel(x, y) != 0 } })
                Canvas(all).drawBitmap(b, 20f, i * 260f + 20f, null)
            }
            File(dir, "widgets_$theme.png").outputStream().use { all.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
