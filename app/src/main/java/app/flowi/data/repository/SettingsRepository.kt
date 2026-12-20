package app.flowi.data.repository

import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.db.toAppSettings
import app.flowi.domain.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Language, theme, currency, reset day and the AI provider and key. */
class SettingsRepository(private val db: FlowiDatabase) {

    private val dao get() = db.settingDao()

    fun observeAll(): Flow<Map<String, String>> =
        dao.observeAll().map { rows -> rows.associate { it.key to it.value } }.distinctUntilChanged()

    fun observe(): Flow<AppSettings> = observeAll().map { it.toAppSettings() }.distinctUntilChanged()

    suspend fun get(key: String): String? = dao.get(key)
    suspend fun put(key: String, value: String) = dao.put(SettingEntity(key, value))
    suspend fun remove(key: String) = dao.remove(key)

    suspend fun setLanguage(code: String) = put(SettingKeys.LANGUAGE, code)
    suspend fun setTheme(key: String) = put(SettingKeys.THEME, key)
    suspend fun setCurrency(name: String) = put(SettingKeys.CURRENCY, name)
    suspend fun setMonthResetDay(day: Int) = put(SettingKeys.MONTH_RESET_DAY, day.coerceIn(1, 31).toString())
    suspend fun setAiProvider(key: String) = put(SettingKeys.AI_PROVIDER, key)

    /** The AI provider's API key, "" when none is set. */
    fun observeApiKey(): Flow<String> =
        observeAll().map { it[SettingKeys.AI_API_KEY].orEmpty() }.distinctUntilChanged()

    suspend fun apiKey(): String = dao.get(SettingKeys.AI_API_KEY).orEmpty()

    suspend fun setApiKey(key: String) {
        if (key.isEmpty()) dao.remove(SettingKeys.AI_API_KEY) else put(SettingKeys.AI_API_KEY, key)
    }
}
