package com.personal.friday.notifications

import android.content.ComponentName
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.speech.tts.TextToSpeech
import android.util.Log
import com.personal.friday.FridayOverlayService
import com.personal.friday.focus.FocusMode
import com.personal.friday.notes.FridayNotes
import com.personal.friday.notes.NoteAlerts
import com.personal.friday.notes.NoteCommands
import com.personal.friday.notes.TimeHint
import com.personal.friday.notifications.PlanSpotter.Plan
import com.personal.friday.notifications.UnlockUpdate.Chat
import com.personal.friday.notifications.UnlockUpdate.Missed
import com.personal.friday.overlay.WhisperWindow.Choice
import com.personal.friday.telephony.Contact
import com.personal.friday.telephony.FridayTelephonyManager
import com.personal.friday.telephony.MissedCalls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Tells Sir about new messages and missed calls by itself: on unlock, after a missed call, and at once for VIPs.
 * Everything stays on the phone. Message text is read aloud only into earphones. Main thread only.
 */
internal class MessageUpdates(private val friday: FridayOverlayService) {

    private val prefs by lazy { friday.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE) }
    private val audio by lazy { friday.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var screenOffAt = 0L
    private var lastUpdateAt = 0L
    private var lastVipSpeechAt = 0L

    /** Last message shown, or announced, per chat. Apps often post the same notification again. */
    private val shown = HashMap<String, Long>()
    private val announced = HashMap<String, Long>()

    /** Nothing from before the feature was first on is announced. */
    private var toldUntil: Long
        get() = prefs.getLong(PREF_TOLD_UNTIL, 0L)
        set(value) = prefs.edit().putLong(PREF_TOLD_UNTIL, value).apply()

    /** The chat "usko bol do" means. */
    var lastToldKey: String? = null
        private set

    /** Plans from messages that Sir has not been asked about yet, by chat. */
    private val plans = LinkedHashMap<String, Pair<Chat, Plan>>()
    private val checkedForPlan = HashMap<String, Long>()

    private var toldCallsUntil: Long
        get() = prefs.getLong(PREF_TOLD_CALLS_UNTIL, 0L)
        set(value) = prefs.edit().putLong(PREF_TOLD_CALLS_UNTIL, value).apply()

    fun start() {
        val now = System.currentTimeMillis()
        if (toldUntil == 0L) toldUntil = now
        if (toldCallsUntil == 0L) toldCallsUntil = now
        connectListener()
    }

    fun onScreenOff() {
        screenOffAt = System.currentTimeMillis()
    }

    /** [waitMs] leaves room for the morning briefing. */
    fun onUnlock(waitMs: Long) {
        val away = if (screenOffAt == 0L) 0L else System.currentTimeMillis() - screenOffAt
        friday.scope.launch {
            delay(waitMs)
            tell(away, withMessages = true)
        }
    }

    /** The phone stopped ringing and nobody picked up. */
    fun onCallUnanswered() {
        friday.scope.launch {
            delay(CALL_LOG_WAIT_MS)
            tell(awayMs = 0L, withMessages = false)
        }
    }

    private suspend fun tell(awayMs: Long, withMessages: Boolean) {
        if (!isEnabled(friday) || !canShow()) return
        connectListener()
        val now = System.currentTimeMillis()
        val oldest = now - MAX_AGE_MS
        val (missed, unread) = withContext(Dispatchers.IO) {
            val chats = if (withMessages) FridayNotificationListener.instance?.chats().orEmpty() else emptyList()
            MissedCalls.since(friday, maxOf(toldCallsUntil, oldest)) to chats
        }
        val isFocus = FocusMode.isActive(friday)
        val fresh = unread.filter { (it.isVip || !isFocus) && it.time > maxOf(toldUntil, oldest) && it.messageId != shown[it.key] }
        val chats = UnlockUpdate.pick(fresh, missed.isNotEmpty(), awayMs, now - lastUpdateAt)
        if (!canShow()) return
        if (missed.isEmpty() && chats.isEmpty()) {
            offerPlan()
            return
        }

        missed.maxOfOrNull { it.time }?.let { toldCallsUntil = it }
        // After a missed call alone, waiting messages must still come up on the next unlock.
        if (withMessages) {
            // The others wait until focus is over.
            if (!isFocus) {
                toldUntil = now
                lastUpdateAt = now
            }
            chats.forEach { shown[it.key] = it.messageId }
            chats.firstOrNull()?.let { lastToldKey = it.key }
        }

        friday.pulseBubbleGlow()
        if (missed.isNotEmpty()) {
            friday.whisper.ask(UnlockUpdate.whisper(missed, chats), followUp(missed[0]), durationMs = QUESTION_MS, isPrivate = true) {}
        } else if (!offerPlan(chats)) {
            friday.whisper.show(UnlockUpdate.whisper(missed, chats), SHOW_MS, isPrivate = true)
        }
        if (hasEarphones() && canSpeak()) speak(UnlockUpdate.speech(missed, chats))
    }

    private fun followUp(call: Missed) = listOf(
        Choice("${call.name} ko call karo", isMain = true) {
            friday.whisper.closeQuestion()
            friday.outgoingCalls.dial(Contact(call.name, call.number))
        },
        Choice("Message likho", isMain = false) {
            friday.whisper.closeQuestion()
            friday.replies.openDraft(call.number, MISSED_REPLY)
        },
        Choice("Baad me", isMain = false) { friday.whisper.closeQuestion() }
    )

    /** A message from one person just arrived. */
    fun onMessage(chat: Chat) {
        if (friday.chatProxy.onMessage(chat)) {
            shown[chat.key] = chat.messageId
            return
        }
        if (!isEnabled(friday)) return
        if (checkedForPlan.put(chat.key, chat.messageId) != chat.messageId && chat.messageId != shown[chat.key]) {
            PlanSpotter.find(chat.text, LocalDateTime.now())?.let { plans[chat.key] = chat to it }
        }
        if (chat.isVip) onVipMessage(chat) else if (chat.key in plans && canShow()) offerPlan()
    }

    /** Asks whether to remember a plan. [others] are chats to mention above it. Returns false when there is nothing to ask. */
    private fun offerPlan(others: List<Chat> = emptyList()): Boolean {
        if (FocusMode.isActive(friday)) return false
        val now = LocalDateTime.now()
        plans.values.removeAll { (_, plan) -> plan.date < now.toLocalDate() || plan.at != null && plan.at <= now }
        val (chat, plan) = plans.values.firstOrNull() ?: return false
        plans.remove(chat.key)
        shown[chat.key] = chat.messageId
        lastToldKey = chat.key

        val moment = (plan.at?.let { TimeHint.describe(it, now.toLocalDate()) } ?: TimeHint.describe(plan.date, now.toLocalDate()))
        val rest = others.filter { it.key != chat.key }
        val lines = listOfNotNull(
            UnlockUpdate.whisper(emptyList(), rest.take(1)).takeIf { rest.isNotEmpty() },
            "${chat.name}: ${UnlockUpdate.short(chat.text)}",
            "${moment.replaceFirstChar { it.uppercase() }}, yaad dilau?"
        )
        val choices = listOf(
            Choice("Yaad dilana", isMain = true) {
                friday.whisper.closeQuestion()
                keepPlan(chat, plan)
            },
            Choice("Nahi", isMain = false) { friday.whisper.closeQuestion() }
        )
        friday.whisper.ask(lines.joinToString("\n"), choices, durationMs = QUESTION_MS, isPrivate = true) {}
        return true
    }

    private fun keepPlan(chat: Chat, plan: Plan) {
        val now = LocalDateTime.now()
        val alert = plan.at?.let { PlanSpotter.alertTime(it, now) }
        val note = FridayNotes.add(
            friday, "${chat.name}: ${UnlockUpdate.short(chat.text)}", isTask = false, due = plan.date,
            alertAt = alert?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli(), isFromMessage = true
        )
        friday.say(
            when {
                note == null -> "Sir, ye save nahi ho paya."
                alert == null -> "Theek hai Sir, ${TimeHint.describe(plan.date, now.toLocalDate())} subah ki briefing me bata dungi."
                NoteAlerts.schedule(friday, note) -> "Theek hai Sir, ${TimeHint.describe(alert, now.toLocalDate())} yaad dila dungi."
                else -> "Sir, note kar liya, par alarm nahi lag paya."
            }
        )
    }

    private fun onVipMessage(chat: Chat) {
        if (announced.put(chat.key, chat.messageId) == chat.messageId || shown[chat.key] == chat.messageId) return
        lastToldKey = chat.key
        if (canShow()) {
            shown[chat.key] = chat.messageId
            friday.pulseBubbleGlow()
            if (chat.key !in plans || !offerPlan()) {
                friday.whisper.show("${chat.name}: ${UnlockUpdate.short(chat.text)}", SHOW_MS, isPrivate = true)
            }
        }
        // While locked it stays unshown, so the next unlock brings the text.
        val now = System.currentTimeMillis()
        if (now - lastVipSpeechAt < VIP_SPEECH_PAUSE_MS) return
        if (mayTalk()) {
            lastVipSpeechAt = now
            speak("Sir, ${chat.name} ka message aaya hai.")
        }
    }

    /** Friday is chatting for Sir and something came up that only he can answer. "Usko bol do" then means this chat. */
    fun callToChat(name: String, text: String, key: String?) {
        lastToldKey = key
        friday.pulseBubbleGlow()
        if (canShow()) friday.whisper.show("$name: $text\nIska jawab aap dijiye, Sir", QUESTION_MS, isPrivate = true)
        if (mayTalk()) speak("Sir, $name ko aapka jawab chahiye.")
    }

    /** Sir is looking at the phone and nothing of Friday's is in the way. */
    fun canShow(): Boolean {
        val isScreenOn = (friday.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        return isScreenOn && !NoteCommands.isLocked(friday) && !friday.card.isVisible && !friday.whisper.isAsking &&
            FridayTelephonyManager.currentCallState == FridayTelephonyManager.STATE_IDLE
    }

    /** Not over a call, and not into the microphone while Sir is talking. */
    private fun canSpeak() = FridayTelephonyManager.currentCallState == FridayTelephonyManager.STATE_IDLE &&
        audio.mode == AudioManager.MODE_NORMAL && !friday.speechManager.isListening()

    /** Nothing private, so the speaker will do unless the phone is silent. */
    fun mayTalk() = canSpeak() && (hasEarphones() || audio.ringerMode == AudioManager.RINGER_MODE_NORMAL)

    private fun speak(text: String) =
        friday.ttsManager.speak(text, if (friday.ttsManager.isSpeaking) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH)

    fun hasEarphones() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in EARPHONES }

    /** Some phones do not reconnect the listener after an app update. */
    private fun connectListener() {
        if (FridayNotificationListener.instance != null || !FridayNotificationListener.isAllowed(friday)) return
        try {
            NotificationListenerService.requestRebind(ComponentName(friday, FridayNotificationListener::class.java))
        } catch (e: Exception) {
            Log.w(TAG, "Could not reconnect notifications: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val PREF_ENABLED = "unlock_update_enabled"
        const val UNLOCK_WAIT_MS = 1200L
        const val AFTER_BRIEFING_MS = 30_000L

        private const val TAG = "MessageUpdates"
        private const val PREF_TOLD_UNTIL = "updates_told_until"
        private const val PREF_TOLD_CALLS_UNTIL = "updates_told_calls_until"
        private const val MISSED_REPLY = "Sorry, call miss ho gaya. Thodi der me call karta hoon."
        private const val MAX_AGE_MS = 12 * 60 * 60 * 1000L
        private const val CALL_LOG_WAIT_MS = 2500L
        private const val SHOW_MS = 9000L
        private const val QUESTION_MS = 15_000L
        private const val VIP_SPEECH_PAUSE_MS = 2 * 60 * 1000L
        private val EARPHONES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET
        )

        fun isEnabled(context: Context) =
            context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE).getBoolean(PREF_ENABLED, true)
    }
}
