package com.personal.friday.expenses

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony.Sms
import android.util.Log
import androidx.core.content.ContextCompat
import com.personal.friday.expenses.ExpenseSms.Spend
import java.time.LocalDate
import java.time.ZoneId

/** Adds up bank SMS when Sir asks. Nothing is stored and nothing leaves the phone. */
internal object Expenses {

    fun canRead(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** [until] is the first day that no longer counts. */
    fun between(context: Context, from: LocalDate, until: LocalDate): List<Spend> {
        if (!canRead(context)) return emptyList()
        val messages = mutableListOf<ExpenseSms.Sms>()
        try {
            context.contentResolver.query(
                Sms.Inbox.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE),
                "${Sms.DATE} >= ? AND ${Sms.DATE} < ?", arrayOf("${millis(from)}", "${millis(until)}"), null
            )?.use { rows ->
                while (rows.moveToNext()) messages.add(ExpenseSms.Sms(rows.getString(0).orEmpty(), rows.getString(1).orEmpty(), rows.getLong(2)))
            }
        } catch (e: Exception) {
            Log.w("Expenses", "Could not read SMS: ${e.javaClass.simpleName}")
        }
        return ExpenseSms.all(messages)
    }

    private fun millis(date: LocalDate) = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
