package com.personal.friday.expenses

import com.personal.friday.expenses.ExpenseSms.Category
import com.personal.friday.expenses.ExpenseSms.Spend
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** "Is hafte kitna kharcha hua?": a time span, and maybe one kind of spending. */
internal class ExpenseQuery private constructor(val from: LocalDate, val until: LocalDate, private val label: String, private val category: Category?) {

    fun speech(all: List<Spend>): String {
        val spends = if (category == null) all else all.filter { it.category == category }
        if (spends.isEmpty()) return "Sir, $label ${category?.label?.plus(" ").orEmpty()}bank ke SMS me koi kharcha nahi dikha."
        val total = spends.sumOf { it.amount }
        val biggest = spends.maxByOrNull { it.amount }!!
        val parts = if (category != null) "" else spends.filter { it.category != Category.OTHER }.groupBy { it.category }
            .mapValues { (_, list) -> list.sumOf { it.amount } }.entries.sortedByDescending { it.value }.take(2)
            .joinToString("") { (kind, sum) -> ", ${money(sum)} ${kind.label}" }
        val top = if (spends.size < 2) "" else " Sabse bada ${money(biggest.amount)}${biggest.payee?.let { ", $it ko" }.orEmpty()}."
        return "Sir, $label ${money(total)} rupaye kharch hue${category?.let { " ${it.label}" }.orEmpty()}$parts.$top"
    }

    fun whisper(all: List<Spend>): String {
        val spends = if (category == null) all else all.filter { it.category == category }
        return "₹${money(spends.sumOf { it.amount })} $label, ${spends.size} payments"
    }

    companion object {
        private val ASKED = Regex("\\b(?:kharcha|kharche|kharch|kharcho|spend|spent|expenses?)\\b")
        private val QUESTION = Regex("\\b(?:kitna|kitne|kitni|batao|bata|dikhao|total|how much|ka|ke)\\b|^(?:mera\\s+)?kharcha$")
        private val NOT_ASKED = Regex("\\b(?:kaise|kam karne|tips|bachaye|bachau|add|app|tracker|kyu|kyun)\\b")

        fun parse(query: String, today: LocalDate): ExpenseQuery? {
            val q = query.lowercase().trim()
            if (!ASKED.containsMatchIn(q) || !QUESTION.containsMatchIn(q) || NOT_ASKED.containsMatchIn(q)) return null
            val category = when {
                Regex("\\b(?:khane|khana|food|swiggy|zomato)\\b").containsMatchIn(q) -> Category.FOOD
                Regex("\\b(?:travel|petrol|uber|ola|ghumne)\\b").containsMatchIn(q) -> Category.TRAVEL
                Regex("\\bshopping\\b").containsMatchIn(q) -> Category.SHOPPING
                Regex("\\b(?:recharge|bills?)\\b").containsMatchIn(q) -> Category.BILLS
                else -> null
            }
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val month = today.withDayOfMonth(1)
            val isLast = Regex("\\b(?:pichhle|pichle|last)\\b").containsMatchIn(q)
            return when {
                Regex("\\b(?:hafte|hafta|week|weekly)\\b").containsMatchIn(q) ->
                    if (isLast) ExpenseQuery(monday.minusWeeks(1), monday, "pichhle hafte", category)
                    else ExpenseQuery(monday, today.plusDays(1), "is hafte", category)
                Regex("\\b(?:mahine|mahina|month|monthly)\\b").containsMatchIn(q) ->
                    if (isLast) ExpenseQuery(month.minusMonths(1), month, "pichhle mahine", category)
                    else ExpenseQuery(month, today.plusDays(1), "is mahine", category)
                Regex("\\b(?:kal|yesterday)\\b").containsMatchIn(q) -> ExpenseQuery(today.minusDays(1), today, "kal", category)
                else -> today(today, category)
            }
        }

        fun today(today: LocalDate, category: Category? = null) = ExpenseQuery(today, today.plusDays(1), "aaj", category)

        fun money(amount: Double): String = String.format(Locale("en", "IN"), "%,d", Math.round(amount))
    }
}
