package com.personal.friday.telephony

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.personal.friday.FridayOverlayService
import com.personal.friday.overlay.WhisperWindow.Choice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Places calls Sir asks for. A clear match is announced and can be cancelled for a few seconds;
 * anything else is asked first. Main thread only.
 */
internal class OutgoingCalls(private val friday: FridayOverlayService) {

    private val handler = Handler(Looper.getMainLooper())
    private var countdown: Runnable? = null

    /** Returns false when [query] is not about calling someone. */
    fun tryStart(query: String, alternatives: List<String>): Boolean {
        if (CallIntent.isCallBack(query)) {
            close()
            friday.scope.launch {
                val since = System.currentTimeMillis() - CALL_BACK_MS
                val missed = withContext(Dispatchers.IO) { MissedCalls.since(friday, since) }.maxByOrNull { it.time }
                if (missed == null) friday.say("Sir, koi missed call nahi hai.") else startCountdown(Contact(missed.name, missed.number))
            }
            return true
        }
        val target = CallIntent.parse(query) ?: return false
        val others = alternatives.mapNotNull(CallIntent::parse).filter { it != target }.distinct()
        close()

        if (CallIntent.isNumber(target)) {
            // Launched so it runs after the caller has closed the card, which also stops Friday's voice.
            friday.scope.launch {
                val digits = target.filter { it.isDigit() }
                if (digits in EMERGENCY) {
                    dial(Contact(target, digits))
                } else {
                    follow(ContactMatcher.planNumber(target, others.filter(CallIntent::isNumber)), target)
                }
            }
            return true
        }
        if (!ContactBook.canRead(friday)) {
            friday.scope.launch { friday.say("Sir, pehle Friday ki Settings me phone aur contacts allow kar dijiye.") }
            return true
        }
        friday.scope.launch {
            val contacts = withContext(Dispatchers.IO) { ContactBook.load(friday) }
            follow(ContactMatcher.plan(target, others.filterNot(CallIntent::isNumber), contacts), target)
        }
        return true
    }

    /** Drops any open question or countdown. No call is placed. */
    fun close() {
        friday.question.close()
        countdown?.let(handler::removeCallbacks)
        countdown = null
        friday.whisper.closeQuestion()
    }

    private fun follow(plan: ContactMatcher.Plan, heard: String) = when (plan) {
        is ContactMatcher.Plan.Ready -> startCountdown(plan.contact)
        is ContactMatcher.Plan.Ask -> ask(plan.options)
        ContactMatcher.Plan.NotFound -> friday.say("Sir, contacts me $heard nahi mila.")
    }

    private fun startCountdown(contact: Contact) {
        friday.whisper.ask(
            "Calling ${contact.name}",
            listOf(Choice("Cancel", isMain = true) {
                close()
                friday.ttsManager.stop()
            }),
            onDismiss = ::close
        )
        friday.ttsManager.speak("${spoken(contact)} ko call laga rahi hoon.")
        countdown = Runnable {
            close()
            dial(contact)
        }.also { handler.postDelayed(it, if (CallIntent.isNumber(contact.name)) NUMBER_COUNTDOWN_MS else COUNTDOWN_MS) }
    }

    private fun ask(found: List<Contact>) {
        val labels = ContactMatcher.labels(found)
        val isSingle = found.size == 1
        val choices = found.mapIndexed { i, contact -> Choice(if (isSingle) "Haan" else labels[i], isMain = isSingle) { dial(contact) } }
        friday.question.ask(
            if (isSingle) "${labels[0]} ko call karu?" else "Kisko call karu, Sir?",
            if (isSingle) "Sir, ${spoken(found[0])} ko call karu?" else "Sir, kisko call karu? ${labels.joinToString(", ya ")}?",
            choices + Choice("Nahi", isMain = false) {}
        ) { reply ->
            when (val answer = CallAnswer.parse(reply, found)) {
                is CallAnswer.Pick -> dial(answer.contact)
                CallAnswer.No -> friday.say("Theek hai Sir, call nahi kar rahi.")
                CallAnswer.Unrelated -> return@ask false
            }
            true
        }
    }

    fun dial(contact: Contact) {
        val uri = Uri.fromParts("tel", contact.number, null)
        for (action in listOf(Intent.ACTION_CALL, Intent.ACTION_DIAL)) {
            try {
                friday.startActivity(Intent(action, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                Log.w("OutgoingCalls", "$action failed: ${e.javaClass.simpleName}")
            }
        }
        friday.say("Sir, call nahi lag payi.")
    }

    /** Numbers are read digit by digit. */
    private fun spoken(contact: Contact) =
        if (CallIntent.isNumber(contact.name)) contact.name.filter { it.isDigit() }.toList().joinToString(" ") else contact.name

    private companion object {
        const val COUNTDOWN_MS = 4000L

        /** Reading out a number takes longer than a name. */
        const val NUMBER_COUNTDOWN_MS = 8000L
        const val CALL_BACK_MS = 12 * 60 * 60 * 1000L

        /** Called at once: seconds matter here. */
        val EMERGENCY = setOf("112", "100", "101", "102", "108", "1091", "1098", "911")
    }
}
