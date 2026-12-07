package com.personal.friday.notes

/** Small text helpers for notes. */
internal object NoteText {

    private val FILLER = setOf(
        "hai", "hain", "tha", "the", "thi", "mera", "meri", "mere", "mujhe", "main", "mai", "wala", "wali", "baat",
        "karna", "karni", "ko", "ka", "ki", "ke", "me", "mein", "se", "pe", "par", "aur", "my", "is", "to", "that", "about", "ye", "yeh"
    )
    private val SECRET = Regex("""\b(?:password|passcode|pin|otp|cvv|card number|aadhaar|aadhar|pan number)\b""", RegexOption.IGNORE_CASE)
    private val TO_SIR = listOf(
        "mera" to "aapka", "meri" to "aapki", "mere" to "aapke", "mujhe" to "aapko", "my" to "your"
    ).map { (from, to) -> Regex("\\b$from\\b", RegexOption.IGNORE_CASE) to to }

    /** Notes are sent to Gemini with every question, so secrets must not become notes. */
    fun looksSecret(text: String) = SECRET.containsMatchIn(text)

    /** "mera exam hai" is said back as "aapka exam hai". */
    fun toSir(text: String) = TO_SIR.fold(text) { result, (from, to) -> result.replace(from, to) }

    /** Index of the one text that best fits [query], or null when none or several fit equally well. */
    fun bestMatch(query: String, texts: List<String>): Int? {
        val wanted = keywords(query)
        if (wanted.isEmpty()) return null
        val scores = texts.map { text -> keywords(text).let { has -> wanted.count { it in has } } }
        val best = scores.maxOrNull() ?: return null
        if (best * 2 < wanted.size || best == 0) return null
        return scores.indices.singleOrNull { scores[it] == best }
    }

    private fun keywords(text: String) =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() && it !in FILLER }.toSet()
}
