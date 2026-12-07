package com.personal.friday

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.personal.friday.detox.FridayDetoxManager
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvGreeting: TextView
    private lateinit var btnOpenSettings: ImageButton
    private lateinit var systemStack: SystemStackView
    private lateinit var tvStackRead: TextView

    private lateinit var rowVoice: SystemRow
    private lateinit var rowEdith: SystemRow
    private lateinit var rowReels: SystemRow
    private lateinit var rowDetox: SystemRow
    private val rows get() = listOf(rowVoice, rowEdith, rowReels, rowDetox)

    private lateinit var tvBatteryPercent: TextView
    private lateinit var tvThermalStatus: TextView
    private lateinit var tvRamUsage: TextView
    private lateinit var tvRamState: TextView

    private lateinit var chipWhatsApp: View
    private lateinit var chipMusic: View
    private lateinit var chipAutoType: View
    private lateinit var chipSyncWidget: View

    private lateinit var btnStop: Button
    private lateinit var btnToggleService: Button

    private var selectedLayer: Int? = null
    private var isServiceRunning = false
    private var tts: TextToSpeech? = null
    private var isTtsReady = false

    private val telemetryHandler = Handler(Looper.getMainLooper())
    private val telemetryRunnable = object : Runnable {
        override fun run() {
            updateServiceStateUI()
            updateTelemetry()
            telemetryHandler.postDelayed(this, 1500L)
        }
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
            checkPermissionsAndStart()
        }
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            checkPermissionsAndStart()
        }
    }

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startFridayService(result.resultCode, result.data!!)
        } else {
            Toast.makeText(this, "Friday needs screen capture to start, Sir", Toast.LENGTH_SHORT).show()
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        if (permissions[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            com.personal.friday.widget.FridayHudWidgetProvider.triggerAsyncWeatherRefresh(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        initViews()
        initTts()
        updateDynamicGreeting()
        updateTelemetry()

        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationPermissionLauncher.launch(arrayOf(
                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            ))
        }
    }

    override fun onResume() {
        super.onResume()
        updateDynamicGreeting()
        updateServiceStateUI()
        updateTelemetry()
        telemetryHandler.removeCallbacks(telemetryRunnable)
        telemetryHandler.post(telemetryRunnable)
    }

    override fun onPause() {
        super.onPause()
        telemetryHandler.removeCallbacks(telemetryRunnable)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        updateServiceStateUI()
        updateTelemetry()
    }

    override fun onDestroy() {
        super.onDestroy()
        tts?.stop()
        tts?.shutdown()
    }

    private fun initViews() {
        tvTitle = findViewById(R.id.tvTitle)
        tvGreeting = findViewById(R.id.tvGreeting)
        btnOpenSettings = findViewById(R.id.btnOpenSettings)
        systemStack = findViewById(R.id.systemStack)
        tvStackRead = findViewById(R.id.tvStackRead)

        rowVoice = SystemRow(findViewById(R.id.rowVoice), "Voice", R.drawable.ic_sys_voice)
        rowEdith = SystemRow(findViewById(R.id.rowEdith), "Edith", R.drawable.ic_sys_edith)
        rowReels = SystemRow(findViewById(R.id.rowReels), "Reel guard", R.drawable.ic_sys_reels)
        rowDetox = SystemRow(findViewById(R.id.rowDetox), "Instagram detox", R.drawable.ic_sys_detox)

        tvBatteryPercent = findViewById(R.id.tvBatteryPercent)
        tvThermalStatus = findViewById(R.id.tvThermalStatus)
        tvRamUsage = findViewById(R.id.tvRamUsage)
        tvRamState = findViewById(R.id.tvRamState)

        chipWhatsApp = findViewById(R.id.chipWhatsApp)
        chipMusic = findViewById(R.id.chipMusic)
        chipAutoType = findViewById(R.id.chipAutoType)
        chipSyncWidget = findViewById(R.id.chipSyncWidget)

        btnStop = findViewById(R.id.btnStop)
        btnToggleService = findViewById(R.id.btnToggleService)

        // Settings Transition
        btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.slide_in_right, R.anim.slide_out_left)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(R.anim.slide_in_right, R.anim.slide_out_left)
            }
        }

        systemStack.onLayerSelected = { layer ->
            selectedLayer = layer
            updateStackRead()
        }
        systemStack.setOnClickListener {
            speak(if (FridayOverlayService.isRunning) "Online and ready, Sir." else "Standing by, Sir.")
        }

        rowVoice.root.setOnClickListener {
            val on = togglePref("wakeword_enabled")
            notifyService(FridayOverlayService.ACTION_UPDATE_WAKEWORD, FridayOverlayService.EXTRA_WAKEWORD_ENABLED, on)
            speak(if (on) "Wake word on, Sir." else "Wake word off, Sir.")
        }
        rowEdith.root.setOnClickListener {
            val on = togglePref("overwatch_enabled")
            notifyService(FridayOverlayService.ACTION_UPDATE_OVERWATCH, FridayOverlayService.EXTRA_OVERWATCH_ENABLED, on)
            speak(if (on) "Edith active, Sir." else "Edith paused, Sir.")
        }
        rowReels.root.setOnClickListener {
            if (!ensureAccessibility()) return@setOnClickListener
            val on = togglePref("doomscroll_enabled")
            notifyService(FridayOverlayService.ACTION_UPDATE_DOOMSCROLL, FridayOverlayService.EXTRA_DOOMSCROLL_ENABLED, on)
            speak(if (on) "Reel guard on, Sir." else "Reel guard paused, Sir.")
        }
        rowDetox.root.setOnClickListener {
            if (!ensureAccessibility()) return@setOnClickListener
            val on = !FridayDetoxManager.isDetoxEnabled(this)
            FridayDetoxManager.setDetoxEnabled(this, on)
            updateServiceStateUI()
            speak(if (on) "Detox on, Sir." else "Detox paused, Sir.")
        }
        rows.forEach { row ->
            row.root.setOnLongClickListener {
                startActivity(Intent(this, SettingsActivity::class.java))
                true
            }
        }

        // Quick Action Chips Clicks
        chipWhatsApp.setOnClickListener {
            try {
                val launchIntent = packageManager.getLaunchIntentForPackage("com.whatsapp")
                if (launchIntent != null) {
                    startActivity(launchIntent)
                    speak("Opening WhatsApp, Sir.")
                } else {
                    Toast.makeText(this, "WhatsApp is not installed", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open WhatsApp", Toast.LENGTH_SHORT).show()
            }
        }

        chipMusic.setOnClickListener {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=trending+music"))
                startActivity(intent)
                speak("Opening music, Sir.")
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open YouTube", Toast.LENGTH_SHORT).show()
            }
        }

        chipAutoType.setOnClickListener {
            val isA11yEnabled = isAccessibilityServiceEnabled()
            val msg = if (isA11yEnabled) {
                "Say 'type' and your message in any chat, Sir"
            } else {
                "Turn on Friday in Accessibility settings to use auto-type"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            speak(msg)
        }

        chipSyncWidget.setOnClickListener {
            com.personal.friday.widget.FridayHudWidgetProvider.triggerAsyncWeatherRefresh(this)
            Toast.makeText(this, "Refreshing the widget", Toast.LENGTH_SHORT).show()
            speak("Refreshing the widget, Sir.")
        }

        btnStop.setOnClickListener { stopFridayService() }
        btnToggleService.setOnClickListener {
            if (isServiceRunning && FridayOverlayService.hasScreenCapture) {
                stopFridayService()
            } else {
                checkPermissionsAndStart()
            }
        }
    }

    private fun speak(text: String) {
        if (isTtsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "home")
    }

    private fun togglePref(key: String): Boolean {
        val prefs = getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
        val newState = !prefs.getBoolean(key, true)
        prefs.edit().putBoolean(key, newState).apply()
        updateServiceStateUI()
        return newState
    }

    private fun notifyService(serviceAction: String, extra: String, enabled: Boolean) {
        if (!FridayOverlayService.isRunning) return
        startService(Intent(this, FridayOverlayService::class.java).apply {
            action = serviceAction
            putExtra(extra, enabled)
        })
    }

    /** Reel guard and detox read the foreground app through accessibility. */
    private fun ensureAccessibility(): Boolean {
        if (isAccessibilityServiceEnabled()) return true
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        Toast.makeText(this, "Turn on Friday here first", Toast.LENGTH_LONG).show()
        return false
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedServiceName = "$packageName/${FridayAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.contains(expectedServiceName) || enabledServices.contains(FridayAccessibilityService::class.java.simpleName)
    }

    private fun initTts() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                isTtsReady = true
            }
        }
    }

    private fun updateDynamicGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 5..11 -> "Good morning, Sir"
            in 12..16 -> "Good afternoon, Sir"
            in 17..21 -> "Good evening, Sir"
            in 22..23 -> "Late night, Sir"
            else -> "Still up, Sir"
        }
        tvGreeting.text = greeting
    }

    private fun updateTelemetry() {
        updateDynamicGreeting()

        // 1. Battery & Thermals
        try {
            val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val batteryStatus: Intent? = registerReceiver(null, batteryFilter)
            if (batteryStatus != null) {
                val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 0

                val tempTenths = batteryStatus.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
                val tempCelsius = tempTenths / 10.0f
                val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL

                val temperature = String.format(Locale.US, "%.1f°C", tempCelsius)
                tvBatteryPercent.text = "$batteryPct%"
                tvThermalStatus.text = if (isCharging) "$temperature, charging" else temperature
            }
        } catch (_: Exception) {}

        // 2. Memory
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            if (am != null) {
                am.getMemoryInfo(memInfo)
                val totalGb = memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)
                val availGb = memInfo.availMem / (1024.0 * 1024.0 * 1024.0)
                val usedGb = totalGb - availGb
                tvRamUsage.text = String.format(Locale.US, "%.1f GB", usedGb)
                tvRamState.text = if (memInfo.lowMemory) {
                    "Running low"
                } else {
                    String.format(Locale.US, "of %.1f GB used", totalGb)
                }
            }
        } catch (_: Exception) {}
    }

    private fun updateServiceStateUI() {
        isServiceRunning = FridayOverlayService.isRunning
        val running = isServiceRunning
        val hasCapture = FridayOverlayService.hasScreenCapture
        val hasAccessibility = isAccessibilityServiceEnabled()
        val prefs = getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
        val voice = prefs.getBoolean("wakeword_enabled", true)
        val edith = prefs.getBoolean("overwatch_enabled", true)
        val reels = prefs.getBoolean("doomscroll_enabled", true)
        val detox = FridayDetoxManager.isDetoxEnabled(this)

        tvTitle.text = when {
            !running -> "Friday is off"
            voice -> "Friday is listening"
            else -> "Friday is on"
        }

        rowVoice.show(
            enabled = voice,
            working = running && voice,
            state = when {
                !voice -> "Off"
                !running -> "Starts with Friday"
                else -> "Say “Friday” to wake it"
            }
        )
        rowEdith.show(
            enabled = edith,
            working = running && edith && (hasCapture || hasAccessibility),
            state = when {
                !edith -> "Off"
                !running -> "Starts with Friday"
                hasCapture -> "Watches the screen and comments"
                hasAccessibility -> "Reads text only, no screen capture"
                else -> "Needs screen capture"
            }
        )
        rowReels.show(
            enabled = reels,
            working = running && reels && hasAccessibility,
            state = when {
                !hasAccessibility -> "Needs accessibility access"
                !reels -> "Off"
                !running -> "Starts with Friday"
                else -> "${FridayOverlayService.instance?.doomscrollReelCount ?: 0} of 10 reels"
            }
        )
        // Detox runs from the accessibility service, so it works even while Friday is off.
        rowDetox.show(
            enabled = detox,
            working = detox && hasAccessibility,
            state = when {
                !hasAccessibility -> "Needs accessibility access"
                !detox -> "Off"
                else -> detoxState()
            }
        )

        systemStack.setActive(rows.map { it.working }.toBooleanArray())
        updateStackRead()

        val needsCapture = running && !hasCapture
        btnStop.visibility = if (needsCapture) View.VISIBLE else View.GONE
        btnToggleService.text = when {
            !running -> getString(R.string.start_service)
            needsCapture -> "Allow screen capture"
            else -> getString(R.string.stop_service)
        }
        val quiet = running && hasCapture
        btnToggleService.backgroundTintList =
            ColorStateList.valueOf(getColor(if (quiet) R.color.friday_raised else R.color.friday_text))
        btnToggleService.setTextColor(getColor(if (quiet) R.color.friday_text else R.color.friday_bg))
    }

    private fun detoxState(): String {
        val locked = FridayDetoxManager.getRemainingCooldownMillis(this)
        if (locked > 0L) {
            val minutes = (locked + 59_999L) / 60_000L
            return if (minutes >= 60) "Locked for ${minutes / 60}h ${minutes % 60}m" else "Locked for $minutes min"
        }
        val minutesLeft = (FridayDetoxManager.getRemainingUsageMillis(this) + 59_999L) / 60_000L
        return "$minutesLeft min left"
    }

    private fun updateStackRead() {
        val layer = selectedLayer
        tvStackRead.text = if (layer != null) rows[layer].name else "${rows.count { it.working }} of ${rows.size} on"
    }

    private fun checkPermissionsAndStart() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
            return
        }

        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }

        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun startFridayService(resultCode: Int, data: Intent) {
        getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("friday_enabled", true)
            .apply()

        val serviceIntent = Intent(this, FridayOverlayService::class.java).apply {
            action = FridayOverlayService.ACTION_START_PROJECTION
            putExtra(FridayOverlayService.EXTRA_RESULT_CODE, resultCode)
            putExtra(FridayOverlayService.EXTRA_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        systemStack.postDelayed({
            updateServiceStateUI()
            try {
                com.personal.friday.widget.FridayHudWidgetProvider.updateAllWidgets(this)
            } catch (_: Exception) {}
        }, 300)
    }

    private fun stopFridayService() {
        getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("friday_enabled", false)
            .apply()

        val serviceIntent = Intent(this, FridayOverlayService::class.java)
        stopService(serviceIntent)
        systemStack.postDelayed({
            updateServiceStateUI()
            try {
                com.personal.friday.widget.FridayHudWidgetProvider.updateAllWidgets(this)
            } catch (_: Exception) {}
        }, 300)
    }
}
