package com.personal.friday.sentry

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.personal.friday.FridayAccessibilityService
import com.personal.friday.privacy.ScreenPrivacy

/** Which app Sir is in, and whether Edith may look at it. */
internal class ForegroundApp(private val friday: Context) {

    fun packageInFront(): String? {
        // Priority 1: Instant & 100% accurate Accessibility Service tracking (zero permission delay)
        FridayAccessibilityService.currentForegroundPackage?.let { pkg ->
            if (pkg.isNotBlank() && pkg != friday.packageName && !pkg.startsWith("com.personal.friday")) {
                return pkg.lowercase()
            }
        }

        // Priority 2: Fallback to UsageStatsManager
        try {
            val usageStatsManager = friday.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            val time = System.currentTimeMillis()
            val stats = usageStatsManager?.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                time - 1000 * 15,
                time
            )
            if (!stats.isNullOrEmpty()) {
                val recentApp = stats.maxByOrNull { it.lastTimeUsed }
                val pkg = recentApp?.packageName?.lowercase()
                if (pkg != null && pkg != friday.packageName && !pkg.startsWith("com.personal.friday")) {
                    return pkg
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun isUserOnHomeScreen(): Boolean {
        val curr = FridayAccessibilityService.currentForegroundPackage?.lowercase()
        if (curr != null) {
            if (curr == friday.packageName.lowercase() || curr.startsWith("com.personal.friday")) {
                return true // Exempt Friday's own UI from Sentry auto-triggers
            }
            if (curr.contains("launcher") || curr.contains("home") || curr.contains("quickstep")) {
                return true
            }
        }
        val pkg = packageInFront() ?: return false
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveInfo = friday.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        val defaultLauncher = resolveInfo?.activityInfo?.packageName?.lowercase() ?: "com.android.launcher"
        return pkg == defaultLauncher || pkg.contains("launcher") || pkg.contains("home") || pkg.contains("quickstep")
    }

    /** Unknown screens count as personal, so Edith never looks at something nobody could check. */
    fun screenPrivacy(): ScreenPrivacy.Level {
        FridayAccessibilityService.instance?.let { return it.screenPrivacy() ?: ScreenPrivacy.Level.PERSONAL }
        val pkg = packageInFront() ?: return ScreenPrivacy.Level.PERSONAL
        return ScreenPrivacy.ofPackage(friday, pkg)
    }

    fun isScreenOpenToEdith() = screenPrivacy() == ScreenPrivacy.Level.OPEN
}
