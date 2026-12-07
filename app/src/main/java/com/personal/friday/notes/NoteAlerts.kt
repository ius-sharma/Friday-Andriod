package com.personal.friday.notes

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import com.personal.friday.FridayAlarmReceiver
import com.personal.friday.FridayOverlayService
import com.personal.friday.R

/** Reminds Sir of a note at its time, by notification and voice. */
internal object NoteAlerts {

    private const val CHANNEL = "friday_reminders"

    fun schedule(context: Context, note: FridayNotes.Note): Boolean =
        note.alertAt != null && FridayAlarmReceiver.setNoteAlert(context, note.id, note.alertAt)

    fun scheduleAll(context: Context) {
        val now = System.currentTimeMillis()
        FridayNotes.all(context).filter { (it.alertAt ?: 0L) > now }.forEach { schedule(context, it) }
    }

    /** A note that was done or forgotten meanwhile stays quiet. */
    fun fire(context: Context, noteId: Long) {
        val note = FridayNotes.all(context).find { it.id == noteId } ?: return
        val text = note.spoken
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH))
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_friday_mark)
                .setContentTitle("Yaad dila rahi hoon, Sir")
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .build()
            manager.notify(noteId.hashCode(), notification)
        } catch (e: Exception) {
            Log.w("NoteAlerts", "Could not post a reminder: ${e.javaClass.simpleName}")
        }
        FridayOverlayService.instance?.sayIfAllowed("Sir, yaad dila rahi hoon. $text")
    }
}
