package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.QuickTemplateEntity
import app.flowi.data.db.TemplateTagEntity
import app.flowi.domain.model.Money
import app.flowi.domain.model.QuickTemplate
import app.flowi.domain.model.TxnType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** A deleted favourite, for undo. */
data class TemplateRemoval(val row: QuickTemplateEntity, val tags: List<TemplateTagEntity>)

/** Quick-add favourites in the user's order. */
class TemplateRepository(private val db: FlowiDatabase) {
    private val dao get() = db.templateDao()
    private val tagDao get() = db.tagDao()

    fun observe(): Flow<List<QuickTemplate>> = combine(dao.observeAll(), tagDao.observeTemplateTags()) { rows, tags ->
        rows.map { r -> r.toDomain(tags.filter { it.templateId == r.id }.map { it.tagId }.sorted()) }
    }

    /** Creates ([QuickTemplate.id] = 0) or updates. An amount that is not positive is saved as "ask". */
    suspend fun save(t: QuickTemplate): Long = db.withTransaction {
        val old = if (t.id != 0L) dao.byId(t.id) else null
        val row = QuickTemplateEntity(
            id = old?.id ?: 0L, type = t.type.key, amountMinor = t.amount?.takeIf { it.isPositive }?.minor,
            categoryId = t.categoryId?.takeIf { t.type == TxnType.EXPENSE && db.categoryDao().byId(it) != null },
            accountId = t.accountId?.takeIf { db.accountDao().byId(it) != null },
            source = if (t.type == TxnType.INCOME) t.text.trim() else "",
            description = if (t.type == TxnType.EXPENSE) t.text.trim() else "",
            sortOrder = old?.sortOrder ?: (dao.maxSortOrder() + 1),
        )
        val id = if (old == null) dao.insert(row) else { dao.update(row); row.id }
        tagDao.clearTemplateTags(id)
        tagDao.insertTemplateTags(t.tags.distinct().filter { tagDao.byId(it) != null }.map { TemplateTagEntity(id, it) })
        id
    }

    /** Saves the order after a drag; ids not listed keep their order at the end. */
    suspend fun setOrder(ids: List<Long>) = db.withTransaction {
        val pos = ids.withIndex().associate { (i, id) -> id to i }
        val sorted = dao.all().withIndex().sortedBy { (i, t) -> pos[t.id] ?: (ids.size + i) }.map { it.value }
        dao.updateAll(sorted.mapIndexedNotNull { i, t -> if (t.sortOrder != i) t.copy(sortOrder = i) else null })
    }

    suspend fun delete(id: Long): TemplateRemoval? = db.withTransaction {
        val row = dao.byId(id) ?: return@withTransaction null
        val tags = tagDao.templateTags().filter { it.templateId == id }
        dao.deleteById(id)
        TemplateRemoval(row, tags)
    }

    suspend fun restore(r: TemplateRemoval): Boolean = runCatching {
        db.withTransaction {
            // the category or account may be gone by now
            dao.insert(
                r.row.copy(
                    categoryId = r.row.categoryId?.takeIf { db.categoryDao().byId(it) != null },
                    accountId = r.row.accountId?.takeIf { db.accountDao().byId(it) != null },
                )
            )
            tagDao.insertTemplateTags(r.tags.filter { tagDao.byId(it.tagId) != null })
        }
    }.isSuccess

    private fun QuickTemplateEntity.toDomain(tags: List<Long>) = QuickTemplate(
        id = id, type = TxnType.of(type), amount = amountMinor?.let { Money(it) }, categoryId = categoryId, accountId = accountId,
        text = if (type == TxnType.INCOME.key) source else description, tags = tags,
    )
}
