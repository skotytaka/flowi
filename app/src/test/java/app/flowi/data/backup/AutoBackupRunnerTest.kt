package app.flowi.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.crypto.BackupCrypto
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingEntity
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class AutoBackupRunnerTest {

    private class FakeFolder(var accessible: Boolean = true, var failWrites: Boolean = false) : BackupFolder {
        val files = linkedMapOf<String, ByteArray>()
        override fun isAccessible() = accessible
        override fun listNames() = files.keys.toList()
        override fun write(name: String, bytes: ByteArray) {
            if (failWrites) error("disk full")
            files[name] = bytes
        }
        override fun delete(name: String) = files.remove(name) != null
    }

    private lateinit var db: FlowiDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var backup: BackupRepository
    private var now = Instant.parse("2026-12-20T10:15:00Z")
    private val clock get() = Clock.fixed(now, ZoneOffset.UTC)
    private fun runner() = AutoBackupRunner(backup, settings, clock)

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResource("legacy/$name")!!.readText()

    @Before fun setUp() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(db, fakeSecretBox())
        backup = BackupRepository(db, settings, "test")
        backup.importLegacyJson(fixture("v091_old.json"))
        settings.put(SettingKeys.AUTO_BACKUP_FREQUENCY, "weekly")
    }

    @After fun tearDown() = db.close()

    @Test fun `writes a plain backup and records the time`() = runBlocking {
        val folder = FakeFolder()
        assertEquals(AutoBackupRunner.Outcome.DONE, runner().run(folder))
        val (name, bytes) = folder.files.entries.single()
        assertEquals("flowi_auto_2026-12-20_1015.json", name)
        assertEquals("flowi-backup", JSONObject(String(bytes)).getString("format"))
        assertEquals(now.toEpochMilli().toString(), settings.get(SettingKeys.AUTO_BACKUP_LAST_SUCCESS))
        // not due again the same week
        assertEquals(AutoBackupRunner.Outcome.NOT_DUE, runner().run(folder))
        assertEquals(1, folder.files.size)
    }

    @Test fun `with a password the file is encrypted`() = runBlocking {
        settings.putSecret(SettingKeys.AUTO_BACKUP_PASSWORD_ENC, "pw")
        val folder = FakeFolder()
        runner().run(folder)
        val (name, bytes) = folder.files.entries.single()
        assertTrue(name.endsWith(".flowi"))
        assertTrue(BackupCrypto.isEncrypted(bytes))
        assertTrue(backup.decodeFile(bytes, "pw".toCharArray()).contains("flowi-backup"))
    }

    @Test fun `an unreadable saved password never falls back to a plain file`() = runBlocking {
        db.settingDao().put(SettingEntity(SettingKeys.AUTO_BACKUP_PASSWORD_ENC, "v1:broken!"))
        val folder = FakeFolder()
        assertEquals(AutoBackupRunner.Outcome.FAILED, runner().run(folder))
        assertTrue(folder.files.isEmpty())
        assertTrue(settings.get(SettingKeys.AUTO_BACKUP_LAST_ERROR)!!.endsWith("|auto_err_password"))
    }

    @Test fun `old automatic backups beyond keep are removed, nothing else`() = runBlocking {
        settings.put(SettingKeys.AUTO_BACKUP_KEEP, "3")
        val folder = FakeFolder()
        folder.files["my_notes.json"] = ByteArray(1)
        repeat(5) { i ->
            now = Instant.parse("2026-12-20T10:15:00Z").plusSeconds(i * 8L * 24 * 3600)
            assertEquals(AutoBackupRunner.Outcome.DONE, runner().run(folder))
        }
        val own = folder.files.keys.filter(AutoBackupPolicy::isOwnFile)
        assertEquals(3, own.size)
        assertTrue("my_notes.json" in folder.files)
        assertEquals(listOf("flowi_auto_2027-01-05_1015.json", "flowi_auto_2027-01-13_1015.json", "flowi_auto_2027-01-21_1015.json"), own.sorted())
    }

    @Test fun `a missing folder or a failed write is recorded and keeps the last success`() = runBlocking {
        assertEquals(AutoBackupRunner.Outcome.FAILED, runner().run(null))
        assertTrue(settings.get(SettingKeys.AUTO_BACKUP_LAST_ERROR)!!.endsWith("|auto_err_folder"))
        assertEquals(AutoBackupRunner.Outcome.FAILED, runner().run(FakeFolder(accessible = false)))
        assertEquals(AutoBackupRunner.Outcome.FAILED, runner().run(FakeFolder(failWrites = true)))
        assertTrue(settings.get(SettingKeys.AUTO_BACKUP_LAST_ERROR)!!.endsWith("|auto_err_write"))
        assertNull(settings.get(SettingKeys.AUTO_BACKUP_LAST_SUCCESS))
        // the next success clears the error
        assertEquals(AutoBackupRunner.Outcome.DONE, runner().run(FakeFolder()))
        assertNull(settings.get(SettingKeys.AUTO_BACKUP_LAST_ERROR))
    }

    @Test fun `off does nothing, even when forced`() = runBlocking {
        settings.put(SettingKeys.AUTO_BACKUP_FREQUENCY, "off")
        val folder = FakeFolder()
        assertEquals(AutoBackupRunner.Outcome.NOT_DUE, runner().run(folder, force = true))
        assertTrue(folder.files.isEmpty())
    }

    @Test fun `back up now ignores the schedule`() = runBlocking {
        val folder = FakeFolder()
        runner().run(folder)
        now = now.plusSeconds(120)
        assertEquals(AutoBackupRunner.Outcome.DONE, runner().run(folder, force = true))
        assertEquals(2, folder.files.size)
        assertFalse(folder.files.keys.any { !AutoBackupPolicy.isOwnFile(it) })
    }
}
