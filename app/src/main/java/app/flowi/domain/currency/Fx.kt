package app.flowi.domain.currency

import app.flowi.domain.model.Money
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 1 [base] = [rate] [quote] on [date] (yyyy-MM-dd). */
data class FxRate(
    val base: String,
    val quote: String,
    val rate: BigDecimal,
    val date: String,
    val isManual: Boolean = false,
    val fetchedAt: Long = 0L,
)

/** A rate found for a conversion, with the date it was published for. */
data class RateQuote(val rate: BigDecimal, val date: String, val manual: Boolean)

/**
 * All known exchange rates. Lookups never invent a rate: when nothing links
 * two currencies the answer is null (never 1:1).
 *
 * For a pair, a manual rate always wins (until it is cleared). Otherwise the
 * downloaded rate published on the given date or the last one before it; with
 * no such rate, the latest one. Inverse pairs and a common base
 * (USD→EUR→UAH) are used when there is no direct rate.
 */
class FxTable(rates: List<FxRate>) {

    private val manual: Map<Pair<String, String>, FxRate> =
        rates.filter { it.isManual && it.rate.signum() > 0 }
            .groupBy { it.base to it.quote }
            .mapValues { (_, l) -> l.maxWith(compareBy({ it.date }, { it.fetchedAt })) }

    /** Fetched rates per pair, oldest date first. */
    private val series: Map<Pair<String, String>, List<FxRate>> =
        rates.filter { !it.isManual && it.rate.signum() > 0 }
            .groupBy { it.base to it.quote }
            .mapValues { (_, l) -> l.sortedBy { it.date } }

    private val currencies: List<String> =
        (rates.flatMap { listOf(it.base, it.quote) } + Currencies.codes).distinct()

    val isEmpty: Boolean get() = manual.isEmpty() && series.isEmpty()

    /** Date of the newest downloaded rate, or null. */
    val latestFetchedDate: String? get() = series.values.mapNotNull { it.lastOrNull()?.date }.maxOrNull()

    fun manualRates(): List<FxRate> = manual.values.sortedWith(compareBy({ it.base }, { it.quote }))

    /** The rate to turn 1 [from] into [to] for [date] (null date = latest). */
    fun rate(from: String, to: String, date: String? = null): RateQuote? {
        if (from == to) return RateQuote(BigDecimal.ONE, date ?: "", manual = false)
        direct(from, to, date)?.let { return it }
        // via a common currency: from → via → to
        var best: RateQuote? = null
        for (via in currencies) {
            if (via == from || via == to) continue
            val a = direct(from, via, date) ?: continue
            val b = direct(via, to, date) ?: continue
            val q = RateQuote(a.rate.multiply(b.rate, MC), minOf(a.date, b.date), a.manual || b.manual)
            // prefer the most recent legs, then manual ones
            if (best == null || q.date > best.date || (q.date == best.date && q.manual && !best.manual)) best = q
        }
        return best
    }

    private fun direct(from: String, to: String, date: String?): RateQuote? {
        manual[from to to]?.let { return RateQuote(it.rate, it.date, manual = true) }
        manual[to to from]?.let { return RateQuote(BigDecimal.ONE.divide(it.rate, MC), it.date, manual = true) }
        pick(series[from to to], date)?.let { return RateQuote(it.rate, it.date, manual = false) }
        pick(series[to to from], date)?.let { return RateQuote(BigDecimal.ONE.divide(it.rate, MC), it.date, manual = false) }
        return null
    }

    /** The rate for [date] or the last one before it; with none before, the latest. */
    private fun pick(list: List<FxRate>?, date: String?): FxRate? {
        if (list.isNullOrEmpty()) return null
        if (date == null) return list.last()
        return list.lastOrNull { it.date <= date } ?: list.last()
    }

    companion object {
        /** Precision for rate arithmetic (amounts are rounded once, at the end). */
        val MC = MathContext(20, RoundingMode.HALF_EVEN)

        val EMPTY = FxTable(emptyList())

        /**
         * [amount] (hundredths) times [rate], rounded half up to [digits]
         * decimals of the target currency, back in hundredths.
         */
        fun convert(amount: Money, rate: BigDecimal, digits: Int): Money {
            val v = BigDecimal.valueOf(amount.minor, 2).multiply(rate, MC).setScale(digits.coerceIn(0, 2), RoundingMode.HALF_UP)
            return Money(v.movePointRight(2).longValueExact())
        }
    }
}

/** A converted amount and the rate used (null rate date: same currency). */
data class Converted(val amount: Money, val rate: RateQuote?)

/**
 * Converts amounts into the main currency. A missing rate gives null; callers
 * list such amounts separately and mark totals incomplete.
 */
class MoneyConverter(val main: String, val table: FxTable) {

    /** [amount] in [currency] on [date] (null = latest) in the main currency. */
    fun toMain(amount: Money, currency: String, date: String? = null): Money? = convert(amount, currency, date)?.amount

    fun convert(amount: Money, currency: String, date: String? = null, target: String = main): Converted? {
        if (currency == target) return Converted(amount, null)
        val q = table.rate(currency, target, date) ?: return null
        return Converted(FxTable.convert(amount, q.rate, Currencies.digits(target)), q)
    }

    /** True when [currency] can be converted at all. */
    fun canConvert(currency: String): Boolean = currency == main || table.rate(currency, main) != null

    companion object {
        fun identity(main: String) = MoneyConverter(main, FxTable.EMPTY)
    }
}

/** Parses a rate typed by the user ("48,5" or "48.5"). Null unless positive. */
fun parseRate(text: String): BigDecimal? {
    val s = text.trim().replace(',', '.')
    if (s.isEmpty() || !s.all { it.isDigit() || it == '.' } || s.count { it == '.' } > 1) return null
    return s.toBigDecimalOrNull()?.takeIf { it.signum() > 0 && it < BigDecimal("1000000000") }
}

/** A rate for display: up to 6 significant decimals, no trailing zeros. */
fun formatRate(rate: BigDecimal): String {
    val scaled = if (rate >= BigDecimal.ONE) rate.setScale(4, RoundingMode.HALF_UP) else rate.round(MathContext(6, RoundingMode.HALF_UP))
    return scaled.stripTrailingZeros().toPlainString()
}
