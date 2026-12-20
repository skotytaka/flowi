package app.flowi.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.crypto.SecretBox
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.testutil.FakeSecretCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** API key storage: encrypted at rest, migrated from plain text, never exported. */
@RunWith(RobolectricTestRunner::class)
class SecretsTest {

    private lateinit var db: FlowiDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var backup: BackupRepository

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(db, SecretBox(FakeSecretCipher()))
        backup = BackupRepository(db, settings, "test")
    }

    @After fun tearDown() = db.close()

    @Test fun `secret box round trip uses the v1 prefix`() {
        val box = SecretBox(FakeSecretCipher())
        val sealed = box.seal("sk-ünïcode-123")
        assertTrue(sealed.startsWith("v1:"))
        assertFalse(sealed.contains("sk-"))
        assertEquals("sk-ünïcode-123", box.open(sealed))
        assertNotEquals(sealed, box.seal("sk-ünïcode-123"))      // fresh IV every time
        try { box.open("plain"); fail("unknown format must be refused") } catch (_: IllegalArgumentException) { }
    }

    @Test fun `the key is stored encrypted and read back`() = runBlocking {
        settings.setApiKey("sk-abc")
        val stored = db.settingDao().get(SettingKeys.AI_API_KEY_ENC)!!
        assertTrue(stored.startsWith("v1:"))
        assertFalse(stored.contains("sk-abc"))
        assertNull(db.settingDao().get(SettingKeys.AI_API_KEY))
        assertEquals("sk-abc", settings.apiKey())
        assertEquals("sk-abc", settings.observeApiKey().first())
        settings.setApiKey("")
        assertNull(db.settingDao().get(SettingKeys.AI_API_KEY_ENC))
        assertEquals("", settings.apiKey())
    }

    @Test fun `a plain key from alpha01 is encrypted once and the plain value deleted`() = runBlocking {
        db.settingDao().put(SettingEntity(SettingKeys.AI_API_KEY, "sk-plain"))
        assertTrue(settings.encryptPlainApiKey())
        assertNull(db.settingDao().get(SettingKeys.AI_API_KEY))
        assertEquals("sk-plain", settings.apiKey())
        assertFalse(settings.encryptPlainApiKey())                  // nothing left to move
        assertEquals("sk-plain", settings.apiKey())
    }

    @Test fun `an unreadable stored key reads as empty instead of crashing`() = runBlocking {
        db.settingDao().put(SettingEntity(SettingKeys.AI_API_KEY_ENC, "v2:garbage"))
        assertEquals("", settings.apiKey())
    }

    @Test fun `importing a 0_9_x file with a key stores it encrypted`() = runBlocking {
        backup.importLegacyJson(fixture("v097_full.json"))
        assertNull(db.settingDao().get(SettingKeys.AI_API_KEY))
        assertEquals("sk-test-123", settings.apiKey())
    }

    @Test fun `importing a file without a key keeps the current key`() = runBlocking {
        settings.setApiKey("sk-mine")
        backup.importLegacyJson(fixture("v091_old.json"))
        assertEquals("sk-mine", settings.apiKey())
        backup.importJson(backup.exportJson())
        assertEquals("sk-mine", settings.apiKey())
    }

    @Test fun `exports never contain the key`() = runBlocking {
        backup.importLegacyJson(fixture("v097_full.json"))
        val json = backup.exportJson()
        assertFalse(json.contains("sk-test-123"))
        assertFalse(json.contains(SettingKeys.AI_API_KEY_ENC))
        assertFalse(json.contains("v1:"))
    }
}
