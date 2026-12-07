package com.personal.friday.briefing

import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import android.util.Log
import androidx.core.content.ContextCompat
import com.personal.friday.college.CollegeMode
import com.personal.friday.notes.FridayNotes
import com.personal.friday.widget.FridayWeatherData
import com.personal.friday.widget.FridayWeatherRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.JulianFields

/**
 * Today's weather, calendar, reminders and tasks as one short talk.
 * Put together on the phone: nothing here goes to Gemini.
 */
object DailyBriefing {

    class Briefing(val speech: String, val headline: String)

    private const val TAG = "DailyBriefing"
    private const val WEATHER_WAIT_MS = 4000L
    private const val WEATHER_MAX_AGE_MS = 2 * 60 * 60 * 1000L

    private val ASKED = Regex(
        """\bbriefing\b|\baaj\s+(?:ka|ki|ke)\s+(?:plan|schedule|din|agenda|calendar)\b|\b(?:today'?s|my)\s+(?:plan|schedule|agenda)\b""",
        RegexOption.IGNORE_CASE
    )

    fun isAskedFor(query: String) = ASKED.containsMatchIn(query)

    suspend fun prepare(context: Context): Briefing {
        // A separate scope, so a slow network cannot hold the briefing back past the timeout.
        val fetch = CoroutineScope(Dispatchers.IO).async { FridayWeatherRepository.fetchCurrentWeather(context).getOrNull() }
        val fresh = withTimeoutOrNull(WEATHER_WAIT_MS) { fetch.await() }
        return build(context, fresh ?: recentWeather(context))
    }

    /** Without waiting for the network. */
    fun prepareOffline(context: Context): Briefing = build(context, recentWeather(context))

    private fun recentWeather(context: Context): FridayWeatherData? =
        FridayWeatherRepository.getCachedWeather(context)
            .takeIf { System.currentTimeMillis() - it.lastUpdatedMillis < WEATHER_MAX_AGE_MS }

    private fun build(context: Context, weather: FridayWeatherData?): Briefing {
        val today = LocalDate.now()
        val day = BriefingText.Day(
            now = LocalTime.now(),
            today = today,
            weather = weather?.let(::toWeather),
            events = eventsOn(context, today),
            reminders = FridayNotes.facts(context).mapNotNull { note ->
                note.due?.let { BriefingText.Reminder(note.spoken, it) }
            },
            tasks = FridayNotes.tasks(context).map { it.label },
            lectures = CollegeMode.summary(context, today)
        )
        return Briefing(BriefingText.speech(day), BriefingText.headline(day))
    }

    private fun toWeather(data: FridayWeatherData): BriefingText.Weather {
        val hours = data.hourlyForecast
        return BriefingText.Weather(
            city = data.cityName.takeIf { it.isNotBlank() && it !in setOf("Locating...", "My Location", "My City") },
            temp = Math.round(data.tempCelsius),
            high = Math.round(maxOf(data.tempCelsius, hours.maxOfOrNull { it.tempValue } ?: data.tempCelsius)),
            rainChance = hours.maxOfOrNull { it.secondaryValue }?.toInt() ?: 0
        )
    }

    internal fun eventsOn(context: Context, date: LocalDate): List<BriefingText.Event>? {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val day = date.getLong(JulianFields.JULIAN_DAY)
        val uri = Instances.CONTENT_BY_DAY_URI.buildUpon().appendPath("$day").appendPath("$day").build()
        val columns = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY)
        val selection = "${Calendars.VISIBLE} = 1 AND " +
            "(${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS} != ${Attendees.ATTENDEE_STATUS_DECLINED})"
        return try {
            val events = mutableListOf<BriefingText.Event>()
            context.contentResolver.query(uri, columns, selection, null, "${Instances.ALL_DAY} DESC, ${Instances.BEGIN} ASC")?.use { rows ->
                while (rows.moveToNext()) {
                    val allDay = rows.getInt(3) == 1
                    if (!allDay && rows.getLong(2) < System.currentTimeMillis()) continue
                    val title = rows.getString(0)?.trim().orEmpty().ifEmpty { "bina naam ka event" }
                    val time = if (allDay) null else Instant.ofEpochMilli(rows.getLong(1)).atZone(ZoneId.systemDefault()).toLocalTime()
                    events.add(BriefingText.Event(title, time))
                }
            }
            events.distinctBy { it.title to it.time } // the same event often sits in two calendars
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the calendar: ${e.message}")
            null
        }
    }
}
