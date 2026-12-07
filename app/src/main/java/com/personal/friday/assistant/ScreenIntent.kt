package com.personal.friday.assistant

/** Whether a question is about what is on the screen right now. */
internal object ScreenIntent {

    private val MENTIONS_SCREEN = Regex("""\b(?:screen|display)\b""", RegexOption.IGNORE_CASE)

    /** Sir names the screen outright, so answering without seeing it would be wrong. */
    fun needsScreen(query: String) = (query.isBlank() || MENTIONS_SCREEN.containsMatchIn(query)) && matches(query)

    fun matches(query: String): Boolean {
        val q = query.lowercase().trim()
        if (q.isBlank()) {
            return true // Blank trigger defaults to scanning screen
        }

        val screenKeywords = listOf(
            "screen", "display",
            "ye kya hai", "yeh kya hai", "kya hai ye", "kya hai yeh",
            "what is this", "what's this", "whats this",
            "look at", "look here", "see this",
            "read this", "padho", "padh ke", "padh lo", "kya likha",
            "explain this", "ye samjhao", "yeh samjhao",
            "translate",
            "scan screen", "scan display", "scan karo",
            "screen par", "screen pe", "display par", "display pe",
            "photo me", "video me", "post me", "reel me"
        )

        if (screenKeywords.any { q.contains(it) }) {
            return true
        }

        val visualPatterns = listOf(
            Regex("""\bdekho\b"""),
            Regex("""\bdekhiye\b"""),
            Regex("""\bdekh\s*(?:ke|kar|to|toh)\b"""),
            Regex("""\bisko\s*dekh\b""")
        )

        return visualPatterns.any { it.containsMatchIn(q) }
    }
}
