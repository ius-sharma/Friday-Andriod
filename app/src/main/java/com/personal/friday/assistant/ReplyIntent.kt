package com.personal.friday.assistant

/**
 * "Rahul ko bol do 10 minute me aa raha hoon": a message for someone.
 * [name] is null when Sir means the chat Friday last told him about.
 */
internal class ReplyIntent private constructor(val name: String?, val isGroup: Boolean, val text: String) {

    companion object {
        private const val SAY = "(?:(?:bol|bata|keh|kah)\\s*(?:do|dena|de)|bolo|batao|kaho)"
        private const val WRITE = "(?:(?:ye\\s+)?(?:whatsapp|message|msg|reply|jawab)\\s+)+(?:karo|kar\\s*do|bhejo|bhej\\s*do|likho|likh\\s*do|do|de\\s*do)"
        private const val SEND = "(?:bhejo|bhej\\s*(?:do|dena|de|to|na)|send\\s+(?:karo|kar\\s*do)|message\\s+(?:karo|kar\\s*do))"
        private const val WHO = "(?:(.+?)\\s+group\\s+(?:me|mein|pe|par|ko)|(.+?)\\s+ko)"
        private val ADDRESS = Regex("^(?:(?:hey|ok|hello)\\s+)?friday\\s+(?!ko\\b)", RegexOption.IGNORE_CASE)
        private val TO_SOMEONE = listOf(
            Regex("^$WHO\\s+(?:$SAY|$WRITE|$SEND)\\s+(?:ki\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^$WHO\\s+(.+?)\\s+(?:$SAY|$SEND)$", RegexOption.IGNORE_CASE)
        )
        private const val PRONOUN = "(?:usko|use|unko|unhe|isko|ise)"
        private val TO_PRONOUN = listOf(
            Regex("^$PRONOUN\\s+(?:$SAY|$WRITE|$SEND)\\s+(?:ki\\s+)?(.+)$", RegexOption.IGNORE_CASE),
            Regex("^$PRONOUN\\s+(.+?)\\s+(?:$SAY|$SEND)$", RegexOption.IGNORE_CASE)
        )
        private val TO_LAST = Regex(
            "^(?:reply|jawab)\\s+(?:karo|kar\\s*do|bhejo|bhej\\s*do|do|de\\s*do)\\s+(?:ki\\s+)?(.+)$", RegexOption.IGNORE_CASE
        )

        /** "Rahul ko photo bhej do", "500 bhej do" and "birthday message bhej do" are not texts to pass on. */
        private val NOT_A_TEXT = Regex(
            "(?:^|\\s)(?:photos?|pics?|image|videos?|location|paisa|paise|rupaye|rupees|rs|money|file|document|pdf|link|contact|number" +
                "|screenshot|song|gaana|message|msg|reply|whatsapp|sms|mail|email)$|^[\\d\\s,.₹]+$",
            RegexOption.IGNORE_CASE
        )

        private val LAST = setOf("us", "use", "un", "unhe", "is", "ise", "in")
        private val NOT_A_NAME = setOf(
            "mujhe", "mujh", "mere", "ham", "hum", "sab", "tum", "aap", "khud", "kis", "kisi", "kya", "kaise", "agar", "jab", "ki",
            "yaad", "kaam", "remind", "task", "call", "phone", "type", "likho", "friday"
        )
        private const val MAX_NAME_WORDS = 3

        private val YES = Regex(
            "^(?:(?:haan|han|haa|ha|yes|yeah|ok|okay|sahi|theek|thik|hai|bhejo|bhej|send|kar|karo|do|de|bilkul|ji|sir|please|yaar)(?:\\s+|$))+$"
        )
        private val NO = Regex("^(?:nahi|nahin|nai|no|nope|cancel|rehne do|mat|ruko|stop|galat)\\b")

        /** For sentences the patterns here do not know. */
        fun to(name: String?, text: String): ReplyIntent {
            val clean = name?.trim()?.lowercase() ?: return ReplyIntent(null, false, text.trim())
            return ReplyIntent(clean.removeSuffix(" group"), clean.endsWith(" group"), text.trim())
        }

        fun parse(query: String): ReplyIntent? {
            val q = query.trim().trimEnd('.').replace(ADDRESS, "")
            TO_LAST.find(q)?.let { return ReplyIntent(null, false, it.groupValues[1].trim()) }
            for (pattern in TO_SOMEONE) {
                val (group, person, text) = pattern.find(q)?.destructured ?: continue
                // "usko bol do" is heard as one word or two.
                val name = group.ifEmpty { person }.lowercase().trim()
                val words = name.split(Regex("\\s+"))
                if (words.size > MAX_NAME_WORDS || words.any { it in NOT_A_NAME } || NOT_A_TEXT.containsMatchIn(text.trim())) return null
                return ReplyIntent(name.takeIf { it !in LAST }, group.isNotEmpty(), text.trim())
            }
            return TO_PRONOUN.firstNotNullOfOrNull { it.find(q) }?.groupValues?.get(1)?.trim()
                ?.takeIf { !NOT_A_TEXT.containsMatchIn(it) }?.let { ReplyIntent(null, false, it) }
        }

        /** True to send, false to drop it, null when the answer is about something else. The whole reply must be a yes. */
        fun confirms(reply: String): Boolean? {
            val q = reply.lowercase().trim().trimEnd('.', '!')
            return when {
                NO.containsMatchIn(q) -> false
                YES.matches(q) -> true
                else -> null
            }
        }
    }
}
