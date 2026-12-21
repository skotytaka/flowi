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

    /** Plain "1234.5" form for text fields: no grouping, no trailing zeros. */
    fun toInputString(): String = toBigDecimal().stripTrailingZeros().toPlainString()

    override fun toString(): String = toBigDecimal().toPlainString()

    companion object {
        val ZERO = Money(0L)

        /** The largest amount one entry can have: 999,999,999,999.99. Keeps every sum far from overflowing. */
        const val MAX_MINOR = 99_999_999_999_999L

        /** False for amounts beyond [MAX_MINOR], in either direction. */
        fun inRange(minor: Long): Boolean = minor in -MAX_MINOR..MAX_MINOR

        fun sum(items: Iterable<Money>): Money = items.fold(ZERO) { a, b -> a + b }

        /**
         * Parse user input. Accepts "12", "12.5", "12,50" (comma as decimal
         * separator) and surrounding spaces. More than two decimals are
         * rounded half up. Returns null for anything that is not a number
         * or is larger than [MAX_MINOR].
         */
        fun parse(text: String): Money? {
            val s = text.trim().replace(',', '.')
            if (s.isEmpty() || s.count { it == '.' } > 1) return null
            if (!s.all { it.isDigit() || it == '.' || it == '-' }) return null
            val bd = s.toBigDecimalOrNull() ?: return null
            return runCatching {
                Money(bd.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact())
            }.getOrNull()?.takeIf { inRange(it.minor) }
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
}
