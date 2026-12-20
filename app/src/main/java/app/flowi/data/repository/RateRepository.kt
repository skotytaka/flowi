package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.FxRateEntity
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.fx.FrankfurterClient
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.FxRate
import app.flowi.domain.currency.FxTable
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

sealed interface RefreshResult {
    /** New rates were saved. */
    data object Updated : RefreshResult
    /** Updated recently; nothing was downloaded. */
    data object TooSoon : RefreshResult
    /** Every account is in the main currency; nothing to download (automatic refresh only). */
    data object NotNeeded : RefreshResult
    data class Failed(val error: String) : RefreshResult
}

/**
 * Exchange rates: a cache of Frankfurter rates (works offline) plus manual
 * rates, which win for their pair until cleared.
 *
 * Downloads happen at most once a day automatically, and only when an
 * account is in another currency than the main one; "refresh now" works any
 * time but not more often than every [MIN_MANUAL_INTERVAL_MS].
 */
class RateRepository(
    private val db: FlowiDatabase,
    private val client: FrankfurterClient = FrankfurterClient(),
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val rates get() = db.fxRateDao()
    private val settings get() = db.settingDao()

    fun observe(): Flow<FxTable> = rates.observeAll().map { rows -> FxTable(rows.map { it.toFx() }) }

    suspend fun table(): FxTable = FxTable(rates.all().map { it.toFx() })

    /** When rates were last downloaded (epoch millis), or null. */
    suspend fun lastUpdated(): Long? = settings.get(SettingKeys.RATES_UPDATED)?.toLongOrNull()

    fun observeLastUpdated(): Flow<Long?> = settings.observeAll().map { all ->
        all.firstOrNull { it.key == SettingKeys.RATES_UPDATED }?.value?.toLongOrNull()
    }

    /** 1 [base] = [rate] [quote], typed by the user. Replaces an earlier manual rate for the pair. */
    suspend fun setManual(base: String, quote: String, rate: BigDecimal): Boolean {
        if (!Currencies.isSupported(base) || !Currencies.isSupported(quote) || base == quote || rate.signum() <= 0) return false
        db.withTransaction {
            rates.clearManual(base, quote)
            rates.clearManual(quote, base)
            rates.upsertAll(listOf(FxRateEntity(base, quote, rate.stripTrailingZeros().toPlainString(),
                LocalDate.now(clock).toString(), clock.millis(), isManual = true)))
        }
        return true
    }

    /** Back to downloaded rates for this pair (either direction). */
    suspend fun clearManual(base: String, quote: String) = db.withTransaction {
        rates.clearManual(base, quote)
        rates.clearManual(quote, base)
    }

    /**
     * Download rates. [automatic] (the daily job) skips when nothing needs a
     * rate or the last download is less than [MIN_AUTO_INTERVAL_MS] old; a
     * manual refresh skips only within [MIN_MANUAL_INTERVAL_MS].
     */
    suspend fun refresh(automatic: Boolean): RefreshResult {
        val now = clock.millis()
        val last = lastUpdated()
        val minInterval = if (automatic) MIN_AUTO_INTERVAL_MS else MIN_MANUAL_INTERVAL_MS
        if (last != null && now - last in 0 until minInterval) return RefreshResult.TooSoon
        val main = Currencies.normalize(settings.get(SettingKeys.CURRENCY))
        val need = needs(main)
        if (automatic && need.currencies.isEmpty()) return RefreshResult.NotNeeded
        return runCatching {
            val today = LocalDate.now(clock)
            val fetched = ArrayList<FxRate>()
            fetched += client.latest(main, Currencies.codes - main, now)
            // history for the entry dates, only for currencies accounts use
            val history = need.from?.let { planHistory(main, need.currencies, it, today) }.orEmpty()
            history.forEach { (from, to) -> fetched += client.range(main, need.currencies, from.toString(), to.toString(), now) }
            db.withTransaction {
                rates.upsertAll(fetched.map { it.toEntity() })
                if (need.from != null && need.currencies.isNotEmpty()) saveCoverage(main, need.currencies, need.from, today)
                settings.put(SettingEntity(SettingKeys.RATES_UPDATED, now.toString()))
            }
            RefreshResult.Updated as RefreshResult
        }.getOrElse { RefreshResult.Failed(it.message ?: it.javaClass.simpleName) }
    }

    /** Currencies (other than main) that accounts use, and the oldest date of their entries. */
    private data class Need(val currencies: Set<String>, val from: LocalDate?)

    private suspend fun needs(main: String): Need = db.withTransaction {
        val accounts = db.accountDao().all()
        val foreign = accounts.filter { it.currency != main }.associate { it.id to it.currency }
        if (foreign.isEmpty()) return@withTransaction Need(emptySet(), null)
        val dates = db.txnDao().all().filter { it.accountId in foreign && (it.type == TxnType.INCOME.key || it.type == TxnType.EXPENSE.key) }.map { it.date } +
            db.transferDao().all().filter { it.fromAccount in foreign || it.toAccount in foreign }.map { it.date }
        val from = dates.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.minOrNull()
        Need(foreign.values.toSet(), from)
    }

    /** Ranges still missing from the history already downloaded for [main]. */
    private suspend fun planHistory(main: String, currencies: Set<String>, from: LocalDate, today: LocalDate): List<Pair<LocalDate, LocalDate>> {
        val start = minOf(from, today)
        val cov = coverage(main)
        if (cov == null || !cov.third.containsAll(currencies)) return listOf(start to today)
        val out = ArrayList<Pair<LocalDate, LocalDate>>()
        if (start < cov.first) out += start to cov.first.minusDays(1)
        if (cov.second < today) out += cov.second.plusDays(1) to today
        return out
    }

    /** (from, to, currencies) of the downloaded history for [base]. */
    private suspend fun coverage(base: String): Triple<LocalDate, LocalDate, Set<String>>? = runCatching {
        val o = JSONObject(settings.get(SettingKeys.RATES_HISTORY) ?: return null).getJSONObject(base)
        Triple(LocalDate.parse(o.getString("from")), LocalDate.parse(o.getString("to")),
            o.getString("quotes").split(',').filter { it.isNotBlank() }.toSet())
    }.getOrNull()

    private suspend fun saveCoverage(base: String, currencies: Set<String>, from: LocalDate, today: LocalDate) {
        val all = runCatching { JSONObject(settings.get(SettingKeys.RATES_HISTORY) ?: "{}") }.getOrDefault(JSONObject())
        val old = coverage(base)
        val start = if (old != null && old.third.containsAll(currencies)) minOf(old.first, from) else from
        // up to yesterday: today's rate may be published later, so the next run asks again
        val through = maxOf(minOf(start, today), today.minusDays(1))
        all.put(base, JSONObject().put("from", minOf(start, today).toString()).put("to", through.toString())
            .put("quotes", currencies.sorted().joinToString(",")))
        settings.put(SettingEntity(SettingKeys.RATES_HISTORY, all.toString()))
    }

    companion object {
        const val MIN_AUTO_INTERVAL_MS = 20L * 60 * 60 * 1000      // the daily job may run a bit early
        const val MIN_MANUAL_INTERVAL_MS = 10L * 60 * 1000

        fun FxRateEntity.toFx() = FxRate(base, quote, rate.toBigDecimalOrNull() ?: BigDecimal.ZERO, rateDate, isManual, fetchedAt)
        fun FxRate.toEntity() = FxRateEntity(base, quote, rate.toPlainString(), date, fetchedAt, isManual)
    }
}
