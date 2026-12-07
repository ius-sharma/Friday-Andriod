package com.personal.friday.notifications

/** Wording and filtering for the notification summary. No Android code, so it can be tested anywhere. */
internal object MissedText {

    class Item(val app: String, val title: String, val text: String)

    private val ASKED = Regex(
        """\b(?:kya|kuch|kuchh)\b.*\bmiss\b|\bmiss\s+(?:kiya|kia|hua)\b|\bwhat did i miss\b""" +
            """|\bnotifications?\b.*\b(?:batao|bata do|sunao|padho|summary|kya|check)\b|\b(?:read|check)\s+(?:my\s+)?notifications?\b""" +
            """|\b(?:kiska|kis ka|kiske|koi|kitne)\s+(?:naya\s+|naye\s+)?(?:message|messages|msg)\b""",
        RegexOption.IGNORE_CASE
    )

    private val PRIVATE = Regex(
        """\botp\b|one[- ]?time|verification code|security code|login code|\bcvv\b|password|\bpin\b""" +
            """|\b(?:debited|credited|withdrawn)\b|\ba/c\b|\bacct\b|avl\.? ?bal|available balance|account balance""",
        RegexOption.IGNORE_CASE
    )

    private const val MAX_ITEMS = 40
    private const val MAX_CHARS = 300

    fun isAskedFor(query: String) = ASKED.containsMatchIn(query)

    /** OTPs and bank alerts stay on the phone. */
    fun isPrivate(title: String, text: String) = PRIVATE.containsMatchIn("$title $text")

    fun prompt(items: List<Item>): String = items.take(MAX_ITEMS).joinToString("\n") { item ->
        "${item.app} | ${item.title} | ${item.text.replace('\n', ' ').take(MAX_CHARS)}"
    }

    /** Used without a network or key: who wrote, not what. */
    fun plainSummary(items: List<Item>): String {
        val byApp = items.groupBy { it.app }.entries.sortedByDescending { it.value.size }
        val parts = byApp.take(5).map { (app, list) ->
            val people = list.map { it.title }.filter { it.isNotBlank() }.distinct().take(3)
            "$app pe ${list.size}" + if (people.isEmpty()) "" else ", ${people.joinToString(", ")} se"
        }
        return "Sir, ${items.size} notifications hain. ${parts.joinToString(". ")}."
    }

    fun skippedNote(count: Int) = if (count == 0) "" else " $count private notification maine nahi padhe."
}
