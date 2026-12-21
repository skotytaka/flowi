package app.flowi.data.backup

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.crypto.BackupDecryptionException
import app.flowi.data.crypto.StreamCrypto
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.photo.PhotoCleanup
import app.flowi.data.photo.PhotoStore
import app.flowi.data.place.placeText
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.BudgetRepository
import app.flowi.data.repository.PasswordRequiredException
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.EntryExtras
import app.flowi.domain.model.Money
import app.flowi.testutil.fakeSecretBox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class FullBackupTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val work = File(ctx.cacheDir, "w")
    private val file = File(ctx.cacheDir, "full.bin")
    private val pw = "šifra 123".toCharArray()

    private fun photo(name: String, size: Int = 700_000) = File(ctx.cacheDir, name).apply { writeBytes(Random(size).nextBytes(size)) }

    @Test fun `plain zip round trip, missing photos are left out`() {
        val a = photo("p_a.jpg")
        FullBackup.write(file.outputStream(), "{\"x\":\"Їжа\"}", listOf(a, File(ctx.cacheDir, "p_gone.jpg")), null)
        assertTrue(FullBackup.isZip(file.readBytes()))
        val c = FullBackup.read(file, null, work)
        assertEquals("{\"x\":\"Їжа\"}", c.json)
        assertEquals(setOf("p_a.jpg"), c.photos.keys)
        assertArrayEquals(a.readBytes(), c.photos.getValue("p_a.jpg").readBytes())
    }

    @Test fun `encrypted round trip, wrong password, no password`() {
        val a = photo("p_a.jpg")
        FullBackup.write(file.outputStream(), "{}", listOf(a), pw, iterations = 1000)
        assertTrue(FullBackup.isFullBackup(file.readBytes()))
        assertFalse(FullBackup.isZip(file.readBytes()))
        assertArrayEquals(a.readBytes(), FullBackup.read(file, pw, work).photos.getValue("p_a.jpg").readBytes())
        assertThrows(PasswordRequiredException::class.java) { FullBackup.read(file, null, work) }
        assertThrows(BackupDecryptionException::class.java) { FullBackup.read(file, "nope".toCharArray(), work) }
    }

    @Test fun `changed, cut or reordered encrypted data is refused`() {
        val plain = Random(1).nextBytes(600_000)                 // three pieces
        val enc = ByteArrayOutputStream().also { o -> StreamCrypto.encrypting(o, pw, 1000).use { it.write(plain) } }.toByteArray()
        fun dec(b: ByteArray) = ByteArrayOutputStream().also { StreamCrypto.decrypt(ByteArrayInputStream(b), it, pw) }.toByteArray()
        assertArrayEquals(plain, dec(enc))
        val header = 8 + 1 + 4 + 16 + 8
        val piece = 5 + 256 * 1024 + 16
        fun refused(b: ByteArray) = assertThrows(BackupDecryptionException::class.java) { dec(b) }
        refused(enc.copyOf(header + 2 * piece))                                              // cut between pieces
        refused(enc.copyOf(enc.size - 1))
        refused(enc.copyOf().also { it[header + 100] = (it[header + 100] + 1).toByte() })
        refused(enc.copyOf(header) + enc.copyOfRange(header + piece, header + 2 * piece) + enc.copyOfRange(header, header + piece) + enc.copyOfRange(header + 2 * piece, enc.size))
        refused(enc.copyOf(header + piece).also { it[header] = 1 })                           // "last" flag forged
        refused(enc + 0)
        // empty input still makes a valid file
        val empty = ByteArrayOutputStream().also { o -> StreamCrypto.encrypting(o, pw, 1000).close() }.toByteArray()
        assertEquals(0, dec(empty).size)
    }

    @Test fun `a crafted zip cannot write outside, and needs the json`() {
        fun zip(vararg names: String) = ZipOutputStream(file.outputStream()).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); z.write("{}".toByteArray()); z.closeEntry() } }
        zip("flowi.json", "photos/../../evil.jpg", "../evil.jpg", "photos/a/b.jpg", "photos/ok.jpg", "other.txt")
        assertEquals(setOf("ok.jpg"), FullBackup.read(file, null, work).photos.keys)
        assertFalse(File(ctx.cacheDir, "evil.jpg").exists())
        zip("photos/ok.jpg")
        assertThrows(IllegalStateException::class.java) { FullBackup.read(file, null, work) }
    }

    @Test fun `photos are made smaller, saved as new files, and cleaned up when nothing uses them`() = runBlocking {
        val store = PhotoStore(ctx)
        val src = File(ctx.cacheDir, "big.png")
        src.outputStream().use { Bitmap.createBitmap(4400, 1000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        val a = store.importFrom(src)!!
        assertFalse(src.exists())
        BitmapFactory.decodeFile(store.file(a)!!.path).let { assertTrue(maxOf(it.width, it.height) <= PhotoStore.MAX_SIDE) }
        // held while the dialog is open
        assertEquals(0, store.cleanup { emptySet() })
        store.release(a)
        assertEquals(0, store.cleanup { setOf(a) })
        assertEquals(1, store.cleanup { emptySet() })
        assertTrue(store.names().isEmpty())
        assertNull(store.importFrom(Uri.fromFile(File(ctx.cacheDir, "nothing"))))
        assertNull(store.file("../flowi.db"))
        assertEquals(1, PhotoStore.sampleSize(2000, 100, 2000))
        assertEquals(2, PhotoStore.sampleSize(4000, 100, 2000))
        assertEquals(listOf("c.jpg"), PhotoCleanup.orphans(listOf("a.jpg", "b.jpg", "c.jpg", "note.txt"), setOf("a.jpg"), setOf("b.jpg")))
    }

    @Test fun `a full backup brings entries and photos back`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        val budget = BudgetRepository(db)
        val cat = budget.ensureUnallocated()
        val backup = BackupRepository(db, SettingsRepository(db, fakeSecretBox()), "test")
        val p = photo("p_x.jpg", 5000)
        budget.addExpense(cat, Money(5_00), "Lunch", "2026-12-01", extras = EntryExtras("n", emptyList(), "Košice", "p_x.jpg"))
        FullBackup.write(file.outputStream(), backup.exportJson(), listOf(p), pw, iterations = 1000)
        budget.deleteEverything()
        val c = FullBackup.read(file, pw, work)
        val store = PhotoStore(ctx)
        c.photos.forEach { (n, f) -> store.restore(n, f) }
        backup.importJson(c.json)
        val t = budget.snapshot().txns.single()
        assertEquals(listOf("n", "Košice", "p_x.jpg"), listOf(t.note, t.place, t.photoPath))
        assertArrayEquals(p.readBytes(), store.file(t.photoPath)!!.readBytes())
        assertEquals(listOf("p_x.jpg"), db.txnDao().photoNames())
        store.cleanup { emptySet() }
        db.close()
    }

    @Test fun `place text`() {
        assertEquals("Hlavná, Košice", placeText("Hlavná", "12", "Košice", "Košický kraj"))
        assertEquals("Aupark, Košice", placeText(null, "Aupark", "Košice", null))
        assertEquals("Košice", placeText(null, "12", "Košice", null))
        assertEquals("Košice", placeText(null, "Košice", "Košice", null))
        assertNull(placeText(null, " ", null, null))
    }
}
