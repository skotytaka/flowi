package app.flowi.data.backup

import app.flowi.data.crypto.StreamCrypto
import app.flowi.data.photo.PhotoCleanup
import app.flowi.data.repository.PasswordRequiredException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * "Full backup": a .zip with the normal JSON backup (`flowi.json`) and the
 * photos (`photos/<name>`). With a password the whole zip is encrypted
 * (see [StreamCrypto]) and named .flowi.
 */
object FullBackup {
    const val JSON_NAME = "flowi.json"
    private const val PHOTO_DIR = "photos/"
    private const val MAX_JSON = 256L * 1024 * 1024
    private const val MAX_PHOTO = 64L * 1024 * 1024

    /** What was read: the JSON text and the extracted photo files by name. */
    data class Content(val json: String, val photos: Map<String, File>)

    fun isZip(start: ByteArray): Boolean =
        start.size >= 4 && start[0] == 'P'.code.toByte() && start[1] == 'K'.code.toByte() && start[2].toInt() == 3 && start[3].toInt() == 4

    fun isFullBackup(start: ByteArray): Boolean = isZip(start) || StreamCrypto.isEncrypted(start)

    /** Writes and closes [out]. Photo files that are missing are left out. */
    fun write(out: OutputStream, json: String, photos: List<File>, password: CharArray?, iterations: Int? = null) {
        val target = when {
            password == null || password.isEmpty() -> out
            iterations != null -> StreamCrypto.encrypting(out, password, iterations)
            else -> StreamCrypto.encrypting(out, password)
        }
        ZipOutputStream(target).use { zip ->
            zip.putNextEntry(ZipEntry(JSON_NAME))
            zip.write(json.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            photos.filter { PhotoCleanup.isPhotoName(it.name) && it.isFile }.distinctBy { it.name }.forEach { f ->
                zip.putNextEntry(ZipEntry(PHOTO_DIR + f.name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Reads a full backup, extracting the photos to [work] (emptied first).
     * Only the known entry names are used, so a crafted zip cannot write
     * anywhere else. Throws [PasswordRequiredException] for an encrypted file
     * without a password.
     */
    fun read(file: File, password: CharArray?, work: File): Content {
        val start = file.inputStream().use { s -> ByteArray(8).let { b -> b.copyOf(s.read(b).coerceAtLeast(0)) } }
        work.deleteRecursively()
        check(work.mkdirs()) { "no space to unpack" }
        val zip = if (StreamCrypto.isEncrypted(start)) {
            if (password == null || password.isEmpty()) throw PasswordRequiredException()
            File(work, "plain.zip").also { plain ->
                file.inputStream().buffered().use { i -> plain.outputStream().buffered().use { o -> StreamCrypto.decrypt(i, o, password) } }
            }
        } else file
        var json: String? = null
        val photos = LinkedHashMap<String, File>()
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val photo = e.name.removePrefix(PHOTO_DIR)
                when {
                    e.name == JSON_NAME -> json = String(z.limited(MAX_JSON).readBytes(), Charsets.UTF_8)
                    e.name.startsWith(PHOTO_DIR) && PhotoCleanup.isPhotoName(photo) -> {
                        val f = File(work, photo)
                        f.outputStream().use { z.limited(MAX_PHOTO).copyTo(it) }
                        photos[photo] = f
                    }
                }
            }
        }
        if (zip != file) zip.delete()
        return Content(json ?: error("no $JSON_NAME in the zip"), photos)
    }

    /** Fails instead of unpacking more than [max] bytes (zip bombs). */
    private fun InputStream.limited(max: Long): InputStream = object : InputStream() {
        private var left = max
        override fun read(): Int = this@limited.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = this@limited.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(n: Int) { left -= n; check(left >= 0) { "entry too large" } }
    }
}
