package com.personal.friday.notes

/** Understands spoken note commands. Returns null when the sentence is about something else. */
internal sealed class NoteIntent {
    class Remember(val text: String) : NoteIntent()
    class AddTask(val text: String, val wantsAlert: Boolean) : NoteIntent()
    /** [sure] is false for a bare "X ho gaya", which only counts if X is on the list. */
    class Done(val text: String, val sure: Boolean) : NoteIntent()
    class Forget(val text: String) : NoteIntent()
    object ForgetEverything : NoteIntent()
    object ListFacts : NoteIntent()
    object ListTasks : NoteIntent()

    companion object {
        private const val YAAD = "(?:yaad|yad)"
        private const val KEEP = "(?:rakhna|rakhiye|rakhiyega|rakho|rakh lo|rakh lena|rakh)"
        private const val LIST = "(?:kaam|kam|tasks?|to-?\\s?do)(?:\\s+(?:ki\\s+)?list)?"
        private const val IN = "(?:me|mein|mai|main)"
        private const val PUT = "(?:add|daalo|dalo|daal|dal|jodo|likho|likh)(?:\\s+(?:karo|kar do|kardo|do|lo))?"

        private val LIST_FACTS = regex("^(?:tumhe|tumko|tujhe)?\\s*(?:mere baare $IN\\s+)?kya(?:\\s+kya)?\\s+$YAAD\\s+(?:hai|rakha hai)|what do you remember")
        private val LIST_TASKS = regex("\\b(?:pending|baaki|baki|bache)\\b.*\\b(?:kaam|tasks?)\\b|\\b(?:kaam|tasks?)\\b.*\\b(?:pending|baaki|baki|bache|bacha)\\b|^(?:mere|my|meri)\\s+$LIST(?:\\s+(?:batao|dikhao|sunao|kya hai|kya hain))?$")
        private val FORGET_ALL = regex("^(?:sab|sab kuch|everything)\\s+(?:bhool|bhul)\\s+(?:jao|ja)$|^forget everything$")
        private val FORGET = listOf(
            regex("^(.+?)\\s+(?:wali baat\\s+)?(?:bhool|bhul)\\s+(?:jao|ja|jana)$"),
            regex("^(?:(?:bhool|bhul)\\s+(?:jao|ja)|forget)(?:\\s+(?:ki|that|about))?\\s+(.+)$")
        )
        private val REMIND = listOf(
            regex("^(?:mujhe\\s+)?$YAAD\\s+(?:dilana|dila dena|dilao)(?:\\s+ki)?\\s+(.+)$"),
            regex("^(?:mujhe\\s+)?(.+?)\\s+$YAAD\\s+(?:dilana|dila dena|dilao)$"),
            regex("^remind me to\\s+(.+)$")
        )
        private val ADD_TASK = listOf(
            regex("^(?:mere\\s+|meri\\s+)?$LIST\\s+(?:$IN\\s+)?$PUT\\s+(.+)$"),
            regex("^add\\s+(?:a\\s+)?(?:task|kaam|to-?\\s?do)\\s+(.+)$"),
            regex("^(.+?)\\s+(?:ko\\s+)?(?:mere\\s+|meri\\s+)?$LIST\\s+$IN\\s+$PUT$")
        )
        private val REMEMBER = listOf(
            regex("^(?:(?:ye|yeh)\\s+(?:baat\\s+)?)?$YAAD\\s+$KEEP(?:\\s+(?:ki|that))?\\s+(.+)$"),
            regex("^remember\\s+(?!me\\b|when\\b|how\\b|what\\b|the time\\b)(?:that\\s+)?(.+)$"),
            regex("^(.+?)\\s+(?:(?:ye|yeh)\\s+(?:baat\\s+)?)?$YAAD\\s+$KEEP$")
        )
        private val DONE_SURE = listOf(
            regex("^(.+?)\\s+(?:wala\\s+)?(?:kaam|task)\\s+(?:ho gaya|ho gya|khatam|complete|done)(?:\\s+(?:ho gaya|hai|kar do))?$"),
            regex("^(?:task|kaam)\\s+(?:done|complete|ho gaya)\\s+(.+)$")
        )
        private val DONE_MAYBE = regex("^(.+?)\\s+(?:ho gaya|ho gya|ho gayi|kar liya|kar diya|complete ho gaya)$")
        private val CLOCK_TIME = regex("\\b(?:\\d+\\s*(?:min|mins|minutes?|ghante?|hours?)|baje|bajkar|am|pm)\\b")

        fun parse(query: String): NoteIntent? {
            val q = query.trim().trimEnd('.', '?', '!')
            if (LIST_FACTS.containsMatchIn(q)) return ListFacts
            if (FORGET_ALL.matches(q)) return ForgetEverything
            firstMatch(FORGET, q)?.let { return Forget(it) }
            firstMatch(REMIND, q)?.let { return AddTask(it, wantsAlert = CLOCK_TIME.containsMatchIn(it)) }
            firstMatch(ADD_TASK, q)?.let { return AddTask(it, wantsAlert = false) }
            firstMatch(REMEMBER, q)?.let { return Remember(it) }
            firstMatch(DONE_SURE, q)?.let { return Done(it, sure = true) }
            if (LIST_TASKS.containsMatchIn(q)) return ListTasks
            DONE_MAYBE.find(q)?.let { return Done(it.groupValues[1], sure = false) }
            return null
        }

        private fun firstMatch(options: List<Regex>, q: String): String? =
            options.firstNotNullOfOrNull { it.find(q)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty) }

        private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
    }
}
