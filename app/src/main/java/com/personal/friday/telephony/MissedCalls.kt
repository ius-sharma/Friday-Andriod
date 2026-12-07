package com.personal.friday.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog.Calls
import android.util.Log
import androidx.core.content.ContextCompat
import com.personal.friday.notifications.UnlockUpdate.Missed
import com.personal.friday.notifications.VipList

/** Missed calls from the phone's own call log. */
internal object MissedCalls {

    /** Newest first, VIPs on top. Someone Sir has talked to since is left out, and so are calls he rejected. */
    fun since(context: Context, time: Long): List<Missed> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        val open = LinkedHashMap<String, Missed>()
        val columns = arrayOf(Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.CACHED_NAME, Calls.DURATION)
        try {
            context.contentResolver.query(Calls.CONTENT_URI, columns, "${Calls.DATE} > ?", arrayOf("$time"), "${Calls.DATE} ASC")?.use { rows ->
                while (rows.moveToNext()) {
                    val number = rows.getString(0)?.trim().orEmpty()
                    val key = number.filter { it.isDigit() }.takeLast(10)
                    if (key.isEmpty()) continue
                    if (rows.getInt(1) == Calls.MISSED_TYPE) {
                        val name = rows.getString(3)?.trim().orEmpty().ifEmpty { number }
                        open[key] = Missed(name, number, (open[key]?.count ?: 0) + 1, rows.getLong(2))
                    } else if (rows.getInt(1) == Calls.OUTGOING_TYPE || rows.getLong(4) > 0) {
                        open.remove(key)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("MissedCalls", "Could not read the call log: ${e.javaClass.simpleName}")
        }
        return open.values
            .map {
                // The log keeps no name for a contact saved after the call.
                val name = if (it.name == it.number) FridayTelephonyManager.resolveContactName(context, it.number) ?: it.name else it.name
                it.copy(name = name, isVip = VipList.hasNumber(context, it.number))
            }
            .sortedWith(compareBy<Missed> { !it.isVip }.thenByDescending { it.time })
    }
}
