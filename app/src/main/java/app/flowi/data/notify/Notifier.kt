package app.flowi.data.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.flowi.MainActivity
import app.flowi.R
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.RateRepository
import app.flowi.data.repository.RecurringRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.budget.BudgetCalculator
import app.flowi.domain.budget.BudgetPeriod
import app.flowi.domain.budget.PeriodFilter
import app.flowi.domain.currency.Currencies
import app.flowi.domain.currency.MainCurrency
import app.flowi.domain.currency.MoneyConverter
import app.flowi.domain.notify.NotificationPlanner
import app.flowi.domain.notify.NotificationPrefs
import app.flowi.domain.notify.NotificationState
import app.flowi.ui.components.AmountMasker
import app.flowi.ui.strings.kT
import app.flowi.ui.strings.Formats
import app.flowi.ui.strings.plural
import app.flowi.ui.strings.t
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.LocalDate

/** Where a tapped notification, widget or tile leads (after the app lock, if any). */
object OpenTarget {
    const val EXTRA = "flowi_open"
    const val HOME = "home"
    const val RECURRING = "recurring"
    const val SETTINGS = "settings"
    const val ADD_EXPENSE = "add_expense"
    const val ADD_INCOME = "add_income"
    const val ADD_TEXT = "add_text"
    private const val CATEGORY = "flowi_category"
    private val known = setOf(HOME, RECURRING, SETTINGS, ADD_EXPENSE, ADD_INCOME, ADD_TEXT)

    /** The category [ADD_EXPENSE] starts with, when a category widget was tapped. */
    var category: Long? = null
        private set

    /** Set from the tapped notification; the app screen reads it once it is shown (after unlocking). */
    val request = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun from(intent: Intent?) {
        intent?.getStringExtra(EXTRA)?.takeIf { it in known }?.let {
            category = intent.getLongExtra(CATEGORY, 0L).takeIf { id -> id > 0 }
            request.value = it
        }
        intent?.removeExtra(EXTRA)
    }

    /** Opens Flowi at [target], bringing a running one to the front. */
    fun intent(context: Context, target: String, category: Long? = null): Intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA, target)
        .apply { if (category != null) putExtra(CATEGORY, category) }
}

/**
 * On-device notifications only: upcoming recurring expenses, categories that
 * ran out, and recurring dates waiting for confirmation. Each type has its
 * own channel and switch; all start off. Decisions come from
 * [NotificationPlanner]; this class only reads data and shows them.
 */
class Notifier(
    private val context: Context,
    private val settings: SettingsRepository,
    private val budget: BudgetRepository,
    private val recurring: RecurringRepository,
    private val rates: RateRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    private val mutex = Mutex()

    suspend fun prefs(): NotificationPrefs = NotificationPrefs(
        bills = settings.get(SettingKeys.NOTIFY_BILLS) == "1",
        billDays = settings.get(SettingKeys.NOTIFY_BILL_DAYS)?.toIntOrNull()?.coerceIn(0, 3) ?: 1,
        lowCategory = settings.get(SettingKeys.NOTIFY_LOW) == "1",
        inbox = settings.get(SettingKeys.NOTIFY_INBOX) == "1",
        debts = settings.get(SettingKeys.NOTIFY_DEBTS) == "1",
    )

    suspend fun setPrefs(p: NotificationPrefs) {
        settings.put(SettingKeys.NOTIFY_BILLS, if (p.bills) "1" else "0")
        settings.put(SettingKeys.NOTIFY_BILL_DAYS, p.billDays.coerceIn(0, 3).toString())
        settings.put(SettingKeys.NOTIFY_LOW, if (p.lowCategory) "1" else "0")
        settings.put(SettingKeys.NOTIFY_INBOX, if (p.inbox) "1" else "0")
        settings.put(SettingKeys.NOTIFY_DEBTS, if (p.debts) "1" else "0")
    }

    /** False when Android blocks them (permission denied on 13+, or turned off for the app). */
    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Channels carry the names users see in the system settings; recreated in the app language. */
    fun createChannels(language: String) {
        val tr = kT[language] ?: kT.getValue("en")
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        listOf(
            Triple(CH_BILLS, "notif_ch_bills", NotificationManager.IMPORTANCE_DEFAULT),
            Triple(CH_LOW, "notif_ch_low", NotificationManager.IMPORTANCE_DEFAULT),
            Triple(CH_INBOX, "notif_ch_inbox", NotificationManager.IMPORTANCE_DEFAULT),
            Triple(CH_DEBTS, "notif_ch_debts", NotificationManager.IMPORTANCE_DEFAULT),
        ).forEach { (id, key, importance) -> nm.createNotificationChannel(NotificationChannel(id, t(tr, key), importance)) }
    }

    /** The daily run: reminders, used-up categories, inbox. */
    suspend fun daily() = run(bills = true)

    /** After entries changed (an expense was added, catch-up ran): no reminders, only what changed. */
    suspend fun afterChange() = run(bills = false)

    private suspend fun run(bills: Boolean) = mutex.withLock {
        val p = prefs()
        if (!p.anyOn) return@withLock
        val s = settings.observe().first()
        createChannels(s.language)
        if (!canPost()) return@withLock
        val tr = kT[s.language] ?: kT.getValue("en")
        var state = readState()
        val today = LocalDate.now(clock)
        val rules = recurring.rules()
        val data = budget.snapshot()

        if (bills && p.bills) {
            val due = NotificationPlanner.bills(rules, today, p.billDays, state)
            due.forEach { b ->
                val cur = data.account(b.rule.accountId)?.currency ?: s.currency
                val what = b.rule.description.ifBlank { data.category(b.rule.categoryId)?.name ?: "" }
                val text = (if (p.billDays == 0) t(tr, "notif_bill_today") else plural(tr, "notif_bill_text", p.billDays))
                    .replace("{what}", what).replace("{amount}", AmountMasker.text(b.rule.amount, Currencies.symbol(cur), s.hideAmounts, s.language))
                post(CH_BILLS, ID_BILL + b.rule.id.toInt(), t(tr, "notif_bill_title"), text, OpenTarget.RECURRING)
            }
            state = NotificationPlanner.afterBills(state, due, rules.map { it.id }.toSet())
        }
        if (bills && p.debts) {
            val due = NotificationPlanner.debts(data.debts, today, p.billDays, state)
            due.forEach { d ->
                val text = t(tr, if (d.iOwe) "notif_debt_owe" else "notif_debt_owed").replace("{person}", d.person).replace("{date}", Formats.date(d.dueDate!!, s.language))
                    .replace("{amount}", AmountMasker.text(d.left, Currencies.symbol(d.currency), s.hideAmounts, s.language))
                post(CH_DEBTS, ID_DEBT + d.id.toInt(), t(tr, "notif_debt_title"), text, OpenTarget.HOME)
            }
            state = NotificationPlanner.afterDebts(state, due, data.debts.map { it.id }.toSet())
        }
        if (p.lowCategory) {
            val inMain = MainCurrency.of(data, MoneyConverter(s.currency, rates.table()))
            val filter = PeriodFilter(BudgetPeriod.ALL, s.monthResetDay, clock)
            val summary = BudgetCalculator.summarize(inMain.data, filter)
            val monthStart = PeriodFilter(BudgetPeriod.MONTH, s.monthResetDay, clock).monthRange.first
            val low = NotificationPlanner.lowCategories(summary, monthStart, state)
            low.forEach { l ->
                val text = t(tr, "notif_low_text").replace("{category}", l.name)
                    .replace("{amount}", AmountMasker.text(l.remaining, Currencies.symbol(s.currency), s.hideAmounts, s.language))
                post(CH_LOW, ID_LOW + l.categoryId.toInt(), t(tr, "notif_low_title"), text, OpenTarget.HOME)
            }
            state = NotificationPlanner.afterLow(state, low, monthStart)
        }
        if (p.inbox) {
            val pending = recurring.observePending().first()
            val fresh = NotificationPlanner.newInbox(pending.map { it.id }, state)
            if (fresh.isNotEmpty()) {
                post(CH_INBOX, ID_INBOX, t(tr, "notif_inbox_title"),
                    plural(tr, "notif_inbox_text", pending.size), OpenTarget.HOME)
            }
            state = NotificationPlanner.afterInbox(state, pending.map { it.id })
        }
        writeState(state)
    }

    private fun post(channel: String, id: Int, title: String, text: String, open: String) {
        val intent = OpenTarget.intent(context, open)
        val pi = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            // nothing private on the lock screen: amounts and names only when unlocked
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.app_name)).build()
            )
            .build()
        if (!canPost()) return
        @SuppressLint("MissingPermission")      // canPost checked it; revoked meanwhile is a SecurityException
        fun show() = NotificationManagerCompat.from(context).notify(id, n)
        runCatching { show() }
    }

    private suspend fun readState(): NotificationState = runCatching {
        val o = JSONObject(settings.get(SettingKeys.NOTIFY_STATE) ?: "{}")
        fun map(name: String): Map<Long, String> = o.optJSONObject(name)?.let { m -> m.keys().asSequence().associate { it.toLong() to m.getString(it) } } ?: emptyMap()
        NotificationState(
            bills = map("bills"), low = map("low"), debts = map("debts"),
            inbox = o.optJSONArray("inbox")?.let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() } ?: emptySet(),
        )
    }.getOrDefault(NotificationState())

    private suspend fun writeState(s: NotificationState) {
        val o = JSONObject()
            .put("bills", JSONObject().apply { s.bills.forEach { (k, v) -> put(k.toString(), v) } })
            .put("low", JSONObject().apply { s.low.forEach { (k, v) -> put(k.toString(), v) } })
            .put("debts", JSONObject().apply { s.debts.forEach { (k, v) -> put(k.toString(), v) } })
            .put("inbox", JSONArray(s.inbox.toList()))
        settings.put(SettingKeys.NOTIFY_STATE, o.toString())
    }

    companion object {
        const val CH_BILLS = "bills"
        const val CH_LOW = "low_budget"
        const val CH_INBOX = "recurring_inbox"
        private const val ID_BILL = 100_000
        private const val ID_LOW = 200_000
        private const val ID_INBOX = 300_000
        const val CH_DEBTS = "debts"
        private const val ID_DEBT = 400_000
    }
}
