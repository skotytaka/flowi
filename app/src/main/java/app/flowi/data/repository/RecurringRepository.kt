package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.RecurringOccurrenceEntity
import app.flowi.data.db.RecurringRuleEntity
import app.flowi.data.db.RuleTagEntity
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.TxnTagEntity
import app.flowi.domain.budget.normalizeDate
import app.flowi.domain.model.EntryDraft
import app.flowi.domain.model.Money
import app.flowi.domain.model.PendingOccurrence
import app.flowi.domain.model.RecurringRule
import app.flowi.domain.model.TxnType
import app.flowi.domain.recurring.CatchUp
import app.flowi.domain.recurring.Frequency
import app.flowi.domain.recurring.OccurrenceStatus
import app.flowi.domain.recurring.RuleMode
import app.flowi.domain.recurring.Schedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.time.LocalDate

/** What the rule dialog edits. */
data class RuleInput(
    val type: TxnType,
    val amount: Money,
    val accountId: Long,
    val categoryId: Long?,
    /** Income source or expense description. */
    val text: String,
    val note: String = "",
    val frequency: Frequency,
    val interval: Int = 1,
    val weekday: Int = 1,
    val monthDay: Int = 1,
    /** ISO date. */
    val startDate: String,
    val endDate: String? = null,
    val maxCount: Int? = null,
    val mode: RuleMode = RuleMode.AUTO,
    val tags: List<Long> = emptyList(),
)

/** What deleting a rule removed, so it can be undone. */
data class RuleDeletion(
    val rule: RecurringRuleEntity,
    val tags: List<RuleTagEntity>,
    val occurrences: List<RecurringOccurrenceEntity>,
)

/** Result of a catch-up run. */
data class CatchUpResult(val added: Int, val pending: Int)

/**
 * Recurring incomes and expenses. [catchUp] creates every occurrence due up
 * to today exactly once: each date is first claimed by inserting its
 * (rule, date) row, which the unique index refuses a second time. So a
 * missed day, a reboot, the daily job and the app start can all run it
 * without duplicates.
 */
class RecurringRepository(
    private val db: FlowiDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val dao get() = db.recurringDao()
    private val tagDao get() = db.tagDao()
    private val txns get() = db.txnDao()
    private val categories get() = db.categoryDao()
    private val accounts get() = db.accountDao()

    private fun today(): LocalDate = LocalDate.now(clock)

    fun observeRules(): Flow<List<RecurringRule>> =
        combine(dao.observeRules(), tagDao.observeRuleTags()) { rules, tags -> rules.mapNotNull { it.toDomain(tags) } }

    /** Entries that were made by recurring rules. */
    fun observeEntryIds(): Flow<Set<Long>> = dao.observeOccurrences().map { l -> l.mapNotNull { it.txnId }.toSet() }

    /** The entries each rule made, by rule. */
    fun observeEntriesOfRules(): Flow<Map<Long, List<Long>>> = dao.observeOccurrences().map { l ->
        l.filter { it.txnId != null }.groupBy({ it.ruleId }, { it.txnId!! })
    }

    fun observePending(): Flow<List<PendingOccurrence>> =
        combine(observeRules(), dao.observeOccurrences()) { rules, occ ->
            val byId = rules.associateBy { it.id }
            occ.filter { it.status == OccurrenceStatus.PENDING.key }
                .mapNotNull { o -> byId[o.ruleId]?.let { PendingOccurrence(o.id, o.occurrenceDate, it) } }
                .sortedWith(compareBy({ it.date }, { it.id }))
        }

    suspend fun rules(): List<RecurringRule> = db.withTransaction {
        val tags = tagDao.ruleTags()
        dao.rules().mapNotNull { it.toDomain(tags) }
    }

    suspend fun rule(id: Long): RecurringRule? = db.withTransaction { dao.rule(id)?.toDomain(tagDao.ruleTags()) }

    private fun valid(input: RuleInput): Boolean {
        if (!input.amount.isPositive || input.interval !in 1..Schedule.MAX_INTERVAL) return false
        if (input.weekday !in 1..7 || input.monthDay !in 1..31) return false
        if (input.maxCount != null && input.maxCount < 1) return false
        val start = normalizeDate(input.startDate) ?: return false
        input.endDate?.let { e -> val end = normalizeDate(e) ?: return false; if (end < start) return false }
        return (input.type == TxnType.EXPENSE) == (input.categoryId != null)
    }

    /**
     * Create ([id] = null) or edit a rule. Null when invalid. An edit changes
     * only what has not happened yet: dates up to yesterday that were already
     * handled stay as they are, and every new date uses the new values.
     */
    suspend fun save(id: Long?, input: RuleInput): Long? {
        if (!valid(input)) return null
        return db.withTransaction {
            val account = accounts.byId(input.accountId)?.takeIf { it.archivedAt == 0L } ?: return@withTransaction null
            input.categoryId?.let { c -> categories.byId(c)?.takeIf { it.archivedAt == 0L } ?: return@withTransaction null }
            val old = id?.let { dao.rule(it) ?: return@withTransaction null }
            val yesterday = today().minusDays(1).toString()
            val row = RecurringRuleEntity(
                id = old?.id ?: 0, type = input.type.key, amountMinor = input.amount.minor, accountId = account.id,
                categoryId = if (input.type == TxnType.EXPENSE) input.categoryId else null,
                source = if (input.type == TxnType.INCOME) input.text.trim().ifBlank { "N/A" } else "",
                description = if (input.type == TxnType.EXPENSE) input.text.trim() else "",
                note = input.note.trim(), frequency = input.frequency.key, interval = input.interval,
                weekday = input.weekday, monthDay = input.monthDay,
                startDate = normalizeDate(input.startDate)!!, endDate = input.endDate?.let { normalizeDate(it) },
                maxCount = input.maxCount, mode = input.mode.key,
                generatedUntil = old?.let { o -> listOfNotNull(o.generatedUntil, yesterday).max() },
                paused = old?.paused ?: false, createdAt = old?.createdAt ?: clock.millis(),
            )
            val ruleId = if (old == null) dao.insertRule(row) else { dao.updateRule(row); row.id }
            tagDao.clearRuleTags(ruleId)
            tagDao.insertRuleTags(input.tags.distinct().filter { tagDao.byId(it) != null }.map { RuleTagEntity(ruleId, it) })
            ruleId
        }
    }

    suspend fun setPaused(id: Long, paused: Boolean) = db.withTransaction {
        dao.rule(id)?.let { r ->
            // resuming does not add the dates that passed while paused
            val until = if (!paused) listOfNotNull(r.generatedUntil, today().minusDays(1).toString()).max() else r.generatedUntil
            dao.updateRule(r.copy(paused = paused, generatedUntil = until))
        }
    }

    /** Deletes the rule; entries it created stay. Pending inbox items go with it. */
    suspend fun delete(id: Long): RuleDeletion? = db.withTransaction {
        val r = dao.rule(id) ?: return@withTransaction null
        val d = RuleDeletion(r, tagDao.ruleTags().filter { it.ruleId == id }, dao.occurrences().filter { it.ruleId == id })
        dao.deleteRule(id)
        d
    }

    suspend fun restore(d: RuleDeletion): Boolean = runCatching {
        db.withTransaction {
            dao.insertRule(d.rule)
            tagDao.insertRuleTags(d.tags.filter { tagDao.byId(it.tagId) != null })
            // an entry deleted in the meantime is no longer linked
            dao.insertOccurrences(d.occurrences.map { o -> if (o.txnId != null && txns.byId(o.txnId) == null) o.copy(txnId = null) else o })
        }
    }.isSuccess

    /**
     * Creates every occurrence due up to today. Auto rules add their entries;
     * "ask me" rules, and auto rules whose account or category was archived,
     * put the date in the inbox instead.
     */
    suspend fun catchUp(today: LocalDate = today()): CatchUpResult {
        var added = 0
        var pending = 0
        val ids = dao.rules().filter { !it.paused }.map { it.id }
        for (id in ids) db.withTransaction {
            val r = dao.rule(id) ?: return@withTransaction
            if (r.paused) return@withTransaction
            val schedule = r.schedule() ?: return@withTransaction
            val due = CatchUp.due(schedule, r.generatedUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, today, dao.occurrenceCount(id))
            val tags = tagDao.ruleTags().filter { it.ruleId == id }.map { it.tagId }
            for (date in due) {
                val iso = date.toString()
                val canAdd = r.mode == RuleMode.AUTO.key && usable(r)
                val occ = dao.insertOccurrence(
                    RecurringOccurrenceEntity(ruleId = id, occurrenceDate = iso,
                        status = if (canAdd) OccurrenceStatus.ADDED.key else OccurrenceStatus.PENDING.key, createdAt = clock.millis())
                )
                if (occ == -1L) continue                     // this date was already handled
                if (canAdd) {
                    val txn = insertEntry(r.toDraft(iso, tags))
                    dao.updateOccurrence(dao.occurrence(occ)!!.copy(txnId = txn))
                    added++
                } else pending++
            }
            val newest = listOfNotNull(r.generatedUntil, today.toString()).max()
            if (newest != r.generatedUntil) dao.updateRule(r.copy(generatedUntil = newest))
        }
        return CatchUpResult(added, pending)
    }

    private suspend fun usable(r: RecurringRuleEntity): Boolean {
        if (accounts.byId(r.accountId)?.archivedAt != 0L) return false
        return r.categoryId == null || categories.byId(r.categoryId)?.archivedAt == 0L
    }

    /**
     * Confirm an inbox item: adds the entry ([draft], or the rule's values
     * when null) on the occurrence's date unless the draft changes it.
     * Returns the new entry id, or null if it could not be added.
     */
    suspend fun confirm(occurrenceId: Long, draft: EntryDraft? = null): Long? = db.withTransaction {
        val o = dao.occurrence(occurrenceId)?.takeIf { it.status == OccurrenceStatus.PENDING.key } ?: return@withTransaction null
        val r = dao.rule(o.ruleId) ?: return@withTransaction null
        val d = draft ?: r.toDraft(o.occurrenceDate, tagDao.ruleTags().filter { it.ruleId == r.id }.map { it.tagId })
        val amount = d.amount?.takeIf { it.isPositive } ?: return@withTransaction null
        val account = d.accountId?.let { accounts.byId(it) }?.takeIf { it.archivedAt == 0L } ?: return@withTransaction null
        if (d.type == TxnType.EXPENSE) {
            d.categoryId?.let { categories.byId(it) }?.takeIf { it.archivedAt == 0L || it.isUnallocated } ?: return@withTransaction null
        }
        val txn = insertEntry(d.copy(amount = amount, accountId = account.id, date = normalizeDate(d.date) ?: o.occurrenceDate))
        dao.updateOccurrence(o.copy(status = OccurrenceStatus.ADDED.key, txnId = txn))
        txn
    }

    suspend fun skip(occurrenceId: Long): Boolean = setStatus(occurrenceId, OccurrenceStatus.PENDING, OccurrenceStatus.SKIPPED)

    /** Undo [skip]. */
    suspend fun unskip(occurrenceId: Long): Boolean = setStatus(occurrenceId, OccurrenceStatus.SKIPPED, OccurrenceStatus.PENDING)

    private suspend fun setStatus(id: Long, from: OccurrenceStatus, to: OccurrenceStatus): Boolean = db.withTransaction {
        val o = dao.occurrence(id)?.takeIf { it.status == from.key } ?: return@withTransaction false
        dao.updateOccurrence(o.copy(status = to.key))
        true
    }

    /** Inserts an income or expense from [d] (already checked). Runs inside a transaction. */
    private suspend fun insertEntry(d: EntryDraft): Long {
        val id = txns.insert(
            TxnEntity(
                type = d.type.key, categoryId = if (d.type == TxnType.EXPENSE) d.categoryId else null,
                source = if (d.type == TxnType.INCOME) d.text.ifBlank { "N/A" } else "",
                amountMinor = d.amount!!.minor, description = if (d.type == TxnType.EXPENSE) d.text else "",
                date = d.date, seq = txns.maxSeq(d.type.key) + 1, accountId = d.accountId!!,
                note = d.note, place = d.place, photoPath = d.photoPath,
            )
        )
        tagDao.insertTxnTags(d.tags.distinct().filter { tagDao.byId(it) != null }.map { TxnTagEntity(id, it) })
        return id
    }

    companion object {
        fun RecurringRuleEntity.schedule(): Schedule? = runCatching {
            Schedule(
                frequency = Frequency.of(frequency), start = LocalDate.parse(startDate), interval = interval,
                weekday = weekday.takeIf { it in 1..7 } ?: LocalDate.parse(startDate).dayOfWeek.value,
                monthDay = monthDay.takeIf { it in 1..31 } ?: LocalDate.parse(startDate).dayOfMonth,
                end = endDate?.let { LocalDate.parse(it) }, maxCount = maxCount,
            )
        }.getOrNull()

        fun RecurringRuleEntity.toDomain(allTags: List<RuleTagEntity>): RecurringRule? {
            val s = schedule() ?: return null
            return RecurringRule(
                id = id, type = TxnType.of(type), amount = Money(amountMinor), accountId = accountId,
                categoryId = categoryId, source = source, description = description, note = note, schedule = s,
                mode = RuleMode.of(mode), generatedUntil = generatedUntil, paused = paused,
                tags = allTags.filter { it.ruleId == id }.map { it.tagId }.sorted(),
            )
        }

        fun RecurringRuleEntity.toDraft(date: String, tags: List<Long>) = EntryDraft(
            type = TxnType.of(type), amount = Money(amountMinor), categoryId = categoryId, accountId = accountId,
            text = if (type == TxnType.INCOME.key) source else description, date = date, note = note, tags = tags,
        )
    }
}
