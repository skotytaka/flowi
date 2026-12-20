package app.flowi.data.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.crypto.KeystoreSecretCipher
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.testutil.FakeDeviceClock
import app.flowi.testutil.FakePinMac
import app.flowi.testutil.fakeSecretBox
import app.flowi.ui.lock.isResetWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class AppResetTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var ctx: Context
    private lateinit var db: FlowiDatabase
    private val clock = Clock.fixed(Instant.parse("2026-12-20T12:00:00Z"), ZoneOffset.UTC)
    private val deletedKeys = mutableListOf<String>()
    private var workCancelled = false
    private var foldersReleased = false

    private fun prefs(name: String) = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)

    @Before fun setUp() = runBlocking {
        ctx = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        val settings = SettingsRepository(db, fakeSecretBox())
        BackupRepository(db, settings, "test", clock).importLegacyJson(
            javaClass.classLoader!!.getResource("legacy/v097_full.json")!!.readText()
        )
        settings.put(SettingKeys.AUTO_BACKUP_FREQUENCY, "weekly")
        // a lock with a PIN and some wrong attempts
        val lock = LockManager(SecurityPrefs(prefs(SecurityPrefs.FILE)), PinHasher(FakePinMac()), FakeDeviceClock(),
            iterations = { 1_000 }, hashDispatcher = Dispatchers.Unconfined)
        lock.setPin("1234"); lock.checkPin("0000")
        prefs(BackupRepository.LEGACY_PREFS_FILE).edit().putString(BackupRepository.LEGACY_PREFS_KEY, "{}").commit()
        Unit
    }

    @After fun tearDown() = db.close()

    private fun reset(files: File) = AppReset(
        db = db,
        prefs = listOf(prefs(SecurityPrefs.FILE), prefs(BackupRepository.LEGACY_PREFS_FILE)),
        dirs = listOf(files),
        keys = { deletedKeys += it },
        cancelBackgroundWork = { workCancelled = true },
        releaseFolderAccess = { foldersReleased = true },
    )

    @Test fun `forgot PIN wipes the database, settings, lock, files and keys`() = runBlocking {
        val files = tmp.newFolder("files")
        File(files, "photo.jpg").writeText("x")
        File(files, "sub").mkdir(); File(files, "sub/a.txt").writeText("y")
        assertTrue(BudgetRepository(db, clock).snapshot().txns.isNotEmpty())

        assertEquals(emptyList<String>(), reset(files).wipe())

        val after = BudgetRepository(db, clock).snapshot()
        assertTrue(after.txns.isEmpty())
        assertTrue(after.categories.isEmpty())
        assertTrue(db.settingDao().all().isEmpty())          // language, API key, auto-backup setup...
        assertTrue(prefs(SecurityPrefs.FILE).all.isEmpty())   // PIN, lock, wrong-PIN count
        assertNull(prefs(BackupRepository.LEGACY_PREFS_FILE).getString(BackupRepository.LEGACY_PREFS_KEY, null))
        assertEquals(0, files.listFiles()!!.size)
        assertEquals(listOf(KeystoreSecretCipher.ALIAS, KeystorePinMac.ALIAS, BIOMETRIC_KEY_ALIAS), deletedKeys)
        assertTrue(workCancelled)
        assertTrue(foldersReleased)
        // and a new process starts unlocked, without a PIN
        assertFalse(SecurityPrefs(prefs(SecurityPrefs.FILE)).config().lockEnabled)
    }

    @Test fun `a failing step is reported and the others still run`() {
        val r = AppReset(db, listOf(prefs(SecurityPrefs.FILE)), emptyList(),
            keys = { if (it == KeystorePinMac.ALIAS) error("boom") else deletedKeys += it },
            cancelBackgroundWork = { error("no work manager") }, releaseFolderAccess = {})
        assertEquals(listOf("work", "key:${KeystorePinMac.ALIAS}"), r.wipe())
        assertTrue(prefs(SecurityPrefs.FILE).all.isEmpty())
        assertEquals(listOf(KeystoreSecretCipher.ALIAS, BIOMETRIC_KEY_ALIAS), deletedKeys)
    }

    @Test fun `the confirmation word must match, case and spaces aside`() {
        assertTrue(isResetWord(" delete ", "DELETE"))
        assertTrue(isResetWord("видалити", "ВИДАЛИТИ"))
        assertTrue(isResetWord("löschen", "LÖSCHEN"))
        assertTrue(isResetWord("حذف", "حذف"))
        assertFalse(isResetWord("DELET", "DELETE"))
        assertFalse(isResetWord("", ""))
    }
}
