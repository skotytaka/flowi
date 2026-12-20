package app.flowi.domain.currency

import java.util.Locale

/** A currency Flowi supports: ISO code, symbol, and decimals (from java.util.Currency). */
data class CurrencyInfo(val code: String, val symbol: String, val digits: Int)

/**
 * The currency table. Adding a currency is one line in [table].
 *
 * Amounts are stored in hundredths for every currency (Money.minor), so a
 * currency may have at most 2 decimals; one with fewer is rounded to its own
 * decimals on conversion.
 */
object Currencies {
    private val table = listOf(
        "USD" to "$",
        "EUR" to "€",
        "UAH" to "₴",
        "GBP" to "£",
        "PLN" to "zł",
        "CZK" to "Kč",
        "IDR" to "Rp",
    )

    val all: List<CurrencyInfo> = table.map { (code, symbol) ->
        CurrencyInfo(code, symbol, java.util.Currency.getInstance(code).defaultFractionDigits.coerceIn(0, 2))
    }

    val codes: List<String> = all.map { it.code }

    const val DEFAULT = "USD"

    /** The names 0.9.x and 1.0.0-alpha01..03 stored instead of codes. */
    val LEGACY_NAMES = mapOf(
        "Dollar" to "USD", "Euro" to "EUR", "Hryvnia" to "UAH", "Pound" to "GBP",
        "Zloty" to "PLN", "Koruna" to "CZK", "Rupiah" to "IDR",
    )

    fun of(code: String): CurrencyInfo = all.firstOrNull { it.code == code } ?: CurrencyInfo(code, code, 2)

    fun symbol(code: String): String = of(code).symbol

    fun digits(code: String): Int = of(code).digits

    fun isSupported(code: String): Boolean = code in codes

    /** A stored currency value (ISO code or old name) as an ISO code; unknown → [DEFAULT]. */
    fun normalize(value: String?): String = when {
        value == null -> DEFAULT
        value in codes -> value
        else -> LEGACY_NAMES[value] ?: value.uppercase(Locale.ROOT).takeIf { it in codes } ?: DEFAULT
    }

    /** "Euro" in English, "євро" in Ukrainian... from the phone's currency data. */
    fun displayName(code: String, language: String): String =
        runCatching { java.util.Currency.getInstance(code).getDisplayName(Locale.forLanguageTag(language)) }
            .getOrDefault(code)
}
