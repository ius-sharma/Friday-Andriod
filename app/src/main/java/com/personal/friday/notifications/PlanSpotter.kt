package com.personal.friday.notifications

import com.personal.friday.notes.DateHint
import com.personal.friday.notes.TimeHint
import java.time.LocalDate
import java.time.LocalDateTime

/** Spots a plan in someone's message, such as "kal 5 baje milte hain". No Gemini. */
internal object PlanSpotter {

    /** [at] is null when only the day is known. */
    class Plan(val date: LocalDate, val at: LocalDateTime?)

    private const val MAX_CHARS = 200
    private val PLAN = Regex(
        "\\b(?:milte|milenge|milna|milo|milne|aana|aa ?jana|aa ?jao|aaja|aajao|pahunch\\w*|chalte|chalenge|chalna|jana|jaana|nikalna|nikalte" +
            "|meet|meeting|exam|test|viva|class|lecture|lab|match|scrim|practice|tournament|party|birthday|shaadi|function|interview" +
            "|submit|submission|deadline|last date|appointment|lana|le ?aana|call karna|call karenge)\\b",
        RegexOption.IGNORE_CASE
    )
    private val NOT_A_PLAN = Regex("\\?|\\b(?:kya|tha|thi|nahi|nahin|nhi|cancel|cancelled|canceled|shayad|agar)\\b", RegexOption.IGNORE_CASE)

    fun find(text: String, now: LocalDateTime): Plan? {
        if (text.length > MAX_CHARS || !PLAN.containsMatchIn(text) || NOT_A_PLAN.containsMatchIn(text)) return null
        val day = DateHint.find(text, now.toLocalDate())?.date
        val at = TimeHint.find(text, now, rollOver = false)
        return when {
            at != null -> Plan(at.toLocalDate(), at)
            day != null && day > now.toLocalDate() -> Plan(day, null)
            else -> null
        }
    }

    /** Half an hour ahead, or soon when the plan is closer than that. */
    fun alertTime(at: LocalDateTime, now: LocalDateTime): LocalDateTime = maxOf(at.minusMinutes(30), minOf(now.plusMinutes(1), at))
}
