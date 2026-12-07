package com.personal.friday.assistant

import com.personal.friday.FridayOverlayService
import com.personal.friday.overlay.WhisperWindow.Choice

/** Asks Sir something with buttons, then listens for a spoken answer. One question at a time. Main thread only. */
internal class VoiceQuestion(private val friday: FridayOverlayService) {

    private var onReply: ((String) -> Boolean)? = null
    private var isAnswerDue = false

    /** [onReply] returns false when the reply is about something else. The question is closed before it or a choice runs. */
    fun ask(text: String, speech: String, choices: List<Choice>, isPrivate: Boolean = false, onReply: (String) -> Boolean) {
        close()
        val closing = choices.map { choice ->
            Choice(choice.label, choice.isMain) {
                close()
                choice.onPick()
            }
        }
        friday.whisper.ask(text, closing, TIMEOUT_MS, isPrivate, onDismiss = ::close)
        this.onReply = onReply
        isAnswerDue = true
        friday.ttsManager.speak(speech)
    }

    /** Returns false when no question is open or the reply does not answer it. */
    fun tryAnswer(reply: String): Boolean {
        val handle = onReply ?: return false
        close()
        return handle(reply)
    }

    fun onFinishedSpeaking() {
        if (!isAnswerDue || friday.ttsManager.isSpeaking) return
        isAnswerDue = false
        friday.handler.postDelayed({ if (onReply != null && !friday.ttsManager.isSpeaking) friday.listen() }, 350L)
    }

    fun close() {
        if (onReply == null) return
        onReply = null
        isAnswerDue = false
        friday.whisper.closeQuestion()
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
    }
}
