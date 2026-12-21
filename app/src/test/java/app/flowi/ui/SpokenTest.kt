package app.flowi.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.flowi.domain.model.Money
import app.flowi.ui.components.AccordionSection
import app.flowi.ui.components.AmountMasker
import app.flowi.ui.components.HistoryRow
import app.flowi.ui.components.Spoken
import app.flowi.ui.components.SquareOptionRow
import app.flowi.ui.strings.kT
import app.flowi.ui.theme.kBad
import app.flowi.ui.theme.kThemes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpokenTest {
    @get:Rule val rule = createComposeRule()

    private fun say(minor: Long, sym: String, language: String, hidden: Boolean = false) = Spoken.of(AmountMasker.text(Money(minor), sym, hidden, language), language)

    @Test fun `amounts are said in words`() {
        assertEquals("12 euros 50 cents", say(12_50, "€", "en"))
        assertEquals("1 euro 1 cent", say(1_01, "€", "en"))
        assertEquals("1234567 dollars", say(1_234_567_00, "$", "en"))
        assertEquals("5 cents", say(5, "€", "en"))
        assertEquals("0 euros", say(0, "€", "en"))
        assertEquals("minus 3 pounds 20 pence", say(-3_20, "£", "en"))
        assertEquals("1234 гривні 21 копійка", say(1234_21, "₴", "uk"))
        assertEquals("1234 Euro 50 Cent", say(1234_50, "€", "de"))
        assertEquals("2 koruny 5 halierov", say(2_05, "Kč", "sk"))
        assertEquals("يوروان 50 سنتاً", say(2_50, "€", "ar"))
        assertEquals("12 欧元 50 分", say(12_50, "€", "zh"))
    }

    @Test fun `sentences keep their words, hidden amounts stay hidden`() {
        assertEquals("Spent: 10 euros / 20 euros 50 cents", Spoken.of("Spent: 10.00\u00A0€ / 20.50\u00A0€", "en"))
        assertEquals("minus 7 euros", Spoken.of("−7.00\u00A0€", "en"))
        assertEquals("500 euros", Spoken.of("500€", "en"))
        assertEquals("hidden amount", say(12_50, "€", "en", hidden = true))
        assertNull(Spoken.of("20\u00A0Dec\u00A02026", "en"))
        assertNull(Spoken.of("Costs $", "en"))
        kT.keys.forEach { l ->
            listOf("$", "€", "₴", "£", "zł", "Kč", "Rp").forEach { sym ->
                assertTrue("$l $sym", say(1234_56, sym, l)!!.let { sym !in it && it.any(Char::isLetter) })
            }
        }
    }

    @Test fun `controls have names, states and large enough targets`() {
        val th = kThemes.getValue("matcha"); val tr = kT.getValue("en")
        var edited = 0
        rule.setContent {
            Column {
                HistoryRow("Food", "Market", "−12.50\u00A0€", kBad, th, tr, onEdit = { edited++ }, onDelete = {})
                SquareOptionRow("Euro", true, th) {}
                AccordionSection("Backup", "", expanded = false, th = th, onToggle = {}) {}
            }
        }
        listOf("Edit: Food", "Delete: Food").forEach { name ->
            rule.onNodeWithContentDescription(name).assertWidthIsAtLeast(32.dp)
        }
        rule.onNodeWithContentDescription("Edit: Food").performClick()
        assertEquals(1, edited)
        rule.onNode(hasContentDescription("minus 12 euros 50 cents")).assertExists()
        rule.onNodeWithText("Euro").assertIsSelected().assertHeightIsAtLeast(48.dp)
        assertTrue(SemanticsActions.Expand in rule.onNodeWithText("Backup").fetchSemanticsNode().config)
    }
}
