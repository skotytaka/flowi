package app.flowi.data.legacy

import app.flowi.domain.budget.normalizeDate
import org.json.JSONArray
import org.json.JSONObject

/**
 * What a migration or import of 0.9.7 data did. Shown to the user once.
 *
 * Entries (the income and expense lists) are the source of truth. 0.9.7 also
 * stored cached totals (each category's "spent" and "total_money"); where
 * those disagreed with the entries, the difference is listed here.
 */
data class MigrationReport(
    val incomes: Int,
    val expenses: Int,
    val categories: Int,
    val incomeTotalMinor: Long,
    val expenseTotalMinor: Long,
    /** Categories whose cached "spent" differed from the sum of their expenses. */
    val changedCategories: List<CategoryChange>,
    /** Cached total_money, and the sum of incomes that replaces it. */
    val cachedTotalMoneyMinor: Long,
    /** Deleted categories that still had expenses, now archived. */
    val archivedCategories: List<String>,
    /** Amounts that had more than two decimals and were rounded to cents. */
    val roundedAmounts: Int,
    /** Dates that could not be read; kept exactly as they were. */
    val unreadableDates: List<String>,
) {
    data class CategoryChange(val name: String, val cachedMinor: Long, val entriesMinor: Long)

    val totalMoneyChanged: Boolean get() = cachedTotalMoneyMinor != incomeTotalMinor
    val hasDifferences: Boolean
        get() = changedCategories.isNotEmpty() || totalMoneyChanged || archivedCategories.isNotEmpty() ||
            roundedAmounts > 0 || unreadableDates.isNotEmpty()

    fun toJson(): String = JSONObject().apply {
        put("incomes", incomes); put("expenses", expenses); put("categories", categories)
        put("income_total", incomeTotalMinor); put("expense_total", expenseTotalMinor)
        put("cached_total_money", cachedTotalMoneyMinor)
        put("changed", JSONArray().also { a ->
            changedCategories.forEach {
                a.put(JSONObject().put("name", it.name).put("cached", it.cachedMinor).put("entries", it.entriesMinor))
            }
        })
        put("archived", JSONArray(archivedCategories))
        put("rounded", roundedAmounts)
        put("bad_dates", JSONArray(unreadableDates))
    }.toString()

    companion object {
        fun fromJson(s: String): MigrationReport {
            val j = JSONObject(s)
            fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }
            val changed = j.optJSONArray("changed")
            return MigrationReport(
                incomes = j.getInt("incomes"),
                expenses = j.getInt("expenses"),
                categories = j.getInt("categories"),
                incomeTotalMinor = j.getLong("income_total"),
                expenseTotalMinor = j.getLong("expense_total"),
                changedCategories = (0 until (changed?.length() ?: 0)).map {
                    val o = changed!!.getJSONObject(it)
                    CategoryChange(o.getString("name"), o.getLong("cached"), o.getLong("entries"))
                },
                cachedTotalMoneyMinor = j.getLong("cached_total_money"),
                archivedCategories = strings(j.optJSONArray("archived")),
                roundedAmounts = j.optInt("rounded", 0),
                unreadableDates = strings(j.optJSONArray("bad_dates")),
            )
        }

        /** Report for a new-format backup: nothing is cached there, so nothing can differ. */
        fun forSnapshot(s: app.flowi.data.backup.DataSnapshot): MigrationReport = MigrationReport(
            incomes = s.incomeCount,
            expenses = s.expenseCount,
            categories = s.activeCategoryCount,
            incomeTotalMinor = s.incomeTotal,
            expenseTotalMinor = s.expenseTotalsByCategory().values.sum(),
            changedCategories = emptyList(),
            cachedTotalMoneyMinor = s.incomeTotal,
            archivedCategories = emptyList(),
            roundedAmounts = 0,
            unreadableDates = emptyList(),
        )

        /**
         * Compare the 0.9.7 model's cached values with what the plan derived
         * from the entries. [source] must be the state the plan was built from.
         */
        fun build(source: LegacyData, plan: StoragePlan): MigrationReport {
            val totals = plan.expenseTotalsByCategory()
            val changed = plan.categories.mapIndexedNotNull { idx, pc ->
                if (pc.archivedAt != 0L) return@mapIndexedNotNull null
                val cached = source.categories[pc.name]?.spent ?: return@mapIndexedNotNull null
                if (!cached.isFinite()) return@mapIndexedNotNull null
                val cachedMinor = MoneyMath.toMinor(cached)
                val entries = totals[idx] ?: 0L
                if (cachedMinor != entries) MigrationReport.CategoryChange(pc.name, cachedMinor, entries) else null
            }
            val rounded = source.expenses.count { MoneyMath.hadSubCentDigits(it.amount) } +
                source.incomes.count { MoneyMath.hadSubCentDigits(it.amount) }
            val badDates = (source.expenses.map { it.date } + source.incomes.map { it.date })
                .filter { normalizeDate(it) == null }
                .distinct()
            return MigrationReport(
                incomes = plan.incomeCount,
                expenses = plan.expenseCount,
                categories = plan.activeCategoryCount,
                incomeTotalMinor = plan.incomeTotal,
                expenseTotalMinor = totals.values.sum(),
                changedCategories = changed,
                cachedTotalMoneyMinor = if (source.totalMoney.isFinite()) MoneyMath.toMinor(source.totalMoney) else 0L,
                archivedCategories = plan.categories.filter { it.archivedAt != 0L }.map { it.name },
                roundedAmounts = rounded,
                unreadableDates = badDates,
            )
        }
    }
}
