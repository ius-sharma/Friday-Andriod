package com.personal.friday.sentry

import android.graphics.Bitmap
import android.util.Log
import com.personal.friday.FridayOverlayService
import com.personal.friday.briefing.NightRecap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Counts reels and speaks up at ten. */
internal class ReelSentry(private val friday: FridayOverlayService) {

    var isEnabled = true
    var count = 0
        private set

    private var lastReelChangeTime = 0L
    private var hasCountedCurrentReel = false
    private var lastFingerprint: ReelFingerprint? = null
    private var leftAppAt = 0L
    private var doomscrollCooldownUntil = 0L
    private var lastReelDetectedTimestamp = 0L

    fun isReelApp(pkg: String?) = pkg != null && (pkg in REEL_PACKAGES || REEL_NAMES.any { it in pkg })

    fun onInReelApp() {
        leftAppAt = 0L
    }

    /** Fifteen minutes away from reels starts a new session. */
    suspend fun onInOtherApp() {
        val now = System.currentTimeMillis()
        if (leftAppAt == 0L) {
            leftAppAt = now
        } else if (now - leftAppAt > 15 * 60 * 1000L && count > 0) {
            count = 0
            lastFingerprint = null
            withContext(Dispatchers.Main) { friday.card.updateReels() }
        }
    }

    fun onReelDetected(pkg: String) {
        if (!isEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastReelDetectedTimestamp < 1200L) {
            Log.d("FridayDoomscroll", "Reel counted too rapidly (${now - lastReelDetectedTimestamp}ms), debouncing duplicate.")
            return
        }
        lastReelDetectedTimestamp = now
        NightRecap.countReel(friday)
        leftAppAt = 0L

        if (count >= 10) {
            count = 1
        } else {
            count++
        }
        Log.i("FridayDoomscroll", "Reel counted ($pkg): $count / 10")

        friday.handler.post {
            friday.card.updateReels(true)
            friday.pulseBubbleGlow()

            if (count >= 10) {
                if (now >= doomscrollCooldownUntil) {
                    doomscrollCooldownUntil = now + 45_000L
                    warn()
                }
            } else {
                if (!friday.card.isVisible) {
                    friday.showWhisper("Reel $count of 10", 2500L)
                }
            }
        }
    }

    suspend fun check(bitmap: Bitmap) {
        try {
            val currentFp = ReelFingerprint.of(bitmap)
            val prevFp = lastFingerprint
            val now = System.currentTimeMillis()

            if (prevFp == null) {
                lastFingerprint = currentFp
                lastReelChangeTime = now
                hasCountedCurrentReel = false
                withContext(Dispatchers.Main) {
                    friday.card.updateReels(true)
                }
                return
            }

            val (overlayDiff, videoDiff) = prevFp.differenceFrom(currentFp)
            val isSwipe = overlayDiff > 24.0f || (videoDiff > 42.0f && overlayDiff > 16.0f)

            if (isSwipe) {
                // User swiped to next reel
                lastFingerprint = currentFp
                lastReelChangeTime = now
                hasCountedCurrentReel = false
            } else {
                // User stayed on current reel
                val dwell = now - lastReelChangeTime
                if (dwell >= 3000L && !hasCountedCurrentReel) {
                    hasCountedCurrentReel = true
                    val pkg = friday.foreground.packageInFront() ?: "reel_app"
                    onReelDetected(pkg)
                }
            }
        } catch (e: Exception) {
            Log.e("FridayDoomscroll", "Error processing reel frame", e)
        }
    }

    private fun warn() {
        friday.pulseBubbleGlow()
        friday.showWhisper("10 reels ho gayi Sir, focus wapas laane ka time hai", 6500L)
        friday.ttsManager.speak("Sir, 10 reels complete ho chuki hain. Dopamine levels peak par hain, aapke real goals ko aapke focus ki zaroorat hai... phone side me rakhiye.")
    }

    private companion object {
        val REEL_PACKAGES = setOf(
            "com.instagram.android",
            "com.google.android.youtube",
            "com.facebook.katana",
            "com.facebook.lite",
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.snapchat.android"
        )
        val REEL_NAMES = listOf("instagram", "youtube", "tiktok", "musically")
    }
}
