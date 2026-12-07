package com.personal.friday

import com.personal.friday.detox.DetoxIntent
import com.personal.friday.detox.DetoxRule
import com.personal.friday.notifications.MissedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetoxAndUpdatesTest {

    private fun describe(query: String) = when (val intent = DetoxIntent.parse(query)) {
        null -> "-"
        DetoxIntent.Unlock -> "U"
        DetoxIntent.Status -> "S"
        is DetoxIntent.SetLimit -> "L:${intent.app}:${intent.minutes}"
        is DetoxIntent.Remove -> "R:" + intent.app
    }

    /** L limit, R remove, S status, U unlock, - not about detox. */
    @Test
    fun `understands detox commands`() {
        mapOf(
            "youtube pe 20 minute ka detox lagao" to "L:youtube:20",
            "YouTube par 1 ghante ka limit lagao" to "L:youtube:60",
            "30 minute ka detox lagao snapchat pe" to "L:snapchat:30",
            "youtube se detox hatao" to "R:youtube",
            "youtube ka detox hata do" to "R:youtube",
            "detox status" to "S",
            "instagram kitna bacha" to "S",
            "detox unlock" to "U",
            "youtube kholo" to "-",
            "20 minute ka timer lagao" to "-",
            "youtube pe gaana bajao" to "-"
        ).forEach { (query, expected) -> assertEquals(query, expected, describe(query)) }
    }

    @Test
    fun `counts use and lock time`() {
        val hour = 3_600_000L
        val used = DetoxRule("a", 10, 5).addUse(4 * 60_000, "d1")
        assertEquals(6 * 60_000L, used.timeLeft("d1"))
        assertEquals(10 * 60_000L, used.timeLeft("d2"))
        val locked = used.lock(1000, "d1")
        assertEquals(4 * hour, locked.lockLeft(1000 + hour))
        assertEquals(0L, locked.lockLeft(1000 + 6 * hour))
    }

    @Test
    fun `knows when missed notifications are asked for`() {
        listOf(
            "kya miss kiya maine",
            "kuch miss hua kya",
            "what did i miss",
            "notifications batao",
            "kiska message aaya",
            "koi message aaya kya"
        ).forEach { assertTrue(it, MissedText.isAskedFor(it)) }
        assertFalse(MissedText.isAskedFor("i miss you"))
    }

    @Test
    fun `bank and code notifications are private`() {
        assertTrue(MissedText.isPrivate("HDFC", "Rs 500 debited from a/c"))
        assertTrue(MissedText.isPrivate("", "123456 is your OTP"))
        assertFalse(MissedText.isPrivate("Rahul", "bhai kal milte hain"))
    }

    @Test
    fun `conversation is short and expires`() {
        var now = 1_000_000L
        val memory = ConversationMemory { now }
        repeat(8) { memory.add("q$it", "a") }
        assertEquals(6, memory.recent().size)
        now += 11 * 60_000
        assertEquals(0, memory.recent().size)
    }
}
