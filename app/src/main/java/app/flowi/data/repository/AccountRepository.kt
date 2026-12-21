package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.AccountEntity
import app.flowi.data.db.AccountGroupEntity
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.toDomain
import app.flowi.data.db.toEntity
import app.flowi.domain.currency.Currencies
import app.flowi.domain.model.Account
import app.flowi.domain.model.Money
import java.time.Clock

enum class SaveAccountResult { SAVED, INVALID, DUPLICATE_NAME, CURRENCY_LOCKED, NOT_FOUND }

/** What deleting an account did, so it can be undone. */
data class AccountDeletion(val account: Account, val archived: Boolean)

/** What the account dialog edits. */
data class AccountInput(
    val name: String,
    val icon: String = "",
    val color: Int = 0,
    val currency: String,
    val startingBalance: Money = Money.ZERO,
    val includeInTotal: Boolean = true,
    val groupId: Long? = null,
)

/**
 * Accounts: where money is. Balances are never stored; they are computed
 * from the starting balance, the entries and the transfers.
 */
class AccountRepository(
    private val db: FlowiDatabase,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val accounts get() = db.accountDao()

    /** True when the account has entries or transfers; its currency is then fixed. */
    suspend fun isUsed(id: Long): Boolean = db.withTransaction {
        accounts.txnCount(id) > 0 || accounts.transferCount(id) > 0 || db.recurringDao().rulesOnAccount(id) > 0 ||
            db.planDao().debtsOnAccount(id) > 0
    }

    /**
     * Create ([editId] = null) or update an account. Names are trimmed and
     * unique among active accounts. The currency of an account with entries
     * or transfers cannot change: every amount on it is in that currency.
     * Returns the result and, when saved, the account id.
     */
    suspend fun save(editId: Long?, input: AccountInput): Pair<SaveAccountResult, Long?> {
        val name = input.name.trim()
        if (name.isEmpty() || !Currencies.isSupported(input.currency)) return SaveAccountResult.INVALID to null
        return db.withTransaction {
            val existing = editId?.let { accounts.byId(it) ?: return@withTransaction SaveAccountResult.NOT_FOUND to null }
            if (existing != null && existing.archivedAt != 0L) return@withTransaction SaveAccountResult.NOT_FOUND to null
            val clash = accounts.all().firstOrNull { it.archivedAt == 0L && it.id != editId && it.name.equals(name, ignoreCase = true) }
            if (clash != null) return@withTransaction SaveAccountResult.DUPLICATE_NAME to null
            if (existing != null && existing.currency != input.currency &&
                (accounts.txnCount(existing.id) > 0 || accounts.transferCount(existing.id) > 0 || db.planDao().debtsOnAccount(existing.id) > 0)
            ) return@withTransaction SaveAccountResult.CURRENCY_LOCKED to null
            val groupId = input.groupId?.takeIf { accounts.groupById(it) != null }
            val row = AccountEntity(
                id = existing?.id ?: 0L, name = name, icon = input.icon.trim().take(MAX_ICON_LENGTH),
                color = input.color, currency = input.currency,
                startingBalanceMinor = input.startingBalance.minor, includeInTotal = input.includeInTotal,
                groupId = groupId, sortOrder = existing?.sortOrder ?: (accounts.maxSortOrder() + 1),
            )
            if (existing == null) SaveAccountResult.SAVED to accounts.insert(row)
            else { accounts.update(row); SaveAccountResult.SAVED to row.id }
        }
    }

    /**
     * An account with entries or transfers is archived (hidden; its entries
     * stay in history and stats), an unused one is deleted. The last active
     * account cannot be removed. Returns what happened, for undo.
     */
    suspend fun delete(id: Long): AccountDeletion? = db.withTransaction {
        val row = accounts.byId(id) ?: return@withTransaction null
        if (row.archivedAt != 0L) return@withTransaction null
        if (accounts.all().count { it.archivedAt == 0L } <= 1) return@withTransaction null
        // recurring rules keep pointing at it: archive, never delete
        if (accounts.txnCount(id) > 0 || accounts.transferCount(id) > 0 || db.recurringDao().rulesOnAccount(id) > 0 ||
            db.planDao().debtsOnAccount(id) > 0) {
            accounts.update(row.copy(archivedAt = clock.millis().coerceAtLeast(1L)))
            AccountDeletion(row.toDomain(), archived = true)
        } else {
            accounts.deleteById(id)
            AccountDeletion(row.toDomain(), archived = false)
        }
    }

    /** Undo [delete]: unarchive, or insert the row again with its id. */
    suspend fun undoDelete(d: AccountDeletion): Boolean = runCatching {
        db.withTransaction {
            if (d.archived) {
                // back where it was, not at the end
                val row = accounts.byId(d.account.id) ?: error("archived account is gone")
                accounts.update(row.copy(archivedAt = 0L))
            } else {
                val groupId = d.account.groupId?.takeIf { accounts.groupById(it) != null }
                accounts.insert(d.account.copy(groupId = groupId).toEntity())
            }
        }
    }.isSuccess

    /** Bring an archived account back, at the end of the list. */
    suspend fun restore(id: Long): Boolean = db.withTransaction {
        val row = accounts.byId(id) ?: return@withTransaction false
        if (row.archivedAt == 0L) return@withTransaction true
        accounts.update(row.copy(archivedAt = 0L, sortOrder = accounts.maxSortOrder() + 1))
        true
    }

    /** Save the user's order of the active accounts; unlisted ones keep their order after them. */
    suspend fun setOrder(orderedIds: List<Long>) = db.withTransaction {
        val active = accounts.all().filter { it.archivedAt == 0L }.sortedWith(compareBy({ it.sortOrder }, { it.id }))
        val pos = orderedIds.withIndex().associate { (i, id) -> id to i }
        val sorted = active.sortedWith(compareBy { pos[it.id] ?: (orderedIds.size + active.indexOf(it)) })
        accounts.updateAll(sorted.mapIndexedNotNull { i, a -> if (a.sortOrder != i) a.copy(sortOrder = i) else null })
    }

    /** Move one active account one place up (-1) or down (+1). */
    suspend fun move(id: Long, delta: Int) = db.withTransaction {
        val ids = accounts.all().filter { it.archivedAt == 0L }.sortedWith(compareBy({ it.sortOrder }, { it.id })).map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        val j = i + delta
        if (i < 0 || j !in ids.indices) return@withTransaction
        ids.add(j, ids.removeAt(i))
        setOrder(ids)
    }

    // ── Groups ──

    /** New group at the end; null when the name is blank or already used. */
    suspend fun addGroup(name: String): Long? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return db.withTransaction {
            if (accounts.groups().any { it.name.equals(n, ignoreCase = true) }) return@withTransaction null
            accounts.insertGroup(AccountGroupEntity(name = n, sortOrder = accounts.maxGroupSortOrder() + 1))
        }
    }

    suspend fun renameGroup(id: Long, name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        return db.withTransaction {
            val g = accounts.groupById(id) ?: return@withTransaction false
            if (accounts.groups().any { it.id != id && it.name.equals(n, ignoreCase = true) }) return@withTransaction false
            accounts.updateGroup(g.copy(name = n))
            true
        }
    }

    /** Removes the group; its accounts stay, without a group. */
    suspend fun deleteGroup(id: Long) = db.withTransaction {
        accounts.all().filter { it.groupId == id }.forEach { accounts.update(it.copy(groupId = null)) }
        accounts.deleteGroup(id)
    }

    /** Collapsed or expanded on the Budget screen; remembered. */
    suspend fun setGroupCollapsed(id: Long, collapsed: Boolean) = db.withTransaction {
        accounts.groupById(id)?.let { accounts.updateGroup(it.copy(collapsed = collapsed)) }
    }

    suspend fun moveGroup(id: Long, delta: Int) = db.withTransaction {
        val list = accounts.groups().sortedWith(compareBy({ it.sortOrder }, { it.id })).toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return@withTransaction
        list.add(j, list.removeAt(i))
        list.forEachIndexed { k, g -> if (g.sortOrder != k) accounts.updateGroup(g.copy(sortOrder = k)) }
    }

    /** The last account an entry was added to, if it still exists. */
    suspend fun lastUsed(): Long? = db.settingDao().get(SettingKeys.LAST_ACCOUNT)?.toLongOrNull()

    companion object {
        const val MAX_ICON_LENGTH = 16
    }
}
