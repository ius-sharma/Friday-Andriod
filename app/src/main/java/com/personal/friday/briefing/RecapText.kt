package com.personal.friday.briefing

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** When the night recap is due and what it says. No Android code, so it can be tested anywhere. */
internal object RecapText {

    class Day(
        /** Null when Friday may not see app usage. */
        val screenMinutes: Int?,
        val topApp: String?,
        val topAppMinutes: Int,
        val reels: Int,
        val done: Int,
        val pending: List<String>,
        val missedCalls: List<String>,
        val tomorrow: List<String>,
        val focusMinutes: Int = 0,
        /** Rupees, as text; null when nothing was spent or SMS may not be read. */
        val spent: String? = null
    )

    private const val DAY_STARTS_AT = 5
    private const val MAX_ITEMS = 3

    private val ASKED = Regex(
        """\brecap\b|\bdin\s+kais[ae]\s+(?:gaya|raha|tha|beeta)\b|\baaj\s+(?:ka|din\s+ka)\s+hisaab\b""", RegexOption.IGNORE_CASE
    )

    fun isAskedFor(query: String) = ASKED.containsMatchIn(query)

    /** A night owl's day ends at 5 am, not at midnight. */
    fun dayOf(now: LocalDateTime): LocalDate = now.minusHours(DAY_STARTS_AT.toLong()).toLocalDate()

    fun startOf(day: LocalDate): LocalDateTime = day.atTime(DAY_STARTS_AT, 0)

    fun isDue(now: LocalDateTime, recapAt: LocalTime): Boolean =
        now.toLocalTime().minusHours(DAY_STARTS_AT.toLong()) >= recapAt.minusHours(DAY_STARTS_AT.toLong())

    fun speech(day: Day): String = listOfNotNull(
        "Sir, aaj ka recap.",
        day.screenMinutes?.let { total ->
            val top = day.topApp?.let { ", sabse zyada $it, ${duration(day.topAppMinutes)}" }.orEmpty()
            "Phone ${duration(total)} chala$top."
        },
        if (day.focusMinutes > 0) "${duration(day.focusMinutes)} focus kiya." else null,
        when {
            day.reels == 0 -> null
            day.reels < 30 -> "${day.reels} reels dekhi."
            else -> "${day.reels} reels dekhi, kal thodi kam karte hain."
        },
        day.spent?.let { "$it rupaye kharch hue." },
        if (day.done > 0) "${day.done} kaam pure kiye, badhiya." else null,
        if (day.pending.isEmpty()) null else "${day.pending.size} kaam baaki: ${list(day.pending)}.",
        if (day.missedCalls.isEmpty()) null else "${list(day.missedCalls)} ko call back karna baaki hai.",
        if (day.tomorrow.isEmpty()) "Kal ke liye kuch set nahi hai." else "Kal: ${list(day.tomorrow)}.",
        "Good night, Sir."
    ).joinToString(" ")

    fun headline(day: Day): String {
        val today = listOfNotNull(
            day.screenMinutes?.let { "phone ${it / 60}h ${it % 60}m" },
            "${day.reels} reels",
            day.done.takeIf { it > 0 }?.let { "$it kaam pure" }
        )
        val left = listOfNotNull(
            day.pending.size.takeIf { it > 0 }?.let { "$it kaam baaki" },
            day.missedCalls.size.takeIf { it > 0 }?.let { "$it call back" },
            day.tomorrow.size.takeIf { it > 0 }?.let { "kal $it cheezein" }
        )
        return listOf("Aaj ka recap", today.joinToString(", "), left.joinToString(", ")).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun list(items: List<String>) =
        items.take(MAX_ITEMS).joinToString(", ") + if (items.size > MAX_ITEMS) ", aur ${items.size - MAX_ITEMS} aur" else ""

    fun duration(minutes: Int) = when {
        minutes < 60 -> "$minutes minute"
        minutes % 60 == 0 -> "${minutes / 60} ghante"
        else -> "${minutes / 60} ghante ${minutes % 60} minute"
    }
}
