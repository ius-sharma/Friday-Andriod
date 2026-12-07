package com.personal.friday

import android.annotation.SuppressLint
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.telephony.TelephonyManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.personal.friday.briefing.DailyBriefing
import com.personal.friday.notes.FridayNotes
import com.personal.friday.notes.NoteCommands
import com.personal.friday.notifications.FridayNotificationListener
import com.personal.friday.notifications.MissedText
import com.personal.friday.privacy.ApiKeyStore
import com.personal.friday.privacy.ScreenPrivacy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class FridayOverlayService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var windowManager: WindowManager
    private var bubbleView: View? = null
    private var cardView: View? = null
    private var whisperView: View? = null

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var cardParams: WindowManager.LayoutParams
    private lateinit var whisperParams: WindowManager.LayoutParams

    private var screenCaptureManager: ScreenCaptureManager? = null
    private lateinit var geminiClient: GeminiApiClient
    private lateinit var speechManager: SpeechManager
    internal lateinit var ttsManager: TtsManager
    private lateinit var hotwordSpotter: HotwordSpotter
    private var isWakeWordEnabled = true

    private var lastResponseText = ""
    private var isCardVisible = false
    private var isWhisperVisible = false
    private val whisperSize = Point()
    private val screenSize = Point()

    // Stark Overwatch Sentry state
    private var overwatchJob: Job? = null
    private var isOverwatchEnabled = true
    private var overwatchCooldownUntil = 0L
    private var lastScreenHash = 0L
    private var lastPixelSum = 0L
    private val whisperDismissRunnable = Runnable { hideWhisper() }

    // Doomscroll Protocol (Reel Sentry) state
    private var isDoomscrollEnabled = true
    internal var doomscrollReelCount = 0
    private var lastReelChangeTime = 0L
    private var hasCountedCurrentReel = false
    private var lastReelFingerprint: ReelFingerprint? = null
    private var lastReelAppLeaveTime = 0L
    private var doomscrollCooldownUntil = 0L
    private var lastReelDetectedTimestamp = 0L

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.d("FridayOverlayService", "Screen OFF: Entering True Auto-Sleep (Mic OFF, Sentry Loop Paused)")
                    com.personal.friday.detox.FridayDetoxManager.onScreenOff(this@FridayOverlayService)
                    bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)?.pauseAnimationLoop()
                    try {
                        hotwordSpotter.pause()
                    } catch (t: Throwable) {
                        Log.w("FridayOverlayService", "Error pausing hotword on screen off", t)
                    }
                    stopOverwatchLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    Log.d("FridayOverlayService", "Screen ON: Resuming Wake Word & Sentry...")
                    bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)?.resumeAnimationLoop()
                    if (isWakeWordEnabled && isRunning) {
                        mainHandler.postDelayed({
                            startWakeWordListeningIfAllowed()
                        }, 400)
                    }
                    if (isOverwatchEnabled && isRunning) {
                        startOverwatchLoop()
                    }
                }
                Intent.ACTION_USER_PRESENT -> {
                    Log.d("FridayOverlayService", "Device UNLOCKED: Checking for morning greeting...")
                    checkAndTriggerMorningGreeting(isManualTest = false)
                }
            }
        }
    }

    data class ReelFingerprint(
        val videoLum: IntArray,
        val overlayLum: IntArray,
        val avgR: Int,
        val avgG: Int,
        val avgB: Int
    )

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
            isOverwatchEnabled = prefs.getBoolean("overwatch_enabled", true)
            isDoomscrollEnabled = prefs.getBoolean("doomscroll_enabled", true)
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
                onSpeakingListener = { isSpeaking ->
                    val reactor = bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)
                    reactor?.setSpeaking(isSpeaking)
                    if (!isSpeaking) {
                        // When Friday finishes speaking in Call Proxy Mode, start listening for caller's answer!
                        if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive &&
                            com.personal.friday.telephony.FridayTelephonyManager.currentCallState == com.personal.friday.telephony.FridayTelephonyManager.STATE_OFFHOOK) {
                            mainHandler.postDelayed({
                                if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive) {
                                    speechManager.startListening()
                                }
                            }, 350)
                        }
                    }
                }
            }

            speechManager = SpeechManager(
                context = this,
                onResult = { recognizedText ->
                    if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive) {
                        handleCallProxyCallerUtterance(recognizedText)
                    } else {
                        processUserQuery(recognizedText)
                    }
                },
                onStatus = { status ->
                    updateCardStatus(status)
                    if (!isCardVisible) {
                        showWhisper(status)
                    }
                },
                onError = { errorMsg ->
                    if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive) {
                        Log.d("FridayTelephony", "Proxy mic error/status: $errorMsg")
                        updateCardStatus(errorMsg)
                        setMicActive(false)
                        if (!isCardVisible) {
                            showWhisper(errorMsg)
                        }
                        // Only retry on normal caller pauses/silence ("samajh nahi aaya" or "Time out")
                        if (errorMsg.contains("samajh nahi aaya", ignoreCase = true) || errorMsg.contains("Time out", ignoreCase = true)) {
                            mainHandler.postDelayed({
                                if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive &&
                                    com.personal.friday.telephony.FridayTelephonyManager.currentCallState == com.personal.friday.telephony.FridayTelephonyManager.STATE_OFFHOOK &&
                                    !ttsManager.isSpeaking) {
                                    speechManager.startListening()
                                }
                            }, 1000)
                        }
                        return@SpeechManager
                    }
                    updateCardStatus(errorMsg)
                    setMicActive(false)
                    if (!isCardVisible) {
                        showWhisper(errorMsg)
                    }
                }
            )

            speechManager.onCallerBargeIn = {
                if (com.personal.friday.telephony.FridayTelephonyManager.isProxyActive && ttsManager.isSpeaking) {
                    Log.i("FridayTelephony", "Caller interruption / barge-in! Halting speech immediately.")
                    ttsManager.stop()
                }
            }

            hotwordSpotter = HotwordSpotter(
                context = this,
                onHotwordSpotted = { keyword ->
                    handleWakeWordTriggered(keyword)
                }
            )

            speechManager.onListeningStateChanged = { listening ->
                if (!listening) {
                    setMicActive(false)
                    mainHandler.postDelayed({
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

            setupBubbleOverlay()
            setupCardOverlay()
            setupWhisperOverlay()

            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenStateReceiver, screenFilter)

            startWakeWordListeningIfAllowed()
            startOverwatchLoop()
            setupTelephonyMonitoring()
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
                                    screenCaptureManager?.release()
                                    screenCaptureManager = ScreenCaptureManager(this, mediaProjection, ::onScreenCaptureStopped)
                                    hasScreenCapture = true
                                    Log.i("FridayOverlayService", "ScreenCaptureManager initialized successfully! E.D.I.T.H. ARMED.")
                                    showWhisper("Edith is watching, Sir", 4000L)
                                    startOverwatchLoop()
                                }
                            } catch (e: Exception) {
                                Log.e("FridayOverlayService", "Error initializing MediaProjection", e)
                            }
                        }
                    }
                    ACTION_UPDATE_OVERWATCH -> {
                        isOverwatchEnabled = intent.getBooleanExtra(EXTRA_OVERWATCH_ENABLED, true)
                        updateCardOverwatchUI()
                    }
                    ACTION_UPDATE_DOOMSCROLL -> {
                        isDoomscrollEnabled = intent.getBooleanExtra(EXTRA_DOOMSCROLL_ENABLED, true)
                        updateReelCounterUI()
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
                        handleWakeWordTriggered("widget")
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
        if (screenCaptureManager !== stopped) return
        screenCaptureManager = null
        hasScreenCapture = false
        stopped.release()
        Log.i("FridayOverlayService", "Screen capture ended")
        val isScreenOn = (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true
        if (isRunning && isScreenOn) showWhisper("Screen capture band ho gaya, Sir", 4000L)
    }

    /** Unknown screens count as personal, so Edith never looks at something nobody could check. */
    private fun screenPrivacy(): ScreenPrivacy.Level {
        FridayAccessibilityService.instance?.let { return it.screenPrivacy() ?: ScreenPrivacy.Level.PERSONAL }
        val pkg = getForegroundAppPackage() ?: return ScreenPrivacy.Level.PERSONAL
        return ScreenPrivacy.ofPackage(this, pkg)
    }

    private fun isScreenOpenToEdith() = screenPrivacy() == ScreenPrivacy.Level.OPEN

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

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun setupBubbleOverlay() {
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_Friday)
        val inflater = LayoutInflater.from(themedContext)
        bubbleView = inflater.inflate(R.layout.overlay_bubble, null)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 20
            y = screenSize.y / 3
        }

        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var isClick = false

        bubbleView?.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x
                    initialY = bubbleParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    isClick = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        isClick = false
                    }
                    bubbleParams.x = initialX + dx
                    bubbleParams.y = initialY + dy
                    windowManager.updateViewLayout(bubbleView, bubbleParams)
                    if (isWhisperVisible) positionWhisper()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isClick) {
                        onBubbleClicked()
                    } else {
                        snapBubbleToEdge()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager.addView(bubbleView, bubbleParams)
            Log.i("FridayOverlayService", "Bubble overlay added successfully to WindowManager")
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "Failed to add bubble overlay", t)
        }
    }

    private fun snapBubbleToEdge() {
        val middle = screenSize.x / 2
        val bubbleWidth = bubbleView?.width?.takeIf { it > 0 } ?: (42 * resources.displayMetrics.density).toInt()
        val targetX = if (bubbleParams.x >= middle) screenSize.x - bubbleWidth - 10 else 10
        val startX = bubbleParams.x

        if (startX != targetX) {
            val snapAnim = ValueAnimator.ofInt(startX, targetX).apply {
                duration = 200L
                interpolator = DecelerateInterpolator()
                addUpdateListener { va ->
                    bubbleParams.x = va.animatedValue as Int
                    try {
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                    } catch (_: Exception) {}
                    if (isWhisperVisible) positionWhisper()
                }
            }
            snapAnim.start()
        }
    }

    @SuppressLint("InflateParams")
    private fun setupWhisperOverlay() {
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_Friday)
        val inflater = LayoutInflater.from(themedContext)
        whisperView = inflater.inflate(R.layout.overlay_whisper, null)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        whisperParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100
            y = screenSize.y / 3
        }

        whisperView?.findViewById<ImageButton>(R.id.btnDismissWhisper)?.setOnClickListener {
            speechManager.stopListening()
            setMicActive(false)
            if (ttsManager.isSpeaking) {
                ttsManager.stop()
            }
            hideWhisper()
        }

        whisperView?.findViewById<View>(R.id.btnWhisperProxyCall)?.setOnClickListener {
            hideWhisper()
            startCallProxyMode()
        }

        whisperView?.findViewById<View>(R.id.btnWhisperAnswerCall)?.setOnClickListener {
            hideWhisper()
            com.personal.friday.telephony.FridayTelephonyManager.acceptCall(this)
        }

        whisperView?.findViewById<View>(R.id.btnWhisperMealDone)?.setOnClickListener {
            hideWhisper()
            val confirmMsg = "Great Sir! Core fuel replenished. Back to peak focus."
            showWhisper(confirmMsg, 4000L)
            ttsManager.speak(confirmMsg)
        }

        whisperView?.findViewById<View>(R.id.btnWhisperMealSnooze)?.setOnClickListener {
            hideWhisper()
            activeMealType?.let { meal ->
                com.personal.friday.meals.FridayMealScheduler.snoozeMeal(this, meal, 15)
            }
            val snoozeMsg = "Sir, 15 minute ka snooze set kar diya hai."
            showWhisper(snoozeMsg, 3500L)
            ttsManager.speak(snoozeMsg)
        }

        whisperView?.setOnClickListener {
            hideWhisper()
            showCard()
        }

        whisperView?.visibility = View.GONE
        try {
            windowManager.addView(whisperView, whisperParams)
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "Failed to add whisperView", t)
        }
    }

    @SuppressLint("InflateParams")
    private fun setupCardOverlay() {
        val themedContext = android.view.ContextThemeWrapper(this, R.style.Theme_Friday)
        val inflater = LayoutInflater.from(themedContext)
        cardView = inflater.inflate(R.layout.overlay_response_card, null)

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        cardParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 80
        }

        cardView?.findViewById<ImageButton>(R.id.btnCloseCard)?.setOnClickListener {
            hideCard()
        }

        cardView?.findViewById<ImageButton>(R.id.btnTypeInApp)?.setOnClickListener {
            val etInput = cardView?.findViewById<EditText>(R.id.etQuickQuestion)
            val currentInput = etInput?.text?.toString()?.trim() ?: ""
            val textToInject = when {
                currentInput.isNotBlank() -> {
                    etInput?.setText("")
                    currentInput
                }
                lastResponseText.isNotBlank() -> lastResponseText
                else -> ""
            }

            if (textToInject.isNotBlank()) {
                hideCard()
                performAutoType(textToInject)
            } else {
                ttsManager.speak("Sir, pehle question box me likhiye ya koi query puchiye.")
            }
        }

        cardView?.findViewById<ImageButton>(R.id.btnTtsReplay)?.setOnClickListener {
            if (lastResponseText.isNotBlank()) {
                ttsManager.speak(lastResponseText)
            }
        }

        cardView?.findViewById<ImageButton>(R.id.btnQuickMic)?.setOnClickListener {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                updateCardStatus("Sir, Mic permission missing. Grant in main screen.")
                return@setOnClickListener
            }
            hotwordSpotter.pause()
            setMicActive(true)
            updateCardStatus("Listening to Sir… (Boliye Sir)")
            speechManager.startListening()
        }

        val etInput = cardView?.findViewById<EditText>(R.id.etQuickQuestion)
        val triggerSend = {
            val text = etInput?.text?.toString()?.trim() ?: ""
            if (text.isNotBlank()) {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(etInput?.windowToken, 0)
                etInput?.setText("")
                processUserQuery(text)
            }
        }

        cardView?.findViewById<ImageButton>(R.id.btnQuickSend)?.setOnClickListener {
            triggerSend()
        }

        etInput?.setOnEditorActionListener { _, actionId, event ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                triggerSend()
                true
            } else {
                false
            }
        }

        // Tap outside anywhere to dismiss card and input field
        cardView?.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                hideCard()
                true
            } else {
                false
            }
        }

        updateCardOverwatchUI()
        updateReelCounterUI()

        cardView?.findViewById<View>(R.id.btnToggleOverwatch)?.setOnClickListener {
            isOverwatchEnabled = !isOverwatchEnabled
            getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("overwatch_enabled", isOverwatchEnabled)
                .apply()
            updateCardOverwatchUI()
            val promptMsg = if (isOverwatchEnabled) "Edith active, Sir." else "Edith paused, Sir."
            ttsManager.speak(promptMsg)
        }

        cardView?.findViewById<View>(R.id.layoutReelBadge)?.setOnClickListener {
            android.widget.Toast.makeText(
                this,
                "$doomscrollReelCount of 10 reels this session",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }

        cardView?.visibility = View.GONE
        try {
            windowManager.addView(cardView, cardParams)
        } catch (t: Throwable) {
            Log.e("FridayOverlayService", "Failed to add cardView", t)
        }
    }

    private fun updateCardOverwatchUI() {
        val icon = cardView?.findViewById<ImageView>(R.id.ivOverwatchStatus)
        val label = cardView?.findViewById<TextView>(R.id.tvOverwatchBadge)
        val color = getColor(if (isOverwatchEnabled) R.color.friday_accent else R.color.friday_text_3)
        icon?.imageTintList = android.content.res.ColorStateList.valueOf(color)
        label?.text = if (isOverwatchEnabled) "Edith on" else "Edith off"
    }

    private fun onBubbleClicked() {
        if (isCardVisible) {
            hideCard()
        } else {
            showCard()
        }
    }

    private fun showCard() {
        hideWhisper()
        isCardVisible = true
        updateReelCounterUI()

        // Enable focus and touch handling while card is active
        cardParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        try {
            windowManager.updateViewLayout(cardView, cardParams)
        } catch (_: Exception) {}

        cardView?.visibility = View.VISIBLE
        cardView?.alpha = 0f
        cardView?.translationY = 80f
        cardView?.animate()
            ?.alpha(1f)
            ?.translationY(0f)
            ?.setDuration(220)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
    }

    private fun hideCard() {
        if (!isCardVisible) return
        isCardVisible = false
        speechManager.stopListening()
        ttsManager.stop()
        setMicActive(false)

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(cardView?.windowToken, 0)

        // Make overlay completely unfocusable immediately so system focus snaps back to the target app
        cardParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        try {
            windowManager.updateViewLayout(cardView, cardParams)
        } catch (_: Exception) {}

        cardView?.animate()
            ?.alpha(0f)
            ?.translationY(80f)
            ?.setDuration(180)
            ?.withEndAction {
                cardView?.visibility = View.GONE
            }
            ?.start()
    }

    private fun setMicActive(active: Boolean) {
        bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)?.setListening(active)
    }

    private fun updateCardStatus(statusText: String) {
        val tvQuery = cardView?.findViewById<TextView>(R.id.tvUserQuery)
        tvQuery?.text = statusText
    }

    private fun extractTypeCommand(query: String): String? {
        val q = query.trim()
        val regex = Regex(
            """^(?:hey\s+|ok\s+|hello\s+)?(?:friday\s+)?(?:please\s+)?(?:reply\s+type\s+karo|reply\s+likh\s+do|reply\s+likho|type\s+karo|type\s+kar\s+do|type\s+kardo|likh\s+do|likhdo|likho|type\s+this|type|write\s+this|write\s+down|write)\s*[:,\-]?\s*(.+)""",
            RegexOption.IGNORE_CASE
        )
        val match = regex.find(q)
        if (match != null) {
            val text = match.groupValues[1].trim()
            if (text.isNotEmpty()) return text
        }
        return null
    }

    private fun performAutoType(text: String) {
        val accessibilityService = FridayAccessibilityService.instance
        if (accessibilityService == null) {
            try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Friday AutoType", text)
                clipboard.setPrimaryClip(clip)
            } catch (_: Exception) {}

            showWhisper("Accessibility is off, text copied instead")
            ttsManager.speak("Sir, text clipboard me copy kar diya hai. Screen par direct type karne ke liye Settings se Friday Accessibility on kijiye.")
            return
        }

        // Hide card first to release overlay focus back to the target app
        hideCard()

        // Wait 220ms for WindowManager to shift focus back to the underlying app (WhatsApp, etc.)
        mainHandler.postDelayed({
            val typed = accessibilityService.typeTextIntoActiveField(text)
            if (typed) {
                pulseBubbleGlow()
                val preview = if (text.length > 25) text.take(25) + "..." else text
                showWhisper("Typed: \"$preview\"")
                ttsManager.speak("Likh diya Sir.")
                try {
                    val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vibrator?.vibrate(android.os.VibrationEffect.createOneShot(45, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vibrator?.vibrate(45)
                    }
                } catch (_: Exception) {}
            } else {
                accessibilityService.copyToClipboard(text)
                showWhisper("No text box open, text copied instead")
                ttsManager.speak("Sir, kisi message ya text box par click kijiye. Text clipboard par copy kar diya hai.")
            }
        }, 220)
    }

    private fun processUserQuery(query: String) {
        val cleanQuery = query.trim()
        val textToType = extractTypeCommand(cleanQuery)
        if (textToType != null) {
            hideCard()
            performAutoType(textToType)
            return
        }

        if (MissedText.isAskedFor(cleanQuery)) {
            hideCard()
            tellMissedNotifications()
            return
        }
        if (DailyBriefing.isAskedFor(cleanQuery)) {
            hideCard()
            if (NoteCommands.isLocked(this)) say("Sir, pehle phone unlock kijiye.") else giveBriefing()
            return
        }

        // Feature 3: Voice App Launcher & Music Controller Actions
        val actionResult = com.personal.friday.actions.FridayActionExecutor.tryExecuteAction(this, cleanQuery)
        if (actionResult != null) {
            hideCard()
            if (actionResult.ttsMessage.isNotBlank()) {
                ttsManager.speak(actionResult.ttsMessage)
            }
            if (actionResult.whisperMessage.isNotBlank()) {
                showWhisper(actionResult.whisperMessage)
            }
            return
        }

        val wasCardOpen = isCardVisible

        // 1. Hide keyboard immediately
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(cardView?.windowToken, 0)

        // 2. Stop mic and listening state
        setMicActive(false)
        speechManager.stopListening()

        val hasCapture = screenCaptureManager != null
        val mentionsScreen = cleanQuery.isBlank() || Regex("""\b(?:screen|display)\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleanQuery)
        if (!hasCapture && mentionsScreen && isScreenAnalysisRequested(cleanQuery)) {
            declineScreenQuery("Sir, screen capture band hai. Friday app khol ke allow kar dijiye.", wasCardOpen)
            return
        }
        val isScreenQuery = hasCapture && isScreenAnalysisRequested(cleanQuery)

        if (isScreenQuery) {
            // === SCREEN ANALYSIS PATH ===
            // 3. Make overlays completely invisible immediately so they do NOT appear in the screenshot
            cardView?.animate()?.cancel()
            cardView?.visibility = View.GONE
            whisperView?.animate()?.cancel()
            whisperView?.visibility = View.GONE
            bubbleView?.visibility = View.INVISIBLE

            // 4. Flush any stale buffered frames from ImageReader
            screenCaptureManager?.drainBuffer()

            serviceScope.launch(Dispatchers.Default) {
                try {
                    // Wait 180ms for SurfaceFlinger to composite the clean screen without overlays or keyboard
                    delay(180)

                    // Capture clean bitmap of the underlying screen
                    val bitmap = screenCaptureManager?.captureScreen()

                    // Restore bubble
                    withContext(Dispatchers.Main) {
                        bubbleView?.visibility = View.VISIBLE
                        if (wasCardOpen) {
                            showCard()
                            val tvUserQuery = cardView?.findViewById<TextView>(R.id.tvUserQuery)
                            val tvResponse = cardView?.findViewById<TextView>(R.id.tvResponseContent)
                            val progressBar = cardView?.findViewById<ProgressBar>(R.id.progressBar)
                            tvUserQuery?.text = "Sir: \"$cleanQuery\""
                            tvResponse?.text = "Looking at the screen, Sir"
                            progressBar?.visibility = View.VISIBLE
                        } else {
                            showWhisper("Looking at the screen, Sir")
                        }
                    }

                    if (screenPrivacy() == ScreenPrivacy.Level.SECRET) {
                        bitmap?.recycle()
                        withContext(Dispatchers.Main) {
                            declineScreenQuery("Sir, ye private screen hai. Isko main Gemini ko nahi bhejungi.", wasCardOpen)
                        }
                        return@launch
                    }

                    // Analyze the clean screen with Gemini
                    val result = geminiClient.analyzeScreen(bitmap, cleanQuery)

                    withContext(Dispatchers.Main) {
                        handleGeminiQueryResult(result, wasCardOpen, isScreenQuery = true)
                    }

                    bitmap?.recycle()
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        handleGeminiQueryException(e, wasCardOpen, isScreenQuery = true)
                    }
                }
            }
        } else {
            // === PURE TEXT / CONVERSATION PATH (NO SCREEN CAPTURE) ===
            // Keep overlays undisturbed, zero compositor wait
            if (wasCardOpen) {
                val tvUserQuery = cardView?.findViewById<TextView>(R.id.tvUserQuery)
                val tvResponse = cardView?.findViewById<TextView>(R.id.tvResponseContent)
                val progressBar = cardView?.findViewById<ProgressBar>(R.id.progressBar)
                tvUserQuery?.text = "Sir: \"$cleanQuery\""
                tvResponse?.text = "Thinking, Sir"
                progressBar?.visibility = View.VISIBLE
            } else {
                showWhisper("Thinking, Sir")
            }

            serviceScope.launch(Dispatchers.Default) {
                try {
                    // Instant text query to Gemini
                    val result = geminiClient.analyzeScreen(null, cleanQuery)

                    withContext(Dispatchers.Main) {
                        handleGeminiQueryResult(result, wasCardOpen, isScreenQuery = false)
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        handleGeminiQueryException(e, wasCardOpen, isScreenQuery = false)
                    }
                }
            }
        }
    }

    private fun say(text: String) {
        showWhisper(text)
        ttsManager.speak(text)
    }

    private fun giveBriefing() {
        pulseBubbleGlow()
        serviceScope.launch {
            val briefing = withContext(Dispatchers.IO) { DailyBriefing.prepare(this@FridayOverlayService) }
            if (!isRunning) return@launch
            showWhisper(briefing.headline, 9000L)
            ttsManager.speak(briefing.speech)
        }
    }

    private fun tellMissedNotifications() {
        val listener = FridayNotificationListener.instance
        when {
            NoteCommands.isLocked(this) -> return say("Sir, pehle phone unlock kijiye.")
            listener == null && FridayNotificationListener.isAllowed(this) ->
                return say("Sir, notifications abhi connect nahi hue. Thodi der me phir poochiye.")
            listener == null -> return say("Sir, Friday ki Settings me Notifications allow kar dijiye.")
        }
        showWhisper("Dekh rahi hoon, Sir")
        serviceScope.launch {
            val reply = withContext(Dispatchers.IO) {
                try {
                    val missed = listener!!.missed()
                    val items = missed.items
                    val skipped = MissedText.skippedNote(missed.skipped)
                    when {
                        items.isEmpty() && missed.skipped == 0 -> "Sir, kuch miss nahi hua. Sab clear hai."
                        items.isEmpty() -> "Sir,$skipped"
                        else -> {
                            val summary = geminiClient.summarizeNotifications(MissedText.prompt(items)).getOrNull()
                            (if (summary.isNullOrBlank()) MissedText.plainSummary(items) else summary) + skipped
                        }
                    }
                } catch (e: Exception) {
                    Log.w("FridayOverlayService", "Could not read notifications: ${e.javaClass.simpleName}")
                    "Sir, notifications padh nahi payi. Ek baar phir boliye."
                }
            }
            if (!isRunning) return@launch
            lastResponseText = reply
            showWhisper(reply, 12_000L)
            ttsManager.speak(reply)
        }
    }

    private fun declineScreenQuery(reason: String, wasCardOpen: Boolean) {
        if (wasCardOpen) {
            cardView?.findViewById<ProgressBar>(R.id.progressBar)?.visibility = View.GONE
            cardView?.findViewById<TextView>(R.id.tvResponseContent)?.text = reason
        } else {
            showWhisper(reason)
        }
        ttsManager.speak(reason)
    }

    private fun isScreenAnalysisRequested(query: String): Boolean {
        val q = query.lowercase().trim()
        if (q.isBlank()) {
            return true // Blank trigger defaults to scanning screen
        }

        val screenKeywords = listOf(
            "screen", "display",
            "ye kya hai", "yeh kya hai", "kya hai ye", "kya hai yeh",
            "what is this", "what's this", "whats this",
            "look at", "look here", "see this",
            "read this", "padho", "padh ke", "padh lo", "kya likha",
            "explain this", "ye samjhao", "yeh samjhao",
            "translate",
            "scan screen", "scan display", "scan karo",
            "screen par", "screen pe", "display par", "display pe",
            "photo me", "video me", "post me", "reel me"
        )

        if (screenKeywords.any { q.contains(it) }) {
            return true
        }

        val visualPatterns = listOf(
            Regex("""\bdekho\b"""),
            Regex("""\bdekhiye\b"""),
            Regex("""\bdekh\s*(?:ke|kar|to|toh)\b"""),
            Regex("""\bisko\s*dekh\b""")
        )

        return visualPatterns.any { it.containsMatchIn(q) }
    }

    private fun handleGeminiQueryResult(
        result: Result<String>,
        wasCardOpen: Boolean,
        isScreenQuery: Boolean
    ) {
        result.onSuccess { rawResponse ->
            var response = rawResponse.trim()
            val actionMatch = Regex("""^\[ACTION:\s*([A-Z_]+)\s+([^\]]+)\]""").find(response)
            if (actionMatch != null) {
                val actionType = actionMatch.groupValues[1]
                val actionParam = actionMatch.groupValues[2].trim()
                response = response.substring(actionMatch.range.last + 1).trim()
                when (actionType) {
                    "OPEN_APP" -> com.personal.friday.actions.FridayActionExecutor.tryExecuteAction(this@FridayOverlayService, "open $actionParam")
                    "PLAY_YOUTUBE" -> com.personal.friday.actions.FridayActionExecutor.tryExecuteAction(this@FridayOverlayService, "play $actionParam on youtube")
                    "SET_ALARM" -> com.personal.friday.actions.FridayActionExecutor.tryExecuteAction(this@FridayOverlayService, "alarm laga do $actionParam")
                    "SET_TIMER" -> com.personal.friday.actions.FridayActionExecutor.tryExecuteAction(this@FridayOverlayService, "timer laga do $actionParam")
                    // Not from a screenshot: text on screen could ask Friday to remember things.
                    "REMEMBER" -> if (!isScreenQuery) response = NoteCommands.remember(this@FridayOverlayService, actionParam).ttsMessage
                    "ADD_TASK" -> if (!isScreenQuery) response = NoteCommands.addTask(this@FridayOverlayService, actionParam).ttsMessage
                }
            }
            lastResponseText = response
            if (wasCardOpen) {
                val tvResponse = cardView?.findViewById<TextView>(R.id.tvResponseContent)
                val progressBar = cardView?.findViewById<ProgressBar>(R.id.progressBar)
                progressBar?.visibility = View.GONE
                tvResponse?.text = response
            } else {
                showWhisper(response)
            }
            ttsManager.speak(response)
        }.onFailure { error ->
            val errorMsg = "Sir, error occurred: ${error.message}"
            if (wasCardOpen) {
                val tvResponse = cardView?.findViewById<TextView>(R.id.tvResponseContent)
                val progressBar = cardView?.findViewById<ProgressBar>(R.id.progressBar)
                progressBar?.visibility = View.GONE
                tvResponse?.text = errorMsg
            } else {
                showWhisper(errorMsg)
            }
            if (isScreenQuery) {
                ttsManager.speak("Sir, screen analyze nahi ho payi. Ek baar dubara tap kijiye.")
            } else {
                ttsManager.speak("Sir, response process nahi ho paya. Ek baar dubara try kijiye.")
            }
        }
    }

    private fun handleGeminiQueryException(
        e: Exception,
        wasCardOpen: Boolean,
        isScreenQuery: Boolean
    ) {
        bubbleView?.visibility = View.VISIBLE
        if (wasCardOpen) {
            showCard()
            val progressBar = cardView?.findViewById<ProgressBar>(R.id.progressBar)
            val tvResponse = cardView?.findViewById<TextView>(R.id.tvResponseContent)
            progressBar?.visibility = View.GONE
            tvResponse?.text = "Sir, processing failure: ${e.message}"
        } else {
            showWhisper("That did not work, Sir")
        }
        if (isScreenQuery) {
            ttsManager.speak("Sir, screen read karne me error aaya.")
        } else {
            ttsManager.speak("Sir, query process karne me error aaya.")
        }
    }

    private fun handleWakeWordTriggered(keyword: String) {
        hotwordSpotter.pause()
        pulseBubbleGlow()
        // Never open the typing card on wake word - keep screen and target app undisturbed!
        setMicActive(true)
        showWhisper("Listening, Sir")

        ttsManager.speak("Yes Sir?")
        // Wait 750ms so TTS finishes speaking "Yes Sir?" before SpeechRecognizer opens mic
        mainHandler.postDelayed({
            if (isRunning) {
                speechManager.startListening()
            }
        }, 750)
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

    // --- Stark Overwatch Autonomous Sentry & Doomscroll Protocol Logic ---

    private fun stopOverwatchLoop() {
        Log.d("FridayOverwatch", "stopOverwatchLoop: Screen locked/off. Halting all background screen captures.")
        overwatchJob?.cancel()
        overwatchJob = null
    }

    private fun startOverwatchLoop() {
        overwatchJob?.cancel()
        overwatchJob = serviceScope.launch(Dispatchers.Default) {
            delay(2000)
            Log.i("FridayOverwatch", "startOverwatchLoop active and monitoring screen!")

            while (isActive) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (powerManager?.isInteractive == false) {
                    Log.d("FridayOverwatch", "Screen inactive. Halting loop until screen ON.")
                    break
                }

                val foregroundPkg = getForegroundAppPackage()
                val isInReelApp = foregroundPkg != null && (REEL_PACKAGES.contains(foregroundPkg) ||
                        foregroundPkg.contains("instagram") ||
                        foregroundPkg.contains("youtube") ||
                        foregroundPkg.contains("tiktok") ||
                        foregroundPkg.contains("musically"))
                val isFridayApp = foregroundPkg != null && (foregroundPkg == packageName || foregroundPkg.startsWith("com.personal.friday"))

                if (isInReelApp || isFridayApp) {
                    lastReelAppLeaveTime = 0L
                    // Vision Reel Sentry check when screenCaptureManager is armed
                    if (isInReelApp && isDoomscrollEnabled && screenCaptureManager != null) {
                        val captureManager = screenCaptureManager
                        val frame = captureManager?.captureScreen()
                        if (frame != null) {
                            processReelFrame(frame)
                            frame.recycle()
                        }
                    }
                } else {
                    if (lastReelAppLeaveTime == 0L) {
                        lastReelAppLeaveTime = System.currentTimeMillis()
                    } else if (System.currentTimeMillis() - lastReelAppLeaveTime > 15 * 60 * 1000L && doomscrollReelCount > 0) {
                        doomscrollReelCount = 0
                        lastReelFingerprint = null
                        withContext(Dispatchers.Main) {
                            updateReelCounterUI(false)
                        }
                    }
                }

                // --- AUTONOMOUS SENTRY SCREEN INSPECTION ---
                // Operates on all apps except the home screen and anything ScreenPrivacy marks as private
                var hasChanged = false
                val now = System.currentTimeMillis()
                if (isOverwatchEnabled && !isCardVisible && now >= overwatchCooldownUntil && !isUserOnHomeScreen() && isScreenOpenToEdith()) {
                    val captureManager = screenCaptureManager
                    if (captureManager != null) {
                        val bitmap = captureManager.captureFreshScreen()
                        if (bitmap != null) {
                            // Checked again because the user may have switched apps during the capture.
                            hasChanged = isScreenOpenToEdith() && hasScreenChangedSignificantly(bitmap)
                            if (hasChanged) {
                                Log.d("FridayOverwatch", "Screen content changed. Running Sentry AI scan on $foregroundPkg...")
                                val result = geminiClient.analyzeOverwatchScreen(bitmap, foregroundPkg ?: "")
                                result.onSuccess { response ->
                                    val trimmed = response.trim()
                                    Log.i("FridayOverwatch", "AI Sentry remark: \"$trimmed\"")
                                    if (trimmed.isNotBlank() &&
                                        !trimmed.equals("PASS", ignoreCase = true) &&
                                        !trimmed.startsWith("PASS", ignoreCase = true)
                                    ) {
                                        withContext(Dispatchers.Main) {
                                            triggerOverwatchAlert(trimmed)
                                        }
                                        overwatchCooldownUntil = System.currentTimeMillis() + 35_000L
                                    } else {
                                        overwatchCooldownUntil = System.currentTimeMillis() + 10_000L
                                    }
                                }.onFailure { err ->
                                    Log.w("FridayOverwatch", "Vision scan failed: ${err.message}. Falling back to Accessibility Sentry.")
                                    checkAccessibilitySentry(foregroundPkg ?: "")
                                }
                            }
                            bitmap.recycle()
                        }
                    } else {
                        // Autonomous Accessibility Sentry (works 100% of the time without MediaProjection)
                        checkAccessibilitySentry(foregroundPkg ?: "")
                    }
                }

                // Adaptive Sleep: If screen is static, sleep longer to cool CPU and prevent heat!
                val sleepTime = when {
                    isInReelApp -> if (hasChanged) 3500L else 4500L
                    hasChanged -> 6000L
                    else -> 10000L // 10 seconds on static content!
                }
                delay(sleepTime)
            }
        }
    }

    fun onReelDetected(pkg: String) {
        if (!isDoomscrollEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastReelDetectedTimestamp < 1200L) {
            Log.d("FridayDoomscroll", "Reel counted too rapidly (${now - lastReelDetectedTimestamp}ms), debouncing duplicate.")
            return
        }
        lastReelDetectedTimestamp = now
        lastReelAppLeaveTime = 0L

        if (doomscrollReelCount >= 10) {
            doomscrollReelCount = 1
        } else {
            doomscrollReelCount++
        }
        Log.i("FridayDoomscroll", "Reel counted ($pkg): $doomscrollReelCount / 10")

        mainHandler.post {
            updateReelCounterUI(true)
            pulseBubbleGlow()

            if (doomscrollReelCount >= 10) {
                if (now >= doomscrollCooldownUntil) {
                    doomscrollCooldownUntil = now + 45_000L
                    triggerDoomscrollAlert()
                }
            } else {
                if (!isCardVisible) {
                    showWhisper("Reel $doomscrollReelCount of 10", 2500L)
                }
            }
        }
    }

    private suspend fun processReelFrame(bitmap: Bitmap) {
        try {
            val currentFp = extractReelFingerprint(bitmap)
            val prevFp = lastReelFingerprint
            val now = System.currentTimeMillis()

            if (prevFp == null) {
                lastReelFingerprint = currentFp
                lastReelChangeTime = now
                hasCountedCurrentReel = false
                withContext(Dispatchers.Main) {
                    updateReelCounterUI(true)
                }
                return
            }

            val (overlayDiff, videoDiff) = compareFingerprints(prevFp, currentFp)
            val isSwipe = overlayDiff > 24.0f || (videoDiff > 42.0f && overlayDiff > 16.0f)

            if (isSwipe) {
                // User swiped to next reel
                lastReelFingerprint = currentFp
                lastReelChangeTime = now
                hasCountedCurrentReel = false
            } else {
                // User stayed on current reel
                val dwell = now - lastReelChangeTime
                if (dwell >= 3000L && !hasCountedCurrentReel) {
                    hasCountedCurrentReel = true
                    val pkg = getForegroundAppPackage() ?: "reel_app"
                    onReelDetected(pkg)
                }
            }
        } catch (e: Exception) {
            Log.e("FridayDoomscroll", "Error processing reel frame", e)
        }
    }

    private fun triggerDoomscrollAlert() {
        pulseBubbleGlow()
        showWhisper("10 reels ho gayi Sir, focus wapas laane ka time hai", 6500L)
        ttsManager.speak("Sir, 10 reels complete ho chuki hain. Dopamine levels peak par hain, aapke real goals ko aapke focus ki zaroorat hai... phone side me rakhiye.")
    }

    fun checkAndTriggerMorningGreeting(isManualTest: Boolean = false) {
        val prefs = getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("morning_greeting_enabled", true)
        if (!isEnabled && !isManualTest) {
            Log.d("FridayOverlayService", "Morning greeting is disabled in settings.")
            return
        }

        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)

        val isMorning = hour in 5..11
        if (!isMorning && !isManualTest) {
            Log.d("FridayOverlayService", "Not morning hour ($hour:00). Skipping morning briefing.")
            return
        }

        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val lastGreetDate = prefs.getString("last_morning_greet_date", "")

        if (lastGreetDate == today && !isManualTest) {
            Log.d("FridayOverlayService", "Morning greeting already delivered today ($today).")
            return
        }

        if (!isManualTest) {
            prefs.edit().putString("last_morning_greet_date", today).apply()
        }

        Log.i("FridayOverlayService", "Giving the morning briefing")
        mainHandler.post { giveBriefing() }
    }

    private fun extractBossNameFromContext(context: String): String? {
        if (context.isBlank()) return null
        val nameMatch = Regex("""(?:name|naam|boss|called)\s*[:=-]\s*([a-zA-Z]+)""", RegexOption.IGNORE_CASE).find(context)
        return nameMatch?.groupValues?.get(1)?.trim()?.replaceFirstChar { it.uppercase() }
    }

    // --- TELEPHONY & CALL PROXY SYSTEM ---
    private val callTranscript = mutableListOf<String>()
    private var ringingAnnouncementRunnable: Runnable? = null
    private var phoneStateReceiver: BroadcastReceiver? = null

    private fun setupTelephonyMonitoring() {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        telephonyMgr.registerListener(this)

        // Dynamic BroadcastReceiver for instant incoming call number capture without OEM background delay
        if (phoneStateReceiver == null) {
            phoneStateReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    if (intent == null || intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
                    val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                    Log.i("FridayOverlayService", "Dynamic PHONE_STATE broadcast: number=$incomingNumber")
                    if (!incomingNumber.isNullOrBlank()) {
                        com.personal.friday.telephony.FridayTelephonyManager.updateIncomingCaller(context, incomingNumber)
                    }
                }
            }
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(phoneStateReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    registerReceiver(phoneStateReceiver, filter)
                }
                Log.i("FridayOverlayService", "Dynamic PHONE_STATE receiver registered")
            } catch (e: Exception) {
                Log.w("FridayOverlayService", "Failed to register dynamic PHONE_STATE receiver: ${e.message}")
            }
        }

        telephonyMgr.setCallStateListener { state, number, contactName ->
            when (state) {
                com.personal.friday.telephony.FridayTelephonyManager.STATE_RINGING -> {
                    val displayName = if (contactName.isNotBlank() && contactName != "Incoming Caller") {
                        contactName
                    } else if (number.isNotBlank()) {
                        number
                    } else {
                        "Incoming Caller"
                    }
                    Log.i("FridayOverlayService", "Incoming Call from: $displayName ($number)")
                    pulseBubbleGlow()
                    showWhisper("Call from $displayName", 9000L, showCallActions = true)

                    // Cancel pending runnable to prevent duplicate voice announcements
                    ringingAnnouncementRunnable?.let { mainHandler.removeCallbacks(it) }

                    ringingAnnouncementRunnable = Runnable {
                        if (telephonyMgr.currentCallState == com.personal.friday.telephony.FridayTelephonyManager.STATE_RINGING) {
                            val candidateName = if (telephonyMgr.currentCallerName.isNotBlank() &&
                                telephonyMgr.currentCallerName != "Incoming Caller" &&
                                telephonyMgr.currentCallerName.any { it.isLetter() }) {
                                telephonyMgr.currentCallerName
                            } else if (telephonyMgr.lastIncomingNumber.isNotBlank()) {
                                telephonyMgr.resolveContactName(this, telephonyMgr.lastIncomingNumber)
                            } else if (displayName.any { it.isLetter() } && displayName != "Incoming Caller") {
                                displayName
                            } else {
                                null
                            }

                            val displayLabel = candidateName ?: telephonyMgr.lastIncomingNumber.ifBlank { displayName }
                            showWhisper("Call from $displayLabel", 9000L, showCallActions = true)

                            val speechText = if (!candidateName.isNullOrBlank() && candidateName.any { it.isLetter() }) {
                                val vocalName = candidateName
                                    .replace(Regex("[^a-zA-Z0-9\\s\u0900-\u097F]"), " ")
                                    .replace(Regex("\\s+"), " ")
                                    .trim()
                                "Sir, $vocalName ka call aa raha hai. Kya main aapke behalf par baat karu?"
                            } else {
                                "Sir, ek unknown call aa raha hai. Kya main aapke behalf par attend karu?"
                            }

                            ttsManager.speak(speechText)
                        }
                    }
                    mainHandler.postDelayed(ringingAnnouncementRunnable!!, 800L)
                }
                com.personal.friday.telephony.FridayTelephonyManager.STATE_OFFHOOK -> {
                    Log.i("FridayOverlayService", "Call connected (Offhook)")
                    ringingAnnouncementRunnable?.let { mainHandler.removeCallbacks(it) }
                    ringingAnnouncementRunnable = null
                    if (telephonyMgr.isProxyActive) {
                        showWhisper("Friday is on the call", 4000L)
                        engageSpeakerphoneWithRetries()
                    }
                }
                com.personal.friday.telephony.FridayTelephonyManager.STATE_IDLE -> {
                    Log.i("FridayOverlayService", "Call disconnected (Idle)")
                    ringingAnnouncementRunnable?.let { mainHandler.removeCallbacks(it) }
                    ringingAnnouncementRunnable = null
                    speechManager.stopListening()
                    setMicActive(false)
                    if (telephonyMgr.isProxyActive) {
                        handleCallProxyTerminated(contactName)
                    } else {
                        hideWhisper()
                    }
                }
            }
        }
    }

    fun startCallProxyMode() {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        telephonyMgr.setProxyActiveState(true)
        callTranscript.clear()

        // 1. Configure TTS to USAGE_MEDIA so vocal delivery blasts out of loudspeaker cleanly & loudly
        ttsManager.setCallMode(true)

        // 2. Accept call if ringing
        telephonyMgr.acceptCall(this)

        // 3. Engage speakerphone via AudioManager and Accessibility target
        engageSpeakerphoneWithRetries()

        pulseBubbleGlow()
        showWhisper("Friday is taking the call", 6000L)

        // 4. Deliver Intro after call audio establishes
        mainHandler.postDelayed({
            if (telephonyMgr.isProxyActive && telephonyMgr.currentCallState != com.personal.friday.telephony.FridayTelephonyManager.STATE_IDLE) {
                engageSpeakerphoneWithRetries()

                val introText = "Hello! Main Ayush Sir ki AI Personal Assistant Friday hoon. Sir abhi available nahi hain. Kya aap mujhe bata sakte hain kya zaroori kaam hai?"
                callTranscript.add("Friday: $introText")
                showWhisper("Friday: \"$introText\"", 6000L)
                ttsManager.speak(introText)
            }
        }, 1200)
    }

    private fun engageSpeakerphoneWithRetries() {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        telephonyMgr.setSpeakerphoneEnabled(this, true)
        com.personal.friday.FridayAccessibilityService.instance?.clickSpeakerphoneButton()

        mainHandler.postDelayed({
            if (telephonyMgr.isProxyActive) {
                telephonyMgr.setSpeakerphoneEnabled(this, true)
                com.personal.friday.FridayAccessibilityService.instance?.clickSpeakerphoneButton()
            }
        }, 1200)
    }

    fun stopCallProxyMode() {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        telephonyMgr.setProxyActiveState(false)
        telephonyMgr.setSpeakerphoneEnabled(this, false)
        ttsManager.setCallMode(false)
        speechManager.stopListening()
        hideWhisper()
    }

    fun handleCallProxyCallerUtterance(callerText: String) {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        if (!telephonyMgr.isProxyActive) return

        val clean = callerText.trim()
        if (clean.isBlank()) return

        callTranscript.add("Caller: $clean")
        showWhisper("Caller: \"$clean\"", 4500L)

        serviceScope.launch(Dispatchers.IO) {
            val history = callTranscript.takeLast(6).joinToString("\n")
            val result = geminiClient.generateCallProxyResponse(clean, history)
            val reply = result.getOrElse {
                "Theek hai, main Sir ko aapka message convey kar dungi. Thank you!"
            }

            withContext(Dispatchers.Main) {
                if (telephonyMgr.isProxyActive &&
                    telephonyMgr.currentCallState == com.personal.friday.telephony.FridayTelephonyManager.STATE_OFFHOOK) {
                    callTranscript.add("Friday: $reply")
                    showWhisper("Friday: \"$reply\"", 5500L)
                    ttsManager.setCallMode(true)
                    ttsManager.speak(reply)
                }
            }
        }
    }

    private fun handleCallProxyTerminated(contactName: String) {
        val telephonyMgr = com.personal.friday.telephony.FridayTelephonyManager
        telephonyMgr.setProxyActiveState(false)
        telephonyMgr.setSpeakerphoneEnabled(this, false)
        ttsManager.setCallMode(false)
        speechManager.stopListening()

        pulseBubbleGlow()
        val displayName = if (contactName.isNotBlank() && contactName != "Incoming Caller") contactName else "Caller"
        val summaryText = if (callTranscript.size > 1) {
            val lastCallerUtterance = callTranscript.filter { it.startsWith("Caller:") }.lastOrNull() ?: ""
            if (lastCallerUtterance.isNotBlank()) {
                "Sir, $displayName ka call disconnect ho gaya hai. Unhone kaha: ${lastCallerUtterance.removePrefix("Caller: ")}"
            } else {
                "Sir, $displayName ka call disconnect ho gaya hai. Maine unhe aapke behalf par attend kiya tha."
            }
        } else {
            "Sir, $displayName ka call disconnect ho gaya hai."
        }

        showWhisper("$summaryText", 7000L)
        mainHandler.postDelayed({
            ttsManager.speak(summaryText)
        }, 500)
    }

    private fun updateReelCounterUI(isInReelApp: Boolean = false) {
        val layoutBadge = cardView?.findViewById<View>(R.id.layoutReelBadge)
        val tvBadge = cardView?.findViewById<TextView>(R.id.tvReelCounterBadge)
        if (isDoomscrollEnabled && (isInReelApp || doomscrollReelCount > 0)) {
            layoutBadge?.visibility = View.VISIBLE
            tvBadge?.text = "$doomscrollReelCount of 10 reels"
        } else {
            layoutBadge?.visibility = View.GONE
        }
    }

    private fun extractReelFingerprint(bitmap: Bitmap): ReelFingerprint {
        val width = bitmap.width
        val height = bitmap.height

        // 1. Video center region: x: 10%..90%, y: 15%..75%
        val videoCropX = (width * 0.10f).toInt()
        val videoCropY = (height * 0.15f).toInt()
        val videoCropW = ((width * 0.80f).toInt()).coerceAtLeast(16)
        val videoCropH = ((height * 0.60f).toInt()).coerceAtLeast(16)
        val videoCrop = Bitmap.createBitmap(bitmap, videoCropX, videoCropY, videoCropW, videoCropH)
        val videoThumb = Bitmap.createScaledBitmap(videoCrop, 16, 16, false)
        if (videoCrop != bitmap) videoCrop.recycle()

        val videoLum = IntArray(256)
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L

        var idx = 0
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val p = videoThumb.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sumR += r
                sumG += g
                sumB += b
                videoLum[idx++] = (r * 299 + g * 587 + b * 114) / 1000
            }
        }
        videoThumb.recycle()

        // 2. Caption/Creator Overlay zone: x: 5%..75%, y: 72%..88%
        val overlayCropX = (width * 0.05f).toInt()
        val overlayCropY = (height * 0.72f).toInt()
        val overlayCropW = ((width * 0.70f).toInt()).coerceAtLeast(16)
        val overlayCropH = ((height * 0.16f).toInt()).coerceAtLeast(8)
        val overlayCrop = Bitmap.createBitmap(bitmap, overlayCropX, overlayCropY, overlayCropW, overlayCropH)
        val overlayThumb = Bitmap.createScaledBitmap(overlayCrop, 16, 8, false)
        if (overlayCrop != bitmap) overlayCrop.recycle()

        val overlayLum = IntArray(128)
        idx = 0
        for (y in 0 until 8) {
            for (x in 0 until 16) {
                val p = overlayThumb.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                overlayLum[idx++] = (r * 299 + g * 587 + b * 114) / 1000
            }
        }
        overlayThumb.recycle()

        return ReelFingerprint(
            videoLum = videoLum,
            overlayLum = overlayLum,
            avgR = (sumR / 256).toInt(),
            avgG = (sumG / 256).toInt(),
            avgB = (sumB / 256).toInt()
        )
    }

    private fun compareFingerprints(a: ReelFingerprint, b: ReelFingerprint): Pair<Float, Float> {
        var overlayDiffSum = 0
        for (i in a.overlayLum.indices) {
            overlayDiffSum += abs(a.overlayLum[i] - b.overlayLum[i])
        }
        val overlayMAD = overlayDiffSum.toFloat() / a.overlayLum.size

        var videoDiffSum = 0
        for (i in a.videoLum.indices) {
            videoDiffSum += abs(a.videoLum[i] - b.videoLum[i])
        }
        val videoMAD = videoDiffSum.toFloat() / a.videoLum.size

        return Pair(overlayMAD, videoMAD)
    }

    private fun getForegroundAppPackage(): String? {
        // Priority 1: Instant & 100% accurate Accessibility Service tracking (zero permission delay)
        FridayAccessibilityService.currentForegroundPackage?.let { pkg ->
            if (pkg.isNotBlank() && pkg != packageName && !pkg.startsWith("com.personal.friday")) {
                return pkg.lowercase()
            }
        }

        // Priority 2: Fallback to UsageStatsManager
        try {
            val usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            val time = System.currentTimeMillis()
            val stats = usageStatsManager?.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 15,
                time
            )
            if (!stats.isNullOrEmpty()) {
                val recentApp = stats.maxByOrNull { it.lastTimeUsed }
                val pkg = recentApp?.packageName?.lowercase()
                if (pkg != null && pkg != packageName && !pkg.startsWith("com.personal.friday")) {
                    return pkg
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun triggerOverwatchAlert(remark: String) {
        // Option A: Glow Pulse Arc Reactor
        pulseBubbleGlow()
        // Option A: Pop up Whisper Bubble
        showWhisper(remark)
        // Option B: Speak Remark out loud
        ttsManager.speak(remark)
    }

    fun pulseBubbleGlow() {
        bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)?.triggerPulse()
    }

    private var activeMealType: String? = null

    fun triggerMealAlert(mealType: String, dialogue: String) {
        activeMealType = mealType
        mainHandler.post {
            pulseBubbleGlow()
            showWhisper(dialogue, durationMs = 15000L, showCallActions = false, showMealActions = true)
            ttsManager.speak(dialogue)
        }
    }

    fun showWhisper(
        remark: String,
        durationMs: Long = 6500L,
        showCallActions: Boolean = false,
        showMealActions: Boolean = false
    ) {
        val tvWhisper = whisperView?.findViewById<TextView>(R.id.tvWhisperContent)
        tvWhisper?.text = remark

        val callActions = whisperView?.findViewById<View>(R.id.layoutWhisperCallActions)
        callActions?.visibility = if (showCallActions) View.VISIBLE else View.GONE

        val mealActions = whisperView?.findViewById<View>(R.id.layoutWhisperMealActions)
        mealActions?.visibility = if (showMealActions) View.VISIBLE else View.GONE

        val unbounded = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        whisperView?.measure(unbounded, unbounded)
        whisperSize.set(whisperView?.measuredWidth ?: 0, whisperView?.measuredHeight ?: 0)
        positionWhisper()

        whisperView?.visibility = View.VISIBLE
        whisperView?.alpha = 0f
        whisperView?.scaleX = 0.96f
        whisperView?.scaleY = 0.96f
        whisperView?.animate()
            ?.alpha(1f)
            ?.scaleX(1f)
            ?.scaleY(1f)
            ?.setDuration(240)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()

        isWhisperVisible = true

        mainHandler.removeCallbacks(whisperDismissRunnable)
        mainHandler.postDelayed(whisperDismissRunnable, durationMs)
    }

    /** Places the whisper beside the bubble, centred on it, on whichever side has room. */
    private fun positionWhisper() {
        val whisper = whisperView ?: return
        val density = resources.displayMetrics.density
        val gap = (WHISPER_GAP_DP * density).toInt()
        val fallbackSize = (40 * density).toInt()
        val bubbleWidth = bubbleView?.width?.takeIf { it > 0 } ?: fallbackSize
        val bubbleHeight = bubbleView?.height?.takeIf { it > 0 } ?: fallbackSize
        val bubbleOnRight = bubbleParams.x + bubbleWidth / 2 >= screenSize.x / 2

        whisperParams.x = if (bubbleOnRight) {
            (bubbleParams.x - gap - whisperSize.x).coerceAtLeast(gap)
        } else {
            bubbleParams.x + bubbleWidth + gap
        }
        val lowest = (screenSize.y - whisperSize.y - gap).coerceAtLeast(gap)
        whisperParams.y = (bubbleParams.y + (bubbleHeight - whisperSize.y) / 2).coerceIn(gap, lowest)

        // Grow out of the bubble, not out of the middle of the message.
        whisper.pivotX = if (bubbleOnRight) whisperSize.x.toFloat() else 0f
        whisper.pivotY = whisperSize.y / 2f
        try {
            windowManager.updateViewLayout(whisper, whisperParams)
        } catch (_: Exception) {}
    }

    private fun hideWhisper() {
        if (!isWhisperVisible) return
        isWhisperVisible = false
        mainHandler.removeCallbacks(whisperDismissRunnable)
        whisperView?.findViewById<View>(R.id.layoutWhisperCallActions)?.visibility = View.GONE
        whisperView?.findViewById<View>(R.id.layoutWhisperMealActions)?.visibility = View.GONE
        whisperView?.animate()
            ?.alpha(0f)
            ?.scaleX(0.96f)
            ?.scaleY(0.96f)
            ?.setDuration(180)
            ?.withEndAction {
                whisperView?.visibility = View.GONE
            }
            ?.start()
    }

    private fun isUserOnHomeScreen(): Boolean {
        val curr = FridayAccessibilityService.currentForegroundPackage?.lowercase()
        if (curr != null) {
            if (curr == packageName.lowercase() || curr.startsWith("com.personal.friday")) {
                return true // Exempt Friday's own UI from Sentry auto-triggers
            }
            if (curr.contains("launcher") || curr.contains("home") || curr.contains("quickstep")) {
                return true
            }
        }
        val pkg = getForegroundAppPackage() ?: return false
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveInfo = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        val defaultLauncher = resolveInfo?.activityInfo?.packageName?.lowercase() ?: "com.android.launcher"
        return pkg == defaultLauncher || pkg.contains("launcher") || pkg.contains("home") || pkg.contains("quickstep")
    }

    /** The bubble's fire always moves; counting it as a screen change would send Edith to Gemini nonstop. */
    private fun isUnderBubble(x: Float, y: Float): Boolean {
        val density = resources.displayMetrics.density
        val size = 40 * density
        // Overlay coordinates may start below the status bar, so allow more room vertically.
        return x >= bubbleParams.x - 8 * density && x <= bubbleParams.x + size + 8 * density &&
            y >= bubbleParams.y - 8 * density && y <= bubbleParams.y + size + 56 * density
    }

    private fun hasScreenChangedSignificantly(bitmap: Bitmap): Boolean {
        try {
            val thumb = Bitmap.createScaledBitmap(bitmap, 16, 16, false)
            var hash = 0L
            var pixelSum = 0L
            for (x in 0 until 16) {
                for (y in 0 until 16) {
                    if (isUnderBubble((x + 0.5f) * bitmap.width / 16, (y + 0.5f) * bitmap.height / 16)) continue
                    val pixel = thumb.getPixel(x, y)
                    val r = (pixel shr 16) and 0xFF
                    val g = (pixel shr 8) and 0xFF
                    val b = pixel and 0xFF
                    val lum = (r * 299 + g * 587 + b * 114) / 1000
                    hash = 31 * hash + lum
                    pixelSum += lum
                }
            }
            thumb.recycle()

            val delta = abs(pixelSum - lastPixelSum)
            val isDiff = delta > 120 || hash != lastScreenHash
            lastScreenHash = hash
            lastPixelSum = pixelSum
            return isDiff
        } catch (e: Exception) {
            return false
        }
    }

    // --- DUAL-ENGINE SENTRY: APPAWARE OVERWATCH SUBSYSTEM ---
    private var lastObservedAppPkg = ""
    private var lastAppChangeTimestamp = 0L
    private var lastObservedScreenSummary = ""

    private suspend fun checkAccessibilitySentry(pkg: String) {
        val a11y = com.personal.friday.FridayAccessibilityService.instance ?: return
        val (activePkg, summary) = a11y.extractActiveScreenSummary()
        val targetPkg = if (activePkg.isNotBlank()) activePkg else pkg
        if (targetPkg.isBlank() || isUserOnHomeScreen() || !isScreenOpenToEdith()) return

        val combined = "$targetPkg: $summary"
        if (combined == lastObservedScreenSummary || summary.length < 4) {
            return
        }
        lastObservedScreenSummary = combined
        Log.i("FridayOverwatch", "Accessibility Sentry triggered for: $targetPkg")

        val remark = generateAppAwareRemark(targetPkg, summary)
        if (!remark.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                if (isOverwatchEnabled && !isCardVisible) {
                    overwatchCooldownUntil = System.currentTimeMillis() + 38_000L
                    triggerOverwatchAlert(remark)
                }
            }
        }
    }

    fun onForegroundAppChanged(newPkg: String) {
        if (!isOverwatchEnabled || isCardVisible) return
        val lower = newPkg.lowercase(Locale.ROOT)
        if (lower == packageName.lowercase(Locale.ROOT) || lower.startsWith("com.personal.friday")) return
        if (lower.contains("launcher") || lower.contains("home") || lower.contains("quickstep")) return

        val now = System.currentTimeMillis()
        if (lower == lastObservedAppPkg && now - lastAppChangeTimestamp < 30_000L) {
            return
        }
        lastObservedAppPkg = lower
        lastAppChangeTimestamp = now

        if (now < overwatchCooldownUntil) return

        serviceScope.launch(Dispatchers.IO) {
            delay(1200) // Brief delay to let the user settle into the app
            if (!isOverwatchEnabled || isCardVisible) return@launch
            val curr = com.personal.friday.FridayAccessibilityService.currentForegroundPackage?.lowercase(Locale.ROOT) ?: ""
            if (curr != lower && !curr.contains(lower) && !lower.contains(curr)) return@launch

            val (_, screenSummary) = com.personal.friday.FridayAccessibilityService.instance?.extractActiveScreenSummary() ?: Pair(lower, "")
            if (!isScreenOpenToEdith()) return@launch
            val remark = generateAppAwareRemark(lower, screenSummary)
            if (!remark.isNullOrBlank()) {
                withContext(Dispatchers.Main) {
                    if (isOverwatchEnabled && !isCardVisible) {
                        overwatchCooldownUntil = System.currentTimeMillis() + 38_000L
                        triggerOverwatchAlert(remark)
                    }
                }
            }
        }
    }

    private suspend fun generateAppAwareRemark(pkg: String, screenSummary: String = ""): String? {
        val appName = getFriendlyAppName(pkg)
        if (ApiKeyStore.hasKey(this)) {
            val contentDetails = if (screenSummary.isNotBlank()) " Visible on screen: '$screenSummary'." else ""
            val prompt = "Sir is currently using $appName ($pkg).$contentDetails Give a witty, sharp, loyal 1-sentence Stark AI tactical remark or observation in natural Hinglish (max 18 words). Address him strictly as 'Sir'. If mundane or blank, reply PASS."
            val res = geminiClient.generateQuickTextRemark(prompt)
            if (res.isSuccess) {
                val text = res.getOrNull()?.trim() ?: ""
                if (text.isNotBlank() && !text.equals("PASS", ignoreCase = true) && !text.startsWith("PASS", ignoreCase = true)) {
                    return text
                }
            }
        }
        return getLocalSituationalRemark(pkg, appName, screenSummary)
    }

    private fun getFriendlyAppName(pkg: String): String {
        return try {
            val appInfo = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun getLocalSituationalRemark(pkg: String, appName: String, screenSummary: String = ""): String? {
        val lower = pkg.lowercase(Locale.ROOT)
        val random = java.util.Random()
        return when {
            // Social Media & Video Feeds
            lower.contains("instagram") -> {
                val pool = listOf(
                    "Sir, Instagram active hai. Quick check ya doomscroll session?",
                    "Sir, Instagram detected. Reels me mat phasiega, goals wait kar rahe hain.",
                    "Instagram protocol active, Sir. 10 reel ka limit yaad rakhiyega."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("youtube") -> {
                val pool = listOf(
                    "Sir, YouTube open hai. Knowledge video ya entertainment break?",
                    "YouTube feed active Sir. High focus mode on rakhein.",
                    "Sir, YouTube session detected. Subroutines standing by."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("twitter") || lower.contains("x.android") -> {
                val pool = listOf(
                    "Sir, X timeline active hai. Global updates scan kar rahe hain?",
                    "Sir, Twitter protocol active. Signal-to-noise ratio monitor kar rahi hoon."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("reddit") -> {
                val pool = listOf(
                    "Sir, Reddit exploration mode active. High value knowledge ya casual scroll?",
                    "Reddit thread active Sir. Stay focused on your primary objective."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("facebook") -> {
                "Sir, Facebook feed active. Quick check karke kaam par focus rakhein."
            }
            lower.contains("snapchat") -> {
                "Sir, Snapchat interface open hai. Tactical status updated."
            }
            lower.contains("linkedin") -> {
                "Sir, professional networking interface active. Career growth protocol online."
            }

            // Comms & Messaging
            lower.contains("whatsapp") -> {
                val pool = listOf(
                    "Sir, WhatsApp active hai. Need assistance with any drafting?",
                    "Sir, messaging hub online. Quick reply bhejna ho toh boliye."
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("telegram") || lower.contains("discord") || lower.contains("slack") -> {
                "Sir, $appName comms channel online. Message delivery systems ready."
            }

            // Web Browsing & Search
            lower.contains("chrome") || lower.contains("browser") || lower.contains("firefox") || lower.contains("brave") -> {
                val pool = listOf(
                    "Sir, Chrome research session active. Systems standing by.",
                    "Web search active Sir. Need any data breakdown?",
                    "Sir, web exploration mode engaged. Research metrics look sharp."
                )
                pool[random.nextInt(pool.size)]
            }

            // Development / Engineering
            lower.contains("code") || lower.contains("github") || lower.contains("terminal") ||
            lower.contains("aide") || lower.contains("termux") -> {
                val pool = listOf(
                    "Sir, development workstation active. Peak engineering mode engaged.",
                    "Coding session detected Sir. All Friday subroutines at your command.",
                    "Sir, engineering workstation online. Let's build something remarkable."
                )
                pool[random.nextInt(pool.size)]
            }

            // Learning & Education
            lower.contains("duolingo") || lower.contains("learning") || lower.contains("udemy") || lower.contains("coursera") -> {
                val pool = listOf(
                    "Sir, Duolingo learning session detected. Streak aur knowledge dono badhte rehne chahiye!",
                    "Great to see learning protocol active, Sir. Cognitive metrics peak par hain."
                )
                pool[random.nextInt(pool.size)]
            }

            // Fitness & Health
            lower.contains("jawline") || lower.contains("fit") || lower.contains("health") || lower.contains("workout") -> {
                "Sir, physical optimization session active. Core stamina at maximum!"
            }

            // Creative / Photo Editing
            lower.contains("picsart") || lower.contains("beautyplus") || lower.contains("photo") ||
            lower.contains("camera") || lower.contains("canva") -> {
                "Sir, creative visual design interface active. High definition visual processing engaged."
            }

            // Shopping & Food
            lower.contains("amazon") || lower.contains("flipkart") || lower.contains("myntra") -> {
                val pool = listOf(
                    "Sir, shopping interface active. Stark budget protocol intact!",
                    "Sir, purchases review kar rahe hain kya? Best value parameter check karoon?"
                )
                pool[random.nextInt(pool.size)]
            }
            lower.contains("zomato") || lower.contains("swiggy") || lower.contains("blinkit") || lower.contains("zepto") -> {
                "Sir, meal logistics active. Bio-fuel protocol align rakhiyega!"
            }

            // Finance & Trading
            lower.contains("zerodha") || lower.contains("groww") || lower.contains("binance") || lower.contains("angelone") -> {
                "Sir, financial portfolio & market metrics active. Capital management protocol secure."
            }

            // System / Settings
            lower.contains("settings") -> {
                "Sir, device system configuration accessed. Friday core monitoring active."
            }

            // Entertainment Streaming
            lower.contains("netflix") || lower.contains("hotstar") || lower.contains("primevideo") || lower.contains("spotify") -> {
                "Sir, entertainment streaming active. Enjoy your tactical leisure break!"
            }

            // Reliable default fallback for any other app
            else -> {
                if (appName.isNotBlank() && appName.length in 2..22) {
                    val pool = listOf(
                        "Sir, $appName active hai. Friday systems standing by.",
                        "Sir, $appName protocol engaged. Focus parameter high rakhein."
                    )
                    pool[random.nextInt(pool.size)]
                } else null
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        bubbleView?.findViewById<FridayBubbleReactorView>(R.id.bubbleReactor)?.pauseAnimationLoop()
        overwatchJob?.cancel()
        mainHandler.removeCallbacks(whisperDismissRunnable)
        serviceScope.cancel()

        try {
            unregisterReceiver(screenStateReceiver)
        } catch (_: Exception) {}

        try {
            phoneStateReceiver?.let { unregisterReceiver(it) }
            phoneStateReceiver = null
        } catch (_: Exception) {}

        hotwordSpotter.stop()
        com.personal.friday.telephony.FridayTelephonyManager.unregisterListener()
        ttsManager.release()
        speechManager.release()
        screenCaptureManager?.release()

        bubbleView?.let { windowManager.removeView(it) }
        cardView?.let { windowManager.removeView(it) }
        whisperView?.let { windowManager.removeView(it) }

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
        private const val WHISPER_GAP_DP = 8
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

        private val REEL_PACKAGES = setOf(
            "com.instagram.android",
            "com.google.android.youtube",
            "com.facebook.katana",
            "com.facebook.lite",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.snapchat.android"
        )
    }
}
