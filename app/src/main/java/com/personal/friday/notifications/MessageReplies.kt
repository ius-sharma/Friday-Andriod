package com.personal.friday.notifications

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telephony.PhoneNumberUtils
import android.util.Log
import com.personal.friday.FridayOverlayService
import com.personal.friday.actions.WhatsApp
import com.personal.friday.actions.WhatsAppSender
import com.personal.friday.assistant.ReplyIntent
import com.personal.friday.notes.NoteCommands
import com.personal.friday.overlay.WhisperWindow.Choice
import com.personal.friday.telephony.CallAnswer
import com.personal.friday.telephony.Contact
import com.personal.friday.telephony.ContactBook
import com.personal.friday.telephony.ContactMatcher
import com.personal.friday.telephony.ContactMatcher.Plan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Sends the message Sir dictates, after he says yes. With an unread chat it answers through the notification.
 * Without one it opens the chat in WhatsApp and presses send there. Main thread only.
 */
internal class MessageReplies(private val friday: FridayOverlayService) {

    /** Someone to write to. [chat] and [action] are null when there is no unread chat to answer. */
    class Target(val contact: Contact, val chat: UnlockUpdate.Chat? = null, val action: Notification.Action? = null)

    /** Returns false when [query] is not a message for someone. */
    fun tryStart(query: String, alternatives: List<String>): Boolean {
        val intent = ReplyIntent.parse(query) ?: return false
        start(intent, alternatives.mapNotNull { ReplyIntent.parse(it)?.name }.filter { it != intent.name }.distinct())
        return true
    }

    fun start(intent: ReplyIntent, otherNames: List<String> = emptyList()) =
        pick(intent, otherNames, "Kisko bheju, Sir?") { confirm(it, intent.text) }

    /** Finds whom Sir means, asking [question] when several people fit. */
    fun pick(intent: ReplyIntent, otherNames: List<String>, question: String, onPicked: (Target) -> Unit) {
        friday.outgoingCalls.close()
        // Launched so it runs after the card is closed, which also stops Friday's voice.
        friday.scope.launch {
            if (NoteCommands.isLocked(friday)) {
                friday.say("Sir, pehle phone unlock kijiye.")
                return@launch
            }
            val (chats, contacts) = withContext(Dispatchers.IO) {
                val chats = FridayNotificationListener.instance?.let { listener ->
                    listener.chats().mapNotNull { chat -> listener.replyAction(chat.key)?.let { chat to it } }
                }
                chats.orEmpty() to if (ContactBook.canRead(friday)) ContactBook.load(friday) else emptyList()
            }
            val targets = find(intent, otherNames, chats, contacts)
            when {
                targets.isEmpty() && intent.name == null -> friday.say("Sir, kaun? Naam ke saath boliye.")
                targets.isEmpty() -> friday.say("Sir, ${intent.name} nahi mila.")
                targets.size == 1 -> onPicked(targets[0])
                else -> choose(targets, question, onPicked)
            }
        }
    }

    private fun find(
        intent: ReplyIntent, otherNames: List<String>, chats: List<Pair<UnlockUpdate.Chat, Notification.Action>>, contacts: List<Contact>
    ): List<Target> {
        // The matcher tells people apart by number, so every chat gets its own.
        val open = chats.mapIndexed { i, (chat, action) -> chat to Target(Contact(chat.name, "%010d".format(i)), chat, action) }
        val name = intent.name
        if (name == null) {
            val last = open.find { (chat, _) -> chat.key == friday.updates.lastToldKey }
                ?: open.filter { (chat, _) -> !chat.isGroup }.maxByOrNull { (chat, _) -> chat.time }
            return listOfNotNull(last?.second)
        }

        val groups = open.filter { (chat, _) -> chat.isGroup }.map { it.second }
        if (intent.isGroup) return matches(name, otherNames, groups).first

        val (inChats, isChatSure) = matches(name, otherNames, open.filter { (chat, _) -> !chat.isGroup }.map { it.second })
        val (inBook, isBookSure) = matches(name, otherNames, contacts.map { Target(it) })
        // "Papa" means Papa, even when only "Papa Office" has written.
        val isBookExact = isBookSure && UnlockUpdate.sameName(inBook[0].contact.name, name)
        return when {
            isChatSure && !(isBookExact && !UnlockUpdate.sameName(inChats[0].contact.name, name)) -> inChats
            isBookSure -> inBook
            else -> inChats.ifEmpty { inBook }.ifEmpty { matches(name, otherNames, groups).first }
        }
    }

    /** The fitting people, and whether there is no doubt. */
    private fun matches(name: String, otherNames: List<String>, people: List<Target>): Pair<List<Target>, Boolean> =
        when (val plan = ContactMatcher.plan(name, otherNames, people.map { it.contact })) {
            is Plan.Ready -> people.filter { it.contact == plan.contact }.take(1) to true
            is Plan.Ask -> plan.options.mapNotNull { option -> people.find { it.contact == option } } to false
            Plan.NotFound -> emptyList<Target>() to false
        }

    private fun choose(targets: List<Target>, question: String, onPicked: (Target) -> Unit) {
        val contacts = targets.map { it.contact }
        val labels = ContactMatcher.labels(contacts)
        val choices = targets.mapIndexed { i, target -> Choice(labels[i], isMain = false) { onPicked(target) } }
        friday.question.ask(
            question,
            "$question ${labels.joinToString(", ya ")}?",
            choices + Choice("Nahi", isMain = false) {}
        ) { reply ->
            when (val answer = CallAnswer.parse(reply, contacts)) {
                is CallAnswer.Pick -> onPicked(targets.first { it.contact == answer.contact })
                CallAnswer.No -> friday.say("Theek hai Sir, rehne deti hoon.")
                CallAnswer.Unrelated -> return@ask false
            }
            true
        }
    }

    private fun confirm(target: Target, text: String) {
        val name = target.contact.name
        val send = {
            deliver(target, text) { isSent -> if (isSent) friday.say("Bhej diya, Sir.") }
        }
        friday.question.ask(
            "$name ko: $text",
            "$name ko, $text. bhej du?",
            listOf(Choice("Bhejo", isMain = true) { send() }, Choice("Nahi", isMain = false) {}),
            isPrivate = true
        ) { reply ->
            when (ReplyIntent.confirms(reply)) {
                true -> send()
                false -> friday.say("Theek hai Sir, nahi bheja.")
                null -> return@ask false
            }
            true
        }
    }

    /** [onDone] hears whether the message went out. When it did not, Sir has already been told. */
    fun deliver(target: Target, text: String, onDone: (Boolean) -> Unit) {
        if (target.action != null) {
            val isSent = sendThrough(target.action, text)
            if (!isSent) friday.say("Sir, message nahi gaya. App khol ke bhej dijiye.")
            onDone(isSent)
            return
        }
        val app = openDraft(target.contact.number, text)
        friday.scope.launch {
            val isSent = app != null && WhatsAppSender.pressSend(app, text)
            if (!isSent) friday.say("Sir, message khud nahi ja paya. Chat khuli ho to send aap daba dijiye.")
            onDone(isSent)
        }
    }

    /** Answers with the notification's own reply button. */
    fun sendThrough(action: Notification.Action, text: String): Boolean = try {
        val inputs = action.remoteInputs
        val results = Bundle().apply { inputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, text) } }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, results)
        action.actionIntent.send(friday, 0, intent)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Reply failed: ${e.javaClass.simpleName}")
        false
    }

    /** Opens the chat with the text filled in but not sent. Returns the WhatsApp that opened, or null when it was SMS or nothing. */
    fun openDraft(number: String, text: String): String? {
        val full = PhoneNumberUtils.formatNumberToE164(number, "IN")?.removePrefix("+")
        val app = WhatsApp.installed(friday)
        val whatsApp = if (full == null || app == null) null else {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$full?text=${Uri.encode(text)}")).setPackage(app)
        }
        val sms = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", text)
        for (intent in listOfNotNull(whatsApp, sms)) {
            try {
                friday.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return app.takeIf { intent === whatsApp }
            } catch (e: Exception) {
                Log.w(TAG, "Could not open a chat: ${e.javaClass.simpleName}")
            }
        }
        friday.say("Sir, message wali app nahi khuli.")
        return null
    }

    private companion object {
        const val TAG = "MessageReplies"
    }
}
