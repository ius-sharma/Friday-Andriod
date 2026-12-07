package com.personal.friday.detox

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.util.Log
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.FridayOverlayService
import com.personal.friday.focus.FocusMode
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Counts the time spent in chosen apps and sends Sir home once a limit is used up.
 * Runs from the accessibility service, so it works even while Friday is off. Main thread only.
 */
object FridayDetoxManager {

    private const val TAG = "FridayDetox"
    private const val PREFS_NAME = "friday_prefs"
    private const val KEY_DETOX_ENABLED = "detox_enabled"
    private const val KEY_RULES = "detox_rules"

    // Written by the version that only knew Instagram
    private const val OLD_LOCKOUT_TIME = "detox_last_lockout_time"
    private const val OLD_ACCUMULATED = "detox_accumulated_time"
    private const val OLD_ACTIVE_DATE = "detox_last_active_date"

    const val INSTAGRAM = "com.instagram.android"
    const val DEFAULT_LIMIT_MINUTES = 10
    const val DEFAULT_LOCK_HOURS = 5
    val LIMIT_RANGE = 1..600

    private const val WARNING_MS = 60_000L
    private const val SPEECH_PAUSE_MS = 4500L

    private val handler = Handler(Looper.getMainLooper())
    private var rules: List<DetoxRule>? = null
    private var trackedPkg: String? = null
    private var sessionStart = 0L
    private var warnedPkg: String? = null
    private var lastKickoutSpeech = 0L

    private val heartbeat = object : Runnable {
        override fun run() {
            val context = anyContext() ?: return
            tick(context)
            if (trackedPkg != null) handler.postDelayed(this, 1000L)
        }
    }
    private val checkFront = Runnable { anyContext()?.let { onFront(it, frontPackage()) } }

    // --- Rules ---

    fun isDetoxEnabled(context: Context) = prefs(context).getBoolean(KEY_DETOX_ENABLED, true)

    fun setDetoxEnabled(context: Context, enabled: Boolean) {
        if (!enabled) stopTracking(context)
        prefs(context).edit().putBoolean(KEY_DETOX_ENABLED, enabled).apply()
        if (enabled) recheck()
    }

    fun rules(context: Context): List<DetoxRule> =
        rules ?: (readRules(context) ?: listOf(oldInstagramRule(context))).also { rules = it }

    fun setRule(context: Context, pkg: String, limitMinutes: Int, lockHours: Int? = null) {
        stopTracking(context)
        val old = rules(context).find { it.pkg == pkg }
        val hours = lockHours ?: old?.lockHours ?: DEFAULT_LOCK_HOURS
        val rule = (old ?: DetoxRule(pkg, limitMinutes, hours)).copy(limitMinutes = limitMinutes, lockHours = hours)
        saveRules(context, rules(context).filter { it.pkg != pkg } + rule)
        recheck()
    }

    fun removeRule(context: Context, pkg: String) {
        stopTracking(context)
        saveRules(context, rules(context).filter { it.pkg != pkg })
        recheck()
    }

    /** Opens every locked app again and starts its allowance over. */
    fun resetDetoxState(context: Context) {
        stopTracking(context)
        saveRules(context, rules(context).map { it.reset() })
        recheck()
    }

    /** Locking these could leave the phone unusable. */
    fun isProtected(context: Context, pkg: String): Boolean {
        val pm = context.packageManager
        val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val settings = pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
        val dialer = (context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage
        return pkg == context.packageName || pkg == home || pkg == settings || pkg == dialer || isPassingWindow(pkg)
    }

    fun appName(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        if (pkg == INSTAGRAM) "Instagram" else pkg
    }

    // --- Status ---

    fun lockLeft(rule: DetoxRule) = rule.lockLeft(System.currentTimeMillis())

    fun timeLeft(rule: DetoxRule) = rule.timeLeft(today(), if (rule.pkg == trackedPkg) sessionMs() else 0L)

    /** One line for the home screen: a locked app first, otherwise the app closest to its limit. */
    fun shortStatus(context: Context): String {
        val all = rules(context)
        val locked = all.filter { lockLeft(it) > 0 }
        val next = (locked.ifEmpty { all }).minByOrNull { if (locked.isEmpty()) timeLeft(it) else -lockLeft(it) } ?: return "No apps added"
        val name = appName(context, next.pkg)
        return when {
            locked.size > 1 -> "${locked.size} apps locked"
            locked.size == 1 -> "$name locked for ${shortTime(lockLeft(next))}"
            else -> "$name, ${shortTime(timeLeft(next))} left"
        }
    }

    /** What Friday says, and what her bubble shows. */
    fun statusSpeech(context: Context): Pair<String, String> {
        if (!isDetoxEnabled(context)) return "Sir, detox abhi band hai." to "Detox is off"
        val all = rules(context)
        if (all.isEmpty()) return "Sir, detox me abhi koi app nahi hai." to "No apps in detox"
        val spoken = all.joinToString(". ") { rule ->
            val name = appName(context, rule.pkg)
            val lock = lockLeft(rule)
            if (lock > 0) "$name ${spokenTime(lock)} ke liye lock hai" else "$name pe ${spokenTime(timeLeft(rule))} bache hain"
        }
        val shown = all.joinToString("\n") { rule ->
            val lock = lockLeft(rule)
            appName(context, rule.pkg) + if (lock > 0) " locked for ${shortTime(lock)}" else ", ${shortTime(timeLeft(rule))} left"
        }
        return "Sir, $spoken." to shown
    }

    // --- Tracking ---

    /**
     * Window events also come from toasts and popups of apps in the background. So the app that is
     * really in front is looked up shortly after, and once more for slow app launches.
     */
    fun onForegroundPackageChanged() {
        handler.removeCallbacks(checkFront)
        handler.postDelayed(checkFront, 200L)
        handler.postDelayed(checkFront, 900L)
    }

    fun onScreenOff(context: Context) = stopTracking(context)

    /** For moments without a window event, such as unlocking straight into an app. */
    fun recheck() = onForegroundPackageChanged()

    private fun onFront(context: Context, pkg: String?) {
        if (pkg == null || isPassingWindow(pkg)) return
        if (FocusMode.isBlocked(context, pkg) && !isProtected(context, pkg)) {
            stopTracking(context)
            sendHome(context)
            FocusMode.onBlocked(context, pkg)
            return
        }
        if (pkg == trackedPkg) return
        stopTracking(context)
        if (!isDetoxEnabled(context)) return
        val rule = rules(context).find { it.pkg == pkg } ?: return
        val lock = lockLeft(rule)
        if (lock > 0) {
            sendHome(context)
            announceLock(context, rule, lock)
        } else {
            trackedPkg = pkg
            sessionStart = SystemClock.elapsedRealtime()
            handler.removeCallbacks(heartbeat)
            handler.postDelayed(heartbeat, 1000L)
        }
    }

    private fun tick(context: Context) {
        val pkg = trackedPkg ?: return
        val isScreenOn = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive != false
        if (!isScreenOn) return stopTracking(context)
        val front = frontPackage()
        if (front != null && front != pkg && !isPassingWindow(front)) return onFront(context, front)

        val rule = rules(context).find { it.pkg == pkg } ?: return stopTracking(context)
        val left = timeLeft(rule)
        if (left <= 0L) {
            trackedPkg = null
            warnedPkg = null
            replaceRule(context, rule.lock(System.currentTimeMillis(), today()))
            sendHome(context)
            lastKickoutSpeech = SystemClock.elapsedRealtime()
            val name = appName(context, pkg)
            announce(
                "Sir, $name ka ${rule.limitMinutes} minute ka quota poora ho gaya. ${rule.lockHours} ghante ke liye band kar diya hai, focus wapas layein.",
                "$name locked for ${rule.lockHours} hours"
            )
        } else if (left <= WARNING_MS && rule.limitMinutes > 1 && warnedPkg != pkg) {
            warnedPkg = pkg
            FridayOverlayService.instance?.showWhisper("1 minute left on ${appName(context, pkg)}, Sir")
        }
    }

    private fun stopTracking(context: Context) {
        val pkg = trackedPkg ?: return
        val used = sessionMs()
        trackedPkg = null
        handler.removeCallbacks(heartbeat)
        rules(context).find { it.pkg == pkg }?.let { replaceRule(context, it.addUse(used, today())) }
        if (warnedPkg != pkg) warnedPkg = null
    }

    private fun sessionMs() = (SystemClock.elapsedRealtime() - sessionStart).coerceAtLeast(0L)

    private fun frontPackage(): String? =
        FridayAccessibilityService.instance?.frontPackage() ?: FridayAccessibilityService.currentForegroundPackage

    /** Keyboards, the notification shade and Friday's own bubble sit on top of an app without replacing it. */
    private fun isPassingWindow(pkg: String) =
        pkg == "android" || pkg == "com.android.systemui" || pkg.startsWith("com.personal.friday") ||
            pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains("permissioncontroller")

    private fun sendHome(context: Context) {
        val done = FridayAccessibilityService.instance?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ?: false
        if (done) return
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Could not go to the home screen", e)
        }
    }

    private fun announceLock(context: Context, rule: DetoxRule, left: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastKickoutSpeech < SPEECH_PAUSE_MS) return
        lastKickoutSpeech = now
        val name = appName(context, rule.pkg)
        announce("Sir, $name abhi lock hai. ${spokenTime(left)} baaki hain, focus mat bhatkaiye!", "$name locked for ${shortTime(left)}")
    }

    private fun announce(speech: String, whisper: String) {
        val overlay = FridayOverlayService.instance ?: return
        overlay.ttsManager.speak(speech)
        overlay.showWhisper(whisper)
    }

    // --- Storage ---

    private fun replaceRule(context: Context, rule: DetoxRule) =
        saveRules(context, rules(context).map { if (it.pkg == rule.pkg) rule else it })

    private fun saveRules(context: Context, newRules: List<DetoxRule>) {
        rules = newRules
        val json = JSONArray(newRules.map {
            JSONObject().put("pkg", it.pkg).put("limit", it.limitMinutes).put("lock", it.lockHours)
                .put("used", it.usedMs).put("day", it.usedOn).put("lockedAt", it.lockedAt)
        })
        prefs(context).edit().putString(KEY_RULES, json.toString()).apply()
    }

    private fun readRules(context: Context): List<DetoxRule>? {
        val stored = prefs(context).getString(KEY_RULES, null) ?: return null
        return try {
            val array = JSONArray(stored)
            (0 until array.length()).map { array.getJSONObject(it) }.map {
                DetoxRule(it.getString("pkg"), it.getInt("limit"), it.getInt("lock"), it.getLong("used"), it.getString("day"), it.getLong("lockedAt"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Saved detox rules cannot be read", e)
            null
        }
    }

    private fun oldInstagramRule(context: Context): DetoxRule = prefs(context).let { old ->
        DetoxRule(
            pkg = INSTAGRAM,
            limitMinutes = DEFAULT_LIMIT_MINUTES,
            lockHours = DEFAULT_LOCK_HOURS,
            usedMs = old.getLong(OLD_ACCUMULATED, 0L),
            usedOn = old.getString(OLD_ACTIVE_DATE, "").orEmpty(),
            lockedAt = old.getLong(OLD_LOCKOUT_TIME, 0L)
        )
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun anyContext(): Context? = FridayAccessibilityService.instance ?: FridayOverlayService.instance

    private fun today() = LocalDate.now().toString()

    private fun shortTime(ms: Long): String {
        val minutes = (ms + 59_999L) / 60_000L
        return if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "$minutes min"
    }

    private fun spokenTime(ms: Long): String {
        val minutes = (ms + 59_999L) / 60_000L
        val hours = minutes / 60
        return listOfNotNull(
            "$hours ghante".takeIf { hours > 0 },
            "${minutes % 60} minute".takeIf { minutes % 60 > 0 || hours == 0L }
        ).joinToString(" ")
    }
}
