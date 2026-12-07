package com.personal.friday.chat

/** Understands "Rahul se tum baat kar lo" and "chat band karo". */
internal sealed class ChatIntent {
    /** [name] is null for the chat Friday last told Sir about. [topic] is what he wants passed on. */
    class Start(val name: String?, val topic: String?) : ChatIntent()
    object Stop : ChatIntent()

    companion object {
        private const val BEHALF = "(?:mere|meri)\\s+(?:behalf|jagah|taraf)(?:\\s+(?:pe|par|se))?"
        private const val TALK = "(?:baat|chat|baatcheet)\\s+(?:kar\\s*lo|kar\\s*le|kar\\s*lena|karlena|karo|karna)"
        private const val FILLER = "(?:(?:tum|tu|aap|khud|$BEHALF|whatsapp\\s+(?:pe|par))\\s+)*"
        private const val TOPIC = "(?:\\s+(?:aur\\s+)?(?:(?:use|usko|unko|unhe)\\s+)?(?:bol\\s*do|bolna|bata\\s*do|batana|keh\\s*do|kehna)\\s+(?:ki\\s+)?(.+))?"

        private val ADDRESS = regex("^(?:(?:hey|ok|hello)\\s+)?friday\\s+")
        private val LAST = regex("^$FILLER(?:usse|unse|isse|inse)\\s+$FILLER$TALK$TOPIC$")
        private val NO_NAME = regex("^(?:(?:tum|tu|aap)\\s+)?$BEHALF\\s+(?:(?:tum|tu|aap)\\s+)?$TALK$TOPIC$")
        private val NAMED = regex("^$FILLER(.+?)\\s+se\\s+$FILLER$TALK$TOPIC$")
        private val STOP = regex("\\b(?:chat|baat|baatcheet)\\b(?:\\s+karna)?\\s+(?:band|rok|roko|khatam|stop)\\b|^(?:stop|end)\\s+(?:the\\s+)?chat")

        private val NOT_A_NAME = setOf("mujh", "mere", "meri", "mera", "tum", "aap", "ham", "hum", "kis", "kisi", "sab", "kaise", "kya", "phone", "call", "ki")
        private const val MAX_NAME_WORDS = 3

        fun parse(query: String): ChatIntent? {
            val q = query.trim().trimEnd('.', '!').replace(ADDRESS, "")
            if (STOP.containsMatchIn(q)) return Stop
            (LAST.find(q) ?: NO_NAME.find(q))?.let { return Start(null, topic(it.groupValues[1])) }
            val match = NAMED.find(q) ?: return null
            val name = match.groupValues[1].trim().lowercase()
            val words = name.split(Regex("\\s+"))
            if (words.size > MAX_NAME_WORDS || words.any { it in NOT_A_NAME }) return null
            return Start(name, topic(match.groupValues[2]))
        }

        private fun topic(text: String) = text.trim().takeIf { it.isNotEmpty() }

        private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
    }
}
