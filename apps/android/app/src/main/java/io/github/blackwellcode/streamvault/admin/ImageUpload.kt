package io.github.blackwellcode.streamvault.admin

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Chosen image, ready to upload, or the reason why it cannot be used. */
sealed interface ImageLoad {
    class Ok(val filename: String, val mime: String, val bytes: ByteArray) : ImageLoad
    data class Failed(val message: String) : ImageLoad
}

const val MAX_IMAGE_BYTES = 20 * 1024 * 1024

/** Image types the server accepts; it checks the file name extension. */
private val IMAGE_EXTENSIONS = mapOf("image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp", "image/gif" to "gif")

/** Reads the image chosen in the Android photo picker. */
suspend fun loadImage(resolver: ContentResolver, uri: Uri): ImageLoad = withContext(Dispatchers.IO) {
    readImage({ resolver.getType(uri) }, { resolver.openInputStream(uri) }) { msg, e -> Log.e("StreamVaultAdmin", msg, e) }
}

internal fun readImage(
    type: () -> String?,
    open: () -> InputStream?,
    maxBytes: Int = MAX_IMAGE_BYTES,
    logError: (String, Throwable) -> Unit,
): ImageLoad = try {
    val mime = type()?.lowercase().orEmpty()
    val extension = IMAGE_EXTENSIONS[mime]
    if (extension == null) {
        ImageLoad.Failed("Only JPG, PNG, WEBP or GIF.")
    } else {
        // Read at most one byte past the limit so that a huge image does not fill the memory.
        val bytes = (open() ?: throw FileNotFoundException("Image not available")).use { readUpTo(it, maxBytes + 1) }
        when {
            bytes.isEmpty() -> ImageLoad.Failed("The image is empty.")
            bytes.size > maxBytes -> ImageLoad.Failed("The image is larger than ${maxBytes / (1024 * 1024)} MB.")
            else -> ImageLoad.Ok("image.$extension", mime, bytes)
        }
    }
} catch (e: IOException) {
    logError("Image not readable", e)
    ImageLoad.Failed("The image could not be read.")
} catch (e: SecurityException) {
    // Access granted by the photo picker is limited, for example not valid after a device restart.
    logError("Access to the image expired", e)
    ImageLoad.Failed("No more access to the image, please choose it again.")
}

private fun readUpTo(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = input.read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
