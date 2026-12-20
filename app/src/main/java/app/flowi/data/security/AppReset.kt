package app.flowi.data.security

import android.content.SharedPreferences
import android.util.Log
import app.flowi.data.crypto.KeystoreSecretCipher
import app.flowi.data.db.FlowiDatabase
import java.io.File
import java.security.KeyStore

/** Deletes Keystore keys by alias. Behind an interface for tests. */
fun interface KeyDeleter {
    fun delete(alias: String)
}

class AndroidKeyDeleter : KeyDeleter {
    override fun delete(alias: String) {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }
}

/**
 * "Forgot PIN": puts the app back to a fresh install. Deletes the database
 * (all data and settings), Flowi's own SharedPreferences (lock, PIN,
 * wrong-PIN state, 0.9.x leftovers), its files and cache, the automatic-backup
 * job and folder access, and every Keystore key. Files the user exported, and
 * automatic backups in their folder, are outside the app and stay.
 */
class AppReset(
    private val db: FlowiDatabase,
    private val prefs: List<SharedPreferences>,
    private val dirs: List<File>,
    private val keys: KeyDeleter,
    private val cancelBackgroundWork: () -> Unit,
    private val releaseFolderAccess: () -> Unit,
) {
    /**
     * Runs every step even if one fails. Returns the names of the steps that
     * failed; empty means everything is gone. Call off the main thread.
     */
    fun wipe(): List<String> {
        val failed = mutableListOf<String>()
        fun step(name: String, block: () -> Unit) {
            runCatching(block).onFailure { Log.e("Flowi", "Reset step failed: $name", it); failed += name }
        }
        // first, so an automatic backup cannot start in the middle
        step("work") { cancelBackgroundWork() }
        step("folder") { releaseFolderAccess() }
        step("database") { db.clearAllTables() }
        prefs.forEachIndexed { i, p -> step("prefs$i") { check(p.edit().clear().commit()) { "not written" } } }
        dirs.forEach { d ->
            step("files:${d.name}") { d.listFiles()?.forEach { check(it.deleteRecursively()) { "could not delete $it" } } }
        }
        KEY_ALIASES.forEach { a -> step("key:$a") { keys.delete(a) } }
        return failed
    }

    companion object {
        /** Every Keystore key Flowi creates. */
        val KEY_ALIASES = listOf(KeystoreSecretCipher.ALIAS, KeystorePinMac.ALIAS, BIOMETRIC_KEY_ALIAS)
    }
}

/** Keystore alias of the key behind fingerprint/face unlock. */
const val BIOMETRIC_KEY_ALIAS = "flowi_biometric"
