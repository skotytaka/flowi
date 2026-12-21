package app.flowi.data.photo

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Which stored photos nothing refers to any more. Pure, so it can be tested. */
object PhotoCleanup {
    private val NAME = Regex("""^[A-Za-z0-9_-]{1,64}\.jpg$""")

    /** Only names this app makes; never a path. */
    fun isPhotoName(name: String): Boolean = NAME.matches(name)

    /** Files not used by an entry and not [held] (being edited, or still undoable). */
    fun orphans(files: Collection<String>, used: Set<String>, held: Set<String>): List<String> =
        files.filter { isPhotoName(it) && it !in used && it !in held }
}

/**
 * Photos of entries: JPEG files in app-private storage, at most
 * [MAX_SIDE] pixels a side and without EXIF data (no place, no camera, no
 * time), because every photo is drawn again and saved as a new file. The
 * database keeps only the file name.
 */
class PhotoStore(private val context: Context) {
    private val dir = File(context.filesDir, "photos")
    private val cameraDir = File(context.cacheDir, "camera")

    /** Names that [cleanup] must leave alone although no saved entry has them (yet). */
    private val held = ConcurrentHashMap.newKeySet<String>()

    fun file(name: String): File? = if (PhotoCleanup.isPhotoName(name)) File(dir, name) else null

    /** A new empty file for the camera app to write to. */
    fun newCameraFile(): File {
        cameraDir.mkdirs()
        // leftovers of pictures that were never finished
        cameraDir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 24 * 3600_000L }?.forEach { it.delete() }
        return File(cameraDir, "${UUID.randomUUID()}.jpg")
    }

    fun uriFor(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)

    fun hasCameraApp(): Boolean = Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(context.packageManager) != null

    /** Copies a picked picture into the store. The new file is held until [release]. */
    suspend fun importFrom(uri: Uri): String? = import("picked") { context.contentResolver.openInputStream(uri) ?: error("no stream") }

    /** Same for a picture the camera app wrote; its original is removed. */
    suspend fun importFrom(file: File): String? = import("camera") { file.inputStream() }.also { file.delete() }

    private suspend fun import(what: String, open: () -> InputStream): String? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not a picture" }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
            val raw = open().use { BitmapFactory.decodeStream(it, null, options) } ?: error("could not decode")
            val degrees = runCatching { open().use { rotation(ExifInterface(it)) } }.getOrDefault(0)
            val upright = upright(raw, degrees)
            dir.mkdirs()
            val name = "p_${UUID.randomUUID()}.jpg"
            held += name
            val tmp = File(dir, "$name.tmp")
            tmp.outputStream().use { check(upright.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) { "could not save" } }
            check(tmp.renameTo(File(dir, name))) { "could not save" }
            name
        }.onFailure { Log.e("Flowi", "Could not add the photo ($what)", it) }.getOrNull()
    }

    private fun rotation(exif: ExifInterface): Int = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

    private fun upright(b: Bitmap, degrees: Int): Bitmap {
        val scale = (MAX_SIDE.toFloat() / maxOf(b.width, b.height)).coerceAtMost(1f)
        if (degrees == 0 && scale == 1f) return b
        val m = Matrix().apply { postScale(scale, scale); postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** The photo as a JPEG of at most [side] pixels a side, in base64, to send to an AI provider. Carries no EXIF data. */
    suspend fun jpegBase64(name: String, side: Int = SEND_SIDE): String? = withContext(Dispatchers.IO) {
        val b = load(name, side) ?: return@withContext null
        val scale = (side.toFloat() / maxOf(b.width, b.height)).coerceAtMost(1f)
        val small = if (scale == 1f) b else Bitmap.createScaledBitmap(b, (b.width * scale).toInt().coerceAtLeast(1), (b.height * scale).toInt().coerceAtLeast(1), true)
        val out = java.io.ByteArrayOutputStream()
        if (!small.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) return@withContext null
        android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    /** A small version for a list or dialog; null when the file is missing (e.g. after a JSON import). */
    suspend fun load(name: String, side: Int): Bitmap? = withContext(Dispatchers.IO) {
        val f = file(name)?.takeIf { it.exists() } ?: return@withContext null
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            f.inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, side) }
            f.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    fun hold(name: String) { if (name.isNotEmpty()) held += name }
    fun release(name: String) { held -= name }

    fun names(): List<String> = dir.list()?.toList() ?: emptyList()

    /**
     * Deletes every stored photo that is neither in [used] nor held. Returns
     * how many. The files and holds are read before [used], so a photo saved
     * with its entry in the meantime is never taken for an orphan. Files
     * younger than [minAgeMs] are left alone.
     */
    suspend fun cleanup(minAgeMs: Long = 0, used: suspend () -> Set<String>): Int = withContext(Dispatchers.IO) {
        val files = names()
        val holds = held.toSet()
        val inUse = used()
        dir.listFiles()?.filter { it.name.endsWith(".tmp") && it.lastModified() < System.currentTimeMillis() - 3600_000L }?.forEach { it.delete() }
        PhotoCleanup.orphans(files, inUse, holds).map { File(dir, it) }
            .filter { minAgeMs == 0L || it.lastModified() < System.currentTimeMillis() - minAgeMs }
            .count { it.delete() }
    }

    /** Puts a photo from a full backup in place; an existing file with that name is the same photo and stays. */
    fun restore(name: String, from: File) {
        val target = file(name) ?: return
        dir.mkdirs()
        if (!target.exists() && !from.renameTo(target)) from.copyTo(target)
    }

    companion object {
        const val MAX_SIDE = 2000
        /** Enough to read a receipt. */
        const val SEND_SIDE = 1600
        private const val QUALITY = 85

        /** Largest power of two that keeps the longer side at least [side]. */
        fun sampleSize(w: Int, h: Int, side: Int): Int {
            var s = 1
            while (maxOf(w, h) / (s * 2) >= side) s *= 2
            return s
        }
    }
}
