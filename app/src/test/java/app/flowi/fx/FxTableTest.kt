package app.flowi.fx

import app.flowi.domain.currency.FxRate
import app.flowi.domain.currency.FxTable
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.currency.parseRate
import app.flowi.domain.model.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class FxTableTest {

    private fun r(base: String, quote: String, rate: String, date: String, manual: Boolean = false) =
        FxRate(base, quote, BigDecimal(rate), date, manual)

    private val table = FxTable(listOf(
        r("EUR", "UAH", "48.839", "2026-12-14"),
        r("EUR", "UAH", "48.476", "2026-12-20"),
        r("EUR", "USD", "1.0781", "2026-12-14"),
        r("EUR", "USD", "1.0709", "2026-12-21"),
        r("EUR", "IDR", "19730", "2026-12-20"),
    ))

    @Test fun `same currency needs no rate`() {
        val c = MoneyConverter("EUR", FxTable.EMPTY)
        assertEquals(Money(12_34), c.toMain(Money(12_34), "EUR"))
    }

    @Test fun `a missing rate is null, never 1 to 1`() {
        assertNull(MoneyConverter("EUR", FxTable.EMPTY).toMain(Money(100_00), "USD"))
        assertNull(MoneyConverter("EUR", table).toMain(Money(100_00), "GBP"))
        assertFalse(MoneyConverter("EUR", table).canConvert("GBP"))
        assertTrue(MoneyConverter("EUR", table).canConvert("UAH"))
    }

    @Test fun `direct rate, half up to the target's cents`() {
        // 100 EUR * 48.476 = 4847.60 UAH
        assertEquals(Money(4847_60), MoneyConverter("UAH", table).toMain(Money(100_00), "EUR"))
        // 0.01 EUR * 1.0709 = 0.010709 → 0.01
        assertEquals(Money(1), MoneyConverter("USD", table).toMain(Money(1), "EUR"))
        // 0.05 EUR * 48.476 = 2.4238 → 2.42; 0.07 * 48.476 = 3.39332 → 3.39
        assertEquals(Money(2_42), MoneyConverter("UAH", table).toMain(Money(5), "EUR"))
    }

    @Test fun `inverse rate`() {
        // 4847.60 UAH / 48.476 = 100.00 EUR
        assertEquals(Money(100_00), MoneyConverter("EUR", table).toMain(Money(4847_60), "UAH"))
    }

    @Test fun `cross rate through a common base`() {
        // 100 USD → EUR → UAH at the latest rates: 100 / 1.0709 * 48.476 = 4526.66...
        val got = MoneyConverter("UAH", table).toMain(Money(100_00), "USD")!!
        val exact = BigDecimal("100").divide(BigDecimal("1.0709"), FxTable.MC).multiply(BigDecimal("48.476"))
        assertEquals(exact.setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).toLong(), got.minor)
        val q = table.rate("USD", "UAH")!!
        assertEquals("2026-12-20", q.date)   // the older of the two legs
    }

    @Test fun `the entry date picks that day's rate, or the last one before`() {
        val c = MoneyConverter("UAH", table)
        assertEquals(Money(4883_90), c.toMain(Money(100_00), "EUR", "2026-12-14"))
        assertEquals(Money(4883_90), c.toMain(Money(100_00), "EUR", "2026-12-17"))   // weekend/gap: 14th
        assertEquals(Money(4847_60), c.toMain(Money(100_00), "EUR", "2026-12-25"))
        // before every cached rate: the latest cached one
        assertEquals(Money(4847_60), c.toMain(Money(100_00), "EUR", "2020-01-01"))
        assertEquals("2026-12-14", table.rate("EUR", "UAH", "2026-12-15")!!.date)
    }

    @Test fun `a manual rate wins for its pair, in both directions, for every date`() {
        val t = FxTable(table.let { listOf(
            r("EUR", "UAH", "48.476", "2026-12-20"),
            r("EUR", "UAH", "50", "2026-12-01", manual = true),
        ) })
        assertEquals(Money(5000_00), MoneyConverter("UAH", t).toMain(Money(100_00), "EUR", "2026-12-20"))
        assertEquals(Money(2_00), MoneyConverter("EUR", t).toMain(Money(100_00), "UAH"))
        assertTrue(t.rate("UAH", "EUR")!!.manual)
        assertEquals(1, t.manualRates().size)
    }

    @Test fun `IDR has the minor digits java reports and large amounts stay exact`() {
        assertEquals(2, app.flowi.domain.currency.Currencies.digits("IDR"))
        // 1 000 000 EUR * 19730 = 19 730 000 000 IDR
        assertEquals(Money(19_730_000_000_00), MoneyConverter("IDR", table).toMain(Money(1_000_000_00), "EUR"))
        // 1 000 000 IDR → EUR: 50.68 EUR
        assertEquals(Money(50_68), MoneyConverter("EUR", table).toMain(Money(1_000_000_00), "IDR"))
    }

    @Test fun `a currency without decimals rounds to whole units`() {
        assertEquals(Money(5_00), FxTable.convert(Money(4_50), BigDecimal.ONE, 0))
        assertEquals(Money(4_00), FxTable.convert(Money(4_49), BigDecimal.ONE, 0))
        assertEquals(Money(-5_00), FxTable.convert(Money(-4_50), BigDecimal.ONE, 0))   // half up = away from zero
    }

    @Test fun `typed rates are positive decimals`() {
        assertEquals(BigDecimal("48.5"), parseRate("48,5"))
        assertNull(parseRate("0")); assertNull(parseRate("-1")); assertNull(parseRate("1.2.3")); assertNull(parseRate("abc"))
    }
}
