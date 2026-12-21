package app.flowi.data.ai

import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.budget.parseIsoDate
import app.flowi.domain.budget.todayIso
import app.flowi.domain.currency.AccountTotals
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.AppSettings
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money
import app.flowi.domain.model.Percent
import app.flowi.domain.model.Txn
import app.flowi.domain.model.sumMoney
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Clock
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

// ── AI analysis (v0.9) ───────────────────────────────────────────────────────
// The Stats screen button builds a plain-text summary of the user's budget,
// prepends the localized prompt (so the answer arrives in the app language),
// and sends it to the provider chosen in Settings with the user's own API key.
// This is the only network traffic the app makes.

val kAiProviders = linkedMapOf(
    "gemini" to "Gemini",
    "openai" to "ChatGPT",
    "claude" to "Claude"
)

object Ai {

    /**
     * Everything the model needs for a deep analysis (v0.9.1): today's date with
     * weekday, the budget-month rule and how far into it we are, each category's
     * budget rule, and dated entries with weekdays so day-of-week patterns and
     * spending pace can be reasoned about.
     */
    fun buildDataSummary(
        raw: BudgetData,
        settings: AppSettings,
        sym: String,
        clock: Clock = Clock.systemDefaultZone(),
        converter: MoneyConverter = MoneyConverter.identity(settings.currency),
    ): String {
        val sb = StringBuilder()
        // every entry in the main currency, at the rate of its date
        val inMain = MainCurrency.of(raw, converter)
        val data = inMain.data
        val total = AccountTotals.home(raw, converter)
        val monthFilter = PeriodFilter(BudgetPeriod.MONTH, settings.monthResetDay, clock)
        val (mStart, mEnd) = monthFilter.monthRange
        val byId = data.categories.associateBy { it.id }
        fun catName(t: Txn) = byId[t.categoryId]?.let { if (it.isUnallocated) "Unallocated" else (it.parentId?.let { p -> byId[p]?.name + " / " } ?: "") + it.name } ?: "?"
        fun isSaving(t: Txn) = data.budgetCategory(t.categoryId)?.kind == CategoryKind.SAVING
        fun wd(date: String) = parseIsoDate(date)?.dayOfWeek?.getDisplayName(TextStyle.SHORT, Locale.US) ?: "?"
        fun m(v: Money) = v.toString()
        val today = todayIso(clock)
        val start = parseIsoDate(mStart)!!
        val elapsedDays = (ChronoUnit.DAYS.between(start, parseIsoDate(today)!!) + 1).coerceAtLeast(1)
        val totalDays = ChronoUnit.DAYS.between(start, parseIsoDate(mEnd)!!).coerceAtLeast(1)

        val all = BudgetCalculator.summarize(data, PeriodFilter(BudgetPeriod.ALL, settings.monthResetDay, clock))
        val month = BudgetCalculator.summarize(data, monthFilter)
        val expenses = data.expenses
        val incomes = data.incomes

        sb.appendLine("MAIN CURRENCY: ${settings.currency} ($sym). ALL AMOUNTS BELOW ARE IN THE MAIN CURRENCY; entries in accounts with another currency were converted at the exchange rate of their date.")
        sb.appendLine("TRANSFERS between the user's own accounts are not income and not spending; they are left out of every figure below.")
        if (!inMain.isComplete) {
            sb.appendLine("NOTE: ${inMain.unconverted.size} entries in ${inMain.unconverted.mapNotNull { raw.account(it.accountId)?.currency }.distinct().joinToString(", ")} have no exchange rate yet and are left out.")
        }
        sb.appendLine("TODAY: $today (${parseIsoDate(today)!!.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)})")
        sb.appendLine("BUDGET RULE: the user's budget month restarts on day ${settings.monthResetDay} of every calendar month (allocations and \"this month\" totals reset then).")
        sb.appendLine("ALLOCATION RULE: I = income of the viewed period, R = fixed categories, NI = I - R; every percentage category gets its percent of NI. All-time NI right now: ${m(all.allocation.percentBase)}.")
        sb.appendLine("CATEGORY TYPES: SAVINGS categories (emergency funds, investing, etc.) are money the user deliberately sets aside — NOT consumption. Treat them as savings contributions, never as overspending.")
        sb.appendLine("CURRENT BUDGET MONTH: $mStart (inclusive) .. $mEnd (exclusive) — today is day $elapsedDays of $totalDays (${(elapsedDays * 100 / totalDays)}% of the period elapsed).")
        sb.appendLine("MONEY THE USER HAS NOW (balances of accounts counted in the total, latest rates): ${m(total.amount)}" +
            (if (total.isComplete) "" else " (incomplete: no rate for ${total.missing.joinToString(", ") { it.currency }})"))
        sb.appendLine()
        sb.appendLine("== ACCOUNTS (name | currency | balance in its currency | ≈ in main currency | counted in total) ==")
        raw.activeAccounts.forEach { a ->
            val bal = raw.balance(a)
            val inMainBal = converter.toMain(bal, a.currency)?.let { m(it) } ?: "no rate"
            sb.appendLine("- ${a.name} | ${a.currency} | ${m(bal)} | $inMainBal | ${if (a.includeInTotal) "yes" else "no"}")
        }
        sb.appendLine()
        sb.appendLine("== CATEGORIES AND THEIR BUDGET RULES ==")
        all.lines.forEach { line ->
            val c = line.category
            val rule = when (c.mode) {
                CategoryMode.PERCENTAGE -> "${Percent.format(c.valueBps)}% of the money left after fixed categories"
                CategoryMode.MONTHLY    -> "fixed ${m(c.fixedAmount)} per month"
                CategoryMode.ANNUAL     -> "${m(c.fixedAmount)} per year (= ${m(BudgetCalculator.divide12(c.fixedAmount))}/month)"
                else                    -> c.mode.key
            }
            val type = if (c.kind == CategoryKind.SAVING) "SAVINGS" else "SPENDING"
            sb.appendLine("- ${c.name} [$rule] [type: $type]: allocated (all time) ${m(line.allocated)}, spent all time ${m(line.spent)}")
        }
        all.unallocated?.takeIf { it.allocated.isPositive }?.let { u ->
            sb.appendLine("- Unallocated [everything not assigned to a category]: allocated ${m(u.allocated)}, spent ${m(u.spent)}")
        }
        sb.appendLine()
        sb.appendLine("== ALL TIME ==")
        sb.appendLine("Total income: ${m(incomes.sumMoney { it.amount })}")
        sb.appendLine("Total real spending: ${m(expenses.filter { !isSaving(it) }.sumMoney { it.amount })}")
        sb.appendLine("Total set aside into savings/funds: ${m(expenses.filter { isSaving(it) }.sumMoney { it.amount })}")
        sb.appendLine("Recent incomes (date, weekday, source, amount):")
        incomes.sortedByDescending { it.date }.take(15).forEach {
            sb.appendLine("  + ${it.date} (${wd(it.date)}) ${it.source}: ${m(it.amount)}")
        }
        sb.appendLine()
        sb.appendLine("== CURRENT BUDGET MONTH ==")
        val mExp = expenses.filter { it.date in monthFilter }
        val mInc = incomes.filter { it.date in monthFilter }
        sb.appendLine("Month income total: ${m(month.income)}")
        mInc.take(30).forEach { sb.appendLine("  + ${it.date} (${wd(it.date)}) ${it.source}: ${m(it.amount)}") }
        sb.appendLine("Month allocation base: income ${m(month.income)} - fixed = NI ${m(month.allocation.percentBase)}; per-category month allocations:")
        month.lines.forEach { sb.appendLine("  - ${it.category.name}: ${m(it.allocated)}${if (it.carried.isZero) "" else " + carried over ${m(it.carried)}"}") }
        sb.appendLine("Month real spending so far: ${m(mExp.filter { !isSaving(it) }.sumMoney { it.amount })} after $elapsedDays of $totalDays days")
        sb.appendLine("Month savings contributions so far: ${m(mExp.filter { isSaving(it) }.sumMoney { it.amount })}")
        sb.appendLine("Expenses by category this month:")
        mExp.groupBy { catName(it) to isSaving(it) }
            .map { (k, l) -> k to l.sumMoney { e -> e.amount } }
            .sortedByDescending { it.second }
            .forEach { (k, v) ->
                val tag = if (k.second) " (savings)" else ""
                sb.appendLine("  - ${k.first}$tag: ${m(v)}")
            }
        sb.appendLine("Expenses by day this month (date, weekday, total):")
        mExp.groupBy { it.date }.toSortedMap()
            .forEach { (d, l) -> sb.appendLine("  $d (${wd(d)}): ${m(l.sumMoney { e -> e.amount })}") }
        sb.appendLine()
        sb.appendLine("== RECENT EXPENSES (newest first, up to 40; date | weekday | category | description | amount) ==")
        expenses.sortedByDescending { it.date }.take(40).forEach {
            sb.appendLine("${it.date} | ${wd(it.date)} | ${catName(it)} | ${it.description.ifBlank { "-" }} | ${m(it.amount)}")
        }
        return sb.toString().take(11000)
    }

    suspend fun analyze(provider: String, apiKey: String, prompt: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (provider) {
                    "openai" -> {
                        val body = JSONObject()
                            .put("model", "gpt-4o-mini")
                            .put("messages", JSONArray().put(
                                JSONObject().put("role", "user").put("content", prompt)
                            ))
                        val resp = post(
                            "https://api.openai.com/v1/chat/completions",
                            mapOf("Authorization" to "Bearer $apiKey"),
                            body
                        )
                        JSONObject(resp).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("message").getString("content")
                    }
                    "claude" -> {
                        val body = JSONObject()
                            .put("model", "claude-haiku-4-5")
                            .put("max_tokens", 1500)
                            .put("messages", JSONArray().put(
                                JSONObject().put("role", "user").put("content", prompt)
                            ))
                        val resp = post(
                            "https://api.anthropic.com/v1/messages",
                            mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"),
                            body
                        )
                        JSONObject(resp).getJSONArray("content").getJSONObject(0).getString("text")
                    }
                    else -> { // gemini (default)
                        val body = JSONObject().put("contents", JSONArray().put(
                            JSONObject().put("parts", JSONArray().put(
                                JSONObject().put("text", prompt)
                            ))
                        ))
                        val resp = post(
                            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
                            mapOf("x-goog-api-key" to apiKey),
                            body
                        )
                        JSONObject(resp).getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts")
                            .getJSONObject(0).getString("text")
                    }
                }
            }
        }

    private fun post(urlStr: String, headers: Map<String, String>, body: JSONObject): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.requestMethod  = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout    = 90_000
            conn.doOutput       = true
            conn.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw AiHttpException(code, text)
            return text
        } finally {
            conn.disconnect()
        }
    }
}

/** HTTP failure that keeps the status code + body so the UI can explain it. */
class AiHttpException(val code: Int, val body: String) :
    RuntimeException("HTTP $code ${body.take(280)}")

/**
 * v0.9.1: translate common failures into a human explanation key —
 * wrong API key, exhausted quota/credits, provider overload, no internet.
 */
fun aiErrorHintKey(e: Throwable): String? {
    if (e is AiHttpException) {
        val b = e.body.lowercase(Locale.US)
        return when {
            e.code == 401 || e.code == 403 ||
                b.contains("api_key_invalid") || b.contains("api key not valid") ||
                b.contains("incorrect api key") || b.contains("invalid x-api-key") ||
                b.contains("authentication") -> "ai_err_key"
            e.code == 429 || e.code == 402 ||
                b.contains("quota") || b.contains("rate limit") || b.contains("rate_limit") ||
                b.contains("credit balance") || b.contains("insufficient_quota") ||
                b.contains("billing") -> "ai_err_quota"
            e.code in 500..599 || b.contains("overloaded") -> "ai_err_busy"
            else -> null
        }
    }
    return if (e is java.io.IOException) "ai_err_net" else null
}
