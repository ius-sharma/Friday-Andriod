package com.personal.friday.actions

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import com.personal.friday.FridayAccessibilityService
import kotlinx.coroutines.delay

/** Presses send in a chat that was just opened with Sir's confirmed text in it. */
internal object WhatsAppSender {

    private const val STEP_MS = 400L
    private const val TRIES = 25

    /** Only presses when the box holds exactly [text]. Returns whether the message left the box; then goes to the home screen. */
    suspend fun pressSend(app: String, text: String): Boolean {
        val service = FridayAccessibilityService.instance ?: return false
        var isPressed = false
        repeat(TRIES) {
            delay(STEP_MS)
            val root = service.rootInActiveWindow?.takeIf { it.packageName?.toString() == app } ?: return@repeat
            val box = find(root, "$app:id/entry")
            val isFilled = box?.text?.toString()?.trim() == text.trim()
            if (isPressed && box != null && !isFilled) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return true
            }
            if (!isPressed && isFilled) {
                isPressed = find(root, "$app:id/send")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
        }
        return false
    }

    private fun find(root: AccessibilityNodeInfo, id: String) = root.findAccessibilityNodeInfosByViewId(id).firstOrNull()
}
