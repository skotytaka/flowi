package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SavedFilterEntity
import app.flowi.domain.search.TxnFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class SavedFilter(val id: Long, val name: String, val filter: TxnFilter)

/** Named History filters in the user's order. */
class SavedFilterRepository(private val db: FlowiDatabase) {
    private val dao get() = db.savedFilterDao()

    fun observe(): Flow<List<SavedFilter>> =
        dao.observeAll().map { l -> l.map { SavedFilter(it.id, it.name, TxnFilter.fromJson(it.spec)) } }

    /** Saves [filter] as [name]; an existing filter with that name is replaced. Null for a blank name. */
    suspend fun save(name: String, filter: TxnFilter): Long? {
        val n = name.trim().take(40).ifBlank { return null }
        return db.withTransaction {
            val old = dao.all().firstOrNull { it.name.equals(n, ignoreCase = true) }
            if (old != null) {
                dao.update(old.copy(name = n, spec = filter.toJson()))
                old.id
            } else dao.insert(SavedFilterEntity(name = n, spec = filter.toJson(), sortOrder = dao.maxSortOrder() + 1))
        }
    }

    /** False when the name is blank or taken. */
    suspend fun rename(id: Long, name: String): Boolean {
        val n = name.trim().take(40).ifBlank { return false }
        return db.withTransaction {
            val all = dao.all()
            val row = all.firstOrNull { it.id == id } ?: return@withTransaction false
            if (all.any { it.id != id && it.name.equals(n, ignoreCase = true) }) return@withTransaction false
            dao.update(row.copy(name = n))
            true
        }
    }

    suspend fun move(id: Long, delta: Int) = db.withTransaction {
        val all = dao.all().toMutableList()
        val from = all.indexOfFirst { it.id == id }
        if (from < 0) return@withTransaction
        all.add((from + delta).coerceIn(0, all.size - 1), all.removeAt(from))
        dao.updateAll(all.mapIndexedNotNull { i, f -> if (f.sortOrder != i) f.copy(sortOrder = i) else null })
    }

    suspend fun delete(id: Long): SavedFilterEntity? =
        db.withTransaction { dao.all().firstOrNull { it.id == id }?.also { dao.deleteById(id) } }

    suspend fun restore(row: SavedFilterEntity): Boolean = runCatching { dao.insert(row) }.isSuccess
}
