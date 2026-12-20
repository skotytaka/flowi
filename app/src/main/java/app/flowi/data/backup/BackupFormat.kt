package app.flowi.data.backup

import app.flowi.data.db.AccountEntity
import app.flowi.data.db.AccountGroupEntity
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FxRateEntity
import app.flowi.data.db.TransferEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TxnEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Flowi backup file, format version 3 (1.0.0-alpha04 and later):
 * ```
 * {"format":"flowi-backup","version":3,"app_version":"1.0.0","created_utc":"2026-12-20T19:00:00Z",
 *  "data":{"categories":[…],"txns":[…],"settings":{…},
 *          "accounts":[…],"account_groups":[…],"transfers":[…],"manual_rates":[…]}}
 * ```
 * Amounts are integer hundredths in the account's currency, percents integer
 * basis points, rates decimal strings. Secrets (API keys, the auto-backup
 * password) and downloaded rates are never written.
 *
 * Version 2 files (no accounts) still import: every entry goes into one
 * default account in the file's currency.
 */
object BackupFormat {
    const val FORMAT = "flowi-backup"
    const val VERSION = 3

    /** True if [json] is a new-format backup (otherwise it may be a 0.9.x file). */
    fun isFlowiBackup(json: JSONObject): Boolean = json.optString("format") == FORMAT

    fun write(snapshot: DataSnapshot, appVersion: String, createdUtc: Instant): String {
        val cats = JSONArray()
        snapshot.categories.forEach { c ->
            cats.put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("mode", c.mode)
                c.valueBps?.let { put("value_bps", it) }
                c.valueMinor?.let { put("value_minor", it) }
                put("overdraft", c.overdraft); put("kind", c.kind); put("sort_order", c.sortOrder)
                put("unallocated", c.isUnallocated); put("archived_at", c.archivedAt)
            })
        }
        val txns = JSONArray()
        snapshot.txns.forEach { t ->
            txns.put(JSONObject().apply {
                put("id", t.id); put("type", t.type)
                t.categoryId?.let { put("category_id", it) }
                put("source", t.source); put("amount_minor", t.amountMinor); put("description", t.description)
                put("date", t.date); put("split_group", t.splitGroup); put("seq", t.seq)
                put("account_id", t.accountId)
            })
        }
        val accounts = JSONArray()
        snapshot.accounts.forEach { a ->
            accounts.put(JSONObject().apply {
                put("id", a.id); put("name", a.name); put("icon", a.icon); put("color", a.color)
                put("currency", a.currency); put("starting_balance_minor", a.startingBalanceMinor)
                put("include_in_total", a.includeInTotal); a.groupId?.let { put("group_id", it) }
                put("sort_order", a.sortOrder); put("archived_at", a.archivedAt)
            })
        }
        val groups = JSONArray()
        snapshot.groups.forEach { g ->
            groups.put(JSONObject().put("id", g.id).put("name", g.name).put("sort_order", g.sortOrder).put("collapsed", g.collapsed))
        }
        val transfers = JSONArray()
        snapshot.transfers.forEach { t ->
            transfers.put(JSONObject().apply {
                put("id", t.id); put("from_account", t.fromAccount); put("to_account", t.toAccount)
                put("from_amount_minor", t.fromAmountMinor); put("to_amount_minor", t.toAmountMinor)
                put("rate", t.rate); put("date", t.date); put("note", t.note); put("seq", t.seq)
            })
        }
        val rates = JSONArray()
        snapshot.manualRates.forEach { r ->
            rates.put(JSONObject().put("base", r.base).put("quote", r.quote).put("rate", r.rate)
                .put("rate_date", r.rateDate).put("set_at", r.fetchedAt))
        }
        val settings = JSONObject()
        snapshot.settings.filterKeys { it in SettingKeys.DATA_KEYS }.forEach { (k, v) -> settings.put(k, v) }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("app_version", appVersion)
            .put("created_utc", createdUtc.toString())
            .put("data", JSONObject().put("categories", cats).put("txns", txns).put("settings", settings)
                .put("accounts", accounts).put("account_groups", groups).put("transfers", transfers)
                .put("manual_rates", rates))
            .toString(2)
    }

    /** Throws on a newer format version or missing fields. Validation happens in [DataSnapshot.validate]. */
    fun read(json: JSONObject): DataSnapshot {
        require(isFlowiBackup(json)) { "not a Flowi backup" }
        val version = json.getInt("version")
        require(version <= VERSION) { "this backup was made by a newer Flowi (format $version)" }
        val data = json.getJSONObject("data")
        val cats = data.getJSONArray("categories").let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                CategoryEntity(
                    id = o.getLong("id"),
                    name = o.getString("name"),
                    mode = o.getString("mode"),
                    valueBps = if (o.has("value_bps")) o.getInt("value_bps") else null,
                    valueMinor = if (o.has("value_minor")) o.getLong("value_minor") else null,
                    overdraft = o.optBoolean("overdraft", false),
                    kind = o.optString("kind", "spending"),
                    sortOrder = o.optInt("sort_order", 0),
                    isUnallocated = o.optBoolean("unallocated", false),
                    archivedAt = o.optLong("archived_at", 0L),
                )
            }
        }
        val txns = data.getJSONArray("txns").let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                TxnEntity(
                    id = o.getLong("id"),
                    type = o.getString("type"),
                    categoryId = if (o.has("category_id")) o.getLong("category_id") else null,
                    source = o.optString("source", ""),
                    amountMinor = o.getLong("amount_minor"),
                    description = o.optString("description", ""),
                    date = o.getString("date"),
                    splitGroup = o.optString("split_group", ""),
                    seq = o.optLong("seq", 0L),
                    accountId = if (version >= 3) o.getLong("account_id") else DataSnapshot.DEFAULT_ACCOUNT_ID,
                )
            }
        }
        val settings = data.optJSONObject("settings")?.let { o ->
            o.keys().asSequence().filter { it in SettingKeys.DATA_KEYS }.associateWith { o.getString(it) }
        } ?: emptyMap()
        if (version < 3) return DataSnapshot(cats, txns, settings).withDefaultAccount()

        fun objects(name: String): List<JSONObject> = data.getJSONArray(name).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val accounts = objects("accounts").map { o ->
            AccountEntity(
                id = o.getLong("id"), name = o.getString("name"), icon = o.optString("icon", ""),
                color = o.optInt("color", 0), currency = o.getString("currency"),
                startingBalanceMinor = o.getLong("starting_balance_minor"),
                includeInTotal = o.optBoolean("include_in_total", true),
                groupId = if (o.has("group_id")) o.getLong("group_id") else null,
                sortOrder = o.optInt("sort_order", 0), archivedAt = o.optLong("archived_at", 0L),
            )
        }
        val groups = objects("account_groups").map { o ->
            AccountGroupEntity(o.getLong("id"), o.getString("name"), o.optInt("sort_order", 0), o.optBoolean("collapsed", false))
        }
        val transfers = objects("transfers").map { o ->
            TransferEntity(
                id = o.getLong("id"), fromAccount = o.getLong("from_account"), toAccount = o.getLong("to_account"),
                fromAmountMinor = o.getLong("from_amount_minor"), toAmountMinor = o.getLong("to_amount_minor"),
                rate = o.getString("rate"), date = o.getString("date"), note = o.optString("note", ""),
                seq = o.optLong("seq", 0L),
            )
        }
        val rates = objects("manual_rates").map { o ->
            FxRateEntity(
                base = o.getString("base"), quote = o.getString("quote"), rate = o.getString("rate"),
                rateDate = o.getString("rate_date"), fetchedAt = o.optLong("set_at", 0L), isManual = true,
            )
        }
        return DataSnapshot(cats, txns, settings, accounts, groups, transfers, rates).withDefaultAccount()
    }
}
