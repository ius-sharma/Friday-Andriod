package com.personal.friday.focus

import android.app.NotificationManager
import android.app.NotificationManager.Policy
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.FridayAlarmReceiver
import com.personal.friday.FridayOverlayService
import com.personal.friday.briefing.NightRecap
import com.personal.friday.briefing.RecapText
import com.personal.friday.detox.FridayDetoxManager
import com.personal.friday.notifications.FridayNotificationListener

/**
 * A stretch of work: chosen apps stay shut and notifications are silent. Calls still ring and VIPs get through.
 * The state is on disk and an alarm ends it, so it survives Friday being killed. Main thread only.
 */
internal object FocusMode {

    /** Shut unless Sir chooses his own list. */
    val OFTEN_DISTRACTING = setOf(
        "com.google.android.youtube", "com.instagram.android", "com.facebook.katana", "com.snapchat.android",
        "com.twitter.android", "com.reddit.frontpage", "com.netflix.mediaclient", "in.startv.hotstar"
    )

    private const val TAG = "FocusMode"
    private const val START = "focus_start"
    private const val END = "focus_end"
    private const val BLOCKED = "focus_blocked"
    private const val APPS = "focus_apps"
    private const val SILENCED = "focus_silenced"
    private const val OLD_POLICY = "focus_old_policy"
    private const val SPEECH_PAUSE_MS = 4500L
    private var lastSpeech = 0L

    fun isActive(context: Context) = prefs(context).getLong(END, 0L) > System.currentTimeMillis()

    fun apps(context: Context): Set<String> = prefs(context).getStringSet(APPS, null)?.toSet()
        ?: (OFTEN_DISTRACTING + FridayDetoxManager.rules(context).map { it.pkg })
            .filter { context.packageManager.getLaunchIntentForPackage(it) != null }.toSet()

    fun setApps(context: Context, apps: Set<String>) {
        prefs(context).edit().putStringSet(APPS, apps).apply()
        FridayDetoxManager.recheck()
    }

    fun isBlocked(context: Context, pkg: String) = isActive(context) && pkg in apps(context)

    /** Carries out a spoken command and returns what Friday says. */
    fun run(context: Context, intent: FocusIntent): String = when (intent) {
        is FocusIntent.Start -> start(context, intent.minutes)
        FocusIntent.Stop -> if (isActive(context)) finish(context) else "Sir, focus mode chalu nahi hai."
        FocusIntent.Status ->
            if (isActive(context)) "Sir, focus ke ${RecapText.duration(minutesLeft(context))} baaki hain." else "Sir, focus mode chalu nahi hai."
    }

    private fun start(context: Context, minutes: Int): String {
        val now = System.currentTimeMillis()
        val end = now + minutes * 60_000L
        if (!isActive(context)) prefs(context).edit().putLong(START, now).putInt(BLOCKED, 0).apply()
        prefs(context).edit().putLong(END, end).apply()
        FridayAlarmReceiver.setFocusEnd(context, end)
        val isSilent = silence(context)
        FridayDetoxManager.recheck()

        val problems = listOfNotNull(
            "Accessibility band hai, isliye apps lock nahi hongi.".takeIf { FridayAccessibilityService.instance == null },
            "Notifications chup nahi kar payi.".takeIf { !isSilent }
        )
        return "Theek hai Sir, ${RecapText.duration(minutes)} focus. " +
            problems.joinToString(" ").ifEmpty { "${apps(context).size} apps band hain, sirf calls aur VIP aayenge." }
    }

    /** The alarm went off, or the phone restarted. */
    fun onTimeCheck(context: Context) {
        val end = prefs(context).getLong(END, 0L)
        when {
            end == 0L -> return
            end > System.currentTimeMillis() -> FridayAlarmReceiver.setFocusEnd(context, end)
            else -> {
                val report = finish(context)
                FridayOverlayService.instance?.sayIfAllowed(report)
            }
        }
    }

    private fun finish(context: Context): String {
        val prefs = prefs(context)
        val start = prefs.getLong(START, 0L)
        val done = ((minOf(System.currentTimeMillis(), prefs.getLong(END, 0L)) - start) / 60_000L).toInt().coerceAtLeast(0)
        val blocked = prefs.getInt(BLOCKED, 0)
        prefs.edit().remove(END).apply()
        unsilence(context)
        NightRecap.addFocus(context, done)
        val chats = FridayNotificationListener.instance?.chats().orEmpty().count { it.time > start }
        return listOfNotNull(
            "Sir, ${RecapText.duration(done)} focus kiya.",
            if (blocked == 0) "Ek baar bhi bhatke nahi, zabardast." else "$blocked baar band app kholne ki koshish hui.",
            "$chats chats me naye message hain.".takeIf { chats > 0 }
        ).joinToString(" ")
    }

    fun onBlocked(context: Context, pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSpeech < SPEECH_PAUSE_MS) return
        lastSpeech = now
        prefs(context).edit().putInt(BLOCKED, prefs(context).getInt(BLOCKED, 0) + 1).apply()
        FridayOverlayService.instance?.sayIfAllowed(
            "Sir, focus chal raha hai. ${FridayDetoxManager.appName(context, pkg)} ${RecapText.duration(minutesLeft(context))} baad."
        )
    }

    private fun minutesLeft(context: Context) =
        ((prefs(context).getLong(END, 0L) - System.currentTimeMillis() + 59_999L) / 60_000L).toInt().coerceAtLeast(1)

    /** Leaves Do Not Disturb alone when Sir already has it on. Returns whether the phone is quiet. */
    private fun silence(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return try {
            if (manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return true
            if (!manager.isNotificationPolicyAccessGranted) return false
            prefs(context).edit().putString(OLD_POLICY, describe(manager.notificationPolicy)).putBoolean(SILENCED, true).commit()
            var allowed = Policy.PRIORITY_CATEGORY_CALLS or Policy.PRIORITY_CATEGORY_REPEAT_CALLERS or Policy.PRIORITY_CATEGORY_REMINDERS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                allowed = allowed or Policy.PRIORITY_CATEGORY_ALARMS or Policy.PRIORITY_CATEGORY_MEDIA or Policy.PRIORITY_CATEGORY_SYSTEM
            }
            manager.notificationPolicy = Policy(allowed, Policy.PRIORITY_SENDERS_ANY, Policy.PRIORITY_SENDERS_ANY)
            manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not silence notifications: ${e.javaClass.simpleName}")
            unsilence(context)
            false
        }
    }

    private fun unsilence(context: Context) {
        if (!prefs(context).getBoolean(SILENCED, false)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            // If Sir changed it meanwhile, his choice stays.
            if (manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            }
            prefs(context).getString(OLD_POLICY, null)?.let { manager.notificationPolicy = policyOf(it) }
            prefs(context).edit().remove(SILENCED).remove(OLD_POLICY).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Could not restore notifications: ${e.javaClass.simpleName}")
        }
    }

    private fun describe(policy: Policy): String {
        val conversations = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) policy.priorityConversationSenders else 0
        return listOf(
            policy.priorityCategories, policy.priorityCallSenders, policy.priorityMessageSenders, policy.suppressedVisualEffects, conversations
        ).joinToString(",")
    }

    private fun policyOf(stored: String): Policy {
        val v = stored.split(",").map { it.toInt() }
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> Policy(v[0], v[1], v[2], v[3], v[4])
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N -> Policy(v[0], v[1], v[2], v[3])
            else -> Policy(v[0], v[1], v[2])
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
}
