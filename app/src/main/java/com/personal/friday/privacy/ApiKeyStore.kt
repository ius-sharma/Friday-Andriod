package com.personal.friday.privacy

import android.content.Context
import android.util.Log

/**
 * Keeps the Gemini key encrypted on disk.
 */
object ApiKeyStore {

    private const val TAG = "ApiKeyStore"
    private const val PREFS = "friday_prefs"
    private const val PREF_ENCRYPTED = "gemini_api_key_encrypted"
    private const val PREF_PLAIN = "gemini_api_key" // written by older versions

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
            LocalCipher.decrypt(stored).also { cached = it }
        } catch (e: Exception) {
            Log.e(TAG, "Saved key cannot be read, it has to be entered again: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Returns false, and changes nothing, when the key could not be encrypted. */
    @Synchronized
    fun save(context: Context, key: String): Boolean {
        return try {
            val encrypted = LocalCipher.encrypt(key)
            check(LocalCipher.decrypt(encrypted) == key)
            val written = prefs(context).edit().putString(PREF_ENCRYPTED, encrypted).remove(PREF_PLAIN).commit()
            if (written) cached = key
            written
        } catch (e: Exception) {
            Log.e(TAG, "Could not encrypt the key: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
