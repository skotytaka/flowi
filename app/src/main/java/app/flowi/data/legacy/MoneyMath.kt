package app.flowi.data.legacy

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Conversions between the legacy Double amounts (0.9.7) and the exact integer
 * units stored from 1.0.0 on.
 *
 * Money is stored as Long minor units (cents). Percent values are stored as
 * Int basis points (1% = 100 bps), so 33.5% is 3350 and the 100% cap is
 * exactly 10_000.
 *
 * Rounding is HALF_UP to two decimals, the same rule 0.9.7 used when it showed
 * an amount ("%.2f"), so what the user saw on screen is what gets stored.
 */
object MoneyMath {
    const val MINOR_PER_MAJOR = 100L
    const val BPS_PER_PERCENT = 100
    const val FULL_PERCENT_BPS = 100 * BPS_PER_PERCENT

    /** Double → cents. `BigDecimal.valueOf` uses the shortest decimal form, so 0.1 stays 0.1. */
    fun toMinor(value: Double): Long {
        require(value.isFinite()) { "Amount is not a finite number: $value" }
        return BigDecimal.valueOf(value)
            .setScale(2, RoundingMode.HALF_UP)
            .movePointRight(2)
            .longValueExact()
    }

    /** Cents → Double, only for the legacy UI model that still works in Double. */
    fun fromMinor(minor: Long): Double = BigDecimal.valueOf(minor, 2).toDouble()

    /** Percent (Double) → basis points, rounded HALF_UP to two decimals of a percent. */
    fun toBps(percent: Double): Int {
        require(percent.isFinite()) { "Percent is not a finite number: $percent" }
        return BigDecimal.valueOf(percent)
            .setScale(2, RoundingMode.HALF_UP)
            .movePointRight(2)
            .intValueExact()
    }

    fun fromBps(bps: Int): Double = BigDecimal.valueOf(bps.toLong(), 2).toDouble()

    /** True when converting [value] to cents changed it (it had sub-cent digits). */
    fun hadSubCentDigits(value: Double): Boolean =
        value.isFinite() && BigDecimal.valueOf(value).stripTrailingZeros().scale() > 2

    /** "1234.5" style, two decimals, ASCII digits, no grouping. For reports and logs. */
    fun formatMinor(minor: Long): String = BigDecimal.valueOf(minor, 2).toPlainString()
}
