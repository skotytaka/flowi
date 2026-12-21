package app.flowi.data.backup

import app.flowi.data.db.SettingKeys
import app.flowi.data.repository.BackupRepository
import app.flowi.data.repository.SettingsRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class AutoBackupFrequency(val key: String) {
    OFF("off"), WEEKLY("weekly"), MONTHLY("monthly");

    companion object {
        fun of(key: String?): AutoBackupFrequency = entries.firstOrNull { it.key == key } ?: OFF
    }
}

/** Pure rules for automatic backups: when one is due, its file name, which old files to remove. */
object AutoBackupPolicy {
    val KEEP_CHOICES = listOf(3, 5, 10, 20)
    const val DEFAULT_KEEP = 5

    private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")
    /** Only files this feature made; anything else in the folder is never touched. */
    private val OWN_FILE = Regex("""^flowi_auto_\d{4}-\d{2}-\d{2}_\d{4}\.(json|flowi|zip)$""")

    /**
     * Weekly: 7 days after the last success. Monthly: the same day and time one
     * calendar month later (clamped at the month's end). Never backed up → due.
     */
    fun isDue(frequency: AutoBackupFrequency, lastSuccess: Instant?, now: Instant, zone: ZoneId): Boolean {
        if (frequency == AutoBackupFrequency.OFF) return false
        if (lastSuccess == null || lastSuccess.isAfter(now)) return true   // clock moved back: back up again
        val last = lastSuccess.atZone(zone)
        val next = when (frequency) {
            AutoBackupFrequency.WEEKLY -> last.plusWeeks(1)
            AutoBackupFrequency.MONTHLY -> last.plusMonths(1)
            AutoBackupFrequency.OFF -> return false
        }
        return !now.isBefore(next.toInstant())
    }

    fun fileName(now: Instant, zone: ZoneId, encrypted: Boolean, photos: Boolean = false): String =
        "flowi_auto_" + NAME_TIME.format(now.atZone(zone)) + if (encrypted) ".flowi" else if (photos) ".zip" else ".json"

    fun isOwnFile(name: String): Boolean = OWN_FILE.matches(name)

    /** Own files beyond the newest [keep], oldest last in the list order of age. */
    fun filesToDelete(names: Collection<String>, keep: Int): List<String> =
        names.filter(::isOwnFile)
            .sortedByDescending { it.substringBeforeLast('.') }      // the timestamp sorts as text
            .drop(keep.coerceAtLeast(1))

    fun keepFrom(value: String?): Int = value?.toIntOrNull()?.takeIf { it in KEEP_CHOICES } ?: DEFAULT_KEEP
}

/** A folder the backup can be written to. The real one is a SAF document tree. */
interface BackupFolder {
    /** False when the folder is gone or its permission was revoked. */
    fun isAccessible(): Boolean
    fun listNames(): List<String>
    /** Creates or replaces [name]. */
    fun write(name: String, bytes: ByteArray)
    /** Same for a large file, written as a stream. [block] closes the stream. */
    fun write(name: String, block: (java.io.OutputStream) -> Unit) =
        write(name, java.io.ByteArrayOutputStream().also(block).toByteArray())
    fun delete(name: String): Boolean
}

/** Why an automatic backup failed; shown translated in Settings. */
enum class AutoBackupError(val key: String) {
    NO_FOLDER("auto_err_folder"),
    PASSWORD("auto_err_password"),
    WRITE("auto_err_write"),
}

class AutoBackupException(val error: AutoBackupError, cause: Throwable? = null) : Exception(error.key, cause)

/**
 * One run of the automatic backup. Writes the file, then removes this
 * feature's own oldest files beyond "keep last N", then records the result.
 */
class AutoBackupRunner(
    private val backup: BackupRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val zone: ZoneId = clock.zone,
    /** Files of the photos in use, for "include photos". */
    private val photoFiles: suspend () -> List<java.io.File> = { emptyList() },
) {
    enum class Outcome { NOT_DUE, DONE, FAILED }

    /**
     * [force] backs up now even if not due (the "Back up now" button), but
     * still only when automatic backup is on and a folder is chosen.
     */
    suspend fun run(folder: BackupFolder?, force: Boolean = false): Outcome {
        val frequency = AutoBackupFrequency.of(settings.get(SettingKeys.AUTO_BACKUP_FREQUENCY))
        if (frequency == AutoBackupFrequency.OFF) return Outcome.NOT_DUE
        val last = settings.get(SettingKeys.AUTO_BACKUP_LAST_SUCCESS)?.toLongOrNull()?.let(Instant::ofEpochMilli)
        val now = clock.instant()
        if (!force && !AutoBackupPolicy.isDue(frequency, last, now, zone)) return Outcome.NOT_DUE

        return try {
            if (folder == null || !folder.isAccessible()) throw AutoBackupException(AutoBackupError.NO_FOLDER)
            val passwordSet = settings.get(SettingKeys.AUTO_BACKUP_PASSWORD_ENC) != null
            val password = settings.getSecret(SettingKeys.AUTO_BACKUP_PASSWORD_ENC)
            // A password was set but cannot be read: never fall back to a plain file
            if (passwordSet && password.isEmpty()) throw AutoBackupException(AutoBackupError.PASSWORD)
            val withPhotos = settings.get(SettingKeys.AUTO_BACKUP_PHOTOS) == "1"
            val name = AutoBackupPolicy.fileName(now, zone, encrypted = password.isNotEmpty(), photos = withPhotos)
            try {
                if (withPhotos) {
                    val json = backup.exportJson()
                    val photos = photoFiles()
                    folder.write(name) { out -> FullBackup.write(out, json, photos, password.toCharArray()) }
                } else folder.write(name, backup.exportFile(password.toCharArray()))
            } catch (e: Exception) {
                // a half-written file must not count as a backup
                runCatching { folder.delete(name) }
                throw AutoBackupException(AutoBackupError.WRITE, e)
            }
            val keep = AutoBackupPolicy.keepFrom(settings.get(SettingKeys.AUTO_BACKUP_KEEP))
            AutoBackupPolicy.filesToDelete(folder.listNames(), keep).forEach { runCatching { folder.delete(it) } }
            settings.put(SettingKeys.AUTO_BACKUP_LAST_SUCCESS, now.toEpochMilli().toString())
            settings.remove(SettingKeys.AUTO_BACKUP_LAST_ERROR)
            Outcome.DONE
        } catch (e: AutoBackupException) {
            settings.put(SettingKeys.AUTO_BACKUP_LAST_ERROR, "${now.toEpochMilli()}|${e.error.key}")
            Outcome.FAILED
        }
    }
}
