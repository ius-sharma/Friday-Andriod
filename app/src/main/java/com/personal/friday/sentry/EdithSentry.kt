package com.personal.friday.sentry

import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import android.util.Log
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.FridayOverlayService
import com.personal.friday.college.CollegeMode
import com.personal.friday.focus.FocusMode
import com.personal.friday.privacy.ApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/** Edith: watches the screen while it is on and remarks on what Sir is doing. */
internal class EdithSentry(private val friday: FridayOverlayService) {

    var isEnabled = true

    /** Quiet while Sir works or sits in a lecture. */
    private val isWatching get() = isEnabled && !FocusMode.isActive(friday) && !CollegeMode.isQuietNow(friday)

    private var job: Job? = null
    private var cooldownUntil = 0L
    private var lastScreenHash = 0L
    private var lastPixelSum = 0L
    private var lastObservedAppPkg = ""
    private var lastAppChangeTimestamp = 0L
    private var lastObservedScreenSummary = ""

    fun stop() {
        Log.d("FridayOverwatch", "Screen locked/off. Halting all background screen captures.")
        job?.cancel()
        job = null
    }

    fun start() {
        job?.cancel()
        job = friday.scope.launch(Dispatchers.Default) {
            delay(2000)
            Log.i("FridayOverwatch", "Edith is active and monitoring screen!")

            while (isActive) {
                val powerManager = friday.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (powerManager?.isInteractive == false) {
                    Log.d("FridayOverwatch", "Screen inactive. Halting loop until screen ON.")
                    break
                }

                val foregroundPkg = friday.foreground.packageInFront()
                val isInReelApp = friday.reels.isReelApp(foregroundPkg)
                val isFridayApp = foregroundPkg?.startsWith("com.personal.friday") == true
                if (isInReelApp || isFridayApp) {
                    friday.reels.onInReelApp()
                    if (isInReelApp && friday.reels.isEnabled) {
                        friday.screenCapture?.captureScreen()?.let { frame ->
                            friday.reels.check(frame)
                            frame.recycle()
                        }
                    }
                } else {
                    friday.reels.onInOtherApp()
                }

                // --- AUTONOMOUS SENTRY SCREEN INSPECTION ---
                // Operates on all apps except the home screen and anything ScreenPrivacy marks as private
                var hasChanged = false
                val now = System.currentTimeMillis()
                if (isWatching && !friday.card.isVisible && now >= cooldownUntil && !friday.foreground.isUserOnHomeScreen() && friday.foreground.isScreenOpenToEdith() && !friday.whisper.showsPrivate) {
                    val captureManager = friday.screenCapture
                    if (captureManager != null) {
                        val bitmap = captureManager.captureFreshScreen()
                        if (bitmap != null) {
                            // Checked again because the user may have switched apps during the capture.
                            hasChanged = friday.foreground.isScreenOpenToEdith() && !friday.whisper.showsPrivate && hasScreenChangedSignificantly(bitmap)
                            if (hasChanged) {
                                Log.d("FridayOverwatch", "Screen content changed. Running Sentry AI scan on $foregroundPkg...")
                                val result = friday.geminiClient.analyzeOverwatchScreen(bitmap, foregroundPkg ?: "")
                                result.onSuccess { response ->
                                    val trimmed = response.trim()
                                    Log.i("FridayOverwatch", "AI Sentry remark: \"$trimmed\"")
                                    if (trimmed.isNotBlank() &&
                                        !trimmed.equals("PASS", ignoreCase = true) &&
                                        !trimmed.startsWith("PASS", ignoreCase = true)
                                    ) {
                                        withContext(Dispatchers.Main) {
                                            speakUp(trimmed)
                                        }
                                        cooldownUntil = System.currentTimeMillis() + 35_000L
                                    } else {
                                        cooldownUntil = System.currentTimeMillis() + 10_000L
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

    /** The bubble's fire always moves; counting it as a change would send Edith to Gemini nonstop. */
    private fun hasScreenChangedSignificantly(bitmap: Bitmap): Boolean {
        try {
            val thumb = Bitmap.createScaledBitmap(bitmap, 16, 16, false)
            var hash = 0L
            var pixelSum = 0L
            for (x in 0 until 16) {
                for (y in 0 until 16) {
                    if (friday.bubble.covers((x + 0.5f) * bitmap.width / 16, (y + 0.5f) * bitmap.height / 16)) continue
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

    private suspend fun checkAccessibilitySentry(pkg: String) {
        val a11y = FridayAccessibilityService.instance ?: return
        val (activePkg, summary) = a11y.extractActiveScreenSummary()
        val targetPkg = if (activePkg.isNotBlank()) activePkg else pkg
        if (targetPkg.isBlank() || friday.foreground.isUserOnHomeScreen() || !friday.foreground.isScreenOpenToEdith()) return

        val combined = "$targetPkg: $summary"
        if (combined == lastObservedScreenSummary || summary.length < 4) {
            return
        }
        lastObservedScreenSummary = combined
        Log.i("FridayOverwatch", "Accessibility Sentry triggered for: $targetPkg")

        val remark = generateAppAwareRemark(targetPkg, summary)
        if (!remark.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                if (isWatching && !friday.card.isVisible) {
                    cooldownUntil = System.currentTimeMillis() + 38_000L
                    speakUp(remark)
                }
            }
        }
    }

    fun onForegroundAppChanged(newPkg: String) {
        if (!isWatching || friday.card.isVisible) return
        val lower = newPkg.lowercase(Locale.ROOT)
        if (lower == friday.packageName.lowercase(Locale.ROOT) || lower.startsWith("com.personal.friday")) return
        if (lower.contains("launcher") || lower.contains("home") || lower.contains("quickstep")) return

        val now = System.currentTimeMillis()
        if (lower == lastObservedAppPkg && now - lastAppChangeTimestamp < 30_000L) {
            return
        }
        lastObservedAppPkg = lower
        lastAppChangeTimestamp = now

        if (now < cooldownUntil) return

        friday.scope.launch(Dispatchers.IO) {
            delay(1200) // Brief delay to let the user settle into the app
            if (!isWatching || friday.card.isVisible) return@launch
            val curr = FridayAccessibilityService.currentForegroundPackage?.lowercase(Locale.ROOT) ?: ""
            if (curr != lower && !curr.contains(lower) && !lower.contains(curr)) return@launch

            val (_, screenSummary) = FridayAccessibilityService.instance?.extractActiveScreenSummary() ?: Pair(lower, "")
            if (!friday.foreground.isScreenOpenToEdith()) return@launch
            val remark = generateAppAwareRemark(lower, screenSummary)
            if (!remark.isNullOrBlank()) {
                withContext(Dispatchers.Main) {
                    if (isWatching && !friday.card.isVisible) {
                        cooldownUntil = System.currentTimeMillis() + 38_000L
                        speakUp(remark)
                    }
                }
            }
        }
    }

    private suspend fun generateAppAwareRemark(pkg: String, screenSummary: String = ""): String? {
        val appName = getFriendlyAppName(pkg)
        if (ApiKeyStore.hasKey(friday)) {
            val contentDetails = if (screenSummary.isNotBlank()) " Visible on screen: '$screenSummary'." else ""
            val prompt = "Sir is currently using $appName ($pkg).$contentDetails Give a witty, sharp, loyal 1-sentence Stark AI tactical remark or observation in natural Hinglish (max 18 words). Address him strictly as 'Sir'. If mundane or blank, reply PASS."
            val res = friday.geminiClient.generateQuickTextRemark(prompt)
            if (res.isSuccess) {
                val text = res.getOrNull()?.trim() ?: ""
                if (text.isNotBlank() && !text.equals("PASS", ignoreCase = true) && !text.startsWith("PASS", ignoreCase = true)) {
                    return text
                }
            }
        }
        return AppRemarks.forApp(pkg, appName)
    }

    private fun getFriendlyAppName(pkg: String): String {
        return try {
            val appInfo = friday.packageManager.getApplicationInfo(pkg, 0)
            friday.packageManager.getApplicationLabel(appInfo).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    private fun speakUp(remark: String) {
        // Not over a call question; Sir may be answering it.
        if (friday.whisper.isAsking) return
        friday.pulseBubbleGlow()
        friday.say(remark)
    }
}
