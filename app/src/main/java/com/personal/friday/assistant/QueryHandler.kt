package com.personal.friday.assistant

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.FridayOverlayService
import com.personal.friday.actions.FridayActionExecutor
import com.personal.friday.briefing.DailyBriefing
import com.personal.friday.briefing.NightRecap
import com.personal.friday.briefing.RecapText
import com.personal.friday.college.CollegeIntent
import com.personal.friday.college.CollegeMode
import com.personal.friday.expenses.ExpenseQuery
import com.personal.friday.expenses.Expenses
import com.personal.friday.focus.FocusIntent
import com.personal.friday.focus.FocusMode
import com.personal.friday.notes.NoteCommands
import com.personal.friday.notifications.FridayNotificationListener
import com.personal.friday.notifications.MissedText
import com.personal.friday.privacy.ScreenPrivacy
import com.personal.friday.telephony.FridayTelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Decides what to do with something Sir said or typed: a phone command, a screen question or a chat with Gemini. */
internal class QueryHandler(private val friday: FridayOverlayService) {

    var lastResponse = ""
        private set

    /** The recognizer's other guesses for the query being handled. */
    var alternatives: List<String> = emptyList()
        private set

    fun handle(query: String, otherGuesses: List<String> = emptyList()) {
        alternatives = otherGuesses
        val cleanQuery = query.trim()
        if (friday.question.tryAnswer(cleanQuery) || tryFocus(cleanQuery) || tryChat(cleanQuery) ||
            // Messages before questions: "Rahul ko batao kal class hai" is for Rahul.
            friday.replies.tryStart(cleanQuery, otherGuesses) || tryCollege(cleanQuery) || tryExpenses(cleanQuery)
        ) {
            friday.card.hide()
            return
        }

        val textToType = TypeIntent.parse(cleanQuery)
        if (textToType != null) {
            friday.card.hide()
            type(textToType)
            return
        }
        if (MissedText.isAskedFor(cleanQuery)) {
            friday.card.hide()
            tellMissedNotifications()
            return
        }
        if (RecapText.isAskedFor(cleanQuery)) {
            friday.card.hide()
            if (NoteCommands.isLocked(friday)) friday.say("Sir, pehle phone unlock kijiye.") else giveRecap(isAsked = true)
            return
        }
        if (DailyBriefing.isAskedFor(cleanQuery)) {
            friday.card.hide()
            if (NoteCommands.isLocked(friday)) friday.say("Sir, pehle phone unlock kijiye.") else giveBriefing()
            return
        }

        val action = FridayActionExecutor.tryExecuteAction(friday, cleanQuery)
        if (action != null) {
            friday.card.hide()
            if (action.ttsMessage.isNotBlank()) friday.ttsManager.speak(action.ttsMessage)
            if (action.whisperMessage.isNotBlank()) friday.showWhisper(action.whisperMessage)
            return
        }

        val wasCardOpen = friday.card.isVisible
        friday.card.hideKeyboard()
        friday.bubble.setListening(false)
        friday.speechManager.stopListening()

        val hasCapture = friday.screenCapture != null
        when {
            !hasCapture && ScreenIntent.needsScreen(cleanQuery) ->
                reply("Sir, screen capture band hai. Friday app khol ke allow kar dijiye.", wasCardOpen)
            hasCapture && ScreenIntent.matches(cleanQuery) -> askAboutScreen(cleanQuery, wasCardOpen)
            else -> chat(cleanQuery, wasCardOpen)
        }
    }

    /** During a call "tum baat kar lo" means the call. */
    private fun tryChat(query: String) =
        FridayTelephonyManager.currentCallState == FridayTelephonyManager.STATE_IDLE && friday.chatProxy.tryStart(query)

    private fun tryCollege(query: String): Boolean {
        val intent = CollegeIntent.parse(query) ?: return false
        friday.scope.launch { friday.say(CollegeMode.run(friday, intent)) }
        return true
    }

    private fun tryExpenses(query: String): Boolean {
        val asked = ExpenseQuery.parse(query, LocalDate.now()) ?: return false
        friday.scope.launch {
            when {
                NoteCommands.isLocked(friday) -> friday.say("Sir, pehle phone unlock kijiye.")
                !Expenses.canRead(friday) -> friday.say("Sir, Friday ki Settings me Bank SMS allow kar dijiye.")
                else -> {
                    val spends = withContext(Dispatchers.IO) { Expenses.between(friday, asked.from, asked.until) }
                    friday.whisper.show(asked.whisper(spends), 9000L, isPrivate = true)
                    friday.ttsManager.speak(asked.speech(spends))
                }
            }
        }
        return true
    }

    private fun tryFocus(query: String): Boolean {
        val intent = FocusIntent.parse(query) ?: return false
        // Launched so it speaks after the card is closed, which stops Friday's voice.
        friday.scope.launch { friday.say(FocusMode.run(friday, intent)) }
        return true
    }

    private fun askAboutScreen(query: String, wasCardOpen: Boolean) {
        // Friday's own windows must not be in the picture.
        friday.card.vanish()
        friday.whisper.vanish()
        friday.bubble.setVisible(false)
        friday.screenCapture?.drainBuffer()

        friday.scope.launch(Dispatchers.Default) {
            try {
                // Time for Android to draw the screen without the overlays and keyboard
                delay(180)
                val bitmap = friday.screenCapture?.captureScreen()

                withContext(Dispatchers.Main) {
                    friday.bubble.setVisible(true)
                    if (wasCardOpen) friday.card.show()
                    showBusy(query, "Looking at the screen, Sir", wasCardOpen)
                }

                if (friday.foreground.screenPrivacy() == ScreenPrivacy.Level.SECRET) {
                    bitmap?.recycle()
                    withContext(Dispatchers.Main) {
                        reply("Sir, ye private screen hai. Isko main Gemini ko nahi bhejungi.", wasCardOpen)
                    }
                    return@launch
                }

                val result = friday.geminiClient.analyzeScreen(bitmap, query)
                withContext(Dispatchers.Main) { onResult(result, wasCardOpen, isScreenQuery = true) }
                bitmap?.recycle()
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onException(e, wasCardOpen, isScreenQuery = true) }
            }
        }
    }

    private fun chat(query: String, wasCardOpen: Boolean) {
        showBusy(query, "Thinking, Sir", wasCardOpen)
        friday.scope.launch(Dispatchers.Default) {
            try {
                val result = friday.geminiClient.analyzeScreen(null, query)
                withContext(Dispatchers.Main) { onResult(result, wasCardOpen, isScreenQuery = false) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onException(e, wasCardOpen, isScreenQuery = false) }
            }
        }
    }

    private fun showBusy(query: String, message: String, inCard: Boolean) {
        if (inCard) friday.card.showBusy(query, message) else friday.showWhisper(message)
    }

    private fun reply(text: String, inCard: Boolean, speech: String = text) {
        if (inCard) friday.card.showAnswer(text) else friday.showWhisper(text)
        friday.ttsManager.speak(speech)
    }

    private fun onResult(result: Result<String>, wasCardOpen: Boolean, isScreenQuery: Boolean) {
        result.onSuccess { raw ->
            val response = runAction(raw.trim(), isScreenQuery)
            if (response == null) {
                friday.card.hide()
                return@onSuccess
            }
            lastResponse = response
            reply(response, wasCardOpen)
        }.onFailure { error ->
            reply(
                "Sir, error occurred: ${error.message}",
                wasCardOpen,
                speech = if (isScreenQuery) "Sir, screen analyze nahi ho payi. Ek baar dubara tap kijiye."
                else "Sir, response process nahi ho paya. Ek baar dubara try kijiye."
            )
        }
    }

    /** Gemini may start its answer with one phone action. Returns what Friday should say, or null when the action speaks for itself. */
    private fun runAction(answer: String, isScreenQuery: Boolean): String? {
        val match = ACTION.find(answer) ?: return answer
        val param = match.groupValues[2].trim()
        val rest = answer.substring(match.range.last + 1).trim()
        when (match.groupValues[1]) {
            "OPEN_APP" -> FridayActionExecutor.tryExecuteAction(friday, "open $param")
            "PLAY_YOUTUBE" -> FridayActionExecutor.tryExecuteAction(friday, "play $param on youtube")
            "SET_ALARM" -> FridayActionExecutor.tryExecuteAction(friday, "alarm laga do $param")
            "SET_TIMER" -> FridayActionExecutor.tryExecuteAction(friday, "timer laga do $param")
            // Not from a screenshot: text on screen could ask Friday to remember things.
            "REMEMBER" -> if (!isScreenQuery) return NoteCommands.remember(friday, param).ttsMessage
            "SEND_MESSAGE" -> if (!isScreenQuery && '|' in param) {
                friday.replies.start(ReplyIntent.to(param.substringBefore('|'), param.substringAfter('|')))
                return null
            }
            "ADD_TASK" -> if (!isScreenQuery) return NoteCommands.addTask(friday, param).ttsMessage
        }
        return rest
    }

    private fun onException(e: Exception, wasCardOpen: Boolean, isScreenQuery: Boolean) {
        friday.bubble.setVisible(true)
        if (wasCardOpen) {
            friday.card.show()
            friday.card.showAnswer("Sir, processing failure: ${e.message}")
        } else {
            friday.showWhisper("That did not work, Sir")
        }
        friday.ttsManager.speak(if (isScreenQuery) "Sir, screen read karne me error aaya." else "Sir, query process karne me error aaya.")
    }

    fun giveBriefing() {
        friday.pulseBubbleGlow()
        friday.scope.launch {
            val briefing = withContext(Dispatchers.IO) { DailyBriefing.prepare(friday) }
            if (!FridayOverlayService.isRunning) return@launch
            friday.showWhisper(briefing.headline, 9000L)
            friday.ttsManager.speak(briefing.speech)
        }
    }

    fun giveRecap(isAsked: Boolean) {
        friday.pulseBubbleGlow()
        friday.scope.launch {
            val recap = withContext(Dispatchers.IO) { NightRecap.prepare(friday) }
            if (!FridayOverlayService.isRunning) return@launch
            friday.whisper.show(recap.headline, 12_000L, isPrivate = true)
            if (isAsked || friday.updates.mayTalk()) friday.ttsManager.speak(recap.speech)
        }
    }

    private fun tellMissedNotifications() {
        val listener = FridayNotificationListener.instance
        when {
            NoteCommands.isLocked(friday) -> return friday.say("Sir, pehle phone unlock kijiye.")
            listener == null && FridayNotificationListener.isAllowed(friday) ->
                return friday.say("Sir, notifications abhi connect nahi hue. Thodi der me phir poochiye.")
            listener == null -> return friday.say("Sir, Friday ki Settings me Notifications allow kar dijiye.")
        }
        friday.showWhisper("Dekh rahi hoon, Sir")
        friday.scope.launch {
            val reply = withContext(Dispatchers.IO) {
                try {
                    val missed = listener!!.missed()
                    val items = missed.items
                    val skipped = MissedText.skippedNote(missed.skipped)
                    when {
                        items.isEmpty() && missed.skipped == 0 -> "Sir, kuch miss nahi hua. Sab clear hai."
                        items.isEmpty() -> "Sir,$skipped"
                        else -> {
                            val summary = friday.geminiClient.summarizeNotifications(MissedText.prompt(items)).getOrNull()
                            (if (summary.isNullOrBlank()) MissedText.plainSummary(items) else summary) + skipped
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read notifications: ${e.javaClass.simpleName}")
                    "Sir, notifications padh nahi payi. Ek baar phir boliye."
                }
            }
            if (!FridayOverlayService.isRunning) return@launch
            lastResponse = reply
            friday.showWhisper(reply, 12_000L)
            friday.ttsManager.speak(reply)
        }
    }

    fun type(text: String) {
        val accessibilityService = FridayAccessibilityService.instance
        if (accessibilityService == null) {
            try {
                val clipboard = friday.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Friday AutoType", text)
                clipboard.setPrimaryClip(clip)
            } catch (_: Exception) {}

            friday.showWhisper("Accessibility is off, text copied instead")
            friday.ttsManager.speak("Sir, text clipboard me copy kar diya hai. Screen par direct type karne ke liye Settings se Friday Accessibility on kijiye.")
            return
        }

        // Hide card first to release overlay focus back to the target app
        friday.card.hide()

        // Wait 220ms for WindowManager to shift focus back to the underlying app (WhatsApp, etc.)
        friday.handler.postDelayed({
            val typed = accessibilityService.typeTextIntoActiveField(text)
            if (typed) {
                friday.pulseBubbleGlow()
                val preview = if (text.length > 25) text.take(25) + "..." else text
                friday.showWhisper("Typed: \"$preview\"")
                friday.ttsManager.speak("Likh diya Sir.")
                try {
                    val vibrator = friday.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator?.vibrate(android.os.VibrationEffect.createOneShot(45, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator?.vibrate(45)
                    }
                } catch (_: Exception) {}
            } else {
                accessibilityService.copyToClipboard(text)
                friday.showWhisper("No text box open, text copied instead")
                friday.ttsManager.speak("Sir, kisi message ya text box par click kijiye. Text clipboard par copy kar diya hai.")
            }
        }, 220)
    }

    private companion object {
        const val TAG = "QueryHandler"
        val ACTION = Regex("""^\[ACTION:\s*([A-Z_]+)\s+([^\]]+)\]""")
    }
}
