package app.flowi.icons

import app.flowi.domain.model.Category
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.IconGuess
import app.flowi.domain.model.iconKey
import app.flowi.ui.accounts.accountIconKey
import app.flowi.ui.icons.kPickIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconGuessTest {
    @Test fun `common names get a fitting icon in every language`() {
        val expected = mapOf(
            "Groceries" to "groceries", "Food" to "food", "Rent" to "home", "Transport" to "bus", "Car" to "car", "Eating out" to "food", "Coffee & snacks" to "coffee",
            "Продукти" to "groceries", "Їжа" to "food", "Оренда квартири" to "home", "Транспорт" to "bus", "Здоров'я" to "health", "Подарунки" to "gift", "Розваги" to "games",
            "Зв'язок" to "phone", "Подушка безпеки" to "shield", "Кава" to "coffee", "Одяг" to "clothes",
            "Lebensmittel" to "groceries", "Miete" to "home", "Urlaub" to "travel", "Versicherungen" to "umbrella", "Kleidung" to "clothes",
            "طعام" to "food", "إيجار" to "home", "النقل" to "bus", "餐饮" to "food", "房租" to "home", "交通" to "bus",
            "Potraviny" to "groceries", "Bývanie" to "home", "Doprava" to "bus", "Darčeky" to "gift",
        )
        expected.forEach { (name, icon) -> assertEquals(name, icon, IconGuess.of(name)) }
    }

    @Test fun `parts of other words do not count`() {
        assertEquals("tag", IconGuess.of("Scarf"))
        assertEquals("tag", IconGuess.of("Misc"))
        assertEquals("tag", IconGuess.of(""))
        assertEquals("savings", IconGuess.of("Misc", CategoryKind.SAVING))
    }

    @Test fun `every icon the app can take exists, and a chosen one wins`() {
        val names = listOf("Groceries", "Coffee", "Beer", "Food", "Fuel", "Repair", "Car", "Bus", "Travel", "Rent", "Internet", "Phone", "Energy", "Subscriptions", "Insurance", "Emergency",
            "Investing", "Savings", "Taxes", "Health", "Sport", "Beauty", "Clothes", "Gifts", "Kids", "Pets", "Books", "Music", "Cinema", "Games", "Work", "Family", "Shopping", "Debt", "x")
        names.forEach { assertTrue(it, IconGuess.of(it) in kPickIcons) }
        val c = Category(1, "Food", CategoryMode.PERCENTAGE)
        assertEquals("food", c.iconKey)
        assertEquals("star", c.copy(icon = "star").iconKey)
        assertEquals("wallet", c.copy(name = "__unallocated__", isUnallocated = true).iconKey)
    }

    @Test fun `accounts keep their icons from earlier versions, and own emoji`() {
        mapOf("" to "card", "💳" to "card", "🏦" to "bank", "🐷" to "savings", "mi:cart" to "shopping", "mi:home" to "home", "mi:unknown" to "card").forEach { (old, key) ->
            assertEquals(old, key, accountIconKey(old))
            assertTrue(key in kPickIcons)
        }
        assertNull(accountIconKey("🚀"))
    }
}
