package com.personal.friday.telephony

/** Finds whom Sir wants to call: "Rahul ko call lagao", "call mummy", "9876543210 pe phone karo". */
internal object CallIntent {

    private const val DO = "(?:lagao|laga\\s*do|lagana|laga|karo|kar\\s*do|kardo|karna|milao|mila\\s*do|ghumao)"
    private val PATTERNS = listOf(
        Regex("^(.+?)\\s+(?:ko|pe|par)\\s+(?:ek\\s+)?(?:call|phone|fone)\\s+$DO$"),
        Regex("^(.+?)\\s+se\\s+(?:meri\\s+)?baat\\s+(?:karao|karwao|kara\\s*do|karwa\\s*do)$"),
        Regex("^(?:phone|call)\\s+$DO\\s+(?:hai\\s+)?(.+?)(?:\\s+ko)?$"),
        Regex("^(?:call|dial)\\s+(?:to\\s+)?(.+?)(?:\\s+ko(?:\\s+$DO)?)?$")
    )
    private val ADDRESS = Regex("^(?:(?:hey|ok|hello)\\s+)?friday\\s+(?!ko\\b)")
    private val CALL_BACK = Regex("^(?:(?:use|usko|unko|unhe)\\s+)?(?:call\\s*back|(?:wapas|vapas)\\s+(?:call|phone)|call\\s+(?:wapas|vapas))(?:\\s+$DO)?$")
    private val POLITE = Regex("\\s+(?:please|plz|abhi|jaldi|na|friday)$")
    private val LEADING = Regex("^(?:mere|meri|my|the|zara|abhi|please)\\s+")

    // "call uthao", "call cut karo", "call log": about a call, not about whom to call
    private val NOT_A_NAME = setOf(
        "uthao", "utha", "uthana", "pick", "receive", "cut", "kaat", "kato", "end", "disconnect", "handle", "accept", "answer",
        "reject", "proxy", "log", "logs", "history", "record", "recording", "setting", "settings", "karo", "lagao", "back", "me",
        "kisko", "kisi", "kiska", "kya", "kaise", "word", "forwarding", "waiting", "kat", "band", "mat",
        "whatsapp", "video", "yaad", "remind", "reminder", "kal", "baje"
    )
    private const val MAX_WORDS = 4

    fun parse(query: String): String? {
        var q = query.lowercase().trim().trimEnd('.', '?', '!').replace(ADDRESS, "")
        while (POLITE.containsMatchIn(q)) q = q.replace(POLITE, "")
        for (pattern in PATTERNS) {
            val target = pattern.find(q)?.groupValues?.get(1)?.trim()?.replace(LEADING, "") ?: continue
            if (isNumber(target)) return target
            val words = target.split(Regex("\\s+"))
            return target.takeIf { it.isNotEmpty() && words.size <= MAX_WORDS && words.none { word -> word in NOT_A_NAME } }
        }
        return null
    }

    /** "call back karo": whoever Sir missed last. */
    fun isCallBack(query: String) = CALL_BACK.matches(query.lowercase().trim().trimEnd('.', '!').replace(ADDRESS, ""))

    fun isNumber(target: String) = target.any { it.isDigit() } && target.all { it.isDigit() || it in "+- " }
}
