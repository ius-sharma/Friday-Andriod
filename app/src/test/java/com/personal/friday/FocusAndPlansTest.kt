package com.personal.friday

import com.personal.friday.assistant.ReplyIntent
import com.personal.friday.focus.FocusIntent
import com.personal.friday.notes.TimeHint
import com.personal.friday.notifications.PlanSpotter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class FocusAndPlansTest {

    private val now = LocalDateTime.of(2026, 12, 7, 15, 0)

    private fun focus(query: String) = when (val intent = FocusIntent.parse(query)) {
        null -> "-"
        is FocusIntent.Start -> "${intent.minutes}"
        FocusIntent.Stop -> "stop"
        FocusIntent.Status -> "status"
    }

    @Test
    fun `understands focus commands`() {
        mapOf(
            "2 ghante padhna hai" to "120", "friday mujhe do ghante padhna hai" to "120", "45 minute focus mode" to "45",
            "1 ghanta 30 minute focus karna hai" to "90", "aadha ghanta focus" to "30", "dedh ghante padhai karni hai" to "90",
            "1.5 hours study" to "90", "focus mode on karo" to "60", "focus mode" to "60", "3 ghante kaam karna hai" to "180",
            "focus mode band karo" to "stop", "focus kitna bacha hai" to "status"
        ).forEach { (query, expected) -> assertEquals(query, expected, focus(query)) }
        listOf(
            "kal 2 ghante padhna hai", "2 ghante baad padhna hai yaad dilana", "20 minute ka timer lagao", "youtube pe 20 minute ka detox lagao",
            "mujhe padhna hai", "focus kaise badhaye", "2 ghante kaam kiya", "2 minute focus"
        ).forEach { assertEquals(it, "-", focus(it)) }
    }

    @Test
    fun `finds the moment`() {
        fun at(text: String, rollOver: Boolean = true) = TimeHint.find(text, now, rollOver)?.toString()
        assertEquals("2026-12-08T17:00", at("kal 5 baje milte hain"))
        assertEquals("2026-12-08T09:00", at("kal subah 9 baje"))
        assertEquals("2026-12-08T17:30", at("kal saadhe paanch baje"))
        assertEquals("2026-12-07T15:10", at("10 minute baad call karna"))
        assertEquals("2026-12-07T21:15", at("raat 9:15 baje"))
        assertEquals("2026-12-08T01:00", at("raat 1 baje"))
        assertEquals("2026-12-07T22:00", at("10 baje call karna hai"))
        assertEquals("2026-12-08T09:00", at("subah 9 baje uthna"))
        assertEquals(null, at("subah 9 baje", rollOver = false))
        assertEquals("2026-12-08T16:30", at("meeting tomorrow at 4:30"))
        assertEquals(null, at("kal milte hain"))
        assertEquals("kal shaam 5 baje", TimeHint.describe(LocalDateTime.of(2026, 12, 8, 17, 0), now.toLocalDate()))
    }

    @Test
    fun `spots plans in messages`() {
        fun plan(text: String) = PlanSpotter.find(text, now)?.let { (it.at ?: it.date).toString() }
        assertEquals("2026-12-08T17:00", plan("bhai kal 5 baje milte hain"))
        assertEquals("2026-12-15", plan("15 ko exam hai"))
        assertEquals("2026-12-07T18:00", plan("6 baje aa jana"))
        listOf("kal 5 baje milte hain kya?", "kal maza aaya", "5 baje tak free hu", "kal exam tha", "kal nahi milna", "haan theek hai").forEach {
            assertEquals(it, null, plan(it))
        }
        assertEquals("2026-12-07T17:30", PlanSpotter.alertTime(now.withHour(18), now).toString())
        assertEquals("2026-12-07T15:01", PlanSpotter.alertTime(now.plusMinutes(10), now).toString())
    }

    @Test
    fun `sends dictated words but not things`() {
        fun reply(query: String) = ReplyIntent.parse(query)?.let { "${it.name}: ${it.text}" }
        assertEquals("adarsh: hii", reply("Adarsh ko hii bhej to"))
        assertEquals("adarsh: hi", reply("adarsh ko hi bhej do"))
        assertEquals("adarsh: kal aana", reply("adarsh ko bhejo kal aana"))
        assertEquals("null: hii", reply("usko hii bhej do"))
        assertEquals("adarsh: good night", reply("adarsh ko good night message karo"))
        listOf("rahul ko photo bhej do", "rahul ko 500 bhej do", "rahul ko 500 rupaye bhejo", "rahul ko birthday message bhej do", "rahul ko message bhej do").forEach {
            assertEquals(it, null, reply(it))
        }
    }
}
