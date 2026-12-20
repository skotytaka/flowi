package app.flowi.data.legacy

import app.flowi.domain.budget.normalizeDate
import org.json.JSONObject

/**
 * The 0.9.x data file (also the SharedPreferences blob "jb_v3"/"data"), read
 * exactly as 0.9.7 read it. Amounts are Doubles here because that is how the
 * old file stores them; they become exact cents in [StoragePlanner].
 */
data class LegacyCategory(
    val name: String,
    val value: Double,
    val mode: String,
    val overdraft: Boolean,
    val spent: Double = 0.0,
    val kind: String = "spending",
)

data class LegacyExpense(
    val category: String,
    val amount: Double,
    val description: String,
    val date: String,
    val splitId: String = "",
)

data class LegacyIncome(
    val source: String,
    val amount: Double,
    val date: String,
)

data class LegacyData(
    val totalMoney: Double = 0.0,
    val categories: Map<String, LegacyCategory> = emptyMap(),
    val expenses: List<LegacyExpense> = emptyList(),
    val incomes: List<LegacyIncome> = emptyList(),
    val language: String = "en",
    val themeName: String = "matcha",
    val currency: String = "Dollar",
    val monthResetDay: Int = 1,
    val categoryOrder: List<String> = emptyList(),
    val aiProvider: String = "gemini",
    val aiApiKey: String = "",
) {
    /**
     * Categories in the user's order. Categories missing from the stored order
     * (created before ordering existed) follow alphabetically, like 0.9.7.
     */
    fun orderedCategoryNames(): List<String> {
        val existing = categories.keys.filter { it != LEGACY_UNALLOCATED }
        val inOrder = categoryOrder.filter { it in existing }.distinct()
        val rest = existing.filter { it !in inOrder }.sorted()
        return inOrder + rest
    }

    companion object {
        /** Throws on malformed JSON or an unreadable amount (never reads it as 0). */
        fun fromJson(s: String): LegacyData {
            val j = JSONObject(s)
            val cats = linkedMapOf<String, LegacyCategory>()
            j.optJSONObject("categories")?.let { o ->
                o.keys().forEach { k -> cats[k] = category(k, o.getJSONObject(k)) }
            }
            val exps = mutableListOf<LegacyExpense>()
            j.optJSONArray("expenses")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    exps += LegacyExpense(
                        category = e.optString("category", ""),
                        amount = e.strictDouble("amount"),
                        description = e.optString("description", ""),
                        date = e.optString("date", "").let { normalizeDate(it) ?: it },
                        splitId = e.optString("split_id", ""),
                    )
                }
            }
            val incs = mutableListOf<LegacyIncome>()
            j.optJSONArray("incomes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    incs += LegacyIncome(
                        source = e.optString("source", "N/A"),
                        amount = e.strictDouble("amount"),
                        date = e.optString("date", "").let { normalizeDate(it) ?: it },
                    )
                }
            }
            val order = mutableListOf<String>()
            j.optJSONArray("category_order")?.let { arr -> for (i in 0 until arr.length()) order += arr.optString(i) }
            return LegacyData(
                totalMoney = j.optDouble("total_money", 0.0),
                categories = cats,
                expenses = exps,
                incomes = incs,
                language = j.optString("language", "en"),
                // 0.9.1: the "white" and "hacker" themes were retired
                themeName = j.optString("theme", "matcha").let { if (it == "white" || it == "hacker") "matcha" else it },
                currency = j.optString("currency", "Dollar"),
                monthResetDay = j.optInt("month_reset_day", 1).coerceIn(1, 31),
                categoryOrder = order,
                aiProvider = j.optString("ai_provider", "gemini"),
                aiApiKey = j.optString("ai_api_key", ""),
            )
        }

        private fun category(name: String, o: JSONObject) = LegacyCategory(
            name = name,
            value = o.strictDouble("value"),
            mode = o.optString("mode", "percentage"),
            overdraft = o.optBoolean("overdraft", false),
            spent = o.optDouble("spent", 0.0),
            // Old saves have no "kind": recognise funds and investments by name
            kind = o.optString("kind", "").ifBlank { guessKind(name) },
        )

        /**
         * Number under [key], or 0.0 when the key is absent. A value that is
         * present but unreadable is an error: reading it as 0.00 would silently
         * lose an amount.
         */
        private fun JSONObject.strictDouble(key: String): Double {
            if (!has(key)) return 0.0
            val v = optDouble(key, Double.NaN)
            require(v.isFinite()) { "Unreadable number in \"$key\": ${opt(key)}" }
            return v
        }
    }
}

// Name fragments (all app languages) that mark a category as savings-like.
private val kSavingHints = listOf(
    "fund", "invest", "saving", "emerg", "deposit",
    "фонд", "інвест", "заощад", "накопич", "депозит", "резерв",
    "spar", "rücklage", "notgroschen", "anlage",
    "ادخار", "استثمار", "طوارئ", "صندوق", "وديعة",
    "储蓄", "投资", "应急", "基金", "存款"
)

fun guessKind(name: String): String =
    if (kSavingHints.any { name.lowercase().contains(it) }) "saving" else "spending"
