package com.personal.friday

import com.personal.friday.chat.ChatIntent
import com.personal.friday.chat.ChatRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTest {

    private fun describe(query: String) = when (val intent = ChatIntent.parse(query)) {
        null -> "-"
        ChatIntent.Stop -> "stop"
        is ChatIntent.Start -> (intent.name ?: "last") + (intent.topic?.let { ": $it" } ?: "")
    }

    @Test
    fun `understands who to chat with`() {
        mapOf(
            "Rahul se tum baat kar lo" to "rahul",
            "friday rahul sharma se mere behalf pe baat karo" to "rahul sharma",
            "mere behalf pe rahul se chat kar lo" to "rahul",
            "usse tum baat kar lo" to "last",
            "mere behalf pe baat kar lo" to "last",
            "rahul se baat kar lo aur bol do ki main gym me hu" to "rahul: main gym me hu",
            "chat band karo" to "stop"
        ).forEach { (query, expected) -> assertEquals(query, expected, describe(query)) }
        listOf("mujh se baat karo", "mujhse baat karo", "rahul se baat karao", "tum baat kar lo", "rahul ko bol do hi", "kisi se baat karna hai").forEach {
            assertEquals(it, "-", describe(it))
        }
    }

    @Test
    fun `always says who is writing`() {
        listOf(ChatRules.intro(null, true), ChatRules.intro(null, false), ChatRules.intro("main gym me hu", true), ChatRules.AFTER_CALL).forEach {
            assertTrue(it, it.contains("Ayush ki AI assistant"))
        }
    }

    @Test
    fun `serious things go to Sir`() {
        listOf("bhai 500 rupaye bhej de", "OTP bata", "apna address bhejo", "accident ho gaya", "gpay kar de").forEach {
            assertTrue(it, ChatRules.needsSir(it))
        }
        listOf("kal aa rahe ho kya", "kahan ho", "pata nahi yaar", "assignment bhej dena").forEach { assertFalse(it, ChatRules.needsSir(it)) }
    }

    @Test
    fun `sends only clean answers`() {
        fun decide(answer: String) = ChatRules.decide(answer)?.let { if (it.needsSir) "sir" else it.text }
        val text = "Theek hai, main Ayush ko bata dungi."
        listOf("REPLY: $text", "**REPLY:** $text", "Sure!\nreply: \"$text\"", "`REPLY: $text`").forEach { assertEquals(it, text, decide(it)) }
        assertEquals("sir", decide("SIR: money"))
        listOf("", "Haan main Ayush hoon", "REPLY:", "REPLY: Ayush pakka kal milega", "REPLY: call 9876543210", "REPLY: dekho https://x.y").forEach {
            assertEquals(it, null, decide(it))
        }
        assertFalse(ChatRules.needsSir(ChatRules.FALLBACK))
    }
}
