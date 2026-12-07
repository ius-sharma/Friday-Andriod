package com.personal.friday.actions

/** Decides whether a spoken query asks for the weather. Matches whole words, so "train" is not "rain". */
internal object WeatherIntent {

    private val CLEAR = words("weather", "mausam", "mosam", "taapman", "tapman")
    private val LIKELY = words(
        "temperature", "temprature", "temp", "ba+rish", "rain", "rains", "raining", "rainy", "climate", "forecast"
    )

    // Words that show the sentence is about something else: a song, a message, the phone, a lesson.
    private val OTHER_TOPIC = words(
        "kya hota", "kya hoti", "explain", "meaning", "definition", "matlab", "samjhao",
        "play", "bajao", "chalao", "sunao", "gaana", "gana", "song", "music", "video",
        "likho", "likh", "type", "essay", "code", "file", "folder", "mail", "message",
        "open", "kholo", "call", "alarm", "timer"
    )
    private val NOT_OUTDOORS = words(
        "phone", "mobile", "battery", "cpu", "laptop", "body", "bukhar", "fever", "oven",
        "sales", "revenue", "stock", "market", "climate change"
    )

    fun matches(query: String): Boolean {
        val q = query.lowercase().trim()
        if (OTHER_TOPIC.containsMatchIn(q)) return false
        if (CLEAR.containsMatchIn(q)) return true
        return LIKELY.containsMatchIn(q) && !NOT_OUTDOORS.containsMatchIn(q)
    }

    private fun words(vararg options: String) = Regex("""\b(?:${options.joinToString("|")})\b""")
}
