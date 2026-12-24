package io.github.blackwellcode.streamvault.desktop.store

import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.Win32Exception
import io.github.blackwellcode.streamvault.data.CookieStorage
import io.github.blackwellcode.streamvault.platform.BusyFiles
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Stores the session cookie encrypted with Windows DPAPI (bound to the Windows account).
 * A file that cannot be decrypted (different account, damaged) counts as "not signed in".
 */
class DpapiCookieStorage(private val file: File) : CookieStorage {

    override fun load(): String? {
        if (!file.isFile) return null
        return try {
            String(Crypt32Util.cryptUnprotectData(BusyFiles.retry { file.readBytes() }, ENTROPY, 0, null), Charsets.UTF_8)
        } catch (e: IOException) {
            Log.e(TAG, "Cookie file could not be read", e)
            null
        } catch (e: Win32Exception) {
            Log.e(TAG, "Cookie file cannot be decrypted, discarding it", e)
            null
        }
    }

    override fun save(value: String?) {
        try {
            if (value == null) {
                BusyFiles.retry { Files.deleteIfExists(file.toPath()) }
                return
            }
            val bytes = Crypt32Util.cryptProtectData(value.toByteArray(Charsets.UTF_8), ENTROPY, 0, "StreamVault", null)
            BusyFiles.replace(file) { it.writeBytes(bytes) }
        } catch (e: IOException) {
            Log.e(TAG, "Cookie file could not be saved", e)
        } catch (e: Win32Exception) {
            Log.e(TAG, "Cookie cannot be encrypted", e)
        }
    }

    private companion object {
        const val TAG = "DpapiCookieStorage"
        /** Additional secret of the app, so that other DPAPI data of the account does not match. */
        val ENTROPY = "io.github.blackwellcode.streamvault.desktop.cookies".toByteArray(Charsets.UTF_8)
    }
}
