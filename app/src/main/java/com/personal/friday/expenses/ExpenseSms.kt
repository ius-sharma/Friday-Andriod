package com.personal.friday.expenses

/** Reads a payment out of a bank SMS. No Android code and no Gemini. */
internal object ExpenseSms {

    class Sms(val sender: String, val body: String, val time: Long)

    /** [payee] is null when the bank does not say. */
    class Spend(val amount: Double, val payee: String?, val category: Category, val time: Long, val ref: String?)

    enum class Category(val label: String, words: String) {
        FOOD("khane pe", "swiggy|zomato|domino|pizza|kfc|mcdonald|burger|cafe|coffee|chai|tea|restaurant|hotel|food|bakery|dhaba|blinkit|zepto|instamart|grocer|kirana|dairy|juice|canteen|eatery"),
        TRAVEL("travel pe", "uber|ola|rapido|irctc|redbus|metro|petrol|fuel|hpcl|bpcl|iocl|indian ?oil|toll|fastag|makemytrip|railway|gsrtc"),
        SHOPPING("shopping pe", "amazon|flipkart|myntra|meesho|ajio|nykaa|croma|decathlon|d ?mart|reliance ?(?:trends|digital|retail)|store|mart"),
        BILLS("recharge aur bills pe", "jio|airtel|vodafone|\\bvi\\b|bsnl|recharge|electric|torrent|broadband|netflix|spotify|hotstar|prime|google ?play|youtube|insurance"),
        CASH("cash nikala", "\\batm\\b|withdrawn|cash"),
        OTHER("baaki jagah", "(?!)");

        val words = regex(words)
    }

    private const val AMOUNT = "(?:rs\\.?|inr|₹)\\s*([\\d,]+(?:\\.\\d{1,2})?)"
    private const val DEBIT = "(?:debited|spent|paid|sent|withdrawn|deducted|purchase)"

    private val COMPANY = Regex("^[A-Z]{2}-[A-Z0-9]{3,9}(?:-[A-Z])?$", RegexOption.IGNORE_CASE)
    private val BANK = regex("\\b(?:a/c|ac|acct|account|card|upi|bank|wallet|atm)\\b")
    private val IS_DEBIT = regex("\\b$DEBIT\\b")
    private val NOT_SPENT = regex(
        "\\botp\\b|will be (?:auto ?)?debited|to be debited|\\brequest(?:ed|ing)?\\b|\\b(?:failed|declined|reversed|refund(?:ed)?|unsuccessful|due|offer|cashback|eligible|pre-?approved)\\b"
    )
    private val AMOUNT_AFTER = regex("\\b$DEBIT\\b(?:\\s+(?:by|for|with|of))?\\s*(?:rs\\.?|inr|₹)?\\s*([\\d,]+(?:\\.\\d{1,2})?)\\b")
    private val AMOUNT_BEFORE = regex("$AMOUNT\\s*(?:\\w+\\s+){0,3}?$DEBIT\\b")
    private val ANY_AMOUNT = regex("(?<!bal )(?<!bal:)(?<!balance )$AMOUNT")
    private const val PAYEE_END = "(?=\\s+(?:on|ref|refno|upi|via|from|avl|avbl|dt|date|not|if|for|thru|using|bal)\\b|\\s*[;,(/]|\\.\\s|\\.?$|\\s+\\d{2}[-/])"
    private val PAYEE = listOf(
        regex(";\\s*([a-z][^;.]{1,39}?)\\s+credited"),
        regex("\\b(?:trf to|transferred to|paid to|sent to|to vpa|towards|at|to)\\s+(?!your\\b|a/c\\b|know\\b|block\\b|report\\b|\\d)([a-z0-9][^;,(/]{1,39}?)$PAYEE_END")
    )
    private val REF = regex("\\b(?:ref(?:no|erence)?|utr|rrn|upi)\\b[\\s.:#-]*(?:no\\.?\\s*)?(\\d{9,})")
    private const val SAME_PAYMENT_MS = 3 * 60_000L

    fun parse(sms: Sms): Spend? {
        val body = sms.body.replace(Regex("\\s+"), " ").trim()
        if (!COMPANY.matches(sms.sender.trim())) return null
        if (!IS_DEBIT.containsMatchIn(body) || !BANK.containsMatchIn(body) || NOT_SPENT.containsMatchIn(body)) return null
        val amount = listOf(AMOUNT_BEFORE, AMOUNT_AFTER, ANY_AMOUNT).firstNotNullOfOrNull { pattern ->
            pattern.find(body)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()?.takeIf { it > 0 }
        } ?: return null
        val payee = PAYEE.firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1)?.trim() }
        val category = Category.values().firstOrNull { it.words.containsMatchIn(payee ?: body) } ?: Category.OTHER
        return Spend(amount, payee?.substringBefore('@'), category, sms.time, REF.find(body)?.groupValues?.get(1))
    }

    /** The bank and the payment app may both report one payment. */
    fun all(messages: List<Sms>): List<Spend> {
        val kept = mutableListOf<Spend>()
        messages.mapNotNull(::parse).sortedBy { it.time }.forEach { spend ->
            val isRepeat = kept.any { other ->
                if (spend.ref != null && other.ref != null) spend.ref == other.ref
                else spend.amount == other.amount && spend.time - other.time < SAME_PAYMENT_MS
            }
            if (!isRepeat) kept.add(spend)
        }
        return kept
    }

    private fun regex(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
}
