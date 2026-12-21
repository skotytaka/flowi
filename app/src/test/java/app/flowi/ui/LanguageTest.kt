package app.flowi.ui

import app.flowi.domain.model.Money
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.Plurals
import app.flowi.ui.strings.kLanguageNames
import app.flowi.ui.strings.kPlurals
import app.flowi.ui.strings.kT
import app.flowi.ui.strings.plural
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LanguageTest {

    private val holes = Regex("\\{[a-z]+\\}")
    private fun holesIn(s: String) = holes.findAll(s).map { it.value }.toSortedSet()

    @Test fun `every language has every text, with the same placeholders`() {
        assertEquals(kLanguageNames.keys, kT.keys)
        val en = kT.getValue("en")
        kT.forEach { (lang, texts) ->
            assertEquals(lang, en.keys, texts.keys)
            assertEquals(lang, texts["language_code"])
            texts.forEach { (key, text) ->
                assertTrue("$lang $key is empty", text.isNotBlank())
                assertEquals("$lang $key", holesIn(en.getValue(key)), holesIn(text))
            }
        }
    }

    @Test fun `every counted text has the forms its language needs`() {
        kPlurals.forEach { (key, languages) ->
            assertEquals(key, kLanguageNames.keys, languages.keys)
            val wanted = holesIn(languages.getValue("en").getValue("other"))
            languages.forEach { (lang, forms) ->
                assertEquals("$key $lang", Plurals.forms(lang).toSet(), forms.keys)
                // the form for large numbers names every value; "one" may say the number in words
                assertEquals("$key $lang", wanted, holesIn(forms.values.last()))
                forms.forEach { (form, text) -> assertTrue("$key $lang $form", wanted.containsAll(holesIn(text))) }
            }
        }
    }

    @Test fun `plural forms follow the rules of each language`() {
        fun forms(lang: String, vararg n: Long) = n.map { Plurals.form(lang, it) }
        assertEquals(listOf("other", "one", "other"), forms("en", 0, 1, 2))
        assertEquals(listOf("many", "one", "few", "few", "many", "many", "many", "one", "few", "many", "one"), forms("uk", 0, 1, 2, 4, 5, 11, 12, 21, 22, 111, 101))
        assertEquals(listOf("other", "one", "few", "few", "other", "other", "other"), forms("sk", 0, 1, 2, 4, 5, 21, 22))
        assertEquals(listOf("zero", "one", "two", "few", "few", "many", "many", "other", "other", "few"), forms("ar", 0, 1, 2, 3, 10, 11, 99, 100, 102, 103))
        assertEquals(listOf("other", "other"), forms("zh", 1, 5))
        assertEquals("Každé 3 dni", plural(kT.getValue("sk"), "rec_every_n_days", 3))
        assertEquals("Кожні 5 днів", plural(kT.getValue("uk"), "rec_every_n_days", 5))
        assertEquals("كل يومين", plural(kT.getValue("ar"), "rec_every_n_days", 2))
    }

    @Test fun `numbers are written as in the app's language`() {
        val m = Money(123_456_750)
        assertEquals("1,234,567.50", Formats.number(m, "en"))
        assertEquals("1.234.567,50", Formats.number(m, "de"))
        assertEquals("1,234,567.50", Formats.number(m, "zh"))
        assertEquals("1,234,567.50", Formats.number(m, "ar"))
        listOf("uk", "sk").forEach { l ->
            assertEquals(l, "1 234 567,50", Formats.number(m, l).replace('\u00A0', ' ').replace('\u202F', ' '))
            assertTrue("$l: the line must not break inside a number", ' ' !in Formats.number(m, l))
        }
        assertEquals("-0.05", Formats.number(Money(-5), "en"))
        assertEquals("3", Formats.whole(Money(250), "en"))
    }

    @Test fun `dates are written as in the app's language, odd ones stay`() {
        kLanguageNames.keys.forEach { l ->
            val d = Formats.date("2026-12-20", l)
            assertTrue("$l $d", "2026" in d && "20" in d)
        }
        assertEquals("\u206620/12/2026\u2069", Formats.date("2026-12-20", "ar"))
        assertEquals("sometime", Formats.date("sometime", "en"))
        assertEquals("sometime", Formats.date("sometime", "ar"))
    }
}
