package com.personal.friday.privacy

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the Gemini key encrypted on disk. The encryption key lives in the Android Keystore
 * and cannot leave this phone, so a copied preferences file is useless elsewhere.
 */
object ApiKeyStore {

    private const val TAG = "ApiKeyStore"
    private const val PREFS = "friday_prefs"
    private const val PREF_ENCRYPTED = "gemini_api_key_encrypted"
    private const val PREF_PLAIN = "gemini_api_key" // written by older versions
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "friday_api_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    private var cached: String? = null

    fun hasKey(context: Context) = !get(context).isNullOrBlank()

    @Synchronized
    fun get(context: Context): String? {
        cached?.let { return it }
        val prefs = prefs(context)
        val plain = prefs.getString(PREF_PLAIN, null)?.trim()
        if (!plain.isNullOrEmpty()) {
            // Moves a key saved by an older version. If that fails the key keeps working as it did.
            if (!save(context, plain)) cached = plain
            return plain
        }
        val stored = prefs.getString(PREF_ENCRYPTED, null) ?: return null
        return try {
            decrypt(stored).also { cached = it }
        } catch (e: Exception) {
            Log.e(TAG, "Saved key cannot be read, it has to be entered again: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Returns false, and changes nothing, when the key could not be encrypted. */
    @Synchronized
    fun save(context: Context, key: String): Boolean {
        return try {
            val encrypted = encrypt(key)
            check(decrypt(encrypted) == key)
            val written = prefs(context).edit().putString(PREF_ENCRYPTED, encrypted).remove(PREF_PLAIN).commit()
            if (written) cached = key
            written
        } catch (e: Exception) {
            Log.e(TAG, "Could not encrypt the key: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, purposes)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
    }
}
