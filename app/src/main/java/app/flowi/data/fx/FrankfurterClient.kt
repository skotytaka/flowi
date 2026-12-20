package app.flowi.data.fx

import app.flowi.domain.currency.FxRate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/** The response was not what Frankfurter documents. Nothing from it is used. */
class FxResponseException(message: String) : IOException(message)

/**
 * Exchange rates from Frankfurter (https://frankfurter.dev), the only
 * exchange-rate source. Uses the v2 /rates endpoint, which blends central-bank
 * rates (ECB does not publish UAH; the blend includes the National Bank of
 * Ukraine). No key, no account; only currency codes and dates are sent.
 */
class FrankfurterClient(
    private val baseUrl: String = "https://api.frankfurter.dev",
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {

    /** Latest rates: 1 [base] in each of [quotes]. */
    suspend fun latest(base: String, quotes: Collection<String>, now: Long): List<FxRate> =
        get(url(base, quotes, null, null), base, quotes, now)

    /** Daily rates from [from] to [to] (inclusive, yyyy-MM-dd). */
    suspend fun range(base: String, quotes: Collection<String>, from: String, to: String, now: Long): List<FxRate> =
        get(url(base, quotes, from, to), base, quotes, now)

    private fun url(base: String, quotes: Collection<String>, from: String?, to: String?): URL {
        require(CODE.matches(base) && quotes.all { CODE.matches(it) }) { "invalid currency code" }
        val q = StringBuilder("$baseUrl/v2/rates?base=$base&quotes=${quotes.sorted().joinToString(",")}")
        if (from != null) { require(LocalDate.parse(from) <= LocalDate.parse(to)); q.append("&from=$from&to=$to") }
        return URL(q.toString())
    }

    private suspend fun get(url: URL, base: String, quotes: Collection<String>, now: Long): List<FxRate> =
        withContext(Dispatchers.IO) {
            val conn = open(url)
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/json")
                val code = conn.responseCode
                if (code != 200) throw FxResponseException("HTTP $code")
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw FxResponseException("response too large")
                    }
                    out.toByteArray()
                }
                parse(String(bytes, Charsets.UTF_8), base, quotes.toSet(), now)
            } finally {
                conn.disconnect()
            }
        }

    companion object {
        private val CODE = Regex("[A-Z]{3}")
        private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
        private const val MAX_BYTES = 8 * 1024 * 1024
        private val MAX_RATE = BigDecimal("1000000000")

        /**
         * Strict parsing of a /v2/rates answer: a JSON array of
         * {"date","base","quote","rate"}. Any unexpected element rejects the
         * whole answer. The identity row (base = quote) is skipped.
         */
        fun parse(text: String, base: String, quotes: Set<String>, now: Long): List<FxRate> {
            val array = runCatching { JSONArray(text) }.getOrElse { throw FxResponseException("not a JSON array") }
            val out = ArrayList<FxRate>(array.length())
            for (i in 0 until array.length()) {
                val o = array.opt(i) as? JSONObject ?: throw FxResponseException("element $i is not an object")
                val date = o.str("date")
                if (!DATE.matches(date) || runCatching { LocalDate.parse(date) }.isFailure) throw FxResponseException("bad date $date")
                if (o.str("base") != base) throw FxResponseException("unexpected base ${o.str("base")}")
                val quote = o.str("quote")
                if (quote == base) continue
                if (quote !in quotes) throw FxResponseException("unexpected quote $quote")
                val raw = o.opt("rate")
                if (raw !is Number) throw FxResponseException("rate is not a number")
                val rate = runCatching { BigDecimal(raw.toString()) }.getOrElse { throw FxResponseException("bad rate $raw") }
                if (rate.signum() <= 0 || rate >= MAX_RATE) throw FxResponseException("rate out of range $rate")
                out += FxRate(base, quote, rate, date, isManual = false, fetchedAt = now)
            }
            return out
        }

        private fun JSONObject.str(key: String): String =
            (opt(key) as? String) ?: throw FxResponseException("missing $key")
    }
}
