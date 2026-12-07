package com.personal.friday.briefing

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.util.Log
import com.personal.friday.detox.FridayDetoxManager
import com.personal.friday.college.CollegeMode
import com.personal.friday.expenses.ExpenseQuery
import com.personal.friday.expenses.Expenses
import com.personal.friday.notes.FridayNotes
import com.personal.friday.telephony.MissedCalls
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** How the day went and what tomorrow holds. Put together on the phone: nothing here goes to Gemini. */
internal object NightRecap {

    const val PREF_ENABLED = "night_recap_enabled"
    const val PREF_TIME = "night_recap_time"
    const val DEFAULT_TIME = "22:30"

    private const val PREF_GIVEN_ON = "night_recap_given_on"
    private const val PREF_LOG_DAY = "day_log_day"
    private const val PREF_REELS = "day_log_reels"
    private const val PREF_DONE = "day_log_done"
    private const val PREF_FOCUS = "day_log_focus"

    class Recap(val speech: String, val headline: String)

    fun isDue(context: Context): Boolean {
        val prefs = prefs(context)
        if (!prefs.getBoolean(PREF_ENABLED, true)) return false
        val now = LocalDateTime.now()
        if (prefs.getString(PREF_GIVEN_ON, "") == RecapText.dayOf(now).toString()) return false
        return RecapText.isDue(now, LocalTime.parse(prefs.getString(PREF_TIME, DEFAULT_TIME)))
    }

    fun markGiven(context: Context) =
        prefs(context).edit().putString(PREF_GIVEN_ON, RecapText.dayOf(LocalDateTime.now()).toString()).apply()

    fun countReel(context: Context) = count(context, PREF_REELS)

    fun countDone(context: Context) = count(context, PREF_DONE)

    fun addFocus(context: Context, minutes: Int) = count(context, PREF_FOCUS, minutes)

    fun prepare(context: Context): Recap {
        val today = RecapText.dayOf(LocalDateTime.now())
        val tomorrow = today.plusDays(1)
        val start = RecapText.startOf(today).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val apps = screenTime(context, start)
        val top = apps?.maxByOrNull { it.value }
        val events = DailyBriefing.eventsOn(context, tomorrow).orEmpty().map { event ->
            event.time?.let { "${BriefingText.clock(it)} ${event.title}" } ?: event.title
        }
        val reminders = FridayNotes.all(context).filter { it.due == tomorrow }.map { it.spoken }
        val day = RecapText.Day(
            screenMinutes = apps?.values?.sum()?.let(::minutes),
            topApp = top?.let { FridayDetoxManager.appName(context, it.key) },
            topAppMinutes = minutes(top?.value ?: 0L),
            reels = counted(context, PREF_REELS),
            done = counted(context, PREF_DONE),
            pending = FridayNotes.tasks(context).map { it.label },
            missedCalls = MissedCalls.since(context, start).map { it.name },
            tomorrow = listOfNotNull(CollegeMode.summary(context, tomorrow)) + events + reminders,
            focusMinutes = counted(context, PREF_FOCUS),
            spent = Expenses.between(context, today, tomorrow).sumOf { it.amount }.takeIf { it > 0 }?.let(ExpenseQuery::money)
        )
        return Recap(RecapText.speech(day), RecapText.headline(day))
    }

    /** Null without usage access. */
    private fun screenTime(context: Context, start: Long): Map<String, Long>? = try {
        val end = System.currentTimeMillis()
        val source = (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(start, end)
        val events = mutableListOf<ScreenTime.Event>()
        val event = UsageEvents.Event()
        while (source.getNextEvent(event)) {
            val kind = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> ScreenTime.Kind.OPENED
                UsageEvents.Event.ACTIVITY_PAUSED -> ScreenTime.Kind.LEFT
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN -> ScreenTime.Kind.SCREEN_OFF
                else -> null
            }
            if (kind != null) events.add(ScreenTime.Event(kind, event.packageName.orEmpty(), event.timeStamp))
        }
        val home = context.packageManager
            .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        ScreenTime.perApp(events, end).filterKeys { it != home && it != context.packageName }.ifEmpty { null }
    } catch (e: Exception) {
        Log.w("NightRecap", "Could not read app usage: ${e.javaClass.simpleName}")
        null
    }

    private fun minutes(ms: Long) = (ms / 60_000).toInt()

    @Synchronized
    private fun count(context: Context, key: String, amount: Int = 1) {
        val today = RecapText.dayOf(LocalDateTime.now()).toString()
        val prefs = prefs(context)
        val edit = prefs.edit()
        val isNewDay = prefs.getString(PREF_LOG_DAY, "") != today
        if (isNewDay) edit.putString(PREF_LOG_DAY, today).putInt(PREF_REELS, 0).putInt(PREF_DONE, 0).putInt(PREF_FOCUS, 0)
        edit.putInt(key, (if (isNewDay) 0 else prefs.getInt(key, 0)) + amount).apply()
    }

    private fun counted(context: Context, key: String): Int {
        val isToday = prefs(context).getString(PREF_LOG_DAY, "") == RecapText.dayOf(LocalDateTime.now()).toString()
        return if (isToday) prefs(context).getInt(key, 0) else 0
    }

    private fun prefs(context: Context) = context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
}
