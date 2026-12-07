package com.personal.friday.assistant

/** "type karo kal milte hain" gives the text to type into the open app. */
internal object TypeIntent {

    fun parse(query: String): String? {
        val q = query.trim()
        val regex = Regex(
            """^(?:hey\s+|ok\s+|hello\s+)?(?:friday\s+)?(?:please\s+)?(?:reply\s+type\s+karo|reply\s+likh\s+do|reply\s+likho|type\s+karo|type\s+kar\s+do|type\s+kardo|likh\s+do|likhdo|likho|type\s+this|type|write\s+this|write\s+down|write)\s*[:,\-]?\s*(.+)""",
            RegexOption.IGNORE_CASE
        )
        val match = regex.find(q)
        if (match != null) {
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) return text
        }
        return null
    }
}
