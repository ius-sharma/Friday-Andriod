package com.personal.friday.college

import com.personal.friday.briefing.BriefingText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A week of lectures, written one per line: "Mon 9:00-10:00 DBMS, Lab 3". No Android code. */
internal class Timetable(val lectures: List<Lecture>) {

    data class Lecture(val day: DayOfWeek, val start: LocalTime, val end: LocalTime, val name: String)

    /** A lecture on a real date. */
    class Slot(val lecture: Lecture, date: LocalDate) {
        val start: LocalDateTime = date.atTime(lecture.start)
        val end: LocalDateTime = date.atTime(lecture.end)
    }

    fun on(date: LocalDate, off: LocalDate?): List<Lecture> =
        if (date == off) emptyList() else lectures.filter { it.day == date.dayOfWeek }.sortedBy { it.start }

    fun current(now: LocalDateTime, off: LocalDate?): Slot? =
        on(now.toLocalDate(), off).map { Slot(it, now.toLocalDate()) }.find { now >= it.start && now < it.end }

    /** The first lecture that has not started, within a week. */
    fun next(now: LocalDateTime, off: LocalDate?): Slot? = (0L..7L).firstNotNullOfOrNull { ahead ->
        val date = now.toLocalDate().plusDays(ahead)
        on(date, off).map { Slot(it, date) }.find { it.start > now }
    }

    /** When something has to happen next: a reminder, or the start or end of a lecture. */
    fun nextMoment(now: LocalDateTime, off: LocalDate?): LocalDateTime? {
        val upcoming = (0L..7L).flatMap { ahead -> on(now.toLocalDate().plusDays(ahead), off).map { Slot(it, now.toLocalDate().plusDays(ahead)) } }
        return upcoming.flatMap { listOf(it.start.minusMinutes(REMIND_MINUTES), it.start, it.end) }.filter { it > now }.minOrNull()
    }

    class Parsed(val timetable: Timetable, val badLines: List<String>)

    companion object {
        const val REMIND_MINUTES = 10L

        private val LINE = Regex(
            "^(mon|tue|wed|thu|fri|sat|sun)[a-z]*\\.?,?\\s+(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\s*(?:-|–|to)\\s*(\\d{1,2})(?:[:.](\\d{2}))?\\s*(am|pm)?\\s*[:,-]?\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        private val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

        fun parse(text: String): Parsed {
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val parsed = lines.map { it to lecture(it) }
            return Parsed(Timetable(parsed.mapNotNull { it.second }), parsed.filter { it.second == null }.map { it.first })
        }

        private fun lecture(line: String): Lecture? {
            val v = LINE.find(line)?.groupValues ?: return null
            val start = time(v[2], v[3], v[4]) ?: return null
            val end = time(v[5], v[6], v[7]) ?: return null
            if (end <= start) return null
            return Lecture(DayOfWeek.of(DAYS.indexOf(v[1].lowercase()) + 1), start, end, v[8].trim())
        }

        /** Without am or pm, 1 to 6 is the afternoon: nobody has a lecture at 2 in the night. */
        private fun time(hour: String, minute: String, half: String): LocalTime? {
            val h = hour.toInt()
            val m = minute.toIntOrNull() ?: 0
            val full = when {
                half.equals("pm", ignoreCase = true) -> h % 12 + 12
                half.equals("am", ignoreCase = true) -> h % 12
                h in 1..6 -> h + 12
                else -> h
            }
            return if (full in 0..23 && m in 0..59) LocalTime.of(full, m) else null
        }

        /** "9 baje DBMS, 10 baje Maths" */
        fun list(lectures: List<Lecture>) = lectures.joinToString(", ") { "${BriefingText.clock(it.start)} ${it.name}" }
    }
}
