package app.flowi.ui.strings

import app.flowi.domain.model.Money
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Numbers and dates as people write them in the app's language, which may
 * be another one than the phone's. Arabic keeps the digits 0-9, as Flowi
 * always did, so that amounts look the same as in the text fields.
 */
object Formats {
    fun locale(language: String): Locale = Locale.forLanguageTag(if (language == "ar") "ar-u-nu-latn" else language)

    /** "1,234.50" in English, "1.234,50" in German, "1 234,50" in Ukrainian and Slovak. */
    fun number(m: Money, language: String): String = decimal("#,##0.00", language).format(m.toBigDecimal())

    /** Without cents, rounded half up. */
    fun whole(m: Money, language: String): String = decimal("#,##0", language).format(m.toBigDecimal().setScale(0, RoundingMode.HALF_UP))

    private fun decimal(pattern: String, language: String): DecimalFormat {
        val s = DecimalFormatSymbols.getInstance(locale(language))
        s.zeroDigit = '0'
        s.minusSign = '-'
        if (language == "ar") { s.decimalSeparator = '.'; s.groupingSeparator = ',' }
        return DecimalFormat(pattern, s)
    }

    private val arabicDate = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

    /**
     * "20 Dec 2026" for yyyy-MM-dd; anything else stays as it is. In Arabic
     * 20/12/2026, kept in one piece: beside a Latin word it would fall apart.
     */
    fun date(iso: String, language: String): String = runCatching {
        if (language == "ar") return "\u2066${arabicDate.format(LocalDate.parse(iso))}\u2069"
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale(language)).format(LocalDate.parse(iso)).replace(' ', '\u00A0')   // never breaks the line
    }.getOrDefault(iso)
}

/**
 * Plural forms after the CLDR rules for whole numbers: "1 day", "2 days",
 * but "1 день", "2 дні", "5 днів" and up to six forms in Arabic.
 */
object Plurals {
    fun form(language: String, n: Long): String {
        val a = Math.abs(n)
        return when (language) {
            "zh" -> "other"
            "uk" -> when {
                a % 10 == 1L && a % 100 != 11L -> "one"
                a % 10 in 2..4 && a % 100 !in 12..14 -> "few"
                else -> "many"
            }
            "sk" -> when (a) { 1L -> "one"; in 2..4 -> "few"; else -> "other" }
            "ar" -> when {
                a == 0L -> "zero"
                a == 1L -> "one"
                a == 2L -> "two"
                a % 100 in 3..10 -> "few"
                a % 100 in 11..99 -> "many"
                else -> "other"
            }
            else -> if (a == 1L) "one" else "other"
        }
    }

    /** The forms a language needs. */
    fun forms(language: String): List<String> = when (language) {
        "zh" -> listOf("other")
        "uk" -> listOf("one", "few", "many")
        "sk" -> listOf("one", "few", "other")
        "ar" -> listOf("zero", "one", "two", "few", "many", "other")
        else -> listOf("one", "other")
    }
}

/** The text of [key] for [n] things, with {n} filled in. The forms are in [kPlurals]. */
fun plural(tr: Map<String, String>, key: String, n: Long): String {
    val language = tr["language_code"] ?: "en"
    val forms = kPlurals[key]?.get(language)
    val text = forms?.get(Plurals.form(language, n)) ?: forms?.get("other") ?: forms?.values?.last() ?: t(tr, key)
    return text.replace("{n}", "$n")
}

fun plural(tr: Map<String, String>, key: String, n: Int): String = plural(tr, key, n.toLong())
