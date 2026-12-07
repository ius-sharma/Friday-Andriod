package com.personal.friday

import com.personal.friday.assistant.ReplyIntent
import com.personal.friday.briefing.RecapText
import com.personal.friday.briefing.ScreenTime
import com.personal.friday.briefing.ScreenTime.Event
import com.personal.friday.briefing.ScreenTime.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ReplyAndRecapTest {

    private fun describe(query: String) =
        ReplyIntent.parse(query)?.let { (it.name ?: "last") + (if (it.isGroup) " group" else "") + ": " + it.text }

    @Test
    fun `finds who and what to write`() {
        mapOf(
            "Rahul ko bol do 10 minute me aa raha hoon" to "rahul: 10 minute me aa raha hoon",
            "friday rahul sharma ko message karo ki Kal milte hain" to "rahul sharma: Kal milte hain",
            "mummy ko whatsapp message bhej do khana kha liya" to "mummy: khana kha liya",
            "papa ko main nikal gaya hoon bol do" to "papa: main nikal gaya hoon",
            "college group me bol do kal holiday hai" to "college group: kal holiday hai",
            "usko bol do main busy hoon" to "last: main busy hoon",
            "unhe bata do ki late ho jaunga" to "last: late ho jaunga",
            "reply karo haan aa raha hoon" to "last: haan aa raha hoon"
        ).forEach { (query, expected) -> assertEquals(query, expected, describe(query)) }
    }

    @Test
    fun `leaves other sentences alone`() {
        listOf(
            "mujhe bata do mausam kaisa hai", "mujhko batao kya chal raha hai", "Rahul ko call lagao", "ek joke sunao", "rahul ko birthday message likho",
            "yaad dilana ki rahul ko bol do kal aana", "papa ko bol do", "kisko bolo kya karna hai", "sabko bata do party hai", "type karo hello"
        ).forEach { assertEquals(it, null, describe(it)) }
    }

    @Test
    fun `sends only on a clear yes`() {
        listOf("haan", "haan bhej do", "ok send", "bhejo").forEach { assertEquals(it, true, ReplyIntent.confirms(it)) }
        listOf("nahi", "mat bhejo", "ruko", "cancel karo").forEach { assertEquals(it, false, ReplyIntent.confirms(it)) }
        listOf("haan par pehle naam badlo", "mausam kaisa hai", "harsh").forEach { assertEquals(it, null, ReplyIntent.confirms(it)) }
    }

    @Test
    fun `recap day ends at five in the morning`() {
        val at = LocalTime.of(22, 30)
        fun due(hour: Int, minute: Int, time: LocalTime = at) = RecapText.isDue(LocalDateTime.of(2026, 12, 8, hour, minute), time)
        assertFalse(due(22, 29))
        assertTrue(due(22, 30))
        assertTrue(due(1, 0))
        assertFalse(due(5, 0))
        assertFalse(due(23, 0, LocalTime.of(0, 30)))
        assertTrue(due(0, 45, LocalTime.of(0, 30)))
        assertEquals(LocalDate.of(2026, 12, 7), RecapText.dayOf(LocalDateTime.of(2026, 12, 8, 1, 0)))
        assertTrue(RecapText.isAskedFor("aaj ka recap do"))
        assertTrue(RecapText.isAskedFor("mera din kaisa gaya"))
        assertFalse(RecapText.isAskedFor("aaj ka din ka plan"))
    }

    @Test
    fun `words the recap`() {
        val day = RecapText.Day(200, "Instagram", 65, 42, 1, listOf("fees bharna"), listOf("Papa"), listOf("10 baje Viva"))
        assertEquals(
            "Sir, aaj ka recap. Phone 3 ghante 20 minute chala, sabse zyada Instagram, 1 ghante 5 minute. " +
                "42 reels dekhi, kal thodi kam karte hain. 1 kaam pure kiye, badhiya. 1 kaam baaki: fees bharna. " +
                "Papa ko call back karna baaki hai. Kal: 10 baje Viva. Good night, Sir.",
            RecapText.speech(day)
        )
        assertEquals("Aaj ka recap\nphone 3h 20m, 42 reels, 1 kaam pure\n1 kaam baaki, 1 call back, kal 1 cheezein", RecapText.headline(day))
    }

    @Test
    fun `adds up screen time`() {
        val events = listOf(
            Event(Kind.OPENED, "a", 0), Event(Kind.OPENED, "b", 10), Event(Kind.LEFT, "a", 11), Event(Kind.SCREEN_OFF, "", 30),
            Event(Kind.LEFT, "b", 40), Event(Kind.OPENED, "a", 50)
        )
        assertEquals(mapOf("a" to 15L, "b" to 20L), ScreenTime.perApp(events, 55))
    }
}
