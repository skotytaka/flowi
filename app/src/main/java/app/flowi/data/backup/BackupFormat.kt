package app.flowi.data.backup

import app.flowi.data.db.AccountEntity
import app.flowi.data.db.AccountGroupEntity
import app.flowi.data.db.CategoryEntity
import app.flowi.data.db.FxRateEntity
import app.flowi.data.db.TransferEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.TxnEntity
import app.flowi.data.db.QuickTemplateEntity
import app.flowi.data.db.RecurringOccurrenceEntity
import app.flowi.data.db.RecurringRuleEntity
import app.flowi.data.db.RuleTagEntity
import app.flowi.data.db.SavedFilterEntity
import app.flowi.data.db.DebtEntity
import app.flowi.data.db.DebtPaymentEntity
import app.flowi.data.db.RolloverEntity
import app.flowi.data.db.TagEntity
import app.flowi.data.db.TemplateTagEntity
import app.flowi.data.db.TxnTagEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Flowi backup file, format version 5 (1.0.0-alpha06 and later):
 * ```
 * {"format":"flowi-backup","version":5,"app_version":"1.0.0","created_utc":"2026-12-20T19:00:00Z",
 *  "data":{"categories":[…],"txns":[…],"settings":{…},
 *          "accounts":[…],"account_groups":[…],"transfers":[…],"manual_rates":[…],
 *          "tags":[…],"recurring_rules":[…],"recurring_occurrences":[…],
 *          "quick_templates":[…],"saved_filters":[…],
 *          "rollovers":[…],"debts":[…]}}
 * ```
 * Entries carry note, place, photo (a file name: the photo itself is only in
 * a full .zip backup) and tag ids; categories carry parent_id. Rules and
 * favourites carry their tag ids. Format 3 files have none of these.
 * Format 5 adds rollover and goal fields on categories, rollovers, and debts
 * with their repayments. A category may carry an icon key (1.0.0); it is
 * optional, so the format number stays the same.
 *
 * Amounts are integer hundredths in the account's currency, percents integer
 * basis points, rates decimal strings. Secrets (API keys, the auto-backup
 * password) and downloaded rates are never written.
 *
 * Version 2 files (no accounts) still import: every entry goes into one
 * default account in the file's currency.
 */
object BackupFormat {
    const val FORMAT = "flowi-backup"
    const val VERSION = 5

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
                c.parentId?.let { put("parent_id", it) }
                put("rollover", c.rollover); put("rollover_negative", c.rolloverNegative)
                c.rolloverTarget?.let { put("rollover_target", it) }; c.rolloverFrom?.let { put("rollover_from", it) }
                c.goalTargetMinor?.let { put("goal_target_minor", it) }; c.goalDeadline?.let { put("goal_deadline", it) }
                put("goal_before_minor", c.goalBeforeMinor)
                if (c.icon.isNotEmpty()) put("icon", c.icon)
            })
        }
        val tagsByTxn = snapshot.txnTags.groupBy({ it.txnId }, { it.tagId })
        val txns = JSONArray()
        snapshot.txns.forEach { t ->
            txns.put(JSONObject().apply {
                put("id", t.id); put("type", t.type)
                t.categoryId?.let { put("category_id", it) }
                put("source", t.source); put("amount_minor", t.amountMinor); put("description", t.description)
                put("date", t.date); put("split_group", t.splitGroup); put("seq", t.seq)
                put("account_id", t.accountId)
                put("note", t.note); put("place", t.place); put("photo", t.photoPath)
                tagsByTxn[t.id]?.let { put("tags", JSONArray(it.sorted())) }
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
        val tags = JSONArray()
        snapshot.tags.forEach { tags.put(JSONObject().put("id", it.id).put("name", it.name)) }
        val tagsByRule = snapshot.ruleTags.groupBy({ it.ruleId }, { it.tagId })
        val rules = JSONArray()
        snapshot.rules.forEach { r ->
            rules.put(JSONObject().apply {
                put("id", r.id); put("type", r.type); put("amount_minor", r.amountMinor); put("account_id", r.accountId)
                r.categoryId?.let { put("category_id", it) }
                put("source", r.source); put("description", r.description); put("note", r.note)
                put("frequency", r.frequency); put("interval", r.interval); put("weekday", r.weekday); put("month_day", r.monthDay)
                put("start_date", r.startDate); r.endDate?.let { put("end_date", it) }; r.maxCount?.let { put("max_count", it) }
                put("mode", r.mode); r.generatedUntil?.let { put("generated_until", it) }
                put("paused", r.paused); put("created_at", r.createdAt)
                put("tags", JSONArray((tagsByRule[r.id] ?: emptyList()).sorted()))
            })
        }
        val occurrences = JSONArray()
        snapshot.occurrences.forEach { o ->
            occurrences.put(JSONObject().apply {
                put("id", o.id); put("rule_id", o.ruleId); put("date", o.occurrenceDate); put("status", o.status)
                o.txnId?.let { put("txn_id", it) }; put("created_at", o.createdAt)
            })
        }
        val tagsByTemplate = snapshot.templateTags.groupBy({ it.templateId }, { it.tagId })
        val templates = JSONArray()
        snapshot.templates.forEach { t ->
            templates.put(JSONObject().apply {
                put("id", t.id); put("type", t.type); t.amountMinor?.let { put("amount_minor", it) }
                t.categoryId?.let { put("category_id", it) }; t.accountId?.let { put("account_id", it) }
                put("source", t.source); put("description", t.description); put("sort_order", t.sortOrder)
                put("tags", JSONArray((tagsByTemplate[t.id] ?: emptyList()).sorted()))
            })
        }
        val filters = JSONArray()
        snapshot.savedFilters.forEach { f ->
            filters.put(JSONObject().put("id", f.id).put("name", f.name).put("spec", f.spec).put("sort_order", f.sortOrder))
        }
        val rollovers = JSONArray()
        snapshot.rollovers.forEach { r ->
            rollovers.put(JSONObject().put("category_id", r.categoryId).put("month_start", r.monthStart).put("amount_minor", r.amountMinor)
                .put("currency", r.currency).put("fixed", r.isFixed).apply { r.targetId?.let { put("target_id", it) } })
        }
        val paymentsOf = snapshot.debtPayments.groupBy { it.debtId }
        val debts = JSONArray()
        snapshot.debts.forEach { d ->
            debts.put(JSONObject().apply {
                put("id", d.id); put("i_owe", d.iOwe); put("person", d.person); put("amount_minor", d.amountMinor); put("currency", d.currency)
                put("date", d.date); d.dueDate?.let { put("due_date", it) }; put("note", d.note); d.accountId?.let { put("account_id", it) }
                put("remind", d.remind); put("closed_at", d.closedAt)
                put("payments", JSONArray().apply {
                    paymentsOf[d.id]?.forEach { p ->
                        put(JSONObject().put("id", p.id).put("amount_minor", p.amountMinor).put("date", p.date).put("note", p.note)
                            .apply { p.accountId?.let { put("account_id", it) } })
                    }
                })
            })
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
                .put("manual_rates", rates)
                .put("tags", tags).put("recurring_rules", rules).put("recurring_occurrences", occurrences)
                .put("quick_templates", templates).put("saved_filters", filters)
                .put("rollovers", rollovers).put("debts", debts))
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
                    parentId = if (version >= 4 && o.has("parent_id")) o.getLong("parent_id") else null,
                    rollover = if (version >= 5) o.optString("rollover", "reset") else "reset",
                    rolloverNegative = version >= 5 && o.optBoolean("rollover_negative", false),
                    rolloverTarget = if (version >= 5 && o.has("rollover_target")) o.getLong("rollover_target") else null,
                    rolloverFrom = if (version >= 5 && o.has("rollover_from")) o.getString("rollover_from") else null,
                    goalTargetMinor = if (version >= 5 && o.has("goal_target_minor")) o.getLong("goal_target_minor") else null,
                    goalDeadline = if (version >= 5 && o.has("goal_deadline")) o.getString("goal_deadline") else null,
                    goalBeforeMinor = if (version >= 5) o.optLong("goal_before_minor", 0L) else 0L,
                    icon = o.optString("icon", ""),
                )
            }
        }
        val txnTags = ArrayList<TxnTagEntity>()
        val txns = data.getJSONArray("txns").let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                if (version >= 4) o.optJSONArray("tags")?.let { ids -> (0 until ids.length()).forEach { txnTags += TxnTagEntity(o.getLong("id"), ids.getLong(it)) } }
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
                    note = if (version >= 4) o.optString("note", "") else "",
                    place = if (version >= 4) o.optString("place", "") else "",
                    photoPath = if (version >= 4) o.optString("photo", "") else "",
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
        if (version < 4) return DataSnapshot(cats, txns, settings, accounts, groups, transfers, rates).withDefaultAccount()

        fun ids(o: JSONObject): List<Long> = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: emptyList()
        val tags = objects("tags").map { o -> TagEntity(o.getLong("id"), o.getString("name")) }
        val ruleTags = ArrayList<RuleTagEntity>()
        val rules = objects("recurring_rules").map { o ->
            ids(o).forEach { ruleTags += RuleTagEntity(o.getLong("id"), it) }
            RecurringRuleEntity(
                id = o.getLong("id"), type = o.getString("type"), amountMinor = o.getLong("amount_minor"),
                accountId = o.getLong("account_id"), categoryId = if (o.has("category_id")) o.getLong("category_id") else null,
                source = o.optString("source", ""), description = o.optString("description", ""), note = o.optString("note", ""),
                frequency = o.getString("frequency"), interval = o.optInt("interval", 1), weekday = o.optInt("weekday", 0),
                monthDay = o.optInt("month_day", 0), startDate = o.getString("start_date"),
                endDate = if (o.has("end_date")) o.getString("end_date") else null,
                maxCount = if (o.has("max_count")) o.getInt("max_count") else null,
                mode = o.optString("mode", "auto"),
                generatedUntil = if (o.has("generated_until")) o.getString("generated_until") else null,
                paused = o.optBoolean("paused", false), createdAt = o.optLong("created_at", 0L),
            )
        }
        val occurrences = objects("recurring_occurrences").map { o ->
            RecurringOccurrenceEntity(
                id = o.getLong("id"), ruleId = o.getLong("rule_id"), occurrenceDate = o.getString("date"),
                status = o.getString("status"), txnId = if (o.has("txn_id")) o.getLong("txn_id") else null,
                createdAt = o.optLong("created_at", 0L),
            )
        }
        val templateTags = ArrayList<TemplateTagEntity>()
        val templates = objects("quick_templates").map { o ->
            ids(o).forEach { templateTags += TemplateTagEntity(o.getLong("id"), it) }
            QuickTemplateEntity(
                id = o.getLong("id"), type = o.optString("type", "EXPENSE"),
                amountMinor = if (o.has("amount_minor")) o.getLong("amount_minor") else null,
                categoryId = if (o.has("category_id")) o.getLong("category_id") else null,
                accountId = if (o.has("account_id")) o.getLong("account_id") else null,
                source = o.optString("source", ""), description = o.optString("description", ""),
                sortOrder = o.optInt("sort_order", 0),
            )
        }
        val filters = objects("saved_filters").map { o ->
            SavedFilterEntity(o.getLong("id"), o.getString("name"), o.getString("spec"), o.optInt("sort_order", 0))
        }
        val rollovers = if (version < 5) emptyList() else objects("rollovers").map { o ->
            RolloverEntity(o.getLong("category_id"), o.getString("month_start"), o.getLong("amount_minor"),
                if (o.has("target_id")) o.getLong("target_id") else null, o.getString("currency"), o.optBoolean("fixed", false))
        }
        val payments = ArrayList<DebtPaymentEntity>()
        val debts = if (version < 5) emptyList() else objects("debts").map { o ->
            val id = o.getLong("id")
            o.getJSONArray("payments").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.forEach { p ->
                payments += DebtPaymentEntity(p.getLong("id"), id, p.getLong("amount_minor"), p.getString("date"),
                    if (p.has("account_id")) p.getLong("account_id") else null, p.optString("note", ""))
            }
            DebtEntity(
                id = id, iOwe = o.getBoolean("i_owe"), person = o.getString("person"), amountMinor = o.getLong("amount_minor"),
                currency = o.getString("currency"), date = o.getString("date"), dueDate = if (o.has("due_date")) o.getString("due_date") else null,
                note = o.optString("note", ""), accountId = if (o.has("account_id")) o.getLong("account_id") else null,
                remind = o.optBoolean("remind", true), closedAt = o.optLong("closed_at", 0L),
            )
        }
        return DataSnapshot(
            cats, txns, settings, accounts, groups, transfers, rates,
            tags = tags, txnTags = txnTags, rules = rules, ruleTags = ruleTags, occurrences = occurrences,
            templates = templates, templateTags = templateTags, savedFilters = filters,
            rollovers = rollovers, debts = debts, debtPayments = payments,
        ).withDefaultAccount()
    }
}
