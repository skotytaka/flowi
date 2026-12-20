package app.flowi.data.backup

import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TxnEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Flowi backup file, format version 2 (1.0.0 and later):
 * ```
 * {"format":"flowi-backup","version":2,"app_version":"1.0.0","created_utc":"2026-12-20T19:00:00Z",
 *  "data":{"categories":[…],"txns":[…],"settings":{…}}}
 * ```
 * Amounts are integer cents, percents integer basis points. Secrets (API
 * keys, the auto-backup password) are never written.
 */
object BackupFormat {
    const val FORMAT = "flowi-backup"
    const val VERSION = 2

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
            })
        }
        val settings = JSONObject()
        snapshot.settings.filterKeys { it in SettingKeys.DATA_KEYS }.forEach { (k, v) -> settings.put(k, v) }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("app_version", appVersion)
            .put("created_utc", createdUtc.toString())
            .put("data", JSONObject().put("categories", cats).put("txns", txns).put("settings", settings))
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
                )
            }
        }
        val settings = data.optJSONObject("settings")?.let { o ->
            o.keys().asSequence().filter { it in SettingKeys.DATA_KEYS }.associateWith { o.getString(it) }
        } ?: emptyMap()
        return DataSnapshot(cats, txns, settings)
    }
}
