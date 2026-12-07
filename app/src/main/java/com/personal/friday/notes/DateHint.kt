package com.personal.friday.notes

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** Finds a day in a Hinglish sentence: "15 ko", "20 december", "kal", "monday ko". */
internal object DateHint {

    /** [label] is the sentence without the day, because "kal exam hai" is wrong once read out tomorrow. */
    class Found(val date: LocalDate, val label: String)

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MONTH =
        "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
    private const val DAY = "(\\d{1,2})(?:st|nd|rd|th)?"
    private const val TAIL = "(?:\\s+(?:ko|tak))?"

    private val DAY_MONTH = regex("\\b$DAY\\s+$MONTH$TAIL\\b")
    private val MONTH_DAY = regex("\\b$MONTH\\s+$DAY$TAIL\\b")
    private val DAY_ONLY = regex("\\b$DAY\\s*(?:(?:tarikh|taarikh|tareekh)$TAIL|ko|tak)\\b")
    private val TODAY = regex("\\b(?:aaj|today)(?:\\s+tak)?\\b")
    private val DAY_AFTER = regex("\\b(?:parso|parson|day after tomorrow)$TAIL\\b")
    private val TOMORROW = regex("\\b(?:kal|tomorrow)(?:\\s+tak)?\\b")
    private val REPEATS = regex("\\b(?:har|every|roz|daily)\\b")
    private val WEEKDAYS = listOf(
        "monday|somvar|somwar", "tuesday|mangalvar|mangalwar", "wednesday|budhvar|budhwar",
        "thursday|guruvar|guruwar", "friday|shukravar|shukrawar", "saturday|shanivar|shaniwar", "sunday|ravivar|raviwar|itwar"
    ).map { regex("\\b(?:$it)$TAIL\\b") }

    fun find(text: String, today: LocalDate): Found? {
        if (REPEATS.containsMatchIn(text)) return null

        DAY_MONTH.find(text)?.let { m -> monthDate(m.groupValues[2], m.groupValues[1], today)?.let { return found(text, m, it) } }
        MONTH_DAY.find(text)?.let { m -> monthDate(m.groupValues[1], m.groupValues[2], today)?.let { return found(text, m, it) } }
        DAY_ONLY.find(text)?.let { m -> nextDayOfMonth(m.groupValues[1].toInt(), today)?.let { return found(text, m, it) } }
        TODAY.find(text)?.let { return found(text, it, today) }
        DAY_AFTER.find(text)?.let { return found(text, it, today.plusDays(2)) }
        TOMORROW.find(text)?.let { return found(text, it, today.plusDays(1)) }
        WEEKDAYS.forEachIndexed { i, regex ->
            regex.find(text)?.let { return found(text, it, today.with(TemporalAdjusters.nextOrSame(DayOfWeek.of(i + 1)))) }
        }
        return null
    }

    private fun monthDate(month: String, day: String, today: LocalDate): LocalDate? {
        val number = MONTHS.indexOf(month.lowercase().take(3)) + 1
        return listOf(today.year, today.year + 1).firstNotNullOfOrNull { year ->
            dateOrNull(year, number, day.toInt())?.takeIf { it >= today }
        }
    }

    private fun nextDayOfMonth(day: Int, today: LocalDate): LocalDate? =
        (0L..2L).firstNotNullOfOrNull { ahead ->
            val month = today.withDayOfMonth(1).plusMonths(ahead)
            dateOrNull(month.year, month.monthValue, day)?.takeIf { it >= today }
        }

    private fun dateOrNull(year: Int, month: Int, day: Int): LocalDate? =
        try { LocalDate.of(year, month, day) } catch (_: java.time.DateTimeException) { null }

    private fun found(text: String, match: MatchResult, date: LocalDate): Found {
        val label = text.removeRange(match.range).replace(Regex("\\s+"), " ").trim()
        return Found(date, label.ifBlank { text })
    }

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
}
