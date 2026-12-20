package app.flowi.fx

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.AccountEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.fx.FrankfurterClient
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.RateRepository
import app.flowi.data.repository.RefreshResult
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.Money
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.net.URL
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class RateRepositoryTest {

    private lateinit var db: FlowiDatabase
    private lateinit var budget: BudgetRepository
    private val urls = mutableListOf<String>()
    private var failNext = false
    private var now = Instant.parse("2026-12-20T12:00:00Z")
    private val clock get() = Clock.fixed(now, ZoneOffset.UTC)

    private fun fixture(name: String) = javaClass.classLoader!!.getResource("fx/$name")!!.readText()

    /** Serves the recorded answers: latest for a plain request, the range fixture for from/to. */
    private val client = FrankfurterClient("https://x.test") { u: URL ->
        urls += u.toString()
        if (failNext) FrankfurterClientTest.FakeConnection(u, 500, "")
        else FrankfurterClientTest.FakeConnection(u, 200, answer(u))
    }

    /** The recorded answer, only with the currencies asked for (as the real API does). */
    private fun answer(u: URL): String {
        val quotes = u.query.split('&').first { it.startsWith("quotes=") }.removePrefix("quotes=").split(',').toSet()
        val all = org.json.JSONArray(if ("from=" in u.query) fixture("range_eur.json") else fixture("latest_eur.json"))
        val out = org.json.JSONArray()
        for (i in 0 until all.length()) all.getJSONObject(i).let { if (it.getString("quote") in quotes) out.put(it) }
        return out.toString()
    }

    private fun repo() = RateRepository(db, client, clock)

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        db.settingDao().put(SettingEntity(SettingKeys.CURRENCY, "EUR"))
        budget = BudgetRepository(db, clock)
        budget.ensureUnallocated()
        budget.ensureDefaultAccount()
        Unit
    }

    @After fun tearDown() = db.close()

    @Test fun `the daily job sends nothing while every account is in the main currency`() = runBlocking {
        assertEquals(RefreshResult.NotNeeded, repo().refresh(automatic = true))
        assertTrue(urls.isEmpty())
    }

    @Test fun `refresh now downloads the latest rates and works offline afterwards`() = runBlocking {
        assertEquals(RefreshResult.Updated, repo().refresh(automatic = false))
        assertEquals(listOf("https://x.test/v2/rates?base=EUR&quotes=CZK,GBP,IDR,PLN,UAH,USD"), urls)
        val table = repo().table()
        assertEquals(Money(4847_60), MoneyConverter("UAH", table).toMain(Money(100_00), "EUR"))
        assertEquals(now.toEpochMilli(), repo().lastUpdated())
        // offline: a failure keeps the cache and the date
        now = now.plusSeconds(3600)
        failNext = true
        val r = repo().refresh(automatic = false)
        assertTrue(r is RefreshResult.Failed)
        assertEquals(Money(4847_60), MoneyConverter("UAH", repo().table()).toMain(Money(100_00), "EUR"))
        assertEquals(Instant.parse("2026-12-20T12:00:00Z").toEpochMilli(), repo().lastUpdated())
    }

    @Test fun `minimum intervals - 10 minutes on demand, about a day for the job`() = runBlocking {
        db.accountDao().insert(AccountEntity(name = "Wise", currency = "USD"))
        assertEquals(RefreshResult.Updated, repo().refresh(automatic = false))
        now = now.plusSeconds(5 * 60)
        assertEquals(RefreshResult.TooSoon, repo().refresh(automatic = false))
        now = now.plusSeconds(6 * 60)
        assertEquals(RefreshResult.TooSoon, repo().refresh(automatic = true))
        assertEquals(RefreshResult.Updated, repo().refresh(automatic = false))
        now = now.plusSeconds(21 * 3600)
        assertEquals(RefreshResult.Updated, repo().refresh(automatic = true))
    }

    @Test fun `history is downloaded once for the dates of foreign-currency entries, then only the gap`() = runBlocking {
        val usd = db.accountDao().insert(AccountEntity(name = "Wise", currency = "USD"))
        budget.addIncome("Job", Money(10_00), "2026-12-14", accountId = usd)
        repo().refresh(automatic = true)
        assertEquals(2, urls.size)
        assertEquals("https://x.test/v2/rates?base=EUR&quotes=USD&from=2026-12-14&to=2026-12-20", urls[1])
        // the entry's own date is used for conversion
        val q = repo().table().rate("USD", "EUR", "2026-12-15")!!
        assertEquals("2026-12-15", q.date)

        urls.clear()
        now = Instant.parse("2026-12-23T12:00:00Z")
        repo().refresh(automatic = true)
        // yesterday is asked again (its rate may have come late)
        assertEquals("https://x.test/v2/rates?base=EUR&quotes=USD&from=2026-12-20&to=2026-12-23", urls[1])

        urls.clear()
        now = now.plusSeconds(24 * 3600)
        budget.addIncome("Old", Money(1_00), "2026-12-01", accountId = usd)
        repo().refresh(automatic = true)
        assertEquals(3, urls.size)
        assertTrue(urls.any { it.endsWith("from=2026-12-01&to=2026-12-13") })
    }

    @Test fun `a manual rate wins until it is cleared`() = runBlocking {
        repo().refresh(automatic = false)
        assertTrue(repo().setManual("EUR", "UAH", BigDecimal("50")))
        assertEquals(Money(5000_00), MoneyConverter("UAH", repo().table()).toMain(Money(100_00), "EUR"))
        // setting the reverse pair replaces it
        repo().setManual("UAH", "EUR", BigDecimal("0.025"))
        assertEquals(1, repo().table().manualRates().size)
        assertEquals(Money(4000_00), MoneyConverter("UAH", repo().table()).toMain(Money(100_00), "EUR"))
        repo().clearManual("EUR", "UAH")
        assertNull(repo().table().manualRates().firstOrNull())
        assertEquals(Money(4847_60), MoneyConverter("UAH", repo().table()).toMain(Money(100_00), "EUR"))
    }
}
