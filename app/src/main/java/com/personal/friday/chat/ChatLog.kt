package com.personal.friday.chat

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalTime

/** What Friday did in a chat, step by step, to find faults later. Never holds names or message text. */
internal object ChatLog {

    private const val MAX_BYTES = 20_000L

    fun add(context: Context, event: String) {
        Log.i("FridayChat", event)
        try {
            val file = File(context.filesDir, "chat.log")
            if (file.length() > MAX_BYTES) file.delete()
            file.appendText("${LocalTime.now().withNano(0)} $event\n")
        } catch (_: Exception) {}
    }
}
