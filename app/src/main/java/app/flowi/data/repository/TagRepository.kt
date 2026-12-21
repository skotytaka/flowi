package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.RuleTagEntity
import app.flowi.data.db.TagEntity
import app.flowi.data.db.TemplateTagEntity
import app.flowi.data.db.TxnTagEntity

/** A deleted or merged tag with everything it was on, for undo. */
data class TagRemoval(
    val tag: TagEntity,
    val txns: List<TxnTagEntity>,
    val rules: List<RuleTagEntity>,
    val templates: List<TemplateTagEntity>,
    /** Set by a merge: the tag that took over, and the links it gained. */
    val mergedInto: Long? = null,
    val gainedTxns: List<TxnTagEntity> = emptyList(),
    val gainedRules: List<RuleTagEntity> = emptyList(),
    val gainedTemplates: List<TemplateTagEntity> = emptyList(),
)

/** Tags: names are unique ignoring case, a leading # is dropped. */
class TagRepository(private val db: FlowiDatabase) {
    private val dao get() = db.tagDao()

    private suspend fun find(name: String): TagEntity? = dao.byName(name)
        // SQLite's NOCASE only knows ASCII: compare the rest (Cyrillic, umlauts) here
        ?: dao.all().firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The tag called [name], created if needed; null for a blank name. */
    suspend fun getOrCreate(name: String): Long? {
        val n = clean(name) ?: return null
        return db.withTransaction { find(n)?.id ?: dao.insert(TagEntity(name = n)) }
    }

    /** False when the name is blank or another tag has it (merge them instead). */
    suspend fun rename(id: Long, name: String): Boolean {
        val n = clean(name) ?: return false
        return db.withTransaction {
            val tag = dao.byId(id) ?: return@withTransaction false
            if (find(n)?.let { it.id != id } == true) return@withTransaction false
            dao.update(tag.copy(name = n))
            true
        }
    }

    /** Moves everything from [from] to [into] and removes [from]. */
    suspend fun merge(from: Long, into: Long): TagRemoval? = db.withTransaction {
        if (from == into || dao.byId(into) == null) return@withTransaction null
        val removal = capture(from) ?: return@withTransaction null
        val txns = dao.txnTagsOf(into).map { it.txnId }.toSet()
        val rules = dao.ruleTagsOf(into).map { it.ruleId }.toSet()
        val templates = dao.templateTagsOf(into).map { it.templateId }.toSet()
        val gT = removal.txns.filter { it.txnId !in txns }.map { it.copy(tagId = into) }
        val gR = removal.rules.filter { it.ruleId !in rules }.map { it.copy(tagId = into) }
        val gF = removal.templates.filter { it.templateId !in templates }.map { it.copy(tagId = into) }
        dao.insertTxnTags(gT); dao.insertRuleTags(gR); dao.insertTemplateTags(gF)
        dao.deleteById(from)
        removal.copy(mergedInto = into, gainedTxns = gT, gainedRules = gR, gainedTemplates = gF)
    }

    /** Removes the tag; entries, rules and favourites stay without it. */
    suspend fun delete(id: Long): TagRemoval? = db.withTransaction {
        capture(id)?.also { dao.deleteById(id) }
    }

    private suspend fun capture(id: Long): TagRemoval? =
        dao.byId(id)?.let { TagRemoval(it, dao.txnTagsOf(id), dao.ruleTagsOf(id), dao.templateTagsOf(id)) }

    /** Undo of [delete] or [merge]. Links to things deleted since are dropped. */
    suspend fun restore(r: TagRemoval): Boolean = runCatching {
        db.withTransaction {
            dao.insert(r.tag)
            r.gainedTxns.forEach { dao.deleteTxnTag(it.txnId, it.tagId) }
            r.gainedRules.forEach { dao.deleteRuleTag(it.ruleId, it.tagId) }
            r.gainedTemplates.forEach { dao.deleteTemplateTag(it.templateId, it.tagId) }
            dao.insertTxnTags(r.txns.filter { db.txnDao().byId(it.txnId) != null })
            dao.insertRuleTags(r.rules.filter { db.recurringDao().rule(it.ruleId) != null })
            val left = db.templateDao().all().map { it.id }.toSet()
            dao.insertTemplateTags(r.templates.filter { it.templateId in left })
        }
    }.isSuccess

    companion object {
        const val MAX_LENGTH = 40
        fun clean(name: String): String? =
            name.trim().trimStart('#').trim().replace(Regex("\\s+"), " ").take(MAX_LENGTH).trim().ifBlank { null }
    }
}
