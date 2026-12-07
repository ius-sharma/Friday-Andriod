package com.personal.friday.telephony

/**
 * [isPreferred] marks the number to use when one person has several.
 * [latinName] is what spoken names are compared with.
 */
data class Contact(val name: String, val number: String, val isPreferred: Boolean = false, val latinName: String = name)

/**
 * Picks whom to call from a spoken name. A name only matches whole words, so "Ram" never reaches
 * "Vikram", and anything uncertain comes back as a question instead of a call.
 */
internal object ContactMatcher {

    sealed class Plan {
        class Ready(val contact: Contact) : Plan()
        class Ask(val options: List<Contact>) : Plan()
        object NotFound : Plan()
    }

    private enum class Fit { SIMILAR, SOUNDS_SAME, HAS_WORDS, SAME_NAME }

    private const val MAX_OPTIONS = 4
    private val TITLES = setOf("ji", "bhai", "bhaiya", "bro", "sir", "mam", "maam", "madam", "didi", "uncle", "aunty", "aunt", "anna")
    private val FAMILY = listOf(
        setOf("mummy", "mumma", "mom", "mum", "mommy", "maa", "ma", "amma"),
        setOf("papa", "pappa", "dad", "daddy", "pitaji", "baba")
    )

    /** [otherHearings] are the recognizer's other guesses for the same words. */
    fun plan(name: String, otherHearings: List<String>, contacts: List<Contact>): Plan {
        val people = onePerPerson(contacts)
        val (fit, matches) = best(name, people) ?: (null to emptyList())
        val others = otherHearings
            .mapNotNull { best(it, people)?.takeIf { (f, _) -> f >= Fit.HAS_WORDS }?.second }
            .flatten()
        val options = (matches + others).distinctBy { digits(it.number) }
        return when {
            options.isEmpty() -> Plan.NotFound
            options.size == 1 && fit != null && fit >= Fit.HAS_WORDS -> Plan.Ready(options[0])
            else -> Plan.Ask(options.take(MAX_OPTIONS))
        }
    }

    fun planNumber(number: String, otherHearings: List<String>): Plan {
        val numbers = (listOf(number) + otherHearings).map(::dialable).distinct()
        val isUsualLength = digits(numbers[0]).length.let { it in 3..6 || it in 10..13 }
        return if (numbers.size == 1 && isUsualLength) {
            Plan.Ready(Contact(numbers[0], numbers[0]))
        } else {
            Plan.Ask(numbers.take(MAX_OPTIONS).map { Contact(it, it) })
        }
    }

    /** Two people can share a name; the last digits tell them apart. */
    fun labels(people: List<Contact>) = people.map { person ->
        if (people.count { it.name == person.name } > 1) "${person.name}, ${person.number.takeLast(4)}" else person.name
    }

    private fun best(name: String, people: List<Contact>): Pair<Fit, List<Contact>>? {
        val fits = people.mapNotNull { person -> fit(name, person.latinName)?.let { it to person } }
        val top = fits.maxOfOrNull { it.first } ?: return null
        return top to fits.filter { it.first == top }.map { it.second }
    }

    private fun fit(spoken: String, saved: String): Fit? {
        val said = words(spoken)
        val has = words(saved)
        if (said.isEmpty() || has.isEmpty()) return null
        if (said == has) return Fit.SAME_NAME
        val wanted = said.filter { it !in TITLES }.ifEmpty { said }
        return wanted.map { word -> has.mapNotNull { wordFit(word, it) }.maxOrNull() ?: return null }.minOrNull()
    }

    private fun wordFit(a: String, b: String): Fit? {
        if (a == b || FAMILY.any { a in it && b in it }) return Fit.HAS_WORDS
        if (a.any { it.isDigit() } || b.any { it.isDigit() }) return null
        val soundA = sound(a)
        val soundB = sound(b)
        if (soundA == soundB) return Fit.SOUNDS_SAME
        val allowed = when (minOf(soundA.length, soundB.length)) {
            in 0..3 -> 0
            in 4..6 -> 1
            else -> 2
        }
        return Fit.SIMILAR.takeIf { allowed > 0 && soundA[0] == soundB[0] && distance(soundA, soundB) <= allowed }
    }

    /** Hindi names have many spellings: Neeraj and Niraj, Pooja and Puja, Vivek and Wiwek. */
    private fun sound(word: String): String = word
        .replace("ph", "f").replace("aa", "a").replace("ee", "i").replace("oo", "u").replace("ck", "k")
        .replace(Regex("(?<=[bcdgjkst])h"), "").replace('w', 'v').replace('z', 'j').replace('q', 'k').replace('y', 'i')
        .replace(Regex("(.)\\1+"), "$1")
        .let { if (it.length > 3) it.trimEnd('h').removeSuffix("a") else it }

    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val swap = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, swap)
            }
            previous = current
        }
        return previous[b.length]
    }

    /** The same number may be saved in several accounts, and one name may hold several numbers. */
    private fun onePerPerson(contacts: List<Contact>): List<Contact> {
        val numbers = contacts.distinctBy { it.name to digits(it.number) }
        return numbers.groupBy { it.name }.values.flatMap { same ->
            same.filter { it.isPreferred }.ifEmpty { same }
        }
    }

    private fun words(name: String) = name.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

    private fun digits(number: String) = number.filter { it.isDigit() }.takeLast(10)

    private fun dialable(number: String) = number.filter { it.isDigit() || it == '+' }
}
