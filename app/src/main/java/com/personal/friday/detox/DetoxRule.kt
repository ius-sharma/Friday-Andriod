package com.personal.friday.detox

/** How long an app may be used in a day before it locks, and for how long it then stays locked. */
data class DetoxRule(
    val pkg: String,
    val limitMinutes: Int,
    val lockHours: Int,
    val usedMs: Long = 0L,
    /** Day [usedMs] belongs to, as yyyy-MM-dd. */
    val usedOn: String = "",
    val lockedAt: Long = 0L
) {
    fun lockLeft(now: Long): Long {
        val lockMs = lockHours * 60 * 60 * 1000L
        return if (lockedAt == 0L) 0L else (lockMs - (now - lockedAt)).coerceIn(0L, lockMs)
    }

    fun timeLeft(today: String, session: Long = 0L): Long =
        (limitMinutes * 60_000L - usedToday(today) - session).coerceAtLeast(0L)

    fun addUse(ms: Long, today: String) = copy(usedMs = usedToday(today) + ms, usedOn = today)

    /** A new allowance starts once the lock is over. */
    fun lock(now: Long, today: String) = copy(lockedAt = now, usedMs = 0L, usedOn = today)

    fun reset() = copy(usedMs = 0L, lockedAt = 0L)

    private fun usedToday(today: String) = if (usedOn == today) usedMs else 0L
}
