package app.flowi.data.repository

import androidx.room.withTransaction
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.domain.model.CategoryKind
import app.flowi.domain.model.CategoryMode
import app.flowi.domain.model.Money

data class StarterCategory(val name: String, val valueBps: Int, val kind: CategoryKind)

/** What the first-start pages collected. */
data class FirstSteps(val currency: String, val accountName: String, val startingBalance: Money, val categories: List<StarterCategory>)

/** The pages shown once on a fresh install. */
class OnboardingRepository(
    private val db: FlowiDatabase, private val settings: SettingsRepository, private val budget: BudgetRepository, private val accounts: AccountRepository,
) {
    /**
     * True only when Flowi was never set up and holds nothing: anyone who
     * updates from an earlier version, or already added something, goes
     * straight to the app.
     */
    suspend fun isNeeded(): Boolean {
        if (settings.get(SettingKeys.ONBOARDING_DONE) != null) return false
        val d = budget.snapshot()
        val empty = d.txns.isEmpty() && d.transfers.isEmpty() && d.debts.isEmpty() && d.categories.none { !it.isUnallocated } &&
            d.accounts.size <= 1 && d.accounts.all { it.startingBalance.isZero && it.groupId == null }
        if (!empty) markDone()
        return empty
    }

    suspend fun markDone() = settings.put(SettingKeys.ONBOARDING_DONE, "1")

    /** Sets the chosen language if it is still unset: the phone's own, when Flowi has it. */
    suspend fun suggestLanguage(phone: String, supported: Set<String>) {
        if (settings.get(SettingKeys.LANGUAGE) == null && phone in supported) settings.setLanguage(phone)
    }

    /** All or nothing; the empty first account becomes the user's. */
    suspend fun apply(s: FirstSteps) = db.withTransaction {
        settings.setCurrency(s.currency)
        val account = budget.ensureDefaultAccount()
        accounts.save(account, AccountInput(s.accountName, currency = s.currency, startingBalance = s.startingBalance))
        s.categories.forEach { budget.saveCategory(null, it.name, CategoryMode.PERCENTAGE, it.valueBps, Money.ZERO, false, it.kind) }
        markDone()
    }
}
