package com.personal.friday.briefing

import java.time.LocalDate
import java.time.LocalTime

/** Turns the day's facts into what Friday says. No Android code, so it can be tested anywhere. */
internal object BriefingText {

    class Weather(val city: String?, val temp: Int, val high: Int, val rainChance: Int)

    /** [time] is null for an all-day event. */
    class Event(val title: String, val time: LocalTime?)

    class Reminder(val label: String, val due: LocalDate)

    class Day(
        val now: LocalTime,
        val today: LocalDate,
        val weather: Weather?,
        /** Null when Friday may not read the calendar. */
        val events: List<Event>?,
        val reminders: List<Reminder>,
        val tasks: List<String>,
        /** "4 lecture, pehla 9 baje DBMS" */
        val lectures: String? = null
    )

    private const val MAX_ITEMS = 4

    fun speech(day: Day): String = listOfNotNull(
        "${greeting(day.now)}, Sir.",
        day.weather?.let(::weather),
        day.lectures?.let { "Aaj $it." },
        day.events?.let(::events),
        reminders(day, 0, "Aaj yaad rakhiye"),
        reminders(day, 1, "Kal ke liye"),
        tasks(day.tasks),
        "Chaliye shuru karte hain."
    ).joinToString(" ")

    fun headline(day: Day): String {
        val parts = listOfNotNull(
            day.weather?.let { "${it.temp}°C" },
            day.events?.size?.takeIf { it > 0 }?.let { "$it calendar me" },
            day.tasks.size.takeIf { it > 0 }?.let { "$it kaam baaki" }
        )
        return (listOf("${greeting(day.now)}, Sir") + parts.joinToString(", ")).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun greeting(now: LocalTime) = when (now.hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }

    private fun weather(w: Weather): String {
        val place = w.city?.let { "$it me abhi" } ?: "Bahar abhi"
        val high = if (w.high > w.temp + 1) ", aage ${w.high} tak jayega" else ""
        val rain = if (w.rainChance >= 40) ". Baarish ka ${w.rainChance} percent chance hai, chhata le lijiye" else ""
        return "$place ${w.temp} degree hai$high$rain."
    }

    private fun events(events: List<Event>): String {
        if (events.isEmpty()) return "Calendar aaj khaali hai."
        val list = events.take(MAX_ITEMS).joinToString(", ") { e -> e.time?.let { "${clock(it)} ${e.title}" } ?: e.title }
        return "Calendar me aaj: $list${more(events.size)}."
    }

    private fun reminders(day: Day, daysAhead: Long, heading: String): String? {
        val due = day.reminders.filter { it.due == day.today.plusDays(daysAhead) }
        if (due.isEmpty()) return null
        return "$heading: ${due.take(MAX_ITEMS).joinToString(", ") { it.label }}${more(due.size)}."
    }

    private fun tasks(tasks: List<String>): String? {
        if (tasks.isEmpty()) return null
        return "${tasks.size} kaam baaki: ${tasks.take(MAX_ITEMS).joinToString(", ")}${more(tasks.size)}."
    }

    private fun more(size: Int) = if (size > MAX_ITEMS) ", aur ${size - MAX_ITEMS} aur" else ""

    fun clock(time: LocalTime): String {
        val hour = (time.hour + 11) % 12 + 1
        return if (time.minute == 0) "$hour baje" else "$hour:%02d baje".format(time.minute)
    }
}
