package com.personal.friday.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.TelephonyManager
import android.util.Log
import com.personal.friday.FridayOverlayService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Announces incoming calls. When Sir asks, rejects one and lets Friday chat with the caller instead. */
internal class IncomingCalls(private val friday: FridayOverlayService) {

    private val phone = FridayTelephonyManager

    /**
     * Only what Android reports for this very call. The other caller fields may fall back to the
     * call log, which still shows the previous caller while the phone rings.
     */
    private var ringingNumber: String? = null
    private var ringingAnnouncementRunnable: Runnable? = null
    private var isRingingUnanswered = false
    private var phoneStateReceiver: BroadcastReceiver? = null

    fun startMonitoring() {
        phone.registerListener(friday)

        // Dynamic BroadcastReceiver for instant incoming call number capture without OEM background delay
        if (phoneStateReceiver == null) {
            phoneStateReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    if (intent == null || intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
                    val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    Log.i(TAG, "Dynamic PHONE_STATE broadcast: number=$incomingNumber")
                    if (!incomingNumber.isNullOrBlank()) {
                        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) == TelephonyManager.EXTRA_STATE_RINGING) ringingNumber = incomingNumber
                        phone.updateIncomingCaller(context, incomingNumber)
                    }
                }
            }
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    friday.registerReceiver(phoneStateReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    friday.registerReceiver(phoneStateReceiver, filter)
                }
                Log.i(TAG, "Dynamic PHONE_STATE receiver registered")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register dynamic PHONE_STATE receiver: ${e.message}")
            }
        }

        phone.setCallStateListener { state, number, contactName ->
            when (state) {
                phone.STATE_RINGING -> {
                    val displayName = if (contactName.isNotBlank() && contactName != "Incoming Caller") {
                        contactName
                    } else if (number.isNotBlank()) {
                        number
                    } else {
                        "Incoming Caller"
                    }
                    Log.i(TAG, "Incoming Call from: $displayName ($number)")
                    isRingingUnanswered = true
                    friday.outgoingCalls.close()
                    friday.pulseBubbleGlow()
                    friday.showWhisper("Call from $displayName", 9000L, showCallActions = true)

                    // Cancel pending runnable to prevent duplicate voice announcements
                    ringingAnnouncementRunnable?.let { friday.handler.removeCallbacks(it) }

                    ringingAnnouncementRunnable = Runnable {
                        if (phone.currentCallState == phone.STATE_RINGING) {
                            val candidateName = if (phone.currentCallerName.isNotBlank() &&
                                phone.currentCallerName != "Incoming Caller" &&
                                phone.currentCallerName.any { it.isLetter() }) {
                                phone.currentCallerName
                            } else if (phone.lastIncomingNumber.isNotBlank()) {
                                phone.resolveContactName(friday, phone.lastIncomingNumber)
                            } else if (displayName.any { it.isLetter() } && displayName != "Incoming Caller") {
                                displayName
                            } else {
                                null
                            }

                            val displayLabel = candidateName ?: phone.lastIncomingNumber.ifBlank { displayName }
                            friday.showWhisper("Call from $displayLabel", 9000L, showCallActions = true)

                            val speechText = if (!candidateName.isNullOrBlank() && candidateName.any { it.isLetter() }) {
                                val vocalName = candidateName
                                    .replace(Regex("[^a-zA-Z0-9\\s\u0900-\u097F]"), " ")
                                    .replace(Regex("\\s+"), " ")
                                    .trim()
                                "Sir, $vocalName ka call aa raha hai. Kya main message pe baat kar lu?"
                            } else {
                                "Sir, ek unknown call aa raha hai. Kya main message pe baat kar lu?"
                            }

                            friday.ttsManager.speak(speechText)
                        }
                    }
                    friday.handler.postDelayed(ringingAnnouncementRunnable!!, 800L)
                }
                phone.STATE_OFFHOOK -> {
                    Log.i(TAG, "Call connected (Offhook)")
                    isRingingUnanswered = false
                    ringingAnnouncementRunnable?.let { friday.handler.removeCallbacks(it) }
                    ringingAnnouncementRunnable = null
                }
                phone.STATE_IDLE -> {
                    Log.i(TAG, "Call disconnected (Idle)")
                    ringingAnnouncementRunnable?.let { friday.handler.removeCallbacks(it) }
                    ringingAnnouncementRunnable = null
                    friday.speechManager.stopListening()
                    friday.bubble.setListening(false)
                    ringingNumber = null
                    friday.whisper.hide()
                    if (isRingingUnanswered) friday.updates.onCallUnanswered()
                    isRingingUnanswered = false
                }
            }
        }
    }

    /** Android gives apps no way to talk inside a call, so Friday hangs up and writes to the caller. */
    fun answerByMessage() {
        val number = ringingNumber
        when {
            phone.currentCallState != phone.STATE_RINGING -> friday.say("Sir, abhi koi call nahi aa raha.")
            number == null -> friday.say("Sir, is call ka number nahi mila, isliye message nahi kar sakti.")
            !phone.endCall(friday) -> friday.say("Sir, call nahi kat paya.")
            else -> {
                isRingingUnanswered = false
                friday.scope.launch {
                    delay(HANG_UP_MS)
                    val name = withContext(Dispatchers.IO) { phone.resolveContactName(friday, number) } ?: number
                    friday.chatProxy.startAfterCall(Contact(name, number))
                }
            }
        }
    }

    fun stopMonitoring() {
        try {
            phoneStateReceiver?.let { friday.unregisterReceiver(it) }
            phoneStateReceiver = null
        } catch (_: Exception) {}
        phone.unregisterListener()
    }

    private companion object {
        const val TAG = "IncomingCalls"
        const val HANG_UP_MS = 1500L
    }
}
