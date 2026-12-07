package com.personal.friday.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.icu.text.Transliterator
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.util.Log
import androidx.core.content.ContextCompat

/** Reads every contact that has a phone number. */
internal object ContactBook {

    private const val TAG = "ContactBook"

    fun canRead(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun load(context: Context): List<Contact> {
        val columns = arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.IS_SUPER_PRIMARY, Phone.TYPE)
        val rows = mutableListOf<Row>()
        try {
            context.contentResolver.query(Phone.CONTENT_URI, columns, null, null, Phone.DISPLAY_NAME)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)?.trim().orEmpty()
                    val number = cursor.getString(1)?.trim().orEmpty()
                    if (name.isNotEmpty() && number.any { it.isDigit() }) {
                        rows.add(Row(name, number, cursor.getInt(2) != 0, cursor.getInt(3) == Phone.TYPE_MOBILE))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read contacts: ${e.javaClass.simpleName}")
        }
        return rows.groupBy { it.name }.values.flatMap { same ->
            val default = same.find { it.isDefault } ?: same.filter { it.isMobile }.distinctBy { it.number.takeLast(10) }.singleOrNull()
            val latin = toLatin(same[0].name)
            same.map { Contact(it.name, it.number, isPreferred = it == default, latinName = latin) }
        }
    }

    /** The speech recognizer writes names in Latin letters, so a contact saved in Hindi is compared that way too. */
    private fun toLatin(name: String): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || name.none { it in 'ऀ'..'ॿ' }) return name
        return Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(name)
    }

    private data class Row(val name: String, val number: String, val isDefault: Boolean, val isMobile: Boolean)
}
