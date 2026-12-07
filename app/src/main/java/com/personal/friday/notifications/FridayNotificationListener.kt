package com.personal.friday.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.personal.friday.FridayOverlayService
import com.personal.friday.privacy.ScreenPrivacy

/**
 * Lets Friday read the notifications that are still in the shade.
 * It keeps no history: a notification that was opened or swiped away is gone for Friday too.
 */
class FridayNotificationListener : NotificationListenerService() {

    internal class Missed(val items: List<MissedText.Item>, val skipped: Int)

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val friday = FridayOverlayService.instance ?: return
        try {
            chatOf(sbn, isNew = true)?.takeIf { !it.isGroup }?.let(friday.updates::onMessage)
        } catch (e: Exception) {
            Log.w("FridayNotifications", "Could not read a message: ${e.javaClass.simpleName}")
        }
    }

    /** Chats with unread messages. */
    internal fun chats(): List<UnlockUpdate.Chat> = try {
        activeNotifications.orEmpty().mapNotNull { chatOf(it) }
    } catch (e: Exception) {
        Log.w("FridayNotifications", "Could not read messages: ${e.javaClass.simpleName}")
        emptyList()
    }

    /** The chat's own reply button, if it has one. */
    internal fun replyAction(key: String): Notification.Action? {
        val notification = getActiveNotifications(arrayOf(key)).orEmpty().firstOrNull()?.notification ?: return null
        val actions = notification.actions.orEmpty().toList() + Notification.WearableExtender(notification).actions
        return actions.firstOrNull { action -> action.actionIntent != null && action.remoteInputs.orEmpty().any { it.allowFreeFormInput } }
    }

    /** Null when it is not a message from a person or group, is private, or Sir wrote the last message himself. */
    private fun chatOf(sbn: StatusBarNotification, isNew: Boolean = false): UnlockUpdate.Chat? {
        if (!isWorthReading(sbn)) return null
        val extras = sbn.notification.extras
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.filterIsInstance<Bundle>().orEmpty()
        val title = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE)
        val name = UnlockUpdate.cleanName(title?.toString().orEmpty())
        if (name.isEmpty() || UnlockUpdate.isCompany(name)) return null
        // Without messages it may be "WhatsApp: checking for new messages".
        if (messages.isEmpty() && (sbn.notification.category != Notification.CATEGORY_MESSAGE || name == appName(sbn.packageName))) return null

        val last = messages.lastOrNull()
        if (last != null && !hasSender(last) && messages.any(::hasSender)) {
            if (isNew) FridayOverlayService.instance?.chatProxy?.onOwnMessage(sbn.packageName, name, sbn.key, last.getCharSequence("text")?.toString().orEmpty())
            return null
        }
        val isGroup = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val sender = last?.getCharSequence("sender")?.toString()
        val body = (last?.getCharSequence("text") ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
        if (body.isEmpty() || MissedText.isPrivate(name, body)) return null
        if (ScreenPrivacy.ofPackage(this, sbn.packageName) == ScreenPrivacy.Level.SECRET) return null
        return UnlockUpdate.Chat(
            key = sbn.key,
            name = name,
            isGroup = isGroup,
            text = if (isGroup && sender != null) "$sender, $body" else body,
            time = sbn.postTime,
            messageId = last?.getLong("time")?.takeIf { it > 0 } ?: body.hashCode().toLong(),
            isVip = !isGroup && VipList.hasName(this, name),
            pkg = sbn.packageName
        )
    }

    /** A message without a sender is Sir's own. */
    private fun hasSender(message: Bundle) = message.containsKey("sender_person") || message.getCharSequence("sender") != null

    internal fun missed(): Missed {
        var skipped = 0
        val items = activeNotifications.orEmpty()
            .filter(::isWorthReading)
            .sortedByDescending { it.postTime }
            .mapNotNull { sbn ->
                val extras = sbn.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
                val text = textOf(extras)
                val isSecretApp = ScreenPrivacy.ofPackage(this, sbn.packageName) == ScreenPrivacy.Level.SECRET
                when {
                    isSecretApp || MissedText.isPrivate(title, text) -> {
                        skipped++
                        null
                    }
                    title.isEmpty() && text.isEmpty() -> null
                    else -> MissedText.Item(appName(sbn.packageName), title, text)
                }
            }
        return Missed(items, skipped)
    }

    private fun isWorthReading(sbn: StatusBarNotification): Boolean {
        val flags = sbn.notification.flags
        return !sbn.isOngoing &&
            flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            sbn.packageName != packageName &&
            sbn.packageName !in SYSTEM_PACKAGES &&
            sbn.notification.category !in NOISE
    }

    /** Chats put every unread message in EXTRA_MESSAGES; EXTRA_TEXT holds only the last one. */
    private fun textOf(extras: Bundle): String {
        @Suppress("DEPRECATION")
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.filterIsInstance<Bundle>()?.takeLast(6)?.mapNotNull { message ->
            val text = message.getCharSequence("text") ?: return@mapNotNull null
            message.getCharSequence("sender")?.let { "$it: $text" } ?: text.toString()
        }
        if (!messages.isNullOrEmpty()) return messages.joinToString(" / ")
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!lines.isNullOrEmpty()) return lines.joinToString(" / ")
        return (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty().trim()
    }

    private fun appName(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    companion object {
        @Volatile
        var instance: FridayNotificationListener? = null
            private set

        private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "com.android.vending")
        private val NOISE = setOf(
            Notification.CATEGORY_SERVICE, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_NAVIGATION, Notification.CATEGORY_SYSTEM
        )

        fun isAllowed(context: Context): Boolean {
            val own = ComponentName(context, FridayNotificationListener::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(":").any { ComponentName.unflattenFromString(it) == own }
        }
    }
}
