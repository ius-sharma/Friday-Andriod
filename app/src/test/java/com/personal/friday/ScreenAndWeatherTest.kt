package com.personal.friday

import com.personal.friday.actions.WeatherIntent
import com.personal.friday.assistant.ScreenIntent
import com.personal.friday.assistant.TypeIntent
import com.personal.friday.privacy.ScreenPrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenAndWeatherTest {

    @Test
    fun `recognises weather questions`() {
        listOf(
            "weather kya hai",
            "mausam kaisa hai",
            "taapman kitna hai",
            "aaj barish hogi",
            "baarish ho rahi hai kya",
            "temperature kitna hai",
            "will it rain today",
            "temp kitna hai",
            "kal ka forecast"
        ).forEach { assertTrue(it, WeatherIntent.matches(it)) }
    }

    @Test
    fun `words that only look like weather are not`() {
        listOf(
            "train kab hai",
            "template banao",
            "mera brain thak gaya",
            "training plan do",
            "attempt kaise karu",
            "temple kahan hai",
            "barish wala gaana bajao",
            "phone ka temperature kitna hai",
            "climate change pe batao",
            "temperature kya hota hai",
            "rainbow me kitne rang",
            "contemporary art"
        ).forEach { assertFalse(it, WeatherIntent.matches(it)) }
    }

    @Test
    fun `private apps stay private`() {
        assertEquals("SECRET", ScreenPrivacy.classifyApp("com.phonepe.app", "PhonePe").name)
        assertEquals("SECRET", ScreenPrivacy.classifyApp("com.xyz.bob", "bob World: Bank of Baroda").name)
        assertEquals("SECRET", ScreenPrivacy.classifyApp("com.bandhan.x", "Bandhan mBank").name)
        assertEquals("PERSONAL", ScreenPrivacy.classifyApp("com.whatsapp", "WhatsApp").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.google.android.youtube", "YouTube").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.instagram.android", "Instagram").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.android.chrome", "Chrome").name)
        assertEquals("PERSONAL", ScreenPrivacy.classifyApp("com.google.android.gm", "Gmail").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.android.vending", "Google Play Store").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.leetcode", "LeetCode").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.cupid.game", "Cupid").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.spotify.music", "Spotify").name)
        assertEquals("SECRET", ScreenPrivacy.classifyApp("com.amazon.x", "Amazon Pay").name)
        assertEquals("OPEN", ScreenPrivacy.classifyApp("com.duolingo", "Duolingo").name)
    }

    @Test
    fun `private pages inside open apps stay private`() {
        assertEquals("SECRET", ScreenPrivacy.classifyNode("com.android.chrome:id/url_bar", "netbanking.hdfcbank.com").name)
        assertEquals("PERSONAL", ScreenPrivacy.classifyNode("com.android.chrome:id/url_bar", "web.whatsapp.com").name)
        assertEquals("OPEN", ScreenPrivacy.classifyNode("com.android.chrome:id/url_bar", "github.com").name)
        assertEquals("SECRET", ScreenPrivacy.classifyNode("", "Enter UPI PIN").name)
        assertEquals("SECRET", ScreenPrivacy.classifyNode("", "Enter OTP").name)
        assertEquals("PERSONAL", ScreenPrivacy.classifyNode("com.instagram.android:id/direct_thread_header", "").name)
        assertEquals("OPEN", ScreenPrivacy.classifyNode("", "river bank pics").name)
    }

    @Test
    fun `knows when the screen is needed`() {
        assertTrue(ScreenIntent.matches("ye kya hai"))
        assertTrue(ScreenIntent.needsScreen("screen par kya hai"))
        assertFalse(ScreenIntent.needsScreen("ye kya hai"))
        assertFalse(ScreenIntent.matches("ek joke sunao"))
    }

    @Test
    fun `finds the text to type`() {
        assertEquals("kal milte hain", TypeIntent.parse("friday type karo kal milte hain"))
        assertEquals(null, TypeIntent.parse("ek joke sunao"))
    }
}
