package io.github.blackwellcode.streamvault.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cookies encrypted (AES-256-GCM, key in the Android Keystore, not exportable)
 * in private SharedPreferences. Backup is disabled in the manifest.
 */
class EncryptedPrefsCookieStorage(context: Context) : CookieStorage {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun load(): String? {
        val stored = prefs.getString(KEY_COOKIES, null) ?: return null
        return try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_LEN))
            String(cipher.doFinal(raw, IV_LEN, raw.size - IV_LEN), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Cookie storage is not readable, discarding it", e)
            prefs.edit().remove(KEY_COOKIES).apply()
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Cookie storage is damaged, discarding it", e)
            prefs.edit().remove(KEY_COOKIES).apply()
            null
        } catch (e: IOException) {
            Log.e(TAG, "Keystore could not be loaded, discarding cookie storage", e)
            prefs.edit().remove(KEY_COOKIES).apply()
            null
        } catch (e: ProviderException) {
            Log.e(TAG, "Keystore error, discarding cookie storage", e)
            prefs.edit().remove(KEY_COOKIES).apply()
            null
        }
    }

    override fun save(value: String?) {
        if (value == null) {
            prefs.edit().remove(KEY_COOKIES).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = cipher.iv
            check(iv.size == IV_LEN) { "unexpected IV length ${iv.size}" }
            val out = iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(KEY_COOKIES, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        } catch (e: GeneralSecurityException) {
            Log.e(TAG, "Cookie could not be saved encrypted", e)
            prefs.edit().remove(KEY_COOKIES).apply()
        } catch (e: IOException) {
            Log.e(TAG, "Keystore could not be loaded, cookie not saved", e)
            prefs.edit().remove(KEY_COOKIES).apply()
        } catch (e: ProviderException) {
            Log.e(TAG, "Keystore error, cookie not saved", e)
            prefs.edit().remove(KEY_COOKIES).apply()
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Encryption produced an unexpected IV", e)
            prefs.edit().remove(KEY_COOKIES).apply()
        }
    }

    private companion object {
        const val TAG = "StreamVaultAuth"
        const val PREFS = "auth"
        const val KEY_COOKIES = "cookies"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "streamvault_cookies"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LEN = 12
    }
}
