package com.personal.friday.college

/** Understands "agla lecture kya hai", "kal ke lecture batao" and "aaj college nahi hai". */
internal enum class CollegeIntent {
    NEXT, TODAY, TOMORROW, DAY_OFF, DAY_ON;

    companion object {
        private const val CLASS = "(?:lectures?|class|classes|college|lab|labs|timetable)"
        private val OFF = Regex("^(?:aaj|today)\\b.*\\b(?:college|lecture|class)\\b.*\\b(?:nahi|off|bunk|cancel)\\b|^aaj\\s+(?:(?:meri|college\\s+ki)\\s+)?(?:chutti|holiday)\\s+hai$")
        private val ON = Regex("^aaj\\s+college\\s+(?:hai|ja raha|jaana hai|jana hai|chalu)")
        private val NEXT_ONE = Regex("\\b(?:agla|agli|next)\\s+$CLASS\\b")
        private val LIST = Regex("\\b$CLASS\\b.*\\b(?:kya|kaunse|kaun|kitne|kitni|batao|bata|hai|hain|dikhao)\\b|\\b(?:kaunse|kitne|kitni|kaunsi)\\b.*\\b$CLASS\\b")
        private val OTHER_TOPIC = Regex("\\b(?:yaad|kaise|kyu|kyun|java|python|notes|fees|matlab)\\b")

        fun parse(query: String): CollegeIntent? {
            val q = query.lowercase().trim().trimEnd('.', '?', '!')
            if (OTHER_TOPIC.containsMatchIn(q)) return null
            return when {
                OFF.containsMatchIn(q) -> DAY_OFF
                NEXT_ONE.containsMatchIn(q) -> NEXT
                ON.containsMatchIn(q) -> DAY_ON
                !LIST.containsMatchIn(q) -> null
                Regex("\\bkal\\b|\\btomorrow\\b").containsMatchIn(q) -> TOMORROW
                Regex("\\baaj\\b|\\btoday\\b").containsMatchIn(q) -> TODAY
                else -> null
            }
        }
    }
}
