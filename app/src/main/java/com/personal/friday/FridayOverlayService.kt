package com.personal.friday

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Point
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.personal.friday.assistant.QueryHandler
import com.personal.friday.assistant.VoiceQuestion
import com.personal.friday.briefing.NightRecap
import com.personal.friday.chat.ChatProxy
import com.personal.friday.college.CollegeMode
import com.personal.friday.focus.FocusMode
import com.personal.friday.notes.FridayNotes
import com.personal.friday.notifications.MessageReplies
import com.personal.friday.notifications.MessageUpdates
import com.personal.friday.overlay.BubbleWindow
import com.personal.friday.overlay.CardWindow
import com.personal.friday.overlay.WhisperWindow
import com.personal.friday.privacy.ApiKeyStore
import com.personal.friday.sentry.EdithSentry
import com.personal.friday.sentry.ForegroundApp
import com.personal.friday.sentry.ReelSentry
import com.personal.friday.telephony.IncomingCalls
import com.personal.friday.telephony.OutgoingCalls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Keeps Friday running: owns the overlays, the voice and the watchers, and connects them. */
class FridayOverlayService : Service() {

    internal val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    internal val handler = Handler(Looper.getMainLooper())

    internal lateinit var windowManager: WindowManager
    internal val screenSize = Point()

    internal lateinit var geminiClient: GeminiApiClient
    internal lateinit var speechManager: SpeechManager
    internal lateinit var ttsManager: TtsManager
    private lateinit var hotwordSpotter: HotwordSpotter
    private var isWakeWordEnabled = true
    private var activeMealType: String? = null

    @Volatile
    internal var screenCapture: ScreenCaptureManager? = null
        private set

    internal val bubble: BubbleWindow = BubbleWindow(this, onClick = ::onBubbleClicked, onMoved = { whisper.followBubble() })
    internal val whisper: WhisperWindow = WhisperWindow(this, bubble)
    internal val card = CardWindow(this)

    internal val foreground = ForegroundApp(this)
    internal val edith = EdithSentry(this)
    internal val reels = ReelSentry(this)
    internal val queries = QueryHandler(this)
    internal val question = VoiceQuestion(this)
    internal val outgoingCalls = OutgoingCalls(this)
    internal val replies = MessageReplies(this)
    internal val chatProxy = ChatProxy(this)
    internal val updates = MessageUpdates(this)
    private val incomingCalls = IncomingCalls(this)

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.d("FridayOverlayService", "Screen OFF: Entering True Auto-Sleep (Mic OFF, Sentry Loop Paused)")
                    com.personal.friday.detox.FridayDetoxManager.onScreenOff(this@FridayOverlayService)
                    updates.onScreenOff()
                    bubble.pause()
                    try {
                        hotwordSpotter.pause()
                    } catch (t: Throwable) {
                        Log.w("FridayOverlayService", "Error pausing hotword on screen off", t)
                    }
                    edith.stop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    Log.d("FridayOverlayService", "Screen ON: Resuming Wake Word & Sentry...")
                    bubble.resume()
                    if (isWakeWordEnabled && isRunning) {
                        handler.postDelayed({
                            startWakeWordListeningIfAllowed()
                        }, 400)
                    }
                    if (edith.isEnabled && isRunning) {
                        edith.start()
                    }
                }
                // Every minute, only while the phone is awake
                Intent.ACTION_TIME_TICK -> if (NightRecap.isDue(this@FridayOverlayService) &&
                    updates.canShow() && !ttsManager.isSpeaking && !FocusMode.isActive(this@FridayOverlayService)
                ) {
                    NightRecap.markGiven(this@FridayOverlayService)
                    queries.giveRecap(isAsked = false)
                }
                Intent.ACTION_USER_PRESENT -> {
                    Log.d("FridayOverlayService", "Device UNLOCKED: Checking for morning greeting...")
                    chatProxy.onUnlock()
                    val isBriefing = checkAndTriggerMorningGreeting(isManualTest = false)
                    updates.onUnlock(if (isBriefing) MessageUpdates.AFTER_BRIEFING_MS else MessageUpdates.UNLOCK_WAIT_MS)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i("FridayOverlayService", "FridayOverlayService onCreate starting...")
        isRunning = true
        instance = this
        try {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getSize(screenSize)

            val prefs = getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
            edith.isEnabled = prefs.getBoolean("overwatch_enabled", true)
            reels.isEnabled = prefs.getBoolean("doomscroll_enabled", true)
            isWakeWordEnabled = prefs.getBoolean("wakeword_enabled", true)

            geminiClient = GeminiApiClient(
                apiKeyProvider = {
                    ApiKeyStore.get(this)
                },
                userContextProvider = {
                    getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                        .getString("user_personal_context", null)
                },
                notesProvider = { FridayNotes.describe(this) }
            )

            ttsManager = TtsManager(this).apply {
                // Not aloud in a lecture.
                isMuted = { CollegeMode.isQuietNow(this@FridayOverlayService) && !updates.hasEarphones() }
                onSpeakingListener = { isSpeaking ->
                    bubble.setSpeaking(isSpeaking)
                    if (!isSpeaking) question.onFinishedSpeaking()
                }
            }

            speechManager = SpeechManager(
                context = this,
                onResult = { recognizedText, otherGuesses ->
                    queries.handle(recognizedText, otherGuesses)
                },
                onStatus = { status ->
                    card.setStatus(status)
                    if (!card.isVisible) {
                        showWhisper(status)
                    }
                },
                onError = { errorMsg ->
                    card.setStatus(errorMsg)
                    bubble.setListening(false)
                    if (!card.isVisible) {
                        showWhisper(errorMsg)
                    }
                }
            )

            hotwordSpotter = HotwordSpotter(
                context = this,
                onHotwordSpotted = { handleWakeWordTriggered() }
            )

            speechManager.onListeningStateChanged = { listening ->
                if (!listening) {
                    bubble.setListening(false)
                    handler.postDelayed({
                        startWakeWordListeningIfAllowed()
                    }, 650)
                }
            }

            createNotificationChannel()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }

            getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("friday_enabled", true)
                .apply()

            bubble.add()
            card.add()
            whisper.add()

            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIME_TICK)
            }
            registerReceiver(screenStateReceiver, screenFilter)

            startWakeWordListeningIfAllowed()
            edith.start()
            incomingCalls.startMonitoring()
            updates.start()
            chatProxy.start()
            FridayAlarmReceiver.restoreAll(this)
            try {
                com.personal.friday.meals.FridayMealScheduler.scheduleAllMeals(this)
            } catch (e: Exception) {
                Log.w("FridayOverlayService", "Failed to schedule meal alerts on start", e)
            }
            try {
                com.personal.friday.widget.FridayHudWidgetProvider.updateAllWidgets(this)
            } catch (_: Exception) {}
            Log.i("FridayOverlayService", "FridayOverlayService onCreate finished successfully!")
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "FATAL CRASH in FridayOverlayService onCreate", t)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i("FridayOverlayService", "onStartCommand received action: ${intent?.action}")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val fgsType = if (hasScreenCapture) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }
                startForeground(
                    NOTIFICATION_ID,
                    buildNotification(),
                    fgsType
                )
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }

            if (intent != null) {
                when (intent.action) {
                    ACTION_START_PROJECTION -> {
                        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra<Intent>(EXTRA_DATA)
                        }
                        if (resultCode != 0 && data != null) {
                            try {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                    startForeground(
                                        NOTIFICATION_ID,
                                        buildNotification(),
                                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                                    )
                                }
                                val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                val mediaProjection: MediaProjection? = projectionManager.getMediaProjection(resultCode, data)
                                if (mediaProjection != null) {
                                    screenCapture?.release()
                                    screenCapture = ScreenCaptureManager(this, mediaProjection, ::onScreenCaptureStopped)
                                    hasScreenCapture = true
                                    Log.i("FridayOverlayService", "ScreenCaptureManager initialized successfully! E.D.I.T.H. ARMED.")
                                    showWhisper("Edith is watching, Sir", 4000L)
                                    edith.start()
                                }
                            } catch (e: Exception) {
                                Log.e("FridayOverlayService", "Error initializing MediaProjection", e)
                            }
                        }
                    }
                    ACTION_UPDATE_OVERWATCH -> {
                        edith.isEnabled = intent.getBooleanExtra(EXTRA_OVERWATCH_ENABLED, true)
                        card.updateEdith()
                    }
                    ACTION_UPDATE_DOOMSCROLL -> {
                        reels.isEnabled = intent.getBooleanExtra(EXTRA_DOOMSCROLL_ENABLED, true)
                        card.updateReels()
                    }
                    ACTION_UPDATE_WAKEWORD -> {
                        isWakeWordEnabled = intent.getBooleanExtra(EXTRA_WAKEWORD_ENABLED, true)
                        if (isWakeWordEnabled) {
                            startWakeWordListeningIfAllowed()
                        } else {
                            hotwordSpotter.stop()
                        }
                    }
                    ACTION_TRIGGER_LISTENING -> {
                        handleWakeWordTriggered()
                    }
                    ACTION_TRIGGER_MORNING_GREETING -> {
                        checkAndTriggerMorningGreeting(isManualTest = true)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "FATAL in onStartCommand", t)
        }
        return START_STICKY
    }

    /** Android, the status bar chip or the lock screen ended the capture session. */
    private fun onScreenCaptureStopped(stopped: ScreenCaptureManager) {
        // A session that was already replaced also reports here; only the current one matters.
        if (screenCapture !== stopped) return
        screenCapture = null
        hasScreenCapture = false
        stopped.release()
        Log.i("FridayOverlayService", "Screen capture ended")
        val isScreenOn = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true
        if (isRunning && isScreenOn) showWhisper("Screen capture band ho gaya, Sir", 4000L)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Friday running",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shown while Friday is on"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Friday is on")
            .setContentText("Watching your back, Sir")
            .setSmallIcon(R.drawable.ic_friday_mark)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun handleWakeWordTriggered() {
        // Calling Friday's name stops a call she is about to place.
        outgoingCalls.close()
        hotwordSpotter.pause()
        pulseBubbleGlow()
        // Never open the typing card on wake word - keep screen and target app undisturbed!
        bubble.setListening(true)
        showWhisper("Listening, Sir")

        ttsManager.speak("Yes Sir?")
        // Wait 750ms so TTS finishes speaking "Yes Sir?" before SpeechRecognizer opens mic
        handler.postDelayed({
            if (isRunning) {
                speechManager.startListening()
            }
        }, 750)
    }

    internal fun listen() {
        hotwordSpotter.pause()
        bubble.setListening(true)
        speechManager.startListening()
    }

    private fun onBubbleClicked() {
        if (card.isVisible) card.hide() else card.show()
    }

    private fun startWakeWordListeningIfAllowed() {
        if (!isWakeWordEnabled) {
            hotwordSpotter.stop()
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w("FridayOverlayService", "Record audio permission not granted yet")
            return
        }
        if (speechManager.isListening()) {
            hotwordSpotter.pause()
            return
        }
        try {
            hotwordSpotter.start()
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "Failed to start hotword spotter", t)
        }
    }

    /** Returns whether the briefing starts now. */
    fun checkAndTriggerMorningGreeting(isManualTest: Boolean = false): Boolean {
        val prefs = getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("morning_greeting_enabled", true)
        if (!isEnabled && !isManualTest) {
            Log.d("FridayOverlayService", "Morning greeting is disabled in settings.")
            return false
        }

        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)

        val isMorning = hour in 5..11
        if (!isMorning && !isManualTest) {
            Log.d("FridayOverlayService", "Not morning hour ($hour:00). Skipping morning briefing.")
            return false
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val lastGreetDate = prefs.getString("last_morning_greet_date", "")

        if (lastGreetDate == today && !isManualTest) {
            Log.d("FridayOverlayService", "Morning greeting already delivered today ($today).")
            return false
        }

        if (!isManualTest) {
            prefs.edit().putString("last_morning_greet_date", today).apply()
        }

        Log.i("FridayOverlayService", "Giving the morning briefing")
        handler.post { queries.giveBriefing() }
        return true
    }

    // --- What the rest of the app calls ---

    val doomscrollReelCount get() = reels.count

    fun onReelDetected(pkg: String) = reels.onReelDetected(pkg)

    fun onForegroundAppChanged(newPkg: String) = edith.onForegroundAppChanged(newPkg)

    fun answerCallByMessage() = incomingCalls.answerByMessage()

    /** Returns false when [query] is not about calling someone. */
    fun startCall(query: String) = outgoingCalls.tryStart(query, queries.alternatives)

    fun pulseBubbleGlow() {
        bubble.pulse()
    }

    fun showWhisper(
        remark: String,
        durationMs: Long = 6500L,
        showCallActions: Boolean = false,
        showMealActions: Boolean = false
    ) = whisper.show(remark, durationMs, showCallActions, showMealActions)

    internal fun say(text: String) {
        showWhisper(text)
        ttsManager.speak(text)
    }

    /** For things Friday says unasked: silent when the phone is. */
    internal fun sayIfAllowed(text: String) {
        pulseBubbleGlow()
        showWhisper(text, 9000L)
        if (updates.mayTalk()) ttsManager.speak(text)
    }

    fun triggerMealAlert(mealType: String, dialogue: String) {
        activeMealType = mealType
        handler.post {
            pulseBubbleGlow()
            showWhisper(dialogue, durationMs = 15000L, showMealActions = true)
            ttsManager.speak(dialogue)
        }
    }

    internal fun finishMeal() = say("Great Sir! Core fuel replenished. Back to peak focus.")

    internal fun snoozeMeal() {
        activeMealType?.let { com.personal.friday.meals.FridayMealScheduler.snoozeMeal(this, it, 15) }
        say("Sir, 15 minute ka snooze set kar diya hai.")
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        outgoingCalls.close()
        chatProxy.close()
        bubble.pause()
        edith.stop()
        scope.cancel()

        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: Exception) {}
        incomingCalls.stopMonitoring()

        hotwordSpotter.stop()
        ttsManager.release()
        speechManager.release()
        screenCapture?.release()

        bubble.remove()
        card.remove()
        whisper.remove()

        instance = null
        hasScreenCapture = false
        try {
            com.personal.friday.widget.FridayHudWidgetProvider.updateAllWidgets(this)
        } catch (_: Exception) {}
    }

    companion object {
        var isRunning = false
        @Volatile
        var instance: FridayOverlayService? = null
            private set
        @Volatile
        var hasScreenCapture = false
            internal set

        const val CHANNEL_ID = "friday_overlay_channel"
        const val NOTIFICATION_ID = 4201
        const val ACTION_START_PROJECTION = "com.personal.friday.START_PROJECTION"
        const val ACTION_UPDATE_OVERWATCH = "com.personal.friday.ACTION_UPDATE_OVERWATCH"
        const val ACTION_UPDATE_DOOMSCROLL = "com.personal.friday.ACTION_UPDATE_DOOMSCROLL"
        const val ACTION_UPDATE_WAKEWORD = "com.personal.friday.ACTION_UPDATE_WAKEWORD"
        const val ACTION_TRIGGER_LISTENING = "com.personal.friday.ACTION_TRIGGER_LISTENING"
        const val ACTION_TRIGGER_MORNING_GREETING = "com.personal.friday.ACTION_TRIGGER_MORNING_GREETING"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA = "extra_data"
        const val EXTRA_OVERWATCH_ENABLED = "extra_overwatch_enabled"
        const val EXTRA_DOOMSCROLL_ENABLED = "extra_doomscroll_enabled"
        const val EXTRA_WAKEWORD_ENABLED = "extra_wakeword_enabled"
    }
}
