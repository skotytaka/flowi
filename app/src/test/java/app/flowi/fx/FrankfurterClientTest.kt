package app.flowi.fx

import app.flowi.data.fx.FrankfurterClient
import app.flowi.data.fx.FxResponseException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL

/** Parsing recorded Frankfurter answers (test/resources/fx); never the live network. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class FrankfurterClientTest {

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fx/$name")!!.readText()

    private val all = setOf("USD", "UAH", "GBP", "PLN", "CZK", "IDR")

    @Test fun `latest rates for all seven currencies`() {
        val rates = FrankfurterClient.parse(fixture("latest_eur.json"), "EUR", all, 42)
        assertEquals(all, rates.map { it.quote }.toSet())
        val uah = rates.single { it.quote == "UAH" }
        assertEquals(BigDecimal("48.476"), uah.rate)
        assertEquals("2026-12-20", uah.date)
        assertEquals(BigDecimal("19730"), rates.single { it.quote == "IDR" }.rate)
        assertTrue(rates.all { !it.isManual && it.fetchedAt == 42L && it.base == "EUR" })
    }

    @Test fun `a UAH base works too`() {
        val rates = FrankfurterClient.parse(fixture("latest_uah.json"), "UAH", setOf("USD", "EUR", "IDR"), 0)
        assertEquals(BigDecimal("0.020629"), rates.single { it.quote == "EUR" }.rate)
    }

    @Test fun `a date range has one row per day and currency`() {
        val rates = FrankfurterClient.parse(fixture("range_eur.json"), "EUR", setOf("USD", "UAH"), 0)
        assertEquals(10, rates.size)
        assertEquals((14..18).map { "2026-12-$it" }, rates.map { it.date }.distinct())
    }

    @Test fun `the identity row is skipped`() {
        val text = """[{"date":"2026-12-20","base":"EUR","quote":"EUR","rate":1},{"date":"2026-12-20","base":"EUR","quote":"USD","rate":1.07}]"""
        assertEquals(listOf("USD"), FrankfurterClient.parse(text, "EUR", setOf("USD"), 0).map { it.quote })
    }

    @Test fun `anything unexpected rejects the whole answer`() {
        fun rejected(text: String) = try { FrankfurterClient.parse(text, "EUR", setOf("USD"), 0); false } catch (e: FxResponseException) { true }
        assertTrue(rejected(fixture("bad_quote.json")))                                                         // error object
        assertTrue(rejected("""[{"date":"2026-12-20","base":"USD","quote":"EUR","rate":1}]"""))                 // wrong base
        assertTrue(rejected("""[{"date":"2026-12-20","base":"EUR","quote":"GBP","rate":1}]"""))                 // not asked for
        assertTrue(rejected("""[{"date":"2026-13-40","base":"EUR","quote":"USD","rate":1}]"""))                 // bad date
        assertTrue(rejected("""[{"date":"2026-12-20","base":"EUR","quote":"USD","rate":"1.07"}]"""))           // rate as text
        assertTrue(rejected("""[{"date":"2026-12-20","base":"EUR","quote":"USD","rate":0}]"""))                 // zero
        assertTrue(rejected("""[{"date":"2026-12-20","base":"EUR","quote":"USD","rate":-1.5}]"""))              // negative
        assertTrue(rejected("""[{"date":"2026-12-20","base":"EUR","quote":"USD"}]"""))                          // missing rate
        assertTrue(rejected("""[1]"""))
        assertTrue(rejected("""<html>"""))
    }

    /** A connection that serves a fixed answer and remembers the URL. */
    class FakeConnection(url: URL, private val code: Int, private val body: String) : HttpURLConnection(url) {
        override fun getResponseCode() = code
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray())
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }

    @Test fun `requests ask for the base and sorted quotes, with a range when given`() = runBlocking {
        val urls = mutableListOf<String>()
        val client = FrankfurterClient("https://x.test") { u -> urls += u.toString(); FakeConnection(u, 200, fixture("range_eur.json")) }
        client.range("EUR", listOf("USD", "UAH"), "2026-12-14", "2026-12-18", 0)
        assertEquals("https://x.test/v2/rates?base=EUR&quotes=UAH,USD&from=2026-12-14&to=2026-12-18", urls.single())
    }

    @Test fun `an HTTP error is an error, not an empty answer`() = runBlocking {
        val client = FrankfurterClient("https://x.test") { u -> FakeConnection(u, 503, "") }
        try { client.latest("EUR", listOf("USD"), 0); fail() } catch (e: FxResponseException) { assertEquals("HTTP 503", e.message) }
    }
}
