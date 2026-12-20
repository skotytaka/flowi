package app.flowi.data.legacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyMathTest {

    @Test fun `whole and decimal amounts convert exactly`() {
        assertEquals(0L, MoneyMath.toMinor(0.0))
        assertEquals(100L, MoneyMath.toMinor(1.0))
        assertEquals(10L, MoneyMath.toMinor(0.1))
        assertEquals(30L, MoneyMath.toMinor(0.1 + 0.2))          // 0.30000000000000004
        assertEquals(29097L, MoneyMath.toMinor(290.97000000000003))
        assertEquals(12345L, MoneyMath.toMinor(123.45))
        assertEquals(-550L, MoneyMath.toMinor(-5.5))
    }

    @Test fun `sub-cent values round half up like the 0_9_7 display did`() {
        assertEquals(50000L, MoneyMath.toMinor(499.995))
        assertEquals(1L, MoneyMath.toMinor(0.005))
        assertEquals(0L, MoneyMath.toMinor(0.004))
        // what 0.9.7 showed on screen
        assertEquals("%.2f".format(java.util.Locale.US, 1.005), MoneyMath.formatMinor(MoneyMath.toMinor(1.005)))
    }

    @Test fun `round trip through Double is lossless for cents`() {
        for (minor in listOf(0L, 1L, 99L, 100L, 12345L, 999_999_99L, 123_456_789_01L)) {
            assertEquals(minor, MoneyMath.toMinor(MoneyMath.fromMinor(minor)))
        }
    }

    @Test fun `percent becomes basis points`() {
        assertEquals(5000, MoneyMath.toBps(50.0))
        assertEquals(3350, MoneyMath.toBps(33.5))
        assertEquals(3333, MoneyMath.toBps(33.333))
        assertEquals(10000, MoneyMath.toBps(100.0))
        assertEquals(33.5, MoneyMath.fromBps(3350), 0.0)
    }

    @Test fun `sub-cent detection`() {
        assertTrue(MoneyMath.hadSubCentDigits(499.995))
        assertFalse(MoneyMath.hadSubCentDigits(499.99))
        assertFalse(MoneyMath.hadSubCentDigits(5.0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `NaN is rejected`() { MoneyMath.toMinor(Double.NaN) }

    @Test(expected = IllegalArgumentException::class)
    fun `infinity is rejected`() { MoneyMath.toMinor(Double.POSITIVE_INFINITY) }
}
