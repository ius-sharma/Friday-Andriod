package com.personal.friday

import com.personal.friday.notes.DateHint
import com.personal.friday.notes.NoteIntent
import com.personal.friday.notes.NoteText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotesTest {

    private fun describe(query: String) = when (val intent = NoteIntent.parse(query)) {
        null -> "-"
        is NoteIntent.Remember -> "R:" + intent.text
        is NoteIntent.AddTask -> "T:" + intent.text + (if (intent.wantsAlert) "!" else "")
        is NoteIntent.Done -> "D" + (if (intent.sure) "!" else "") + ":" + intent.text
        is NoteIntent.Forget -> "F:" + intent.text
        NoteIntent.ForgetEverything -> "FA"
        NoteIntent.ListFacts -> "LF"
        NoteIntent.ListTasks -> "LT"
    }

    /** R remember, T task (! with alert), D done (! sure), F forget, FA forget all, LF and LT lists, - not a note. */
    @Test
    fun `understands note commands`() {
        mapOf(
            "yaad rakhna ki mera exam 15 ko hai" to "R:mera exam 15 ko hai",
            "yad rakho mummy ka birthday 20 december ko hai" to "R:mummy ka birthday 20 december ko hai",
            "remember that my locker is 42" to "R:my locker is 42",
            "mera bike number 1234 hai yaad rakhna" to "R:mera bike number 1234 hai",
            "ye baat yaad rakhna ki Rahul vegetarian hai" to "R:Rahul vegetarian hai",
            "kaam me add karo assignment submit karna" to "T:assignment submit karna",
            "add task buy milk" to "T:buy milk",
            "assignment submit karna kaam me daal do" to "T:assignment submit karna",
            "mujhe fees bharna yaad dilana" to "T:fees bharna",
            "yaad dilana ki 5 baje call karna hai" to "T:5 baje call karna hai!",
            "remind me to call mom" to "T:call mom",
            "kya kaam baaki hai" to "LT",
            "pending kaam batao" to "LT",
            "mere tasks" to "LT",
            "tumhe kya yaad hai" to "LF",
            "kya kya yaad hai" to "LF",
            "assignment wala kaam ho gaya" to "D!:assignment",
            "assignment ho gaya" to "D:assignment",
            "exam wali baat bhool jao" to "F:exam",
            "sab bhool jao" to "FA",
            "ek joke sunao" to "-",
            "youtube pe 20 minute ka detox lagao" to "-",
            "whatsapp kholo" to "-",
            "Rahul ko call lagao" to "-",
            "remember me" to "-",
            "aur batao" to "-",
            "mausam kaisa hai" to "-",
            "kaam kaise karta hai engine" to "-",
            "5 minute ka timer laga do" to "-"
        ).forEach { (query, expected) -> assertEquals(query, expected, describe(query)) }
    }

    @Test
    fun `finds dates in notes`() {
        val monday = LocalDate.of(2026, 12, 7)
        mapOf(
            "mera exam 15 ko hai" to "2026-12-15|mera exam hai",
            "bill 5 tarikh ko bharna" to "2027-01-05|bill bharna",
            "birthday 20 december ko hai" to "2026-12-20|birthday hai",
            "kal viva hai" to "2026-12-08|viva hai",
            "monday ko test" to "2026-12-07|test",
            "friday ko party" to "2026-12-11|party",
            "har monday gym" to null,
            "locker number 42" to null,
            "15 minute walk" to null,
            "january 3 ko trip" to "2027-01-03|trip",
            "31 ko rent" to "2026-12-31|rent",
            "parso lab" to "2026-12-09|lab",
            "99 ko" to null,
            "kal tak assignment submit karna" to "2026-12-08|assignment submit karna"
        ).forEach { (note, expected) ->
            assertEquals(note, expected, DateHint.find(note, monday)?.let { "${it.date}|${it.label}" })
        }
    }

    @Test
    fun `matches a task only when it is clear which one`() {
        assertEquals(0, NoteText.bestMatch("assignment", listOf("dbms assignment submit karna", "fees bharna")))
        assertEquals(null, NoteText.bestMatch("assignment", listOf("dbms assignment", "os assignment")))
        assertEquals(null, NoteText.bestMatch("usko", listOf("fees")))
    }

    @Test
    fun `spots secrets and speaks to Sir`() {
        assertTrue(NoteText.looksSecret("mera atm pin 1234"))
        assertEquals("aapka exam hai", NoteText.toSir("mera exam hai"))
    }
}
