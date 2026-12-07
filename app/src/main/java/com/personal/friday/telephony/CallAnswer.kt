package com.personal.friday.telephony

/** Understands the reply to "X ko call karu?" or "Kaunse X?". */
internal sealed class CallAnswer {
    class Pick(val contact: Contact) : CallAnswer()
    object No : CallAnswer()
    /** Something else entirely; the question is dropped. */
    object Unrelated : CallAnswer()

    companion object {
        private val NO = Regex("^(?:nahi|nahin|nai|no|nope|cancel|rehne do|mat karo|ruko|stop|galat)\\b")
        /** The whole reply must be a yes: "haan papa ko call karo" names someone else. */
        private val YES = Regex(
            "^(?:(?:haan|han|ha|haa|yes|yeah|yep|ok|okay|sahi|theek|thik|hai|kar|do|karo|lagao|laga|bilkul|ji|sir|call|usko|usi|ko|please|friday)\\s*)+$"
        )
        private val LEADING_YES = Regex("^(?:haan|han|ha|haa|yes|ok|okay|ji)\\s+")
        private val ORDER = listOf(
            "pehla|pehle|pahla|first|one|ek|1", "doosra|dusra|doosre|dusre|second|two|do|2",
            "teesra|tisra|teesre|third|three|teen|3", "chautha|chauthe|fourth|four|char|4"
        ).map { Regex("^(?:$it)(?:\\s+(?:wala|wale|wali|number|one))?(?:\\s+(?:ko|pe))?$") }

        fun parse(reply: String, options: List<Contact>): CallAnswer {
            val q = reply.lowercase().trim().trimEnd('.', '!')
            if (NO.containsMatchIn(q)) return No
            if (options.size == 1 && YES.matches(q)) return Pick(options[0])
            if (options.size > 1) {
                ORDER.indexOfFirst { it.matches(q) }.takeIf { it in options.indices }?.let { return Pick(options[it]) }
            }
            val rest = q.replace(LEADING_YES, "")
            val name = CallIntent.parse(rest) ?: rest.removeSuffix(" ko")
            val plan = ContactMatcher.plan(name, emptyList(), options)
            return if (plan is ContactMatcher.Plan.Ready) Pick(plan.contact) else Unrelated
        }
    }
}
