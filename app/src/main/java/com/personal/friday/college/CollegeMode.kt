package com.personal.friday.college

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.util.Log
import com.personal.friday.FridayAlarmReceiver
import com.personal.friday.FridayOverlayService
import com.personal.friday.GeminiApiClient
import com.personal.friday.R
import com.personal.friday.briefing.BriefingText
import com.personal.friday.notes.TimeHint
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Reminds Sir before each lecture and keeps the phone on vibrate during it.
 * One alarm at a time leads to the next moment, so it works even when Friday was killed.
 */
internal object CollegeMode {

    const val PREF_QUIET = "college_quiet"
    private const val PREF_TEXT = "college_timetable"
    private const val PREF_OFF = "college_day_off"
    private const val PREF_CHANGED_RINGER = "college_changed_ringer"
    private const val PREF_REMINDED = "college_reminded"
    private const val CHANNEL = "friday_college"
    private const val NOTIFICATION_ID = 4401

    private var cached: Pair<String, Timetable>? = null

    fun text(context: Context) = prefs(context).getString(PREF_TEXT, "").orEmpty()

    fun save(context: Context, text: String) {
        prefs(context).edit().putString(PREF_TEXT, text.trim()).apply()
        refresh(context)
    }

    private fun timetable(context: Context): Timetable {
        val text = text(context)
        cached?.let { (key, value) -> if (key == text) return value }
        return Timetable.parse(text).timetable.also { cached = text to it }
    }

    private fun dayOff(context: Context): LocalDate? =
        prefs(context).getString(PREF_OFF, "").orEmpty().takeIf { it.isNotEmpty() }?.let(LocalDate::parse)

    fun lecturesOn(context: Context, date: LocalDate) = timetable(context).on(date, dayOff(context))

    fun isQuietNow(context: Context) =
        prefs(context).getBoolean(PREF_QUIET, true) && timetable(context).current(LocalDateTime.now(), dayOff(context)) != null

    /** Puts everything right for this moment and sets the alarm for the next one. Safe to call at any time. */
    fun refresh(context: Context) {
        val now = LocalDateTime.now()
        val table = timetable(context)
        val off = dayOff(context)
        setQuiet(context, isQuietNow(context))
        table.next(now, off)?.takeIf { it.start.minusMinutes(Timetable.REMIND_MINUTES) <= now }?.let { remind(context, it, now) }
        table.nextMoment(now, off)?.let { FridayAlarmReceiver.setCollegeMoment(context, it.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()) }
    }

    /** Vibrate, not silent, so an urgent call is still noticed. Only touches a phone that is ringing, and undoes only its own change. */
    private fun setQuiet(context: Context, quiet: Boolean) {
        val audio = context.getSystemService(AudioManager::class.java)
        val isOurs = prefs(context).getBoolean(PREF_CHANGED_RINGER, false)
        try {
            if (quiet && !isOurs && audio.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                prefs(context).edit().putBoolean(PREF_CHANGED_RINGER, true).apply()
            } else if (!quiet && isOurs) {
                if (audio.ringerMode == AudioManager.RINGER_MODE_VIBRATE) audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
                prefs(context).edit().putBoolean(PREF_CHANGED_RINGER, false).apply()
            }
        } catch (e: Exception) {
            Log.w("CollegeMode", "Could not change the ringer: ${e.javaClass.simpleName}")
        }
    }

    private fun remind(context: Context, slot: Timetable.Slot, now: LocalDateTime) {
        if (prefs(context).getString(PREF_REMINDED, "") == slot.start.toString()) return
        prefs(context).edit().putString(PREF_REMINDED, slot.start.toString()).apply()
        val minutes = java.time.Duration.between(now, slot.start).toMinutes() + 1
        val text = "${slot.lecture.name}, ${minutes.coerceAtMost(Timetable.REMIND_MINUTES)} minute me"
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Lectures", NotificationManager.IMPORTANCE_HIGH))
            manager.notify(
                NOTIFICATION_ID,
                Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_friday_mark).setContentTitle("Agla lecture").setContentText(text)
                    .setCategory(Notification.CATEGORY_REMINDER).setAutoCancel(true).setTimeoutAfter(15 * 60_000L).build()
            )
        } catch (e: Exception) {
            Log.w("CollegeMode", "Could not notify: ${e.javaClass.simpleName}")
        }
        FridayOverlayService.instance?.sayIfAllowed("Sir, agla lecture $text.")
    }

    /** Carries out a spoken command and returns what Friday says. */
    fun run(context: Context, intent: CollegeIntent): String {
        val table = timetable(context)
        if (table.lectures.isEmpty()) return "Sir, pehle Settings me College khol ke timetable daal dijiye."
        val today = LocalDate.now()
        return when (intent) {
            CollegeIntent.NEXT -> table.next(LocalDateTime.now(), dayOff(context))?.let {
                "Sir, agla lecture ${it.lecture.name} hai, ${TimeHint.describe(it.start, today)}."
            } ?: "Sir, aage koi lecture nahi hai."
            CollegeIntent.TODAY -> describe("aaj", lecturesOn(context, today))
            CollegeIntent.TOMORROW -> describe("kal", lecturesOn(context, today.plusDays(1)))
            CollegeIntent.DAY_OFF, CollegeIntent.DAY_ON -> {
                val isOff = intent == CollegeIntent.DAY_OFF
                prefs(context).edit().putString(PREF_OFF, if (isOff) today.toString() else "").apply()
                refresh(context)
                if (isOff) "Theek hai Sir, aaj lecture ki yaad nahi dilaungi." else "Theek hai Sir, aaj ke lecture yaad dilati rahungi."
            }
        }
    }

    private fun describe(day: String, lectures: List<Timetable.Lecture>) =
        if (lectures.isEmpty()) "Sir, $day koi lecture nahi hai." else "Sir, $day ${lectures.size} lecture hain. ${Timetable.list(lectures)}."

    /** One short line for the briefing and the recap. */
    fun summary(context: Context, date: LocalDate): String? = lecturesOn(context, date).takeIf { it.isNotEmpty() }?.let {
        "${it.size} lecture, pehla ${BriefingText.clock(it[0].start)} ${it[0].name}"
    }

    /** Turns a photo of a timetable into lines for Sir to check. */
    suspend fun readPhoto(client: GeminiApiClient, photo: Bitmap): String? = client.generateQuickTextRemark(
        """
            This photo shows a college timetable. Write every lecture and lab on its own line, exactly like this:
            Mon 09:00-10:00 Subject, Room
            Use Mon, Tue, Wed, Thu, Fri, Sat or Sun and 24-hour time. Join neighbouring slots of the same lab. Skip breaks and empty slots.
            Output only these lines. If it is not a timetable, output nothing.
        """.trimIndent(),
        maxTokens = 3000, image = photo
    ).getOrNull()?.lines()?.filterNot { it.trim().startsWith("```") }?.joinToString("\n")?.trim()?.takeIf { Timetable.parse(it).timetable.lectures.isNotEmpty() }

    private fun prefs(context: Context) = context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
}
