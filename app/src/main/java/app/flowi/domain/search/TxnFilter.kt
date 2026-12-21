package app.flowi.domain.search

import app.flowi.domain.budget.budgetMonthRange
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.model.BudgetData
import app.flowi.domain.model.Money
import app.flowi.domain.model.Transfer
import app.flowi.domain.model.Txn
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

enum class EntryKind(val key: String) {
    EXPENSE("expense"), INCOME("income"), TRANSFER("transfer");

    companion object {
        fun of(key: String?): EntryKind? = entries.firstOrNull { it.key == key }
    }
}

/** One line of History. */
sealed interface HistoryEntry {
    val date: String
    val seq: Long
    val id: Long

    data class Entry(val txn: Txn) : HistoryEntry {
        override val date get() = txn.date
        override val seq get() = txn.seq
        override val id get() = txn.id
    }

    data class Move(val transfer: Transfer) : HistoryEntry {
        override val date get() = transfer.date
        override val seq get() = transfer.seq
        override val id get() = transfer.id
    }
}

/**
 * What History shows. Every part that is set must match; within accounts,
 * categories and tags any of the chosen ones is enough.
 */
data class TxnFilter(
    /** Each word must occur in the note, description, source or place. */
    val text: String = "",
    /** null = everything. */
    val kind: EntryKind? = null,
    /** Amounts are compared as shown: in the entry's own currency. */
    val min: Money? = null,
    val max: Money? = null,
    /** Inclusive ISO dates. */
    val from: String? = null,
    val to: String? = null,
    /** The current budget month instead of fixed dates (stays current in a saved filter). */
    val thisMonth: Boolean = false,
    val accounts: Set<Long> = emptySet(),
    /** A parent includes its subcategories. */
    val categories: Set<Long> = emptySet(),
    val tags: Set<Long> = emptySet(),
) {
    /** Something besides the entry kind and the search text is set. */
    val hasDetails: Boolean
        get() = min != null || max != null || from != null || to != null || thisMonth ||
            accounts.isNotEmpty() || categories.isNotEmpty() || tags.isNotEmpty()

    /** Without accounts, categories and tags that no longer exist. */
    fun existing(data: BudgetData): TxnFilter {
        val a = data.accounts.map { it.id }.toSet()
        val c = data.categories.map { it.id }.toSet()
        val t = data.tags.map { it.id }.toSet()
        return copy(accounts = accounts.intersect(a), categories = categories.intersect(c), tags = tags.intersect(t))
    }

    /** Matching entries, newest first. */
    fun apply(data: BudgetData, resetDay: Int, today: LocalDate): List<HistoryEntry> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val (mStart, mEnd) = budgetMonthRange(resetDay, today).let { (s, e) -> s.toString() to e.toString() }
        val cats = if (categories.isEmpty()) emptySet() else
            data.categories.filter { it.id in categories || (it.parentId != null && it.parentId in categories) }.map { it.id }.toSet()

        fun wordsIn(vararg fields: String) = words.all { w -> fields.any { it.contains(w, ignoreCase = true) } }
        fun dateOk(d: String) = (from == null || d >= from) && (to == null || d <= to) && (!thisMonth || (d >= mStart && d < mEnd))
        fun amountOk(m: List<Money>) = m.any { (min == null || it >= min) && (max == null || it <= max) }

        val out = ArrayList<HistoryEntry>()
        if (kind != EntryKind.TRANSFER) data.txns.forEach { t ->
            if (kind == EntryKind.EXPENSE && !t.isExpense) return@forEach
            if (kind == EntryKind.INCOME && !t.isIncome) return@forEach
            if (!dateOk(t.date) || !amountOk(listOf(t.amount))) return@forEach
            if (accounts.isNotEmpty() && t.accountId !in accounts) return@forEach
            if (categories.isNotEmpty() && (t.categoryId == null || t.categoryId !in cats)) return@forEach
            if (tags.isNotEmpty() && t.tags.none { it in tags }) return@forEach
            if (!wordsIn(t.note, t.description, t.source, t.place)) return@forEach
            out += HistoryEntry.Entry(t)
        }
        // transfers have no category and no tags
        if ((kind == null || kind == EntryKind.TRANSFER) && categories.isEmpty() && tags.isEmpty()) data.transfers.forEach { t ->
            if (!dateOk(t.date) || !amountOk(listOf(t.fromAmount, t.toAmount))) return@forEach
            if (accounts.isNotEmpty() && t.fromAccountId !in accounts && t.toAccountId !in accounts) return@forEach
            if (!wordsIn(t.note)) return@forEach
            out += HistoryEntry.Move(t)
        }
        return out.sortedWith(compareByDescending<HistoryEntry> { it.date }.thenByDescending { it.seq }.thenByDescending { it.id })
    }

    fun toJson(): String = JSONObject().apply {
        if (text.isNotBlank()) put("text", text.trim())
        kind?.let { put("kind", it.key) }
        min?.let { put("min", it.minor) }
        max?.let { put("max", it.minor) }
        from?.let { put("from", it) }
        to?.let { put("to", it) }
        if (thisMonth) put("this_month", true)
        if (accounts.isNotEmpty()) put("accounts", JSONArray(accounts.sorted()))
        if (categories.isNotEmpty()) put("categories", JSONArray(categories.sorted()))
        if (tags.isNotEmpty()) put("tags", JSONArray(tags.sorted()))
    }.toString()

    companion object {
        /** Unknown or broken parts are ignored. */
        fun fromJson(spec: String): TxnFilter {
            val o = runCatching { JSONObject(spec) }.getOrNull() ?: return TxnFilter()
            fun ids(name: String) = o.optJSONArray(name)
                ?.let { a -> (0 until a.length()).map { a.optLong(it) }.filter { it > 0 }.toSet() } ?: emptySet()
            fun money(name: String) = if (o.has(name)) Money(o.optLong(name)) else null
            fun str(name: String) = o.optString(name).ifBlank { null }
            return TxnFilter(
                o.optString("text"), EntryKind.of(str("kind")), money("min"), money("max"), str("from"), str("to"),
                o.optBoolean("this_month"), ids("accounts"), ids("categories"), ids("tags"),
            )
        }
    }
}

/** What a filtered list adds up to in the main currency. Transfers are only counted. */
data class FilterTotals(val expenses: Money, val incomes: Money, val count: Int, val unconverted: Int)

fun filterTotals(rows: List<HistoryEntry>, data: BudgetData, converter: MoneyConverter): FilterTotals {
    var exp = 0L
    var inc = 0L
    var missing = 0
    rows.forEach { r ->
        val t = (r as? HistoryEntry.Entry)?.txn ?: return@forEach
        val m = MainCurrency.amountOf(t, data, converter)
        when {
            m == null -> missing++
            t.isIncome -> inc = Math.addExact(inc, m.minor)
            else -> exp = Math.addExact(exp, m.minor)
        }
    }
    return FilterTotals(Money(exp), Money(inc), rows.size, missing)
}
