package com.personal.friday.notifications

/** Decides what is worth telling when Sir unlocks the phone, and words it. No Android code, no Gemini. */
internal object UnlockUpdate {

    /**
     * One chat with unread messages. [text] is the last one and [messageId] tells it from the one before.
     * [time] is when it reached this phone; a message sent while the phone was offline is still new.
     */
    data class Chat(
        val key: String, val name: String, val isGroup: Boolean, val text: String, val time: Long,
        val messageId: Long = time, val isVip: Boolean = false, val pkg: String = ""
    )

    /** Everyone who called once or more without getting through. */
    data class Missed(val name: String, val number: String, val count: Int, val time: Long, val isVip: Boolean = false)

    private const val MINUTE = 60_000L
    private const val AWAY_FOR_PEOPLE = 5 * MINUTE
    private const val AWAY_FOR_GROUPS = 60 * MINUTE
    private const val PAUSE = 10 * MINUTE
    private const val MAX_TEXT = 90
    private const val MAX_TEXT_IN_LIST = 50

    private val SMS_SENDER = Regex("^(?:[A-Z]{2}-[A-Z0-9]{4,9}(?:-[A-Z])?|\\d{3,8})$")
    private val COUNT_SUFFIX = Regex("\\s*\\(\\d+ [^)]*\\)$")
    private val LINK = Regex("(?:https?://|www\\.)\\S+")

    /** "JX-HDFCBK" or "56161": a company texting, not a person. */
    fun isCompany(sender: String) = SMS_SENDER.matches(sender.trim())

    /** WhatsApp writes "Papa (3 messages)". */
    fun cleanName(title: String) = title.replace(COUNT_SUFFIX, "").trim()

    fun sameName(a: String, b: String) = key(a).isNotEmpty() && key(a) == key(b)

    /** Emoji and spacing do not count; Hindi vowel signs do. */
    private fun key(name: String) = name.lowercase().filter { it.isLetterOrDigit() || it in '\u0900'..'\u0963' }

    /**
     * Chats to tell about, most important first; empty when Sir should be left alone.
     * A VIP or a missed call always counts, people after five minutes away, groups after an hour.
     */
    fun pick(chats: List<Chat>, hasMissedCall: Boolean, awayMs: Long, sinceLastMs: Long): List<Chat> {
        val isRested = sinceLastMs >= PAUSE
        val isWorthIt = hasMissedCall || chats.any {
            it.isVip || isRested && awayMs >= if (it.isGroup) AWAY_FOR_GROUPS else AWAY_FOR_PEOPLE
        }
        if (!isWorthIt) return emptyList()
        return chats.sortedWith(compareBy<Chat> { !it.isVip }.thenBy { it.isGroup }.thenByDescending { it.time })
    }

    fun whisper(missed: List<Missed>, chats: List<Chat>): String {
        val limit = if (missed.size + chats.size > 1) MAX_TEXT_IN_LIST else MAX_TEXT
        val lines = missed.take(2).map { if (it.count == 1) "${it.name} ka call miss hua" else "${it.name} ke ${it.count} call miss hue" } +
            chats.take(2).map { "${it.name}: ${short(it.text, limit)}" }
        val more = (missed.size - 2).coerceAtLeast(0) + (chats.size - 2).coerceAtLeast(0)
        return (lines + listOfNotNull("$more aur".takeIf { more > 0 })).joinToString("\n")
    }

    /** Only for earphones: it reads messages out. */
    fun speech(missed: List<Missed>, chats: List<Chat>): String {
        val calls = missed.take(2).joinToString("") { " ${it.name} ka call miss hua." }
        if (chats.isEmpty()) return "Sir,$calls"
        val first = chats[0]
        val where = if (first.isGroup) "group me aaya" else "ne likha"
        val rest = chats.drop(1)
        val people = rest.filter { !it.isGroup }.map { it.name }.distinct().take(2)
        val more = when {
            rest.isEmpty() -> ""
            people.isEmpty() -> " Baaki ${rest.size} group ke hain."
            else -> " ${people.joinToString(" aur ")} ka bhi message hai."
        }
        return "Sir,$calls ${first.name} $where, ${short(first.text)}.$more"
    }

    fun short(text: String, limit: Int = MAX_TEXT): String {
        val clean = text.replace(LINK, "link").replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= limit) clean else clean.take(limit).trimEnd() + "…"
    }
}
