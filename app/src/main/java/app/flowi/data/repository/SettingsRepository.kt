package app.flowi.data.repository

import android.util.Log
import androidx.room.withTransaction
import app.flowi.data.crypto.SecretBox
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.toAppSettings
import app.flowi.domain.model.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Language, theme, currency, reset day and the AI provider and key.
 * Secrets (the API key, the auto-backup password) are stored encrypted with a
 * Keystore key, as "v1:" + base64(iv || ciphertext).
 */
class SettingsRepository(private val db: FlowiDatabase, private val secrets: SecretBox) {

    private val dao get() = db.settingDao()

    fun observeAll(): Flow<Map<String, String>> =
        dao.observeAll().map { rows -> rows.associate { it.key to it.value } }.distinctUntilChanged()

    fun observe(): Flow<AppSettings> = observeAll().map { it.toAppSettings() }.distinctUntilChanged()

    suspend fun get(key: String): String? = dao.get(key)
    suspend fun put(key: String, value: String) = dao.put(SettingEntity(key, value))
    suspend fun remove(key: String) = dao.remove(key)

    suspend fun setLanguage(code: String) = put(SettingKeys.LANGUAGE, code)
    suspend fun setTheme(key: String) = put(SettingKeys.THEME, key)
    /** Main currency, an ISO code from [app.flowi.domain.currency.Currencies]. */
    suspend fun setCurrency(code: String) = put(SettingKeys.CURRENCY, app.flowi.domain.currency.Currencies.normalize(code))
    suspend fun setMonthResetDay(day: Int) = put(SettingKeys.MONTH_RESET_DAY, day.coerceIn(1, 31).toString())
    suspend fun setAiProvider(key: String) = put(SettingKeys.AI_PROVIDER, key)
    suspend fun setHideAmounts(hide: Boolean) = put(SettingKeys.HIDE_AMOUNTS, if (hide) "1" else "0")

    // ── Secrets ──

    /** Decrypted value of an encrypted setting; "" when unset or unreadable. */
    private fun open(sealed: String?, key: String): String {
        if (sealed.isNullOrEmpty()) return ""
        return runCatching { secrets.open(sealed) }
            .onFailure { Log.e("Flowi", "Could not decrypt $key", it) }
            .getOrDefault("")
    }

    suspend fun getSecret(key: String): String = open(dao.get(key), key)

    suspend fun putSecret(key: String, value: String) {
        if (value.isEmpty()) dao.remove(key) else put(key, secrets.seal(value))
    }

    /** The AI provider's API key, "" when none is set. */
    fun observeApiKey(): Flow<String> =
        observeAll().map { it[SettingKeys.AI_API_KEY_ENC] }.distinctUntilChanged()
            .map { open(it, SettingKeys.AI_API_KEY_ENC) }
            .flowOn(Dispatchers.Default)

    suspend fun apiKey(): String = getSecret(SettingKeys.AI_API_KEY_ENC)

    suspend fun setApiKey(key: String) = putSecret(SettingKeys.AI_API_KEY_ENC, key)

    /**
     * One-time move of a plain-text API key (1.0.0-alpha01 and 0.9.x imports)
     * to the encrypted setting. The plain value is deleted in the same
     * transaction. Returns true if a key was moved.
     */
    suspend fun encryptPlainApiKey(): Boolean = db.withTransaction {
        val plain = dao.get(SettingKeys.AI_API_KEY) ?: return@withTransaction false
        if (plain.isNotEmpty()) put(SettingKeys.AI_API_KEY_ENC, secrets.seal(plain))
        dao.remove(SettingKeys.AI_API_KEY)
        plain.isNotEmpty()
    }
}
