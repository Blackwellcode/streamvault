package io.github.blackwellcode.streamvault.data

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/**
 * Stores clips in the gallery (`Movies/StreamVault`). The entry stays invisible until writing is finished
 * (IS_PENDING); if something fails, it is removed again.
 */
class ClipGallery(private val resolver: ContentResolver) {
    suspend fun save(displayName: String, write: suspend (OutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, displayName)
            put(MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaColumns.RELATIVE_PATH, ClipFiles.RELATIVE_DIR)
            put(MediaColumns.IS_PENDING, 1)
        }
        val target = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = try {
            resolver.insert(target, values)
        } catch (e: SecurityException) {
            throw IOException("Gallery refused the entry", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid gallery entry", e)
        } ?: throw IOException("Gallery entry could not be created")
        var done = false
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("Gallery file is not writable")
            out.use { write(it) }
            val publish = ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }
            resolver.update(uri, publish, null, null)
            done = true
            uri
        } catch (e: SecurityException) {
            throw IOException("Gallery refused to write", e)
        } catch (e: IllegalStateException) {
            throw IOException("Gallery file is not writable", e)
        } finally {
            if (!done) {
                try {
                    resolver.delete(uri, null, null)
                } catch (e: SecurityException) {
                    Log.e(TAG, "Partial gallery entry could not be deleted", e)
                }
            }
        }
    }

    private companion object {
        const val TAG = "ClipGallery"
    }
}
