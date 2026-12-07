package com.personal.friday.detox

/** Understands spoken detox commands. */
internal sealed class DetoxIntent {
    object Unlock : DetoxIntent()
    object Status : DetoxIntent()
    class SetLimit(val app: String, val minutes: Int) : DetoxIntent()
    class Remove(val app: String) : DetoxIntent()

    companion object {
        private const val MINUTES = "(\\d{1,3})\\s*(min|mins|minutes?|minat|ghanta|ghante|hours?)"
        private const val WORD = "(?:detox|limit)"

        private val UNLOCK = Regex("detox (?:bypass|reset|unlock)|reset detox|emergency detox")
        private val STATUS = Regex("detox (?:status|time|timer|kitna)|\\b(?:insta|instagram) timer\\b|\\bkitna (?:time )?(?:bacha|baki|baaki)\\b.*\\bdetox\\b|^(?:insta|instagram|youtube|yt|facebook|snapchat) (?:pe |par |ka )?kitna (?:time )?(?:bacha|baki|baaki)")
        private val APP_FIRST = Regex("^(.+?)\\s+(?:pe|par|ka|ke liye|ko)\\s+(?:roz\\s+)?$MINUTES\\s*(?:ka\\s+|ki\\s+)?$WORD\\b")
        private val TIME_FIRST = Regex("^$MINUTES\\s*(?:ka\\s+|ki\\s+)?$WORD\\s+(?:lagao\\s+|laga do\\s+|set karo\\s+)?(.+?)\\s+(?:pe|par|ke liye)\\b")
        private val REMOVE = Regex("^(.+?)\\s+(?:se\\s+|ka\\s+|ki\\s+)?$WORD\\s+(?:hatao|hata do|band karo|remove)")

        fun parse(query: String): DetoxIntent? {
            val q = query.lowercase().trim()
            if (UNLOCK.containsMatchIn(q)) return Unlock
            APP_FIRST.find(q)?.let { m -> return SetLimit(m.groupValues[1], minutes(m.groupValues[2], m.groupValues[3])) }
            TIME_FIRST.find(q)?.let { m -> return SetLimit(m.groupValues[3], minutes(m.groupValues[1], m.groupValues[2])) }
            REMOVE.find(q)?.let { return Remove(it.groupValues[1]) }
            return Status.takeIf { STATUS.containsMatchIn(q) }
        }

        private fun minutes(number: String, unit: String) =
            number.toInt() * if (unit.startsWith("gh") || unit.startsWith("h")) 60 else 1
    }
}
