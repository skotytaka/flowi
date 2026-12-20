package app.flowi.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * An amount of money in minor units (cents). Never a floating-point number:
 * all budget math is exact integer arithmetic.
 */
@JvmInline
value class Money(val minor: Long) : Comparable<Money> {

    operator fun plus(other: Money) = Money(Math.addExact(minor, other.minor))
    operator fun minus(other: Money) = Money(Math.subtractExact(minor, other.minor))
    operator fun unaryMinus() = Money(Math.negateExact(minor))
    operator fun times(n: Int) = Money(Math.multiplyExact(minor, n.toLong()))
    override fun compareTo(other: Money) = minor.compareTo(other.minor)

    val isZero: Boolean get() = minor == 0L
    val isPositive: Boolean get() = minor > 0L
    val isNegative: Boolean get() = minor < 0L

    fun coerceAtLeastZero() = if (minor < 0) ZERO else this
    fun abs() = if (minor < 0) -this else this

    /** Exact decimal value, e.g. 1234 → 12.34. */
    fun toBigDecimal(): BigDecimal = BigDecimal.valueOf(minor, 2)

    /**
     * Two decimals, formatted like 0.9.7 did ("%.2f" in the phone's locale).
     * Locale-aware number formatting comes in a later phase.
     */
    fun format(): String = "%.2f".format(toBigDecimal())

    /** Whole units, rounded half up ("%.0f" in 0.9.7). */
    fun formatWhole(): String = "%.0f".format(toBigDecimal().setScale(0, RoundingMode.HALF_UP))

    /** Plain "1234.5" form for text fields: no grouping, no trailing zeros. */
    fun toInputString(): String = toBigDecimal().stripTrailingZeros().toPlainString()

    override fun toString(): String = toBigDecimal().toPlainString()

    companion object {
        val ZERO = Money(0L)

        fun sum(items: Iterable<Money>): Money = items.fold(ZERO) { a, b -> a + b }

        /**
         * Parse user input. Accepts "12", "12.5", "12,50" (comma as decimal
         * separator) and surrounding spaces. More than two decimals are
         * rounded half up. Returns null for anything that is not a number.
         */
        fun parse(text: String): Money? {
            val s = text.trim().replace(',', '.')
            if (s.isEmpty() || s.count { it == '.' } > 1) return null
            if (!s.all { it.isDigit() || it == '.' || it == '-' }) return null
            val bd = s.toBigDecimalOrNull() ?: return null
            return runCatching {
                Money(bd.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact())
            }.getOrNull()
        }
    }
}

inline fun <T> Iterable<T>.sumMoney(selector: (T) -> Money): Money {
    var total = 0L
    for (e in this) total = Math.addExact(total, selector(e).minor)
    return Money(total)
}

/** Percent in basis points (1% = 100 bps, 100% = 10 000 bps). */
object Percent {
    const val FULL_BPS = 10_000

    /** "33.5" → 3350. More than two decimals are rounded half up. Null if not a number. */
    fun parseBps(text: String): Int? {
        val s = text.trim().replace(',', '.')
        if (s.isEmpty() || !s.all { it.isDigit() || it == '.' }) return null
        val bd = s.toBigDecimalOrNull() ?: return null
        return runCatching { bd.setScale(2, RoundingMode.HALF_UP).movePointRight(2).intValueExact() }.getOrNull()
    }

    /** 3350 → "33.5", 5000 → "50". */
    fun format(bps: Int): String = BigDecimal.valueOf(bps.toLong(), 2).stripTrailingZeros().toPlainString()

    /** Integer part of the percent, as 0.9.7 showed it on category cards ("33%"). */
    fun formatWhole(bps: Int): String = (bps / 100).toString()
}
