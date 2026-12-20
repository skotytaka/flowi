package app.flowi.data.backup

import app.flowi.data.backup.AutoBackupFrequency.MONTHLY
import app.flowi.data.backup.AutoBackupFrequency.OFF
import app.flowi.data.backup.AutoBackupFrequency.WEEKLY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AutoBackupPolicyTest {

    private val zone = ZoneId.of("Europe/Kyiv")
    private fun at(local: String): Instant = java.time.LocalDateTime.parse(local).atZone(zone).toInstant()

    @Test fun `off is never due, first backup is due at once`() {
        assertFalse(AutoBackupPolicy.isDue(OFF, null, at("2026-12-20T10:00"), zone))
        assertTrue(AutoBackupPolicy.isDue(WEEKLY, null, at("2026-12-20T10:00"), zone))
        assertTrue(AutoBackupPolicy.isDue(MONTHLY, null, at("2026-12-20T10:00"), zone))
    }

    @Test fun `weekly is due seven days after the last success`() {
        val last = at("2026-12-01T09:30")
        assertFalse(AutoBackupPolicy.isDue(WEEKLY, last, at("2026-12-08T09:29"), zone))
        assertTrue(AutoBackupPolicy.isDue(WEEKLY, last, at("2026-12-08T09:30"), zone))
        assertTrue(AutoBackupPolicy.isDue(WEEKLY, last, at("2026-12-20T00:00"), zone))
    }

    @Test fun `monthly follows calendar months and clamps at the month end`() {
        assertFalse(AutoBackupPolicy.isDue(MONTHLY, at("2026-01-15T12:00"), at("2026-02-15T11:59"), zone))
        assertTrue(AutoBackupPolicy.isDue(MONTHLY, at("2026-01-15T12:00"), at("2026-02-15T12:00"), zone))
        // 31 January + 1 month = 28 February
        assertFalse(AutoBackupPolicy.isDue(MONTHLY, at("2026-01-31T08:00"), at("2026-02-27T23:00"), zone))
        assertTrue(AutoBackupPolicy.isDue(MONTHLY, at("2026-01-31T08:00"), at("2026-02-28T08:00"), zone))
    }

    @Test fun `a last backup in the future (clock moved back) makes it due`() {
        assertTrue(AutoBackupPolicy.isDue(WEEKLY, at("2027-01-01T00:00"), at("2026-12-20T00:00"), zone))
    }

    @Test fun `file names carry local date and time`() {
        val now = at("2026-03-04T05:06")
        assertEquals("flowi_auto_2026-03-04_0506.json", AutoBackupPolicy.fileName(now, zone, encrypted = false))
        assertEquals("flowi_auto_2026-03-04_0506.flowi", AutoBackupPolicy.fileName(now, zone, encrypted = true))
        assertTrue(AutoBackupPolicy.isOwnFile(AutoBackupPolicy.fileName(now, zone, true)))
    }

    @Test fun `pruning keeps the newest N and never touches other files`() {
        val names = listOf(
            "flowi_auto_2026-01-01_1000.json",
            "flowi_auto_2026-03-01_1000.flowi",
            "flowi_auto_2026-02-01_1000.json",
            "flowi_auto_2026-04-01_1000.json",
            "flowi_backup_2026-01-01.json",              // manual export
            "flowi_auto_2026-01-01_1000 (1).json",       // renamed copy
            "flowi_auto_2026-01-01_1000.json.bak",
            "notes.txt",
        )
        assertEquals(
            listOf("flowi_auto_2026-02-01_1000.json", "flowi_auto_2026-01-01_1000.json"),
            AutoBackupPolicy.filesToDelete(names, keep = 2)
        )
        assertEquals(emptyList<String>(), AutoBackupPolicy.filesToDelete(names, keep = 20))
        // keep is at least one
        assertEquals(3, AutoBackupPolicy.filesToDelete(names, keep = 0).size)
    }

    @Test fun `keep setting falls back to five`() {
        assertEquals(10, AutoBackupPolicy.keepFrom("10"))
        assertEquals(5, AutoBackupPolicy.keepFrom(null))
        assertEquals(5, AutoBackupPolicy.keepFrom("7"))
        assertEquals(5, AutoBackupPolicy.keepFrom("x"))
    }
}
