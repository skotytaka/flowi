package app.flowi.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.flowi.data.db.FlowiDatabase
import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.SettingsRepository
import app.flowi.domain.model.Money
import app.flowi.testutil.fakeSecretBox
import app.flowi.ui.components.AmountMasker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock

@RunWith(RobolectricTestRunner::class)
class HideAmountsTest {

    @Test fun `amounts are masked only when hidden`() {
        assertEquals("1,234.50\u00A0€", AmountMasker.text(Money(123_450), "€", hidden = false, "en"))
        assertEquals("••••\u00A0€", AmountMasker.text(Money(123_450), "€", hidden = true, "en"))
        assertEquals("-7.05\u00A0$", AmountMasker.text(Money(-705), "$", hidden = false, "en"))
        assertEquals("••••\u00A0$", AmountMasker.text(Money(-705), "$", hidden = true, "en"))   // the sign is hidden too
        assertEquals("500₴", AmountMasker.whole(Money(50_000), "₴", hidden = false, "uk"))
        assertEquals("••••₴", AmountMasker.whole(Money(50_000), "₴", hidden = true, "uk"))
        assertFalse(AmountMasker.text(Money(0), "zł", true, "de").any { it.isDigit() })
    }

    @Test fun `the choice is kept, and stays on this phone (not in backups)`() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(ctx, FlowiDatabase::class.java).allowMainThreadQueries().build()
        try {
            val settings = SettingsRepository(db, fakeSecretBox())
            assertFalse(settings.observe().first().hideAmounts)
            settings.setHideAmounts(true)
            assertTrue(SettingsRepository(db, fakeSecretBox()).observe().first().hideAmounts)
            assertEquals("1", settings.get(SettingKeys.HIDE_AMOUNTS))
            val json = BackupRepository(db, settings, "test", Clock.systemUTC()).exportJson()
            assertFalse(json.contains(SettingKeys.HIDE_AMOUNTS))
            settings.setHideAmounts(false)
            assertFalse(settings.observe().first().hideAmounts)
        } finally { db.close() }
    }
}
