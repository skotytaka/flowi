package app.flowi.data.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.flowi.FlowiApplication
import app.flowi.data.db.SettingKeys
import java.util.concurrent.TimeUnit

/**
 * Runs once a day and makes a backup when one is due. No notifications; the
 * result is shown in Settings (last backup time, last error).
 */
class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val c = (applicationContext as FlowiApplication).container
        val folder = c.settings.get(SettingKeys.AUTO_BACKUP_TREE_URI)
            ?.let { DocumentTreeFolder.open(applicationContext, Uri.parse(it)) }
        val outcome = runCatching {
            AutoBackupRunner(c.backup, c.settings, c.clock, photoFiles = { c.photoFiles() }).run(folder, force = inputData.getBoolean(KEY_FORCE, false))
        }.onFailure { Log.e("Flowi", "Automatic backup crashed", it) }.getOrNull()
        Log.i("Flowi", "Automatic backup: $outcome")
        // A failure is recorded for Settings; tomorrow's run tries again.
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "flowi_auto_backup"
        private const val NOW = "flowi_auto_backup_now"
        private const val KEY_FORCE = "force"

        /** Schedules the daily check, or cancels it when automatic backup is off. */
        fun sync(context: Context, frequency: AutoBackupFrequency) {
            val wm = WorkManager.getInstance(context)
            if (frequency == AutoBackupFrequency.OFF) {
                wm.cancelUniqueWork(PERIODIC)
                return
            }
            val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** "Back up now". */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<AutoBackupWorker>()
                .setInputData(workDataOf(KEY_FORCE to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

/** A folder the user picked with the system folder picker (Storage Access Framework). */
class DocumentTreeFolder private constructor(
    private val context: Context,
    private val dir: DocumentFile,
) : BackupFolder {

    override fun isAccessible(): Boolean = dir.exists() && dir.isDirectory && dir.canWrite()

    override fun listNames(): List<String> = dir.listFiles().mapNotNull { it.name }

    override fun write(name: String, bytes: ByteArray) = write(name) { out -> out.use { it.write(bytes) } }

    override fun write(name: String, block: (java.io.OutputStream) -> Unit) {
        val file = dir.findFile(name)
            ?: dir.createFile(MIME_BINARY, name)
            ?: error("could not create $name")
        // Some providers add their own extension to a new file; keep ours.
        if (file.name != name) file.renameTo(name)
        // "wt" truncates an existing file; a few providers only know "w"
        val out = runCatching { context.contentResolver.openOutputStream(file.uri, "wt") }.getOrNull()
            ?: context.contentResolver.openOutputStream(file.uri, "w")
            ?: error("no stream")
        out.use(block)
    }

    override fun delete(name: String): Boolean = dir.findFile(name)?.delete() ?: false

    companion object {
        private const val MIME_BINARY = "application/octet-stream"

        fun open(context: Context, tree: Uri): DocumentTreeFolder? =
            DocumentFile.fromTreeUri(context, tree)?.let { DocumentTreeFolder(context.applicationContext, it) }
    }
}
