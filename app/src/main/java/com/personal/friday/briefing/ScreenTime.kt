package com.personal.friday.briefing

/** Adds up how long each app was on screen. */
internal object ScreenTime {

    enum class Kind { OPENED, LEFT, SCREEN_OFF }

    class Event(val kind: Kind, val pkg: String, val time: Long)

    fun perApp(events: List<Event>, end: Long): Map<String, Long> {
        val totals = HashMap<String, Long>()
        var pkg: String? = null
        var since = 0L
        fun close(time: Long) {
            pkg?.let { totals[it] = (totals[it] ?: 0L) + (time - since) }
            pkg = null
        }
        for (event in events) {
            when (event.kind) {
                Kind.OPENED -> {
                    close(event.time)
                    pkg = event.pkg
                    since = event.time
                }
                Kind.LEFT -> if (event.pkg == pkg) close(event.time)
                Kind.SCREEN_OFF -> close(event.time)
            }
        }
        close(end)
        return totals
    }
}
