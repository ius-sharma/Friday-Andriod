package com.personal.friday

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.personal.friday.college.CollegeMode
import com.personal.friday.focus.FocusMode
import com.personal.friday.notes.NoteAlerts

/** Wakes Friday for a reminder, a lecture or the end of focus mode, and carries the stop button of a chat. */
class FridayAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_FOCUS_END -> FocusMode.onTimeCheck(context)
            ACTION_COLLEGE -> CollegeMode.refresh(context)
            ACTION_STOP_CHAT -> FridayOverlayService.instance?.chatProxy?.stopBySir()
            ACTION_NOTE -> NoteAlerts.fire(context, intent.getLongExtra(EXTRA_NOTE, 0L))
        }
    }

    internal companion object {
        private const val ACTION_FOCUS_END = "com.personal.friday.FOCUS_END"
        private const val ACTION_NOTE = "com.personal.friday.NOTE_ALERT"
        private const val ACTION_COLLEGE = "com.personal.friday.COLLEGE"
        private const val ACTION_STOP_CHAT = "com.personal.friday.STOP_CHAT"
        private const val EXTRA_NOTE = "note_id"

        fun setFocusEnd(context: Context, time: Long) = set(context, time, 0, Intent(ACTION_FOCUS_END))

        fun setCollegeMoment(context: Context, time: Long) = set(context, time, 0, Intent(ACTION_COLLEGE))

        fun setNoteAlert(context: Context, noteId: Long, time: Long) =
            set(context, time, noteId.hashCode(), Intent(ACTION_NOTE).putExtra(EXTRA_NOTE, noteId))

        /** Survives a restart: alarms do not. */
        fun restoreAll(context: Context) {
            FocusMode.onTimeCheck(context)
            NoteAlerts.scheduleAll(context)
            CollegeMode.refresh(context)
        }

        fun stopChat(context: Context): PendingIntent = broadcast(context, 0, Intent(ACTION_STOP_CHAT))

        private fun broadcast(context: Context, requestCode: Int, intent: Intent) = PendingIntent.getBroadcast(
            context, requestCode, intent.setClass(context, FridayAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        private fun set(context: Context, time: Long, requestCode: Int, intent: Intent): Boolean = try {
            val pending = broadcast(context, requestCode, intent)
            context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending)
            true
        } catch (e: Exception) {
            Log.e("FridayAlarmReceiver", "Could not set an alarm: ${e.javaClass.simpleName}")
            false
        }
    }
}
