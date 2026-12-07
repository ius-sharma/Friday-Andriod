package com.personal.friday

import com.personal.friday.telephony.CallAnswer
import com.personal.friday.telephony.CallIntent
import com.personal.friday.telephony.Contact
import com.personal.friday.telephony.ContactMatcher
import com.personal.friday.telephony.ContactMatcher.Plan
import org.junit.Assert.assertEquals
import org.junit.Test

class CallTest {

    private val book = listOf(
        "Vikram", "Shriram Traders", "Ram", "Ram Lal", "Rahul Sharma", "Rahul Verma", "Neha Didi", "Maa", "Papa",
        "Niraj Patel", "Rohan", "Rohit", "Pooja", "Aman 2", "Amandeep"
    ).mapIndexed { i, name -> Contact(name, "98000000%02d".format(i)) }

    private fun show(plan: Plan) = when (plan) {
        is Plan.Ready -> "call ${plan.contact.name}"
        is Plan.Ask -> "ask " + plan.options.joinToString(" / ") { it.name }
        Plan.NotFound -> "not found"
    }

    private fun plan(name: String, vararg others: String) = show(ContactMatcher.plan(name, others.toList(), book))

    @Test
    fun `finds whom to call`() {
        mapOf(
            "Rahul ko call lagao" to "rahul",
            "call mummy" to "mummy",
            "call mummy ko" to "mummy",
            "call kar do rahul ko" to "rahul",
            "call karna hai mummy ko" to "mummy",
            "Papa ko phone karo please" to "papa",
            "friday rahul ko call milao" to "rahul",
            "mere bhai ko call kar do" to "bhai",
            "rohit se baat karao" to "rohit",
            "call 98765 43210" to "98765 43210"
        ).forEach { (query, target) -> assertEquals(query, target, CallIntent.parse(query)) }
    }

    @Test
    fun `leaves other sentences alone`() {
        listOf(
            "call uthao", "call cut karo", "call end karo", "call mat karo", "call kaise record kare", "call log",
            "whatsapp pe call karo", "kal mummy ko call karna", "yaad dilana mummy ko call karna", "ek joke sunao"
        ).forEach { assertEquals(it, null, CallIntent.parse(it)) }
    }

    @Test
    fun `part of a word never matches`() {
        assertEquals("call Ram", plan("ram"))
        assertEquals("call Vikram", plan("vikram"))
        assertEquals("not found", plan("raj"))
        assertEquals("call Aman 2", plan("aman"))
    }

    @Test
    fun `asks when more than one person fits`() {
        assertEquals("ask Rahul Sharma / Rahul Verma", plan("rahul"))
        assertEquals("call Rahul Verma", plan("rahul verma"))
        assertEquals("ask Rohan / Rohit", plan("rohan", "rohit"))
    }

    @Test
    fun `asks when the name is only close`() {
        assertEquals("ask Niraj Patel", plan("neeraj"))
        assertEquals("ask Pooja", plan("puja"))
        assertEquals("ask Rohan", plan("kartik", "rohan"))
    }

    @Test
    fun `knows family words and titles`() {
        assertEquals("call Maa", plan("mummy"))
        assertEquals("call Papa", plan("papa"))
        assertEquals("call Neha Didi", plan("neha"))
    }

    @Test
    fun `never dials digits taken from a name`() {
        assertEquals("not found", plan("rahul 2"))
    }

    @Test
    fun `uses the preferred number, else asks`() {
        val numbers = listOf(Contact("Amit", "9111111111"), Contact("Amit", "9222222222"))
        assertEquals("ask Amit / Amit", show(ContactMatcher.plan("amit", emptyList(), numbers)))
        val preferred = listOf(numbers[0], numbers[1].copy(isPreferred = true))
        assertEquals("9222222222", (ContactMatcher.plan("amit", emptyList(), preferred) as Plan.Ready).contact.number)
        val savedTwice = listOf(Contact("Amit", "9111111111"), Contact("Amit", "+91 91111 11111"))
        assertEquals("call Amit", show(ContactMatcher.plan("amit", emptyList(), savedTwice)))
    }

    @Test
    fun `doubtful numbers are asked about`() {
        assertEquals("call 9876543210", show(ContactMatcher.planNumber("98765 43210", emptyList())))
        assertEquals("ask 98765432", show(ContactMatcher.planNumber("98765 432", emptyList())))
        assertEquals("ask 9876543210 / 9876543211", show(ContactMatcher.planNumber("98765 43210", listOf("98765 43211"))))
    }

    @Test
    fun `understands the answer to a question`() {
        val two = book.filter { it.name.startsWith("Rahul") }
        val one = two.take(1)
        fun answer(reply: String, options: List<Contact>) = when (val answer = CallAnswer.parse(reply, options)) {
            is CallAnswer.Pick -> answer.contact.name
            CallAnswer.No -> "no"
            CallAnswer.Unrelated -> "unrelated"
        }
        assertEquals("Rahul Sharma", answer("haan", one))
        assertEquals("Rahul Sharma", answer("haan kar do", one))
        assertEquals("Rahul Sharma", answer("haan rahul ko call karo", one))
        assertEquals("no", answer("nahi", one))
        assertEquals("unrelated", answer("haan papa ko call karo", one))
        assertEquals("unrelated", answer("karo papa ko call", one))
        assertEquals("unrelated", answer("harsh", one))
        assertEquals("unrelated", answer("haan", two))
        assertEquals("Rahul Verma", answer("doosra wala", two))
        assertEquals("Rahul Sharma", answer("sharma", two))
        assertEquals("Rahul Verma", answer("rahul verma ko", two))
    }
}
