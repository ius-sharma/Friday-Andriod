package com.personal.friday.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.FridayAlarmReceiver
import com.personal.friday.FridayOverlayService
import com.personal.friday.R
import com.personal.friday.actions.WhatsApp
import com.personal.friday.assistant.ReplyIntent
import com.personal.friday.notes.NoteCommands
import com.personal.friday.notifications.FridayNotificationListener
import com.personal.friday.notifications.MessageReplies.Target
import com.personal.friday.notifications.UnlockUpdate
import com.personal.friday.notifications.UnlockUpdate.Chat
import com.personal.friday.overlay.WhisperWindow.Choice
import com.personal.friday.telephony.Contact
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lets Friday chat with one person for Sir. She says who she is and stops after half an hour, ten messages,
 * or when Sir writes himself. Serious questions are left to him: he is told at once and the chat goes on. Main thread only.
 */
internal class ChatProxy(private val friday: FridayOverlayService) {

    private class Session(val name: String, val number: String, val pkg: String, val topic: String?) {
        var key: String? = null
        val transcript = mutableListOf<String>()
        val sent = mutableListOf<String>()
        var lastMessageId: Long? = null
        var replies = 0
        var action: Notification.Action? = null
        var timer: Job? = null
        var answer: Job? = null
        var watch: Job? = null
    }

    private var session: Session? = null

    /** A rejected caller to write to once the phone is unlocked, and when the call was. */
    private var waitingCaller: Pair<Contact, Long>? = null

    /** Returns false when [query] is not about Friday chatting. */
    fun tryStart(query: String): Boolean {
        when (val intent = ChatIntent.parse(query) ?: return false) {
            ChatIntent.Stop -> {
                val current = session ?: return false
                friday.scope.launch { finish(current, "aapne rok diya") }
            }
            is ChatIntent.Start -> friday.replies.pick(ReplyIntent.to(intent.name, ""), emptyList(), "Kisse baat karu, Sir?") { target ->
                if (target.chat?.isGroup == true) friday.say("Sir, group me main khud baat nahi karti.") else confirm(target, intent.topic)
            }
        }
        return true
    }

    /** Sir rejected a call and asked Friday to write instead. WhatsApp can only be opened on an unlocked phone. */
    fun startAfterCall(caller: Contact) {
        val app = WhatsApp.installed(friday) ?: return friday.say("Sir, WhatsApp nahi mila.")
        if (NoteCommands.isLocked(friday)) {
            waitingCaller = caller to System.currentTimeMillis()
            friday.say("Theek hai Sir, phone unlock karte hi message bhej dungi.")
        } else {
            begin(Target(caller), app, topic = null, intro = ChatRules.AFTER_CALL)
        }
    }

    fun onUnlock() {
        val (caller, time) = waitingCaller ?: return
        waitingCaller = null
        if (System.currentTimeMillis() - time < CALLER_WAIT_MS) startAfterCall(caller)
    }

    fun stopBySir() {
        session?.let { finish(it, "aapne rok diya") }
    }

    private fun confirm(target: Target, topic: String?) {
        val name = target.contact.name
        val pkg = target.chat?.pkg ?: WhatsApp.installed(friday) ?: return friday.say("Sir, WhatsApp nahi mila.")
        friday.question.ask(
            "$name se 30 minute tak main baat karu? Pehla message:\n${ChatRules.intro(topic, target.chat != null)}",
            "Sir, $name se main baat kar lu? Pehle bata dungi ki main aapki assistant hoon.",
            listOf(Choice("Haan, karo", isMain = true) { begin(target, pkg, topic) }, Choice("Nahi", isMain = false) {}),
            isPrivate = true
        ) { reply ->
            when (ReplyIntent.confirms(reply)) {
                true -> begin(target, pkg, topic)
                false -> friday.say("Theek hai Sir.")
                null -> return@ask false
            }
            true
        }
    }

    private fun begin(target: Target, pkg: String, topic: String?, intro: String = ChatRules.intro(topic, isAnswering = false)) {
        session?.let { finish(it, "nayi chat shuru hui") }
        val current = Session(target.contact.name, if (target.chat == null) target.contact.number else "", pkg, topic)
        session = current
        current.timer = friday.scope.launch {
            delay(MAX_MS)
            finish(current, "30 minute ho gaye")
        }
        // Some phones drop a notification callback now and then, so the open ones are checked as well.
        current.watch = friday.scope.launch {
            while (true) {
                delay(WATCH_MS)
                FridayNotificationListener.instance?.chats().orEmpty().filter { !it.isGroup }.forEach(::onMessage)
            }
        }
        showOngoing(current)
        ChatLog.add(friday, "start unread=${target.chat != null}")
        val chat = target.chat
        if (chat == null) {
            friday.replies.deliver(target, intro) { isSent ->
                if (session !== current) return@deliver
                ChatLog.add(friday, "intro sent=$isSent")
                if (isSent) {
                    remember(current, intro)
                    friday.say("${current.name} ko message kar diya, Sir. Jawab aaya to main sambhal lungi.")
                } else {
                    drop(current)
                }
            }
        } else {
            current.action = target.action
            current.key = chat.key
            current.lastMessageId = chat.messageId
            friday.say("Theek hai Sir, ${current.name} se main baat kar rahi hoon.")
            receive(current, chat.text)
        }
    }

    /** Returns true when the message belongs to the running chat, so nothing else should announce it. */
    fun onMessage(chat: Chat): Boolean {
        val current = session?.takeIf { belongs(it, chat.pkg, chat.name, chat.key) } ?: return false
        FridayNotificationListener.instance?.replyAction(chat.key)?.let { current.action = it }
        current.key = chat.key
        // Some versions list Friday's own reply as if the other person wrote it.
        if (chat.messageId == current.lastMessageId || isFridays(current, chat.text)) return true
        current.lastMessageId = chat.messageId
        receive(current, chat.text)
        return true
    }

    /** The newest message in a chat is ours. When Friday did not write it, Sir did, and he takes over. */
    fun onOwnMessage(pkg: String, name: String, key: String, text: String) {
        val current = session?.takeIf { belongs(it, pkg, name, key) } ?: return
        if (text.isNotBlank() && !isFridays(current, text)) finish(current, "aapne khud reply kar diya")
    }

    private fun belongs(current: Session, pkg: String, name: String, key: String): Boolean {
        if (current.pkg != pkg) return false
        val digits = current.number.filter { it.isDigit() }.takeLast(10)
        val isNumber = digits.length == 10 && name.filter { it.isDigit() }.takeLast(10) == digits
        return current.key == key || isNumber || UnlockUpdate.sameName(current.name, name)
    }

    private fun isFridays(current: Session, text: String): Boolean {
        val start = text.trim().take(40)
        return current.sent.any { if (start.length < 40) it == start else it.startsWith(start) }
    }

    private fun receive(current: Session, text: String) {
        ChatLog.add(friday, "message in, reply button=${current.action != null}")
        current.transcript.add("${current.name}: $text")
        current.answer?.cancel()
        current.answer = friday.scope.launch {
            // People send one thought in several messages.
            delay(PAUSE_MS)
            if (isSirInChat(current)) return@launch finish(current, "aap khud chat me hain")
            val unanswered = current.transcript.takeLastWhile { !it.startsWith("Friday: ") }
            val decision =
                if (unanswered.any(ChatRules::needsSir)) ChatRules.Decision(ChatRules.HAND_OVER, needsSir = true) else think(current)
            if (session !== current) return@launch
            answer(current, decision, text)
        }
    }

    private suspend fun think(current: Session): ChatRules.Decision {
        val prompt = ChatRules.prompt(current.name, current.topic, current.transcript.takeLast(MAX_LINES))
        repeat(2) {
            val answer = friday.geminiClient.generateQuickTextRemark(prompt).getOrNull()
            val decision = answer?.let(ChatRules::decide)
            ChatLog.add(friday, "gemini answered=${answer != null} usable=${decision != null}")
            if (decision != null) return decision
        }
        return ChatRules.Decision(ChatRules.FALLBACK, needsSir = false)
    }

    private fun answer(current: Session, decision: ChatRules.Decision, theirText: String) {
        current.replies++
        val full = if (current.sent.isEmpty()) "${ChatRules.intro(current.topic, isAnswering = true)}\n\n${decision.text}" else decision.text
        val isSent = current.action?.let { friday.replies.sendThrough(it, full) } == true
        ChatLog.add(friday, "reply ${current.replies} sent=$isSent needsSir=${decision.needsSir}")
        if (isSent) remember(current, full)
        when {
            !isSent -> finish(current, "message nahi ja paya, jawab aap dijiye")
            current.replies >= MAX_REPLIES -> finish(current, "$MAX_REPLIES reply ho gaye")
            decision.needsSir -> callSir(current, theirText)
        }
    }

    private fun callSir(current: Session, theirText: String) {
        val text = UnlockUpdate.short(theirText)
        notify(ALERT_ID, builder("${current.name} ko aapka jawab chahiye").setContentText(text).setAutoCancel(true).build())
        friday.updates.callToChat(current.name, text, current.key)
    }

    private fun remember(current: Session, text: String) {
        current.sent.add(text)
        current.transcript.add("Friday: $text")
    }

    private fun isSirInChat(current: Session): Boolean {
        val isScreenOn = (friday.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        return isScreenOn && FridayAccessibilityService.instance?.frontPackage() == current.pkg
    }

    private fun drop(current: Session) {
        if (session !== current) return
        session = null
        manager().cancel(ONGOING_ID)
        // Last, because this may be running inside one of them.
        current.watch?.cancel()
        current.answer?.cancel()
        current.timer?.cancel()
    }

    /** Ends the chat and leaves Sir a summary in the notifications. */
    private fun finish(current: Session, reason: String) {
        if (session !== current) return
        ChatLog.add(friday, "end: $reason")
        val lines = current.transcript.toList()
        val theirs = lines.filter { it.startsWith("${current.name}:") }
        showSummary(current, reason, theirs.lastOrNull() ?: "Koi jawab nahi aaya.")
        friday.sayIfAllowed("Sir, ${current.name} se chat khatam, $reason. Summary notification me hai.")
        if (theirs.isNotEmpty()) {
            friday.scope.launch {
                friday.geminiClient.generateQuickTextRemark(ChatRules.summaryPrompt(current.name, lines.takeLast(MAX_LINES)))
                    .getOrNull()?.takeIf { it.isNotBlank() }?.let { showSummary(current, reason, it) }
            }
        }
        drop(current)
    }

    private fun showSummary(current: Session, reason: String, text: String) = notify(
        SUMMARY_ID,
        builder("${current.name} se chat khatam, $reason").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setOnlyAlertOnce(true).build()
    )

    /** A chat does not survive Friday being killed, but its notification does. */
    fun start() = manager().cancel(ONGOING_ID)

    /** Friday is shutting down. */
    fun close() {
        session?.let(::drop)
    }

    private fun showOngoing(current: Session) = notify(
        ONGOING_ID,
        builder("Friday ${current.name} se baat kar rahi hai").setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Roko", FridayAlarmReceiver.stopChat(friday)).build()).build()
    )

    private fun builder(title: String) = Notification.Builder(friday, CHANNEL).setSmallIcon(R.drawable.ic_friday_mark).setContentTitle(title)

    private fun notify(id: Int, notification: Notification) {
        try {
            manager().createNotificationChannel(NotificationChannel(CHANNEL, "Chats by Friday", NotificationManager.IMPORTANCE_DEFAULT))
            manager().notify(id, notification)
        } catch (e: Exception) {
            Log.w("ChatProxy", "Could not notify: ${e.javaClass.simpleName}")
        }
    }

    private fun manager() = friday.getSystemService(NotificationManager::class.java)

    private companion object {
        const val CHANNEL = "friday_chats"
        const val ONGOING_ID = 4301
        const val SUMMARY_ID = 4302
        const val CALLER_WAIT_MS = 15 * 60 * 1000L
        const val ALERT_ID = 4303
        const val WATCH_MS = 8000L
        const val MAX_MS = 30 * 60 * 1000L
        const val MAX_REPLIES = 10
        const val MAX_LINES = 24
        const val PAUSE_MS = 4000L
    }
}
