package com.personal.friday

import com.personal.friday.college.CollegeIntent
import com.personal.friday.college.Timetable
import com.personal.friday.expenses.ExpenseQuery
import com.personal.friday.expenses.ExpenseSms
import com.personal.friday.expenses.ExpenseSms.Sms
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CollegeAndExpensesTest {

    private fun read(body: String, sender: String = "JD-SBIUPI-S") =
        ExpenseSms.parse(Sms(sender, body, 0))?.let { "${it.amount} ${it.payee} ${it.category}" }

    @Test
    fun `reads payments from bank SMS`() {
        assertEquals("120.0 SWIGGY FOOD", read("Dear UPI user A/C X1234 debited by 120.0 on date 05Dec26 trf to SWIGGY Refno 634012345678. If not u? call 1800111109. -SBI"))
        assertEquals("250.0 ZOMATO FOOD", read("Rs.250.00 spent on HDFC Bank Card x1234 at ZOMATO on 2026-12-05. Avl bal: Rs.9,000.00"))
        assertEquals("1500.5 RAHUL SHARMA OTHER", read("ICICI Bank Acct XX123 debited for Rs 1,500.50 on 05-Dec-26; RAHUL SHARMA credited. UPI:634012345678."))
        assertEquals("50.0 uber TRAVEL", read("Sent Rs.50.00 from Kotak Bank AC X1234 to uber@axisbank on 05-12-26.UPI Ref 634012345679."))
        assertEquals("2000.0 null CASH", read("Rs 2000 withdrawn from A/c XX1234 on 05Dec. Avl Bal Rs 5000"))
        assertEquals("80.0 RAJ TEA STALL FOOD", read("Sent Rs.80.00 From HDFC Bank A/C *1234 To RAJ TEA STALL On 05/12/26 Ref 634012345670"))
    }

    @Test
    fun `ignores everything that is not a payment`() {
        listOf(
            "Rs 500 credited to your A/c XX1234", "123456 is OTP for Rs 500 debited from card", "Rs 499 will be debited from your A/c on 10 Dec",
            "Your UPI payment of Rs 50 failed. Amount debited from a/c will be reversed", "Flat Rs 200 cashback offer on your card, spent more"
        ).forEach { assertEquals(it, null, read(it)) }
        assertEquals(null, read("Rs 500 debited from a/c", sender = "+919876543210"))
    }

    @Test
    fun `counts one payment once`() {
        fun total(vararg sms: Sms) = ExpenseSms.all(sms.toList()).sumOf { it.amount }
        val bank = "A/C X1 debited by 100.0 trf to RAVI Refno 634012345678"
        assertEquals(100.0, total(Sms("JD-SBIUPI", bank, 0), Sms("VM-PAYTM", "Paid Rs.100 to RAVI from your bank a/c", 60_000)), 0.0)
        assertEquals(200.0, total(Sms("JD-SBIUPI", bank, 0), Sms("JD-SBIUPI", bank.replace("678", "679"), 60_000)), 0.0)
    }

    private fun assertEquals(expected: Double, actual: Double, delta: Double) = org.junit.Assert.assertTrue("$expected $actual", Math.abs(expected - actual) <= delta)

    @Test
    fun `answers spending questions`() {
        val monday = LocalDate.of(2026, 12, 7)
        val wednesday = monday.plusDays(2)
        fun span(query: String) = ExpenseQuery.parse(query, wednesday)?.let { "${it.from} ${it.until}" }
        assertEquals("2026-12-07 2026-12-10", span("is hafte kitna kharcha hua"))
        assertEquals("2026-11-01 2026-12-01", span("pichhle mahine ka kharcha batao"))
        assertEquals("2026-12-09 2026-12-10", span("aaj kitna kharch hua"))
        listOf("kharcha kaise kam kare", "ek expense tracker app ka idea do", "ek joke sunao").forEach { assertEquals(it, null, span(it)) }

        val spends = ExpenseSms.all(
            listOf(
                Sms("JD-SBIUPI", "A/C X1 debited by 600.0 trf to SWIGGY Refno 634012345678", 0),
                Sms("JD-SBIUPI", "A/C X1 debited by 1000.0 trf to RAVI Refno 634012345679", 1)
            )
        )
        assertEquals(
            "Sir, is hafte 1,600 rupaye kharch hue, 600 khane pe. Sabse bada 1,000, RAVI ko.",
            ExpenseQuery.parse("is hafte ka kharcha", wednesday)!!.speech(spends)
        )
        assertEquals("Sir, is hafte 600 rupaye kharch hue khane pe.", ExpenseQuery.parse("is hafte khane pe kitna kharch", wednesday)!!.speech(spends))
    }

    @Test
    fun `follows the timetable`() {
        val parsed = Timetable.parse("Mon 9:00-10:00 DBMS, Lab 3\nMonday 10 to 11 Maths\nTue 1:30-3:00 AI\n\nkuch bhi\nWed 5-4 Ulta")
        assertEquals(listOf("kuch bhi", "Wed 5-4 Ulta"), parsed.badLines)
        val table = parsed.timetable
        val monday = LocalDateTime.of(2026, 12, 7, 9, 30)
        assertEquals("DBMS, Lab 3", table.current(monday, null)?.lecture?.name)
        assertEquals("Maths", table.next(monday, null)?.lecture?.name)
        assertEquals("2026-12-07T09:50", table.nextMoment(monday, null).toString())
        assertEquals("2026-12-08T13:30", table.next(monday.withHour(12), null)?.start.toString())
        assertEquals(null, table.current(monday, monday.toLocalDate()))
        assertEquals("AI", table.next(monday, monday.toLocalDate())?.lecture?.name)
    }

    @Test
    fun `understands college questions`() {
        mapOf(
            "agla lecture kya hai" to CollegeIntent.NEXT, "next class kab hai" to CollegeIntent.NEXT, "aaj ke lecture batao" to CollegeIntent.TODAY,
            "kal kitne lecture hain" to CollegeIntent.TOMORROW, "aaj college nahi hai" to CollegeIntent.DAY_OFF, "aaj chutti hai" to CollegeIntent.DAY_OFF,
            "aaj college hai" to CollegeIntent.DAY_ON, "java me class kya hoti hai" to null, "lecture ke notes batao" to null, "ek joke sunao" to null
        ).forEach { (query, expected) -> assertEquals(query, expected, CollegeIntent.parse(query)) }
    }
}
