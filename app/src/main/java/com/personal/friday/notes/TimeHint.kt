package com.personal.friday.notes

import com.personal.friday.briefing.BriefingText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Finds a moment in a Hinglish sentence: "kal 5 baje", "shaam 7:30 baje", "10 minute baad". */
internal object TimeHint {

    private val NUMBERS = listOf("ek", "do", "teen", "chaa?r", "paa?nch", "chh?e", "saat", "aath", "nau", "das", "gyaa?rah", "baa?rah")
    private val RELATIVE = regex("\\b(\\d{1,3})\\s*(min|mins|minutes?|ghanta|ghante|hours?)\\s+(?:baad|bad|me|mein)\\b")
    private val CLOCK = regex("\\b(?:(saa?dh?e)\\s+)?(\\d{1,2}|${NUMBERS.joinToString("|")})(?:[:.](\\d{2}))?\\s*(?:baje|bje|o'?clock|([ap])\\.?m\\b)")
    private val AT = regex("\\bat\\s+()(\\d{1,2})(?:[:.](\\d{2}))?()\\b")
    private val MORNING = regex("\\b(?:subah|subha|morning)\\b")
    private val AFTERNOON = regex("\\b(?:dopahar|dopeher|shaa?m|afternoon|evening)\\b")
    private val NIGHT = regex("\\b(?:raa?t|night)\\b")

    /** The moment meant, or null when there is none or it is over. [rollOver] moves a bare "5 baje" that has passed to tomorrow. */
    fun find(text: String, now: LocalDateTime, rollOver: Boolean): LocalDateTime? {
        RELATIVE.find(text)?.let { m ->
            val amount = m.groupValues[1].toLong()
            return if (m.groupValues[2].startsWith("m", ignoreCase = true)) now.plusMinutes(amount) else now.plusHours(amount)
        }
        val m = CLOCK.find(text) ?: AT.find(text) ?: return null
        val spoken = m.groupValues[2].lowercase()
        val hour = spoken.toIntOrNull() ?: (NUMBERS.indexOfFirst { Regex(it).matches(spoken) } + 1)
        val minute = if (m.groupValues[1].isNotEmpty()) 30 else m.groupValues[3].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null

        val day = DateHint.find(text, now.toLocalDate())?.date
        val base = day ?: now.toLocalDate()
        val amPm = m.groupValues[4].lowercase()
        val isFixed = hour > 12 || hour == 0 || amPm.isNotEmpty() || listOf(MORNING, AFTERNOON, NIGHT).any { it.containsMatchIn(text) }
        val at = when {
            hour > 12 || hour == 0 -> base.atTime(hour, minute)
            amPm == "a" || MORNING.containsMatchIn(text) -> base.atTime(hour % 12, minute)
            amPm == "p" || AFTERNOON.containsMatchIn(text) -> base.atTime(hour % 12 + 12, minute)
            // "Raat 1 baje" is after midnight.
            NIGHT.containsMatchIn(text) -> if (hour in 5..11) base.atTime(hour + 12, minute) else base.plusDays(1).atTime(hour % 12, minute)
            else -> base.atTime(if (hour < 8) hour + 12 else hour, minute)
        }
        return when {
            at > now -> at
            !isFixed && at.hour < 12 && at.plusHours(12) > now -> at.plusHours(12)
            rollOver && day == null -> at.plusDays(1)
            else -> null
        }
    }

    /** "kal shaam 5 baje", so Sir notices a wrong guess. */
    fun describe(at: LocalDateTime, today: LocalDate): String = "${describe(at.toLocalDate(), today)} ${part(at.toLocalTime())} ${BriefingText.clock(at.toLocalTime())}"

    fun describe(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "aaj"
        today.plusDays(1) -> "kal"
        today.plusDays(2) -> "parso"
        else -> "${date.dayOfMonth} ${date.month.name.lowercase().replaceFirstChar { it.uppercase() }} ko"
    }

    private fun part(time: LocalTime) = when (time.hour) {
        in 4..11 -> "subah"
        in 12..15 -> "dopahar"
        in 16..19 -> "shaam"
        else -> "raat"
    }

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
}
