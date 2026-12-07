package com.personal.friday

/** The last few exchanges with Gemini, so "aur batao" has something to refer to. Lives in memory only. */
internal class ConversationMemory(private val clock: () -> Long = System::currentTimeMillis) {

    class Turn(val question: String, val answer: String)

    private val turns = ArrayDeque<Turn>()
    private var lastUsed = 0L

    @Synchronized
    fun recent(): List<Turn> {
        if (clock() - lastUsed > FORGET_AFTER_MS) turns.clear()
        return turns.toList()
    }

    @Synchronized
    fun add(question: String, answer: String) {
        if (clock() - lastUsed > FORGET_AFTER_MS) turns.clear()
        turns.addLast(Turn(question, answer.take(MAX_ANSWER_CHARS)))
        while (turns.size > MAX_TURNS) turns.removeFirst()
        lastUsed = clock()
    }

    companion object {
        const val MAX_TURNS = 6
        const val FORGET_AFTER_MS = 10 * 60 * 1000L
        private const val MAX_ANSWER_CHARS = 1200
    }
}
