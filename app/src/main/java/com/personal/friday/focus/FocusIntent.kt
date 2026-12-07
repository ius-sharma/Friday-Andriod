package com.personal.friday.focus

/** Understands "2 ghante padhna hai", "focus mode band karo" and "focus kitna bacha". */
internal sealed class FocusIntent {
    class Start(val minutes: Int) : FocusIntent()
    object Stop : FocusIntent()
    object Status : FocusIntent()

    companion object {
        const val DEFAULT_MINUTES = 60
        private val RANGE = 5..480
        private const val MAX_WORDS = 10

        private val NUMBERS = mapOf("ek" to 1.0, "do" to 2.0, "teen" to 3.0, "char" to 4.0, "chaar" to 4.0, "paanch" to 5.0, "panch" to 5.0)
        private const val HOURS = "(?:ghanta|ghante|ghanto|hours?|hrs?)"
        private val HOUR = Regex("\\b(\\d+(?:\\.\\d+)?|${NUMBERS.keys.joinToString("|")})\\s*$HOURS\\b")
        private val MINUTE = Regex("\\b(\\d{1,3})\\s*(?:min|mins|minutes?|minat)\\b")
        private val SPECIAL = listOf(
            Regex("\\b(?:aadha|adha|aadhe|adhe|half)\\s+(?:an\\s+)?$HOURS\\b") to 30,
            Regex("\\b(?:dedh|ded)\\s+$HOURS\\b") to 90,
            Regex("\\b(?:dhai|dhaai)\\s+$HOURS\\b") to 150
        )

        private val STOP = Regex("\\bfocus\\b.*\\b(?:band|off|khatam|stop|hatao|hata|end|cancel)\\b|\\b(?:stop|end)\\s+focus\\b")
        private val STATUS = Regex("\\bfocus\\b.*\\b(?:kitna|status|bacha|baaki|baki)\\b|\\bkitna\\b.*\\bfocus\\b")
        private val FOCUS_ON = Regex("^focus(?:\\s+mode)?(?:\\s+(?:on|chalu|start|shuru|lagao|laga|karo|kar|do))*$")
        private val FOCUS = Regex("\\bfocus\\b")
        private val WORK = Regex("\\b(?:padhna|padna|padhai|study|coding|kaam)\\b(?:\\s+(?:karna|karni|karne|par|pe))?(?:\\s+(?:hai|hain|h|baithna|raha|hoon|hu))*$")
        private val NOT_NOW = Regex(
            "\\b(?:kal|parso|roz|baad|pehle|yaad|yad|remind|timer|alarm|detox|limit|kaise|kya|kyu|kyun|kyon|plan|tha|thi|ki|ke baare|kiya|liya|nahi|mat|ko)\\b|\\?"
        )

        fun parse(query: String): FocusIntent? {
            val q = query.lowercase().trim().trimEnd('.', '!').removePrefix("friday ").trim()
            if (STATUS.containsMatchIn(q)) return Status
            if (STOP.containsMatchIn(q)) return Stop
            if (FOCUS_ON.matches(q)) return Start(DEFAULT_MINUTES)
            if (NOT_NOW.containsMatchIn(q) || q.split(' ').size > MAX_WORDS) return null
            if (!FOCUS.containsMatchIn(q) && !WORK.containsMatchIn(q)) return null
            return minutes(q)?.takeIf { it in RANGE }?.let(::Start)
        }

        private fun minutes(q: String): Int? {
            SPECIAL.firstOrNull { it.first.containsMatchIn(q) }?.let { return it.second }
            val hours = HOUR.find(q)?.groupValues?.get(1)?.let { NUMBERS[it] ?: it.toDouble() }
            val minutes = MINUTE.find(q)?.groupValues?.get(1)?.toInt()
            return if (hours == null && minutes == null) null else ((hours ?: 0.0) * 60).toInt() + (minutes ?: 0)
        }
    }
}
