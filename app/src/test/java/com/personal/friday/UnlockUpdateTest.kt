package com.personal.friday

import com.personal.friday.notifications.UnlockUpdate
import com.personal.friday.notifications.UnlockUpdate.Chat
import com.personal.friday.notifications.UnlockUpdate.Missed
import com.personal.friday.telephony.CallIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockUpdateTest {

    private val minute = 60_000L
    private val group = Chat("g", "College", isGroup = true, text = "Amit, kal holiday hai", time = 3)
    private val rahul = Chat("r", "Rahul", isGroup = false, text = "kal aa rahe ho kya?", time = 1)
    private val papa = Chat("p", "Papa", isGroup = false, text = "call karo", time = 2, isVip = true)
    private val papaCall = Missed("Papa", "9800000000", count = 2, time = 1)

    private fun names(chats: List<Chat>, away: Long, sinceLast: Long = 60 * minute, missedCall: Boolean = false) =
        UnlockUpdate.pick(chats, missedCall, away, sinceLast).map { it.name }

    @Test
    fun `stays quiet when little happened`() {
        assertEquals(emptyList<String>(), names(emptyList(), 100 * minute))
        assertEquals(emptyList<String>(), names(listOf(rahul), 1 * minute))
        assertEquals(emptyList<String>(), names(listOf(group), 20 * minute))
        assertEquals(emptyList<String>(), names(listOf(rahul), 6 * minute, sinceLast = 2 * minute))
    }

    @Test
    fun `speaks up for what matters, most important first`() {
        assertEquals(listOf("Rahul", "College"), names(listOf(group, rahul), 6 * minute))
        assertEquals(listOf("College"), names(listOf(group), 61 * minute))
        assertEquals(listOf("Papa", "Rahul", "College"), names(listOf(group, rahul, papa), 0, sinceLast = 0))
        assertEquals(listOf("Rahul"), names(listOf(rahul), 0, sinceLast = 0, missedCall = true))
    }

    @Test
    fun `words the update`() {
        assertEquals("Papa ke 2 call miss hue\nRahul: kal aa rahe ho kya?\nCollege: Amit, kal holiday hai", UnlockUpdate.whisper(listOf(papaCall), listOf(rahul, group)))
        assertEquals("Papa: call karo\nRahul: kal aa rahe ho kya?\n1 aur", UnlockUpdate.whisper(emptyList(), listOf(papa, rahul, group)))
        assertEquals("Sir, Papa ka call miss hua.", UnlockUpdate.speech(listOf(papaCall), emptyList()))
        assertEquals("Sir, Papa ne likha, call karo. Rahul ka bhi message hai.", UnlockUpdate.speech(emptyList(), listOf(papa, rahul)))
        assertEquals("dekho link", UnlockUpdate.short("dekho\nhttps://a.b/c?d=1"))
    }

    @Test
    fun `knows people from companies`() {
        listOf("JX-HDFCBK", "VM-AIRTEL-S", "56161").forEach { assertTrue(it, UnlockUpdate.isCompany(it)) }
        listOf("Rahul", "Rahul Sharma", "Papa", "+91 98765 43210", "Aman 2").forEach { assertFalse(it, UnlockUpdate.isCompany(it)) }
        assertEquals("Papa", UnlockUpdate.cleanName("Papa (3 messages)"))
        assertTrue(UnlockUpdate.sameName("Papa ❤️", "papa"))
        assertTrue(UnlockUpdate.sameName("माँ", "माँ"))
        assertFalse(UnlockUpdate.sameName("मा", "मी"))
        assertFalse(UnlockUpdate.sameName("❤️", "🔥"))
    }

    @Test
    fun `understands call back`() {
        listOf("call back karo", "callback", "wapas call karo", "usko call back kar do", "friday call back").forEach {
            assertTrue(it, CallIntent.isCallBack(it))
        }
        listOf("call rahul", "wapas aao").forEach { assertFalse(it, CallIntent.isCallBack(it)) }
    }
}
